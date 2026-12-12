// SIMPLE Home (MASTER-MULTITENANT-PLAN §10.4): the counts (waiting to join, people, online now, departments, active invites), the people
// who joined last, and the two things an organisation
// administrator does most, Review requests and Invite someone. A department head sees no join requests (they are organisation-wide).

import { h, mount } from '../dom.js';
import { t } from '../i18n.js';
import { api } from '../app.js';
import { isOrgAdmin } from '../state.js';
import { formatNumber, relativeTime } from '../format.js';
import { pageHeader, stat } from '../ui/widgets.js';
import { loadInto } from '../ui/boundary.js';
import { homeCounts, newestMembers, departmentName } from '../simple.js';

export function mountHome(container, ctx) {
  const orgAdmin = isOrgAdmin();
  const body = h('div', { class: 'stack' });
  const review = h('a', { class: 'btn btn-primary', href: '#/joins' }, h('span', { class: 'btn-label', text: t('simple.home.review') }));
  const invite = h('a', { class: orgAdmin ? 'btn btn-secondary' : 'btn btn-primary', href: '#/invite' }, h('span', { class: 'btn-label', text: t('simple.invite.button') }));
  mount(container, pageHeader({ title: ctx.hubName() || t('nav.home'), actions: [orgAdmin ? review : null, invite] }), body);

  loadInto(body, {
    skeleton: 'tiles',
    rows: 3,
    load: () => api.get('/overview'),
    render: (overview) => {
      ctx.onOverview(overview);
      const c = homeCounts(overview);
      const groupWaiting = Number(overview.pendingJoinRequests) || 0;
      const recent = h('div', { class: 'card home-recent' }, h('h2', { class: 'card-title', text: t('simple.home.recent') }), h('p', { class: 'muted small', text: t('common.loading') }));
      loadRecent(recent);
      return [
        h(
          'div',
          { class: 'tiles' },
          orgAdmin ? stat({ label: t('simple.home.waiting'), value: formatNumber(c.waiting), href: '#/joins', tone: c.waiting ? 'warn' : undefined }) : null,
          stat({ label: t('simple.home.people'), value: formatNumber(c.people), href: '#/devices' }),
          stat({ label: t('simple.home.online'), value: formatNumber(Number(overview.onlineDevices) || 0), href: '#/devices?online=1' }),
          stat({ label: t('simple.home.departments'), value: formatNumber(Number(overview.departments) || 0), href: '#/organization' }),
          stat({ label: t('simple.home.invites'), value: formatNumber(c.invites), href: '#/invite' }),
        ),
        groupWaiting ? h('p', {}, h('a', { href: '#/requests', text: t('simple.home.groupRequests', { n: groupWaiting }) })) : null,
        recent,
      ];
    },
  });
  return null;
}

/** The five people who joined last, newest first, with their department and whether they are online. */
async function loadRecent(card) {
  try {
    const [devices, departments] = await Promise.all([api.get('/devices', { query: { limit: 500 } }), api.get('/departments').catch(() => [])]);
    const rows = newestMembers(devices, 5);
    const title = card.firstChild;
    if (!rows.length) return mount(card, title, h('p', { class: 'muted small', text: t('simple.home.recent.none') }));
    return mount(
      card,
      title,
      h(
        'ul',
        { class: 'person-list', role: 'list' },
        rows.map((d) =>
          h(
            'li',
            { class: 'person-row person-row-plain' },
            h('span', { class: 'person-avatar', 'aria-hidden': 'true', text: ((d.name || '?').trim()[0] || '?').toUpperCase() }),
            h(
              'div',
              { class: 'person-text' },
              h(
                'div',
                { class: 'person-name' },
                h('span', { text: d.name || d.deviceId.slice(0, 8) }),
                d.online ? h('span', { class: 'online small' }, h('span', { class: 'dot', 'aria-hidden': 'true' }), t('devices.online')) : null,
              ),
              h('div', { class: 'person-meta muted small' }, h('span', { text: departmentName(d.department, departments) || t('devices.noDepartment') }), h('span', { text: '· ' + t('simple.home.joined', { time: relativeTime(d.enrolledAt) }) })),
            ),
          ),
        ),
      ),
    );
  } catch (e) {
    return mount(card, card.firstChild, h('p', { class: 'muted small', text: (e && e.message) || t('error.generic') }));
  }
}
