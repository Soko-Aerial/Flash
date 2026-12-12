// Stream C (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5, §5.2): the Cloudflare page, the Organisations tile and warnings, and an
// organisation's "Internet calls" card. The arithmetic is pure; the pages are rendered against a stubbed API with hostile text.
// Written without a build, not run (no node session was allowed when it was written).
import test from 'node:test';
import assert from 'node:assert/strict';
import './shared-hook.mjs';
import { installFakeDocument, walk } from '../../admin/admin-ui-tests/fakedom.mjs';
import { parseHash } from '../../admin/src/main/resources/admin-ui/js/router.js';
import { route, cfGb, cfPercent, cfOverageUsd, cfWarnings, cfAssignRequest, cfFieldOf } from '../src/main/resources/master-ui/js/model.js';
import strings from '../src/main/resources/master-ui/js/strings.js';

installFakeDocument();
globalThis.document.body = globalThis.document.createElement('body');
const proto = Object.getPrototypeOf(globalThis.document.createElement('x'));
proto.querySelector = function (sel) {
  return walk(this).find((el) => el !== this && sel.startsWith('.') && String(el.className).split(' ').includes(sel.slice(1))) ?? null;
};
proto.focus = function () {};
proto.remove = function () {
  if (this.parentNode) this.parentNode.removeChild(this);
};
proto.removeAttribute = function (k) {
  this.attributes.delete(k);
};
Object.defineProperty(proto, 'classList', {
  get() {
    const el = this;
    const names = () => String(el.className).split(' ').filter(Boolean);
    return { add: (c) => { el.className = [...names(), c].join(' '); }, remove: (c) => { el.className = names().filter((x) => x !== c).join(' '); }, contains: (c) => names().includes(c) };
  },
});

const EVIL = '<img src=x onerror=alert(1)>';
const requests = [];
let answers = {};
globalThis.fetch = async (url, init) => {
  const path = String(url).replace('/master/api/v1', '');
  requests.push([init.method, path, init.body]);
  const body = answers[init.method + ' ' + path];
  return {
    ok: body !== undefined,
    status: body !== undefined ? 200 : 404,
    headers: { get: () => null },
    text: async () => JSON.stringify(body ?? { code: 'ERR_NOT_FOUND', message: 'no stub' }),
  };
};

const { cloudflareView, cloudflareSummary } = await import('../src/main/resources/master-ui/js/views/cloudflare.js');
const { orgView } = await import('../src/main/resources/master-ui/js/views/org.js');
const settle = () => new Promise((r) => setTimeout(r, 0));

const account = (over = {}) => ({
  cfId: 1, label: 'Pool ' + EVIL, accountIdShort: '01234567', active: true, includedGb: 1000, warnPercent: 80,
  lastCheckAtMs: null, lastCheckError: null, egressBytes: 812_400_000_000, ingressBytes: 1, percentUsed: 81, warn: true,
  otherEgressBytes: 5_000_000_000, orgs: [{ orgId: 3, slug: 'acme', displayName: 'Acme ' + EVIL, role: 'primary', egressBytes: 807_400_000_000, ingressBytes: 0 }],
  ...over,
});

test('#/cloudflare is the Cloudflare page', () => {
  assert.deepEqual(route(parseHash('#/cloudflare')), { view: 'cloudflare' });
  assert.deepEqual(route(parseHash('#/cloudflare/7')), { view: 'cloudflare' });
});

test('GB are decimal, the percent rounds down, and the estimate is max(0, egress - included) x 0.05 USD', () => {
  assert.equal(cfGb(812_400_000_000), '812.4');
  assert.equal(cfGb(0), '0.0');
  assert.equal(cfGb(-5), '0.0');
  assert.equal(cfPercent(799_999_999_999, 1000), 79);
  assert.equal(cfPercent(800_000_000_000, 1000), 80);
  assert.equal(cfPercent(5, 0), null, 'no allowance, no percent');
  assert.equal(cfOverageUsd(900_000_000_000, 1000), '0.00');
  assert.equal(cfOverageUsd(1_200_000_000_000, 1000), '10.00');
  assert.equal(cfOverageUsd(1_000_000_000, 0), '0.05');
});

test('warnings: one per account past its warn percent', () => {
  assert.deepEqual(cfWarnings(null), []);
  assert.deepEqual(cfWarnings({ accounts: [account(), account({ cfId: 2, label: 'B', warn: false })] }), [{ label: 'Pool ' + EVIL, percent: 81 }]);
});

