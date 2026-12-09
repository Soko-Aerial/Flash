// The SIMPLE console's account pieces (MASTER-MULTITENANT-PLAN §10.2, §10.4, §10.7): the organisation logo, authenticator codes, the
// password and sign-in email of the signed-in administrator, and the Admins list. The setup link page and Settings share them. Every
// refusal shows the hub's own sentence (the plan's exact text); the browser checks only spare a request that cannot succeed.

import { h, mount } from '../dom.js';
import { t } from '../i18n.js';
import { api } from '../app.js';
import { session, patchSession, isOrgAdmin } from '../state.js';
import { renderQr } from '../qr.js';
import { groupText } from '../format.js';
import { card, badge, banner, button, field, textInput, selectInput, withBusy, timeEl, copyButton, mono } from '../ui/widgets.js';
import { openDialog, confirmDialog } from '../ui/dialog.js';
import { toast } from '../ui/toast.js';
import { loadInto } from '../ui/boundary.js';
import { logoProblem, passwordProblem, addAdminBody, departmentNames, ADMIN_ROLES } from '../simple.js';

/** The hub's sentence for a failed request, with its reference, as a banner in [host]. */
export function showFailure(host, e) {
  const reference = e && e.correlationId ? h('span', { class: 'ref', text: t('error.reference', { id: e.correlationId }) }) : null;
  mount(host, banner({ tone: 'bad', text: (e && e.message) || t('error.generic'), actions: reference }));
}

/** Two password fields and the rule (§10.2: 12–128 characters, typed twice). Returns the fields and a check that marks the problem. */
export function newPasswordFields({ username = '' } = {}) {
  // A password form names its account for password managers (Chrome warns without it): hidden, read-only, the email when known.
  const account = h('input', { type: 'text', name: 'username', autocomplete: 'username', value: username, readonly: true, hidden: true, tabindex: '-1', 'aria-hidden': 'true' });
  const first = textInput({ type: 'password', autocomplete: 'new-password', maxlength: 128 });
  const second = textInput({ type: 'password', autocomplete: 'new-password', maxlength: 128 });
  const firstField = field({ label: t('simple.password.new'), control: first, hint: t('simple.password.rule'), required: true });
  const secondField = field({ label: t('simple.password.repeat'), control: second, required: true });
  return {
    els: [account, firstField.el, secondField.el],
    value: () => first.value,
    focus: () => first.focus(),
    clear() {
      first.value = '';
      second.value = '';
    },
    /** True when the two fields can be sent; otherwise marks the field and focuses it. */
    check() {
      firstField.clearError();
      secondField.clearError();
      const problem = passwordProblem(first.value, second.value);
      if (!problem) return true;
      const target = problem === 'simple.password.mismatch' ? secondField : firstField;
      target.setError(t(problem));
      target.input.focus();
      return false;
    },
  };
}

// ---------------------------------------------------------------------------------------------------------------- logo (§10.7)

/** The logo card body: state, a file picker, Upload and Remove. [onChange] runs after a successful upload or removal. */
export function logoPanel({ onChange } = {}) {
  const host = h('div', { class: 'stack' });
  const message = h('div', { 'aria-live': 'polite' });
  const preview = h('div', { class: 'logo-preview' });
  const state = h('p', { class: 'muted' });
  const file = h('input', { type: 'file', class: 'file-input', accept: 'image/png,image/jpeg', 'aria-label': t('logo.label') });
  const upload = button({ label: t('logo.upload'), variant: 'primary', icon: 'upload' });
  const remove = button({ label: t('logo.remove'), variant: 'ghost' });
  let previewUrl = '';
  let hasLogo = false;

  function setState(present) {
    hasLogo = present;
    state.textContent = t(present ? 'logo.state.set' : 'logo.state.none');
    remove.hidden = !present;
  }

  function showPreview(blob) {
    if (previewUrl) URL.revokeObjectURL(previewUrl);
    previewUrl = blob ? URL.createObjectURL(blob) : '';
    mount(preview, previewUrl ? h('img', { class: 'logo-img', src: previewUrl, alt: t('logo.preview'), width: '96', height: '96' }) : null);
  }

  /** `GET /org/logo` serves the stored PNG, or 404 while there is none. */
  async function loadStored() {
    try {
      showPreview(await api.get('/org/logo', { blob: true }));
      setState(true);
    } catch (e) {
      if (e.status !== 404) throw e;
      showPreview(null);
      setState(false);
    }
  }

  upload.addEventListener('click', () => file.click());
  file.addEventListener('change', () => {
    const chosen = file.files && file.files[0];
    file.value = '';
    if (!chosen) return undefined;
    mount(message);
    const problem = logoProblem(chosen);
    if (problem) return mount(message, banner({ tone: 'bad', text: t(problem) }));
    return withBusy(upload, async () => {
      const form = new FormData();
      form.append('logo', chosen, chosen.name || 'logo');
      try {
        await api.put('/org/logo', form);
        // The hub redraws every upload (LogoImage): preview what it stored, which is what people will see.
        await loadStored();
        toast(t('logo.saved'), { kind: 'success' });
        if (onChange) onChange(true);
      } catch (e) {
        showFailure(message, e);
      }
    });
  });

  remove.addEventListener('click', () =>
    withBusy(remove, async () => {
      mount(message);
      try {
        await api.del('/org/logo');
        showPreview(null);
        setState(false);
        toast(t('logo.removed'), { kind: 'success' });
        if (onChange) onChange(false);
      } catch (e) {
        showFailure(message, e);
      }
    }),
  );

  mount(host, h('p', { class: 'muted small', text: t('logo.help') }), h('div', { class: 'logo-row' }, preview, state), message, h('div', { class: 'form-actions start' }, upload, remove), file);
  setState(false);
  loadStored().catch((e) => showFailure(message, e));
  return { el: host, destroy: () => previewUrl && URL.revokeObjectURL(previewUrl), hasLogo: () => hasLogo };
}

