// The SIMPLE console's rules (MASTER-MULTITENANT-PLAN §10.2, §10.4, §10.7) and its sentences (§10.5). Each rule mirrors a server check,
// so the boundaries here are the server's: a browser that allowed more would only earn a refusal, one that allowed less would lock out.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  simpleInviteBody, INVITE_DEFAULTS, passwordProblem, logoProblem, LOGO_MAX_BYTES, newestFirst, homeCounts, addAdminBody, departmentNames, linkPage,
  acceptBody, departmentPeople, departmentName, newestMembers,
} from '../src/main/resources/admin-ui/js/simple.js';
import en from '../src/main/resources/admin-ui/js/strings/en.js';

const here = dirname(fileURLToPath(import.meta.url));

test('Invite someone uses the §10.4 defaults: Member, no department, one use, seven days', () => {
  assert.deepEqual(INVITE_DEFAULTS, { department: '', uses: 1, ttlMinutes: 10080 });
  assert.deepEqual(simpleInviteBody(), { body: { role: 'member', ttlMinutes: 10080, maxUses: 1 } }, 'no department key at all');
  assert.deepEqual(simpleInviteBody({ department: 'eng', uses: 5, ttlMinutes: 60 }), { body: { role: 'member', ttlMinutes: 60, maxUses: 5, department: 'eng' } });
});

test('Options keep uses within 1–1000 and expiry within 1 hour – 30 days, inclusive', () => {
  for (const uses of [1, 1000]) assert.ok(simpleInviteBody({ uses }).body, String(uses));
  for (const uses of [0, 1001, 2.5, Number.NaN, -1]) assert.equal(simpleInviteBody({ uses }).problem, 'simple.invite.uses.hint', String(uses));
  for (const ttlMinutes of [60, 43200]) assert.ok(simpleInviteBody({ ttlMinutes }).body, String(ttlMinutes));
  for (const ttlMinutes of [59, 43201, 0]) assert.equal(simpleInviteBody({ ttlMinutes }).problem, 'simple.invite.expiry.hint', String(ttlMinutes));
  assert.equal(simpleInviteBody({ uses: 0 }).body, undefined, 'a refused invite carries no body');
});

test('a new password is 12–128 characters, typed the same twice, counted as the server counts', () => {
  const p = (n) => 'x'.repeat(n);
  assert.equal(passwordProblem(p(11), p(11)), 'simple.password.rule');
  assert.equal(passwordProblem(p(12), p(12)), null);
  assert.equal(passwordProblem(p(128), p(128)), null);
  assert.equal(passwordProblem(p(129), p(129)), 'simple.password.tooLong');
  assert.equal(passwordProblem(p(12), p(12) + ' '), 'simple.password.mismatch');
  assert.equal(passwordProblem('\u{1F600}'.repeat(6), '\u{1F600}'.repeat(6)), null, '6 emoji are 12 UTF-16 units, like Kotlin String.length');
  assert.equal(passwordProblem(undefined, undefined), 'simple.password.rule');
});

test('a logo is refused before upload only for type and size, at the server limit', () => {
  assert.equal(logoProblem({ type: 'image/png', size: 1 }), null);
  assert.equal(logoProblem({ type: 'image/jpeg', size: LOGO_MAX_BYTES }), null, 'exactly 1 MiB is allowed, as LogoImage.MAX_BYTES');
  assert.equal(logoProblem({ type: 'image/png', size: LOGO_MAX_BYTES + 1 }), 'logo.tooBig');
  assert.equal(logoProblem({ type: 'image/gif', size: 10 }), 'logo.badType');
  assert.equal(logoProblem({ type: 'image/svg+xml', size: 10 }), 'logo.badType');
  assert.equal(logoProblem({ type: '', size: 10 }), null, 'an unknown type is left to the server, which reads the bytes');
  assert.equal(logoProblem({ type: 'image/png', size: 0 }), 'logo.unreadable');
  assert.equal(logoProblem(null), 'logo.badType');
  assert.equal(LOGO_MAX_BYTES, 1024 * 1024);
});

