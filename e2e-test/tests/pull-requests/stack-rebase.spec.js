import { expectRebasedHead, waitForMergePreview } from './helpers.js';
import { closeTask, createStack, expect, expectFile, openStack, test } from './stack-helpers.js';

async function rebaseAll(page, steps) {
  await page.goto(steps[0].path);
  const tree = await openStack(page);
  await expect(tree.locator('.stack-row').first().getByText('outdated', { exact: true })).toBeVisible();
  await tree.getByRole('button', { name: 'Rebase entire stack' }).click();
  const confirm = page.locator('.confirm form');
  await expect(confirm.locator('ol li')).toHaveText(steps.map(pr => `${pr.sourceBranch} onto ${pr.targetBranch}`));
  await confirm.getByRole('button', { name: 'OK', exact: true }).click();
}

test('Rebase all updates every branch in order and clears outdated badges', async ({ page, api, project }) => {
  const pulls = await createStack(api, project);
  const { commitHash } = await api.putFile(project, 'trunk.txt', 'New on main\n');
  await rebaseAll(page, pulls);
  await closeTask(page, 'Stack branches rebased');

  let parent = commitHash;
  for (const pr of pulls) {
    const head = await expectRebasedHead(api, project, pr.sourceBranch, parent, 1);
    await expectFile(api, project, head, `${pr.sourceBranch}.txt`, `${pr.sourceBranch}\n`);
    await waitForMergePreview(api, pr.url, { headCommitHash: head });
    expect(await api.json('get', pr.url)).toMatchObject({ status: 'OPEN', targetBranch: pr.targetBranch });
    parent = head;
  }
  await expectFile(api, project, parent, 'trunk.txt', 'New on main\n');
  await page.reload();
  const tree = await openStack(page);
  await expect(tree.getByText('outdated', { exact: true })).toHaveCount(0);
  await expect(tree.getByRole('button', { name: 'Rebase entire stack' })).toBeHidden();
});

test('a rebase conflict skips descendants but preserves the parent and rebases a sibling', async ({ page, api, project }) => {
  const [a, b, c, d] = await createStack(api, project, { branched: true });
  // Both main and branch B independently add the same file with different content.
  const { commitHash } = await api.putFile(project, 'feature-b.txt', 'Added on main\n');
  await rebaseAll(page, [a, b, d, c]);
  const result = page.locator('.task-feedback .result');
  await expect(result.getByText(`PR #${b.number} (feature-b onto feature-a)`, { exact: true })).toBeVisible();
  await expect(result.getByText('feature-b.txt', { exact: true })).toBeVisible();
  await closeTask(page, 'Some stack branches could not be rebased. Completed updates were kept.');

  const parent = await expectRebasedHead(api, project, a.sourceBranch, commitHash, 1);
  const sibling = await expectRebasedHead(api, project, c.sourceBranch, parent, 1);
  await expectFile(api, project, sibling, 'feature-b.txt', 'Added on main\n');
  await expectFile(api, project, sibling, 'feature-c.txt', 'feature-c\n');
  for (const pr of [b, d]) {
    const branch = await api.json('get', `~api/repositories/${project.id}/branches/${pr.sourceBranch}`);
    expect(branch.commitHash).toBe(pr.commitHash);
  }
  for (const pr of [a, b, c, d])
    expect(await api.json('get', pr.url)).toMatchObject({ status: 'OPEN', targetBranch: pr.targetBranch });
});
