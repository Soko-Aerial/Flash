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

const { statusBadge, devicesText, setupBlock } = await import('../src/main/resources/master-ui/js/views/orgs.js');
const { api, API_BASE } = await import('../src/main/resources/master-ui/js/app.js');

const EVIL = '<img src=x onerror=alert(1)>';

function elementTags(root) {
  return walk(root).map((el) => el.tagName);
}

test('the setup address and code are text, each with a Copy button', () => {
  const el = setupBlock({ address: 'https://flash.example/o/acme/console/#/setup' + EVIL, code: EVIL });
  assert.ok(el.textContent.includes(EVIL));
  assert.ok(!elementTags(el).includes('img'));
  assert.equal(walk(el).filter((e) => e.tagName === 'button').length, 2);
  assert.ok(el.textContent.includes('Setup address') && el.textContent.includes('Setup code') && el.textContent.includes('Copy'));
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
