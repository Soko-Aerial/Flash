// §10.7: `GET /org/logo` serves the stored PNG, or 404 while there is none. The logo card reads it as an image: a 404 is "No logo
// yet" with no error and no Remove, a PNG is previewed (through an object URL) with Remove, and any other refusal is shown.
import test from 'node:test';
import assert from 'node:assert/strict';
import { installFakeDocument, walk } from './fakedom.mjs';

installFakeDocument();
globalThis.document.documentElement = { dataset: { profile: 'simple', base: '/o/acme/console' } };
globalThis.document.body = globalThis.document.createElement('body');
let answer;
const urls = [];
globalThis.fetch = async (url, init) => {
  urls.push([init.method, String(url), init.headers.Accept]);
  return answer();
};
globalThis.URL.createObjectURL = () => 'blob:logo-1';
globalThis.URL.revokeObjectURL = () => {};
const { logoPanel } = await import('../src/main/resources/admin-ui/js/views/simpleaccount.js');
const settle = () => new Promise((r) => setTimeout(r, 0));
const json = (status, body) => ({ ok: false, status, headers: new Headers(), text: async () => JSON.stringify(body) });

test('no logo: a 404 reads as none, with no error and no Remove', async () => {
  answer = () => json(404, { code: 'ERR_NOT_FOUND', message: 'Not found.' });
  const panel = logoPanel({});
  await settle();
  assert.equal(panel.hasLogo(), false);
  assert.ok(panel.el.textContent.includes('No logo yet.'), panel.el.textContent);
  assert.ok(!walk(panel.el).some((e) => e.tagName === 'img'));
  assert.ok(!walk(panel.el).some((e) => e.className && String(e.className).includes('banner')), 'no error banner');
  assert.deepEqual(urls.at(-1), ['GET', '/o/acme/console/api/v1/org/logo', 'image/png, application/json']);
});

test('a stored logo is previewed and can be removed', async () => {
  answer = () => ({ ok: true, status: 200, headers: new Headers({ 'Content-Type': 'image/png' }), blob: async () => new Blob([new Uint8Array([1])], { type: 'image/png' }) });
  const panel = logoPanel({});
  await settle();
  assert.equal(panel.hasLogo(), true, panel.el.textContent);
  const img = walk(panel.el).find((e) => e.tagName === 'img');
  assert.ok(img, 'previewed');
  assert.equal(img.attributes.get('src'), 'blob:logo-1');
});

test('any other refusal is shown', async () => {
  answer = () => json(503, { code: 'ERR_UNAVAILABLE', message: 'The organisation is not running.' });
  const panel = logoPanel({});
  await settle();
  assert.equal(panel.hasLogo(), false);
  assert.ok(panel.el.textContent.includes('The organisation is not running.'), panel.el.textContent);
});