// ---------------------------------------------------------------------------------------------------------------- authenticator codes

/**
 * Turning authenticator codes on (a QR and one code to confirm) or off (a current code). [onChange] gets the new state. Codes stay
 * optional (§10.1): nothing here is forced, and only the master operator removes a lost authenticator (§7.7).
 */
export function totpPanel({ onChange } = {}) {
  const host = h('div', { class: 'stack' });

  function render() {
    if (session.totpEnabled) return renderOn();
    return renderOff();
  }

  function codeField(label) {
    const code = textInput({ autocomplete: 'one-time-code', inputmode: 'numeric', maxlength: 12, className: 'input-code' });
    return { code, f: field({ label, control: code, required: true }) };
  }

  function renderOff() {
    const start = button({ label: t('simple.totp.turnOn'), variant: 'primary' });
    const message = h('div', { 'aria-live': 'polite' });
    start.addEventListener('click', () =>
      withBusy(start, async () => {
        mount(message);
        try {
          showEnrolment(await api.post('/account/totp/enable', {}));
        } catch (e) {
          showFailure(message, e);
        }
      }),
    );
    mount(host, badge(t('simple.totp.state.off'), 'neutral'), message, h('div', { class: 'form-actions start' }, start));
  }

  function showEnrolment(dto) {
    const { code, f } = codeField(t('console.login.code'));
    const message = h('div', { 'aria-live': 'polite' });
    const confirm = button({ label: t('simple.totp.confirm'), variant: 'primary', type: 'submit' });
    const cancel = button({ label: t('common.cancel'), variant: 'ghost', on: { click: () => render() } });
    const form = h('form', { class: 'stack', novalidate: true }, f.el, message, h('div', { class: 'form-actions start' }, confirm, cancel));
    form.addEventListener('submit', (ev) => {
      ev.preventDefault();
      f.clearError();
      const value = code.value.replace(/\s+/g, '');
      if (!value) return f.setError(t('console.login.codeNeeded'));
      return withBusy(confirm, async () => {
        try {
          await api.post('/account/totp/confirm', { code: value });
          patchSession({ totpEnabled: true });
          toast(t('simple.totp.state.on'), { kind: 'success' });
          if (onChange) onChange(true);
          render();
        } catch (e) {
          code.value = '';
          showFailure(message, e);
        }
      });
    });
    mount(
      host,
      h('p', { text: t('simple.totp.scan') }),
      h('div', { class: 'result-grid' }, h('div', { class: 'qr-block' }, renderQr(dto.qrSvg, { label: t('simple.totp.qr'), className: 'qr' })), h('div', { class: 'stack' }, h('span', { class: 'label', text: t('simple.totp.secret') }), mono(groupText(dto.secret)), copyButton({ text: dto.secret, label: t('simple.totp.copy') }))),
      form,
    );
    code.focus();
  }

  function renderOn() {
    const { code, f } = codeField(t('console.login.code'));
    const message = h('div', { 'aria-live': 'polite' });
    const off = button({ label: t('simple.totp.turnOff'), variant: 'secondary', type: 'submit' });
    const form = h('form', { class: 'stack', novalidate: true }, h('p', { class: 'muted small', text: t('simple.totp.offHint') }), f.el, message, h('div', { class: 'form-actions start' }, off));
    form.addEventListener('submit', (ev) => {
      ev.preventDefault();
      f.clearError();
      const value = code.value.replace(/\s+/g, '');
      if (!value) return f.setError(t('console.login.codeNeeded'));
      return withBusy(off, async () => {
        try {
          await api.post('/account/totp/disable', { code: value });
          patchSession({ totpEnabled: false });
          toast(t('simple.totp.state.off'), { kind: 'success' });
          if (onChange) onChange(false);
          render();
        } catch (e) {
          code.value = '';
          showFailure(message, e);
        }
      });
    });
    mount(host, badge(t('simple.totp.state.on'), 'ok'), form);
  }

  render();
  return { el: host };
}

