import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';

const assets = new URL('../../../server-core/src/main/java/io/onedev/server/web/asset/', import.meta.url);

test.beforeEach(async ({ page }) => {
  await page.setContent('<div id="notebook"></div>');
  await page.evaluate(() => {
    window.onedev = { server: {} };
    window.$ = () => ({ resize() {} });
  });
  for (const file of ['notebook/purify.min.js', 'notebook/notebook.js', 'marked/marked.min.js', 'notebook/notebook-view.js'])
    await page.addScriptTag({ path: fileURLToPath(new URL(file, assets)) });
});

async function render(page, cells) {
  await page.evaluate(async cells => {
    const url = URL.createObjectURL(new Blob([JSON.stringify({ cells })]));
    await onedev.server.notebookView.render('notebook', url);
    URL.revokeObjectURL(url);
  }, cells);
}

test('renders notebook formatting without activating embedded markup or JavaScript', async ({ page }) => {
  const output = (type, value) => ({ output_type: 'display_data', data: { [type]: value } });
  await render(page, [
    { cell_type: 'markdown', source: ['## Results\n\n<img onerror="void 0">'] },
    { cell_type: 'code', source: [], outputs: [
      output('text/html', '<strong onclick="void 0">Total</strong>'),
      output('image/svg+xml', '<svg onload="void 0"><circle r="5"/></svg>'),
      output('text/plain', '<b>plain</b>'),
      output('text/latex', '<b>latex</b>'),
      output('application/javascript', 'document.title = "unexpected"'),
    ] },
  ]);

  const notebook = page.locator('#notebook');
  await expect(notebook.locator('h2')).toHaveText('Results');
  await expect(notebook.locator('strong')).toHaveText('Total');
  await expect(notebook.locator('svg circle')).toHaveCount(1);
  await expect(notebook.locator('.nb-text-output')).toHaveText('<b>plain</b>');
  await expect(notebook.locator('.nb-latex-output')).toHaveText('<b>latex</b>');
  await expect(notebook.locator('[onerror], [onclick], [onload], script')).toHaveCount(0);
  await expect(page).toHaveTitle('');
});

test('refuses to render notebooks without a working sanitizer', async ({ page }) => {
  await page.evaluate(() => { delete window.DOMPurify; });
  await render(page, [{ cell_type: 'markdown', source: ['## Results'] }]);
  await expect(page.locator('#notebook')).toHaveText('Failed to render notebook: HTML sanitizer unavailable');
});
