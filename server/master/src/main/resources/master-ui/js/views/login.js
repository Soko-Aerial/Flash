// Sign-in: username, password and the authenticator code, all three required (§7.7). The server's sentence is shown as is:
// a wrong entry and a lockout read differently, and neither says which part was wrong.

import { h } from '../../shared/js/dom.js';
import { t } from '../../shared/js/i18n.js';
import { button, field, textInput, banner, withBusy } from '../../shared/js/ui/widgets.js';
import { api } from '../app.js';

export function loginView(onSignedIn) {
  const username = field({ label: t('m_login_username'), control: textInput({ autocomplete: 'username', name: 'username' }), required: true });
  const password = field({ label: t('m_login_password'), control: textInput({ type: 'password', autocomplete: 'current-password', name: 'password' }), required: true });
  const code = field({
    label: t('m_login_code'),
    control: textInput({ autocomplete: 'one-time-code', inputmode: 'numeric', maxlength: 6, name: 'code', className: 'input-code' }),
    required: true,
  });
  const message = h('div', { class: 'form-message' });
  const submit = button({ label: t('m_login_submit'), variant: 'primary', type: 'submit', className: 'btn-block' });
  const form = h(
    'form',
    {
      class: 'm-login-form',
      novalidate: true,
      on: {
        submit: (ev) => {
          ev.preventDefault();
          withBusy(submit, async () => {
            message.replaceChildren();
            try {
              const session = await api.post(
                '/session',
                { username: username.input.value, password: password.input.value, code: code.input.value.trim() },
                { anonymous: true },
              );
              onSignedIn(session);
            } catch (e) {
              password.input.value = '';
              code.input.value = '';
              message.appendChild(banner({ tone: 'bad', text: e.message || t('m_login_failed') }));
              code.input.focus();
            }
          });
        },
      },
    },
    username.el,
    password.el,
    code.el,
    message,
    submit,
  );
  return h('main', { class: 'm-login' }, h('div', { class: 'card m-login-card' }, h('h1', { class: 'm-login-title', text: t('m_login_title') }), form));
}
