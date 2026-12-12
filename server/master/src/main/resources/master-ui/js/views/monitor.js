// The Monitoring page (§7.9): what needs attention first, then the master process, its database and its email, then one card per
// organisation with its hub's state and counts. It asks the master again every 15 seconds while the page is open and visible.

import { h, mount } from '../../shared/js/dom.js';
import { t } from '../../shared/js/i18n.js';
import { formatBytes, formatDuration, formatNumber, relativeTime } from '../../shared/js/format.js';
import { badge, button, pageHeader, errorState, skeleton } from '../../shared/js/ui/widgets.js';
import { api } from '../app.js';
import { attentionItems, daysLeft, percentOf, statusOf, usageTone } from '../model.js';

const REFRESH_MS = 15_000;
let timer = null;
let visHandler = null;

function schedule(main) {
  if (timer) clearTimeout(timer);
  timer = setTimeout(() => {
    if (!main.isConnected) {
      cleanupVisibility();
      return;
    }
    if (globalThis.document && globalThis.document.visibilityState === 'hidden') {
      schedule(main);
      return;
    }
    monitorView(main);
  }, REFRESH_MS);
}

function cleanupVisibility() {
  if (visHandler && globalThis.document && typeof globalThis.document.removeEventListener === 'function') {
    globalThis.document.removeEventListener('visibilitychange', visHandler);
  }
  visHandler = null;
}

function watchVisibility(main) {
  cleanupVisibility();
  if (!globalThis.document || typeof globalThis.document.addEventListener !== 'function') return;
  visHandler = () => {
    if (!main.isConnected) {
      cleanupVisibility();
      return;
    }
    if (globalThis.document.visibilityState !== 'hidden') monitorView(main);
  };
  globalThis.document.addEventListener('visibilitychange', visHandler);
}

export async function monitorView(main) {
  if (timer) clearTimeout(timer);
  watchVisibility(main);
  const refresh = button({ label: t('m_mon_refresh'), variant: 'secondary', size: 'sm', on: { click: () => monitorView(main) } });
  const header = pageHeader({ title: t('m_mon_title'), actions: [refresh] });
  if (!main.childElementCount) mount(main, header, skeleton('lines', 6));
  let m;
  try {
    m = await api.get('/monitor');
  } catch (e) {
    if (main.isConnected) {
      mount(main, header, errorState(e, () => monitorView(main)));
      schedule(main);
    }
    return;
  }
  if (!main.isConnected) {
    cleanupVisibility();
    return;
  }
  const now = m.generatedAtMs;
  header.querySelector('.page-sub')?.remove();
  header.querySelector('.page-title')?.after(h('p', { class: 'page-sub', text: t('m_mon_updated', { time: relativeTime(now, Date.now()) }) }));
  mount(main, header, attention(m, now), h('section', { class: 'm-mon-grid', 'aria-label': t('m_mon_master') }, hostCards(m)), orgSection(m, now));
  schedule(main);
}

function attention(m, now) {
  const items = attentionItems(m, now);
  const body = items.length
    ? h('ul', { class: 'm-att-list', role: 'list' }, items.map((i) => h('li', { class: 'm-att m-att-' + i.tone }, h('span', { class: 'm-att-dot', 'aria-hidden': 'true' }), h('span', { text: t(i.key, i.params) }))))
    : h('p', { class: 'm-att-ok', text: t('m_mon_all_good') });
  return h('section', { class: 'card m-att-card', 'aria-label': t('m_mon_attention') }, h('h2', { class: 'm-mon-h', text: t('m_mon_attention') }), body);
}

/** A labelled value with an optional usage bar. */
function metric(label, value, { percent = null, sub = null } = {}) {
  return h(
    'div',
    { class: 'm-metric' },
    h('div', { class: 'm-metric-label', text: label }),
    h('div', { class: 'm-metric-value num', text: value }),
    percent === null ? null : bar(percent),
    sub ? h('div', { class: 'm-metric-sub', text: sub }) : null,
  );
}

/** A usage bar; its width is set through the CSSOM because the console's CSP allows no inline style attribute. */
function bar(percent) {
  const fill = h('span');
  fill.style.width = Math.min(100, Math.max(0, percent)) + '%';
  return h('div', { class: 'm-bar m-bar-' + usageTone(percent), role: 'img', 'aria-label': percent + '%' }, fill);
}

