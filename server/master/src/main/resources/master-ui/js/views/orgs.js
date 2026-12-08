// The organisation list and the create form (§7.7). A new organisation's setup address and code are shown once, right after
// it is created, with Copy buttons; afterwards the organisation's own page shows them until its first admin exists.

import { h, mount } from '../../shared/js/dom.js';
import { t } from '../../shared/js/i18n.js';
import { formatDate, formatNumber } from '../../shared/js/format.js';
import { button, field, textInput, banner, badge, pageHeader, emptyState, errorState, skeleton, copyButton, withBusy, mono } from '../../shared/js/ui/widgets.js';
import { api, go } from '../app.js';
import { statusOf, isListed, fieldOf, slugPreview } from '../model.js';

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

/** The setup address and code, each with Copy: shown once after creating, and on the organisation's page until it has an admin. */
export function setupBlock(setup) {
  return h(
    'dl',
    { class: 'dl m-setup' },
    h('dt', { text: t('m_org_setup_address') }),
    h('dd', null, mono(setup.address), ' ', copyButton({ text: setup.address, label: t('m_copy') })),
    h('dt', { text: t('m_org_setup_code') }),
    h('dd', null, mono(setup.code, 'm-code'), ' ', copyButton({ text: setup.code, label: t('m_copy') })),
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
  const fields = { displayName: name, slug, maxDevices: max };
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
              const created = await api.post('/orgs', { displayName: name.input.value, slug: slugInput.value, maxDevices: Number.isFinite(n) ? Math.trunc(n) : 0 });
              showCreated(main, created);
            } catch (e) {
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
    message,
    h('div', { class: 'form-actions' }, cancel, submit),
  );
  mount(main, pageHeader({ title: t('m_orgs_new') }), form);
  name.input.focus();
}

function showCreated(main, created) {
  const org = created.org;
  const body = created.setup
    ? [banner({ tone: 'ok', text: t('m_org_created_token', { org: org.displayName }) }), setupBlock(created.setup)]
    : [banner({ tone: 'ok', text: t('m_org_created_token', { org: org.displayName }) })];
  mount(
    main,
    pageHeader({ title: org.displayName }),
    h('div', { class: 'card m-created' }, body, h('div', { class: 'form-actions' }, button({ label: t('m_orgs_title'), variant: 'secondary', on: { click: () => go(['orgs']) } }), button({ label: org.displayName, variant: 'primary', on: { click: () => go(['orgs', String(org.orgId)]) } }))),
  );
}
