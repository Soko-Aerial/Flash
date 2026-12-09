// Which page each route mounts, per console profile. Pages are loaded when first opened, so a SIMPLE console never loads FULL's
// step-up, approver and key screens (MASTER-MULTITENANT-PLAN §10.1); a Node test walks the import graph of each table to prove it.
// An entry is [module, exported mount function, extra context]; paths are relative to this file.

import { FULL, SIMPLE } from './profile.js';

const SHARED = {
  devices: ['./views/devices.js', 'mountDevices'],
  organization: ['./views/organization.js', 'mountOrganization'],
  requests: ['./views/organization.js', 'mountOrganization', { focusRequests: true }],
  announcements: ['./views/announcements.js', 'mountAnnouncements'],
  audit: ['./views/audit.js', 'mountAudit'],
};

export const VIEW_MODULES = {
  [FULL]: {
    overview: ['./views/overview.js', 'mountOverview'],
    invites: ['./views/invites.js', 'mountInvites'],
    security: ['./views/security.js', 'mountSecurity'],
    settings: ['./views/settings.js', 'mountSettings'],
    ...SHARED,
  },
  [SIMPLE]: {
    home: ['./views/home.js', 'mountHome'],
    joins: ['./views/joins.js', 'mountJoins'],
    invite: ['./views/simpleinvite.js', 'mountSimpleInvite'],
    settings: ['./views/simplesettings.js', 'mountSimpleSettings'],
    ...SHARED,
  },
};

/** Whether [profile] has a page for [route]. */
export function hasView(profile, route) {
  return Object.prototype.hasOwnProperty.call(VIEW_MODULES[profile] || {}, route);
}

/** Loads the page of [route] and returns its mount function `(container, ctx) => cleanup`, or null when the profile has none. */
export async function loadView(profile, route) {
  if (!hasView(profile, route)) return null;
  const [path, name, extra] = VIEW_MODULES[profile][route];
  const mod = await import(path);
  const mountFn = mod[name];
  return extra ? (container, ctx) => mountFn(container, { ...ctx, ...extra }) : mountFn;
}
