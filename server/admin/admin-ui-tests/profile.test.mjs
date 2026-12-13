// MASTER-MULTITENANT-PLAN §10.1: the console offers one profile's pages. FULL (every self-hosted hub) must stay exactly as it was;
// SIMPLE (an organisation of a master) gets its own navigation and must never load FULL's step-up, approver or key screens.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { FULL, SIMPLE, consoleProfile, navLayout, canOpenRoute, navLabelKey, resolveRoute, SIMPLE_PUBLIC } from '../src/main/resources/admin-ui/js/profile.js';
import { VIEW_MODULES, hasView } from '../src/main/resources/admin-ui/js/routes.js';
import en from '../src/main/resources/admin-ui/js/strings/en.js';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../src/main/resources/admin-ui/js');
const ids = (profile) => navLayout(profile).nav.map((n) => n.id);
const docWith = (profile) => ({ documentElement: { dataset: profile === undefined ? {} : { profile } } });

test('the profile comes from <html data-profile>, and anything but "simple" is FULL', () => {
  assert.equal(consoleProfile(docWith('simple')), SIMPLE);
  assert.equal(consoleProfile(docWith('full')), FULL);
  assert.equal(consoleProfile(docWith(undefined)), FULL, 'an older shell without the attribute is FULL');
  assert.equal(consoleProfile(docWith('SIMPLE')), FULL, 'exact value only');
  assert.equal(consoleProfile(undefined), FULL);
});

test('FULL navigation is the one every self-hosted hub had before M6', () => {
  assert.deepEqual(ids(FULL), ['overview', 'devices', 'invites', 'requests', 'organization', 'announcements', 'audit', 'security', 'settings']);
  assert.deepEqual(navLayout(FULL).groups.map((g) => g.ids), [['overview', 'devices', 'invites'], ['requests', 'organization', 'announcements'], ['audit', 'security']]);
  assert.deepEqual(navLayout(FULL).bottom, ['overview', 'devices', 'invites', 'requests']);
  assert.equal(navLayout(FULL).home, 'overview');
  for (const id of ids(FULL)) assert.equal(navLabelKey(FULL, id), 'nav.' + id, 'FULL keeps its labels: ' + id);
});

test('SIMPLE navigation is §10.1: Home, Join requests, People, Invite, Departments & groups, Announcements, Settings; Audit under Advanced', () => {
  const layout = navLayout(SIMPLE);
  const shown = [...layout.groups.flatMap((g) => g.ids), 'settings'].map((id) => en[navLabelKey(SIMPLE, id)]);
  assert.deepEqual(shown, ['Home', 'Join requests', 'People', 'Invite', 'Departments & groups', 'Announcements', 'Audit', 'Settings']);
  assert.equal(en[layout.groups[1].label], 'Advanced');
  assert.deepEqual(layout.groups[1].ids, ['audit'], 'Advanced holds Audit only');
  assert.equal(layout.home, 'home');
  assert.equal(layout.badge, 'joins');
  for (const gone of ['security', 'overview', 'invites']) assert.ok(!ids(SIMPLE).includes(gone), gone);
});

test('SIMPLE phones get Home, Requests, People and Departments in the bottom bar; Invite stays in More and on the pages', () => {
  const layout = navLayout(SIMPLE);
  assert.deepEqual(layout.bottom, ['home', 'joins', 'devices', 'organization']);
  assert.deepEqual(layout.bottom.map((id) => en[navLabelKey(SIMPLE, id, true)]), ['Home', 'Requests', 'People', 'Departments']);
  assert.ok(layout.groups[0].ids.includes('invite'), 'Invite is still a navigation item (the More sheet and the sidebar)');
});

test('every id a layout places (groups, bottom bar, home, badge) is one of its navigation items, so the shell can draw it', () => {
  for (const profile of [FULL, SIMPLE]) {
    const layout = navLayout(profile);
    const items = new Set(layout.nav.map((n) => n.id));
    const placed = [...layout.groups.flatMap((g) => g.ids), ...layout.bottom, layout.home, layout.badge].filter(Boolean);
    for (const id of placed) assert.ok(items.has(id), profile + ': ' + id + ' is placed but is no navigation item');
  }
});

