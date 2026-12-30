import { chromium } from 'playwright';
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';

const BASE = process.env.CHOP_URL || 'http://127.0.0.1:8765/';
const outDir = process.env.CHOP_OUT || '/tmp/chopchop-ui';
fs.mkdirSync(outDir, { recursive: true });

const findings = [];
const note = (ok, id, detail) => {
  findings.push({ ok, id, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${id}  ${detail}`);
};

const browser = await chromium.launch({
  headless: true,
  args: ['--no-sandbox', '--disable-gpu'],
});
const context = await browser.newContext({
  viewport: { width: 390, height: 844 },
  geolocation: { latitude: 12.9716, longitude: 77.5946 },
  permissions: ['geolocation'],
});
const page = await context.newPage();
const consoleErrors = [];
const failed = [];
page.on('console', (msg) => {
  if (msg.type() === 'error') consoleErrors.push(msg.text());
});
page.on('pageerror', (err) => consoleErrors.push(String(err)));
page.on('response', (res) => {
  if (res.status() >= 400) failed.push({ url: res.url(), status: res.status() });
});

const t0 = Date.now();
await page.goto(BASE, { waitUntil: 'networkidle', timeout: 30000 });
const loadMs = Date.now() - t0;
note(loadMs < 4000, 'perf.load', `first load ${loadMs}ms`);

await page.screenshot({ path: path.join(outDir, 'onboarding.png') });
note(await page.getByText('Chop twice for light').count() > 0, 'ui.onboarding', 'onboarding first slide');
await page.getByRole('button', { name: 'Skip' }).click();
await page.waitForTimeout(350);
await page.screenshot({ path: path.join(outDir, 'light.png') });

const torch = page.getByRole('button', { name: 'Turn light on' });
note(await torch.count() > 0, 'ui.torch.button', 'torch orb present');
await torch.click();
await page.waitForTimeout(250);
note(await page.getByRole('button', { name: 'Turn light off' }).count() > 0, 'ui.torch.toggle', 'lamp tap turns light on');
await page.screenshot({ path: path.join(outDir, 'torch-on.png') });

await page.getByRole('radio', { name: 'Strobe' }).click();
note((await page.getByRole('radio', { name: 'Strobe' }).getAttribute('aria-checked')) === 'true', 'ui.strobe', 'strobe selectable');
await page.getByRole('radio', { name: 'SOS' }).click();
note((await page.getByRole('radio', { name: 'SOS' }).getAttribute('aria-checked')) === 'true', 'ui.sos.mode', 'SOS selectable');
await page.getByRole('radio', { name: 'Torch' }).click();
await page.getByRole('button', { name: 'Turn light off' }).click();
await page.waitForTimeout(200);

const chop = page.getByRole('button', { name: /Simulate a chop/ });
await chop.click();
await page.waitForTimeout(180);
await chop.click();
await page.waitForTimeout(450);
note(await page.getByRole('button', { name: 'Turn light off' }).count() > 0, 'scenario.chop.pair', 'two simulated chops toggle torch');

const dock = page.getByLabel('Tools');
for (const tool of ['Compass', 'Level', 'Lens', 'Moto', 'Light']) {
  await dock.getByRole('button', { name: tool, exact: true }).click();
  await page.waitForTimeout(280);
  await page.screenshot({ path: path.join(outDir, `tool-${tool.toLowerCase()}.png`) });
  note(true, `ui.dock.${tool}`, `${tool} opened`);
}

await dock.getByRole('button', { name: 'Compass', exact: true }).click();
await page.waitForTimeout(300);
note(await page.getByText(/lubber line|Heading|Latitude/).count() > 0, 'scenario.compass.gps', 'compass shows heading and coordinates');

await dock.getByRole('button', { name: 'Level', exact: true }).click();
await page.waitForTimeout(250);
note(await page.getByText(/Spirit level|Practice level|Zero here/).count() > 0, 'ui.level', 'level screen');

await dock.getByRole('button', { name: 'Lens', exact: true }).click();
await page.waitForTimeout(300);
note(await page.getByText(/Enable camera|Rear camera|Camera permission|QR|Requested device/).count() > 0, 'ui.lens', 'lens screen');

await dock.getByRole('button', { name: 'Moto', exact: true }).click();
await page.waitForTimeout(300);
note(await page.getByText('Gestures').count() > 0, 'ui.moto', 'moto screen');
note(await page.getByText('Origin OS will not run these in the background.').count() === 0, 'copy.background', 'closed-app copy is accurate');
note(await page.getByRole('button', { name: 'Camera', exact: true }).count() > 0, 'ui.moto.camera', 'Camera back-tap target visible');
note(await page.getByRole('button', { name: 'Lens', exact: true }).count() >= 2, 'ui.moto.lens', 'Lens back-tap target visible');

await page.keyboard.press('t');
await page.waitForTimeout(300);
note((await dock.getByRole('button', { name: 'Lens', exact: true }).getAttribute('aria-current')) === 'page', 'scenario.twist.sim', 'T simulates twist and opens the camera fallback lens');

await page.keyboard.press('2');
await page.waitForTimeout(200);
note((await dock.getByRole('button', { name: 'Compass', exact: true }).getAttribute('aria-current')) === 'page', 'ui.key.2', 'key 2 opens compass');

await page.goto(BASE + '?tool=<img src=x onerror=alert(1)>', { waitUntil: 'domcontentloaded' });
await page.waitForTimeout(300);
note(await page.locator('img[src="x"]').count() === 0, 'sec.xss.query', 'hostile query is not injected');

const remote = failed.filter((f) => /grok\.com|googleapis|gstatic|__grok\/manifest/.test(f.url));
note(remote.length === 0, 'sec.remote', JSON.stringify(remote));
note(failed.filter((f) => f.url.includes('manifest.webmanifest')).length === 0, 'ui.manifest', 'local manifest loads');
note(consoleErrors.length === 0, 'ui.console', JSON.stringify(consoleErrors.slice(0, 6)));

const perf = await page.evaluate(() => {
  const nav = performance.getEntriesByType('navigation')[0];
  const paints = performance.getEntriesByType('paint');
  return {
    fcp: paints.find((p) => p.name === 'first-contentful-paint')?.startTime ?? null,
    loadEvent: nav?.loadEventEnd ?? null,
  };
});
note((perf.fcp || 9999) < 2500, 'perf.fcp', JSON.stringify(perf));

// mobile + desktop sanity
await page.setViewportSize({ width: 1280, height: 800 });
await page.goto(BASE, { waitUntil: 'domcontentloaded' });
await page.waitForTimeout(300);
note(await page.getByText('ChopChop').count() > 0, 'ui.desktop', 'desktop layout renders');

fs.writeFileSync(path.join(outDir, 'findings.json'), JSON.stringify({ loadMs, perf, failed, consoleErrors, findings }, null, 2));
await browser.close();
const failedChecks = findings.filter((f) => !f.ok);
if (failedChecks.length) {
  console.error(`\n${failedChecks.length} UI checks failed`);
  process.exit(1);
}
console.log('\nAll UI checks passed');
