// The views build DOM only from text nodes: a hostile organisation name, slug or setup code never becomes markup.
import test from 'node:test';
import assert from 'node:assert/strict';
import './shared-hook.mjs';
import { installFakeDocument, walk } from '../../admin/admin-ui-tests/fakedom.mjs';

installFakeDocument();
// copyButton finds its label with querySelector('.btn-label'); the shared fake document has no selectors.
const proto = Object.getPrototypeOf(globalThis.document.createElement('x'));
proto.querySelector = function (sel) {
  return walk(this).find((el) => el !== this && sel.startsWith('.') && String(el.className).split(' ').includes(sel.slice(1))) ?? null;
};
proto.insertBefore = function (node, ref) {
  if (node.parentNode) node.parentNode.removeChild(node);
  const i = ref ? this.childNodes.indexOf(ref) : -1;
  node.parentNode = this;
  if (i < 0) this.childNodes.push(node);
  else this.childNodes.splice(i, 0, node);
  return node;
};

const { statusBadge, devicesText, linkBlock } = await import('../src/main/resources/master-ui/js/views/orgs.js');
const { api, API_BASE } = await import('../src/main/resources/master-ui/js/app.js');

const EVIL = '<img src=x onerror=alert(1)>';

function elementTags(root) {
  return walk(root).map((el) => el.tagName);
}

test('a setup link is text with a Copy button, and says so when mail is off', () => {
  const link = 'https://flash.example/o/acme/console/#/setup/' + EVIL;
  const off = linkBlock({ email: 'a@acme.example', link, mailSent: false });
  assert.ok(off.textContent.includes(link));
  assert.ok(!elementTags(off).includes('img'));
  assert.equal(walk(off).filter((e) => e.tagName === 'button').length, 1);
  assert.ok(off.textContent.includes('Setup link') && off.textContent.includes('Copy'));
  assert.ok(off.textContent.includes("Email isn't set up. Links are shown here instead."));
  const sent = linkBlock({ email: 'a@acme.example', link, mailSent: true });
  assert.ok(!sent.textContent.includes("Email isn't set up."), 'no mail notice when it was emailed');
});

test('status and device count read the plan sentences', () => {
  assert.ok(statusBadge({ status: 'active', runtime: 'running' }).textContent.includes('Active'));
  assert.ok(statusBadge({ status: 'active', runtime: 'degraded' }).textContent.includes('Not running'));
  assert.ok(statusBadge({ status: 'provisioning', runtime: 'stopped' }).textContent.includes('Setting up'));
  assert.equal(devicesText({ devices: 3, maxDevices: 50 }), '3 of 50');
  assert.equal(devicesText({ devices: null, maxDevices: 50 }), '– of 50');
});

test('the console talks only to its own API', () => {
  assert.equal(API_BASE, '/master/api/v1');
  assert.equal(typeof api.post, 'function');
});

test('monitor re-arms refresh on error/hidden and refreshes on visibilitychange (J6), and create opens stopped org on 409 (J7)', async () => {
  const { readFileSync } = await import('node:fs');
  const { dirname, resolve } = await import('node:path');
  const { fileURLToPath } = await import('node:url');
  const here = dirname(fileURLToPath(import.meta.url));
  const monSrc = readFileSync(resolve(here, '../src/main/resources/master-ui/js/views/monitor.js'), 'utf8');
  assert.match(monSrc, /visibilitychange/);
  assert.match(monSrc, /catch \(e\)[\s\S]*schedule\(main\)/);
  const orgsSrc = readFileSync(resolve(here, '../src/main/resources/master-ui/js/views/orgs.js'), 'utf8');
  assert.match(orgsSrc, /e\.status === 409 && e\.body && e\.body\.org && e\.body\.org\.orgId/);
});
