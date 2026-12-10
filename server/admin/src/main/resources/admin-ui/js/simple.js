// The rules the SIMPLE console's pages follow (MASTER-MULTITENANT-PLAN §10.2, §10.4, §10.7), kept free of the DOM so Node tests run
// them. Each one mirrors a server check; the server still decides, these only stop a request that cannot succeed and word why.

/** §10.4 "Invite someone": role Member, no department, 1 use, 7 days. */
export const INVITE_DEFAULTS = Object.freeze({ department: '', uses: 1, ttlMinutes: 7 * 24 * 60 });
/** The Options limits: uses 1–1000, expiry 1 hour – 30 days. */
export const INVITE_USES = Object.freeze({ min: 1, max: 1000 });
export const INVITE_TTL_MINUTES = Object.freeze({ min: 60, max: 30 * 24 * 60 });

/**
 * The `POST /invites` body for the SIMPLE Invite page, or `{problem}` naming the string to show. The role is `member`, or
 * `dept_admin` for the head of the chosen department ([head]); an administrator is added in Settings by email instead.
 */
export function simpleInviteBody({ department = INVITE_DEFAULTS.department, uses = INVITE_DEFAULTS.uses, ttlMinutes = INVITE_DEFAULTS.ttlMinutes, head = false } = {}) {
  const u = Number(uses);
  const ttl = Number(ttlMinutes);
  if (!Number.isInteger(u) || u < INVITE_USES.min || u > INVITE_USES.max) return { problem: 'simple.invite.uses.hint' };
  if (!Number.isInteger(ttl) || ttl < INVITE_TTL_MINUTES.min || ttl > INVITE_TTL_MINUTES.max) return { problem: 'simple.invite.expiry.hint' };
  if (head && !department) return { problem: 'simple.joins.headNeedsDepartment' };
  const body = { role: head ? 'dept_admin' : 'member', ttlMinutes: ttl, maxUses: u };
  if (department) body.department = department;
  return { body };
}

/** §10.2: 12–128 characters, typed twice. Counted the way the server counts (`String.length`, UTF-16 units). */
export const PASSWORD_MIN = 12;
export const PASSWORD_MAX = 128;

/** The string key of what is wrong with a new password and its repeat, or null when it can be sent. */
export function passwordProblem(password, repeat) {
  const p = String(password ?? '');
  if (p.length < PASSWORD_MIN) return 'simple.password.rule';
  if (p.length > PASSWORD_MAX) return 'simple.password.tooLong';
  if (p !== String(repeat ?? '')) return 'simple.password.mismatch';
  return null;
}

/** §10.7: PNG or JPEG, at most 1 MiB. The server decodes and checks the pixels; this only spares an upload that cannot pass. */
export const LOGO_MAX_BYTES = 1024 * 1024;
const LOGO_TYPES = new Set(['image/png', 'image/jpeg']);

/** The string key for a chosen logo file the server would refuse by type or size, or null. */
export function logoProblem(file) {
  if (!file) return 'logo.badType';
  if (file.type && !LOGO_TYPES.has(String(file.type).toLowerCase())) return 'logo.badType';
  if (Number(file.size) > LOGO_MAX_BYTES) return 'logo.tooBig';
  if (Number(file.size) <= 0) return 'logo.unreadable';
  return null;
}

/** The logo refusals the server answers with, by its sentence, mapped to this console's keys (the server's text is shown as is). */
export const LOGO_REFUSAL_KEYS = ['logo.badType', 'logo.tooBig', 'logo.tooLargePixels', 'logo.unreadable'];

/** Join requests newest first (§10.4); ties by id so the order never flickers between refreshes. */
export function newestFirst(items) {
  return [...(items || [])].sort((a, b) => (b.createdAtMs - a.createdAtMs) || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
}

/** Home's three counts from `GET /overview` (§10.4); missing numbers are 0, never "undefined". */
export function homeCounts(overview) {
  const o = overview || {};
  return {
    waiting: Number(o.waitingToJoin) || 0,
    people: Number((o.devicesByStatus || {}).ACTIVE) || 0,
    invites: Number((o.invites || {}).pending) || 0,
  };
}

/** The roles an organisation administrator can give another administrator (§10.4), with their string keys. */
export const ADMIN_ROLES = Object.freeze([
  { value: 'ORG_ADMIN', key: 'role.org_admin' },
  { value: 'DEPT_HEAD', key: 'role.dept_head' },
]);

/** The `POST /admins` body for Add admin, or `{problem}`: a department head needs a department. */
export function addAdminBody({ email, role, departmentId }) {
  const address = String(email || '').trim();
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(address)) return { problem: 'simple.email.invalid' };
  if (role !== 'ORG_ADMIN' && role !== 'DEPT_HEAD') return { problem: 'simple.admins.roleNeeded' };
  if (role === 'DEPT_HEAD' && !departmentId) return { problem: 'simple.admins.departmentNeeded' };
  return { body: role === 'DEPT_HEAD' ? { email: address, role, departmentId } : { email: address, role } };
}

/** The department names of an administrator row, in the order the hub returns them, unknown ids shown as the id. */
export function departmentNames(ids, departments) {
  const names = new Map((departments || []).map((d) => [d.id, d.name]));
  return (ids || []).map((id) => names.get(id) || id);
}

/** A link page (`#/setup/<token>`, `#/reset/<token>`, `#/confirm-email/<token>`) and its token, or null for any other address. */
export function linkPage(segments) {
  const [page, token] = segments || [];
  if (page !== 'setup' && page !== 'reset' && page !== 'confirm-email') return null;
  if (!token || !/^[A-Za-z0-9_-]{16,128}$/.test(token)) return { page, token: '' };
  return { page, token };
}

/**
 * The `POST /org-join-requests/{id}/accept` body: the department, and `dept_admin` when the person joins as its head. A head
 * needs a department (the hub refuses one without, "Choose a department for a department head.").
 */
export function acceptBody({ departmentId = '', head = false } = {}) {
  const department = String(departmentId || '').trim();
  if (head && !department) return { problem: 'simple.joins.headNeedsDepartment' };
  return { body: { departmentId: department || null, role: head ? 'dept_admin' : 'member' } };
}

/**
 * A department's people for its panel, sorted by name: whether each is one of its heads (its admin list), whether it joined as
 * a head (its certificate says so, so taking the head role away needs a new invite), and whether the console can take the head
 * role away here. Revoked devices are left out: they are locked out and no longer count as members.
 */
export function departmentPeople(rows, dept) {
  const heads = new Set((dept && dept.adminDeviceIds) || []);
  return (rows || [])
    .filter((d) => d && d.status !== 'REVOKED')
    .map((d) => {
      const joinedAsHead = String(d.role || '').toLowerCase() === 'dept_admin';
      const head = heads.has(d.deviceId) || joinedAsHead;
      return { ...d, head, joinedAsHead, canDropHead: heads.has(d.deviceId) && !joinedAsHead };
    })
    .sort((a, b) => (Number(b.head) - Number(a.head)) || String(a.name || a.deviceId).localeCompare(String(b.name || b.deviceId)));
}

/** A department's name from its id, the id itself when unknown, '' for none. */
export function departmentName(id, departments) {
  if (!id) return '';
  const d = (departments || []).find((x) => x && x.id === id);
  return d ? d.name : id;
}

/** The [n] active devices that enrolled last, newest first. */
export function newestMembers(devices, n = 5) {
  return (devices || [])
    .filter((d) => d && d.status === 'ACTIVE')
    .sort((a, b) => (Number(b.enrolledAt) || 0) - (Number(a.enrolledAt) || 0))
    .slice(0, n);
}