// ---------------------------------------------------------------------------------------------------------------- your account

/** Change password (§10.4): the current one and the new one twice. The hub ends every session, so [onChanged] signs out. */
export function passwordForm({ onChanged }) {
  const current = textInput({ type: 'password', autocomplete: 'current-password', maxlength: 256 });
  const currentField = field({ label: t('simple.account.currentPassword'), control: current, required: true });
  const fresh = newPasswordFields({ username: session.email });
  const message = h('div', { 'aria-live': 'polite' });
  const save = button({ label: t('simple.account.changePassword'), variant: 'primary', type: 'submit' });
  const [account, ...newFields] = fresh.els;
  const form = h('form', { class: 'stack', novalidate: true }, account, currentField.el, ...newFields, message, h('div', { class: 'form-actions start' }, save));
  form.addEventListener('submit', (ev) => {
    ev.preventDefault();
    mount(message);
    currentField.clearError();
    if (!current.value) {
      currentField.setError(t('simple.account.currentPassword.required'));
      return current.focus();
    }
    if (!fresh.check()) return undefined;
    return withBusy(save, async () => {
      try {
        await api.post('/account/password', { current: current.value, new: fresh.value() });
        current.value = '';
        fresh.clear();
        onChanged();
      } catch (e) {
        showFailure(message, e);
      }
    });
  });
  return form;
}

/** Change sign-in email (§10.4): the hub mails a link to the new address; the old one keeps working until it is opened. */
export function emailForm() {
  const now = h('p', {}, t('simple.account.email'), ' ', h('strong', { text: session.email || '–' }));
  const input = textInput({ type: 'email', autocomplete: 'email', maxlength: 254 });
  const f = field({ label: t('simple.account.newEmail'), control: input, required: true });
  const message = h('div', { 'aria-live': 'polite' });
  const send = button({ label: t('simple.account.changeEmail'), variant: 'secondary', type: 'submit' });
  const form = h('form', { class: 'stack', novalidate: true }, now, f.el, message, h('div', { class: 'form-actions start' }, send));
  form.addEventListener('submit', (ev) => {
    ev.preventDefault();
    mount(message);
    f.clearError();
    const value = input.value.trim();
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)) {
      f.setError(t('simple.email.invalid'));
      return input.focus();
    }
    return withBusy(send, async () => {
      try {
        const res = await api.post('/account/email', { newEmail: value });
        input.value = '';
        mount(message, banner({ tone: 'ok', text: res.message }));
      } catch (e) {
        showFailure(message, e);
      }
    });
  });
  return form;
}

// ---------------------------------------------------------------------------------------------------------------- admins (§10.4)

