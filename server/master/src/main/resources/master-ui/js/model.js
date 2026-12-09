// Pure decisions of the master console: what a route means, what an organisation's state reads as, which form field a
// refusal belongs to. No DOM, no network: master-ui-tests/model.test.mjs covers them.

import strings from './strings.js';

/** `#/orgs`, `#/orgs/new`, `#/orgs/<id>`, `#/mail`, `#/audit?page=2`; anything else is the organisation list. */
export function route(parsed) {
  const [first, second] = parsed.segments;
  if (first === 'mail') return { view: 'mail' };
  if (first === 'audit') {
    const page = Number.parseInt(parsed.query.page || '1', 10);
    return { view: 'audit', page: Number.isFinite(page) && page >= 1 ? page : 1 };
  }
  if (first === 'orgs' && second === 'new') return { view: 'new' };
  if (first === 'orgs' && second && /^[1-9][0-9]{0,17}$/.test(second)) return { view: 'org', id: second };
  return { view: 'orgs' };
}

/** The status chip of an organisation: its string key and its tone. A hub that is not running wins over "Active". */
export function statusOf(org) {
  if (org.status === 'provisioning') return { key: 'm_status_provisioning', tone: 'warn' };
  if (org.status === 'suspended') return { key: 'm_status_suspended', tone: 'bad' };
  if (org.runtime !== 'running') return { key: 'm_status_degraded', tone: 'bad' };
  return { key: 'm_status_active', tone: 'ok' };
}

/** Listed in the organisation list only when the operator allows it, the organisation asks for it, and it is active. */
export function isListed(org) {
  return org.listingAllowed && org.listedByOrg && org.status === 'active';
}

const FIELD_OF = new Map([
  [strings.m_slug_format, 'slug'],
  [strings.m_slug_reserved, 'slug'],
  [strings.m_slug_taken, 'slug'],
  [strings.m_name_required, 'displayName'],
  [strings.m_name_too_long, 'displayName'],
  [strings.m_max_devices_range, 'maxDevices'],
  [strings.email_invalid, 'adminEmail'],
  [strings.admins_email_taken, 'adminEmail'],
]);

/** The create form's field a refusal names, or null for one that belongs to the whole form. */
export function fieldOf(message) {
  return FIELD_OF.get(message) || null;
}

/** The address an organisation will have, for the create form's hint while the operator types. */
export function slugPreview(input) {
  return String(input || '')
    .trim()
    .toLowerCase();
}

/** Offset of [page] (1-based) for [size] rows a page, and whether older or newer pages exist. */
export function auditPaging(page, size, total) {
  const offset = (page - 1) * size;
  return { offset, hasNewer: page > 1, hasOlder: offset + size < total };
}

/**
 * The status chip of an outbox row (§7.7 Mail). A `queued` row that has failed an attempt waits for its next one ("Will retry") and
 * is the only kind Retry now can bring forward; a `failed` row gave up and had its parameters wiped, so only repeating the action that
 * made it sends it again.
 */
export function mailStatusOf(row) {
  if (row.status === 'sent') return { key: 'm_mail_status_sent', tone: 'ok' };
  if (row.status === 'failed') return { key: 'm_mail_status_failed', tone: 'bad' };
  if (row.attempts > 0) return { key: 'm_mail_status_retrying', tone: 'warn' };
  return { key: 'm_mail_status_queued', tone: 'neutral' };
}

/** Whether the Mail page offers Retry now on [row]: a queued row whose last attempt failed (`MailOutbox.retryNow`). */
export function canRetryMail(row) {
  return row.status === 'queued' && row.attempts > 0;
}

/** The actions an administrator row offers (§7.7): reset and change email always, Remove authenticator only while codes are on. */
export function adminActions(admin) {
  const out = ['reset', 'email'];
  if (admin.totpEnabled) out.push('totp');
  if (admin.locked) out.push('unlock');
  return out;
}
