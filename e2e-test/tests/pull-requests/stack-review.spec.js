import { login } from '../helpers.js';
import { approvePullRequest, expectPendingReview, mergeButton, waitForMergeButton } from './helpers.js';
import { createStack, expect, test } from './stack-helpers.js';

test('a pending parent review blocks a child merge until the parent is approved', async ({ page, api, project, browser, baseURL }) => {
  const author = await api.createUser();
  const reviewer = await api.createUser();
  await api.authorizeUser(project, author, 'Code Writer');
  await api.authorizeUser(project, reviewer, 'Code Reader');
  // Only the parent is submitted by this author, so the child has no review requirement of its own.
  await api.setBranchProtections(project, [{
    branches: 'main',
    userMatch: `user(${author.userName})`,
    reviewRequirement: `user(${reviewer.userName})`,
  }]);
  const [parent, child] = await createStack(api, project, { rootAuthor: author });
  await page.goto(child.path);
  const blocker = page.getByRole('link', { name: `pull request #${parent.number}`, exact: true });
  await expect(blocker).toBeVisible();
  await expect(mergeButton(page)).toBeHidden();
  await expect(page.locator('.waiting-for-reviews')).toBeHidden();

  const reviewerPage = await browser.newPage({ baseURL });
  try {
    await login(reviewerPage, reviewer.userName, reviewer.password);
    await reviewerPage.goto(parent.path);
    await expectPendingReview(reviewerPage, reviewer);
    await approvePullRequest(reviewerPage, reviewer);
    await waitForMergeButton(page);
    await expect(blocker).toBeHidden();
  } finally {
    await reviewerPage.close();
  }
});
