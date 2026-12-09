import test from 'node:test';
import assert from 'node:assert/strict';
import { parseHash } from '../../admin/src/main/resources/admin-ui/js/router.js';
import { route, statusOf, isListed, fieldOf, slugPreview, auditPaging } from '../src/main/resources/master-ui/js/model.js';
import strings from '../src/main/resources/master-ui/js/strings.js';

const r = (hash) => route(parseHash(hash));

test('routes', () => {
  assert.deepEqual(r(''), { view: 'orgs' });
  assert.deepEqual(r('#/orgs'), { view: 'orgs' });
  assert.deepEqual(r('#/orgs/new'), { view: 'new' });
  assert.deepEqual(r('#/orgs/42'), { view: 'org', id: '42' });
  assert.deepEqual(r('#/audit'), { view: 'audit', page: 1 });
  assert.deepEqual(r('#/audit?page=3'), { view: 'audit', page: 3 });
});

test('a hostile or malformed route falls back to the list or the first page', () => {
  for (const h of ['#/orgs/0', '#/orgs/-1', '#/orgs/1e3', '#/orgs/..%2F', '#/orgs/12345678901234567890', '#/master', '#/%3Cscript%3E']) {
    assert.deepEqual(r(h), { view: 'orgs' }, h);
  }
  for (const p of ['0', '-2', 'x', '']) assert.deepEqual(r('#/audit?page=' + p), { view: 'audit', page: 1 }, p);
});

const org = (o) => ({ status: 'active', runtime: 'running', listingAllowed: false, listedByOrg: false, ...o });

test('status: setting up, suspended, not running, active', () => {
  assert.deepEqual(statusOf(org({ status: 'provisioning', runtime: 'stopped' })), { key: 'm_status_provisioning', tone: 'warn' });
  assert.deepEqual(statusOf(org({ status: 'suspended', runtime: 'stopped' })), { key: 'm_status_suspended', tone: 'bad' });
  assert.deepEqual(statusOf(org({ runtime: 'degraded' })), { key: 'm_status_degraded', tone: 'bad' });
  assert.deepEqual(statusOf(org({ runtime: 'stopped' })), { key: 'm_status_degraded', tone: 'bad' });
  assert.deepEqual(statusOf(org({})), { key: 'm_status_active', tone: 'ok' });
});

test('listed only with both switches on and the organisation active', () => {
  assert.equal(isListed(org({ listingAllowed: true, listedByOrg: true })), true);
  assert.equal(isListed(org({ listingAllowed: true })), false);
  assert.equal(isListed(org({ listedByOrg: true })), false);
  assert.equal(isListed(org({ listingAllowed: true, listedByOrg: true, status: 'suspended' })), false);
});

test('each refusal of the create form lands on its field', () => {
  assert.equal(fieldOf(strings.m_slug_format), 'slug');
  assert.equal(fieldOf(strings.m_slug_reserved), 'slug');
  assert.equal(fieldOf(strings.m_slug_taken), 'slug');
  assert.equal(fieldOf(strings.m_name_required), 'displayName');
  assert.equal(fieldOf(strings.m_name_too_long), 'displayName');
  assert.equal(fieldOf(strings.m_max_devices_range), 'maxDevices');
  assert.equal(fieldOf(strings.email_invalid), 'adminEmail');
  assert.equal(fieldOf(strings.admins_email_taken), 'adminEmail');
  assert.equal(fieldOf('Something else.'), null);
  assert.equal(fieldOf(undefined), null);
});

test('slug preview', () => {
  assert.equal(slugPreview('  Acme '), 'acme');
  assert.equal(slugPreview(null), '');
});

test('audit paging', () => {
  assert.deepEqual(auditPaging(1, 50, 0), { offset: 0, hasNewer: false, hasOlder: false });
  assert.deepEqual(auditPaging(1, 50, 50), { offset: 0, hasNewer: false, hasOlder: false });
  assert.deepEqual(auditPaging(1, 50, 51), { offset: 0, hasNewer: false, hasOlder: true });
  assert.deepEqual(auditPaging(2, 50, 101), { offset: 50, hasNewer: true, hasOlder: true });
  assert.deepEqual(auditPaging(3, 50, 101), { offset: 100, hasNewer: true, hasOlder: false });
});