function hostCards(m) {
  const host = m.host;
  const heap = percentOf(host.heapUsedBytes, host.heapMaxBytes);
  const used = host.diskTotalBytes != null && host.diskFreeBytes != null ? host.diskTotalBytes - host.diskFreeBytes : null;
  const disk = percentOf(used, host.diskTotalBytes);
  const conns = percentOf(m.database.connections, m.database.maxConnections);
  const cpu = host.processCpu == null ? null : Math.round(host.processCpu * 100);
  return [
    h(
      'div',
      { class: 'card m-mon-card' },
      h('h2', { class: 'm-mon-h', text: t('m_mon_master') }),
      h('p', { class: 'muted small', text: t('m_mon_uptime', { time: formatDuration(host.uptimeMs) }) + ' · ' + t('m_mon_version', { version: host.version }) }),
      metric(t('m_mon_memory'), t('m_mon_memory_value', { used: formatBytes(host.heapUsedBytes), max: formatBytes(host.heapMaxBytes) }), { percent: heap }),
      metric(t('m_mon_cpu'), cpu === null ? '–' : cpu + '%', { percent: cpu, sub: host.loadAverage == null ? null : t('m_mon_load', { load: host.loadAverage.toFixed(2), cpus: host.processors }) }),
      metric(t('m_mon_threads'), formatNumber(host.threads)),
      metric(t('m_mon_disk'), host.diskFreeBytes == null ? '–' : t('m_mon_disk_value', { free: formatBytes(host.diskFreeBytes), total: formatBytes(host.diskTotalBytes) }), { percent: disk }),
    ),
    h(
      'div',
      { class: 'card m-mon-card' },
      h('h2', { class: 'm-mon-h', text: t('m_mon_database') }),
      metric(t('m_mon_db_connections_label'), m.database.connections == null ? '–' : t('m_mon_db_connections', { n: m.database.connections, max: m.database.maxConnections ?? '–' }), { percent: conns }),
      metric(t('m_mon_db_size'), formatBytes(m.database.masterBytes)),
      h('h2', { class: 'm-mon-h m-mon-h2', text: t('m_mon_mail') }),
      h('p', { class: 'small', text: m.mail.configured ? t('m_mon_mail_value', { queued: m.mail.queued, failed: m.mail.failed, sent: m.mail.sent }) : t('m_mon_mail_off') }),
    ),
  ];
}

function orgSection(m, now) {
  const orgs = [...(m.orgs || [])].sort((a, b) => a.displayName.localeCompare(b.displayName));
  return h(
    'section',
    { class: 'm-mon-orgs', 'aria-label': t('m_mon_orgs') },
    h('h2', { class: 'm-mon-h', text: t('m_mon_orgs') + ' · ' + orgs.length }),
    orgs.length ? h('ul', { class: 'm-org-cards', role: 'list' }, orgs.map((o) => h('li', {}, orgCard(o, now)))) : h('p', { class: 'muted', text: t('m_orgs_empty') }),
  );
}

function orgCard(o, now) {
  const status = statusOf({ status: o.status, runtime: o.runtime });
  const devices = percentOf(o.activeDevices, o.maxDevices);
  const days = daysLeft(o.delegationValidToMs, now);
  const counts = o.activeDevices == null
    ? [h('p', { class: 'muted small', text: o.runtime === 'running' ? t('m_mon_org_no_counts') : o.runtimeError || t(status.key) })]
    : [
        metric(t('m_mon_org_devices_label'), t('m_mon_org_devices', { active: formatNumber(o.activeDevices), max: formatNumber(o.maxDevices) }), { percent: devices, sub: t('m_mon_org_online', { n: o.onlineDevices }) }),
        h(
          'dl',
          { class: 'm-org-facts' },
          fact(t('m_mon_org_waiting_label'), formatNumber(o.waitingToJoin), o.waitingToJoin > 0),
          fact(t('m_mon_org_invites_label'), formatNumber(o.pendingInvites)),
          fact(t('m_mon_org_departments_label'), formatNumber(o.departments)),
          fact(t('m_mon_org_groups_label'), formatNumber(o.groups)),
          fact(t('m_mon_org_queue_label'), formatNumber(o.queuedMessages) + ' · ' + formatBytes(o.queuedBytes)),
          fact(t('m_mon_org_admins_label'), formatNumber(o.consoleAdmins)),
        ),
      ];
  return h(
    'a',
    { class: 'card m-org-card', href: '#/orgs/' + o.orgId },
    h('div', { class: 'm-org-head' }, h('strong', { class: 'm-org-name', text: o.displayName }), badge(t(status.key), status.tone)),
    h('div', { class: 'muted small mono', text: '/o/' + o.slug }),
    ...counts,
    h(
      'div',
      { class: 'm-org-foot muted small' },
      o.runtime === 'running' ? h('span', { text: o.answers ? t('m_mon_org_answer', { ms: o.probeMs ?? 0 }) : t('m_mon_org_no_answer') }) : null,
      days === null ? null : h('span', { text: t('m_mon_org_delegation', { days: Math.max(0, days) }) }),
      o.databaseBytes == null ? null : h('span', { text: t('m_mon_org_db', { size: formatBytes(o.databaseBytes) }) }),
      o.listed ? h('span', { text: t('m_mon_org_listed') }) : null,
    ),
  );
}

function fact(label, value, highlight = false) {
  return h('div', { class: ['m-fact', highlight ? 'm-fact-hot' : ''] }, h('dt', { text: label }), h('dd', { class: 'num', text: value }));
}