test('an organisation choice: empty is none; a refusal lands on its field', () => {
  assert.deepEqual(cfAssignRequest('', ''), { primaryCfId: null, backupCfId: null });
  assert.deepEqual(cfAssignRequest('2', '5'), { primaryCfId: 2, backupCfId: 5 });
  assert.equal(cfFieldOf(strings.m_cf_backup_same), 'backup');
  assert.equal(cfFieldOf(strings.m_cf_label_taken), 'label');
  assert.equal(cfFieldOf(strings.m_cf_account_id_invalid), 'accountId');
  assert.equal(cfFieldOf('Cloudflare answered 403'), null);
});

test('the Cloudflare page shows usage, organisations, Other keys and the estimate; hostile text stays text', async () => {
  answers = { 'GET /cloudflare': { month: '2026-12', accounts: [account({ lastCheckError: EVIL })], totalEgressBytes: 812_400_000_000, totalIngressBytes: 1, warnings: 1 } };
  const main = globalThis.document.createElement('main');
  await cloudflareView(main);
  const text = main.textContent;
  for (const s of ['812.4 GB of 1000 GB sent (81%)', 'Other keys in this account: 5.0 GB', "estimate: Cloudflare's invoice is the truth", 'Primary', 'Usage for 2026-12 (UTC).']) {
    assert.ok(text.includes(s), s);
  }
  assert.ok(text.includes('Pool ' + EVIL) && text.includes(EVIL));
  assert.ok(!walk(main).some((e) => e.tagName === 'img'));
  assert.ok(!text.includes('cf-token'), 'no token anywhere on the page');
});

test('with no account the page says the master TURN settings are used', async () => {
  answers = { 'GET /cloudflare': { month: '2026-12', accounts: [], totalEgressBytes: 0, totalIngressBytes: 0, warnings: 0 } };
  const main = globalThis.document.createElement('main');
  await cloudflareView(main);
  assert.ok(main.textContent.includes("Internet calls use the master's own TURN settings."));
});

test('the Organisations tile: a warning banner per account, nothing without a pool', () => {
  assert.equal(cloudflareSummary(null), null);
  assert.equal(cloudflareSummary({ accounts: [] }), null);
  const tile = cloudflareSummary({ month: '2026-12', accounts: [account()], totalEgressBytes: 812_400_000_000, warnings: 1 });
  assert.ok(tile.textContent.includes('has used 81% of its allowance this month.'));
  assert.ok(tile.textContent.includes('Cloudflare this month: 812.4 GB sent.'));
  assert.ok(!walk(tile).some((e) => e.tagName === 'img'));
});

test("an organisation's Internet calls card picks primary and backup and lists six months", async () => {
  const org = { orgId: 3, slug: 'acme', displayName: 'Acme', address: 'https://flash.example/o/acme', status: 'active', runtime: 'running', listingAllowed: true, listedByOrg: false, maxDevices: 50, devices: 2, createdAtMs: 1 };
  answers = {
    'GET /orgs/3': { org, admins: [] },
    'GET /orgs/3/cloudflare': {
      primaryCfId: 1, backupCfId: null,
      accounts: [{ cfId: 1, label: 'Pool A', active: true }, { cfId: 2, label: EVIL, active: false }],
      months: ['2026-12', '2026-11', '2026-10', '2026-09', '2026-08', '2026-07'].map((month, i) => ({ month, egressBytes: i === 0 ? 9_000_000_000 : 0, ingressBytes: 0 })),
    },
    'PUT /orgs/3/cloudflare': {},
  };
  const main = globalThis.document.createElement('main');
  await orgView(main, '3');
  await settle();
  const text = main.textContent;
  assert.ok(text.includes('Internet calls'));
  assert.ok(text.includes('2026-12: 9.0 GB sent') && text.includes('2026-07: 0.0 GB sent'));
  assert.ok(text.includes("None: the master's TURN settings"));
  assert.ok(!walk(main).some((e) => e.tagName === 'img'));
  const form = walk(main).find((e) => e.tagName === 'form' && e.textContent.includes('Primary Cloudflare account'));
  requests.length = 0;
  for (const fn of form.listeners.get('submit')) fn({ preventDefault() {}, target: form });
  await settle();
  const put = requests.find((r) => r[0] === 'PUT');
  assert.deepEqual(put.slice(0, 2), ['PUT', '/orgs/3/cloudflare']);
  assert.deepEqual(JSON.parse(put[2]), { primaryCfId: 1, backupCfId: null });
});
