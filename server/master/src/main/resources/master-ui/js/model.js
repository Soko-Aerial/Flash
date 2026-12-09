// Pure decisions of the master console: what a route means, what an organisation's state reads as, which form field a
// refusal belongs to. No DOM, no network: master-ui-tests/model.test.mjs covers them.

import strings from './strings.js';

/** `#/orgs`, `#/orgs/new`, `#/orgs/<id>`, `#/audit?page=2`; anything else is the organisation list. */
export function route(parsed) {
  const [first, second] = parsed.segments;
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
