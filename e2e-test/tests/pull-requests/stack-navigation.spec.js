import { createStack, expect, openStack, test } from './stack-helpers.js';

async function expectChildren(parent, pulls) {
  const children = parent.locator(':scope > .stack-branches > li');
  const rows = children.locator(':scope > .stack-row');
  await expect(rows.locator('.stack-branch a')).toHaveText(pulls.map(pr => pr.sourceBranch));
  await expect(rows.locator('.stack-request')).toHaveText(pulls.map(pr => `${pr.title} #${pr.number}`));
  return children;
}

test('shows the linear stack from each pull request', async ({ page, api, project }) => {
  const pulls = await createStack(api, project);
  for (const current of pulls) {
    await page.goto(current.path);
    const tree = await openStack(page);
    await expect(tree.locator('.stack-base .stack-branch')).toHaveText('main trunk');
    await expect(tree.locator('.stack-row')).toHaveCount(3);
    let parent = tree;
    for (const pr of pulls)
      parent = await expectChildren(parent, [pr]);
  }
});

test('navigates between stack members and marks the current pull request', async ({ page, api, project }) => {
  const [a, b, c] = await createStack(api, project);
  await page.goto(b.path);
  let tree = await openStack(page);
  for (const pr of [c, a]) {
    const label = `${pr.title} #${pr.number}`;
    // The stretched link covers its row via a pseudo-element and has no box of its own.
    await tree.locator('.stack-row').filter({ hasText: label }).click();
    await expect(page).toHaveURL(url => url.pathname === `/${pr.path}`);
    tree = await openStack(page);
    await expect(tree.locator('.stack-row.current a[aria-current="page"]')).toHaveAccessibleName(label);
  }
});

test('shows siblings at the same level and nests a grandchild under its parent', async ({ page, api, project }) => {
  const [a, b, c, d] = await createStack(api, project, { branched: true });
  await page.goto(c.path);
  const tree = await openStack(page);
  await expect(tree.locator('.stack-row')).toHaveCount(4);
  const root = await expectChildren(tree, [a]);
  const children = await expectChildren(root, [b, c]);
  await expectChildren(children.first(), [d]);
});
