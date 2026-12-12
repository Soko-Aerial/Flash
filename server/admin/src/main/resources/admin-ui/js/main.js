// Entry point: finds out whether the hub still needs its first setup and whether this browser holds a session, then shows the setup
// wizard, the sign-in page or the console (frame + the page the address names). Everything the pages share (API client, step-up, session)
// lives in app.js and state.js; this file only wires them together.
//
// A SIMPLE console (an organisation of a master, §10.1) signs in by email and has no setup token: its first page is the sign-in page or
// one of the three emailed link pages (`#/setup/<token>`, `#/reset/<token>`, `#/confirm-email/<token>`). Pages load when first opened
// (routes.js), and FULL's key and approval dialogs only on a FULL console.

import { h, mount } from './dom.js';
import { t, getLocale } from './i18n.js';
import { api, events, setEnrolHook, setApprovalHook, stepUp } from './app.js';
import { session, setSession, clearSession, subscribe, canOpenConsoleRoute } from './state.js';
import { createRouter, parseHash } from './router.js';
import { createShell } from './ui/shell.js';
import { installShortcuts, openHelp, setActiveTable } from './shortcuts.js';
import { watchSession } from './sessionwatch.js';
import { emptyState, errorState, button } from './ui/widgets.js';
import { authFrame, mountLogin } from './views/login.js';
import { consoleProfile, navLayout, navLabelKey, resolveRoute, SIMPLE, SIMPLE_PUBLIC } from './profile.js';
import { hasView, loadView } from './routes.js';
import { linkPage } from './simple.js';

const PROFILE = consoleProfile();
const IS_SIMPLE = PROFILE === SIMPLE;
const LAYOUT = navLayout(PROFILE);
const OVERVIEW_POLL_MS = 60000;

const doc = globalThis.document;
const app = doc.getElementById('app');

let mode = 'boot'; // boot | setup | login | app (a SIMPLE console's sign-in and link pages are `login`)
let routeToken = 0;
let setupOpen = false;
let hubNameValue = '';
let shell = null;
let stopWatch = null;
let overviewTimer = 0;
let mounted = null; // {route, destroy, onRoute}
let returnTo = '';
let unsubscribe = null;
let router = null;

function setTitle(route) {
  const page = mode === 'app' && route ? t(navLabelKey(PROFILE, route)) : '';
  const parts = [page, hubNameValue, t('app.name')].filter(Boolean);
  doc.title = parts.join(' · ');
}

function closeOverlays() {
  for (const d of Array.from(doc.querySelectorAll('dialog'))) {
    try {
      d.close();
    } catch (e) {
      /* already closed */
    }
    d.remove();
  }
  const toasts = doc.querySelector('.toasts');
  if (toasts) mount(toasts);
}

function teardownView() {
  if (mounted && mounted.destroy) {
    try {
      mounted.destroy();
    } catch (e) {
      globalThis.console.error(e);
    }
  }
  mounted = null;
  setActiveTable(null);
}

function teardownApp() {
  teardownView();
  if (stopWatch) stopWatch();
  stopWatch = null;
  clearInterval(overviewTimer);
  if (unsubscribe) unsubscribe();
  unsubscribe = null;
  shell = null;
}

// ---------------------------------------------------------------------------------------------------------------- the context pages get

const ctx = {
  get query() {
    return router.current.query;
  },
  get segments() {
    return router.current.segments;
  },
  go: (segments, query) => router.go(segments, query),
  replaceHash: (segments) => router.replace(segments, {}),
  replaceQuery: (query) => router.replaceQuery(query),
  setBadge: (id, n) => shell && shell.setBadge(id, n),
  hubName: () => hubNameValue,
  onOverview: (o) => applyOverview(o),
  signedOut: (notice) => signOut(notice),
};

function applyOverview(o) {
  if (!shell) return;
  hubNameValue = o.hubName || hubNameValue;
  shell.setHub(hubNameValue);
  shell.setBadge(LAYOUT.badge, (IS_SIMPLE ? o.waitingToJoin : o.pendingJoinRequests) || 0);
  setTitle(router.current.route);
}