/** The Admins card for an organisation administrator: the list, Add admin and Remove. Department heads never see it. */
export function adminsCard() {
  if (!isOrgAdmin()) return null;
  const body = h('div', { class: 'stack' });
  const add = button({ label: t('simple.admins.add'), variant: 'primary', icon: 'plus', on: { click: () => openAdd() } });
  let departments = [];

  const load = () =>
    loadInto(body, {
      skeleton: 'table',
      load: async () => {
        const [admins, depts] = await Promise.all([api.get('/admins'), api.get('/departments')]);
        departments = depts;
        return admins;
      },
      render: (admins) => table(admins),
    });

  function table(admins) {
    const head = ['simple.admins.col.email', 'simple.admins.col.role', 'simple.admins.col.department', 'simple.admins.col.totp', 'simple.admins.col.lastLogin', 'simple.admins.col.actions'];
    const rows = admins.map((a) => {
      const self = a.username === session.user;
      const email = a.email || a.username;
      const remove = self ? h('span', { class: 'muted small', text: t('simple.admins.you') }) : button({ label: t('simple.admins.remove'), variant: 'ghost', size: 'sm', on: { click: () => removeAdmin(a, email) } });
      return h(
        'tr',
        {},
        h('td', { text: email }),
        h('td', { text: t(String(a.role).toUpperCase() === 'DEPT_HEAD' ? 'role.dept_head' : 'role.org_admin') }),
        h('td', { text: departmentNames(a.departments, departments).join(', ') || '–' }),
        h('td', {}, badge(t(a.totpEnabled ? 'simple.admins.totp.on' : 'simple.admins.totp.off'), a.totpEnabled ? 'ok' : 'neutral')),
        h('td', {}, a.lastLoginMs ? timeEl(a.lastLoginMs) : h('span', { class: 'muted', text: t('simple.admins.never') })),
        h('td', {}, remove),
      );
    });
    return h('div', { class: 'table-scroll' }, h('table', { class: 'table', 'aria-label': t('simple.admins.title') }, h('thead', {}, h('tr', {}, head.map((k) => h('th', { scope: 'col', text: t(k) })))), h('tbody', {}, rows)));
  }

  async function removeAdmin(admin, email) {
    const ok = await confirmDialog({ title: t('simple.admins.remove'), message: t('simple.admins.removeConfirm', { email }), confirmLabel: t('simple.admins.remove'), danger: true });
    if (!ok) return;
    try {
      await api.del('/admins/' + encodeURIComponent(admin.username));
      toast(t('simple.admins.removed', { email }), { kind: 'success' });
      load();
    } catch (e) {
      toast((e && e.message) || t('error.generic'), { kind: 'error', reference: e && e.correlationId });
    }
  }

  function openAdd() {
    const email = textInput({ type: 'email', autocomplete: 'off', maxlength: 254 });
    const ef = field({ label: t('console.entry.email'), control: email, required: true });
    const role = selectInput(ADMIN_ROLES.map((r) => ({ value: r.value, label: t(r.key) })), 'ORG_ADMIN', { ariaLabel: t('simple.admins.role') });
    const rf = field({ label: t('simple.admins.role'), control: role });
    const dept = selectInput([{ value: '', label: t('simple.admins.chooseDepartment') }, ...departments.map((d) => ({ value: d.id, label: d.name }))], '', { ariaLabel: t('simple.admins.department') });
    const df = field({ label: t('simple.admins.department'), control: dept });
    const deptWrap = h('div', { hidden: true }, df.el);
    role.addEventListener('change', () => {
      deptWrap.hidden = role.value !== 'DEPT_HEAD';
    });
    const message = h('div', { 'aria-live': 'polite' });
    const submit = button({ label: t('simple.admins.add'), variant: 'primary', type: 'submit' });
    const form = h('form', { class: 'stack', novalidate: true }, ef.el, rf.el, deptWrap, message);
    const dlg = openDialog({ title: t('simple.admins.add'), size: 'md', body: form, actions: [button({ label: t('common.cancel'), variant: 'ghost', on: { click: () => dlg.close() } }), submit] });
    const run = () =>
      withBusy(submit, async () => {
        mount(message);
        ef.clearError();
        df.clearError();
        const { body: payload, problem } = addAdminBody({ email: email.value, role: role.value, departmentId: dept.value });
        if (problem === 'simple.email.invalid') return ef.setError(t(problem));
        if (problem) return df.setError(t(problem));
        try {
          const res = await api.post('/admins', payload);
          load();
          if (res.link) {
            // Email is off on this master (§10.6.1): the adding admin passes the setup link on.
            dlg.setBody(banner({ tone: 'warn', text: t('simple.admins.linkNote', { email: res.email }) }), h('textarea', { class: 'input textarea mono', rows: '3', readonly: true, spellcheck: 'false', 'aria-label': t('simple.admins.link'), text: res.link }), copyButton({ text: res.link, label: t('simple.admins.copyLink'), small: false }));
          } else {
            dlg.setBody(banner({ tone: 'ok', text: res.message }));
          }
          dlg.setActions(button({ label: t('common.done'), variant: 'primary', on: { click: () => dlg.close() } }));
        } catch (e) {
          showFailure(message, e);
        }
        return undefined;
      });
    submit.addEventListener('click', run);
    form.addEventListener('submit', (ev) => {
      ev.preventDefault();
      run();
    });
    email.focus();
  }

  load();
  return card({ title: t('simple.admins.title'), id: 'set-admins', actions: add }, body);
}

