// Loads generated game pages in headless Chromium, simulates input and reports what happened.
// Usage: node tools/gamekit-check.mjs page1.html page2.html ...   (prints one JSON line per page)
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const browser = await chromium.launch();
for (const file of process.argv.slice(2)) {
  const page = await browser.newPage({ viewport: { width: 400, height: 700 } });
  const requests = [];
  // Count only requests that actually reached the network (CSP-blocked ones fail with 'csp').
  page.on('response', (r) => { if (!r.url().startsWith('file:') && !r.url().startsWith('data:')) requests.push(r.url()); });
  const out = { file, ok: false };
  try {
    await page.goto('file://' + file, { timeout: 8000 });
    await page.waitForFunction(() => window.__senfo, null, { timeout: 4000 });
    // let it run, tilt right, tap a few times
    await page.waitForTimeout(400);
    await page.evaluate(() => window.senfoTilt(0.9, 0));
    for (let i = 0; i < 3; i++) { await page.mouse.click(200, 600); await page.waitForTimeout(150); }
    await page.evaluate(() => window.__senfoStep(600, 0.016));
    const r = await page.evaluate(() => ({
      frame: window.__senfo.frame, score: window.__senfo.score, sprites: window.__senfo.sprites.length,
      over: window.__senfo._over, error: window.__senfo._error, events: (window.__senfoEvents || []).map((e) => e.type),
    }));
    Object.assign(out, r, { ok: true, requests });
    if (process.env.SHOT_DIR) await page.screenshot({ path: process.env.SHOT_DIR + '/' + file.split('/').pop().replace('.html', '.png') });
  } catch (e) {
    out.error = String(e.message || e).slice(0, 200);
  }
  console.log(JSON.stringify(out));
  await page.close();
}
await browser.close();
