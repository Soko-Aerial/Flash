// SIMPLE Invite someone (MASTER-MULTITENANT-PLAN §10.4): one button that makes an invite with the defaults (Member, no department, one
// use, seven days) and shows it in the same result dialog as FULL's Invites page. "Options" holds department, role (member or head of
// that department), uses and expiry.

import { h, mount } from '../dom.js';
import { t } from '../i18n.js';
import { api } from '../app.js';
import { isOrgAdmin } from '../state.js';
import { pageHeader, card, button, field, textInput, selectInput, withBusy } from '../ui/widgets.js';
import { openDialog } from '../ui/dialog.js';
import { showInviteResult, PRESETS } from './invites.js';
import { showFailure } from './simpleaccount.js';
import { simpleInviteBody, INVITE_DEFAULTS, INVITE_TTL_MINUTES, INVITE_USES } from '../simple.js';

export function mountSimpleInvite(container, ctx) {
  const orgAdmin = isOrgAdmin();
  const message = h('div', { 'aria-live': 'polite' });
  const presets = PRESETS.filter((p) => p.minutes >= INVITE_TTL_MINUTES.min && p.minutes <= INVITE_TTL_MINUTES.max);
  const dept = selectInput([], '', { ariaLabel: t('invites.create.department') });
  const uses = textInput({ type: 'number', value: String(INVITE_DEFAULTS.uses) });
  uses.min = String(INVITE_USES.min);
  uses.max = String(INVITE_USES.max);
  const expiry = selectInput(presets.map((p) => ({ value: String(p.minutes), label: t(p.key) })), String(INVITE_DEFAULTS.ttlMinutes), { ariaLabel: t('invites.create.expiry') });
  const deptField = field({ label: t('invites.create.department'), control: dept });
  // Who the person joins as: a member, or the head of the chosen department (a head manages its people in the app).
  const role = selectInput([{ value: 'member', label: t('simple.role.member') }, { value: 'head', label: t('simple.role.head') }], 'member', { ariaLabel: t('simple.role.label') });
  const roleField = field({ label: t('simple.role.label'), control: role, hint: t('simple.role.hint') });
  const syncRole = () => {
    if (!orgAdmin) {
      role.value = 'member';
      return;
    }
    role.querySelector('option[value="head"]').disabled = !dept.value;
    if (!dept.value) role.value = 'member';
  };
  dept.addEventListener('change', syncRole);
  const usesField = field({ label: t('invites.create.uses'), control: uses, hint: t('simple.invite.uses.hint') });
  const expiryField = field({ label: t('invites.create.expiry'), control: expiry, hint: t('simple.invite.expiry.hint') });
  const options = h('details', { class: 'disclosure' }, h('summary', { text: t('simple.invite.options') }), h('div', { class: 'stack' }, deptField.el, orgAdmin ? roleField.el : null, h('div', { class: 'two-col' }, usesField.el, expiryField.el)));
  const create = button({ label: t('simple.invite.button'), variant: 'primary', icon: 'plus' });

  api.get('/departments').then(
    (departments) => {
      // A department head invites into their own departments only; "No department" is an organisation administrator's choice.
      const choices = departments.map((d) => ({ value: d.id, label: d.name }));
      if (orgAdmin) choices.unshift({ value: '', label: t('simple.joins.noDepartment') });
      mount(dept, ...choices.map((c) => h('option', { value: c.value, text: c.label })));
      // "Invite to this department" on a department's panel opens this page with the department chosen.
      const wanted = ctx.query && ctx.query.department;
      dept.value = wanted && choices.some((c) => c.value === wanted) ? wanted : choices.length ? choices[0].value : '';
      if (wanted && dept.value === wanted) options.open = true;
      syncRole();
    },
    (e) => showFailure(message, e),
  );

  function run() {
    return withBusy(create, async () => {
      mount(message);
      usesField.clearError();
      roleField.clearError();
      const { body, problem } = simpleInviteBody({ department: dept.value, uses: Number(uses.value), ttlMinutes: Number(expiry.value), head: orgAdmin && role.value === 'head' });
      if (problem) {
        options.open = true;
        (problem === 'simple.joins.headNeedsDepartment' ? roleField : usesField).setError(t(problem));
        return undefined;
      }
      try {
        const created = await api.post('/invites', body);
        const dlg = openDialog({ title: t('simple.invite.result'), size: 'md', body: h('div') });
        showInviteResult(dlg, created, '', ctx.hubName(), () => run());
      } catch (e) {
        showFailure(message, e);
      }
      return undefined;
    });
  }
  create.addEventListener('click', run);

  mount(container, pageHeader({ title: t('simple.invite.button') }), card({}, h('p', { text: t('simple.invite.sub') }), options, message, h('div', { class: 'form-actions start' }, create)));
  return null;
}
