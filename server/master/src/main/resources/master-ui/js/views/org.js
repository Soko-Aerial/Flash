// One organisation (§7.7): status with Suspend / Resume, Restart, the operator's listing switch, the device limit, the
// delegation, and the administrators with Unlock, or "Add the first admin" while it has none (M6). A provisioning
// organisation shows where setting up stopped, with Retry and Discard.

import { h, mount } from '../../shared/js/dom.js';
import { t } from '../../shared/js/i18n.js';
import { formatDate, formatDateTime } from '../../shared/js/format.js';
import { button, field, textInput, banner, badge, card, pageHeader, errorState, skeleton, switchInput, withBusy, mono, dl } from '../../shared/js/ui/widgets.js';
import { confirmDialog, openDialog } from '../../shared/js/ui/dialog.js';
import { toast, toastError } from '../../shared/js/ui/toast.js';
import { api, go } from '../app.js';
import { statusBadge, devicesText, linkBlock } from './orgs.js';

export async function orgView(main, id) {
  mount(main, skeleton('lines', 6));
  let detail;
  try {
    detail = await api.get('/orgs/' + id);
  } catch (e) {
    mount(main, e.status === 404 ? banner({ tone: 'warn', text: t('m_org_not_found') }) : errorState(e, () => orgView(main, id)));
    return;
  }
  render(main, detail);
}

function render(main, detail) {
  const org = detail.org;
  const reload = (next) => render(main, next);
  const sections = [];
  if (org.status === 'provisioning') sections.push(provisioningCard(main, org));
  else {
    if (org.runtime !== 'running' && org.status === 'active') {
      sections.push(banner({ tone: 'bad', text: t('m_org_degraded', { org: org.displayName, error: org.runtimeError || t('m_status_degraded') }) }));
    }
    sections.push(statusCard(org, detail, reload));
    sections.push(limitsCard(org, detail, reload));
    sections.push(adminsCard(org, detail, reload));
  }
  mount(main, pageHeader({ title: org.displayName, subtitle: org.address, actions: statusBadge(org) }), sections);
}

async function act(btn, path, body, after) {
  await withBusy(btn, async () => {
    try {
      after(await api.post(path, body));
    } catch (e) {
      toastError(e, t('m_error_retry', { error: e.code }));
    }
  });
}

function provisioningCard(main, org) {
  const retry = button({ label: t('m_org_retry_button'), variant: 'primary' });
  retry.addEventListener('click', () =>
    withBusy(retry, async () => {
      try {
        const done = await api.post('/orgs/' + org.orgId + '/retry');
        if (!done.firstAdmin) return go(['orgs', String(org.orgId)]);
        mount(main, pageHeader({ title: org.displayName }), card({}, banner({ tone: 'ok', text: t('m_org_created', { org: org.displayName }) }), linkBlock(done.firstAdmin)));
      } catch (e) {
        toastError(e, t('m_error_retry', { error: e.code }));
        orgView(main, String(org.orgId));
      }
    }),
  );
  const discard = button({ label: t('m_org_discard_button'), variant: 'danger' });
  discard.addEventListener('click', async () => {
    const ok = await confirmDialog({ title: t('m_org_discard_button'), message: t('m_org_discard_confirm', { org: org.displayName }), confirmLabel: t('m_org_discard_button'), danger: true });
    if (!ok) return;
    await withBusy(discard, async () => {
      try {
        await api.post('/orgs/' + org.orgId + '/discard');
        go(['orgs']);
      } catch (e) {
        toastError(e, t('m_error_retry', { error: e.code }));
      }
    });
  });
  return card({ title: t('m_status_provisioning') }, banner({ tone: 'warn', text: t('m_org_retry', { org: org.displayName, step: org.step || '' }) }), h('div', { class: 'form-actions' }, discard, retry));
}

function statusCard(org, detail, reload) {
  const actions = [];
  if (org.status === 'active') {
    const suspend = button({ label: t('m_org_suspend_button'), variant: 'danger' });
    suspend.addEventListener('click', () => suspendDialog(org, reload));
    actions.push(suspend);
    const restart = button({ label: t('m_org_restart_button'), variant: 'secondary' });
    restart.addEventListener('click', () =>
      act(restart, '/orgs/' + org.orgId + '/restart', undefined, (next) => {
        toast(t('m_org_restarted', { org: org.displayName }), { kind: 'success' });
        reload(next);
      }),
    );
    actions.push(restart);
  } else if (org.status === 'suspended') {
    const resume = button({ label: t('m_org_resume_button'), variant: 'primary' });
    resume.addEventListener('click', () => act(resume, '/orgs/' + org.orgId + '/resume', undefined, reload));
    actions.push(resume);
  }
  const listing = switchInput({
    label: t('m_org_listing', { org: org.displayName }),
    checked: org.listingAllowed,
    on: {
      change: async (ev) => {
        const input = ev.target;
        input.disabled = true;
        try {
          reload(await api.put('/orgs/' + org.orgId + '/listing', { allowed: input.checked }));
        } catch (e) {
          input.checked = !input.checked;
          input.disabled = false;
          toastError(e, t('m_error_retry', { error: e.code }));
        }
      },
    },
  });
  const rows = [
    [t('m_col_status'), statusBadge(org)],
    [t('m_org_slug'), mono(org.address)],
    [t('m_col_created'), formatDate(org.createdAtMs)],
  ];
  const suspended = org.status === 'suspended' && detail.suspendedReason ? banner({ tone: 'warn', text: t('m_org_suspended_reason', { reason: detail.suspendedReason }) }) : null;
  return card(
    { title: t('m_col_status'), actions },
    suspended,
    dl(rows),
    h('div', { class: 'm-listing' }, listing, h('p', { class: 'hint', text: t(org.listedByOrg ? 'm_org_listed_by_org_on' : 'm_org_listed_by_org_off') })),
  );
}

