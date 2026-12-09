// M6-5: the administrator actions on an organisation (§7.7: reset, change email, remove authenticator, unlock) and the Mail page.
// The rules are pure; the pages are rendered against a stubbed API with hostile text, which must stay text.
import test from 'node:test';
import assert from 'node:assert/strict';
import './shared-hook.mjs';
import { installFakeDocument, walk } from '../../admin/admin-ui-tests/fakedom.mjs';
import { parseHash } from '../../admin/src/main/resources/admin-ui/js/router.js';
import { route, mailStatusOf, canRetryMail, adminActions } from '../src/main/resources/master-ui/js/model.js';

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
// withBusy marks the button busy through classList; the shared fake element has none.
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
    status: body !== undefined ? 200 : 500,
    headers: { get: () => null },
    text: async () => JSON.stringify(body ?? { code: 'ERR_INTERNAL', message: 'no stub' }),
  };
};

const { mailView } = await import('../src/main/resources/master-ui/js/views/mail.js');
const { orgView } = await import('../src/main/resources/master-ui/js/views/org.js');
const settle = () => new Promise((r) => setTimeout(r, 0));

test('#/mail is the Mail page', () => {
  assert.deepEqual(route(parseHash('#/mail')), { view: 'mail' });
  assert.deepEqual(route(parseHash('#/mail/42')), { view: 'mail' });
});

test('an outbox row reads as Waiting, Will retry, Sent or Failed, and only a retrying row can be brought forward', () => {
  const row = (status, attempts) => ({ status, attempts });
  assert.deepEqual(mailStatusOf(row('queued', 0)), { key: 'm_mail_status_queued', tone: 'neutral' });
  assert.deepEqual(mailStatusOf(row('queued', 2)), { key: 'm_mail_status_retrying', tone: 'warn' });
  assert.deepEqual(mailStatusOf(row('sent', 1)), { key: 'm_mail_status_sent', tone: 'ok' });
  assert.deepEqual(mailStatusOf(row('failed', 8)), { key: 'm_mail_status_failed', tone: 'bad' });
  assert.equal(canRetryMail(row('queued', 1)), true);
  assert.equal(canRetryMail(row('queued', 0)), false, 'not attempted yet: the worker takes it anyway');
  assert.equal(canRetryMail(row('failed', 8)), false, 'its parameters are wiped (MailOutbox.retryNow refuses it)');
  assert.equal(canRetryMail(row('sent', 1)), false);
});

test('an administrator row offers reset and change email, Remove authenticator only while codes are on, Unlock only when locked', () => {
  assert.deepEqual(adminActions({ totpEnabled: false, locked: false }), ['reset', 'email']);
  assert.deepEqual(adminActions({ totpEnabled: true, locked: false }), ['reset', 'email', 'totp']);
  assert.deepEqual(adminActions({ totpEnabled: true, locked: true }), ['reset', 'email', 'totp', 'unlock']);
});

test('the Mail page shows host and port, the masked rows as text, and Retry now on a retrying row only', async () => {
  answers = {
    'GET /mail': {
      configured: true, host: 'smtp.example', port: 587,
      rows: [
        { id: 7, to: 'a***@' + EVIL, template: 'password_reset', status: 'queued', attempts: 2, lastError: EVIL, createdAtMs: 1, nextAttemptAtMs: 2 },
        { id: 8, to: 'b***@example.com', template: 'admin_invite', status: 'failed', attempts: 8, lastError: '550', createdAtMs: 1, nextAttemptAtMs: 2 },
        { id: 9, to: 'c***@example.com', template: 'totp_removed', status: 'sent', attempts: 1, createdAtMs: 1, nextAttemptAtMs: 2, sentAtMs: 3 },
      ],
    },
    'POST /mail/7/retry': {},
  };
  const main = globalThis.document.createElement('main');
  await mailView(main);
  const text = main.textContent;
  assert.ok(text.includes('Email is sent through smtp.example, port 587.'));
  assert.ok(text.includes(EVIL), 'the hostile address and error are shown as text');
  assert.ok(!walk(main).some((e) => e.tagName === 'img'));
  for (const s of ['Will retry', 'Failed', 'Sent', 'Send test email']) assert.ok(text.includes(s), s);
  assert.ok(!walk(main).some((e) => e.tagName === 'td' && String(e.className).includes('row-actions')));
  const retries = walk(main).filter((e) => e.tagName === 'button' && e.textContent === 'Retry now');
  assert.equal(retries.length, 1, 'one retrying row');
  requests.length = 0;
  for (const fn of retries[0].listeners.get('click')) fn({ target: retries[0] });
  await settle();
  assert.deepEqual(requests[0].slice(0, 2), ['POST', '/mail/7/retry']);
  await settle();
  assert.ok(globalThis.document.body.textContent.includes('It will be sent again in a moment.'));
});

test('with no SMTP the page says links are shown instead and offers no test email', async () => {
  answers = { 'GET /mail': { configured: false, rows: [] } };
  const main = globalThis.document.createElement('main');
  await mailView(main);
  assert.ok(main.textContent.includes("Email isn't set up. Links are shown here instead."));
  assert.ok(!main.textContent.includes('Send test email'));
  assert.ok(main.textContent.includes('No email in the last 30 days.'));
});

test('an organisation lists its administrators with their actions; a hostile email stays text', async () => {
  const org = { orgId: 3, slug: 'acme', displayName: 'Acme', address: 'https://flash.example/o/acme', status: 'active', runtime: 'running', listingAllowed: true, listedByOrg: false, maxDevices: 50, devices: 2, createdAtMs: 1 };
  answers = {
    'GET /orgs/3': {
      org,
      admins: [
        { username: 'u1', displayName: 'u1', role: 'ORG_ADMIN', totpEnabled: true, disabled: false, locked: true, createdAtMs: 1, email: EVIL, lastLoginMs: null },
        { username: 'u2', displayName: 'u2', role: 'DEPT_HEAD', totpEnabled: false, disabled: false, locked: false, createdAtMs: 1, email: 'b@acme.example', lastLoginMs: 5 },
      ],
    },
  };
  const main = globalThis.document.createElement('main');
  await orgView(main, '3');
  const text = main.textContent;
  assert.ok(text.includes(EVIL) && !walk(main).some((e) => e.tagName === 'img'));
  const labels = walk(main).filter((e) => e.tagName === 'button').map((b) => b.textContent);
  assert.equal(labels.filter((l) => l === 'Send password reset email').length, 2);
  assert.equal(labels.filter((l) => l === 'Change email').length, 2);
  assert.equal(labels.filter((l) => l === 'Remove authenticator').length, 1, 'only the admin with codes on');
  assert.equal(labels.filter((l) => l === 'Unlock').length, 1, 'only the locked admin');
  assert.ok(text.includes('Never'), 'no sign-in yet');
  assert.ok(!walk(main).some((e) => e.tagName === 'td' && String(e.className).includes('row-actions')), 'a cell stays a table cell: the flex row sits inside it');
});
