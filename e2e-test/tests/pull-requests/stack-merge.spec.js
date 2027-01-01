import { expectRebasedHead, mergeButton, waitForMergeButton, waitForMergePreview } from './helpers.js';
import { closeTask, createStack, expect, expectFile, test } from './stack-helpers.js';

for (const { name, count, branched } of [
  { name: 'merging the root retargets its child and rebases both descendants', count: 1 },
  { name: 'merging the middle PR lands its parent and retargets the leaf', count: 2 },
  { name: 'merging the leaf lands the complete stack in order', count: 3 },
  { name: 'merging one path leaves its sibling and child open on main', count: 2, branched: true },
]) {
  test(name, async ({ page, api, project }) => {
    const pulls = await createStack(api, project, { branched });
    const path = pulls.slice(0, count);
    const survivors = pulls.slice(count);
    const selected = path.at(-1);

    // Force new commit IDs so an unchanged branch cannot pass as a successful rebase.
    const { commitHash: base } = await api.putFile(project, 'trunk.txt', 'Trunk update\n');
    await waitForMergePreview(api, path[0].url, { landingCommitHash: base });
    await page.goto(selected.path);
    await waitForMergeButton(page);
    await mergeButton(page).click();
    const dialog = page.locator('.operation-panel');
    const numbers = path.map(pr => `#${pr.number}`).join(', ');
    const suffix = survivors.length ? ' and rebase affected branches' : '';
    await expect(dialog.getByText(`Merge ${numbers} into main${suffix}.`, { exact: true })).toBeVisible();
    await dialog.getByRole('button', { name: 'OK', exact: true }).click();
    await closeTask(page, 'Pull request merged');

    const tip = await expectRebasedHead(api, project, 'main', base, count);
    let previous = base;
    for (const pr of path) {
      expect(await api.json('get', pr.url)).toMatchObject({ status: 'MERGED', targetBranch: 'main' });
      const preview = await api.json('get', `${pr.url}/merge-preview`);
      expect(preview.landingCommitHash).toBe(previous);
      previous = preview.mergeCommitHash;
      await expectFile(api, project, previous, `${pr.sourceBranch}.txt`, `${pr.sourceBranch}\n`);
    }
    expect(previous).toBe(tip);
    const files = await api.json('get', `~api/repositories/${project.id}/directories/main`);
    expect(files.map(file => file.path).sort()).toEqual([
      'README.md', ...path.map(pr => `${pr.sourceBranch}.txt`), 'trunk.txt',
    ].sort());

    const heads = new Map([['main', tip]]);
    for (const pr of survivors) {
      const targetBranch = path.some(parent => parent.sourceBranch === pr.targetBranch) ? 'main' : pr.targetBranch;
      expect(await api.json('get', pr.url)).toMatchObject({ status: 'OPEN', targetBranch });
      const head = await expectRebasedHead(api, project, pr.sourceBranch, heads.get(targetBranch), 1);
      await expectFile(api, project, head, `${pr.sourceBranch}.txt`, `${pr.sourceBranch}\n`);
      heads.set(pr.sourceBranch, head);
    }
  });
}
