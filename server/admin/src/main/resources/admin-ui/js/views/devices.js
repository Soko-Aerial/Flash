// Devices: every enrolled device of the company. All pages are loaded once (500 per request) and then searched, filtered and sorted in
// the browser, so typing in the search box is instant even with thousands of rows; the table renders only the rows in view.

import { h, mount } from '../dom.js';
import { t } from '../i18n.js';
import { api, guarded, events } from '../app.js';
import { formatNumber, formatDateTime, relativeTime, shortId, groupText } from '../format.js';
import { toCsv } from '../csv.js';
import { filterRows, sortRows } from '../tablemodel.js';
import { renderFingerprint } from '../identicon.js';
import { bytesToBase64, base64ToBytes, toHex } from '../codec.js';
import { pageHeader, button, badge, banner, emptyState, textInput, selectInput, field, withBusy, timeEl, dl, mono, copyButton, skeleton, errorState } from '../ui/widgets.js';
import { createTable } from '../ui/table.js';
import { openDrawer, openDialog } from '../ui/dialog.js';
import { toast, toastError } from '../ui/toast.js';
import { setActiveTable } from '../shortcuts.js';
import { downloadText } from '../download.js';
import { icon } from '../icons.js';
import { isOrgAdmin } from '../state.js';
import { consoleProfile, SIMPLE } from '../profile.js';
import { departmentName } from '../simple.js';

const PAGE = 500;
const MAX_ROWS = 20000;
const DAY = 86_400_000;

export function statusBadge(status) {
  if (status === 'ACTIVE') return badge(t('status.active'), 'ok');
  if (status === 'REVOKED') return badge(t('status.revoked'), 'bad');
  return badge(t('status.unenrolled'), 'warn');
}

/** Renders the admin-lock badge and unlock button when [device.nameLocked] is true (textContent only). */
export function renderNameLockControls(device, { onUnlock } = {}) {
  if (!device || !device.nameLocked) return null;
  const unlockBtn = button({
    label: t('devices.nameLocked.unlock'),
    size: 'sm',
    variant: 'secondary',
    on: {
      click: () => {
        if (onUnlock) onUnlock(unlockBtn);
      },
    },
  });
  return h('div', { class: 'inline-form' }, badge(t('devices.nameLocked.badge'), 'accent'), unlockBtn);
}

export function moveDevice(deviceId, department) {
  const path = '/devices/' + encodeURIComponent(deviceId);
  const change = { department, moveToDepartment: true };
  return guarded('device.move', deviceId,
    (id) => api.put(path, change, { stepUp: id }), { rethrow: true });
}

async function sha256Hex(b64) {
  try {
    const d = await globalThis.crypto.subtle.digest('SHA-256', base64ToBytes(b64));
    return toHex(new Uint8Array(d)).toUpperCase();
  } catch (e) {
    return '';
  }
}

export function filterReplaceGroups(groups, departmentId) {
  const dept = departmentId || '';
  return (groups || []).filter((g) => !dept || g.departmentId === dept);
}

export function buildReplacePayload({
  orgAdmin,
  selectedDepartment,
  currentDepartment,
  reason,
  note,
  allowedGroups = [],
  autoJoinGroups = [],
  defaultReason = 'Device replaced',
}) {
  const allowedSet = new Set(allowedGroups);
  for (const id of autoJoinGroups) allowedSet.add(id);
  return {
    department: orgAdmin ? (selectedDepartment || null) : (currentDepartment || null),
    reason: (reason || '').trim() || defaultReason,
    note: (note || '').trim() || null,
    allowedGroups: Array.from(allowedSet),
    autoJoinGroups: Array.from(new Set(autoJoinGroups)),
  };
}

