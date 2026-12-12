// The master's audit log (§7.7): newest first, 50 a page, and whether the hash chain is intact.

import { h, mount } from '../../shared/js/dom.js';
import { t } from '../../shared/js/i18n.js';
import { formatDateTime } from '../../shared/js/format.js';
import { banner, pageHeader, errorState, skeleton, mono, button } from '../../shared/js/ui/widgets.js';
import { api, go } from '../app.js';
import { auditPaging } from '../model.js';

export const PAGE_SIZE = 50;

export async function auditView(main, page) {
  const header = pageHeader({ title: t('m_audit_title') });
  mount(main, header, skeleton('table', 6));
  const { offset } = auditPaging(page, PAGE_SIZE, 0);
  let data;
  try {
    data = await api.get('/audit', { query: { limit: PAGE_SIZE, offset } });
  } catch (e) {
    mount(main, header, errorState(e, () => auditView(main, page)));
    return;
  }
  const paging = auditPaging(page, PAGE_SIZE, data.total);
  const chain = data.chainOk
    ? banner({ tone: 'ok', text: t('m_audit_chain_ok') })
    : banner({ tone: 'bad', text: t('m_audit_chain_broken', { n: data.firstBrokenId }) });
  const th = (key) => h('th', { scope: 'col', text: t(key) });
  const row = (e) =>
    h('tr', null, h('td', { text: formatDateTime(e.atMs) }), h('td', null, mono(e.actor)), h('td', null, mono(e.action)), h('td', null, mono(e.target)), h('td', { class: 'cell-sub', text: e.details }));
  const pager = h(
    'div',
    { class: 'form-actions' },
    paging.hasNewer ? button({ label: t('m_audit_newer'), variant: 'secondary', on: { click: () => go(['audit'], { page: page - 1 }) } }) : null,
    paging.hasOlder ? button({ label: t('m_audit_older'), variant: 'secondary', on: { click: () => go(['audit'], { page: page + 1 }) } }) : null,
  );
  mount(
    main,
    header,
    chain,
    h(
      'div',
      { class: 'table-wrap' },
      h('table', { class: 'table' }, h('thead', null, h('tr', null, th('m_audit_time'), th('m_audit_actor'), th('m_audit_action'), th('m_audit_target'), h('td'))), h('tbody', null, data.entries.map(row))),
    ),
    pager,
  );
}
