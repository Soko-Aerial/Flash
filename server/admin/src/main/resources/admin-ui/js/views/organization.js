// Organization: departments, groups (visibility, join mode, administrators, members) and the join-request inbox. A pending request is the
// one thing an administrator must not miss, so the tab carries a count and so does the navigation.

import { h, mount } from '../dom.js';
import { t } from '../i18n.js';
import { api } from '../app.js';
import { formatNumber, shortId, slugify } from '../format.js';
import { pageHeader, button, badge, banner, emptyState, textInput, selectInput, switchInput, field, withBusy, timeEl, tabs, skeleton, errorState, mono, dl } from '../ui/widgets.js';
import { createTable } from '../ui/table.js';
import { openDialog, openDrawer, confirmDialog } from '../ui/dialog.js';
import { toast, toastError } from '../ui/toast.js';
import { setActiveTable } from '../shortcuts.js';
import { devicePicker, loadDeviceNames, deviceLabel } from './devicepicker.js';
import { moveDevice, statusBadge } from './devices.js';
import { isOrgAdmin, session } from '../state.js';
import { icon } from '../icons.js';
import { iconButton } from '../ui/widgets.js';
import { consoleProfile, SIMPLE } from '../profile.js';
import { departmentPeople } from '../simple.js';

/** True when the console user may view/toggle cross-department contact for [dept] (hidden departments only). */
export function canEditDepartmentExternalContact(dept, orgAdmin = isOrgAdmin(), headDepartments = session.departments) {
  if (!dept || !dept.hidden) return false;
  if (orgAdmin) return true;
  return Array.isArray(headDepartments) && headDepartments.some((d) => d && d.id === dept.id);
}

/** Builds the hidden-department external-contact switch and help text using textContent only. */
export function renderDepartmentExternalContactControl(
  dept,
  { orgAdmin = isOrgAdmin(), headDepartments = session.departments, onToggle } = {},
) {
  if (!canEditDepartmentExternalContact(dept, orgAdmin, headDepartments)) return null;
  const sw = switchInput({
    label: t('org.dept.externalContact'),
    checked: !!dept.externalContact,
    on: {
      change: (ev) => {
        if (onToggle) onToggle(!!ev.target.checked, ev.target);
      },
    },
  });
  return h('div', { class: 'field' }, sw, h('p', { class: 'hint', text: t('org.dept.externalContact.help') }));
}

function joinModeBadge(mode) {
  return badge(t('org.join.' + mode), mode === 'OPEN_IN_SCOPE' ? 'ok' : mode === 'ADMIN_ONLY' ? 'neutral' : 'accent');
}

/** Chips of devices with a remove button each. */
function deviceChips(ids, names, onRemove, label) {
  if (!ids.length) return h('p', { class: 'muted small', text: t('org.noDevices') });
  return h(
    'ul',
    { class: 'chip-list', 'aria-label': label },
    ids.map((id) => h('li', { class: 'chip' }, h('span', { text: deviceLabel(names, id) }), iconButton({ icon: 'close', label: t('org.remove', { name: deviceLabel(names, id) }), on: { click: () => onRemove(id) } }))),
  );
}

