// The organisation-list card (§8.3): the listing switch and the one-line description. FULL Settings and SIMPLE Settings show the same
// card; a standalone hub answers 404 on /org/listing and the card is left out.

import { h, mount } from '../dom.js';
import { t } from '../i18n.js';
import { api, guarded } from '../app.js';
import { card, badge, banner, button, field, switchInput, withBusy } from '../ui/widgets.js';
import { toast } from '../ui/toast.js';
import { listingAvailable, listingRow, codePoints, cleanDescription, descriptionProblem, listingChanges } from '../listing.js';

export function listingCard(org, onSaved) {
  const host = h('div', { class: 'stack' });
  api.get('/org/listing').then(
    (state) => mount(host, card({ title: t('settings.listing.title'), id: 'set-listing' }, listingForm(org, state, onSaved))),
    (e) => mount(host, ...(listingAvailable(e) ? [banner({ tone: 'warn', text: t('settings.listing.unavailable') })] : [])),
  );
  return host;
}

function listingForm(org, state, onSaved) {
  const row = listingRow(state);
  const max = state.maxDescriptionChars;
  const listed = switchInput({ label: t('settings.listing.label', { org }), checked: row.checked });
  const listedInput = listed.querySelector('input');
  listedInput.disabled = row.disabled;
  const status = badge(t(row.visible ? 'settings.listing.state.listed' : 'settings.listing.state.hidden'), row.visible ? 'ok' : 'neutral');
  const note = h('p', { class: row.disabled ? 'small' : 'muted small', text: t(row.note, { org }) });
  const text = h('textarea', { class: 'input textarea', rows: '3', spellcheck: 'true', autocomplete: 'off' });
  text.value = state.description;
  const counter = h('span', { class: 'muted small num' });
  const df = field({ label: t('settings.listing.description'), control: text, hint: t('settings.listing.description.hint', { org, max }) });
  const recount = () => {
    df.clearError();
    counter.textContent = t('settings.listing.description.count', { n: codePoints(cleanDescription(text.value)), max });
  };
  text.addEventListener('input', recount);
  recount();
  const save = button({ label: t('settings.listing.save'), variant: 'primary', type: 'submit' });
  const form = h('form', { class: 'stack', novalidate: true },
    h('div', { class: 'inline-fields' }, listed, status),
    note,
    df.el,
    counter,
    h('div', { class: 'form-actions start' }, save));
  form.addEventListener('submit', (ev) => {
    ev.preventDefault();
    const problem = descriptionProblem(text.value, max);
    if (problem) return df.setError(t(problem, { max }));
    return withBusy(save, async () => {
      const changes = listingChanges(state, listedInput.checked, text.value);
      if (!changes.length) return toast(t('settings.listing.unchanged'), { kind: 'info' });
      for (const c of changes) {
        const res = await guarded('settings.change', c.target, (id) => api.put(c.path, c.body, { stepUp: id }));
        if (!res) return undefined;
      }
      toast(t('settings.listing.saved'), { kind: 'success' });
      return onSaved();
    });
  });
  return form;
}
