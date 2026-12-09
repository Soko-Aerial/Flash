// SIMPLE Settings (MASTER-MULTITENANT-PLAN §10.4): the organisation list switch and description, the organisation logo and the Admins
// list for an organisation administrator, then "Your account" (password, sign-in email, authenticator codes) for everyone.

import { h, mount } from '../dom.js';
import { t } from '../i18n.js';
import { isOrgAdmin } from '../state.js';
import { pageHeader, card } from '../ui/widgets.js';
import { listingCard } from './listingcard.js';
import { logoPanel, totpPanel, passwordForm, emailForm, adminsCard } from './simpleaccount.js';

export function mountSimpleSettings(container, ctx) {
  const orgAdmin = isOrgAdmin();
  let logo = null;
  const orgHost = h('div', { class: 'stack' });

  function drawOrg() {
    if (!orgAdmin) return;
    if (logo) logo.destroy();
    logo = logoPanel({});
    mount(orgHost, listingCard(ctx.hubName(), () => drawOrg()), card({ title: t('logo.label'), id: 'set-logo' }, logo.el), adminsCard());
  }

  mount(
    container,
    pageHeader({ title: t('nav.settings') }),
    orgHost,
    card(
      { title: t('simple.account.title'), id: 'set-account' },
      h('h3', { class: 'card-subhead', text: t('simple.account.passwordTitle') }),
      passwordForm({ onChanged: () => ctx.signedOut('passwordChanged') }),
      h('h3', { class: 'card-subhead', text: t('simple.account.emailTitle') }),
      emailForm(),
      h('h3', { class: 'card-subhead', text: t('simple.account.totpTitle') }),
      totpPanel({}).el,
    ),
  );
  drawOrg();
  return () => logo && logo.destroy();
}