test('join requests are shown newest first, ties by id, without touching the page the hub sent', () => {
  const items = [{ id: 'b', createdAtMs: 5 }, { id: 'a', createdAtMs: 9 }, { id: 'c', createdAtMs: 5 }];
  const copy = JSON.parse(JSON.stringify(items));
  assert.deepEqual(newestFirst(items).map((i) => i.id), ['a', 'b', 'c']);
  assert.deepEqual(items, copy);
  assert.deepEqual(newestFirst(undefined), []);
});

test('Home counts read the overview and default to 0', () => {
  assert.deepEqual(homeCounts({ waitingToJoin: 3, devicesByStatus: { ACTIVE: 12, REVOKED: 4 }, invites: { pending: 2, used: 9 } }), { waiting: 3, people: 12, invites: 2 });
  assert.deepEqual(homeCounts({}), { waiting: 0, people: 0, invites: 0 });
  assert.deepEqual(homeCounts(null), { waiting: 0, people: 0, invites: 0 });
});

test('Add admin needs an email, a known role and, for a department head, a department', () => {
  assert.deepEqual(addAdminBody({ email: ' ann@example.com ', role: 'ORG_ADMIN', departmentId: 'eng' }), { body: { email: 'ann@example.com', role: 'ORG_ADMIN' } }, 'an org admin carries no department');
  assert.deepEqual(addAdminBody({ email: 'h@example.com', role: 'DEPT_HEAD', departmentId: 'eng' }), { body: { email: 'h@example.com', role: 'DEPT_HEAD', departmentId: 'eng' } });
  assert.equal(addAdminBody({ email: 'h@example.com', role: 'DEPT_HEAD', departmentId: '' }).problem, 'simple.admins.departmentNeeded');
  assert.equal(addAdminBody({ email: 'h@example.com', role: 'ADMIN' }).problem, 'simple.admins.roleNeeded', 'FULL roles are not offered');
  for (const email of ['', 'ann', 'ann@', 'ann@example', 'a b@example.com']) assert.equal(addAdminBody({ email, role: 'ORG_ADMIN' }).problem, 'simple.email.invalid', email);
});

test('department ids become names, and an id the list no longer has is shown as itself', () => {
  assert.deepEqual(departmentNames(['eng', 'gone'], [{ id: 'eng', name: 'Engineering' }]), ['Engineering', 'gone']);
  assert.deepEqual(departmentNames(undefined, []), []);
});

test('a link page is read from #/<page>/<token>; a missing or odd token gives the page with no token', () => {
  const token = 'A'.repeat(43);
  assert.deepEqual(linkPage(['setup', token]), { page: 'setup', token });
  assert.deepEqual(linkPage(['reset', token]), { page: 'reset', token });
  assert.deepEqual(linkPage(['confirm-email', token]), { page: 'confirm-email', token });
  assert.deepEqual(linkPage(['setup']), { page: 'setup', token: '' });
  assert.deepEqual(linkPage(['reset', 'short']), { page: 'reset', token: '' });
  assert.deepEqual(linkPage(['reset', 'has space' + token]), { page: 'reset', token: '' });
  assert.equal(linkPage(['login']), null);
  assert.equal(linkPage([]), null);
});

// ------------------------------------------------------------------------------------------------- the plan's exact sentences

