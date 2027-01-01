import { admin, expect, test as base } from '../subscription-fixtures.js';
import { login } from '../helpers.js';
import { waitForMergePreview } from './helpers.js';

export { expect };

export const test = base.extend({
  page: async ({ page }, use) => {
    await login(page, admin.name, admin.password);
    await use(page);
  },
  project: async ({ api }, use) => {
    const project = await api.createProject();
    await api.putFile(project, 'README.md', 'Project notes\n');
    await use(project);
  },
});

// Linear: main <- a <- b <- c. Branched: main <- a <- b <- d, with c also targeting a.
export async function createStack(api, project, { branched = false, rootAuthor } = {}) {
  async function open(sourceBranch, targetBranch, creator) {
    await api.createBranch(project, sourceBranch, targetBranch);
    const title = `Add ${sourceBranch}`;
    const { commitHash } = await api.putFile(project, `${sourceBranch}.txt`, `${sourceBranch}\n`, title, sourceBranch);
    const id = await api.createPullRequest(project, {
      sourceBranch, targetBranch, title, creator, mergeStrategy: 'REBASE_SOURCE_BRANCH_COMMITS',
    });
    const url = `~api/pulls/${id}`;
    const { number } = await api.json('get', url);
    await waitForMergePreview(api, url, { headCommitHash: commitHash });
    return { sourceBranch, targetBranch, title, number, commitHash, url, path: `${project.name}/~pulls/${number}` };
  }

  const a = await open('feature-a', 'main', rootAuthor);
  const b = await open('feature-b', a.sourceBranch);
  const c = await open('feature-c', branched ? a.sourceBranch : b.sourceBranch);
  const pulls = [a, b, c];
  if (branched)
    pulls.push(await open('feature-d', b.sourceBranch));
  return pulls;
}

export async function openStack(page) {
  await page.getByRole('link', { name: 'Stack', exact: true }).click();
  const tree = page.locator('.pull-request-stack .stack-tree');
  await expect(tree).toBeVisible();
  return tree;
}

export async function closeTask(page, message) {
  const task = page.locator('.task-feedback');
  await expect(task.locator('.task-result')).toHaveText(message);
  await task.getByRole('button', { name: 'OK', exact: true }).click();
  await expect(task).toBeHidden();
}

export async function expectFile(api, project, revision, file, content) {
  const result = await api.json('get', `~api/repositories/${project.id}/files`, { params: { revision, file } });
  expect(Buffer.from(result.base64Content, 'base64').toString()).toBe(content);
}
