// SIMPLE Join requests (MASTER-MULTITENANT-PLAN §9.3, §10.4): people who found the organisation in the Flash list and asked to join.
// Newest first; Accept asks only for a department (the role is always Member), Reject for an optional reason the person will see.

import { h, mount } from '../dom.js';
import { t } from '../i18n.js';
import { api } from '../app.js';
import { relativeTime } from '../format.js';
import { pageHeader, button, field, selectInput, emptyState, withBusy } from '../ui/widgets.js';
import { openDialog } from '../ui/dialog.js';
import { toast } from '../ui/toast.js';
import { loadInto } from '../ui/boundary.js';
import { newestFirst } from '../simple.js';
import { showFailure } from './simpleaccount.js';

/** The hub's limits (OrgJoinRequests.MAX_PAGE, OrgJoinStatus.MAX_NOTE_CHARS). */
const PAGE = 100;
const MAX_REASON = 200;

export function mountJoins(container, ctx) {
  const list = h('div', { class: 'stack' });
  const more = h('div', { class: 'form-actions start' });
  let items = [];
  let cursor = null;
  let departments = null;
  let stopped = false;
  mount(container, pageHeader({ title: t('simple.joins.title') }), list, more);

  async function fetchPage(after) {
    const page = await api.get('/org-join-requests', { query: { status: 'pending', limit: PAGE, cursor: after || undefined } });
    cursor = page.nextCursor || null;
    return page.items || [];
  }

  function render() {
    ctx.setBadge('joins', items.length);
    mount(more, cursor ? button({ label: t('simple.joins.more'), variant: 'secondary', on: { click: (ev) => loadMore(ev.currentTarget) } }) : null);
    if (!items.length) return emptyState({ title: t('simple.joins.empty'), glyph: 'requests' });
    return h('ul', { class: 'join-list', role: 'list' }, newestFirst(items).map(row));
  }

  function row(r) {
    return h(
      'li',
      { class: 'join-row card' },
      h(
        'div',
        { class: 'join-text' },
        h('div', { class: 'join-name', text: r.displayName }),
        r.note ? h('p', { class: 'join-note', text: r.note }) : null,
        h('div', { class: 'muted small', text: t('simple.joins.time', { time: relativeTime(r.createdAtMs) }) }),
      ),
      h('div', { class: 'join-actions' }, button({ label: t('simple.joins.accept'), variant: 'primary', on: { click: () => openAccept(r) } }), button({ label: t('simple.joins.reject'), variant: 'ghost', on: { click: () => openReject(r) } })),
    );
  }

  function load() {
    return loadInto(list, { skeleton: 'table', load: () => fetchPage(null), render: (first) => { items = first; return render(); } });
  }

  async function loadMore(btn) {
    await withBusy(btn, async () => {
      try {
        const next = await fetchPage(cursor);
        if (stopped) return;
        const seen = new Set(items.map((i) => i.id));
        items = items.concat(next.filter((i) => !seen.has(i.id)));
        mount(list, render());
      } catch (e) {
        toast((e && e.message) || t('error.generic'), { kind: 'error', reference: e && e.correlationId });
      }
    });
  }

  function answered(r) {
    items = items.filter((i) => i.id !== r.id);
    mount(list, render());
  }

  async function openAccept(r) {
    const message = h('div', { 'aria-live': 'polite' });
    const accept = button({ label: t('simple.joins.accept'), variant: 'primary' });
    const dlg = openDialog({ title: t('simple.joins.acceptTitle', { name: r.displayName, org: ctx.hubName() }), size: 'sm', body: message, actions: [button({ label: t('common.cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), accept] });
    try {
      if (!departments) departments = await api.get('/departments');
    } catch (e) {
      showFailure(message, e);
      accept.disabled = true;
      return;
    }
    const dept = selectInput([{ value: '', label: t('simple.joins.noDepartment') }, ...departments.map((d) => ({ value: d.id, label: d.name }))], '', { ariaLabel: t('simple.joins.department') });
    dlg.setBody(field({ label: t('simple.joins.department'), control: dept }).el, h('p', { class: 'muted small', text: t('simple.joins.role') }), message);
    accept.addEventListener('click', () =>
      withBusy(accept, async () => {
        mount(message);
        try {
          await api.post('/org-join-requests/' + encodeURIComponent(r.id) + '/accept', { departmentId: dept.value || null });
          dlg.close();
          toast(t('simple.joins.accepted', { name: r.displayName }), { kind: 'success' });
          answered(r);
        } catch (e) {
          showFailure(message, e);
        }
      }),
    );
    dept.focus();
  }

  function openReject(r) {
    const reason = h('textarea', { class: 'input textarea', rows: '3', maxlength: String(MAX_REASON), spellcheck: 'true' });
    const f = field({ label: t('simple.joins.reason'), control: reason });
    const message = h('div', { 'aria-live': 'polite' });
    const reject = button({ label: t('simple.joins.reject'), variant: 'danger' });
    const dlg = openDialog({ title: t('simple.joins.rejectTitle', { name: r.displayName }), size: 'sm', body: [f.el, message], actions: [button({ label: t('common.cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), reject] });
    reject.addEventListener('click', () =>
      withBusy(reject, async () => {
        mount(message);
        try {
          await api.post('/org-join-requests/' + encodeURIComponent(r.id) + '/reject', { reason: reason.value.trim() || null });
          dlg.close();
          toast(t('simple.joins.rejected', { name: r.displayName }), { kind: 'success' });
          answered(r);
        } catch (e) {
          showFailure(message, e);
        }
      }),
    );
    reason.focus();
  }

  load();
  return () => {
    stopped = true;
  };
}