function planTable(heading) {
  const plan = readFileSync(resolve(here, '../../../docs/plans/MASTER-MULTITENANT-PLAN.md'), 'utf8');
  const start = plan.indexOf(heading);
  assert.ok(start >= 0, heading);
  const end = plan.indexOf('\n#', start + heading.length);
  const rows = new Map();
  for (const m of plan.slice(start, end).matchAll(/^\| `([^`]+)` \| (.+) \|$/gm)) rows.set(m[1], m[2]);
  return rows;
}

const SIMPLE_KEYS = (() => {
  const src = readFileSync(resolve(here, '../src/main/resources/admin-ui/js/strings/en.js'), 'utf8');
  const block = src.slice(src.indexOf('// ---- SIMPLE console'));
  const out = [];
  for (const m of block.matchAll(/^ {2}'([^']+)':.*?(?:\/\/ ([a-z_]+))?$/gm)) out.push({ key: m[1], planId: m[2] || null });
  return out;
})();

const text = (v) => (typeof v === 'string' ? v : `${v.one} / ${v.other}`);

test('a SIMPLE sentence with a plan id is the plan §10.5 text exactly', () => {
  const plan = planTable('### 10.5 Console strings (exact)');
  const withId = SIMPLE_KEYS.filter((k) => k.planId);
  assert.ok(withId.length >= 40, 'the scan found the ids: ' + withId.length);
  for (const { key, planId } of withId) {
    assert.ok(plan.has(planId), planId + ' is in the plan table');
    assert.equal(en[key], plan.get(planId), key);
  }
});

test('every other SIMPLE sentence is in the plan\'s "Added in M6-5" table, word for word', () => {
  const added = planTable('#### Added in M6-5');
  for (const { key, planId } of SIMPLE_KEYS.filter((k) => !k.planId)) {
    assert.ok(added.has(key), key + ' is missing from the plan table');
    assert.equal(text(en[key]), added.get(key), key);
  }
});

test('accepting a join request: member by default, head only with a department', () => {
  assert.deepEqual(acceptBody(), { body: { departmentId: null, role: 'member' } });
  assert.deepEqual(acceptBody({ departmentId: 'ops' }), { body: { departmentId: 'ops', role: 'member' } });
  assert.deepEqual(acceptBody({ departmentId: 'ops', head: true }), { body: { departmentId: 'ops', role: 'dept_admin' } });
  assert.equal(acceptBody({ departmentId: '  ', head: true }).problem, 'simple.joins.headNeedsDepartment');
  assert.equal(en['simple.joins.headNeedsDepartment'], 'Choose a department for a department head.', 'the hub says the same (OrgJoinAdminRoutes)');
});

test('an invite for a department head names the department', () => {
  assert.deepEqual(simpleInviteBody({ department: 'ops', head: true }).body, { role: 'dept_admin', ttlMinutes: 10080, maxUses: 1, department: 'ops' });
  assert.equal(simpleInviteBody({ head: true }).problem, 'simple.joins.headNeedsDepartment');
  assert.equal(simpleInviteBody({ department: 'ops' }).body.role, 'member');
});

test("a department's people: heads first, revoked left out, a head by certificate cannot be demoted here", () => {
  const dept = { id: 'ops', adminDeviceIds: ['b', 'gone'] };
  const people = departmentPeople([
    { deviceId: 'a', name: 'Zara', status: 'ACTIVE', role: 'member' },
    { deviceId: 'b', name: 'Yusuf', status: 'ACTIVE', role: 'member' },
    { deviceId: 'c', name: 'Abel', status: 'ACTIVE', role: 'dept_admin' },
    { deviceId: 'd', name: 'Old', status: 'REVOKED', role: 'member' },
  ], dept);
  assert.deepEqual(people.map((p) => p.name), ['Abel', 'Yusuf', 'Zara']);
  assert.deepEqual(people.map((p) => [p.head, p.joinedAsHead, p.canDropHead]), [[true, true, false], [true, false, true], [false, false, false]]);
  assert.deepEqual(departmentPeople(null, null), []);
});

test('department names and the newest members', () => {
  const deps = [{ id: 'ops', name: 'Operations' }];
  assert.equal(departmentName('ops', deps), 'Operations');
  assert.equal(departmentName('nope', deps), 'nope', 'an unknown id is shown as itself');
  assert.equal(departmentName(null, deps), '');
  const rows = [1, 5, 3, 9, 7, 2].map((n) => ({ deviceId: 'd' + n, status: n === 9 ? 'REVOKED' : 'ACTIVE', enrolledAt: n }));
  assert.deepEqual(newestMembers(rows, 3).map((d) => d.deviceId), ['d7', 'd5', 'd3']);
});
