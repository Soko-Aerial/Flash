// SIMPLE Home (MASTER-MULTITENANT-PLAN §10.4): three counts (waiting to join, people, active invites) and the two things an organisation
// administrator does most, Review requests and Invite someone. A department head sees no join requests (they are organisation-wide).

import { h, mount } from '../dom.js';
import { t } from '../i18n.js';
import { api } from '../app.js';
import { isOrgAdmin } from '../state.js';
import { formatNumber } from '../format.js';
import { pageHeader, stat } from '../ui/widgets.js';
import { loadInto } from '../ui/boundary.js';
import { homeCounts } from '../simple.js';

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
      return [
        h(
          'div',
          { class: 'tiles' },
          orgAdmin ? stat({ label: t('simple.home.waiting'), value: formatNumber(c.waiting), href: '#/joins' }) : null,
          stat({ label: t('simple.home.people'), value: formatNumber(c.people), href: '#/devices' }),
          stat({ label: t('simple.home.invites'), value: formatNumber(c.invites), href: '#/invite' }),
        ),
        groupWaiting ? h('p', {}, h('a', { href: '#/requests', text: t('simple.home.groupRequests', { n: groupWaiting }) })) : null,
      ];
    },
  });
  return null;
}