function suspendDialog(org, reload) {
  const reason = field({ label: t('m_org_suspend_reason'), control: textInput({ maxlength: 200, name: 'reason' }) });
  const confirm = button({ label: t('m_org_suspend_button'), variant: 'danger' });
  const dlg = openDialog({
    title: t('m_org_suspend_button'),
    size: 'sm',
    body: [h('p', { class: 'dialog-message', text: t('m_org_suspend_confirm', { org: org.displayName }) }), reason.el],
    actions: [button({ label: t('m_cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), confirm],
  });
  confirm.addEventListener('click', () =>
    act(confirm, '/orgs/' + org.orgId + '/suspend', { reason: reason.input.value }, (next) => {
      dlg.close();
      reload(next);
    }),
  );
}

function limitsCard(org, detail, reload) {
  const max = field({ label: t('m_org_max_devices'), control: textInput({ type: 'number', inputmode: 'numeric', value: String(org.maxDevices), className: 'input-num' }) });
  const save = button({ label: t('m_save'), variant: 'secondary', type: 'submit' });
  const form = h(
    'form',
    {
      class: 'inline-form',
      novalidate: true,
      on: {
        submit: (ev) => {
          ev.preventDefault();
          withBusy(save, async () => {
            max.clearError();
            try {
              const n = Number(max.input.value);
              const next = await api.put('/orgs/' + org.orgId + '/max-devices', { maxDevices: Number.isFinite(n) ? Math.trunc(n) : 0 });
              toast(t('m_org_max_devices_saved', { org: org.displayName, n: next.org.maxDevices }), { kind: 'success' });
              reload(next);
            } catch (e) {
              max.setError(e.message || t('m_error_retry', { error: e.code }));
            }
          });
        },
      },
    },
    max.el,
    save,
  );
  const delegation = detail.delegationValidToMs
    ? h('p', { class: 'hint', text: t('m_org_delegation', { date: formatDateTime(detail.delegationValidToMs), serial: detail.delegationSerial }) })
    : null;
  return card({ title: t('m_org_max_devices') }, dl([[t('m_col_devices'), devicesText(org)]]), delegation, org.status === 'active' ? form : null);
}

function adminsCard(org, detail, reload) {
  if (!detail.admins) return card({ title: t('m_org_admins') }, h('p', { class: 'muted', text: t('m_status_degraded') }));
  if (detail.admins.length === 0) {
    return card({ title: t('m_org_admins') }, h('p', { class: 'muted', text: t('m_admins_none') }), detail.firstAdminNeeded ? firstAdminForm(org) : null);
  }
  const th = (key) => h('th', { scope: 'col', text: t(key) });
  const row = (a) => {
    const state = a.locked ? badge(t('m_admins_locked'), 'bad') : a.disabled ? badge(t('m_admins_disabled'), 'neutral') : badge(t('m_admins_can_sign_in'), 'ok');
    const unlock = a.locked ? button({ label: t('m_admins_unlock'), variant: 'secondary', size: 'sm' }) : null;
    if (unlock) {
      unlock.addEventListener('click', () =>
        withBusy(unlock, async () => {
          try {
            await api.post('/orgs/' + org.orgId + '/admins/' + encodeURIComponent(a.username) + '/unlock');
            toast(t('m_admins_unlocked', { admin: a.username }), { kind: 'success' });
            reload(await api.get('/orgs/' + org.orgId));
          } catch (e) {
            toastError(e, t('m_error_retry', { error: e.code }));
          }
        }),
      );
    }
    return h('tr', null, h('td', null, mono(a.username)), h('td', { text: a.email || '' }), h('td', { text: a.role }), h('td', null, state), h('td', { class: 'row-actions' }, unlock));
  };
  return card(
    { title: t('m_org_admins') },
    h('div', { class: 'table-wrap' }, h('table', { class: 'table' }, h('thead', null, h('tr', null, th('m_admins_username'), th('m_admins_email'), th('m_admins_role'), th('m_admins_state'), h('td'))), h('tbody', null, detail.admins.map(row)))),
  );
}

/** "Add the first admin" (§15 M6 decision 7): one email; the setup link is shown once, and emailed when mail is on. */
function firstAdminForm(org) {
  const email = field({ label: t('m_admins_email'), control: textInput({ type: 'email', maxlength: 254, name: 'email', autocomplete: 'off' }), required: true });
  const add = button({ label: t('m_admins_add_first'), variant: 'primary', type: 'submit' });
  const form = h(
    'form',
    {
      class: 'inline-form',
      novalidate: true,
      on: {
        submit: (ev) => {
          ev.preventDefault();
          withBusy(add, async () => {
            email.clearError();
            try {
              const done = await api.post('/orgs/' + org.orgId + '/first-admin', { email: email.input.value });
              form.replaceWith(h('div', null, banner({ tone: 'ok', text: t('m_admins_first_link', { email: done.link.email }) }), linkBlock(done.link)));
            } catch (e) {
              if (e.status === 400 || e.status === 409) email.setError(e.message || t('m_error_retry', { error: e.code }));
              else toastError(e, t('m_error_retry', { error: e.code }));
            }
          });
        },
      },
    },
    email.el,
    add,
  );
  return form;
}