test('every route of a profile has a page and every page has a route, with labels that exist', () => {
  for (const profile of [FULL, SIMPLE]) {
    const layout = navLayout(profile);
    const routes = [...ids(profile), ...layout.hidden.map((n) => n.id)].sort();
    assert.deepEqual(Object.keys(VIEW_MODULES[profile]).sort(), routes, profile);
    for (const id of routes) {
      assert.ok(hasView(profile, id), profile + ' ' + id);
      assert.equal(typeof en[navLabelKey(profile, id)], 'string', profile + ' label ' + id);
    }
    for (const id of layout.bottom) assert.equal(typeof en[navLabelKey(profile, id, true)], 'string', profile + ' short label ' + id);
    for (const g of layout.groups) assert.equal(typeof en[g.label], 'string', g.label);
    const keys = layout.nav.map((n) => n.key);
    assert.equal(new Set(keys).size, keys.length, profile + ': every g-shortcut key is used once');
  }
});

test('every page module exports the mount function its route names', () => {
  for (const profile of [FULL, SIMPLE]) {
    for (const [route, [path, name]] of Object.entries(VIEW_MODULES[profile])) {
      const src = readFileSync(join(root, path), 'utf8');
      assert.match(src, new RegExp('^export function ' + name + '\\(', 'm'), `${profile} ${route}: ${path} ${name}`);
    }
  }
});

test('who may open what: FULL is unchanged, SIMPLE keeps Settings for a department head and Join requests for organisation admins', () => {
  for (const role of ['ADMIN', 'ORG_ADMIN']) {
    for (const id of ids(FULL)) assert.equal(canOpenRoute(FULL, role, id), true, role + ' FULL ' + id);
    for (const id of ids(SIMPLE)) assert.equal(canOpenRoute(SIMPLE, role, id), true, role + ' SIMPLE ' + id);
  }
  const fullHead = ids(FULL).filter((id) => canOpenRoute(FULL, 'DEPT_HEAD', id));
  assert.deepEqual(fullHead, ['overview', 'devices', 'invites', 'requests', 'organization', 'announcements', 'security'], 'FULL head: as before M6');
  const simpleHead = ids(SIMPLE).filter((id) => canOpenRoute(SIMPLE, 'DEPT_HEAD', id));
  assert.deepEqual(simpleHead, ['home', 'devices', 'invite', 'organization', 'announcements', 'settings']);
  assert.equal(canOpenRoute(SIMPLE, 'ORG_ADMIN', 'requests'), true, 'group join requests stay reachable');
  assert.equal(canOpenRoute(SIMPLE, 'ORG_ADMIN', 'security'), false, 'no key screens in SIMPLE');
  assert.equal(canOpenRoute(FULL, 'ADMIN', 'home'), false, 'SIMPLE pages are not FULL routes');
  assert.equal(canOpenRoute(FULL, 'ADMIN', 'joins'), false);
});

test('FULL addresses the shared pages link to land on their SIMPLE page; FULL resolves nothing', () => {
  assert.equal(resolveRoute(SIMPLE, 'invites'), 'invite');
  assert.equal(resolveRoute(SIMPLE, 'overview'), 'home');
  assert.equal(resolveRoute(SIMPLE, 'devices'), 'devices');
  for (const id of ids(FULL)) assert.equal(resolveRoute(FULL, id), id);
  for (const target of Object.values(navLayout(SIMPLE).aliases)) assert.ok(hasView(SIMPLE, target), target);
  assert.deepEqual(SIMPLE_PUBLIC, ['login', 'forgot', 'setup', 'reset', 'confirm-email']);
});

// ------------------------------------------------------------------------------------------------- what a SIMPLE console loads

function staticImports(file) {
  const src = readFileSync(file, 'utf8');
  const out = [];
  for (const m of src.matchAll(/^import\s+(?:[\s\S]*?\sfrom\s+)?['"](\.[^'"]+)['"]/gm)) out.push(resolve(dirname(file), m[1]));
  return out;
}

function graph(entries) {
  const seen = new Set();
  const stack = [...entries];
  while (stack.length) {
    const f = stack.pop();
    if (seen.has(f)) continue;
    seen.add(f);
    stack.push(...staticImports(f));
  }
  return seen;
}

