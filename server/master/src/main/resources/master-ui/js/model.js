// Pure decisions of the master console: what a route means, what an organisation's state reads as, which form field a
// refusal belongs to. No DOM, no network: master-ui-tests/model.test.mjs covers them.

import strings from './strings.js';

/** `#/orgs`, `#/orgs/new`, `#/orgs/<id>`, `#/monitor`, `#/cloudflare`, `#/mail`, `#/audit?page=2`; anything else is the list. */
export function route(parsed) {
  const [first, second] = parsed.segments;
  if (first === 'monitor') return { view: 'monitor' };
  if (first === 'cloudflare') return { view: 'cloudflare' };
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

/** Whole percent of [part] in [whole], or null when either is unknown or [whole] is not positive. */
export function percentOf(part, whole) {
  if (part === null || part === undefined || whole === null || whole === undefined || !(whole > 0)) return null;
  return Math.round((part / whole) * 100);
}

/** Days left until [ms] from [now], rounded down; null without a date. */
export function daysLeft(ms, now) {
  if (ms === null || ms === undefined) return null;
  return Math.floor((ms - now) / 86_400_000);
}

/**
 * The Monitoring page's "Needs attention" list (§7.9), worst first: each item a string key, its parameters and a tone. The
 * thresholds: a delegation renews itself 30 days before it ends, so under 21 days means renewal failed (under 7 is urgent);
 * 90% of a device limit, 85% of the heap, 80% of the database's connections and under 10% free disk are worth a look.
 */
export function attentionItems(m, now) {
  if (!m) return [];
  const out = [];
  for (const o of m.orgs || []) {
    const org = o.displayName;
    if (o.status === 'provisioning') out.push({ key: 'm_att_provisioning', params: { org }, tone: 'warn' });
    if (o.status !== 'active') continue;
    if (o.runtime !== 'running') {
      out.push({ key: 'm_att_not_running', params: { org }, tone: 'bad' });
      continue;
    }
    if (!o.answers) out.push({ key: 'm_att_not_answering', params: { org }, tone: 'bad' });
    const days = daysLeft(o.delegationValidToMs, now);
    if (days !== null && days < 21) out.push({ key: 'm_att_delegation', params: { org, days: Math.max(0, days) }, tone: days < 7 ? 'bad' : 'warn' });
    const used = percentOf(o.activeDevices, o.maxDevices);
    if (used !== null && used >= 90) out.push({ key: 'm_att_devices', params: { org, n: o.activeDevices, max: o.maxDevices }, tone: 'warn' });
    if (o.waitingToJoin > 0) out.push({ key: 'm_att_waiting', params: { org, n: o.waitingToJoin }, tone: 'info' });
  }
  const host = m.host || {};
  const heap = percentOf(host.heapUsedBytes, host.heapMaxBytes);
  if (heap !== null && heap >= 85) out.push({ key: 'm_att_heap', params: { percent: heap }, tone: 'warn' });
  const free = percentOf(host.diskFreeBytes, host.diskTotalBytes);
  if (free !== null && free < 10) out.push({ key: 'm_att_disk', params: { percent: free }, tone: 'bad' });
  const db = m.database || {};
  const conns = percentOf(db.connections, db.maxConnections);
  if (conns !== null && conns >= 80) out.push({ key: 'm_att_db', params: { n: db.connections, max: db.maxConnections }, tone: 'warn' });
  if (m.mail && m.mail.failed > 0) out.push({ key: 'm_att_mail_failed', params: { n: m.mail.failed }, tone: 'warn' });
  const rank = { bad: 0, warn: 1, info: 2 };
  return out.map((item, i) => ({ item, i })).sort((a, b) => (rank[a.item.tone] - rank[b.item.tone]) || a.i - b.i).map((x) => x.item);
}

/** The bar tone for a share used: ok below 70%, warn below 90%, bad above. */
export function usageTone(percent) {
  if (percent === null || percent === undefined) return 'neutral';
  return percent >= 90 ? 'bad' : percent >= 70 ? 'warn' : 'ok';
}

// ---------------------------------------------------------------------------------------------------- Cloudflare (C2)

/** Cloudflare bills TURN in decimal gigabytes (INTERNET-CALLS-CLOUDFLARE-PLAN §5.2). */
export const CF_BYTES_PER_GB = 1e9;

/** Cloudflare's published price for TURN egress past the free allowance, USD per GB (plan §5.2; an estimate only). */
export const CF_USD_PER_GB = 0.05;

/** [bytes] as decimal GB with one digit ("812.4"); "0.0" for none or a negative. */
export function cfGb(bytes) {
  const v = bytes > 0 ? bytes / CF_BYTES_PER_GB : 0;
  return v.toFixed(1);
}

/** Whole percent of [includedGb] that [egressBytes] uses, or null when the account includes nothing (no allowance to measure). */
export function cfPercent(egressBytes, includedGb) {
  if (!(includedGb > 0)) return null;
  return Math.floor((Math.max(0, egressBytes) * 100) / (includedGb * CF_BYTES_PER_GB));
}

/**
 * The estimated overage in USD with two decimals: max(0, egress GB - included GB) x price (plan §5.2). The console always labels
 * it as an estimate: Cloudflare's numbers are sampled and its invoice is the truth.
 */
export function cfOverageUsd(egressBytes, includedGb) {
  const over = Math.max(0, Math.max(0, egressBytes) / CF_BYTES_PER_GB - Math.max(0, includedGb || 0));
  return (Math.round(over * CF_USD_PER_GB * 100) / 100).toFixed(2);
}

/** The accounts past their warn percent this month, in page order: the Organisations page shows one banner per account. */
export function cfWarnings(overview) {
  if (!overview || !Array.isArray(overview.accounts)) return [];
  return overview.accounts.filter((a) => a.warn).map((a) => ({ label: a.label, percent: a.percentUsed }));
}

/** The form fields of an organisation's Cloudflare choice: '' is "none". A backup without a primary or equal to it is refused. */
export function cfAssignRequest(primary, backup) {
  const id = (v) => (v === '' || v === null || v === undefined ? null : Number(v));
  return { primaryCfId: id(primary), backupCfId: id(backup) };
}

const CF_FIELD_OF = new Map([
  [strings.m_cf_label_invalid, 'label'],
  [strings.m_cf_label_taken, 'label'],
  [strings.m_cf_account_id_invalid, 'accountId'],
  [strings.m_cf_account_taken, 'accountId'],
  [strings.m_cf_token_invalid, 'apiToken'],
  [strings.m_cf_included_invalid, 'includedGb'],
  [strings.m_cf_warn_invalid, 'warnPercent'],
  [strings.m_cf_backup_same, 'backup'],
  [strings.m_cf_backup_needs_primary, 'backup'],
]);

/** The Cloudflare form field a refusal names, or null for one about the whole form (a token Cloudflare refused, a primary in use). */
export function cfFieldOf(message) {
  return CF_FIELD_OF.get(message) || null;
}
