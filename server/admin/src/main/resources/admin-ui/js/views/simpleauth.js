// The SIMPLE console's pages before sign-in (MASTER-MULTITENANT-PLAN §10.1, §10.2, §10.6.3): sign in by email (the code field appears
// only when the hub asks for it), Forgot password, and the three emailed link pages. A link's token arrives in the address fragment
// and is posted in a body, never put in a URL the hub sees; main.js drops it from the address before this page draws.

import { h, mount } from '../dom.js';
import { t } from '../i18n.js';
import { api, rearmExpiry } from '../app.js';
import { ApiError } from '../api.js';
import { setSession } from '../state.js';
import { button, field, textInput, banner, withBusy } from '../ui/widgets.js';
import { authFrame } from './login.js';
import { newPasswordFields, showFailure, logoPanel, totpPanel } from './simpleaccount.js';

const TITLES = {
  login: 'console.entry.title',
  forgot: 'simple.forgot.title',
  setup: 'simple.setup.title',
  reset: 'simple.reset.title',
  'confirm-email': 'simple.confirm.title',
};

/** The page heading, also the tab title. */
export function pageTitle(page) {
  return t(TITLES[page] || TITLES.login);
}

/** A "Back to sign in" link carrying [email] so the address need not be typed twice. */
function backToLogin(email = '') {
  return h('p', { class: 'auth-foot' }, h('a', { href: '#/login' + (email ? '?email=' + encodeURIComponent(email) : ''), text: t('simple.backToLogin') }));
}

async function signedIn(ctx) {
  const dto = await api.get('/session');
  rearmExpiry();
  setSession(dto);
  ctx.onSignedIn();
}

/**
 * Sign in (§10.1): email and password. The authenticator code field appears only after the hub answers `ERR_TOTP_REQUIRED` (codes
 * are optional per administrator), and there is no recovery-code field. Every failure shows the hub's sentence.
 */
export function mountSimpleLogin(container, ctx) {
  let lockTimer = 0;
  const email = textInput({ type: 'email', autocomplete: 'username', name: 'email', maxlength: 254, value: ctx.email || '' });
  const pass = textInput({ type: 'password', autocomplete: 'current-password', name: 'password', maxlength: 256 });
  const code = textInput({ autocomplete: 'one-time-code', inputmode: 'numeric', maxlength: 12, className: 'input-code' });
  const emailField = field({ label: t('console.entry.email'), control: email, required: true });
  const passField = field({ label: t('console.login.password'), control: pass, required: true });
  const codeField = field({ label: t('console.login.code'), control: code, required: true });
  const codeWrap = h('div', { hidden: true }, codeField.el);
  const message = h('div', { class: 'form-message', 'aria-live': 'polite' });
  const submit = button({ label: t('simple.login.submit'), variant: 'primary', type: 'submit', className: 'btn-block' });
  const forgot = h('a', { href: '#/forgot', text: t('simple.login.forgot') });
  forgot.addEventListener('click', (ev) => {
    ev.preventDefault();
    ctx.goto('forgot', email.value.trim() ? { email: email.value.trim() } : {});
  });
  const form = h('form', { class: 'stack', novalidate: true, autocomplete: 'on' }, emailField.el, passField.el, codeWrap, message, submit, h('div', { class: 'auth-links' }, forgot));

  function lock(seconds, text) {
    clearInterval(lockTimer);
    const until = Date.now() + seconds * 1000;
    submit.disabled = true;
    mount(message, banner({ tone: 'warn', text }));
    lockTimer = setInterval(() => {
      if (Date.now() < until) return;
      clearInterval(lockTimer);
      submit.disabled = false;
      mount(message);
    }, 1000);
  }

  form.addEventListener('submit', (ev) => {
    ev.preventDefault();
    mount(message);
    for (const f of [emailField, passField, codeField]) f.clearError();
    if (!email.value.trim()) {
      emailField.setError(t('simple.login.emailRequired'));
      return email.focus();
    }
    if (!pass.value) {
      passField.setError(t('simple.login.passwordRequired'));
      return pass.focus();
    }
    if (!codeWrap.hidden && !code.value.trim()) {
      codeField.setError(t('console.login.codeNeeded'));
      return code.focus();
    }
    return withBusy(submit, async () => {
      try {
        await api.post('/login', { email: email.value.trim(), password: pass.value, code: code.value.replace(/\s+/g, '') }, { anonymous: true });
        pass.value = '';
        code.value = '';
        await signedIn(ctx);
      } catch (e) {
        if (e instanceof ApiError && e.status === 429) {
          lock(e.retryAfter || 900, e.message || t('error.generic'));
        } else if (e instanceof ApiError && e.code === 'ERR_TOTP_REQUIRED') {
          // The password was right; the hub wants (another) code. The sentence says which.
          codeWrap.hidden = false;
          code.value = '';
          mount(message, banner({ tone: 'info', text: e.message }));
          code.focus();
        } else {
          showFailure(message, e);
          pass.value = '';
          pass.focus();
        }
      }
    });
  });

  const notice = ctx.notice ? banner({ tone: ctx.notice === 'loggedOut' || ctx.notice === 'passwordChanged' ? 'ok' : 'info', text: t('login.notice.' + ctx.notice) }) : null;
  mount(container, authFrame({ title: pageTitle('login'), children: [notice, form] }));
  (email.value ? pass : email).focus();
  return () => clearInterval(lockTimer);
}

