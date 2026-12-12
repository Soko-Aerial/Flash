// Screenshots through the DevTools protocol at an exact viewport (headless --window-size has a ~500 px minimum width).
// Usage: node cdpshot.mjs <debugPort> <outDir> <width> <height> [--light|--dark] <name>=<url> ...
// Prints, per page, the viewport and document widths (equal means no horizontal overflow) and its script errors and exceptions.
const [, , port, outDir, w, hgt, ...rest] = process.argv;
const scheme = rest[0] === '--light' ? 'light' : rest[0] === '--dark' ? 'dark' : null;
const jobs = scheme ? rest.slice(1) : rest;
const { writeFile } = await import('node:fs/promises');
const list = await (await fetch(`http://127.0.0.1:${port}/json/new?about:blank`, { method: 'PUT' })).json();
const ws = new WebSocket(list.webSocketDebuggerUrl);
await new Promise((r) => ws.addEventListener('open', r, { once: true }));
let id = 0;
const pending = new Map();
const events = [];
ws.addEventListener('message', (m) => {
  const msg = JSON.parse(m.data);
  if (msg.id && pending.has(msg.id)) { pending.get(msg.id)(msg); pending.delete(msg.id); }
  else events.push(msg);
});
const send = (method, params = {}) => new Promise((r) => { const i = ++id; pending.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
await send('Page.enable');
await send('Runtime.enable');
await send('Emulation.setDeviceMetricsOverride', { width: +w, height: +hgt, deviceScaleFactor: 1, mobile: +w < 600 });
if (scheme) await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: scheme }] });
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
for (const job of jobs) {
  const [name, url] = job.split(/=(.*)/s);
  events.length = 0;
  await send('Page.navigate', { url: 'about:blank' });
  await wait(100);
  await send('Page.navigate', { url });
  await wait(2500);
  const width = (await send('Runtime.evaluate', { expression: 'innerWidth + " " + document.documentElement.scrollWidth' })).result.result.value;
  const shot = await send('Page.captureScreenshot', { format: 'png' });
  await writeFile(`${outDir}/${name}.png`, Buffer.from(shot.result.data, 'base64'));
  const errs = events.filter((e) => e.method === 'Runtime.exceptionThrown' || (e.method === 'Runtime.consoleAPICalled' && e.params.type === 'error')).map((e) => JSON.stringify(e.params).slice(0, 200));
  console.log(name, 'viewport/scrollWidth', width, 'errors', errs.length, errs.join(' | '));
}
ws.close();
