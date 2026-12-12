// The Mail page (§7.7): whether SMTP is set up (host and port only), Send test email, and the outbox's newest rows with the address
// masked by the server and never a link or a parameter. Retry now brings a row that failed an attempt forward.

import { h, mount } from '../../shared/js/dom.js';
import { t } from '../../shared/js/i18n.js';
import { formatDateTime } from '../../shared/js/format.js';
import { banner, badge, button, card, field, textInput, pageHeader, errorState, skeleton, mono, withBusy } from '../../shared/js/ui/widgets.js';
import { toast, toastError } from '../../shared/js/ui/toast.js';
import { api } from '../app.js';
import { mailStatusOf, canRetryMail } from '../model.js';

export async function mailView(main) {
  const header = pageHeader({ title: t('m_mail_title') });
  mount(main, header, skeleton('table', 6));
  let data;
  try {
    data = await api.get('/mail');
  } catch (e) {
    mount(main, header, errorState(e, () => mailView(main)));
    return;
  }
  mount(main, header, statusCard(data, () => mailView(main)), outbox(data.rows, () => mailView(main)));
}

function statusCard(data, reload) {
  const state = data.configured
    ? banner({ tone: 'ok', text: t('m_mail_configured', { host: data.host || '', port: data.port || '' }) })
    : banner({ tone: 'info', text: t('m_mail_off') });
  if (!data.configured) return card({}, state);
  const email = field({ label: t('m_mail_test_to'), control: textInput({ type: 'email', maxlength: 254, name: 'email', autocomplete: 'email' }), required: true });
  const send = button({ label: t('m_mail_test_button'), variant: 'secondary', type: 'submit' });
  const form = h(
    'form',
    {
      class: 'inline-form',
      novalidate: true,
      on: {
        submit: (ev) => {
          ev.preventDefault();
          withBusy(send, async () => {
            email.clearError();
            try {
              const res = await api.post('/mail/test', { email: email.input.value });
              toast(res.message, { kind: 'success' });
              reload();
            } catch (e) {
              if (e.status === 400 || e.status === 409) email.setError(e.message || t('m_error_retry', { error: e.code }));
              else toastError(e, t('m_error_retry', { error: e.code }));
            }
          });
        },
      },
    },
    email.el,
    send,
  );
  return card({}, state, form);
}

function outbox(rows, reload) {
  if (!rows.length) return card({ title: t('m_mail_outbox') }, h('p', { class: 'muted', text: t('m_mail_empty') }));
  const th = (key) => h('th', { scope: 'col', text: t(key) });
  const row = (r) => {
    const status = mailStatusOf(r);
    const retry = canRetryMail(r) ? button({ label: t('m_mail_retry'), variant: 'secondary', size: 'sm' }) : null;
    if (retry) {
      retry.addEventListener('click', () =>
        withBusy(retry, async () => {
          try {
            await api.post('/mail/' + r.id + '/retry');
            toast(t('m_mail_retried'), { kind: 'success' });
            reload();
          } catch (e) {
            toastError(e, t('m_error_retry', { error: e.code }));
            reload();
          }
        }),
      );
    }
    return h(
      'tr',
      null,
      h('td', { text: formatDateTime(r.createdAtMs) }),
      h('td', null, mono(r.to)),
      h('td', null, mono(r.template)),
      h('td', null, badge(t(status.key), status.tone)),
      h('td', { class: 'num', text: String(r.attempts) }),
      h('td', { class: 'cell-sub', text: r.lastError || '' }),
      h('td', null, retry ? h('div', { class: 'row-actions' }, retry) : null),
    );
  };
  return card(
    { title: t('m_mail_outbox') },
    h(
      'div',
      { class: 'table-wrap' },
      h('table', { class: 'table' }, h('thead', null, h('tr', null, th('m_mail_col_created'), th('m_mail_col_to'), th('m_mail_col_template'), th('m_col_status'), th('m_mail_col_attempts'), th('m_mail_col_error'), h('td'))), h('tbody', null, rows.map(row))),
    ),
  );
}
