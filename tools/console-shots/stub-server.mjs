// Stub API for rendering the real console files in a browser (M6-5 screenshots). Developer tool, not product code: every answer is
// fake data, so a render proves layout and script health, never server behaviour. See tools/console-shots/README.md.
// Usage: node tools/console-shots/stub-server.mjs <repo root> <port>
//   /o/acme/console/  SIMPLE hub console, signed in as an organisation admin
//   /o/beta/console/  the same console, signed out (sign-in, forgot and link pages)
//   /master/          master console, signed in
//   /__unknown        API calls the pages made that the stub does not answer (each answered 404)
import http from 'node:http';
import { readFile } from 'node:fs/promises';
import { join, extname } from 'node:path';

const [, , ROOT, PORT] = process.argv;
const ADMIN = join(ROOT, 'server/admin/src/main/resources/admin-ui');
const MASTER = join(ROOT, 'server/master/src/main/resources/master-ui');
const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.png': 'image/png' };
const now = Date.now();
const day = 86400000;
const unknown = new Set();

// 1x1 teal PNG
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64');

const hub = (signedIn) => ({
  'GET /session': signedIn ? [200, { username: 'u-1', role: 'ORG_ADMIN', csrfToken: 'c', expiresAtMs: now + day, stepUpAvailable: false, sessionId: 's1', serverTimeMs: now, displayName: 'Amina Okafor', departments: [], email: 'amina@acme.example', totpEnabled: true }] : [401, { code: 'ERR_UNAUTHORIZED', message: 'Sign in.' }],
  'GET /overview': [200, { hubName: 'Acme Logistics', serverId: 'x', devicesByStatus: { ACTIVE: 42, REVOKED: 3 }, onlineDevices: 17, invites: { pending: 4, used: 30, expired: 2, revoked: 1 }, departments: 3, groups: 5, pendingJoinRequests: 2, queueDepth: 0, queueBytes: 0, delegation: { serial: 1, validToMs: now + 60 * day }, revocations: null, audit: { head: 'x', entries: 10 }, deviceQuota: 100, serverVersion: '2.4.0', waitingToJoin: 3 }],
  'GET /org-join-requests': [200, { items: [
    { id: 'j1', deviceId: 'd1', displayName: 'Kwame Mensah', note: 'New driver, Nairobi depot', status: 'pending', createdAtMs: now - 5 * 60000 },
    { id: 'j2', deviceId: 'd2', displayName: 'Lucía Fernández', note: '', status: 'pending', createdAtMs: now - 3 * 3600000 },
    { id: 'j3', deviceId: 'd3', displayName: 'Tablet at front desk', note: 'Reception', status: 'pending', createdAtMs: now - 2 * day },
  ], nextCursor: null }],
  'GET /departments': [200, [{ id: 'dep1', name: 'Operations' }, { id: 'dep2', name: 'Drivers' }, { id: 'dep3', name: 'Finance' }]],
  'GET /org/listing': [200, { allowedByMaster: true, listedByOrg: true, visible: true, description: 'Freight and last-mile delivery across East Africa.', maxDescriptionChars: 280 }],
  'GET /org/logo': [200, PNG, 'image/png'],
  'GET /admins': [200, [
    { username: 'u-1', email: 'amina@acme.example', role: 'ORG_ADMIN', departments: [], totpEnabled: true, lastLoginMs: now - 60000 },
    { username: 'u-2', email: 'joseph@acme.example', role: 'DEPT_HEAD', departments: ['dep2'], totpEnabled: false, lastLoginMs: null },
  ]],
});

