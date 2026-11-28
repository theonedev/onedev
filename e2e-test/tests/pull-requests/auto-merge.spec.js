import { expect, test } from '../fixtures.js';
import { waitForMergePreview } from './helpers.js';

test('auto-merges concurrent pull requests into the same branch', async ({ api }) => {
  const project = await api.createProject();
  const { commitHash: base } = await api.putFile(project, 'base.txt', 'base');
  const pulls = [];
  for (const branch of ['first', 'second', 'third']) {
    await api.createBranch(project, branch);
    await api.putFile(project, `${branch}.txt`, branch, `Add ${branch}`, branch);
    const id = await api.createPullRequest(project, {
      sourceBranch: branch, title: `Add ${branch}`, mergeStrategy: 'CREATE_MERGE_COMMIT',
    });
    const url = `~api/pulls/${id}`;
    await expect(await api.request.post(`${url}/work-in-progress`, { data: true })).toBeOK();
    await waitForMergePreview(api, url, { targetHeadCommitHash: base });
    await expect(await api.request.post(`${url}/auto-merge`, { data: { enabled: true } })).toBeOK();
    pulls.push(url);
  }

  await Promise.all(pulls.map(async url => {
    await expect(await api.request.post(`${url}/work-in-progress`, { data: false })).toBeOK();
  }));
  await expect.poll(() => Promise.all(pulls.map(async url => (await api.json('get', url)).status)),
    { timeout: 60_000 }).toEqual(pulls.map(() => 'MERGED'));

  const previews = await Promise.all(pulls.map(url => api.json('get', `${url}/merge-preview`)));
  const history = await api.json('get', `~api/repositories/${project.id}/commits`, {
    params: { query: 'branch(main)', count: 20 },
  });
  expect(history.map(commit => commit.hash)).toEqual(expect.arrayContaining(previews.map(p => p.mergeCommitHash)));
});
