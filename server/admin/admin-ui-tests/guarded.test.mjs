// §10.1: a SIMPLE console has no step-up (the hub answers 404 on /stepup/*), so `guarded` performs the action with the session and CSRF
// alone; a FULL console still asks for the step-up first. The profile is read on every call, so one module serves both cases here.
import test from 'node:test';
import assert from 'node:assert/strict';
import { installFakeDocument } from './fakedom.mjs';

installFakeDocument();
const dataset = {};
globalThis.document.documentElement = { dataset };
globalThis.document.body = globalThis.document.createElement('body');
const calls = [];
globalThis.fetch = async (url, init) => {
  calls.push([init.method, String(url)]);
  throw new Error('no network in this test');
};
const { guarded } = await import('../src/main/resources/admin-ui/js/app.js');

test('SIMPLE: the action runs at once, with no step-up id and no request to /stepup', async () => {
  dataset.profile = 'simple';
  calls.length = 0;
  const seen = [];
  const result = await guarded('admin.create', 'invite:member', async (id) => {
    seen.push(id);
    return 'done';
  });
  assert.equal(result, 'done');
  assert.deepEqual(seen, [undefined]);
  assert.deepEqual(calls, []);
});

test('SIMPLE: a refused action still reaches the caller when it asks for the error', async () => {
  dataset.profile = 'simple';
  await assert.rejects(guarded('settings.change', 'x', async () => { throw new Error('refused'); }, { rethrow: true }), /refused/);
});

test('FULL: the step-up comes first, so without a browser key the action never runs', async () => {
  dataset.profile = 'full';
  let ran = false;
  const result = await guarded('admin.create', 'invite:member', async () => {
    ran = true;
    return 'done';
  });
  assert.equal(ran, false);
  assert.equal(result, undefined);
  delete dataset.profile;
  ran = false;
  await guarded('admin.create', 'invite:member', async () => {
    ran = true;
  });
  assert.equal(ran, false, 'a shell with no data-profile is FULL');
});
