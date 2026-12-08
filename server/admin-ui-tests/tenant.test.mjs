// M2 §6.1/§6.1a: a console published under a base path (one organisation of a master, `/o/<slug>/console`) must send its API
// calls under that base and keep its browser storage apart from every other organisation on the same origin. A standalone
// console (`/admin`) keeps today's names, so existing theme choices and step-up keys survive.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';
import { consoleBase, apiBase, storageName, DEFAULT_BASE } from '../src/main/resources/admin-ui/js/tenant.js';
import { createApi } from '../src/main/resources/admin-ui/js/api.js';

const uiRoot = resolve(dirname(fileURLToPath(import.meta.url)), '../src/main/resources/admin-ui');

function docWithBase(base) {
  const attrs = base === undefined ? {} : { 'data-base': base };
  return {
    documentElement: {
      dataset: base === undefined ? {} : { base },
      getAttribute: (name) => (name in attrs ? attrs[name] : null),
      setAttribute: (name, value) => { attrs[name] = value; },
      attrs,
    },
  };
}

function withDocument(doc, fn) {
  const had = Object.prototype.hasOwnProperty.call(globalThis, 'document');
  const before = globalThis.document;
  globalThis.document = doc;
  try {
    return fn();
  } finally {
    if (had) globalThis.document = before;
    else delete globalThis.document;
  }
}

test('the base comes from <html data-base>, and anything missing or malformed falls back to /admin', () => {
  assert.equal(consoleBase(docWithBase('/o/acme/console')), '/o/acme/console');
  assert.equal(consoleBase(docWithBase('/admin')), '/admin');
  assert.equal(consoleBase(docWithBase(undefined)), DEFAULT_BASE);
  assert.equal(consoleBase(undefined), DEFAULT_BASE);
  for (const bad of ['', '/', '/o/acme/', 'o/acme', '/O/Acme', '//evil.example', 'https://evil.example', '/o/acme/../x', '/o/a"b']) {
    assert.equal(consoleBase(docWithBase(bad)), DEFAULT_BASE, bad);
  }
});

test('with data-base="/o/acme/console" every API call goes to /o/acme/console/api/v1/...', async () => {
  const calls = [];
  const fetchImpl = async (url) => {
    calls.push(url);
    return { ok: true, status: 200, headers: new Headers(), text: async () => '{}' };
  };
  // The DEFAULT base of createApi is read from the document, exactly as app.js uses it (it passes no base).
  const api = withDocument(docWithBase('/o/acme/console'), () => createApi({ fetchImpl, getCsrf: () => 't' }));
  await api.get('/overview');
  await api.post('/invites', { a: 1 });
  assert.deepEqual(calls.map((u) => u.split('?')[0]), ['/o/acme/console/api/v1/overview', '/o/acme/console/api/v1/invites']);

  const standalone = [];
  await createApi({ fetchImpl: async (url) => { standalone.push(url); return { ok: true, status: 200, headers: new Headers(), text: async () => '{}' }; } }).get('/x');
  assert.ok(standalone[0].startsWith('/admin/api/v1/x'), 'no document: the standalone base');
  assert.equal(apiBase('/o/beta/console'), '/o/beta/console/api/v1');
});

test('storage names are unchanged at /admin and carry the base anywhere else', () => {
  assert.equal(storageName('flash.hub.theme', '/admin'), 'flash.hub.theme');
  assert.equal(storageName('flash-hub-console', '/admin'), 'flash-hub-console');
  const a = storageName('flash-hub-console', '/o/acme/console');
  const b = storageName('flash-hub-console', '/o/beta/console');
  assert.notEqual(a, b, 'two organisations never share the step-up key database');
  assert.notEqual(a, 'flash-hub-console');
});

test('theme-boot.js reads the same per-base theme key as theme.js', () => {
  const src = readFileSync(join(uiRoot, 'js/theme-boot.js'), 'utf8');
  for (const base of ['/admin', '/o/acme/console', 'not a base']) {
    const doc = docWithBase(base);
    const read = [];
    const localStorage = { getItem: (k) => { read.push(k); return 'dark'; } };
    vm.runInNewContext(src, { document: doc, window: { localStorage } });
    const expected = base === 'not a base' ? 'flash.hub.theme' : storageName('flash.hub.theme', base);
    assert.deepEqual(read, [expected], base);
    assert.equal(doc.documentElement.attrs['data-theme'], 'dark');
  }
});

function walk(dir) {
  return readdirSync(dir).flatMap((f) => {
    const p = join(dir, f);
    return statSync(p).isDirectory() ? walk(p) : [p];
  });
}

test('no console file names a root-absolute /admin/ URL (it would escape a tenant base)', () => {
  // Finding A10 of the M0 inventory: API paths such as '/admins/me' are relative to the API base and are fine; '/admin/' is not.
  const offences = [];
  for (const file of walk(uiRoot)) {
    if (!/\.(js|html|css)$/.test(file)) continue;
    const text = readFileSync(file, 'utf8');
    for (const m of text.matchAll(/["'(]\/admin\//g)) offences.push(`${file.slice(uiRoot.length)}: ${m[0]}`);
  }
  assert.deepEqual(offences, []);
  const html = readFileSync(join(uiRoot, 'index.html'), 'utf8');
  for (const m of html.matchAll(/\s(?:href|src)="([^"]+)"/g)) {
    assert.ok(m[1].startsWith('ui/'), `index.html loads ${m[1]} relative to the shell`);
  }
});