/** Forgot password (§10.6.3): one email field. The hub answers the same sentence whether or not the account exists. */
export function mountForgot(container, ctx) {
  const email = textInput({ type: 'email', autocomplete: 'username', maxlength: 254, value: ctx.email || '' });
  const f = field({ label: t('console.entry.email'), control: email, required: true });
  const message = h('div', { class: 'form-message', 'aria-live': 'polite' });
  const send = button({ label: t('simple.forgot.send'), variant: 'primary', type: 'submit', className: 'btn-block' });
  const form = h('form', { class: 'stack', novalidate: true }, f.el, message, send);
  form.addEventListener('submit', (ev) => {
    ev.preventDefault();
    f.clearError();
    mount(message);
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.value.trim())) {
      f.setError(t('simple.email.invalid'));
      return email.focus();
    }
    return withBusy(send, async () => {
      try {
        const res = await api.post('/password/forgot', { email: email.value.trim() }, { anonymous: true });
        mount(message, banner({ tone: 'ok', text: res.message }));
        send.disabled = true;
      } catch (e) {
        showFailure(message, e);
      }
    });
  });
  mount(container, authFrame({ title: pageTitle('forgot'), subtitle: t('simple.forgot.body'), children: [form, backToLogin(email.value.trim())] }));
  email.focus();
  return null;
}

/** A link page whose token is missing or malformed: the hub would refuse it, so say so without asking. */
function badLink(container, page, text, ctx) {
  mount(container, authFrame({ title: pageTitle(page), children: [banner({ tone: 'bad', text }), backToLogin()] }));
  return null;
}

/** Reset page (§10.2): the new password twice. It never touches authenticator codes; the hub ends every session of the account. */
export function mountResetLink(container, ctx) {
  if (!ctx.token) return badLink(container, 'reset', t('simple.reset.linkBad'), ctx);
  const fresh = newPasswordFields();
  const message = h('div', { class: 'form-message', 'aria-live': 'polite' });
  const save = button({ label: t('simple.account.changePassword'), variant: 'primary', type: 'submit', className: 'btn-block' });
  const form = h('form', { class: 'stack', novalidate: true }, ...fresh.els, message, save);
  form.addEventListener('submit', (ev) => {
    ev.preventDefault();
    mount(message);
    if (!fresh.check()) return undefined;
    return withBusy(save, async () => {
      try {
        const res = await api.post('/password/reset', { token: ctx.token, newPassword: fresh.value() }, { anonymous: true });
        fresh.clear();
        mount(container, authFrame({ title: pageTitle('reset'), children: [banner({ tone: 'ok', text: res.message }), backToLogin()] }));
      } catch (e) {
        showFailure(message, e);
      }
    });
  });
  mount(container, authFrame({ title: pageTitle('reset'), children: [form, backToLogin()] }));
  fresh.focus();
  return null;
}

