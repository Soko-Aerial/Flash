// Every sentence of the master console is the plan's own (§10.5a and its "Added in M3" table), word for word.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import strings from '../src/main/resources/master-ui/js/strings.js';

const plan = readFileSync(join(dirname(fileURLToPath(import.meta.url)), '../../../docs/plans/MASTER-MULTITENANT-PLAN.md'), 'utf8');
const section = plan.slice(plan.indexOf('### 10.5a Master console strings'), plan.indexOf('### 10.6 '));
const table = new Map();
for (const line of section.split('\n')) {
  const m = /^\| `([a-z0-9_]+)` \| (.*) \|$/.exec(line.trim());
  if (m) table.set(m[1], m[2]);
}

test('the plan table was found', () => {
  assert.ok(table.size > 60, 'rows: ' + table.size);
});

test('every console string is in the plan with the same text', () => {
  for (const [key, text] of Object.entries(strings)) {
    assert.ok(table.has(key), 'not in the plan: ' + key);
    assert.equal(text, table.get(key), key);
  }
});

test('no string carries markup', () => {
  for (const [key, text] of Object.entries(strings)) assert.doesNotMatch(text, /<[a-z/!]/i, key);
});
