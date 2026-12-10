import test from 'node:test';
import assert from 'node:assert/strict';
import { parseHash } from '../../admin/src/main/resources/admin-ui/js/router.js';
import { route, statusOf, isListed, fieldOf, slugPreview, auditPaging, attentionItems, percentOf, daysLeft, usageTone } from '../src/main/resources/master-ui/js/model.js';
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

test('the monitoring route and its arithmetic', () => {
  assert.deepEqual(r('#/monitor'), { view: 'monitor' });
  assert.equal(percentOf(45, 50), 90);
  assert.equal(percentOf(1, 0), null);
  assert.equal(percentOf(null, 10), null);
  assert.equal(daysLeft(10 * 86_400_000 + 5, 0), 10);
  assert.equal(daysLeft(null, 0), null);
  assert.deepEqual([null, 10, 70, 89, 90].map(usageTone), ['neutral', 'ok', 'warn', 'warn', 'bad']);
});

test('needs attention: worst first, nothing for a healthy master, every key has a sentence', () => {
  const day = 86_400_000;
  const ok = { orgId: 1, displayName: 'Acme', status: 'active', runtime: 'running', answers: true, maxDevices: 100, activeDevices: 10, waitingToJoin: 0, delegationValidToMs: 80 * day };
  const healthy = { host: { heapUsedBytes: 10, heapMaxBytes: 100, diskFreeBytes: 50, diskTotalBytes: 100 }, database: { connections: 5, maxConnections: 100 }, mail: { configured: true, failed: 0 }, orgs: [ok] };
  assert.deepEqual(attentionItems(healthy, 0), []);
  assert.deepEqual(attentionItems(null, 0), []);

  const sick = {
    host: { heapUsedBytes: 90, heapMaxBytes: 100, diskFreeBytes: 5, diskTotalBytes: 100 },
    database: { connections: 85, maxConnections: 100 },
    mail: { configured: true, failed: 2 },
    orgs: [
      { ...ok, displayName: 'Waiting', waitingToJoin: 3 },
      { ...ok, displayName: 'Full', activeDevices: 95 },
      { ...ok, displayName: 'Expiring', delegationValidToMs: 5 * day },
      { ...ok, displayName: 'Late', delegationValidToMs: 15 * day },
      { ...ok, displayName: 'Down', runtime: 'degraded', waitingToJoin: 9 },
      { ...ok, displayName: 'Quiet', answers: false },
      { ...ok, displayName: 'New', status: 'provisioning', runtime: 'stopped' },
      { ...ok, displayName: 'Paused', status: 'suspended', runtime: 'stopped' },
    ],
  };
  const items = attentionItems(sick, 0);
  assert.deepEqual(items.map((i) => i.tone), [...items.map((i) => i.tone)].sort((a, b) => ['bad', 'warn', 'info'].indexOf(a) - ['bad', 'warn', 'info'].indexOf(b)), 'worst first');
  const keys = items.map((i) => i.key + ':' + (i.params.org || ''));
  for (const k of ['m_att_not_running:Down', 'm_att_not_answering:Quiet', 'm_att_delegation:Expiring', 'm_att_delegation:Late', 'm_att_devices:Full', 'm_att_waiting:Waiting', 'm_att_provisioning:New', 'm_att_heap:', 'm_att_disk:', 'm_att_db:', 'm_att_mail_failed:']) {
    assert.ok(keys.includes(k), k);
  }
  assert.ok(!keys.some((k) => k.endsWith(':Paused')), 'a suspended organisation is not an alarm');
  assert.ok(!keys.includes('m_att_waiting:Down'), 'a hub that is down reports only that');
  assert.equal(items.find((i) => i.params.org === 'Expiring').tone, 'bad');
  assert.equal(items.find((i) => i.params.org === 'Late').tone, 'warn');
  for (const i of items) assert.equal(typeof strings[i.key], 'string', i.key);
});