async function refreshOverview() {
  const target = shell;
  try {
    const overview = await api.get('/overview');
    if (target === shell) applyOverview(overview);
  } catch (e) {
    /* the page that needs the numbers shows its own error */
  }
}

// ---------------------------------------------------------------------------------------------------------------- screens

function showBootError(err) {
  mode = 'boot';
  mount(
    app,
    authFrame({
      title: err && err.status === 404 ? t('boot.unavailable.title') : t('boot.failed.title'),
      subtitle: err && err.status === 404 ? t('boot.unavailable.text') : t('boot.failed.text'),
      children: [errorState(err, () => start())],
    }),
  );
}

function showSetup() {
  mode = 'setup';
  teardownApp();
  setTitle('');
  doc.title = t('setup.title') + ' · ' + t('app.name');
  const token = ++routeToken;
  import('./views/setup.js').then(({ mountSetup }) => {
    if (token !== routeToken || mode !== 'setup') return;
    const cleanup = mountSetup(app, {
      goto: (route) => {
        // The only way out of the wizard is its last step: setup is finished, so the sign-in page must not offer it again.
        setupOpen = false;
        router.go([route]);
      },
    });
    mounted = { route: 'setup', destroy: typeof cleanup === 'function' ? cleanup : cleanup && cleanup.destroy };
  }, (e) => showBootError(e));
}

function showLogin(notice) {
  if (IS_SIMPLE) return showPublic(router.current, notice);
  mode = 'login';
  teardownApp();
  doc.title = t('login.title') + ' · ' + t('app.name');
  const cleanup = mountLogin(app, {
    notice,
    setupOpen,
    onSignedIn: () => showApp(),
    goto: (route) => router.go([route]),
  });
  mounted = { route: 'login', destroy: typeof cleanup === 'function' ? cleanup : cleanup && cleanup.destroy };
  return undefined;
}

/**
 * A SIMPLE console's page before sign-in: a link page (its token is read once and dropped from the address, so it is not left in
 * the history), Forgot password, or the sign-in page with the email the master's `/console` entry put in `?email=`.
 */
function showPublic(parsed, notice = '') {
  mode = 'login';
  teardownApp();
  closeOverlays();
  const link = linkPage(parsed.segments);
  const page = link ? link.page : parsed.route === 'forgot' ? 'forgot' : 'login';
  const email = parsed.query.email || '';
  if (link) router.replace([page], {});
  else if (parsed.route !== page) router.replace([page], email ? { email } : {});
  const token = ++routeToken;
  import('./views/simpleauth.js').then((pages) => {
    if (token !== routeToken || mode !== 'login') return;
    const goto = (route, query) => router.go([route], query);
    const ctx = { email, notice, goto, onSignedIn: () => showApp() };
    const cleanup = {
      setup: () => pages.mountSetupLink(app, { ...ctx, token: link.token }),
      reset: () => pages.mountResetLink(app, { ...ctx, token: link.token }),
      'confirm-email': () => pages.mountConfirmEmailLink(app, { ...ctx, token: link.token, signedOut: () => clearSession() }),
      forgot: () => pages.mountForgot(app, ctx),
      login: () => pages.mountSimpleLogin(app, ctx),
    }[page]();
    mounted = { route: page, destroy: typeof cleanup === 'function' ? cleanup : null };
    doc.title = pages.pageTitle(page) + ' · ' + t('app.name');
  }, (e) => showBootError(e));
}