/**
 * Email-change confirmation (§10.2). It waits for a click rather than confirming on load, so a mail scanner that opens links does not
 * change anyone's sign-in email. The hub ends every session of the account, this browser's included.
 */
export function mountConfirmEmailLink(container, ctx) {
  if (!ctx.token) return badLink(container, 'confirm-email', t('simple.confirm.linkBad'), ctx);
  const message = h('div', { class: 'form-message', 'aria-live': 'polite' });
  const confirm = button({ label: t('simple.confirm.submit'), variant: 'primary', className: 'btn-block' });
  confirm.addEventListener('click', () =>
    withBusy(confirm, async () => {
      mount(message);
      try {
        const res = await api.post('/email/confirm', { token: ctx.token }, { anonymous: true });
        ctx.signedOut();
        mount(container, authFrame({ title: pageTitle('confirm-email'), children: [banner({ tone: 'ok', text: res.message }), backToLogin(res.email || '')] }));
      } catch (e) {
        showFailure(message, e);
      }
    }),
  );
  mount(container, authFrame({ title: pageTitle('confirm-email'), subtitle: t('simple.confirm.body'), children: [message, confirm, backToLogin()] }));
  confirm.focus();
  return null;
}

/**
 * Setup page (§10.2): 1. the password twice (this uses up the link and signs in); 2. the organisation logo, for the first admin only;
 * 3. authenticator codes, which may be skipped; 4. done. Steps 2 and 3 are also in Settings.
 */
export function mountSetupLink(container, ctx) {
  if (!ctx.token) return badLink(container, 'setup', t('simple.setup.linkBad'), ctx);
  let steps = ['password', 'totp', 'done'];
  let logo = null;

  function frame(step, children, subtitle) {
    const n = steps.indexOf(step) + 1;
    const title = { password: t('simple.setup.title'), logo: t('logo.label'), totp: t('simple.setup.totp'), done: t('simple.setup.done') }[step];
    mount(container, authFrame({ title, subtitle, children: [h('p', { class: 'muted small', text: t('simple.setup.step', { n, total: steps.length }) }), ...children] }));
  }

  function passwordStep() {
    const fresh = newPasswordFields();
    const message = h('div', { class: 'form-message', 'aria-live': 'polite' });
    const next = button({ label: t('common.continue'), variant: 'primary', type: 'submit', className: 'btn-block' });
    const form = h('form', { class: 'stack', novalidate: true }, ...fresh.els, message, next);
    form.addEventListener('submit', (ev) => {
      ev.preventDefault();
      mount(message);
      if (!fresh.check()) return undefined;
      return withBusy(next, async () => {
        try {
          const done = await api.post('/setup/complete-link', { token: ctx.token, newPassword: fresh.value() }, { anonymous: true });
          fresh.clear();
          const dto = await api.get('/session');
          rearmExpiry();
          setSession(dto);
          if (done.firstAdmin) steps = ['password', 'logo', 'totp', 'done'];
          if (done.firstAdmin) logoStep();
          else totpStep();
        } catch (e) {
          showFailure(message, e);
        }
      });
    });
    frame('password', [form]);
    fresh.focus();
  }

  function logoStep() {
    logo = logoPanel({});
    const next = button({ label: t('common.continue'), variant: 'primary', className: 'btn-block', on: { click: () => totpStep() } });
    const skip = button({ label: t('simple.setup.skip'), variant: 'ghost', on: { click: () => totpStep() } });
    frame('logo', [logo.el, next, h('div', { class: 'auth-links' }, skip)]);
  }

  function totpStep() {
    if (logo) logo.destroy();
    logo = null;
    const panel = totpPanel({ onChange: (on) => on && doneStep() });
    const skip = button({ label: t('simple.setup.skip'), variant: 'ghost', on: { click: () => doneStep() } });
    frame('totp', [panel.el, h('div', { class: 'auth-links' }, skip)]);
  }

  function doneStep() {
    const open = button({ label: t('simple.setup.open'), variant: 'primary', className: 'btn-block', on: { click: () => ctx.onSignedIn() } });
    frame('done', [h('p', { text: t('simple.setup.doneText') }), open]);
    open.focus();
  }

  passwordStep();
  return () => logo && logo.destroy();
}
