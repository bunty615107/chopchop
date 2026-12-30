import { chromium } from 'playwright';

const BASE = process.env.CHOP_URL || 'http://127.0.0.1:8765/';
const browser = await chromium.launch({ headless: true, args: ['--no-sandbox', '--disable-gpu'] });
const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
await page.addInitScript(() => {
  const state = { armed: false, twist: true, back: true, target: 'camera' };
  window.ChopNative = {
    available: () => true,
    isArmed: () => state.armed,
    armChop: (on) => { state.armed = !!on; return true; },
    setTwist: (on) => { state.twist = !!on; return true; },
    setBackTap: (on) => { state.back = !!on; return true; },
    setBackTarget: (t) => { state.target = t; return true; },
    gestureConfig: () => `${state.twist ? 1 : 0},${state.back ? 1 : 0},${state.target}`,
    openKeepAlive: () => true,
    openOverlay: () => true,
    openCamera: () => { window.__openedCamera = true; return true; },
    setQuiet: () => true,
    screenshot: () => true,
  };
});

await page.goto(BASE, { waitUntil: 'networkidle' });
await page.getByRole('button', { name: 'Skip' }).click();
await page.getByRole('button', { name: 'Arm gestures without opening the app' }).click();
await page.waitForTimeout(400);
if (await page.getByRole('button', { name: 'Armed with the app closed' }).count() === 0) {
  throw new Error('Arming did not stick after native isArmed()');
}
await page.getByLabel('Tools').getByRole('button', { name: 'Moto', exact: true }).click();
await page.getByRole('button', { name: 'Camera', exact: true }).click();
await page.keyboard.press('b');
await page.waitForTimeout(250);
if (!(await page.evaluate(() => !!window.__openedCamera))) {
  throw new Error('Back tap Camera did not open the native camera');
}
await page.evaluate(() => { window.__openedCamera = false; });
await page.keyboard.press('t');
await page.waitForTimeout(250);
if (!(await page.evaluate(() => !!window.__openedCamera))) {
  throw new Error('Twist did not open the native camera');
}
console.log('PASS  native bridge arm, twist, and camera back tap');
await browser.close();
