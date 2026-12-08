import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { installFakeDocument, walk } from './fakedom.mjs';
import en from '../src/main/resources/admin-ui/js/strings/en.js';

installFakeDocument();
globalThis.window = globalThis.window || { addEventListener() {}, removeEventListener() {}, location: { hash: '' } };
globalThis.localStorage = globalThis.localStorage || { getItem() { return null; }, setItem() {}, removeItem() {} };

const { renderNameLockControls } = await import('../src/main/resources/admin-ui/js/views/devices.js');
const root = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'src', 'main', 'resources', 'admin-ui', 'js');
const devicesSource = fs.readFileSync(path.join(root, 'views', 'devices.js'), 'utf8');

test('name-lock strings exist in en.js', () => {
  assert.equal(en['devices.nameLocked.badge'], 'Locked by admin');
  assert.equal(en['devices.nameLocked.unlock'], 'Unlock name');
  assert.ok(en['devices.nameLocked.unlocked'] && en['devices.nameLocked.unlocked'].length > 0);
});

test('devices view raises rename maxlength to 128, wires unlock-name, and avoids innerHTML', () => {
  assert.ok(devicesSource.includes('maxlength: 128'));
  assert.ok(!devicesSource.includes('maxlength: 64'));
  assert.ok(devicesSource.includes("'/unlock-name'"));
  assert.ok(!devicesSource.includes('innerHTML'));
  assert.ok(!devicesSource.includes('outerHTML'));
  assert.ok(!devicesSource.includes('dangerouslySetInnerHTML'));
});

test('renderNameLockControls renders badge and unlock button only when nameLocked is true', () => {
  assert.equal(renderNameLockControls(null), null);
  assert.equal(renderNameLockControls({ deviceId: 'dev-1', nameLocked: false }), null);

  let unlocked = false;
  const el = renderNameLockControls(
    { deviceId: 'dev-1', nameLocked: true },
    { onUnlock: () => { unlocked = true; } },
  );
  assert.ok(el, 'locked device renders lock controls');
  assert.ok(el.textContent.includes('Locked by admin'));
  assert.ok(el.textContent.includes('Unlock name'));

  const nodes = walk(el);
  const btn = nodes.find((n) => n.tagName === 'button');
  assert.ok(btn, 'unlock button exists');
  for (const fn of btn.listeners.get('click') ?? []) fn({ target: btn });
  assert.equal(unlocked, true);
});