export function mountOrganization(container, ctx) {
  let stopped = false;
  let departments = [];
  let groups = [];
  let requests = [];
  let names = new Map();
  let ready = false;
  const focusRequests = !!ctx.focusRequests;
  let current = focusRequests ? 'requests' : ctx.query.tab === 'groups' ? 'groups' : 'departments';

  const tabBar = tabs({
    label: t('org.tabs'),
    selected: current,
    items: focusRequests
      ? [{ id: 'requests', label: t('org.tab.requests') }]
      : [
          { id: 'departments', label: t('org.tab.departments') },
          { id: 'groups', label: t('org.tab.groups') },
        ],
    onSelect: (id) => {
      current = id;
      if (!ready || focusRequests) return;
      ctx.replaceQuery({ tab: id === 'departments' ? '' : id });
      renderTab();
    },
  });
  const panel = tabBar.panel;
  const pageSub = h('p', { class: 'page-sub', text: focusRequests ? t('org.req.count', { n: 0 }) : t('org.sub') });
  const head = pageHeader({ title: focusRequests ? t('org.tab.requests') : consoleProfile() === SIMPLE ? t('simple.org.title') : t('org.title') });
  head.querySelector('.page-titles').appendChild(pageSub);
  if (focusRequests) tabBar.el.hidden = true;
  mount(container, head, tabBar.el, panel);

  function renderTab() {
    setActiveTable(null);
    ({ departments: renderDepartments, groups: renderGroups, requests: renderRequests })[current]();
  }

  async function loadAll() {
    mount(panel, skeleton('table', 5));
    try {
      [departments, groups, requests, names] = await Promise.all([api.get('/departments'), api.get('/groups'), api.get('/join-requests'), loadDeviceNames().catch(() => new Map())]);
      if (stopped) return;
      tabBar.setBadge('requests', requests.length);
      ctx.setBadge('requests', requests.length);
      pageSub.textContent = focusRequests ? t('org.req.count', { n: requests.length }) : t('org.lede.counts', { departments: departments.length, groups: groups.length, requests: requests.length });
      ready = true;
      renderTab();
    } catch (e) {
      if (!stopped) mount(panel, errorState(e, loadAll));
    }
  }

  // ------------------------------------------------------------------ departments
  function renderDepartments() {
    const tableHost = h('div', { class: 'table-host' });
    const create = () => button({ label: t('org.dept.create'), icon: 'plus', variant: 'primary', on: { click: () => editDepartment(null) } });
    mount(panel, isOrgAdmin() && departments.length ? h('div', { class: 'section-actions' }, create()) : null, tableHost);
    if (!departments.length) {
      mount(tableHost, emptyState({ title: t('org.dept.empty.title'), text: isOrgAdmin() ? t('org.dept.empty.text') : t('scope.noDepartments'), glyph: 'org', action: isOrgAdmin() ? create() : null }));
      return;
    }
    const table = createTable({
      ariaLabel: t('org.dept.table'),
      rowId: (d) => d.id,
      rowLabel: (d) => d.name,
      onOpen: (d) => openDepartment(d),
      columns: [
        { key: 'name', label: t('org.col.name'), primary: true, render: (d) => h('span', { class: 'cell-stack' }, h('span', { class: 'cell-title', text: d.name }), consoleProfile() === SIMPLE ? h('span', { class: 'cell-sub', text: d.adminDeviceIds.length ? t('org.dept.headsLine', { names: d.adminDeviceIds.map((id) => deviceLabel(names, id)).join(', ') }) : t('org.dept.noHead') }) : h('span', { class: 'cell-sub mono', text: d.id })) },
        { key: 'hidden', label: t('org.dept.hidden'), className: 'hide-sm', render: (d) => (d.hidden ? badge(t('org.vis.HIDDEN'), 'accent') : h('span', { class: 'muted', text: '—' })) },
        { key: 'members', label: t('org.col.members'), className: 'num', render: (d) => formatNumber(d.memberCount) },
        { key: 'groups', label: t('org.col.groups'), className: 'num', render: (d) => formatNumber(d.groupCount) },
        { key: 'admins', label: t('org.col.admins'), className: 'hide-sm', render: (d) => (d.adminDeviceIds.length ? d.adminDeviceIds.map((id) => deviceLabel(names, id)).join(', ') : h('span', { class: 'muted', text: t('org.noAdmins') })) },
      ],
    });
    table.update({ rows: departments });
    tableHost.appendChild(table.el);
    setActiveTable(table);
  }

  /**
   * What a row click shows: the department as it is now (summary, administrators, the devices that carry it, its groups).
   * Changing anything is one click further (Edit), so reading a department never risks changing it.
   */
  function openDepartment(dept) {
    const body = h('div', { class: 'stack' });
    const edit = button({ label: t('org.dept.details.edit'), icon: 'edit', variant: 'primary' });
    const drawer = openDrawer({
      title: dept.name,
      body,
      actions: [button({ label: t('common.close'), variant: 'ghost', on: { click: () => drawer.close() } }), isOrgAdmin() ? edit : null],
    });
    edit.addEventListener('click', () => {
      drawer.close();
      editDepartment(dept);
    });

    const deptGroups = groups.filter((g) => g.departmentId === dept.id);
    const summary = dl([
      [t('org.dept.details.id'), mono(dept.id)],
      [t('org.dept.details.visibility'), dept.hidden ? badge(t('org.vis.HIDDEN'), 'accent') : badge(t('org.vis.LISTED'), 'neutral')],
      [t('org.col.members'), formatNumber(dept.memberCount)],
      [t('org.col.groups'), formatNumber(dept.groupCount)],
    ]);
    const admins = dept.adminDeviceIds.length
      ? h('ul', { class: 'compact-list' }, dept.adminDeviceIds.map((id) => h('li', { text: deviceLabel(names, id) })))
      : h('p', { class: 'muted small', text: t('org.noAdmins') });
    const groupList = deptGroups.length
      ? h(
          'ul',
          { class: 'compact-list' },
          deptGroups.map((g) =>
            h('li', {}, h('span', { text: g.name }), ' ', joinModeBadge(g.joinMode), ' ', h('span', { class: 'muted small', text: t('org.dept.details.groupMembers', { n: formatNumber(g.memberDeviceIds.length) }) })),
          ),
        )
      : h('p', { class: 'muted small', text: t('org.dept.details.noGroups') });
    const extMessage = h('div', { 'aria-live': 'polite' });
    const extControl = renderDepartmentExternalContactControl(dept, {
      onToggle: async (next, input) => {
        input.disabled = true;
        mount(extMessage);
        try {
          const updated = await api.put('/departments/' + encodeURIComponent(dept.id), { externalContact: next });
          dept.externalContact = !!(updated && updated.externalContact);
          const row = departments.find((x) => x.id === dept.id);
          if (row) row.externalContact = dept.externalContact;
          input.checked = dept.externalContact;
          toast(t('org.dept.externalContact.saved'), { kind: 'success' });
        } catch (e) {
          input.checked = !next;
          mount(extMessage, banner({ tone: 'bad', text: (e && e.message) || t('error.generic') }));
        } finally {
          input.disabled = false;
        }
      },
    });
    const membersHost = h('div', { 'aria-live': 'polite' }, skeleton('table', 3));
    const peopleMessage = h('div', { 'aria-live': 'polite' });
    const orgAdmin = isOrgAdmin();
    const simple = consoleProfile() === SIMPLE;
    let rows = [];

    // The people of the department, heads first, with the actions an organisation administrator needs right here: add someone,
    // make or stop being head, remove from the department. A department head sees the list without the actions.
    const peopleActions = orgAdmin
      ? h(
          'div',
          { class: 'dept-people-actions' },
          devicePicker({
            label: t('org.dept.addPeople.label', { dept: dept.name }),
            exclude: () => new Set(rows.map((d) => d.deviceId)),
            onPick: (d) => addPerson(d),
          }).el,
          simple ? h('a', { class: 'btn btn-secondary', href: '#/invite?department=' + encodeURIComponent(dept.id) }, icon('plus', { size: 16 }), h('span', { text: t('org.dept.inviteHere') })) : null,
        )
      : null;

    function drawPeople() {
      const people = departmentPeople(rows, dept);
      if (!people.length) return mount(membersHost, h('p', { class: 'muted small', text: t('org.dept.members.none') }));
      return mount(
        membersHost,
        h('ul', { class: 'person-list', role: 'list' }, people.map((d) => personRow(d))),
      );
    }

    function personRow(d) {
      const name = d.name || shortId(d.deviceId);
      const meta = h(
        'div',
        { class: 'person-meta muted small' },
        d.online ? h('span', { class: 'online' }, h('span', { class: 'dot', 'aria-hidden': 'true' }), t('devices.online')) : d.lastSeenAt ? timeEl(d.lastSeenAt) : null,
      );
      const actions = orgAdmin
        ? h(
            'div',
            { class: 'person-actions' },
            d.joinedAsHead
              ? null
              : button({ label: d.head ? t('org.dept.dropHead') : t('org.dept.makeHead'), variant: 'ghost', size: 'sm', on: { click: (ev) => setHead(d, !d.head, ev.currentTarget) } }),
            button({ label: t('org.dept.removeFrom'), variant: 'ghost', size: 'sm', ariaLabel: t('org.dept.removeFrom.label', { name, dept: dept.name }), on: { click: (ev) => removePerson(d, ev.currentTarget) } }),
          )
        : null;
      return h(
        'li',
        { class: 'person-row' },
        h('span', { class: 'person-avatar', 'aria-hidden': 'true', text: (name.trim()[0] || '?').toUpperCase() }),
        h(
          'div',
          { class: 'person-text' },
          h('div', { class: 'person-name' }, h('span', { text: name }), d.head ? badge(t('org.dept.headBadge'), 'accent') : null),
          meta,
          d.joinedAsHead && orgAdmin ? h('p', { class: 'muted small', text: t('org.dept.joinedAsHead') }) : null,
        ),
        actions,
      );
    }

    /** The panel's count line and heading, from the loaded people once they are known. */
    function drawCount(n) {
      countLine.textContent = t('org.dept.peopleCount', { n: Number(n) || 0 }) + ' · ' + (dept.hidden ? t('org.vis.HIDDEN') : t('org.vis.LISTED'));
      peopleHeading.textContent = t('org.dept.people') + ' · ' + t('org.dept.headCount', { n: headCount() });
    }

    function syncRow() {
      const row = departments.find((x) => x.id === dept.id);
      if (row) {
        row.adminDeviceIds = dept.adminDeviceIds;
        row.memberCount = rows.filter((d) => d.status !== 'REVOKED').length;
      }
      drawCount(departmentPeople(rows, dept).length);
      if (!stopped && current === 'departments') renderDepartments();
    }

    async function addPerson(d) {
      mount(peopleMessage);
      try {
        const updated = await moveDevice(d.deviceId, dept.id);
        if (!updated) return;
        names.set(d.deviceId, { name: d.name });
        rows = [...rows.filter((x) => x.deviceId !== updated.deviceId), updated];
        drawPeople();
        syncRow();
        toast(t('org.dept.memberAdded', { name: d.name || shortId(d.deviceId) }), { kind: 'success' });
      } catch (e) {
        mount(peopleMessage, banner({ tone: 'bad', text: (e && e.message) || t('error.generic') }));
      }
    }

    async function refreshDepartment() {
      const list = await api.get('/departments');
      const fresh = Array.isArray(list) ? list.find((x) => x.id === dept.id) : null;
      if (fresh) dept.adminDeviceIds = fresh.adminDeviceIds || [];
      return fresh;
    }

    async function removePerson(d, btn) {
      await withBusy(btn, async () => {
        mount(peopleMessage);
        try {
          if (!(await moveDevice(d.deviceId, null))) return;
          rows = rows.filter((x) => x.deviceId !== d.deviceId);
          // Moving the device out of the department already clears it from adminDeviceIds on the hub;
          // re-read the department instead of sending a stale PUT that could overwrite concurrent head changes.
          await refreshDepartment().catch(() => {
            dept.adminDeviceIds = dept.adminDeviceIds.filter((id) => id !== d.deviceId);
          });
          drawPeople();
          syncRow();
          toast(t('org.dept.memberRemoved', { name: d.name || shortId(d.deviceId) }), { kind: 'success' });
        } catch (e) {
          mount(peopleMessage, banner({ tone: 'bad', text: (e && e.message) || t('error.generic') }));
        }
      });
    }

    async function setHead(d, makeHead, btn) {
      await withBusy(btn, async () => {
        mount(peopleMessage);
        try {
          await refreshDepartment();
          const next = makeHead ? [...new Set([...dept.adminDeviceIds, d.deviceId])] : dept.adminDeviceIds.filter((id) => id !== d.deviceId);
          const updated = await api.put('/departments/' + encodeURIComponent(dept.id), { adminDeviceIds: next });
          dept.adminDeviceIds = (updated && updated.adminDeviceIds) || next;
          drawPeople();
          syncRow();
          const name = d.name || shortId(d.deviceId);
          toast(t(makeHead ? 'org.dept.madeHead' : 'org.dept.droppedHead', { name, dept: dept.name }), { kind: 'success' });
        } catch (e) {
          mount(peopleMessage, banner({ tone: 'bad', text: (e && e.message) || t('error.generic') }));
        }
      });
    }

    const headCount = () => departmentPeople(rows, dept).filter((d) => d.head).length;
    const peopleHeading = h('h3', { class: 'subhead', text: t('org.dept.people') });
    const countLine = h('p', { class: 'muted' });
    drawCount(dept.memberCount);
    mount(
      body,
      simple ? null : summary,
      simple ? countLine : null,
      extControl,
      extMessage,
      peopleHeading,
      peopleActions,
      peopleMessage,
      membersHost,
      simple ? null : h('h3', { class: 'subhead', text: t('org.dept.admins') }),
      simple ? null : admins,
      h('h3', { class: 'subhead', text: t('org.dept.details.groups') }),
      groupList,
    );

    api
      .get('/devices', { query: { department: dept.id, limit: 500 } })
      .then((list) => {
        if (stopped) return;
        rows = list;
        for (const d of list) names.set(d.deviceId, { name: d.name, status: d.status, department: d.department, role: d.role });
        drawPeople();
        drawCount(departmentPeople(rows, dept).length);
      })
      .catch((e) => {
        if (!stopped) mount(membersHost, banner({ tone: 'bad', text: e.message || t('error.generic') }));
      });
  }

  function editDepartment(dept) {
    const isNew = !dept;
    const name = textInput({ value: dept ? dept.name : '', maxlength: 128 });
    const nf = field({ label: t('org.dept.name'), control: name, required: true });
    const hiddenBox = h('input', { type: 'checkbox', class: 'check' });
    if (dept && dept.hidden) hiddenBox.checked = true;
    const hiddenField = field({ label: t('org.dept.hidden'), control: hiddenBox, hint: t('org.dept.hidden.help') });
    hiddenField.el.appendChild(h('p', { class: 'muted small', text: t('org.dept.hidden.note') }));
    const extSwitch = switchInput({ label: t('org.dept.externalContact'), checked: !!(dept && dept.externalContact) });
    const extInput = extSwitch.querySelector('input');
    const extWrap = h('div', { class: 'field', hidden: !hiddenBox.checked }, extSwitch, h('p', { class: 'hint', text: t('org.dept.externalContact.help') }));
    hiddenBox.addEventListener('change', () => {
      extWrap.hidden = !hiddenBox.checked;
    });
    let admins = dept ? [...dept.adminDeviceIds] : [];
    const adminHost = h('div');
    const draw = () => mount(adminHost, deviceChips(admins, names, (id) => { admins = admins.filter((x) => x !== id); draw(); }, t('org.dept.admins')));
    draw();
    const picker = devicePicker({ label: t('org.dept.addAdmin'), exclude: () => new Set(admins), onPick: (d) => { names.set(d.deviceId, { name: d.name }); admins.push(d.deviceId); draw(); } });
    const message = h('div', { 'aria-live': 'polite' });
    // Members: an organisation administrator moves devices in and out of the department here as well as on
    // Devices. A colleague an invite left without a department is added exactly this way, so the control also
    // lives where an administrator looks for it. A department head does not get it — moving a device is
    // organisation-administrator work and the API refuses it.
    const canMoveMembers = !isNew && isOrgAdmin();
    let memberRows = [];
    const memberHost = h('div');
    const memberMessage = h('div', { 'aria-live': 'polite' });
    const memberName = (d) => d.name || shortId(d.deviceId);
    const drawMembers = () =>
      mount(
        memberHost,
        memberRows.length
          ? h(
              'ul',
              { class: 'chip-list', 'aria-label': t('org.dept.members') },
              memberRows.map((d) =>
                h(
                  'li',
                  { class: 'chip' },
                  h('span', { text: memberName(d) }),
                  iconButton({ icon: 'close', label: t('org.dept.removeMember', { name: memberName(d) }), on: { click: () => removeMember(d) } }),
                ),
              ),
            )
          : h('p', { class: 'muted small', text: t('org.dept.members.none') }),
      );
    const bumpMemberCount = (delta) => {
      const row = departments.find((x) => x.id === dept.id);
      if (row) row.memberCount = Math.max(0, (row.memberCount || 0) + delta);
      if (!stopped && current === 'departments') renderDepartments();
    };
    async function removeMember(d) {
      try {
        if (!(await moveDevice(d.deviceId, null))) return;
        memberRows = memberRows.filter((x) => x.deviceId !== d.deviceId);
        drawMembers();
        bumpMemberCount(-1);
        toast(t('org.dept.memberRemoved', { name: memberName(d) }), { kind: 'success' });
      } catch (e) {
        mount(memberMessage, banner({ tone: 'bad', text: e.message || t('error.generic') }));
      }
    }
    const memberPicker = canMoveMembers
      ? devicePicker({
          label: t('org.dept.addMember'),
          exclude: () => new Set(memberRows.map((d) => d.deviceId)),
          onPick: async (d) => {
            try {
              const updated = await moveDevice(d.deviceId, dept.id);
              if (!updated) return;
              memberRows = [...memberRows, updated].sort((a, b) => memberName(a).localeCompare(memberName(b)));
              drawMembers();
              bumpMemberCount(1);
              toast(t('org.dept.memberAdded', { name: memberName(d) }), { kind: 'success' });
            } catch (e) {
              mount(memberMessage, banner({ tone: 'bad', text: e.message || t('error.generic') }));
            }
          },
        })
      : null;
    const memberSection = canMoveMembers
      ? [h('h3', { class: 'subhead', text: t('org.dept.members') }), h('p', { class: 'muted small', text: t('org.dept.members.hint') }), memberHost, memberPicker.el, memberMessage]
      : [];
    if (canMoveMembers) {
      drawMembers();
      api
        .get('/devices', { query: { department: dept.id, limit: 500 } })
        .then((rows) => {
          if (stopped) return;
          memberRows = rows;
          drawMembers();
        })
        .catch((e) => mount(memberMessage, banner({ tone: 'bad', text: e.message || t('error.generic') })));
    }
    const save = button({ label: isNew ? t('org.dept.create.submit') : t('common.save'), variant: 'primary' });
    const del = !isNew ? button({ label: t('org.dept.delete'), icon: 'trash', variant: 'danger', on: { click: () => deleteDepartment(dept, dlg) } }) : null;
    const dlg = openDialog({
      title: isNew ? t('org.dept.create') : t('org.dept.edit', { name: dept.name }),
      body: [nf.el, hiddenField.el, extWrap, h('h3', { class: 'subhead', text: t('org.dept.admins') }), h('p', { class: 'muted small', text: t('org.dept.admins.hint') }), adminHost, picker.el, ...memberSection, message],
      actions: [del, button({ label: t('common.cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), save],
    });
    save.addEventListener('click', () =>
      withBusy(save, async () => {
        nf.clearError();
        if (!name.value.trim()) {
          nf.setError(t('org.name.required'));
          return name.focus();
        }
        const wantHidden = hiddenBox.checked;
        const hiddenChanged = dept ? wantHidden !== !!dept.hidden : wantHidden;
        const proceed = !hiddenChanged || (await confirmDialog({ title: t('org.dept.hidden.confirm.title'), message: t('org.dept.hidden.confirm.text'), detail: t('org.dept.hidden.help'), confirmLabel: t('org.dept.hidden.confirm.ok'), danger: false }));
        if (!proceed) return undefined;
        try {
          const wantExternal = !!extInput.checked;
          if (isNew) {
            await createWithUniqueId((id) => api.post('/departments', { id, name: name.value.trim(), adminDeviceIds: admins, hidden: wantHidden, externalContact: wantExternal }), name.value);
          } else {
            await api.put('/departments/' + encodeURIComponent(dept.id), { name: name.value.trim(), adminDeviceIds: admins, hidden: wantHidden, externalContact: wantExternal });
          }
          dlg.close();
          toast(t(isNew ? 'org.dept.created' : 'org.dept.saved'), { kind: 'success' });
          await loadAll();
        } catch (e) {
          mount(message, banner({ tone: 'bad', text: e.message || t('error.generic'), actions: e.correlationId ? h('span', { class: 'ref', text: t('error.reference', { id: e.correlationId }) }) : null }));
        }
        return undefined;
      }),
    );
  }

  /** Creates with an id made from the name; on a clash it tries again with a short suffix. */
  async function createWithUniqueId(send, displayName) {
    const base = slugify(displayName);
    for (let i = 0; i < 4; i += 1) {
      const id = i === 0 ? base : base + '-' + Math.random().toString(36).slice(2, 6);
      try {
        return await send(id);
      } catch (e) {
        if (!(e && e.status === 409) || i === 3) throw e;
      }
    }
    return undefined;
  }

  async function deleteDepartment(dept, dlg) {
    const ok = await confirmDialog({ title: t('org.dept.delete.title', { name: dept.name }), message: t('org.dept.delete.text'), detail: dept.memberCount || dept.groupCount ? t('org.dept.delete.notEmpty') : undefined, confirmLabel: t('org.dept.delete'), danger: true, confirmText: dept.name });
    if (!ok) return;
    try {
      await api.del('/departments/' + encodeURIComponent(dept.id));
      dlg.close();
      toast(t('org.dept.deleted'), { kind: 'success' });
      await loadAll();
    } catch (e) {
      toastError(e);
    }
  }

  // ------------------------------------------------------------------ groups
  function renderGroups() {
    const tableHost = h('div', { class: 'table-host' });
    const canCreate = isOrgAdmin() || departments.length > 0;
    const create = () => button({ label: t('org.group.create'), icon: 'plus', variant: 'primary', on: { click: () => createGroup() } });
    mount(panel, canCreate && groups.length ? h('div', { class: 'section-actions' }, create()) : null, tableHost);
    if (!groups.length) {
      mount(tableHost, emptyState({ title: t('org.group.empty.title'), text: canCreate ? t('org.group.empty.text') : t('scope.noDepartments'), glyph: 'group', action: canCreate ? create() : null }));
      return;
    }
    const deptName = (id) => (departments.find((d) => d.id === id) || {}).name || t('org.group.orgWide');
    const table = createTable({
      ariaLabel: t('org.group.table'),
      rowId: (g) => g.id,
      rowLabel: (g) => g.name,
      onOpen: (g) => openGroup(g.id),
      columns: [
        { key: 'name', label: t('org.col.name'), primary: true, render: (g) => h('span', { class: 'cell-stack' }, h('span', { class: 'cell-title', text: g.name }), h('span', { class: 'cell-sub mono', text: g.id })) },
        { key: 'department', label: t('org.col.department'), className: 'hide-sm', render: (g) => deptName(g.departmentId) },
        { key: 'visibility', label: t('org.col.visibility'), className: 'hide-md', render: (g) => badge(t('org.vis.' + g.visibility), g.visibility === 'LISTED' ? 'neutral' : 'accent') },
        { key: 'join', label: t('org.col.join'), render: (g) => joinModeBadge(g.joinMode) },
        { key: 'members', label: t('org.col.members'), className: 'num', render: (g) => formatNumber(g.memberDeviceIds.length) },
        { key: 'pending', label: t('org.col.pending'), className: 'num hide-sm', render: (g) => (g.pendingCount ? badge(String(g.pendingCount), 'warn') : '0') },
      ],
    });
    table.update({ rows: groups });
    tableHost.appendChild(table.el);
    setActiveTable(table);
  }

  function createGroup() {
    const name = textInput({ maxlength: 128 });
    const nf = field({ label: t('org.group.name'), control: name, required: true });
    const departmentOptions = departments.map((d) => ({ value: d.id, label: d.name }));
    if (isOrgAdmin()) departmentOptions.unshift({ value: '', label: t('org.group.orgWide') });
    const dept = selectInput(departmentOptions, departmentOptions[0]?.value || '', { ariaLabel: t('org.col.department') });
    const df = field({ label: t('org.col.department'), control: dept, hint: t('org.group.department.hint') });
    const vis = selectInput([{ value: 'LISTED', label: t('org.vis.LISTED') }, { value: 'HIDDEN', label: t('org.vis.HIDDEN') }], 'LISTED', { ariaLabel: t('org.col.visibility') });
    const vf = field({ label: t('org.col.visibility'), control: vis, hint: t('org.vis.hint') });
    const join = selectInput(['REQUEST_APPROVAL', 'OPEN_IN_SCOPE', 'ADMIN_ONLY'].map((m) => ({ value: m, label: t('org.join.' + m) })), 'REQUEST_APPROVAL', { ariaLabel: t('org.col.join') });
    const jf = field({ label: t('org.col.join'), control: join, hint: t('org.join.hint') });
    const message = h('div', { 'aria-live': 'polite' });
    const save = button({ label: t('org.group.create.submit'), variant: 'primary' });
    const dlg = openDialog({ title: t('org.group.create'), body: [nf.el, df.el, vf.el, jf.el, message], actions: [button({ label: t('common.cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), save] });
    save.addEventListener('click', () =>
      withBusy(save, async () => {
        nf.clearError();
        if (!name.value.trim()) {
          nf.setError(t('org.name.required'));
          return name.focus();
        }
        try {
          await createWithUniqueId((id) => api.post('/groups', { id, name: name.value.trim(), departmentId: dept.value, visibility: vis.value, joinMode: join.value }), name.value);
          dlg.close();
          toast(t('org.group.created'), { kind: 'success' });
          await loadAll();
        } catch (e) {
          mount(message, banner({ tone: 'bad', text: e.message || t('error.generic'), actions: e.correlationId ? h('span', { class: 'ref', text: t('error.reference', { id: e.correlationId }) }) : null }));
        }
        return undefined;
      }),
    );
  }

  function openGroup(id) {
    let group = groups.find((g) => g.id === id);
    if (!group) return;
    const body = h('div', { class: 'stack' });
    const drawer = openDrawer({ title: group.name, body });
    const replace = (updated) => {
      group = updated;
      const i = groups.findIndex((g) => g.id === updated.id);
      if (i >= 0) groups[i] = updated;
      draw();
    };
    function draw() {
      const name = textInput({ value: group.name, maxlength: 128 });
      const nf = field({ label: t('org.group.name'), control: name });
      const vis = selectInput([{ value: 'LISTED', label: t('org.vis.LISTED') }, { value: 'HIDDEN', label: t('org.vis.HIDDEN') }], group.visibility, { ariaLabel: t('org.col.visibility') });
      const vf = field({ label: t('org.col.visibility'), control: vis, hint: t('org.vis.hint') });
      const join = selectInput(['REQUEST_APPROVAL', 'OPEN_IN_SCOPE', 'ADMIN_ONLY'].map((m) => ({ value: m, label: t('org.join.' + m) })), group.joinMode, { ariaLabel: t('org.col.join') });
      const jf = field({ label: t('org.col.join'), control: join, hint: t('org.join.hint') });
      const save = button({ label: t('common.save'), variant: 'secondary', size: 'sm' });
      save.addEventListener('click', () =>
        withBusy(save, async () => {
          try {
            replace(await api.put('/groups/' + encodeURIComponent(group.id), { name: name.value.trim(), visibility: vis.value, joinMode: join.value }));
            toast(t('org.group.saved'), { kind: 'success' });
          } catch (e) {
            toastError(e);
          }
        }),
      );
      const admins = h('div');
      const drawAdmins = () => mount(admins, deviceChips(group.adminDeviceIds, names, removeAdmin, t('org.group.admins')));
      async function removeAdmin(devId) {
        try {
          replace(await api.put('/groups/' + encodeURIComponent(group.id), { adminDeviceIds: group.adminDeviceIds.filter((x) => x !== devId) }));
        } catch (e) {
          toastError(e);
        }
      }
      drawAdmins();
      const adminPicker = devicePicker({
        label: t('org.group.addAdmin'),
        exclude: () => new Set(group.adminDeviceIds),
        onPick: async (d) => {
          names.set(d.deviceId, { name: d.name });
          try {
            replace(await api.put('/groups/' + encodeURIComponent(group.id), { adminDeviceIds: [...group.adminDeviceIds, d.deviceId] }));
          } catch (e) {
            toastError(e);
          }
        },
      });
      const members = h('div');
      const drawMembers = () => mount(members, deviceChips(group.memberDeviceIds, names, removeMember, t('org.group.members')));
      async function removeMember(devId) {
        try {
          replace(await api.del('/groups/' + encodeURIComponent(group.id) + '/members/' + encodeURIComponent(devId)));
        } catch (e) {
          toastError(e);
        }
      }
      drawMembers();
      const memberPicker = devicePicker({
        label: t('org.group.addMember'),
        exclude: () => new Set(group.memberDeviceIds),
        onPick: async (d) => {
          names.set(d.deviceId, { name: d.name });
          try {
            replace(await api.post('/groups/' + encodeURIComponent(group.id) + '/members', { deviceId: d.deviceId }));
          } catch (e) {
            toastError(e);
          }
        },
      });
      const revokeLinksBtn = group.visibility !== 'HIDDEN' && group.joinMode !== 'ADMIN_ONLY'
        ? button({
            label: t('org.group.revokeLinks'),
            variant: 'secondary',
            size: 'sm',
            on: {
              click: async () => {
                const ok = await confirmDialog({
                  title: t('org.group.revokeLinks.title', { name: group.name }),
                  message: t('org.group.revokeLinks.text'),
                  confirmLabel: t('org.group.revokeLinks'),
                  danger: true,
                });
                if (!ok) return;
                try {
                  replace(await api.put('/groups/' + encodeURIComponent(group.id), { revokeJoinLinks: true }));
                  toast(t('org.group.revokeLinks.done'), { kind: 'success' });
                } catch (e) {
                  toastError(e);
                }
              },
            },
          })
        : null;
      const del = button({ label: t('org.group.delete'), icon: 'trash', variant: 'danger', on: { click: () => deleteGroup() } });
      async function deleteGroup() {
        const ok = await confirmDialog({ title: t('org.group.delete.title', { name: group.name }), message: t('org.group.delete.text'), confirmLabel: t('org.group.delete'), danger: true, confirmText: group.name });
        if (!ok) return;
        try {
          await api.del('/groups/' + encodeURIComponent(group.id));
          drawer.close();
          toast(t('org.group.deleted'), { kind: 'success' });
          await loadAll();
        } catch (e) {
          toastError(e);
        }
      }
      mount(
        body,
        h('div', { class: 'drawer-status' }, joinModeBadge(group.joinMode), badge(t('org.vis.' + group.visibility), 'neutral'), group.pendingCount ? badge(t('org.group.pending', { n: group.pendingCount }), 'warn') : null),
        nf.el, vf.el, jf.el, h('div', { class: 'form-actions start' }, save, revokeLinksBtn),
        h('h3', { class: 'subhead', text: t('org.group.admins') }), admins, adminPicker.el,
        h('h3', { class: 'subhead', text: t('org.group.members') + ' (' + group.memberDeviceIds.length + ')' }), members, memberPicker.el,
        h('details', { class: 'tech' }, h('summary', { text: t('devices.tech') }), mono(group.id, 'wrap')),
        h('div', { class: 'form-actions start danger-zone' }, del),
      );
    }
    draw();
  }

  // ------------------------------------------------------------------ requests
  function renderRequests() {
    if (!requests.length) {
      mount(panel, emptyState({ title: t('org.req.empty.title'), text: t('org.req.empty.text'), glyph: 'inbox' }));
      return;
    }
    const countLine = focusRequests ? null : h('p', { class: 'muted', role: 'status', text: t('org.req.count', { n: requests.length }) });
    mount(
      panel,
      countLine,
      h(
        'ul',
        { class: 'request-list' },
        requests.map((r) => {
          const approve = button({ label: t('org.req.approve'), icon: 'check', variant: 'secondary', size: 'sm', ariaLabel: t('org.req.approve.for', { name: r.displayName }) });
          const decline = button({ label: t('org.req.decline'), icon: 'close', variant: 'ghost', size: 'sm', ariaLabel: t('org.req.decline.for', { name: r.displayName }) });
          approve.addEventListener('click', () => decide(r, true, approve));
          decline.addEventListener('click', () => decide(r, false, decline));
          const avatar = h('span', { class: 'fx-avatar', text: initials(r.displayName) });
          return h(
            'li',
            { class: 'request' },
            avatar,
            h('div', { class: 'request-main' }, h('div', { class: 'request-name', text: r.displayName || shortId(r.deviceId) }), h('div', { class: 'muted small' }, t('org.req.wants', { group: groupName(r.groupId) }), ' · ', timeEl(r.requestedAt)), r.message ? h('p', { class: 'request-message', text: r.message }) : null),
            h('div', { class: 'request-actions' }, decline, approve),
          );
        }),
      ),
    );
  }

  function initials(name) {
    const parts = String(name || '').trim().split(/\s+/).filter(Boolean);
    return ((parts[0] || '?')[0] + (parts.length > 1 ? parts[parts.length - 1][0] : '')).toUpperCase();
  }

  function groupName(id) {
    return groups.find((g) => g.id === id)?.name || shortId(id);
  }

  async function decide(r, approve, btn) {
    if (approve) {
      await withBusy(btn, async () => {
        const name = r.displayName || shortId(r.deviceId);
        const group = groupName(r.groupId);
        const confirmed = await confirmDialog({
          title: t('org.req.approve.title'),
          message: t('org.req.approve.confirm', { name, group }),
          confirmLabel: t('org.req.approve'),
        });
        if (!confirmed) return;
        try {
          await api.post('/join-requests/' + encodeURIComponent(r.requestId) + '/approve', {});
          toast(t('org.req.approved', { name }), { kind: 'success' });
          await refreshRequests();
        } catch (e) {
          toastError(e);
        }
      });
      return;
    }
    const reason = textInput({ maxlength: 200 });
    reason.setAttribute('data-autofocus', '');
    const rf = field({ label: t('org.req.reason'), control: reason, hint: t('org.req.reason.hint') });
    const go = button({ label: t('org.req.decline'), variant: 'danger' });
    const dlg = openDialog({ title: t('org.req.decline.title', { name: r.displayName }), size: 'sm', body: [h('p', { text: t('org.req.decline.text') }), rf.el], actions: [button({ label: t('common.cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), go] });
    go.addEventListener('click', () =>
      withBusy(go, async () => {
        try {
          await api.post('/join-requests/' + encodeURIComponent(r.requestId) + '/reject', reason.value.trim() ? { reason: reason.value.trim() } : {});
          dlg.close();
          toast(t('org.req.declined', { name: r.displayName }), { kind: 'success' });
          await refreshRequests();
        } catch (e) {
          toastError(e);
        }
      }),
    );
  }

  async function refreshRequests() {
    try {
      [requests, groups] = await Promise.all([api.get('/join-requests'), api.get('/groups')]);
      tabBar.setBadge('requests', requests.length);
      ctx.setBadge('requests', requests.length);
      pageSub.textContent = focusRequests ? t('org.req.count', { n: requests.length }) : t('org.lede.counts', { departments: departments.length, groups: groups.length, requests: requests.length });
      renderTab();
    } catch (e) {
      toastError(e);
    }
  }

  loadAll();
  return {
    destroy() {
      stopped = true;
      setActiveTable(null);
    },
    onRoute(next) {
      ctx = { ...ctx, ...next };
      if (focusRequests) return;
      if (next.query.tab === 'requests') return;
      const wanted = next.query.tab === 'groups' ? 'groups' : 'departments';
      if (wanted !== current) tabBar.select(wanted);
    },
  };
}
