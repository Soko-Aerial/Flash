// The console profile (MASTER-MULTITENANT-PLAN §10.1). The server writes it on the shell as <html data-profile="full|simple">: `full` is
// the self-hosted console, unchanged; `simple` is an organisation of a master (email sign-in, no step-up, no key screens). The routes
// refuse the other profile's API anyway; this file only decides what the console offers, so a page never shows a button that 404s.

export const FULL = 'full';
export const SIMPLE = 'simple';

/** The profile from `<html data-profile>`; anything but `simple` is `full`, the console every self-hosted server has. */
export function consoleProfile(doc = globalThis.document) {
  const value = doc && doc.documentElement && doc.documentElement.dataset ? doc.documentElement.dataset.profile : undefined;
  return value === SIMPLE ? SIMPLE : FULL;
}

const FULL_NAV = [
  { id: 'overview', glyph: 'overview', key: 'o' },
  { id: 'devices', glyph: 'devices', key: 'd' },
  { id: 'invites', glyph: 'invites', key: 'i' },
  { id: 'requests', glyph: 'requests', key: 'r' },
  { id: 'organization', glyph: 'org', key: 'g' },
  { id: 'announcements', glyph: 'announcements', key: 'n' },
  { id: 'audit', glyph: 'audit', key: 'a' },
  { id: 'security', glyph: 'security', key: 's' },
  { id: 'settings', glyph: 'settings', key: 't' },
];

// §10.1: "Home, Join requests, People, Invite, Departments & groups, Announcements, Settings; Audit under Advanced". People and
// Departments & groups are FULL's pages under their own names, so they keep FULL's route ids (the pages link to `#/devices/<id>`).
const SIMPLE_NAV = [
  { id: 'home', glyph: 'overview', key: 'o' },
  { id: 'joins', glyph: 'requests', key: 'r' },
  { id: 'devices', glyph: 'devices', key: 'd', label: 'people' },
  { id: 'invite', glyph: 'invites', key: 'i' },
  { id: 'organization', glyph: 'org', key: 'g', label: 'groups' },
  { id: 'announcements', glyph: 'announcements', key: 'n' },
  { id: 'audit', glyph: 'audit', key: 'a' },
  { id: 'settings', glyph: 'settings', key: 't' },
];

const LAYOUTS = {
  [FULL]: {
    nav: FULL_NAV,
    groups: [
      { label: 'nav.group.hub', ids: ['overview', 'devices', 'invites'] },
      { label: 'nav.group.people', ids: ['requests', 'organization', 'announcements'] },
      { label: 'nav.group.trust', ids: ['audit', 'security'] },
    ],
    bottom: ['overview', 'devices', 'invites', 'requests'],
    home: 'overview',
    badge: 'requests',
    aliases: {},
    hidden: [],
  },
  [SIMPLE]: {
    nav: SIMPLE_NAV,
    groups: [
      { label: 'nav.group.organisation', ids: ['home', 'joins', 'devices', 'invite', 'organization', 'announcements'] },
      { label: 'nav.group.advanced', ids: ['audit'] },
    ],
    // Phones: Home, Requests, People, Departments; Invite is a button on Home, People and each department, and stays in More.
    bottom: ['home', 'joins', 'devices', 'organization'],
    home: 'home',
    badge: 'joins',
    // FULL addresses the shared pages still link to (an empty People list links `#/invites`).
    aliases: { overview: 'home', invites: 'invite' },
    // Group join requests (FULL's `requests` page) stay reachable, from Home, without a place in the navigation.
    hidden: [{ id: 'requests', glyph: 'requests', label: 'groupRequests' }],
  },
};

/** The navigation of [profile]: every item, the sidebar groups, the four bottom items, the landing route and the badged route. */
export function navLayout(profile) {
  return LAYOUTS[profile] || LAYOUTS[FULL];
}

/** The string key of a navigation item's name (`short` for the bottom bar): its own label where it has one, else its id. */
export function navLabelKey(profile, id, short = false) {
  const layout = navLayout(profile);
  const item = [...layout.nav, ...layout.hidden].find((n) => n.id === id);
  const name = item && item.label ? item.label : id;
  return (short ? 'nav.short.' : 'nav.') + name;
}

/** The route [route] stands for in [profile]: itself, or the page a FULL address maps to in SIMPLE. */
export function resolveRoute(profile, route) {
  return navLayout(profile).aliases[route] || route;
}

/** True for an organisation administrator (FULL calls the first admin `ADMIN`, SIMPLE `ORG_ADMIN`). */
export function isOrgAdminRole(role) {
  const r = String(role || '').toUpperCase();
  return r === 'ORG_ADMIN' || r === 'ADMIN';
}

/** Routes only an organisation administrator may open, per profile; every other route of the profile is open to a department head. */
const ORG_ONLY = {
  [FULL]: new Set(['audit', 'settings']),
  // A department head keeps Settings in SIMPLE: "Your account" (password, email, codes) is theirs; the organisation cards are not shown.
  [SIMPLE]: new Set(['audit', 'joins']),
};

/** Whether [role] may open [route] in [profile]. A route the profile does not have is never open. */
export function canOpenRoute(profile, role, route) {
  const layout = navLayout(profile);
  if (![...layout.nav, ...layout.hidden].some((item) => item.id === route)) return false;
  return isOrgAdminRole(role) || !ORG_ONLY[profile === SIMPLE ? SIMPLE : FULL].has(route);
}

/** The pages a SIMPLE console shows before sign-in; the three link pages carry their token as the second segment. */
export const SIMPLE_PUBLIC = ['login', 'forgot', 'setup', 'reset', 'confirm-email'];
export const SIMPLE_LINK_PAGES = ['setup', 'reset', 'confirm-email'];
