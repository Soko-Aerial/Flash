// The master console: one page on the master's admin bind (MASTER-MULTITENANT-PLAN §7.7). It reuses the hub console's
// building blocks (safe DOM, the fetch wrapper, widgets, dialogs) from ./shared, and has its own sentences (strings.js).

import { h, mount } from '../shared/js/dom.js';
import { createApi, ApiError } from '../shared/js/api.js';
import { setLocale, t } from '../shared/js/i18n.js';
import { parseHash, createRouter } from '../shared/js/router.js';
import { button } from '../shared/js/ui/widgets.js';
import { toast } from '../shared/js/ui/toast.js';
import strings from './strings.js';
import { route } from './model.js';
import { loginView } from './views/login.js';
import { orgsView, createView } from './views/orgs.js';
import { orgView } from './views/org.js';
import { auditView } from './views/audit.js';
import { mailView } from './views/mail.js';
import { monitorView } from './views/monitor.js';
import { cloudflareView } from './views/cloudflare.js';

export const API_BASE = '/master/api/v1';

setLocale('en', strings);

const state = { session: null };

export const api = createApi({
  base: API_BASE,
  getCsrf: () => (state.session ? state.session.csrf : ''),
  refreshCsrf: async () => {
    state.session = await api.get('/session');
  },
  onSessionExpired: () => {
    if (!state.session) return;
    state.session = null;
    toast(t('m_session_ended'), { kind: 'warning' });
    render();
  },
});

const root = () => globalThis.document.getElementById('app');
let router = null;

/** Navigates to the hash route of [segments] and [query]. */
export function go(segments, query) {
  if (router) router.go(segments, query);
}

function nav(current) {
  const link = (href, key, active) => h('a', { href, class: ['m-nav-link', active ? 'active' : ''], 'aria-current': active ? 'page' : null, text: t(key) });
  return h(
    'header',
    { class: 'm-top' },
    h('strong', { class: 'm-brand', text: t('m_login_title') }),
    h(
      'nav',
      { class: 'm-nav', 'aria-label': t('m_login_title') },
      link('#/orgs', 'm_orgs_title', !['audit', 'mail', 'monitor', 'cloudflare'].includes(current)),
      link('#/monitor', 'm_mon_title', current === 'monitor'),
      link('#/cloudflare', 'm_cf_title', current === 'cloudflare'),
      link('#/mail', 'm_mail_title', current === 'mail'),
      link('#/audit', 'm_audit_title', current === 'audit'),
    ),
    h('span', { class: 'm-user', text: state.session.username }),
    button({ label: t('m_sign_out'), variant: 'ghost', size: 'sm', on: { click: signOut } }),
  );
}

async function signOut() {
  try {
    await api.del('/session');
  } catch (e) {
    /* the session may already be gone; signing out locally is what matters */
  }
  state.session = null;
  render();
}

function render() {
  if (!state.session) {
    mount(root(), loginView(async (session) => {
      state.session = session;
      render();
    }));
    return;
  }
  const where = route(parseHash(globalThis.location.hash));
  const main = h('main', { class: 'm-main', id: 'main' });
  mount(root(), nav(where.view), main);
  if (where.view === 'new') createView(main);
  else if (where.view === 'org') orgView(main, where.id);
  else if (where.view === 'audit') auditView(main, where.page);
  else if (where.view === 'mail') mailView(main);
  else if (where.view === 'monitor') monitorView(main);
  else if (where.view === 'cloudflare') cloudflareView(main);
  else orgsView(main);
}

async function boot() {
  try {
    state.session = await api.get('/session', { anonymous: true });
  } catch (e) {
    if (!(e instanceof ApiError)) throw e;
    state.session = null;
  }
  router = createRouter(globalThis.window, () => render());
  router.start();
}

// Boots in the browser only: the node tests import the views without a page.
const page = globalThis.document;
if (page && typeof page.getElementById === 'function' && page.getElementById('app')) boot();
