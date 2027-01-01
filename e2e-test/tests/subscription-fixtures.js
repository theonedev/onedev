import { admin, expect, test as base } from './fixtures.js';
import { login } from './helpers.js';

export { admin, expect };

async function requestTrial(subscriptionKeyUUID) {
  // Read the key from the redirect without visiting the page containing it.
  const response = await fetch('https://onedev.io/subscription-key', {
    method: 'POST',
    headers: { Referer: 'https://e2e.onedev.io/' },
    body: new URLSearchParams({ subscriptionKeyUUID }),
    redirect: 'manual',
    signal: AbortSignal.timeout(30_000),
  });
  const location = response.headers.get('location');
  const match = location?.match(/\/trial-subscription-key-generated\/([^/?#]+)$/);
  if (!match)
    throw new Error(`OneDev did not issue a trial subscription (HTTP ${response.status})`);
  return decodeURIComponent(match[1]);
}

async function ensureSubscription(page) {
  await login(page, admin.name, admin.password);
  await page.goto('~administration/subscription-management');
  const management = page.locator('.subscription-management');
  await expect(management).toBeVisible();
  const active = management.locator('h6').filter({ hasText: 'enterprise edition' });
  if (await active.isVisible())
    return true;
  if (process.env.E2E_REQUEST_TRIAL === '0')
    return false;

  const uuid = management.locator('input[name="subscriptionKeyUUID"]');
  if (!await uuid.count())
    throw new Error('This installation has no active subscription and is ineligible for a first trial');

  const key = await requestTrial(await uuid.inputValue());
  await management.getByText('Install Subscription Key', { exact: true }).click();
  try {
    await page.getByPlaceholder('Paste subscription key here').fill(key);
  } catch {
    // Playwright's fill error can include the value.
    throw new Error('Could not fill the trial subscription key in the installation dialog');
  }
  await page.getByRole('button', { name: 'OK', exact: true }).click();
  await expect(active, 'OneDev did not activate the trial subscription').toBeVisible();
  return true;
}

export const test = base.extend({
  // Automatic worker fixtures run before Playwright starts per-test artifact recording.
  subscriptionActive: [async ({ browser, serverReady }, use, workerInfo) => {
    const page = await browser.newPage({ baseURL: workerInfo.project.use.baseURL });
    page.setDefaultTimeout(workerInfo.project.use.actionTimeout);
    let active;
    try {
      active = await ensureSubscription(page);
    } finally {
      await page.close();
    }
    await use(active);
  }, { scope: 'worker', auto: true }],
  requireSubscription: [async ({ subscriptionActive }, use, testInfo) => {
    testInfo.skip(!subscriptionActive, 'No active subscription and E2E_REQUEST_TRIAL=0 disables trial requests.');
    await use();
  }, { auto: true }],
});
