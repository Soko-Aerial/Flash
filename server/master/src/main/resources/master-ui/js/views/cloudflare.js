// The Cloudflare page (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5, §5.2): the pool of Cloudflare accounts with this month's usage, each
// account's organisations, its "Other keys" and an overage estimate, plus Add and Edit. A token is typed once and never shown
// again: the server answers with the account's label and a short account id only.

import { h, mount } from '../../shared/js/dom.js';
import { t } from '../../shared/js/i18n.js';
import { relativeTime } from '../../shared/js/format.js';
import { banner, badge, button, card, field, textInput, pageHeader, emptyState, errorState, skeleton, switchInput, withBusy } from '../../shared/js/ui/widgets.js';
import { openDialog } from '../../shared/js/ui/dialog.js';
import { toast, toastError } from '../../shared/js/ui/toast.js';
import { api } from '../app.js';
import { cfGb, cfOverageUsd, cfFieldOf, usageTone } from '../model.js';

export async function cloudflareView(main) {
  const add = button({ label: t('m_cf_add'), variant: 'primary', icon: 'plus', on: { click: () => addDialog(() => cloudflareView(main)) } });
  const header = pageHeader({ title: t('m_cf_title'), actions: add });
  mount(main, header, skeleton('lines', 6));
  let data;
  try {
    data = await api.get('/cloudflare');
  } catch (e) {
    mount(main, header, errorState(e, () => cloudflareView(main)));
    return;
  }
  if (!data.accounts.length) {
    mount(main, header, emptyState({ title: t('m_cf_title'), text: t('m_cf_none') }));
    return;
  }
  const reload = () => cloudflareView(main);
  mount(main, header, h('p', { class: 'hint', text: t('m_cf_month', { month: data.month }) }), data.accounts.map((a) => accountCard(a, reload)));
}

/** One account: usage against its allowance, the organisations on it, "Other keys", the estimate and the last check. */
export function accountCard(a, reload) {
  const used = a.percentUsed === null || a.percentUsed === undefined
    ? t('m_cf_used_plain', { used: cfGb(a.egressBytes) })
    : t('m_cf_used', { used: cfGb(a.egressBytes), included: String(a.includedGb), percent: a.percentUsed });
  const tone = a.warn ? 'bad' : usageTone(a.percentUsed);
  const edit = button({ label: t('m_cf_edit'), variant: 'secondary', size: 'sm', on: { click: () => editDialog(a, reload) } });
  const status = a.active ? null : badge(t('m_cf_disabled'), 'neutral');
  const orgs = a.orgs.length
    ? h(
        'ul',
        { class: 'm-cf-orgs' },
        a.orgs.map((o) =>
          h(
            'li',
            null,
            h('a', { href: '#/orgs/' + o.orgId, text: o.displayName }),
            ' ',
            badge(t(o.role === 'primary' ? 'm_cf_role_primary' : 'm_cf_role_backup'), o.role === 'primary' ? 'ok' : 'neutral'),
            ' ',
            h('span', { class: 'cell-sub', text: t('m_cf_used_plain', { used: cfGb(o.egressBytes) }) }),
          ),
        ),
      )
    : h('p', { class: 'muted', text: t('m_cf_no_orgs') });
  return card(
    { title: a.label, subtitle: a.accountIdShort + '…', actions: [status, edit].filter(Boolean) },
    a.lastCheckError ? banner({ tone: 'warn', text: t('m_cf_check_failed', { error: a.lastCheckError }) }) : null,
    h('p', null, badge(used, tone)),
    orgs,
    h('p', { class: 'cell-sub', text: t('m_cf_other', { used: cfGb(a.otherEgressBytes) }) }),
    h('p', { class: 'cell-sub', text: t('m_cf_estimate', { usd: cfOverageUsd(a.egressBytes, a.includedGb) }) }),
    a.lastCheckAtMs ? h('p', { class: 'hint', text: t('m_cf_checked', { time: relativeTime(a.lastCheckAtMs, Date.now()) }) }) : null,
  );
}

function numberInput(value) {
  return textInput({ type: 'number', inputmode: 'numeric', value: String(value), className: 'input-num' });
}

/** A refusal (400/409) lands on the field it names ([cfFieldOf]), else on [fallback]; anything else is a toast. */
function showRefusal(e, fields, fallback) {
  const msg = e.message || t('m_error_retry', { error: e.code });
  if (e.status !== 400 && e.status !== 409) return toastError(e, msg);
  (fields[cfFieldOf(msg)] || fallback).setError(msg);
}

