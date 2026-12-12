// Where this console is published (M2). The server writes it on the shell as <html data-base="...">: `/admin` for a standalone
// hub, `/o/<slug>/console` for one organisation of a master. All organisations of a master share ONE browser origin, so every
// browser storage name of a prefixed console carries its base: one organisation's theme or step-up key is never another's.
// theme-boot.js (a classic script that runs before this module) repeats storageName's rule; keep the two in step.

export const DEFAULT_BASE = '/admin';

const BASE = /^(\/[a-z0-9-]+)+$/;

/** The console's base path from `<html data-base>`, or `/admin` when it is missing or malformed. */
export function consoleBase(doc = globalThis.document) {
  const value = doc && doc.documentElement && doc.documentElement.dataset ? doc.documentElement.dataset.base : undefined;
  return typeof value === 'string' && BASE.test(value) ? value : DEFAULT_BASE;
}

/** The JSON API root under the console base, for example `/o/acme/console/api/v1`. */
export function apiBase(base = consoleBase()) {
  return base + '/api/v1';
}

/** A browser storage name for this console: unchanged at `/admin` (existing choices survive), suffixed with the base otherwise. */
export function storageName(name, base = consoleBase()) {
  return base === DEFAULT_BASE ? name : name + ':' + base;
}