const master = {
  'GET /session': [200, { username: 'operator', csrf: 'c', expiresAtMs: now + day }],
  'GET /orgs/3': [200, {
    org: { orgId: 3, slug: 'acme', displayName: 'Acme Logistics', address: 'https://flash.example/o/acme', status: 'active', runtime: 'running', listingAllowed: true, listedByOrg: true, maxDevices: 100, devices: 42, createdAtMs: now - 40 * day },
    delegationSerial: 4, delegationValidToMs: now + 60 * day, firstAdminNeeded: false,
    admins: [
      { username: 'u-1', displayName: 'Amina', role: 'ORG_ADMIN', totpEnabled: true, disabled: false, locked: false, createdAtMs: now - 40 * day, email: 'amina@acme.example', lastLoginMs: now - 60000 },
      { username: 'u-2', displayName: 'Joseph', role: 'DEPT_HEAD', totpEnabled: false, disabled: false, locked: true, createdAtMs: now - 10 * day, email: 'joseph@acme.example', lastLoginMs: null },
    ],
  }],
  'GET /mail': [200, { configured: true, host: 'smtp.example.net', port: 587, rows: [
    { id: 11, orgId: 3, to: 'a***@acme.example', template: 'password_reset', status: 'sent', attempts: 1, createdAtMs: now - 3600000, nextAttemptAtMs: now, sentAtMs: now - 3590000 },
    { id: 12, orgId: 3, to: 'j***@acme.example', template: 'admin_invite', status: 'queued', attempts: 2, lastError: '421 4.7.0 Try again later', createdAtMs: now - 1800000, nextAttemptAtMs: now + 600000 },
    { id: 13, orgId: null, to: 'o***@flash.example', template: 'test', status: 'failed', attempts: 8, lastError: '550 5.1.1 Mailbox unavailable', createdAtMs: now - 2 * day, nextAttemptAtMs: now },
  ] }],
};

async function file(res, dir, rel, inject) {
  try {
    let body = await readFile(join(dir, rel));
    if (inject) body = Buffer.from(String(body).replace('<html ', '<html ' + inject + ' '));
    res.writeHead(200, { 'Content-Type': TYPES[extname(rel)] || 'application/octet-stream', 'Content-Security-Policy': "default-src 'self'; script-src 'self'; img-src 'self' data: blob:; style-src 'self'" });
    res.end(body);
  } catch {
    res.writeHead(404); res.end('nf');
  }
}

function answer(res, table, method, path) {
  const hit = table[method + ' ' + path];
  if (!hit) {
    unknown.add(method + ' ' + path);
    res.writeHead(404, { 'Content-Type': 'application/json' });
    return res.end(JSON.stringify({ code: 'ERR_NOT_FOUND', message: 'Not found.' }));
  }
  const [status, body, type] = hit;
  res.writeHead(status, { 'Content-Type': type || 'application/json' });
  res.end(type ? body : JSON.stringify(body));
}

http.createServer((req, res) => {
  const url = new URL(req.url, 'http://x');
  const p = url.pathname;
  if (p === '/__unknown') { res.writeHead(200); return res.end([...unknown].join('\n')); }
  const m = /^\/o\/(acme|beta)\/console(\/.*)?$/.exec(p);
  if (m) {
    const rest = m[2] || '/';
    const base = '/o/' + m[1] + '/console';
    if (rest === '/') return file(res, ADMIN, 'index.html', `data-base="${base}" data-profile="simple"`);
    if (rest.startsWith('/ui/')) return file(res, ADMIN, rest.slice(4));
    if (rest.startsWith('/api/v1/')) return answer(res, hub(m[1] === 'acme'), req.method, rest.slice(7));
  }
  if (p === '/master/') return file(res, MASTER, 'index.html');
  if (p.startsWith('/master/ui/shared/')) return file(res, ADMIN, p.slice('/master/ui/shared/'.length));
  if (p.startsWith('/master/ui/')) return file(res, MASTER, p.slice('/master/ui/'.length));
  if (p.startsWith('/master/api/v1/')) return answer(res, master, req.method, p.slice('/master/api/v1'.length));
  res.writeHead(404); res.end('nf');
}).listen(Number(PORT), '127.0.0.1');
