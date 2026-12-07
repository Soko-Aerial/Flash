// Screenshot the Hub v3 mock with headless Chrome. Uses the Playwright already installed for design/hub-web.
// Run from the repository root:  node design/hub-v3/shots.mjs
import { createRequire } from 'node:module';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import fs from 'node:fs';

const here = path.dirname(fileURLToPath(import.meta.url));
const require = createRequire(path.join(here, '../hub-web/package.json'));
const { chromium } = require('playwright');
const out = path.join(here, 'shots');
fs.mkdirSync(out, { recursive: true });
const base = pathToFileURL(path.join(here, 'index.html')).href;

const cases = [
  ['01-fresh-light', 'st=fresh&theme=light'],
  ['02-fresh-dark', 'st=fresh&theme=dark'],
  ['03-offline-light', 'st=offline&theme=light'],
  ['04-offline-dark', 'st=offline&theme=dark'],
  ['05-trust-light', 'st=trust&theme=light&d=why'],
  ['06-never-light', 'st=never&theme=light'],
  ['07-never-dark', 'st=never&theme=dark'],
  ['08-nonews-admin-light', 'st=nonews&theme=light&role=admin'],
  ['09-removed-dark', 'st=removed&theme=dark'],
  ['10-unenrolled-light', 'st=unenrolled&theme=light'],
  ['11-person-sheet-light', 'st=fresh&theme=light&p=person:p2&d=person:p1'],
  ['12-reader-dark', 'st=fresh&theme=dark&p=reader:n1&d=status'],
  ['13-people-light', 'st=fresh&theme=light&p=people&d=departments'],
  ['14-groups-dark', 'st=fresh&theme=dark&p=groups&d=news'],
  ['15-updating-light', 'st=updating&theme=light'],
];

const browser = await chromium.launch({ channel: 'chrome' });
const page = await browser.newPage({ viewport: { width: 1720, height: 1000 }, deviceScaleFactor: 1 });
const errors = [];
page.on('pageerror', (e) => errors.push(e.message));
page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
for (const [name, q] of cases) {
  await page.goto(`${base}?${q}&noanim=1`);
  await page.waitForTimeout(350);
  await page.locator('#stage').screenshot({ path: path.join(out, `${name}.png`) });
}
await page.goto(`${base}?st=fresh&theme=light&noanim=1`);
await page.screenshot({ path: path.join(out, '00-full-page-light.png'), fullPage: true });
await page.goto(`${base}?st=fresh&theme=dark&noanim=1`);
await page.screenshot({ path: path.join(out, '00-full-page-dark.png'), fullPage: true });
await browser.close();
console.log(errors.length ? 'ERRORS:\n' + errors.join('\n') : 'no console errors');