function addDialog(reload) {
  const label = field({ label: t('m_cf_label'), control: textInput({ maxlength: 64, name: 'label' }), required: true });
  const accountId = field({ label: t('m_cf_account_id'), control: textInput({ maxlength: 32, name: 'accountId' }), required: true });
  const token = field({ label: t('m_cf_api_token'), control: textInput({ type: 'password', maxlength: 512, name: 'apiToken', autocomplete: 'off' }), hint: t('m_cf_token_hint'), required: true });
  const included = field({ label: t('m_cf_included'), control: numberInput(1000) });
  const save = button({ label: t('m_cf_add'), variant: 'primary' });
  const dlg = openDialog({
    title: t('m_cf_add'),
    size: 'sm',
    body: [label.el, accountId.el, token.el, included.el],
    actions: [button({ label: t('m_cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), save],
  });
  save.addEventListener('click', () =>
    withBusy(save, async () => {
      [label, accountId, token, included].forEach((f) => f.clearError());
      const name = label.input.value.trim();
      try {
        await api.post('/cloudflare/accounts', {
          label: name,
          accountId: accountId.input.value.trim(),
          apiToken: token.input.value.trim(),
          includedGb: Math.trunc(Number(included.input.value) || 0),
        });
        token.input.value = '';
        dlg.close();
        toast(t('m_cf_added', { label: name }), { kind: 'success' });
        reload();
      } catch (e) {
        showRefusal(e, { label, accountId, apiToken: token, includedGb: included }, token);
      }
    }),
  );
  label.input.focus();
}

function editDialog(a, reload) {
  const label = field({ label: t('m_cf_label'), control: textInput({ maxlength: 64, name: 'label', value: a.label }), required: true });
  const included = field({ label: t('m_cf_included'), control: numberInput(a.includedGb) });
  const warn = field({ label: t('m_cf_warn_at'), control: numberInput(a.warnPercent) });
  const token = field({ label: t('m_cf_new_token'), control: textInput({ type: 'password', maxlength: 512, name: 'apiToken', autocomplete: 'off' }), hint: t('m_cf_token_hint') });
  const active = switchInput({ label: t('m_cf_active_switch'), checked: a.active });
  const formError = h('div', { class: 'field-error', role: 'alert', hidden: true });
  const activeError = {
    setError(message) {
      formError.textContent = message;
      formError.hidden = false;
    },
    clearError() {
      formError.textContent = '';
      formError.hidden = true;
    },
  };
  const activeInput = active.querySelector('.switch-input');
  const save = button({ label: t('m_save'), variant: 'primary' });
  const dlg = openDialog({
    title: a.label,
    size: 'sm',
    body: [label.el, included.el, warn.el, token.el, active, formError],
    actions: [button({ label: t('m_cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), save],
  });
  save.addEventListener('click', () =>
    withBusy(save, async () => {
      [label, included, warn, token, activeError].forEach((f) => f.clearError());
      const name = label.input.value.trim();
      const body = {
        label: name,
        includedGb: Math.trunc(Number(included.input.value) || 0),
        warnPercent: Math.trunc(Number(warn.input.value) || 0),
        active: activeInput ? activeInput.checked : a.active,
      };
      const newToken = token.input.value.trim();
      if (newToken) body.apiToken = newToken;
      try {
        await api.put('/cloudflare/accounts/' + a.cfId, body);
        token.input.value = '';
        dlg.close();
        toast(t('m_cf_saved', { label: name }), { kind: 'success' });
        reload();
      } catch (e) {
        showRefusal(e, { label, includedGb: included, warnPercent: warn, apiToken: token }, activeError);
      }
    }),
  );
}

/** The Organisations page's tile and one banner per account past its warn percent (§5.2). Null without accounts. */
export function cloudflareSummary(overview) {
  if (!overview || !overview.accounts || !overview.accounts.length) return null;
  const warnings = overview.accounts.filter((a) => a.warn).map((a) => banner({ tone: 'warn', text: t('m_cf_warning', { label: a.label, percent: a.percentUsed }) }));
  return h(
    'div',
    { class: 'm-cf-summary' },
    warnings,
    h('p', { class: 'hint' }, h('a', { href: '#/cloudflare', text: t('m_cf_tile', { used: cfGb(overview.totalEgressBytes) }) })),
  );
}
