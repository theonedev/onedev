import http from 'node:http';
import { once } from 'node:events';
import { expect, test as base, admin } from '../fixtures.js';
import { login } from '../helpers.js';

const fakeApiKey = 'e2e-fake-decision-model-key';
const model = 'clef';
const settingsUrl = '~administration/settings/decision-model';

async function setDecisionModelEnabled(page, value) {
  const checkbox = page.locator('input.enable');
  if (await checkbox.isChecked() !== value) {
    // OneDev styles the native checkbox as a switch with a visible label.
    await checkbox.locator('..').click();
    await expect(checkbox).toBeChecked({ checked: value });
    await expect(page.locator('input[type=password]')).toBeVisible({ visible: value });
    return true;
  }
  return false;
}

// The decision model is called by Java, so page.route() cannot intercept it. Configure its
// base URL through the real settings page to point at this local HTTP mock.
export const test = base.extend({
  decisionModel: async ({ page, api }, use) => {
    const requests = [];
    const server = http.createServer(async (request, response) => {
      const chunks = [];
      for await (const chunk of request) chunks.push(chunk);
      requests.push({
        method: request.method, url: request.url, headers: request.headers,
        body: JSON.parse(Buffer.concat(chunks).toString()), response,
      });
    });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    const baseUrl = `http://127.0.0.1:${server.address().port}/v1`;

    let originalDecisionModel;
    let originalIssue;
    try {
      await login(page, admin.name, admin.password);
      await page.goto(settingsUrl);
      const enabled = page.locator('input.enable');
      originalDecisionModel = { enabled: await enabled.isChecked() };
      if (originalDecisionModel.enabled) {
        originalDecisionModel.baseUrl = await page.locator('.property-baseUrl input').inputValue();
        originalDecisionModel.key = await page.locator('input[type=password]').inputValue();
        originalDecisionModel.model = await page.locator('.property-model input').inputValue();
        originalDecisionModel.timeout = await page.locator('.property-timeoutSeconds input').inputValue();
      } else {
        await setDecisionModelEnabled(page, true);
        await expect(page.locator('.property-baseUrl input')).toHaveValue('https://api.typesafe.ai/v1');
        await expect(page.locator('.property-model input')).toHaveValue('jev-latest');
      }
      await page.locator('.property-baseUrl input').fill(baseUrl);
      await page.locator('input[type=password]').fill(fakeApiKey);
      await page.locator('.property-model input').fill(model);
      await page.getByRole('button', { name: 'Save Settings' }).click();
      await expect(page.getByText('Decision model settings have been saved')).toBeVisible();
      await expect(page.locator('.property-baseUrl input')).toHaveValue(baseUrl);
      await expect(page.locator('.property-model input')).toHaveValue(model);

      originalIssue = await api.json('get', '~api/settings/issue');
      const issueSetting = structuredClone(originalIssue);
      for (const name of ['Type', 'Priority']) {
        const field = issueSetting.fieldSpecs.find(field => field.name === name);
        expect(field, `Test server needs the default ${name} choice field`).toBeTruthy();
        field.allowEmpty = false;
        field.defaultValueProvider = null;
      }
      const response = await api.request.post('~api/settings/issue', { data: issueSetting });
      expect(response.ok(), await response.text()).toBeTruthy();

      await use({
        requests,
        async nextRequest(index = 0) {
          await expect.poll(() => requests.length).toBeGreaterThan(index);
          const request = requests[index];
          expect(request.method).toBe('POST');
          expect(request.url).toBe('/v1/systemone');
          expect(request.headers.authorization).toBe(`Bearer ${fakeApiKey}`);
          expect(request.headers['content-type']).toBe('application/json');
          expect(request.body.model).toBe(model);
          // Check retries and form edits too: no project path or server metadata.
          expect(JSON.parse(request.body.state)).toEqual({
            title: expect.any(String), description: expect.any(String),
          });
          return request;
        },
        reply(request, selections = { Type: ['Bug', 0.99], Priority: ['Major', 0.99] }, status = 200) {
          const answers = {};
          for (const [id, question] of Object.entries(request.body.questions)) {
            expect(question.type).toBe('choice');
            const name = question.instructions.match(/issue field '([^']+)'/)[1];
            const [value, confidence] = selections[name] ?? [];
            expect(value, `Missing mock answer for ${name}`).toBeTruthy();
            const choice = value === 'unknown' ? 'unknown'
              : Object.entries(question.criteria).find(([, label]) => label === value)?.[0];
            expect(choice, `Choice ${value} should be offered`).toBeTruthy();
            answers[id] = { choice, confidence };
          }
          request.response.writeHead(status, { 'Content-Type': 'application/json' });
          request.response.end(JSON.stringify({ answers }));
        },
      });
    } finally {
      // Release any request held by a failed assertion before navigating away.
      for (const { response } of requests) {
        if (!response.writableEnded) {
          response.writeHead(503);
          response.end();
        }
      }
      try {
        if (originalIssue) {
          const response = await api.request.post('~api/settings/issue', { data: originalIssue });
          expect(response.ok(), await response.text()).toBeTruthy();
          // The settings API always marks the workflow unreconciled, even when
          // restoring the original settings. Restore its original status too.
          if (originalIssue.reconciled) {
            await page.goto('~administration/settings/issue-fields');
            await page.getByRole('link', { name: 'reconciliation', exact: true }).click();
            await expect(page.getByText('Workflow reconciliation completed', { exact: true })).toBeVisible();
            expect((await api.json('get', '~api/settings/issue')).reconciled).toBe(true);
          }
        }
      } finally {
        try {
          if (originalDecisionModel) {
            await page.goto(settingsUrl);
            const changed = await setDecisionModelEnabled(page, originalDecisionModel.enabled);
            if (originalDecisionModel.enabled) {
              await page.locator('.property-baseUrl input').fill(originalDecisionModel.baseUrl);
              await page.locator('input[type=password]').fill(originalDecisionModel.key);
              await page.locator('.property-model input').fill(originalDecisionModel.model);
              await page.locator('.property-timeoutSeconds input').fill(originalDecisionModel.timeout);
            }
            if (changed || originalDecisionModel.enabled) {
              await page.getByRole('button', { name: 'Save Settings' }).click();
              await expect(page.getByText('Decision model settings have been saved')).toBeVisible();
            }
          }
        } finally {
          server.closeAllConnections();
          await new Promise((resolve, reject) => server.close(error => error ? reject(error) : resolve()));
        }
      }
    }
  },
});
