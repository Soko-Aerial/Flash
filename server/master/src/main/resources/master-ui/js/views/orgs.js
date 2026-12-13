// The organisation list and the create form (§7.7). The form names the first admin's email; the setup link the master makes
// for it is shown once, right after the organisation is created, with a Copy button (M6, §7.5 step ADMIN).

import { h, mount } from '../../shared/js/dom.js';
import { t } from '../../shared/js/i18n.js';
import { formatDate, formatNumber } from '../../shared/js/format.js';
import { button, field, textInput, banner, badge, pageHeader, emptyState, errorState, skeleton, copyButton, withBusy, mono } from '../../shared/js/ui/widgets.js';
import { api, go } from '../app.js';
import { statusOf, isListed, fieldOf, slugPreview } from '../model.js';
import { cloudflareSummary } from './cloudflare.js';

export function statusBadge(org) {
  const s = statusOf(org);
  return badge(t(s.key), s.tone);
}

export function devicesText(org) {
  return org.devices === null || org.devices === undefined
    ? t('m_org_devices', { n: '–', max: formatNumber(org.maxDevices) })
    : t('m_org_devices', { n: formatNumber(org.devices), max: formatNumber(org.maxDevices) });
}

export async function orgsView(main) {
  const header = pageHeader({
    title: t('m_orgs_title'),
    actions: button({ label: t('m_orgs_new'), variant: 'primary', icon: 'plus', on: { click: () => go(['orgs', 'new']) } }),
  });
  mount(main, header, skeleton('table', 4));
  let list;
  // The Cloudflare tile and warnings (INTERNET-CALLS-CLOUDFLARE-PLAN §5.2) are extra: without a pool, or when it fails, the list stays.
  const cloudflare = api.get('/cloudflare').catch(() => null);
  try {
    list = await api.get('/orgs');
  } catch (e) {
    mount(main, header, errorState(e, () => orgsView(main)));
    return;
  }
  if (list.orgs.length === 0) {
    mount(main, header, emptyState({ title: t('m_orgs_title'), text: t('m_orgs_empty') }));
    return;
  }
  const row = (org) =>
    h(
      'tr',
      null,
      h('td', null, h('a', { href: '#/orgs/' + org.orgId, class: 'cell-title', text: org.displayName })),
      h('td', null, mono(org.slug)),
      h('td', null, statusBadge(org)),
      h('td', { class: 'num' }, devicesText(org)),
      h('td', null, t(isListed(org) ? 'm_yes' : 'm_no')),
      h('td', null, formatDate(org.createdAtMs)),
    );
  const th = (key) => h('th', { scope: 'col', text: t(key) });
  mount(
    main,
    header,
    cloudflareSummary(await cloudflare),
    h(
      'div',
      { class: 'table-wrap' },
      h(
        'table',
        { class: 'table' },
        h('thead', null, h('tr', null, th('m_org_name'), th('m_org_slug'), th('m_col_status'), th('m_col_devices'), th('m_col_listed'), th('m_col_created'))),
        h('tbody', null, list.orgs.map(row)),
      ),
    ),
  );
}

/**
 * A console link shown once ({email, link, mailSent}): the link with Copy, and `m_mail_off` when the master has no mail
 * server, so the operator knows it was not emailed.
 */
export function linkBlock(link) {
  return h(
    'div',
    { class: 'm-setup' },
    h('dl', { class: 'dl' }, h('dt', { text: t('m_org_admin_link') }), h('dd', null, mono(link.link, 'm-code'), ' ', copyButton({ text: link.link, label: t('m_copy') }))),
    link.mailSent ? null : banner({ tone: 'info', text: t('m_mail_off') }),
  );
}

export async function createView(main) {
  let publicUrl = '';
  try {
    publicUrl = (await api.get('/orgs')).publicUrl;
  } catch (e) {
    publicUrl = '';
  }
  const name = field({ label: t('m_org_name'), control: textInput({ maxlength: 64, name: 'name' }), required: true });
  const slugInput = textInput({ maxlength: 32, name: 'slug', autocomplete: 'off' });
  const slugHint = h('div', { class: 'hint' });
  const slug = field({ label: t('m_org_slug'), control: slugInput, required: true });
  slug.el.insertBefore(slugHint, slug.el.lastChild);
  slugHint.id = slugInput.id + '-help';
  slugInput.setAttribute('aria-describedby', slugHint.id + ' ' + slugInput.getAttribute('aria-describedby'));
  const showHint = () => {
    slugHint.textContent = t('m_org_slug_help', { url: publicUrl, slug: slugPreview(slugInput.value) || '…' });
  };
  slugInput.addEventListener('input', showHint);
  showHint();
  const max = field({ label: t('m_org_max_devices'), control: textInput({ type: 'number', inputmode: 'numeric', value: '50', name: 'maxDevices', className: 'input-num' }), required: true });
  const email = field({ label: t('m_org_admin_email'), control: textInput({ type: 'email', maxlength: 254, name: 'adminEmail', autocomplete: 'off' }), required: true });
  const fields = { displayName: name, slug, maxDevices: max, adminEmail: email };
  const message = h('div', { class: 'form-message' });
  const submit = button({ label: t('m_org_create'), variant: 'primary', type: 'submit' });
  const cancel = button({ label: t('m_cancel'), variant: 'ghost', on: { click: () => go(['orgs']) } });
  const form = h(
    'form',
    {
      class: 'card m-form',
      novalidate: true,
      on: {
        submit: (ev) => {
          ev.preventDefault();
          withBusy(submit, async () => {
            Object.values(fields).forEach((f) => f.clearError());
            message.replaceChildren();
            const n = Number(max.input.value);
            try {
              const created = await api.post('/orgs', {
                displayName: name.input.value,
                slug: slugInput.value,
                maxDevices: Number.isFinite(n) ? Math.trunc(n) : 0,
                adminEmail: email.input.value,
              });
              showCreated(main, created);
            } catch (e) {
              // J7: when setup stopped mid-way (409 with `org`), open that organisation's page where Retry and Discard live.
              if (e && e.status === 409 && e.body && e.body.org && e.body.org.orgId) {
                go(['orgs', String(e.body.org.orgId)]);
                return;
              }
              const target = fieldOf(e.message);
              if (target) {
                fields[target].setError(e.message);
                fields[target].input.focus();
              } else {
                message.appendChild(banner({ tone: 'bad', text: e.message || t('m_error_retry', { error: e.code }) }));
              }
            }
          });
        },
      },
    },
    name.el,
    slug.el,
    max.el,
    email.el,
    message,
    h('div', { class: 'form-actions' }, cancel, submit),
  );
  mount(main, pageHeader({ title: t('m_orgs_new') }), form);
  name.input.focus();
}

function showCreated(main, created) {
  const org = created.org;
  // A Retry that finds the organisation already active made no new link: its page then offers what is missing.
  const body = created.firstAdmin ? [banner({ tone: 'ok', text: t('m_org_created', { org: org.displayName }) }), linkBlock(created.firstAdmin)] : [];
  mount(
    main,
    pageHeader({ title: org.displayName }),
    h('div', { class: 'card m-created' }, body, h('div', { class: 'form-actions' }, button({ label: t('m_orgs_title'), variant: 'secondary', on: { click: () => go(['orgs']) } }), button({ label: org.displayName, variant: 'primary', on: { click: () => go(['orgs', String(org.orgId)]) } }))),
  );
}