function showApp() {
  mode = 'app';
  teardownApp();
  closeOverlays();
  shell = createShell({ onLogout: () => logout(), onHelp: () => openHelp() });
  shell.setUser(session.displayName || session.user, session.role);
  mount(app, shell.el);
  const scopeKey = () => JSON.stringify([session.role, session.departments]);
  const mountedScope = scopeKey();
  unsubscribe = subscribe(() => {
    if (!session.user || !shell) return;
    if (scopeKey() !== mountedScope) {
      returnTo = globalThis.location.hash;
      showApp();
      return;
    }
    shell.setUser(session.displayName || session.user, session.role);
  });
  stopWatch = watchSession({ onTick: (ms, tone) => shell && shell.setCountdown(ms, tone) });
  clearInterval(overviewTimer);
  overviewTimer = setInterval(() => {
    if (!doc.hidden) refreshOverview();
  }, OVERVIEW_POLL_MS);
  refreshOverview();
  const before = parseHash(returnTo);
  const wanted = returnTo && before.route !== 'login' && before.route !== 'setup' && !SIMPLE_PUBLIC.includes(before.route) ? before : parseHash('#/' + LAYOUT.home);
  returnTo = '';
  if (wanted.route === '') router.replace([LAYOUT.home], {});
  else router.replace(wanted.segments, wanted.query);
  route(router.current);
}

async function logout() {
  try {
    await api.post('/logout', {});
  } catch (e) {
    /* the cookie is gone either way */
  }
  signOut('loggedOut');
}

async function signOut(notice) {
  if (mode !== 'app') return;
  if (notice === 'expired') returnTo = globalThis.location.hash;
  clearSession();
  closeOverlays();
  if (IS_SIMPLE) return showPublic(parseHash('#/login'), notice);
  await loadSetupStatus();
  showLogin(notice);
  router.replace(['login'], {});
  return undefined;
}

// ---------------------------------------------------------------------------------------------------------------- routing

function notFound() {
  return emptyState({
    title: t('route.notFound.title'),
    text: t('route.notFound.text'),
    glyph: 'search',
    action: button({ label: t('route.notFound.back'), variant: 'primary', on: { click: () => router.go([LAYOUT.home]) } }),
  });
}

function route(parsed) {
  if (mode === 'boot') return;
  const name = parsed.route;
  if (mode === 'setup') {
    if (name !== 'setup') showLogin('');
    return;
  }
  if (mode === 'login' && IS_SIMPLE) {
    if (SIMPLE_PUBLIC.includes(name) && !(mounted && mounted.route === name && !linkPage(parsed.segments))) showPublic(parsed);
    else if (!SIMPLE_PUBLIC.includes(name) && name !== '' && !returnTo) returnTo = globalThis.location.hash;
    return;
  }
  if (mode === 'login') {
    if (name === 'setup' && setupOpen) showSetup();
    else if (name !== 'login' && name !== '' && name !== 'setup' && !returnTo) returnTo = globalThis.location.hash;
    return;
  }
  // A link opened in a tab that is signed in: the link is for whoever holds it, so its page replaces the console.
  if (IS_SIMPLE && linkPage(parsed.segments)) return showPublic(parsed);
  if (name === '' || name === 'login' || name === 'setup' || (IS_SIMPLE && SIMPLE_PUBLIC.includes(name))) {
    router.replace([LAYOUT.home], {});
    return route(router.current);
  }
  if (!IS_SIMPLE && name === 'organization' && parsed.query.tab === 'requests') {
    router.replace(['requests'], {});
    return route(router.current);
  }
  const target = resolveRoute(PROFILE, name);
  if (target !== name) {
    router.replace([target, ...parsed.segments.slice(1)], parsed.query);
    return route(router.current);
  }
  if (!canOpenConsoleRoute(name)) {
    router.replace([LAYOUT.home], {});
    return route(router.current);
  }
  setTitle(name);
  if (mounted && mounted.route === name) {
    if (mounted.onRoute) mounted.onRoute({ ...snapshot() });
    return undefined;
  }
  teardownView();
  shell.setActive(hasView(PROFILE, name) ? name : '');
  const container = h('div', { class: 'page', 'data-page': name });
  mount(shell.main, container);
  globalThis.scrollTo(0, 0);
  shell.main.focus({ preventScroll: true });
  if (!hasView(PROFILE, name)) {
    mount(container, notFound());
    return undefined;
  }
  // The page loads on first use; a route change before it arrives drops it (the token), and the placeholder entry keeps a repeated
  // hashchange for the same route from mounting it twice.
  const token = ++routeToken;
  const entry = { route: name, destroy: null, onRoute: null };
  mounted = entry;
  const failed = (e) => {
    globalThis.console.error(e);
    mount(container, errorState({ message: t('error.view') }, () => {
      mounted = null;
      route(router.current);
    }));
  };
  loadView(PROFILE, name).then((mountFn) => {
    if (token !== routeToken || mounted !== entry) return;
    try {
      const result = mountFn(container, ctx);
      entry.destroy = typeof result === 'function' ? result : result && result.destroy;
      entry.onRoute = result && typeof result.onRoute === 'function' ? result.onRoute : null;
    } catch (e) {
      failed(e);
    }
  }, failed);
  return undefined;
}