export function mountDevices(container, ctx) {
  const orgAdmin = isOrgAdmin();
  let all = [];
  let departments = [];
  let groups = [];
  let loaded = false;
  let stopped = false;
  let drawer = null;
  // Rows carry the department's id; people read its name.
  const deptLabel = (id) => departmentName(id, departments);
  const state = { text: ctx.query.q || '', status: ctx.query.status || '', department: ctx.query.department || '', role: ctx.query.role || '', online: ctx.query.online || '', sort: { key: ctx.query.sort || 'name', dir: ctx.query.dir === 'desc' ? 'desc' : 'asc' } };

  // ------------------------------------------------------------------ toolbar
  const search = textInput({ type: 'search', placeholder: t('devices.search.placeholder'), value: state.text, className: 'input-search' });
  search.setAttribute('data-search', '');
  search.setAttribute('aria-label', t('devices.search'));
  const statusSel = selectInput(
    [{ value: '', label: t('devices.filter.status.all') }, { value: 'ACTIVE', label: t('status.active') }, { value: 'REVOKED', label: t('status.revoked') }, { value: 'UNENROLLED', label: t('status.unenrolled') }],
    state.status,
    { ariaLabel: t('devices.filter.status') },
  );
  const deptSel = selectInput([{ value: '', label: t('devices.filter.dept.all') }], state.department, { ariaLabel: t('devices.filter.dept') });
  const roleSel = selectInput(
    [{ value: '', label: t('devices.filter.role.all') }, { value: 'member', label: t('role.member') }, { value: 'dept_admin', label: t('role.dept_admin') }, { value: 'admin', label: t('role.admin') }],
    state.role,
    { ariaLabel: t('devices.filter.role') },
  );
  const onlineSel = selectInput([{ value: '', label: t('devices.filter.online.all') }, { value: '1', label: t('devices.filter.online.on') }], state.online, { ariaLabel: t('devices.filter.online') });
  const resultLine = h('p', { class: 'result-line', role: 'status', 'aria-live': 'polite' });
  const exportBtn = button({ label: t('devices.export'), icon: 'download', on: { click: () => exportCsv(false) } });
  const refreshBtn = button({ label: t('common.refresh'), icon: 'refresh', on: { click: () => load() } });
  const toolbar = h('div', { class: 'toolbar', role: 'search', 'aria-label': t('devices.toolbar') }, h('div', { class: 'toolbar-search' }, icon('search', { size: 18, className: 'search-glyph' }), search), statusSel, deptSel, roleSel, onlineSel);

  // ------------------------------------------------------------------ bulk bar
  const bulkCount = h('span', { class: 'bulk-count num' });
  const bulkRevoke = button({ label: t('devices.bulk.revoke'), icon: 'lock', variant: 'danger', size: 'sm', on: { click: () => bulkRevokeFlow() } });
  const bulkMove = button({ label: t('devices.bulk.move'), icon: 'org', size: 'sm', on: { click: () => bulkMoveFlow() } });
  const bulkExport = button({ label: t('devices.bulk.export'), icon: 'download', size: 'sm', on: { click: () => exportCsv(true) } });
  const bulkClear = button({ label: t('devices.bulk.clear'), variant: 'ghost', size: 'sm', on: { click: () => { table.selection.clear(); table.update({ rows: view }); onSelection(); } } });
  const bulkBar = h('div', { class: 'bulk-bar', role: 'region', 'aria-label': t('devices.bulk.region'), hidden: true }, bulkCount, orgAdmin ? [bulkRevoke, bulkMove] : null, bulkExport, bulkClear);

  // ------------------------------------------------------------------ table
  const columns = [
    {
      key: 'name',
      label: t('devices.col.name'),
      sortable: true,
      primary: true,
      render: (d) => h(
        'span',
        { class: 'cell-stack' },
        h('span', { class: 'cell-title', text: d.name || t('devices.unnamed') }),
        h('span', { class: 'cell-sub mono fx-id-sub', text: shortId(d.deviceId, 10, 4) }),
        h('span', { class: 'cell-sub fx-mobile-sub' }, deptLabel(d.department) || t('devices.noDepartment'), ' · ', d.online ? t('devices.online') : timeEl(d.lastSeenAt)),
      ),
    },
    { key: 'status', label: t('devices.col.status'), sortable: true, render: (d) => statusBadge(d.status) },
    { key: 'department', label: t('devices.col.department'), sortable: true, className: 'hide-sm', render: (d) => deptLabel(d.department) || h('span', { class: 'muted', text: t('devices.noDepartment') }) },
    { key: 'role', label: t('devices.col.role'), sortable: true, className: 'hide-md', render: (d) => t('role.' + d.role) },
    { key: 'lastSeen', label: t('devices.col.lastSeen'), sortable: true, className: 'hide-sm', render: (d) => (d.online ? h('span', { class: 'online' }, h('span', { class: 'dot', 'aria-hidden': 'true' }), t('devices.online')) : d.lastSeenAt ? timeEl(d.lastSeenAt) : h('span', { class: 'muted', text: t('devices.never') })) },
    { key: 'certExpiry', label: t('devices.col.cert'), sortable: true, className: 'hide-md', render: (d) => certCell(d) },
  ];
  const table = createTable({
    columns,
    rowId: (d) => d.deviceId,
    ariaLabel: t('devices.table'),
    selectable: true,
    rowLabel: (d) => d.name || shortId(d.deviceId),
    rowClass: (d) => (d.status === 'REVOKED' ? 'row-muted' : ''),
    onOpen: (d) => ctx.go(['devices', d.deviceId]),
    onSort: (s) => {
      state.sort = s;
      apply();
    },
    onSelectionChange: () => onSelection(),
  });
  table.setSort(state.sort);

  function certCell(d) {
    if (!d.certExpiry) return h('span', { class: 'muted', text: '–' });
    const left = d.certExpiry - Date.now();
    if (left < 0) return badge(t('devices.cert.expired'), 'bad', { title: formatDateTime(d.certExpiry) });
    if (left < 14 * DAY) return badge(t('devices.cert.soon', { n: Math.max(1, Math.ceil(left / DAY)) }), 'warn', { title: formatDateTime(d.certExpiry) });
    return timeEl(d.certExpiry);
  }

  const tableHost = h('div', { class: 'table-host' });
  const simple = consoleProfile() === SIMPLE;
  const inviteBtn = simple && isOrgAdmin() ? h('a', { class: 'btn btn-primary', href: '#/invite' }, icon('plus', { size: 18 }), h('span', { class: 'btn-label', text: t('simple.invite.button') })) : null;
  const head = pageHeader({ title: simple ? t('simple.people.title') : t('devices.title'), subtitle: t('devices.sub'), actions: simple ? [inviteBtn, refreshBtn] : [refreshBtn, exportBtn] });
  const pageSub = head.querySelector('.page-sub');
  mount(container, head, toolbar, resultLine, bulkBar, tableHost);
  mount(tableHost, skeleton('table', 8));

  // ------------------------------------------------------------------ data
  const getters = {
    name: (d) => (d.name || '').toLowerCase(),
    status: (d) => d.status,
    department: (d) => d.department || null,
    role: (d) => d.role,
    lastSeen: (d) => (d.online ? Number.MAX_SAFE_INTEGER : d.lastSeenAt || null),
    certExpiry: (d) => d.certExpiry || null,
  };
  let view = [];

  function apply() {
    if (all.length) {
      const active = all.filter((d) => d.status === 'ACTIVE').length;
      const online = all.filter((d) => d.online).length;
      const revoked = all.filter((d) => d.status === 'REVOKED').length;
      const unenrolled = all.filter((d) => d.status !== 'ACTIVE' && d.status !== 'REVOKED').length;
      pageSub.textContent = simple ? t('simple.people.lede', { active, online }) : t('devices.lede.counts', { active, online, revoked, unenrolled });
    }
    const predicates = [];
    if (state.status) predicates.push((d) => d.status === state.status);
    if (state.department) predicates.push((d) => (state.department === '__none' ? !d.department : d.department === state.department));
    if (state.role) predicates.push((d) => d.role === state.role);
    if (state.online) predicates.push((d) => d.online);
    const filtered = filterRows(all, { text: state.text, fields: ['name', 'deviceId', 'department', 'role', 'status', (d) => String(d.serial)], predicates });
    const dir = state.sort && state.sort.dir;
    view = sortRows(filtered, state.sort, getters);
    if (state.sort.key === 'lastSeen' || state.sort.key === 'certExpiry') view = dir === 'desc' ? view : view;
    table.update({ rows: view, sort: state.sort });
    ctx.replaceQuery({ q: state.text, status: state.status, department: state.department, role: state.role, online: state.online, sort: state.sort.key === 'name' && state.sort.dir === 'asc' ? '' : state.sort.key, dir: state.sort.dir === 'desc' ? 'desc' : '' });
    resultLine.textContent = all.length === 0 ? '' : view.length === all.length ? t('devices.result.all', { n: all.length }) : t('devices.result.filtered', { shown: view.length, total: all.length });
    mount(tableHost);
    if (all.length === 0) {
      tableHost.appendChild(emptyState({ title: t('devices.empty.title'), text: t('devices.empty.text'), glyph: 'devices', action: h('a', { class: 'btn btn-primary', href: '#/invites' }, t('devices.empty.action')) }));
    } else if (view.length === 0) {
      tableHost.appendChild(emptyState({ title: t('devices.nomatch.title'), text: t('devices.nomatch.text'), glyph: 'search', action: button({ label: t('devices.nomatch.clear'), on: { click: clearFilters } }) }));
    } else tableHost.appendChild(table.el);
    onSelection();
  }

  function clearFilters() {
    state.text = '';
    state.status = state.department = state.role = state.online = '';
    search.value = '';
    statusSel.value = deptSel.value = roleSel.value = onlineSel.value = '';
    apply();
    search.focus();
  }

  function fillDepartments() {
    const names = new Set(all.map((d) => d.department).filter(Boolean));
    const cur = deptSel.value;
    mount(deptSel, h('option', { value: '', text: t('devices.filter.dept.all') }), h('option', { value: '__none', text: t('devices.noDepartment') }), Array.from(names).map((n) => ({ n, label: deptLabel(n) })).sort((a, b) => a.label.localeCompare(b.label)).map(({ n, label }) => h('option', { value: n, text: label })));
    deptSel.value = Array.from(deptSel.options).some((o) => o.value === cur) ? cur : '';
    state.department = deptSel.value;
  }

  let loadSeq = 0;
  async function load() {
    const seq = ++loadSeq;
    mount(tableHost, skeleton('table', 8));
    const progress = h('p', { class: 'muted', role: 'status', 'aria-live': 'polite' });
    tableHost.appendChild(progress);
    try {
      const firstPage = await api.get('/devices', { query: { limit: PAGE, offset: 0 } });
      if (stopped || seq !== loadSeq) return;
      all = firstPage.slice();
      loaded = true;
      [departments, groups] = await Promise.all([
        api.get('/departments').catch(() => departments),
        api.get('/groups').catch(() => groups),
      ]);
      if (stopped || seq !== loadSeq) return;
      fillDepartments();
      apply();
      if (ctx.segments[1]) openDevice(ctx.segments[1]);

      if (firstPage.length >= PAGE) {
        for (let offset = PAGE; offset < MAX_ROWS; offset += PAGE) {
          const page = await api.get('/devices', { query: { limit: PAGE, offset } });
          if (stopped || seq !== loadSeq) return;
          if (!page || page.length === 0) break;
          all.push(...page);
          fillDepartments();
          apply();
          if (page.length < PAGE) break;
        }
        if (all.length >= MAX_ROWS) toast(t('devices.truncated', { n: MAX_ROWS }), { kind: 'warning' });
      }
    } catch (e) {
      if (stopped || seq !== loadSeq) return;
      if (!loaded) {
        mount(tableHost, errorState(e, load));
      } else {
        toastError(e);
      }
    }
  }

  function onSelection() {
    const n = table.selection.size;
    bulkBar.hidden = n === 0;
    bulkCount.textContent = t('devices.bulk.count', { n });
    if (n) resultLine.textContent = t('devices.result.selected', { shown: view.length, selected: n });
  }

  // ------------------------------------------------------------------ events
  let timer = 0;
  search.addEventListener('input', () => {
    clearTimeout(timer);
    timer = setTimeout(() => {
      state.text = search.value;
      apply();
    }, 120);
  });
  for (const [sel, key] of [[statusSel, 'status'], [deptSel, 'department'], [roleSel, 'role'], [onlineSel, 'online']]) {
    sel.addEventListener('change', () => {
      state[key] = sel.value;
      apply();
    });
  }
  container.addEventListener('keydown', (ev) => {
    if (ev.key === 'Enter' && !ev.ctrlKey && !ev.metaKey && ev.target.closest && ev.target.closest('tr[data-row-id]') && ev.target.tagName !== 'BUTTON' && ev.target.tagName !== 'INPUT') {
      const row = table.focusedRow();
      if (row) ctx.go(['devices', row.deviceId]);
    }
  });
  setActiveTable(table);

  // ------------------------------------------------------------------ export
  function exportCsv(selectedOnly) {
    const rows = (selectedOnly ? view.filter((d) => table.selection.has(d.deviceId)) : view).map((d) => [
      d.deviceId, d.name, d.department || '', d.role, d.status, d.serial, d.enrolledAt ? new Date(d.enrolledAt).toISOString() : '', d.certExpiry ? new Date(d.certExpiry).toISOString() : '', d.lastSeenAt ? new Date(d.lastSeenAt).toISOString() : '', d.online ? 'yes' : 'no',
    ]);
    const csv = toCsv(['deviceId', 'name', 'department', 'role', 'status', 'serial', 'enrolledAt', 'certExpiry', 'lastSeenAt', 'online'], rows);
    downloadText('flash-hub-devices.csv', csv);
    toast(t('devices.exported', { n: rows.length }), { kind: 'success' });
  }

  // ------------------------------------------------------------------ revoke
  /** Asks for confirmation; resolves to `{reason}` or null. */
  function askRevoke(devices) {
    return new Promise((resolve) => {
      const single = devices.length === 1;
      const phrase = single ? devices[0].name || 'revoke' : 'revoke';
      const reason = textInput({ maxlength: 200, value: '', placeholder: t('devices.revoke.reason.placeholder') });
      const rf = field({ label: t('devices.revoke.reason'), control: reason, hint: t('devices.revoke.reason.hint') });
      const typed = textInput({ autocomplete: 'off' });
      typed.setAttribute('data-autofocus', '');
      const tf = field({ label: t('confirm.type', { text: phrase }), control: typed });
      const ok = button({ label: single ? t('devices.revoke.confirm') : t('devices.revoke.confirmMany', { n: devices.length }), variant: 'danger', disabled: true });
      typed.addEventListener('input', () => {
        ok.disabled = typed.value.trim() !== phrase;
      });
      const list = single
        ? null
        : h('ul', { class: 'compact-list' }, devices.slice(0, 8).map((d) => h('li', { text: d.name || shortId(d.deviceId) })), devices.length > 8 ? h('li', { class: 'muted', text: t('devices.revoke.more', { n: devices.length - 8 }) }) : null);
      const dlg = openDialog({
        title: single ? t('devices.revoke.title', { name: devices[0].name || shortId(devices[0].deviceId) }) : t('devices.revoke.titleMany', { n: devices.length }),
        size: 'sm',
        body: [
          banner({ tone: 'warn', text: single ? t('devices.revoke.effect') : t('devices.revoke.effectMany', { n: devices.length }) }),
          list,
          h('p', { class: 'muted', text: t('devices.revoke.stepup') }),
          rf.el,
          tf.el,
        ],
        actions: [button({ label: t('common.cancel'), variant: 'ghost', on: { click: () => dlg.close(null) } }), ok],
        onClose: (r) => resolve(r || null),
      });
      ok.addEventListener('click', () => dlg.close({ reason: reason.value.trim() || t('devices.revoke.reason.default') }));
      typed.addEventListener('keydown', (ev) => {
        if (ev.key === 'Enter' && !ok.disabled) ok.click();
      });
    });
  }

  async function revokeOne(device, reason) {
    return guarded('device.revoke', device.deviceId, (id) => api.post('/devices/' + encodeURIComponent(device.deviceId) + '/revoke', { reason }, { stepUp: id }));
  }

  function replaceDevice(updated) {
    const i = all.findIndex((d) => d.deviceId === updated.deviceId);
    if (i >= 0) all[i] = updated;
    apply();
  }

  async function revokeFlow(device) {
    const answer = await askRevoke([device]);
    if (!answer) return null;
    const updated = await revokeOne(device, answer.reason);
    if (updated) {
      replaceDevice(updated);
      toast(t('devices.revoke.done', { name: device.name || shortId(device.deviceId) }), { kind: 'success' });
      events.emit('devices-changed');
    }
    return updated || null;
  }

  async function unrevokeFlow(device) {
    const updated = await guarded('device.unrevoke', device.deviceId, (id) => api.post('/devices/' + encodeURIComponent(device.deviceId) + '/unrevoke', {}, { stepUp: id }));
    if (updated) {
      replaceDevice(updated);
      toast(t('devices.unrevoke.done', { name: device.name || shortId(device.deviceId) }), { kind: 'success' });
    }
    return updated || null;
  }

  async function replaceFlow(device) {
    const sel = selectInput([{ value: '', label: t('devices.move.none') }, ...departments.map((d) => ({ value: d.id, label: d.name }))], device.department || '', { ariaLabel: t('devices.move.label') });
    const df = field({ label: t('devices.col.department'), control: sel });
    const reason = textInput({ maxlength: 200, value: '', placeholder: t('devices.revoke.reason.placeholder') });
    const rf = field({ label: t('devices.revoke.reason'), control: reason, hint: t('devices.revoke.reason.hint') });
    const note = textInput({ maxlength: 200, value: '', placeholder: t('devices.replace.note.placeholder') });
    const nf = field({ label: t('devices.replace.note'), control: note });
    const groupBox = h('fieldset', { class: 'fieldset' });
    const groupBoxes = new Map();
    const drawGroups = () => {
      groupBoxes.clear();
      const targetDept = orgAdmin ? sel.value : (device.department || '');
      const list = filterReplaceGroups(groups, targetDept);
      mount(groupBox, h('legend', { text: t('devices.replace.groups') }));
      if (list.length === 0) {
        groupBox.appendChild(h('p', { class: 'muted small', text: t('devices.replace.groups.none') }));
        return;
      }
      for (const g of list) {
        const allow = h('input', { type: 'checkbox' });
        const auto = h('input', { type: 'checkbox' });
        auto.addEventListener('change', () => {
          if (auto.checked) allow.checked = true;
        });
        allow.addEventListener('change', () => {
          if (!allow.checked) auto.checked = false;
        });
        groupBoxes.set(g.id, { allow, auto });
        groupBox.appendChild(
          h(
            'div',
            { class: 'group-pick' },
            h('span', { class: 'group-pick-name', text: g.name }),
            h('label', { class: 'check check-inline' }, allow, h('span', { text: t('devices.replace.groups.allow') })),
            h('label', { class: 'check check-inline' }, auto, h('span', { text: t('devices.replace.groups.autoJoin') })),
          ),
        );
      }
      groupBox.appendChild(h('p', { class: 'muted small', text: t('devices.replace.groups.hint') }));
    };
    if (orgAdmin) sel.addEventListener('change', drawGroups);
    drawGroups();
    const go = button({ label: t('devices.replace.confirm'), variant: 'danger' });

    const answer = await new Promise((resolve) => {
      const dlg = openDialog({
        title: t('devices.replace.title', { name: device.name || shortId(device.deviceId) }),
        size: 'sm',
        body: [
          banner({ tone: 'warn', text: t('devices.replace.effect') }),
          orgAdmin ? df.el : null,
          rf.el,
          groupBox,
          nf.el,
        ],
        actions: [button({ label: t('common.cancel'), variant: 'ghost', on: { click: () => dlg.close(null) } }), go],
        onClose: (r) => resolve(r || null),
      });
      go.addEventListener('click', () => {
        const allowed = [];
        const auto = [];
        for (const [gid, b] of groupBoxes) {
          if (b.allow.checked) allowed.push(gid);
          if (b.auto.checked) auto.push(gid);
        }
        dlg.close(buildReplacePayload({
          orgAdmin,
          selectedDepartment: sel.value,
          currentDepartment: device.department,
          reason: reason.value,
          note: note.value,
          allowedGroups: allowed,
          autoJoinGroups: auto,
          defaultReason: t('devices.replace.defaultReason'),
        }));
      });
    });

    if (!answer) return null;

    const res = await guarded('device.replace', device.deviceId, (id) =>
      api.post('/devices/' + encodeURIComponent(device.deviceId) + '/replace', answer, { stepUp: id })
    );

    if (res) {
      replaceDevice(res.oldDevice);
      events.emit('devices-changed');
      const linkInput = textInput({ value: res.invite.link, readonly: true });
      const copy = copyButton({ text: res.invite.link, label: t('common.copy') });
      const resDlg = openDialog({
        title: t('devices.replace.result.title'),
        size: 'sm',
        body: [
          h('p', { class: 'muted', text: t('devices.replace.result.text') }),
          h('div', { class: 'inline-form' }, linkInput, copy),
        ],
        actions: [button({ label: t('common.close'), variant: 'primary', on: { click: () => resDlg.close(true) } })],
      });
      toast(t('devices.replace.done', { name: device.name || shortId(device.deviceId) }), { kind: 'success' });
      return res.oldDevice;
    }
    return null;
  }

  async function bulkRevokeFlow() {
    const targets = view.filter((d) => table.selection.has(d.deviceId) && d.status === 'ACTIVE');
    if (targets.length === 0) {
      toast(t('devices.bulk.noneActive'), { kind: 'warning' });
      return;
    }
    const answer = await askRevoke(targets);
    if (!answer) return;
    const bar = h('progress', { class: 'progress', max: String(targets.length), value: '0', 'aria-label': t('devices.bulk.progress') });
    const status = h('p', { role: 'status', 'aria-live': 'polite', text: t('devices.bulk.running', { done: 0, n: targets.length }) });
    const failures = h('ul', { class: 'compact-list bad-list' });
    const stop = { requested: false };
    const stopBtn = button({ label: t('common.stop'), variant: 'ghost', on: { click: () => { stop.requested = true; } } });
    const dlg = openDialog({ title: t('devices.bulk.title'), size: 'sm', dismissible: false, body: [status, bar, failures], actions: [stopBtn] });
    let done = 0;
    let ok = 0;
    for (const d of targets) {
      if (stop.requested) break;
      let updated;
      try {
        updated = await guarded('device.revoke', d.deviceId, (id) => api.post('/devices/' + encodeURIComponent(d.deviceId) + '/revoke', { reason: answer.reason }, { stepUp: id }), { rethrow: true });
        if (!updated) break; // the confirmation was cancelled or refused: stop here, nothing else is revoked
      } catch (e) {
        failures.appendChild(h('li', { text: (d.name || shortId(d.deviceId)) + ': ' + ((e && e.message) || t('error.generic')) }));
      }
      done += 1;
      if (updated) {
        ok += 1;
        const i = all.findIndex((x) => x.deviceId === updated.deviceId);
        if (i >= 0) all[i] = updated;
      }
      bar.value = done;
      status.textContent = t('devices.bulk.running', { done, n: targets.length });
    }
    mount(dlg.el.querySelector('.dialog-foot'), button({ label: t('common.close'), variant: 'primary', on: { click: () => dlg.close() } }));
    status.textContent = t('devices.bulk.finished', { ok, failed: failures.childNodes.length, skipped: targets.length - done });
    table.selection.clear();
    apply();
    events.emit('devices-changed');
  }

  function bulkMoveFlow() {
    const targets = view.filter((d) => table.selection.has(d.deviceId));
    if (!targets.length) return;
    const sel = selectInput([{ value: '', label: t('devices.move.none') }, ...departments.map((d) => ({ value: d.id, label: d.name }))], '', { ariaLabel: t('devices.move.label') });
    const f = field({ label: t('devices.move.label'), control: sel });
    const go = button({ label: t('devices.move.submit', { n: targets.length }), variant: 'primary' });
    const dlg = openDialog({ title: t('devices.bulk.move'), size: 'sm', body: [h('p', { class: 'muted', text: t('devices.move.text', { n: targets.length }) }), f.el], actions: [button({ label: t('common.cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), go] });
    go.addEventListener('click', () =>
      withBusy(go, async () => {
        let ok = 0;
        for (const d of targets) {
          try {
            const updated = await moveDevice(d.deviceId, sel.value || null);
            if (!updated) break;
            const i = all.findIndex((x) => x.deviceId === d.deviceId);
            if (i >= 0) all[i] = updated;
            ok += 1;
          } catch (e) {
            toastError(e);
            break;
          }
        }
        dlg.close();
        if (ok) toast(t('devices.move.done', { n: ok }), { kind: 'success' });
        table.selection.clear();
        fillDepartments();
        apply();
      }),
    );
  }

  // ------------------------------------------------------------------ drawer
  let quiet = false;
  function closeDrawerQuiet() {
    if (!drawer) return;
    const d = drawer;
    drawer = null;
    quiet = true;
    d.close();
    quiet = false;
  }

  async function openDevice(id) {
    closeDrawerQuiet();
    const device = await api.get('/devices/' + encodeURIComponent(id))
      .catch(() => all.find((d) => d.deviceId === id));
    if (stopped || ctx.segments[1] !== id) return;
    if (!device) {
      toast(t('devices.notFound'), { kind: 'warning' });
      ctx.replaceHash(['devices']);
      return;
    }
    const body = h('div', { class: 'stack' });
    drawer = openDrawer({
      title: device.name || shortId(device.deviceId),
      body,
      onClose: () => {
        drawer = null;
        if (!stopped && !quiet && ctx.segments[1]) ctx.replaceHash(['devices']);
      },
    });
    renderDrawer(body, device);
  }

  function renderDrawer(body, device) {
    const fingerprintHost = h('div', { class: 'fp-row' });
    sha256Hex(device.subjectPublicKey).then((hex) => {
      if (!hex) return;
      mount(fingerprintHost, renderFingerprint(hex, { label: t('devices.fingerprint.visual'), pixel: 10 }), h('div', { class: 'stack tight' }, mono(groupText(hex, 8), 'wrap'), copyButton({ text: hex, label: t('devices.fingerprint.copy') })));
    });
    const name = textInput({ value: device.name, maxlength: 128 });
    const nf = field({ label: t('devices.rename'), control: name });
    const saveName = button({ label: t('common.save'), size: 'sm', variant: 'secondary' });
    saveName.addEventListener('click', () =>
      withBusy(saveName, async () => {
        nf.clearError();
        if (!name.value.trim()) return nf.setError(t('devices.rename.required'));
        try {
          const updated = await api.put('/devices/' + encodeURIComponent(device.deviceId), { name: name.value.trim() });
          replaceDevice(updated);
          toast(t('devices.rename.done'), { kind: 'success' });
          renderDrawer(body, updated);
        } catch (e) {
          nf.setError(e.message || t('error.generic'));
        }
        return undefined;
      }),
    );
    const unlockRow = renderNameLockControls(device, {
      onUnlock: (btn) =>
        withBusy(btn, async () => {
          try {
            const updated = await api.post('/devices/' + encodeURIComponent(device.deviceId) + '/unlock-name', {});
            replaceDevice(updated);
            toast(t('devices.nameLocked.unlocked'), { kind: 'success' });
            renderDrawer(body, updated);
          } catch (e) {
            toastError(e);
          }
          return undefined;
        }),
    });
    const dept = selectInput([{ value: '', label: t('devices.move.none') }, ...departments.map((d) => ({ value: d.id, label: d.name }))], device.department || '', { ariaLabel: t('devices.move.label') });
    const df = field({ label: t('devices.move.label'), control: dept, hint: t('devices.move.hint') });
    const saveDept = button({ label: t('common.save'), size: 'sm', variant: 'secondary' });
    saveDept.addEventListener('click', () =>
      withBusy(saveDept, async () => {
        try {
          const updated = await moveDevice(device.deviceId, dept.value || null);
          if (!updated) return;
          replaceDevice(updated);
          toast(t('devices.move.done', { n: 1 }), { kind: 'success' });
          renderDrawer(body, updated);
        } catch (e) {
          df.setError(e.message || t('error.generic'));
        }
      }),
    );
    const history = h('div', { class: 'stack tight' }, skeleton('lines', 3));
    if (orgAdmin) api
      .get('/audit', { query: { text: device.deviceId, order: 'desc', limit: 20 } })
      .then((page) => {
        mount(history, page.entries.length ? h('ul', { class: 'event-list' }, page.entries.map((e) => h('li', {}, h('span', { class: 'event-action', text: e.action }), h('span', { class: 'event-detail', text: e.actor }), h('span', { class: 'event-time' }, timeEl(e.timestampMs))))) : h('p', { class: 'muted', text: t('devices.history.empty') }));
      })
      .catch((e) => mount(history, errorState(e)));

    const actions = [];
    if (device.status === 'ACTIVE') {
      if (orgAdmin) {
        const revoke = button({ label: t('devices.revoke.button'), icon: 'lock', variant: 'danger' });
        revoke.addEventListener('click', async () => {
          const res = await revokeFlow(device);
          if (res) renderDrawer(body, res);
        });
        actions.push(revoke);
      }
      const replace = button({ label: t('devices.replace.button'), icon: 'refresh', variant: 'secondary' });
      replace.addEventListener('click', async () => {
        const res = await replaceFlow(device);
        if (res) renderDrawer(body, res);
      });
      actions.push(replace);
    } else if (orgAdmin && device.status === 'REVOKED') {
      const un = button({ label: t('devices.unrevoke.button'), icon: 'refresh', variant: 'secondary' });
      un.addEventListener('click', async () => {
        const res = await unrevokeFlow(device);
        if (res) renderDrawer(body, res);
      });
      actions.push(un);
    }
    const replacementLabel = {
      IN_PROGRESS: 'devices.replace.state.inProgress',
      INVITE_ISSUED: 'devices.replace.state.issued',
      FAILED: 'devices.replace.state.failed',
    }[device.replacementState];
    mount(
      body,
      h('div', { class: 'drawer-status' }, statusBadge(device.status), device.online ? badge(t('devices.online'), 'ok') : null, device.nameLocked ? badge(t('devices.nameLocked.badge'), 'accent') : null),
      replacementLabel ? banner({
        tone: device.replacementState === 'FAILED' ? 'bad' : 'info',
        text: t(replacementLabel),
      }) : null,
      device.status === 'REVOKED' ? banner({ tone: 'bad', text: t('devices.revoked.note') }) : null,
      dl([
        [t('devices.col.role'), t('role.' + device.role)],
        [t('devices.col.department'), device.department || h('span', { class: 'muted', text: t('devices.noDepartment') })],
        [t('devices.detail.enrolled'), timeEl(device.enrolledAt)],
        [t('devices.col.lastSeen'), device.online ? t('devices.online') : device.lastSeenAt ? timeEl(device.lastSeenAt) : t('devices.never')],
        [t('devices.col.cert'), device.certExpiry ? h('span', {}, formatDateTime(device.certExpiry)) : null],
      ]),
      actions.length ? h('div', { class: 'form-actions start' }, actions) : null,
      h('div', { class: 'inline-form' }, nf.el, saveName),
      unlockRow,
      orgAdmin ? h('div', { class: 'inline-form' }, df.el, saveDept) : null,
      orgAdmin ? h('h3', { class: 'subhead', text: t('devices.history') }) : null,
      orgAdmin ? history : null,
      h(
        'details',
        { class: 'tech' },
        h('summary', { text: t('devices.tech') }),
        dl([
          [t('devices.tech.id'), mono(device.deviceId, 'wrap')],
          [t('devices.tech.serial'), mono(String(device.serial))],
          [t('devices.tech.invite'), device.inviteId ? mono(device.inviteId, 'wrap') : null],
          [t('devices.replace.inviteId'), device.replacementInviteId ? mono(device.replacementInviteId, 'wrap') : null],
          [t('devices.tech.fingerprint'), fingerprintHost],
        ]),
      ),
    );
  }

  const off = events.on('devices-changed', () => {});
  load();
  return {
    destroy() {
      stopped = true;
      clearTimeout(timer);
      setActiveTable(null);
      closeDrawerQuiet();
      off();
    },
    onRoute(next) {
      ctx = { ...ctx, ...next };
      if (!loaded) return;
      if (next.segments[1]) openDevice(next.segments[1]);
      else closeDrawerQuiet();
    },
  };
}
