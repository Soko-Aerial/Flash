// The server serves only the shared files it lists (MasterConsoleWeb.SHARED). Every shared file the console imports, and every
// file those import in turn, must be on that list, or the console breaks in the browser while every unit test passes.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, dirname, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const MASTER_UI = join(here, '../src/main/resources/master-ui');
const ADMIN_UI = join(here, '../../admin/src/main/resources/admin-ui');
const web = readFileSync(join(here, '../src/main/kotlin/com/transfer/flash/server/master/MasterConsoleWeb.kt'), 'utf8');
const SHARED = new Set([...web.slice(web.indexOf('val SHARED')).split('\n')[0].matchAll(/"([^"]+)"/g)].map((m) => m[1]));
const IMPORT = /(?:^|\n)\s*import\s[^'"]*['"]([^'"]+)['"]/g;
const LINK = /(?:href|src)="([^"]+)"/g;

function files(dir) {
  return readdirSync(dir).flatMap((n) => (statSync(join(dir, n)).isDirectory() ? files(join(dir, n)) : [join(dir, n)]));
}

/** Shared paths reached from the console: the html's links, the console's imports, and the shared files' own imports. */
function reachedShared() {
  const reached = new Set();
  const queue = [];
  const html = readFileSync(join(MASTER_UI, 'index.html'), 'utf8');
  for (const [, href] of html.matchAll(LINK)) if (href.startsWith('ui/shared/')) queue.push(href.slice('ui/shared/'.length));
  for (const f of files(join(MASTER_UI, 'js'))) {
    for (const [, spec] of readFileSync(f, 'utf8').matchAll(IMPORT)) {
      const target = resolve(dirname(f), spec);
      const rel = relative(join(MASTER_UI, 'shared'), target).replaceAll('\\', '/');
      if (!rel.startsWith('..')) queue.push(rel);
    }
  }
  while (queue.length) {
    const rel = queue.pop();
    if (reached.has(rel)) continue;
    reached.add(rel);
    if (!rel.endsWith('.js')) continue;
    const file = join(ADMIN_UI, rel);
    for (const [, spec] of readFileSync(file, 'utf8').matchAll(IMPORT)) {
      queue.push(relative(ADMIN_UI, resolve(dirname(file), spec)).replaceAll('\\', '/'));
    }
  }
  return reached;
}

test('the shared list was read from the server', () => {
  assert.ok(SHARED.has('js/dom.js'), [...SHARED].join(','));
});

test('every shared file the console reaches is served', () => {
  const missing = [...reachedShared()].filter((p) => !SHARED.has(p));
  assert.deepEqual(missing, []);
});

test('every served shared file exists and is used', () => {
  const reached = reachedShared();
  for (const p of SHARED) {
    assert.ok(statSync(join(ADMIN_UI, p)).isFile(), p);
    assert.ok(reached.has(p), 'served but never loaded: ' + p);
  }
});

test('the console has no inline script, style attribute or outside origin', () => {
  for (const f of files(MASTER_UI)) {
    const text = readFileSync(f, 'utf8');
    assert.doesNotMatch(text, /innerHTML|outerHTML|insertAdjacentHTML|document\.write|eval\(|new Function/, f);
    assert.doesNotMatch(text, /https?:\/\/(?!www\.w3\.org)/, f);
    if (f.endsWith('.html')) {
      assert.doesNotMatch(text, /<script>(?!\s*<\/script>)|<script(?![^>]*\bsrc=)[^>]*>[^<]/, f);
      assert.doesNotMatch(text, /\sstyle=|\son[a-z]+=/i, f);
    }
  }
});