function snapshot() {
  return { query: router.current.query, segments: router.current.segments, go: ctx.go, replaceHash: ctx.replaceHash, replaceQuery: ctx.replaceQuery, setBadge: ctx.setBadge, hubName: ctx.hubName, onOverview: ctx.onOverview, signedOut: ctx.signedOut };
}

// ---------------------------------------------------------------------------------------------------------------- boot

async function loadSetupStatus() {
  try {
    const status = await api.get('/setup/status', { anonymous: true });
    setupOpen = !!status.setupOpen;
    return status;
  } catch (e) {
    setupOpen = false;
    throw e;
  }
}

async function startSimple() {
  // A link is for whoever holds it, even in a browser that is signed in as someone else.
  if (linkPage(router.current.segments)) return showPublic(router.current);
  try {
    const dto = await api.get('/session', { anonymous: true });
    setSession(dto);
    mode = 'login';
    returnTo = globalThis.location.hash;
    return showApp();
  } catch (e) {
    if (e && e.status && e.status !== 401 && e.status !== 419) return showBootError(e);
  }
  return showPublic(router.current);
}

async function start() {
  mode = 'boot';
  mount(app, h('div', { class: 'boot', role: 'status', 'aria-label': t('common.loading') }, h('div', { class: 'skeleton skeleton-line short' })));
  if (IS_SIMPLE) return startSimple();
  let status;
  try {
    status = await loadSetupStatus();
  } catch (e) {
    return showBootError(e);
  }
  try {
    const dto = await api.get('/session', { anonymous: true });
    setSession(dto);
    mode = 'login'; // showApp() takes over from here
    returnTo = globalThis.location.hash;
    return showApp();
  } catch (e) {
    if (e && e.status && e.status !== 401 && e.status !== 419) return showBootError(e);
  }
  if (status.setupOpen && !status.hasAdmins && router.current.route !== 'login') return showSetup();
  return showLogin('');
}

doc.documentElement.lang = String(getLocale()).split('-')[0] || 'en';
setTitle('');
// FULL only: a SIMPLE console has no step-up, so it never asks for a browser key or a phone approval and never loads those dialogs.
// They load at boot, before any action can need them: the step-up flow calls the approval hook synchronously for its dialog handle.
if (!IS_SIMPLE) {
  import('./ui/keydialog.js').then(({ askToEnrol }) => setEnrolHook((reason) => askToEnrol(reason, stepUp)), (e) => globalThis.console.error(e));
  import('./ui/approvaldialog.js').then(({ showApprovalDialog }) => setApprovalHook((info) => showApprovalDialog(info)), (e) => globalThis.console.error(e));
}
router = createRouter(globalThis, (parsed) => route(parsed));
events.on('expired', () => signOut('expired'));
events.on('delegation-changed', () => refreshOverview());
installShortcuts({ navigate: (id) => mode === 'app' && router.go([id]) });
doc.addEventListener('visibilitychange', async () => {
  if (doc.hidden || mode !== 'app') return;
  try {
    setSession(await api.get('/session'));
  } catch (e) {
    /* a 401 has already signalled the expiry */
  }
});
start();