const rel = (set) => [...set].map((f) => f.slice(root.length + 1).replace(/\\/g, '/')).sort();
const FORBIDDEN = ['views/security.js', 'views/setup.js', 'views/delegation.js', 'ui/keydialog.js', 'ui/approvaldialog.js'];

test('a SIMPLE console never loads the step-up, approver or key screens', () => {
  const entries = [join(root, 'main.js'), join(root, 'views/simpleauth.js'), ...Object.values(VIEW_MODULES[SIMPLE]).map(([p]) => join(root, p))];
  const loaded = rel(graph(entries));
  assert.deepEqual(FORBIDDEN.filter((f) => loaded.includes(f)), []);
  assert.ok(loaded.includes('views/simplesettings.js') && loaded.includes('views/devices.js'), 'the walk found the pages');
});

test('the walk sees the key screens where FULL loads them (so the check above can fail)', () => {
  const full = rel(graph(Object.values(VIEW_MODULES[FULL]).map(([p]) => join(root, p))));
  for (const f of ['views/security.js', 'views/delegation.js', 'ui/keydialog.js']) assert.ok(full.includes(f), f);
});

test('main.js reaches the FULL-only dialogs and setup wizard by dynamic import only, behind the profile', () => {
  const main = readFileSync(join(root, 'main.js'), 'utf8');
  for (const f of ['./views/setup.js', './ui/keydialog.js', './ui/approvaldialog.js']) {
    assert.doesNotMatch(main, new RegExp("^import [^;]*'" + f.replace(/[./]/g, '\\$&') + "'", 'm'), f + ' is not a static import');
    assert.ok(main.includes("import('" + f + "')"), f + ' is loaded on demand');
  }
  assert.match(main, /if \(!IS_SIMPLE\) \{\n  import\('\.\/ui\/keydialog\.js'\)/);
});

test('the SIMPLE pages ask for no step-up and write no HTML', () => {
  for (const f of ['views/simpleauth.js', 'views/simpleaccount.js', 'views/simplesettings.js', 'views/simpleinvite.js', 'views/home.js', 'views/joins.js', 'simple.js', 'profile.js', 'routes.js']) {
    const src = readFileSync(join(root, f), 'utf8');
    assert.doesNotMatch(src, /\/stepup|stepUp|guarded\(|innerHTML|outerHTML|insertAdjacentHTML/, f);
  }
});

test('phone bottom bar filters out routes the signed-in role cannot open (J3)', () => {
  const simpleHeadBottom = navLayout(SIMPLE).bottom.filter((id) => canOpenRoute(SIMPLE, 'DEPT_HEAD', id));
  assert.deepEqual(simpleHeadBottom, ['home', 'devices', 'organization']);
  const shell = readFileSync(join(root, 'ui/shell.js'), 'utf8');
  assert.match(shell, /BOTTOM\.filter\(canOpenConsoleRoute\)/);
});

test('department panel removePerson drops redundant PUT and setHead refreshes before PUT (J4)', () => {
  const orgSrc = readFileSync(join(root, 'views/organization.js'), 'utf8');
  const removeFn = orgSrc.slice(orgSrc.indexOf('async function removePerson('), orgSrc.indexOf('async function setHead('));
  assert.doesNotMatch(removeFn, /api\.put\(/, 'removePerson must not send a stale PUT /departments/{id}');
  assert.match(removeFn, /refreshDepartment\(/, 'removePerson refreshes the department state after moveDevice');
  const setHeadFn = orgSrc.slice(orgSrc.indexOf('async function setHead('), orgSrc.indexOf('const headCount ='));
  assert.ok(setHeadFn.indexOf('refreshDepartment()') > 0 && setHeadFn.indexOf('refreshDepartment()') < setHeadFn.indexOf('api.put('), 'setHead refreshes the department before PUT');
});

test('simpleinvite hides Head of department from department heads (J5) and joins offers bulk reject (#11)', () => {
  const inviteSrc = readFileSync(join(root, 'views/simpleinvite.js'), 'utf8');
  assert.match(inviteSrc, /orgAdmin \? roleField\.el : null/);
  assert.match(inviteSrc, /head: orgAdmin && role\.value === 'head'/);
  const joinsSrc = readFileSync(join(root, 'views/joins.js'), 'utf8');
  assert.match(joinsSrc, /\/org-join-requests\/reject-all/);
});
