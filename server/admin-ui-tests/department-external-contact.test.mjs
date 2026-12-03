import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { installFakeDocument, walk } from './fakedom.mjs';
import en from '../src/main/resources/admin-ui/js/strings/en.js';

installFakeDocument();
globalThis.window = globalThis.window || { addEventListener() {}, removeEventListener() {}, location: { hash: '' } };
globalThis.localStorage = globalThis.localStorage || { getItem() { return null; }, setItem() {}, removeItem() {} };

const { canEditDepartmentExternalContact, renderDepartmentExternalContactControl } = await import(
  '../src/main/resources/admin-ui/js/views/organization.js'
);

const root = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'src', 'main', 'resources', 'admin-ui', 'js');
const orgView = fs.readFileSync(path.join(root, 'views', 'organization.js'), 'utf8');

test('Phase 4A strings exist with exact label and help text', () => {
  assert.equal(en['org.dept.externalContact'], 'Members can be contacted from other departments');
  assert.equal(
    en['org.dept.externalContact.help'],
    'Applies to messages, calls and files through the Hub. Paired devices on the same network can still talk directly.',
  );
  assert.ok(en['org.dept.externalContact.saved'] && en['org.dept.externalContact.saved'].length > 0);
});

test('XSS safety: organization view never uses innerHTML or raw markup', () => {
  assert.ok(!orgView.includes('innerHTML'), 'innerHTML is forbidden');
  assert.ok(!orgView.includes('outerHTML'), 'outerHTML is forbidden');
  assert.ok(!orgView.includes('dangerouslySetInnerHTML'), 'raw html insertion forbidden');
});

test('canEditDepartmentExternalContact shows switch only for hidden departments and permitted users', () => {
  const hiddenDept = { id: 'dept-b', name: 'Beta', hidden: true, externalContact: false };
  const visibleDept = { id: 'dept-b', name: 'Beta', hidden: false, externalContact: false };
  const ownHeads = [{ id: 'dept-b', name: 'Beta' }];
  const otherHeads = [{ id: 'dept-a', name: 'Alpha' }];

  assert.equal(canEditDepartmentExternalContact(hiddenDept, true, []), true, 'org admin sees switch on hidden dept');
  assert.equal(canEditDepartmentExternalContact(hiddenDept, false, ownHeads), true, 'own head sees switch on hidden dept');
  assert.equal(canEditDepartmentExternalContact(hiddenDept, false, otherHeads), false, 'other dept head never sees switch');
  assert.equal(canEditDepartmentExternalContact(hiddenDept, false, []), false, 'head with no depts never sees switch');
  assert.equal(canEditDepartmentExternalContact(visibleDept, true, []), false, 'visible dept hides switch even for org admin');
  assert.equal(canEditDepartmentExternalContact(visibleDept, false, ownHeads), false, 'visible dept hides switch for own head');
  assert.equal(canEditDepartmentExternalContact(null, true, []), false, 'null dept returns false');
});

test('renderDepartmentExternalContactControl builds switch and help text with text nodes only', () => {
  const hiddenClosed = { id: 'dept-b', name: 'Beta', hidden: true, externalContact: false };
  const hiddenOpen = { id: 'dept-b', name: 'Beta', hidden: true, externalContact: true };
  const visible = { id: 'dept-b', name: 'Beta', hidden: false, externalContact: false };

  assert.equal(renderDepartmentExternalContactControl(visible, { orgAdmin: true, headDepartments: [] }), null);
  assert.equal(
    renderDepartmentExternalContactControl(hiddenClosed, { orgAdmin: false, headDepartments: [{ id: 'dept-a', name: 'Alpha' }] }),
    null,
  );

  const elClosed = renderDepartmentExternalContactControl(hiddenClosed, {
    orgAdmin: false,
    headDepartments: [{ id: 'dept-b', name: 'Beta' }],
  });
  assert.ok(elClosed, 'own head gets switch control for hidden dept');
  const nodes = walk(elClosed);
  const input = nodes.find((n) => n.tagName === 'input');
  assert.ok(input);
  assert.equal(input.getAttribute('type'), 'checkbox');
  assert.equal(input.getAttribute('role'), 'switch');
  assert.equal(input.getAttribute('checked'), null);
  assert.ok(elClosed.textContent.includes('Members can be contacted from other departments'));
  assert.ok(
    elClosed.textContent.includes(
      'Applies to messages, calls and files through the Hub. Paired devices on the same network can still talk directly.',
    ),
  );
  for (const n of nodes) {
    assert.notEqual(n.tagName, 'script');
  }

  const elOpen = renderDepartmentExternalContactControl(hiddenOpen, { orgAdmin: true, headDepartments: [] });
  assert.ok(elOpen);
  const openInput = walk(elOpen).find((n) => n.tagName === 'input');
  assert.equal(openInput.getAttribute('checked'), '');
});

test('organization view sends externalContact updates via PUT /departments/{id} and hides control in edit modal when not hidden', () => {
  assert.ok(orgView.includes("api.put('/departments/' + encodeURIComponent(dept.id), { externalContact: next })"));
  assert.ok(orgView.includes('extWrap.hidden = !hiddenBox.checked'));
});
