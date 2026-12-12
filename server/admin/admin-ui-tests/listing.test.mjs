import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { listingAvailable, listingRow, codePoints, cleanDescription, descriptionProblem, listingChanges } from '../src/main/resources/admin-ui/js/listing.js';
import en from '../src/main/resources/admin-ui/js/strings/en.js';

const here = dirname(fileURLToPath(import.meta.url));
const routes = readFileSync(resolve(here, '../src/main/kotlin/com/transfer/flash/server/admin/OrgListingAdminRoutes.kt'), 'utf8');
const views = resolve(here, '../src/main/resources/admin-ui/js/views');

const state = (allowedByMaster, listedByOrg, description = '') => ({
  allowedByMaster, listedByOrg, active: true, visible: allowedByMaster && listedByOrg, description, maxDescriptionChars: 280,
});

test('a standalone hub hides the card and any other failure does not', () => {
  assert.equal(listingAvailable({ status: 404 }), false);
  assert.equal(listingAvailable({ status: 500 }), true);
  assert.equal(listingAvailable({ status: 0, code: 'ERR_NETWORK' }), true);
  assert.equal(listingAvailable(null), true);
});

test('the four switch combinations', () => {
  assert.deepEqual(listingRow(state(true, true)), { checked: true, disabled: false, note: 'settings.listing.help', visible: true });
  assert.deepEqual(listingRow(state(true, false)), { checked: false, disabled: false, note: 'settings.listing.help', visible: false });
  assert.deepEqual(listingRow(state(false, true)), { checked: true, disabled: true, note: 'settings.listing.blocked', visible: false });
  assert.deepEqual(listingRow(state(false, false)), { checked: false, disabled: true, note: 'settings.listing.blocked', visible: false });
});

test('the browser cleans a description the way OrgDescription.clean does', () => {
  // The same cases as OrgDescriptionTest in :server:foundation.
  assert.equal(cleanDescription('  Builders\tof   things.\r\n\nSince 1990.  '), 'Builders of things. Since 1990.');
  assert.equal(cleanDescription(' \n\t '), '');
  assert.equal(cleanDescription('a‮b⁦c​ \u0007def﻿‏'), 'abc def');
  assert.equal(cleanDescription('é'), 'é');
  assert.equal(cleanDescription('a\ud83db'), 'ab');
  assert.equal(cleanDescription('  ' + 'x'.repeat(280) + '​​  '), 'x'.repeat(280));
  const once = cleanDescription(' A  b\n');
  assert.equal(cleanDescription(once), once);
});

test('the limit counts code points after cleaning, inclusive', () => {
  assert.equal(codePoints('\u{1F600}'.repeat(280)), 280);
  assert.equal(descriptionProblem('\u{1F600}'.repeat(280), 280), null);
  assert.equal(descriptionProblem('\u{1F600}'.repeat(281), 280), 'settings.listing.description.tooLong');
  assert.equal(descriptionProblem('   ' + 'x'.repeat(280) + '   ', 280), null, 'spaces the hub trims do not count');
});

test('only what changed is sent, and the organisation switch only when the operator allows listing', () => {
  assert.deepEqual(listingChanges(state(true, false, 'Same.'), false, ' Same. '), []);
  assert.deepEqual(listingChanges(state(true, false, 'Same.'), true, 'Same.'), [
    { path: '/org/listing', body: { listed: true }, target: 'org.listed=true' },
  ]);
  assert.deepEqual(listingChanges(state(false, false, ''), true, 'New line'), [
    { path: '/org/description', body: { description: 'New line' }, target: 'org.description=New line' },
  ], 'a disabled switch is never sent');
  assert.deepEqual(listingChanges(state(true, true, 'Old'), false, 'New').map((c) => c.path), ['/org/listing', '/org/description']);
});

test('the confirmation targets are the ones the hub checks', () => {
  assert.match(routes, /fun listed\(listed: Boolean\) = "org\.listed=\$listed"/);
  assert.match(routes, /fun description\(text: String\) = "org\.description=\$text"/);
  assert.match(routes, /OrgListingTargets\.description\(b\.description\)/, 'the hub confirms the text as sent, not as cleaned');
});

test('every string the card uses exists', () => {
  for (const k of ['label', 'help', 'blocked', 'state.listed', 'state.hidden', 'description', 'description.hint', 'description.count',
    'description.tooLong', 'save', 'unchanged', 'saved', 'unavailable', 'title']) {
    assert.ok(en['settings.listing.' + k], k);
  }
  assert.equal(en['settings.listing.label'], 'Show {org} in the Flash organisation list');
  assert.equal(en['settings.listing.help'], 'People can find {org} in the Flash app and ask to join. You accept or reject each request.');
  assert.equal(en['settings.listing.blocked'], 'Listing is turned off for {org} by the Flash operator.');
});

test('a switch is the label element itself: no view reads .el or .input from one', () => {
  // switchInput returns the <label>; f68e29bc read `.el` (nothing rendered) and `.input.checked` (Save threw).
  for (const f of readdirSync(views).filter((n) => n.endsWith('.js'))) {
    const src = readFileSync(join(views, f), 'utf8');
    for (const m of src.matchAll(/const (\w+) = switchInput\(/g)) {
      assert.doesNotMatch(src, new RegExp('\\b' + m[1] + '\\.(el|input)\\b'), f + ': ' + m[1]);
    }
  }
});
