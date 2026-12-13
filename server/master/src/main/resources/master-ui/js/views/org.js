// One organisation (§7.7): status with Suspend / Resume, Restart, the operator's listing switch, the device limit, the
// delegation, and the administrators with Send password reset email, Change email, Remove authenticator and Unlock, or "Add the
// first admin" while it has none (M6). A provisioning organisation shows where setting up stopped, with Retry and Discard.

import { h, mount } from '../../shared/js/dom.js';
import { t } from '../../shared/js/i18n.js';
import { formatDate, formatDateTime } from '../../shared/js/format.js';
import { button, field, textInput, selectInput, banner, badge, card, pageHeader, errorState, skeleton, switchInput, withBusy, mono, dl } from '../../shared/js/ui/widgets.js';
import { confirmDialog, openDialog } from '../../shared/js/ui/dialog.js';
import { toast, toastError } from '../../shared/js/ui/toast.js';
import { api, go } from '../app.js';
import { statusBadge, devicesText, linkBlock } from './orgs.js';
import { adminActions, cfAssignRequest, cfFieldOf, cfGb } from '../model.js';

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
    const slot = h('div');
    sections.push(slot);
    cloudflareCard(slot, org);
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
    const lastLogin = a.lastLoginMs ? formatDateTime(a.lastLoginMs) : t('m_admins_never');
    const buttons = adminActions(a).map((kind) => adminButton(org, a, kind, reload));
    return h(
      'tr',
      null,
      h('td', null, mono(a.username)),
      h('td', { text: a.email || '' }),
      h('td', { text: a.role }),
      h('td', { text: t(a.totpEnabled ? 'm_on' : 'm_off') }),
      h('td', { text: lastLogin }),
      h('td', null, state),
      h('td', null, h('div', { class: 'row-actions' }, buttons)),
    );
  };
  return card(
    { title: t('m_org_admins') },
    h('div', { class: 'table-wrap' }, h('table', { class: 'table' }, h('thead', null, h('tr', null, th('m_admins_username'), th('m_admins_email'), th('m_admins_role'), th('m_admins_totp'), th('m_admins_last_login'), th('m_admins_state'), h('td'))), h('tbody', null, detail.admins.map(row)))),
  );
}

const ADMIN_BUTTON = {
  reset: 'm_admins_reset',
  email: 'm_admins_change_email',
  totp: 'm_admins_remove_totp',
  unlock: 'm_admins_unlock',
};

/** One action of an administrator row; each one reloads the organisation afterwards, so the table shows the hub's state. */
function adminButton(org, a, kind, reload) {
  const btn = button({ label: t(ADMIN_BUTTON[kind]), variant: kind === 'totp' ? 'danger' : 'secondary', size: 'sm' });
  const path = '/orgs/' + org.orgId + '/admins/' + encodeURIComponent(a.username);
  const who = a.email || a.username;
  const refresh = async () => reload(await api.get('/orgs/' + org.orgId));
  const run = (fn) =>
    withBusy(btn, async () => {
      try {
        await fn();
      } catch (e) {
        toastError(e, t('m_error_retry', { error: e.code }));
      }
    });
  btn.addEventListener('click', async () => {
    if (kind === 'unlock') {
      return run(async () => {
        await api.post(path + '/unlock');
        toast(t('m_admins_unlocked', { admin: a.username }), { kind: 'success' });
        await refresh();
      });
    }
    if (kind === 'reset') {
      return run(async () => {
        const done = await api.post(path + '/reset');
        // §7.7: the reset link is shown to the operator once, whether or not it was also emailed.
        if (done.link) {
          const dlg = openDialog({ title: t('m_admins_reset'), size: 'md', body: [h('p', { text: t('m_admins_reset_link', { email: who }) }), linkBlock(done.link)], actions: [button({ label: t('m_close'), variant: 'primary', on: { click: () => dlg.close() } })] });
        }
        await refresh();
      });
    }
    if (kind === 'totp') {
      const ok = await confirmDialog({ title: t('m_admins_remove_totp'), message: t('m_admins_remove_totp_confirm', { admin: who }), confirmLabel: t('m_admins_remove_totp'), danger: true });
      if (!ok) return undefined;
      return run(async () => {
        await api.post(path + '/remove-totp');
        toast(t('m_admins_totp_removed', { admin: who }), { kind: 'success' });
        await refresh();
      });
    }
    return changeEmailDialog(path, who, refresh);
  });
  return btn;
}

/** Change email (§7.7): one field; the hub refuses a malformed or taken address with the plan's sentence, shown on the field. */
function changeEmailDialog(path, who, refresh) {
  const email = field({ label: t('m_admins_new_email'), control: textInput({ type: 'email', maxlength: 254, name: 'email', autocomplete: 'off' }), required: true });
  const save = button({ label: t('m_admins_change_email'), variant: 'primary' });
  const dlg = openDialog({
    title: t('m_admins_change_email'),
    size: 'sm',
    body: [h('p', { class: 'dialog-message', text: t('m_admins_change_email_text', { admin: who }) }), email.el],
    actions: [button({ label: t('m_cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), save],
  });
  save.addEventListener('click', () =>
    withBusy(save, async () => {
      email.clearError();
      try {
        await api.post(path + '/email', { email: email.input.value });
        dlg.close();
        toast(t('m_admins_email_changed', { admin: who, email: email.input.value.trim().toLowerCase() }), { kind: 'success' });
        await refresh();
      } catch (e) {
        if (e.status === 400 || e.status === 409) email.setError(e.message || t('m_error_retry', { error: e.code }));
        else toastError(e, t('m_error_retry', { error: e.code }));
      }
    }),
  );
  email.input.focus();
}

/**
 * "Internet calls" (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5, §5.2): the organisation's primary and backup Cloudflare account and the
 * last six months it sent. Absent without a pool (the route answers 404) or with no account in it.
 */
async function cloudflareCard(slot, org) {
  let cf;
  try {
    cf = await api.get('/orgs/' + org.orgId + '/cloudflare');
  } catch (e) {
    return;
  }
  if (!cf.accounts.length) return;
  const options = [{ value: '', label: t('m_cf_org_none') }].concat(
    cf.accounts.map((a) => ({ value: String(a.cfId), label: a.active ? a.label : a.label + ' (' + t('m_cf_disabled') + ')' })),
  );
  const pick = (id) => (id === null || id === undefined ? '' : String(id));
  const primary = field({ label: t('m_cf_org_primary'), control: selectInput(options, pick(cf.primaryCfId)) });
  const backup = field({ label: t('m_cf_org_backup'), control: selectInput(options, pick(cf.backupCfId)) });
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
            primary.clearError();
            backup.clearError();
            try {
              await api.put('/orgs/' + org.orgId + '/cloudflare', cfAssignRequest(primary.input.value, backup.input.value));
              toast(t('m_cf_org_saved', { org: org.displayName }), { kind: 'success' });
              await cloudflareCard(slot, org);
            } catch (e) {
              const msg = e.message || t('m_error_retry', { error: e.code });
              if (e.status === 400 || e.status === 409) (cfFieldOf(msg) === 'backup' ? backup : primary).setError(msg);
              else toastError(e, msg);
            }
          });
        },
      },
    },
    primary.el,
    backup.el,
    save,
  );
  const months = h('ul', { class: 'm-cf-months' }, cf.months.map((m) => h('li', { text: t('m_cf_org_month', { month: m.month, used: cfGb(m.egressBytes) }) })));
  mount(slot, card({ title: t('m_cf_org_title') }, org.status === 'active' ? form : null, months));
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
