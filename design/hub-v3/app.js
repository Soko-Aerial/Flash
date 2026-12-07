/* Flash Hub v3 — "Front Page" mock. Plain browser JS, no build step, opens from file://.
   Design record: docs/ui/hub-v3-redesign.md. Copy comes from FlashHubCopy.kt (ui/chat/.../hub/FlashHubCopy.kt);
   every organisation, person and group below is fictional sample data. */
(function () {
  'use strict';

  // ---------- FlashHubCopy.kt (verbatim) ----------
  const COPY = {
    SEARCH_HINT: 'Search the organisation',
    NEVER_SYNCED_TITLE: 'Connect to the company network once to load your colleagues',
    NEVER_SYNCED_BODY: 'Once your colleagues are loaded they stay available here without a connection.',
    RETRY: 'Retry', REFRESHING: 'Updating…', STATUS_REFRESH: 'Refresh now',
    REVOKED_TITLE: 'Your organisation removed this device',
    REVOKED_BODY: 'Organisation news, people and groups are no longer available. Chats with people you paired with directly are not affected.',
    SIGN_OUT_ORG: 'Sign out of organisation',
    ROUTE_NOT_ENROLLED: 'This device is not part of an organisation.',
    STRIP_LEASE_EXPIRED: 'Reconnect to the company network to keep colleague trust up to date',
    STRIP_WHY: 'Why?',
    WHY_TITLE: 'Colleague trust',
    WHY_BODY: 'Flash checks colleagues against a list your company server signs. The list stays valid for a limited time. Connect to the company network to renew it; until then colleagues you are not paired with cannot start a chat.',
    ANN_HONESTY: "Announcements are stored as plain text on your company's server. Administrators can read them.",
    ANN_SCOPE_COMPANY: 'Whole company', ANN_PINNED: 'Pinned', ANN_EDITED: 'edited',
    ANN_EMPTY_HEADLINE: 'No announcements yet',
    ANN_EMPTY_MEMBER: 'Updates from your administrators and department heads will appear here.',
    ANN_EMPTY_POSTER: 'Be the first to share an update with your colleagues.',
    ANN_COMPOSE_TITLE: 'Share an update',
    ANN_SECTION_PINNED: 'Pinned', ANN_SECTION_LATEST: 'Latest',
    OVERVIEW_CONNECTED: 'Connected', OVERVIEW_OFFLINE: 'Offline', WORKSPACE_REMOVED: 'Access removed',
    STATUS_TITLE: 'Hub status', STATUS_SERVER: 'Company server', STATUS_DIRECTORY: 'Colleague list',
    STATUS_TRUST: 'Offline trust', STATUS_CLOCK: 'Device clock', STATUS_CLOCK_OK: 'Looks right',
    STATUS_NEVER_SYNCED: 'Not loaded yet', STATUS_LEASE_ENDED: 'Ended. Connect to renew',
    PEOPLE_FILTER_ALL: 'All', PEOPLE_FILTER_MINE: 'My department', PEOPLE_YOU: 'You', PEOPLE_PAIRED: 'Paired',
    ROLE_ADMIN: 'Admin', ROLE_HEAD: 'Head',
    REACH_LAN: 'On your Wi-Fi now', REACH_HUB: 'Reachable through the company server', REACH_OFFLINE: 'Offline', REACH_UNKNOWN: 'Availability unknown',
    PERSON_MESSAGE: 'Message', PERSON_CALL: 'Call', PERSON_PAIR: 'Pair with this colleague',
    PERSON_HONESTY: "Colleagues are verified by your company's server. Pair with someone when you need to be sure it is really them.",
    PERSON_UNPAIRED_FOOTER: 'Not paired with you. When "Messages through the hub" is on in Settings → Enterprise & Organization, messages can go through the company server and be read there; turn it off to keep messages private and direct.',
    DEPT_YOURS: 'Your department', GROUPS_YOURS: 'Yours', GROUPS_OTHER: 'Other', GROUPS_OPEN: 'Open',
    SEGMENT_PEOPLE: 'People', SEGMENT_DEPARTMENTS: 'Departments', SEGMENT_GROUPS: 'Groups', NEWS_TITLE: 'News',
    OVERVIEW_ROLE_MEMBER: 'Member', OVERVIEW_ROLE_ADMIN: 'Administrator',
  };

  // ---------- Fictional sample organisation ----------
  const ORG = 'Saltmarsh Engineering';
  const TODAY = 'Friday 5 December';
  const PEOPLE = [
    { id: 'p1', name: 'Priya Raman', dept: 'Engineering', role: 'HEAD', online: true, reach: 'LAN', paired: true },
    { id: 'p2', name: 'Kofi Mensah', dept: 'Engineering', role: 'PERSON', online: true, reach: 'HUB', paired: false },
    { id: 'p3', name: 'Elin Strand', dept: 'Engineering', role: 'PERSON', online: null, reach: 'UNKNOWN', paired: false },
    { id: 'p4', name: 'Yusuf Demir', dept: 'Engineering', role: 'PERSON', online: true, reach: 'LAN', paired: true },
    { id: 'p5', name: 'Mateo Ruiz', dept: 'Engineering', role: 'PERSON', online: false, reach: 'OFFLINE', paired: false },
    { id: 'p6', name: 'Rafael Costa', dept: 'Engineering', role: 'PERSON', online: null, reach: 'UNKNOWN', paired: false },
    { id: 'me', name: 'Hana Sato', dept: 'Engineering', role: 'PERSON', online: true, reach: 'LAN', paired: false, self: true },
    { id: 'p7', name: 'Noor Haddad', dept: 'Field Operations', role: 'HEAD', online: true, reach: 'HUB', paired: false },
    { id: 'p8', name: 'Tomasz Wierzbicki', dept: 'Field Operations', role: 'PERSON', online: false, reach: 'OFFLINE', paired: false },
    { id: 'p9', name: 'Abena Owusu', dept: 'Design', role: 'HEAD', online: null, reach: 'UNKNOWN', paired: false },
    { id: 'p10', name: 'Lena Vogt', dept: 'Design', role: 'PERSON', online: true, reach: 'HUB', paired: false },
    { id: 'p11', name: 'Owen Price', dept: 'Finance', role: 'ADMIN', online: true, reach: 'HUB', paired: true },
    { id: 'p12', name: 'Sofia Lindqvist', dept: 'Finance', role: 'PERSON', online: false, reach: 'OFFLINE', paired: false },
    { id: 'p13', name: 'Ines Duarte', dept: 'People & Culture', role: 'HEAD', online: null, reach: 'UNKNOWN', paired: false },
  ];
  const DEPTS = [
    { name: 'Engineering', members: 12, groups: 3, heads: ['Priya Raman'], mine: true },
    { name: 'Field Operations', members: 11, groups: 2, heads: ['Noor Haddad'] },
    { name: 'Design', members: 7, groups: 1, heads: ['Abena Owusu'] },
    { name: 'Finance', members: 6, groups: 1, heads: [] },
    { name: 'People & Culture', members: 6, groups: 0, heads: ['Ines Duarte'] },
    { name: 'Security Office', members: 3, groups: 0, heads: [], hidden: true },
  ];
  const NEWS = [
    { id: 'n1', pinned: true, scope: 'org', title: 'The workshop closes early on Friday 19 December',
      author: 'Owen Price', role: 'Admin', age: '1 hour ago', unread: true,
      body: ['The workshop and the loading bay close at 14:00 on Friday 19 December for the year-end stock count.',
        'Please return borrowed tools to the cage by Thursday evening and move any deliveries to the following Monday. Field crews on call keep their usual rota.',
        'Questions about the count go to Finance; questions about the rota go to your department head.'] },
    { id: 'n2', scope: 'dept', dept: 'Engineering', title: 'Test rig B is back in service',
      author: 'Priya Raman', role: 'Department head', age: '3 hours ago', unread: true,
      body: ['The pressure sensor on rig B has been replaced and calibrated. Bookings are open again from Monday.', 'Log every run in the rig book, as before.'] },
    { id: 'n3', scope: 'org', title: 'New badge readers at the north entrance',
      author: 'Owen Price', role: 'Admin', age: 'yesterday', unread: false,
      body: ['The north entrance now has the new badge readers. Old badges keep working until the end of January.'] },
    { id: 'n4', scope: 'org', title: 'The holiday rota is up', edited: true,
      author: 'Owen Price', role: 'Admin', age: '2 days ago', unread: false,
      body: ['The holiday rota for the last two weeks of December is on the board by the kitchen.'] },
    { id: 'n5', scope: 'dept', dept: 'Engineering', title: 'Pairing the new field tablets',
      author: 'Priya Raman', role: 'Department head', age: '4 days ago', unread: false,
      body: ['Pair each new tablet with your own phone before you take it on site.'] },
  ];
  const GROUPS = [
    { id: 'g1', name: 'Engineering all-hands', dept: 'Engineering', members: 12, online: 5, mine: true },
    { id: 'g2', name: 'Rig B maintenance', dept: 'Engineering', members: 6, online: 2, mine: true },
    { id: 'g3', name: 'Friday lunch', dept: 'Whole company', members: 23, online: null, mine: true },
    { id: 'g4', name: 'Field crews', dept: 'Field Operations', members: 11, online: 4, approval: true },
    { id: 'g5', name: 'Design reviews', dept: 'Design', members: 7, online: null, pending: true },
  ];

  // ---------- helpers ----------
  const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  function ktHash(s) { let h = 0; for (let i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0; return h; }
  const avIdx = (seed) => Math.abs(ktHash(seed)) % 5;
  const initials = (n) => n.split(/\s+/).filter((w) => /^[A-Za-z]/.test(w)).slice(0, 2).map((w) => w[0]).join('').toUpperCase();
  function ic(name, size = 24, extra = '') {
    const d = (window.FLASH_ICONS[name] || []).map((p) => `<path d="${p}"/>`).join('');
    return `<svg class="ico" width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" ${extra}>${d}</svg>`;
  }
  const chev = (s = 16) => ic('back', s, 'style="transform:rotate(180deg)"');
  function av(name, size, dot) {
    const fs = Math.round(size * 0.36);
    return `<span class="av av${avIdx(name)}" style="width:${size}px;height:${size}px;font-size:${fs}px" aria-hidden="true">${esc(initials(name))}${dot ? `<span class="dot ${dot}"></span>` : ''}</span>`;
  }

  // ---------- state ----------
  const S = {
    st: 'fresh', theme: 'light', role: 'member', motion: 'full', chrome: 'full',
    p: { view: 'home', overlay: null, id: null, filter: 'all' },
    d: { view: 'home', detail: { type: 'news', id: 'n1' }, filter: 'all' },
    read: new Set(), animate: true,
  };
  const STATES = [
    ['fresh', 'Fresh'], ['updating', 'Updating'], ['offline', 'Offline · cached'], ['trust', 'Trust needs renewal'],
    ['never', 'Never synced'], ['nonews', 'No announcements'], ['removed', 'Removed'], ['unenrolled', 'Not enrolled'],
  ];

  const news = () => (S.st === 'nonews' ? [] : NEWS);
  const isUnread = (n) => n.unread && !S.read.has(n.id);
  const unreadCount = () => (['never', 'removed'].includes(S.st) ? 0 : news().filter(isUnread).length);
  const offlineish = () => S.st === 'offline' || S.st === 'trust';
  function presence(p) {
    if (p.self) return null;
    let on = p.online;
    if (offlineish()) on = p.reach === 'LAN' ? true : null; // no hub presence while the hub is unreachable
    return on === true ? 'on' : on === false ? 'off' : null; // withheld/unknown: NO dot (D2)
  }

  // ---------- the Line + status ----------
  function lineModel() {
    switch (S.st) {
      case 'updating': return { cls: 'busy', head: COPY.REFRESHING, tail: '', spoken: 'Connected to the company hub. Updating.' };
      case 'offline': return { cls: 'offline', head: COPY.OVERVIEW_OFFLINE, tail: 'showing information from 3 hours ago', retry: true };
      case 'trust': return { cls: 'attn', head: COPY.OVERVIEW_OFFLINE, tail: 'showing information from 31 days ago', attn: true, retry: true };
      case 'never': return { cls: 'never', head: COPY.STATUS_NEVER_SYNCED, tail: '' };
      case 'removed': return { cls: 'cut', head: COPY.WORKSPACE_REMOVED, tail: '' };
      default: return { cls: '', head: COPY.OVERVIEW_CONNECTED, tail: 'updated 2 minutes ago' };
    }
  }
  const WASH = `<svg class="mast-wash" viewBox="0 0 420 230" preserveAspectRatio="xMaxYMin slice" aria-hidden="true"><g fill="none" stroke="currentColor" stroke-width="1.2" opacity=".24"><path d="M150,-20 C200,60 300,104 440,112"/><path d="M80,-20 C150,96 300,160 440,170"/><path d="M262,-20 C290,22 350,46 440,48"/></g></svg>`;

  function masthead(host) {
    const L = lineModel();
    const roleLine = S.role === 'admin' ? COPY.OVERVIEW_ROLE_ADMIN : `${COPY.OVERVIEW_ROLE_MEMBER} · Engineering`;
    const spoken = `${L.head}${L.tail ? ', ' + L.tail : ''}. Open hub status`;
    return `<header class="mast ${S.st === 'removed' ? 'removed' : ''}">
      ${S.st === 'removed' ? '' : WASH}
      <div class="mast-top"><span class="ty-eyebrow">${TODAY}</span></div>
      <h1 class="org ty-masthead">${ORG}</h1>
      <div class="role ty-cap">${S.st === 'removed' ? '' : roleLine}</div>
      <div class="line-wrap">
        <div class="line ${L.cls}" aria-hidden="true"><span class="node me"></span><span class="wire"></span><span class="node hub"></span></div>
        <div class="status">
          <button class="stx press ${L.attn ? 'attn' : ''}" data-act="status" data-host="${host}" aria-label="${esc(spoken)}">
            <span class="ty-meta"><span class="ty-meta-em">${esc(L.head)}</span>${L.tail ? ' · ' + esc(L.tail) : ''}</span>
          </button>
          ${S.st === 'removed' || S.st === 'never' ? '' : L.retry
            ? `<button class="lnk" data-act="retry">${COPY.RETRY}</button>`
            : `<button class="ib" data-act="retry" aria-label="${S.st === 'updating' ? COPY.REFRESHING : COPY.STATUS_REFRESH}" ${S.st === 'updating' ? 'disabled' : ''} style="color:var(--text-2)">${ic('retry', 20)}</button>`}
        </div>
        ${L.attn ? `<div class="note ty-cap">${COPY.STRIP_LEASE_EXPIRED}. <button class="lnk" data-act="why" data-host="${host}">${COPY.STRIP_WHY}</button></div>` : ''}
      </div>
      ${['never', 'removed'].includes(S.st) ? '' : `<button class="search" data-act="noop" aria-label="${COPY.SEARCH_HINT}">${ic('search', 20)}<span class="ty-body">${COPY.SEARCH_HINT}</span></button>`}
    </header>`;
  }

  // ---------- front page sections ----------
  let step = 0;
  const rise = () => (S.animate && S.motion === 'full' ? `in" style="animation-delay:${Math.min(step++, 6) * 24}ms` : '');

  function newsSection(host) {
    const all = news();
    const admin = S.role === 'admin';
    const head = `<div class="sec-head"><span class="ty-eyebrow">${COPY.NEWS_TITLE}</span>${all.length ? `<button class="lnk" data-act="view" data-v="news" data-host="${host}">All news · <span class="num">12</span> ${chev(16)}</button>` : ''}</div>`;
    if (!all.length) {
      return `<section class="sec ${rise()}">${head}
        <div class="quiet-empty"><div class="ty-body-em">${COPY.ANN_EMPTY_HEADLINE}</div><div class="ty-cap">${admin ? COPY.ANN_EMPTY_POSTER : COPY.ANN_EMPTY_MEMBER}</div>
        ${admin ? `<button class="lnk" style="margin-top:6px" data-act="noop">${ic('edit', 18)}&nbsp;${COPY.ANN_COMPOSE_TITLE}</button>` : ''}</div></section>`;
    }
    const lead = all.find((n) => n.pinned) || all[0];
    const rest = all.filter((n) => n !== lead).slice(0, 1);
    const kicker = `${lead.pinned ? ic('pin', 14) + COPY.ANN_PINNED + ' · ' : ''}${lead.scope === 'org' ? COPY.ANN_SCOPE_COMPANY : lead.dept}`;
    return `<section class="sec ${rise()}">${head}
      <button class="lead press" data-act="news" data-id="${lead.id}" data-host="${host}">
        <div class="kicker ty-eyebrow">${kicker}</div>
        <h3 class="ty-display">${esc(lead.title)}</h3>
        <p class="ty-body">${esc(lead.body.join(' '))}</p>
        <div class="byline">${av(lead.author, 24)}<span class="ty-meta"><b>${esc(lead.author)}</b> · ${esc(lead.role)} · ${esc(lead.age)}</span>
          ${isUnread(lead) ? `<span class="unread-dot" style="margin-left:auto" aria-label="Unread"></span>` : ''}</div>
      </button>
      ${rest.map((n) => newsRow(n, host)).join('')}
      ${admin ? `<button class="lnk" data-act="noop">${ic('edit', 18)}&nbsp;${COPY.ANN_COMPOSE_TITLE}</button>` : ''}
    </section>`;
  }
  function newsRow(n, host, withExcerpt) {
    const u = isUnread(n);
    return `<button class="row press ${u ? '' : 'read'}" data-act="news" data-id="${n.id}" data-host="${host}" aria-label="${esc(n.title)}${u ? ', unread' : ''}">
      <span class="rail-dot">${u ? '<span class="unread-dot"></span>' : n.pinned ? `<span style="color:var(--text-3);margin-top:-4px">${ic('pin', 14)}</span>` : ''}</span>
      <span style="flex:1"><span class="t ty-body-em">${esc(n.title)}</span>
        ${withExcerpt ? `<span class="ty-cap muted" style="display:block;margin-top:2px">${esc(n.body[0])}</span>` : ''}
        <span class="m ty-meta" style="display:block">${esc(n.author)} · ${n.scope === 'org' ? COPY.ANN_SCOPE_COMPANY : esc(n.dept)} · ${esc(n.age)}${n.edited ? ' · ' + COPY.ANN_EDITED : ''}</span></span>
    </button>`;
  }
  function facesSection(host) {
    const mine = PEOPLE.filter((p) => p.dept === 'Engineering' && !p.self);
    return `<section class="sec ${rise()}"><div class="sec-head"><span class="ty-eyebrow">Engineering</span>
      <button class="lnk" data-act="view" data-v="people" data-host="${host}">Everyone · <span class="num">42</span> ${chev(16)}</button></div>
      <div class="faces" role="list">
        ${mine.map((p) => `<button class="face press" role="listitem" data-act="person" data-id="${p.id}" data-host="${host}" aria-label="${esc(p.name)}${p.role === 'HEAD' ? ', head of Engineering' : ''}">
          ${av(p.name, 56, presence(p))}<span class="n ty-meta">${esc(p.name.split(' ')[0])}</span>${p.role === 'HEAD' ? `<span class="r tag">${COPY.ROLE_HEAD}</span>` : ''}</button>`).join('')}
        <button class="face all press" data-act="view" data-v="people" data-host="${host}" aria-label="All 12 in Engineering">
          <span class="av" style="width:56px;height:56px">${chev(20)}</span><span class="n ty-meta">All 12</span></button>
      </div></section>`;
  }
  function groupRow(g, host) {
    const meta = `${g.members} members${g.online != null && !offlineish() ? ` · ${g.online} online` : ''}`;
    const act = g.mine ? '' : g.pending ? `<span class="act pending">Pending</span>` : `<span class="act">${g.approval ? 'Request' : 'Join'}</span>`;
    return `<button class="grp press" data-act="noop"><span class="tile av${avIdx(g.name)}">${ic('group', 22)}</span>
      <span class="g"><span class="ty-body-em" style="display:block">${esc(g.name)}</span><span class="m ty-meta" style="display:block">${esc(meta)}</span></span>${act}</button>`;
  }
  function groupsSection(host) {
    return `<section class="sec ${rise()}"><div class="sec-head"><span class="ty-eyebrow">Your groups</span>
      <button class="lnk" data-act="view" data-v="groups" data-host="${host}">All groups · <span class="num">7</span> ${chev(16)}</button></div>
      ${GROUPS.filter((g) => g.mine).map((g) => groupRow(g, host)).join('')}</section>`;
  }
  const foot = () => `<div class="foot ty-meta">${ic('encryption', 16)}<span>${COPY.ANN_HONESTY}</span></div>`;

  function frontPage(host) {
    step = 0;
    let body;
    if (S.st === 'never') {
      body = `<div class="statement ${rise()}"><h3 class="ty-h1">${COPY.NEVER_SYNCED_TITLE}</h3><p class="ty-body">${COPY.NEVER_SYNCED_BODY}</p>
        <button class="btn primary" data-act="retry">${ic('retry', 20)}${COPY.RETRY}</button></div>`;
    } else if (S.st === 'removed') {
      body = `<div class="statement ${rise()}"><h3 class="ty-h1">${COPY.REVOKED_TITLE}</h3><p class="ty-body">${COPY.REVOKED_BODY}</p>
        <button class="btn secondary" data-act="noop">${COPY.SIGN_OUT_ORG}</button></div>`;
    } else {
      body = newsSection(host) + facesSection(host) + groupsSection(host) + (news().length ? foot() : '');
    }
    return `<div class="fp">${masthead(host)}${body}</div>`;
  }

  // ---------- pushed lists ----------
  function topbar(title, host, extra = '') {
    return `<div class="topbar"><button class="ib" data-act="back" data-host="${host}" aria-label="Back">${ic('back', 22)}</button>
      <h2 class="ttl ty-h2" style="margin:0">${title}</h2>${extra}</div>`;
  }
  function peopleList(host) {
    const f = S[host].filter;
    const depts = ['all', 'mine', 'Field Operations', 'Design', 'Finance', 'People & Culture'];
    const label = (d) => (d === 'all' ? COPY.PEOPLE_FILTER_ALL : d === 'mine' ? COPY.PEOPLE_FILTER_MINE : d);
    let list = PEOPLE.slice();
    if (f === 'mine') list = list.filter((p) => p.dept === 'Engineering');
    else if (f !== 'all') list = list.filter((p) => p.dept === f);
    list.sort((a, b) => a.name.localeCompare(b.name));
    let last = '', out = '';
    for (const p of list) {
      const L = p.name[0];
      if (L !== last) { out += `<div class="letter ty-eyebrow">${L}</div>`; last = L; }
      const tags = [p.self && COPY.PEOPLE_YOU, p.role === 'HEAD' && COPY.ROLE_HEAD, p.role === 'ADMIN' && COPY.ROLE_ADMIN].filter(Boolean);
      out += `<button class="prow press" data-act="person" data-id="${p.id}" data-host="${host}">${av(p.name, 44, presence(p))}
        <span class="g"><span class="ty-body-em" style="display:block">${esc(p.name)}</span><span class="m ty-meta" style="display:block">${esc(p.dept)}</span></span>
        <span style="display:flex;flex-direction:column;align-items:flex-end;gap:2px">${tags.map((t) => `<span class="tag">${t}</span>`).join('')}${p.paired ? `<span class="tag n">${COPY.PEOPLE_PAIRED}</span>` : ''}</span></button>`;
    }
    return `<div class="push">${topbar(COPY.SEGMENT_PEOPLE + ` <span class="faint ty-cap num">42</span>`, host,
      `<button class="lnk" data-act="view" data-v="departments" data-host="${host}" style="padding:0 8px">${COPY.SEGMENT_DEPARTMENTS}</button>`)}
      <div style="padding:0 20px 8px"><div class="search" style="margin:0">${ic('search', 20)}<span class="ty-body">${COPY.SEARCH_HINT}</span></div></div>
      <div class="chips">${depts.map((d) => `<button class="chip ${f === d ? 'on' : ''}" data-act="filter" data-f="${esc(d)}" data-host="${host}">${esc(label(d))}</button>`).join('')}</div>
      ${out}</div>`;
  }
  function deptList(host) {
    const rows = DEPTS.filter((d) => !d.hidden || S.role === 'admin').map((d) => `<button class="prow press" data-act="filter" data-f="${d.mine ? 'mine' : esc(d.name)}" data-host="${host}" data-then="people">
      <span class="tile av${avIdx(d.name)}" style="width:44px;height:44px;border-radius:14px;display:grid;place-items:center;font-weight:600">${esc(initials(d.name))}</span>
      <span class="g"><span class="ty-body-em" style="display:block">${esc(d.name)}</span>
      <span class="m ty-meta" style="display:block">${d.members} colleagues${d.groups ? ` · ${d.groups} ${d.groups === 1 ? 'group' : 'groups'}` : ''}${d.heads.length ? ` · Head: ${esc(d.heads.join(', '))}` : ''}</span></span>
      ${d.mine ? `<span class="tag">${COPY.DEPT_YOURS}</span>` : d.hidden ? `<span class="tag n">Hidden</span>` : ''}</button>`).join('');
    return `<div class="push">${topbar(COPY.SEGMENT_DEPARTMENTS, host)}${rows}</div>`;
  }
  function groupList(host) {
    return `<div class="push">${topbar(COPY.SEGMENT_GROUPS, host)}
      <div class="letter ty-eyebrow">${COPY.GROUPS_YOURS}</div><div style="padding:0 20px">${GROUPS.filter((g) => g.mine).map((g) => groupRow(g, host)).join('')}</div>
      <div class="letter ty-eyebrow">${COPY.GROUPS_OTHER}</div><div style="padding:0 20px">${GROUPS.filter((g) => !g.mine).map((g) => groupRow(g, host)).join('')}</div></div>`;
  }
  function newsList(host) {
    const all = news();
    return `<div class="push">${topbar(COPY.NEWS_TITLE, host)}
      <div class="letter ty-eyebrow">${COPY.ANN_SECTION_PINNED}</div><div style="padding:0 20px">${all.filter((n) => n.pinned).map((n) => newsRow(n, host, true)).join('')}</div>
      <div class="letter ty-eyebrow">${COPY.ANN_SECTION_LATEST}</div><div style="padding:0 20px">${all.filter((n) => !n.pinned).map((n) => newsRow(n, host, true)).join('')}</div>
      ${foot()}</div>`;
  }
  function leftView(host) {
    const v = S[host].view;
    if (v === 'people') return peopleList(host);
    if (v === 'departments') return deptList(host);
    if (v === 'groups') return groupList(host);
    if (v === 'news') return newsList(host);
    return frontPage(host);
  }

  // ---------- reader / person / status ----------
  function readerBody(n) {
    const kicker = `${n.pinned ? ic('pin', 14) + COPY.ANN_PINNED + ' · ' : ''}${n.scope === 'org' ? COPY.ANN_SCOPE_COMPANY : n.dept}`;
    return `<div class="kicker ty-eyebrow">${kicker}</div>
      <h1 class="ty-masthead">${esc(n.title)}</h1>
      <div class="byline">${av(n.author, 32)}<span class="ty-cap"><b>${esc(n.author)}</b> · ${esc(n.role)} · ${esc(n.age)}${n.edited ? ' · ' + COPY.ANN_EDITED : ''}</span></div>
      <div class="body ty-reading">${n.body.map((p) => `<p>${esc(p)}</p>`).join('')}</div>
      <div class="honesty ty-meta">${ic('encryption', 16)}<span>${COPY.ANN_HONESTY}</span></div>`;
  }
  function personBody(p, big) {
    const reach = { LAN: ['wifi', COPY.REACH_LAN, ''], HUB: ['relay', COPY.REACH_HUB, 'hub'], OFFLINE: ['connection', COPY.REACH_OFFLINE, 'off'], UNKNOWN: ['connection', COPY.REACH_UNKNOWN, 'unk'] }[offlineish() && p.reach === 'HUB' ? 'UNKNOWN' : p.reach];
    const role = p.role === 'HEAD' ? `Head of ${p.dept}` : p.role === 'ADMIN' ? `Administrator · ${p.dept}` : p.dept;
    return `<div class="person">${av(p.name, big ? 96 : 72, presence(p))}
      <h1 class="ty-masthead" style="margin:16px 0 0">${esc(p.name)}</h1>
      <div class="ty-cap muted" style="margin-top:4px">${esc(role)}${p.paired ? ` · <span style="color:var(--link);font-weight:600">${COPY.PEOPLE_PAIRED}</span>` : ''}</div>
      <div class="reach ${reach[2]}" aria-label="Reachability: ${reach[1]}">${ic(reach[0], 20)}<span class="ty-body">${reach[1]}</span></div>
      <div class="acts"><button class="btn primary" style="flex:1;min-width:140px">${ic('chat', 20)}${COPY.PERSON_MESSAGE}</button>
        ${p.reach === 'LAN' ? `<button class="btn secondary" style="flex:0 0 auto">${ic('call', 20)}${COPY.PERSON_CALL}</button>` : ''}</div>
      ${p.paired ? '' : `<button class="btn quiet" style="margin-top:6px;margin-left:-12px">${ic('verified', 20)}${COPY.PERSON_PAIR}</button>`}
      <div class="fine ty-meta">${ic('encryption', 16)}<span>${p.paired ? COPY.PERSON_HONESTY : COPY.PERSON_UNPAIRED_FOOTER}</span></div></div>`;
  }
  function statusBody() {
    const never = S.st === 'never', off = offlineish();
    const rows = [
      [COPY.STATUS_SERVER, S.st === 'removed' ? COPY.WORKSPACE_REMOVED : off || never ? COPY.OVERVIEW_OFFLINE : COPY.OVERVIEW_CONNECTED],
      [COPY.STATUS_DIRECTORY, never ? COPY.STATUS_NEVER_SYNCED : off ? 'Could not update. Showing information from ' + (S.st === 'trust' ? '31 days ago' : '3 hours ago') : 'Updated 2 minutes ago'],
      [COPY.STATUS_TRUST, never ? 'Not started yet' : S.st === 'trust' ? COPY.STATUS_LEASE_ENDED : '28 days left'],
      [COPY.STATUS_CLOCK, COPY.STATUS_CLOCK_OK],
    ];
    return `<h2 class="ty-h1" style="margin:0 0 8px">${COPY.STATUS_TITLE}</h2>
      ${rows.map(([k, v]) => `<div class="srow"><span class="k ty-cap">${k}</span><span class="v ty-cap">${esc(v)}</span></div>`).join('')}
      <button class="btn primary" data-act="retry" style="margin-top:18px;width:100%">${ic('retry', 20)}${COPY.STATUS_REFRESH}</button>`;
  }
  const whyBody = () => `<h2 class="ty-h1" style="margin:0 0 8px">${COPY.WHY_TITLE}</h2><p class="ty-body muted" style="margin:0">${COPY.WHY_BODY}</p>`;

  // ---------- shells ----------
  function bottomNav(enrolled) {
    const items = enrolled
      ? [['chat', 'Chats', 3], ['hub', 'Hub', unreadCount(), true], ['nearby', 'Nearby'], ['settings', 'Settings']]
      : [['chat', 'Chats', 3, true], ['transfer', 'Transfers'], ['nearby', 'Nearby'], ['settings', 'Settings']];
    return `<nav class="nav" aria-label="Main">${items.map(([i, l, b, on]) => `<button class="nav-cell ${on ? 'on' : ''}" aria-label="${l} tab${b ? ', ' + b + ' unread' : ''}">
      ${ic(i, 24)}<span class="lbl">${l}</span>${b ? `<span class="badge num">${b}</span>` : ''}</button>`).join('')}</nav>`;
  }
  function rail(enrolled) {
    const items = enrolled
      ? [['chat', 'Chats', 3], ['hub', 'Hub', unreadCount(), true], ['nearby', 'Nearby'], ['settings', 'Settings']]
      : [['chat', 'Chats', 3, true], ['transfer', 'Transfers'], ['nearby', 'Nearby'], ['settings', 'Settings']];
    return `<aside class="rail"><div class="medal">${ic('bolt', 22)}</div><div class="rail-tabs">${items.map(([i, l, b, on]) =>
      `<button class="rail-tab ${on ? 'on' : ''}" aria-label="${l}"><span class="w">${ic(i, 24)}${b ? `<span class="badge num">${b}</span>` : ''}</span></button>`).join('')}</div>
      <span class="rail-me av${avIdx('Hana Sato')}">H</span></aside>`;
  }

  function phone() {
    const t = S.theme;
    const enrolled = S.st !== 'unenrolled';
    let content;
    if (!enrolled) {
      content = `<div class="scroll">${topbar('Hub', 'p')}<div class="statement"><h3 class="ty-h1">${COPY.ROUTE_NOT_ENROLLED}</h3>
        <p class="ty-body">Shown only when an organisation link opens on a device that is not enrolled. The Hub tab itself is not in the navigation; Transfers takes its place.</p></div></div>`;
    } else if (S.p.overlay === 'reader') {
      const n = NEWS.find((x) => x.id === S.p.id);
      content = `<div class="scroll push">${topbar(COPY.NEWS_TITLE, 'p', S.role === 'admin' ? `<button class="ib" aria-label="More">${ic('more', 22)}</button>` : '')}<div class="reader">${readerBody(n)}</div><div class="navspace"></div></div>`;
    } else {
      content = `<div class="scroll" data-scroll="p">${leftView('p')}<div class="navspace"></div></div>`;
    }
    let sheet = '';
    if (enrolled && ['person', 'status', 'why'].includes(S.p.overlay)) {
      const inner = S.p.overlay === 'person' ? personBody(PEOPLE.find((x) => x.id === S.p.id)) : S.p.overlay === 'status' ? statusBody() : whyBody();
      sheet = `<div class="scrim" data-act="close" data-host="p"></div><div class="sheet" role="dialog"><div class="grab"></div>${inner}</div>`;
    }
    return `<div class="phone"><div class="screen t-${t} ${S.motion === 'reduced' ? 'reduce' : ''} ${S.chrome === 'minimal' ? 'chrome-minimal' : ''}">
      <div class="sbar"><span>9:41</span><span>5G<i></i></span></div>${content}${bottomNav(enrolled)}${sheet}</div></div>`;
  }

  function desk() {
    const t = S.theme;
    const enrolled = S.st !== 'unenrolled';
    let left, right;
    if (!enrolled) {
      left = `<div class="scroll">${topbar('Hub', 'd')}<div class="statement"><h3 class="ty-h1">${COPY.ROUTE_NOT_ENROLLED}</h3></div></div>`;
      right = `<div class="placeholder ty-cap">Conversation pane</div>`;
    } else {
      left = `<div class="scroll">${leftView('d')}<div style="height:24px"></div></div>`;
      const dt = S.d.detail;
      let inner = '';
      if (S.st === 'never' || S.st === 'removed') inner = '';
      else if (dt && dt.type === 'news' && news().length) inner = readerBody(NEWS.find((x) => x.id === dt.id));
      else if (dt && dt.type === 'person') inner = personBody(PEOPLE.find((x) => x.id === dt.id), true);
      else if (dt && dt.type === 'status') inner = statusBody();
      else if (dt && dt.type === 'why') inner = whyBody();
      else inner = personBody(PEOPLE[0], true);
      right = inner
        ? `<div class="detail-bar">${S.role === 'admin' && dt && dt.type === 'news' ? `<button class="ib" aria-label="More">${ic('more', 22)}</button>` : ''}<button class="ib" data-act="close" data-host="d" aria-label="Close">${ic('close', 22)}</button></div>
           <div class="scroll"><div class="detail-in reader" style="padding-top:8px">${inner}</div></div>`
        : `<div class="placeholder ty-cap">Conversation pane — chats you open from the Hub appear here</div>`;
    }
    return `<div class="desk t-${t} ${S.motion === 'reduced' ? 'reduce' : ''} ${S.chrome === 'minimal' ? 'chrome-minimal' : ''}">
      <div class="titlebar"><span>Flash</span><span class="w"><b>&#x2013;</b><b>&#x25A1;</b><b>&#x2715;</b></span></div>
      <div class="desk-body">${rail(enrolled)}<section class="pane-hub">${left}</section><section class="pane-detail">${right}</section></div></div>`;
  }

  // ---------- alternatives (static, smaller) ----------
  function altChannel() {
    return `<div class="phone mini"><div class="screen t-${S.theme}" style="height:820px">
      <div class="sbar" style="background:var(--surface)"><span>9:41</span><span>5G<i></i></span></div>
      <div class="ch-head">${av(ORG, 40)}<div style="flex:1"><div class="ty-h3">${ORG}</div><div class="ty-meta muted">42 colleagues · Connected</div></div>
        <button class="ib">${ic('group', 22)}</button><button class="ib">${ic('search', 22)}</button></div>
      <div class="ch-pin">${ic('pin', 18)}<div class="ty-meta"><b>Pinned</b><div class="muted">The workshop closes early on Friday 19 December</div></div></div>
      <div class="ch-wall"><div class="ch-day ty-meta">Today</div>
        ${NEWS.slice(0, 3).map((n) => `<div class="ch-post"><div class="a ty-meta-em">${esc(n.author)} · ${n.scope === 'org' ? 'Whole company' : esc(n.dept)}</div>
          <div class="t ty-body-em">${esc(n.title)}</div><div class="b ty-cap">${esc(n.body[0])}</div><div class="m ty-meta">${esc(n.age)}</div></div>`).join('')}</div>
      <div class="ch-dock"><button class="btn secondary">${ic('group', 20)}People</button><button class="btn secondary">${ic('chat', 20)}Groups</button></div>
      ${bottomNav(true)}</div></div>`;
  }
  function altRoster() {
    const mine = PEOPLE.filter((p) => p.dept === 'Engineering').slice(0, 6);
    return `<div class="phone mini"><div class="screen t-${S.theme}" style="height:820px">
      <div class="sbar"><span>9:41</span><span>5G<i></i></span></div>
      <div style="padding:12px 20px 0"><div class="ty-meta faint">${ORG} · Connected</div><div class="ty-masthead" style="margin-top:2px">People</div>
      <div class="search">${ic('search', 20)}<span class="ty-body">Find a colleague</span></div></div>
      <div class="ro-ticker">${ic('announcement', 22)}<div class="g"><div class="t ty-cap-em">2 new announcements</div><div class="ty-meta muted">The workshop closes early on Friday…</div></div>${chev(18)}</div>
      <div class="chips" style="padding-top:14px"><span class="chip on">My department</span><span class="chip">All</span><span class="chip">Field Operations</span><span class="chip">Design</span></div>
      ${mine.map((p) => `<div class="prow">${av(p.name, 44, presence(p))}<span class="g"><span class="ty-body-em" style="display:block">${esc(p.name)}</span><span class="m ty-meta" style="display:block">${p.role === 'HEAD' ? 'Head · ' : ''}${esc(p.dept)}</span></span></div>`).join('')}
      ${bottomNav(true)}</div></div>`;
  }

  // ---------- Line legend ----------
  function legend() {
    const cases = [['', 'Connected · updated 2 minutes ago', 'Solid. Your device and the hub are linked.'],
      ['busy', 'Updating…', 'A light travels from the hub to you. Off with reduced motion.'],
      ['offline', 'Offline · showing information from 3 hours ago', 'Dotted. Everything still readable.'],
      ['attn', 'Offline · trust needs renewal', 'Amber (spark). Paired with a sentence and Why?'],
      ['never', 'Not loaded yet', 'Faint, open hub node: nothing to show yet.'],
      ['cut', 'Access removed', 'Broken in the middle. Never red: it is not an error you can fix.']];
    return cases.map(([c, label, help]) => `<div class="t-${S.theme} ${S.motion === 'reduced' ? 'reduce' : ''}"><div class="line ${c}"><span class="node me"></span><span class="wire"></span><span class="node hub"></span></div>
      <div class="ty-meta-em" style="margin-top:10px">${label}</div><div class="ty-meta">${help}</div></div>`).join('');
  }

  // ---------- controls ----------
  function pg(label, key, opts) {
    return `<div class="pg"><span class="pg-l">${label}</span>${opts.map(([v, l]) => `<button class="${S[key] === v ? 'on' : ''}" data-ctl="${key}" data-v="${v}">${l}</button>`).join('')}</div>`;
  }
  function controls() {
    return `<div class="rv-row">${pg('State', 'st', STATES)}</div>
      <div class="rv-row">${pg('Theme', 'theme', [['light', 'Light'], ['dark', 'Dark']])}${pg('Role', 'role', [['member', 'Member'], ['admin', 'Admin']])}
      ${pg('Motion', 'motion', [['full', 'Full'], ['reduced', 'Reduced']])}${pg('Chrome', 'chrome', [['full', 'Full'], ['minimal', 'Minimal']])}</div>`;
  }

  function render() {
    document.getElementById('controls').innerHTML = controls();
    document.getElementById('stage').innerHTML = `<div>${phone()}<div class="cap">Android · bottom navigation (UI-046)</div></div><div>${desk()}<div class="cap">Windows desktop · rail, Hub pane, detail pane</div></div>`;
    document.getElementById('legend').innerHTML = legend();
    document.getElementById('altA').innerHTML = altChannel();
    document.getElementById('altB').innerHTML = altRoster();
    S.animate = false;
  }

  let retryTimer = null;
  document.addEventListener('click', (e) => {
    const ctl = e.target.closest('[data-ctl]');
    if (ctl) {
      S[ctl.dataset.ctl] = ctl.dataset.v;
      if (ctl.dataset.ctl === 'st') { S.p = { view: 'home', overlay: null, id: null, filter: 'all' }; S.d.view = 'home'; S.d.detail = { type: S.st === 'nonews' ? 'person' : 'news', id: S.st === 'nonews' ? 'p1' : 'n1' }; S.read.clear(); S.animate = true; }
      render(); return;
    }
    const a = e.target.closest('[data-act]');
    if (!a) return;
    const host = a.dataset.host;
    switch (a.dataset.act) {
      case 'news':
        S.read.add(a.dataset.id);
        if (host === 'p') { S.p.overlay = 'reader'; S.p.id = a.dataset.id; } else S.d.detail = { type: 'news', id: a.dataset.id };
        break;
      case 'person':
        if (host === 'p') { S.p.overlay = 'person'; S.p.id = a.dataset.id; } else S.d.detail = { type: 'person', id: a.dataset.id };
        break;
      case 'status': case 'why':
        if (host === 'p') S.p.overlay = a.dataset.act; else S.d.detail = { type: a.dataset.act };
        break;
      case 'view': S[host].view = a.dataset.v; break;
      case 'filter': S[host].filter = a.dataset.f; if (a.dataset.then) S[host].view = a.dataset.then; break;
      case 'back':
        if (host === 'p' && S.p.overlay === 'reader') S.p.overlay = null;
        else S[host].view = S[host].view === 'departments' ? 'people' : 'home';
        break;
      case 'close': if (host === 'p') S.p.overlay = null; else S.d.detail = null; break;
      case 'retry':
        if (['fresh', 'offline', 'trust', 'never'].includes(S.st)) {
          S.st = 'updating'; S.p.overlay = null; clearTimeout(retryTimer);
          retryTimer = setTimeout(() => { S.st = 'fresh'; render(); }, 1800);
        }
        break;
      default: return;
    }
    render();
  });

  window.addEventListener('DOMContentLoaded', () => {
    const q = new URLSearchParams(location.search);
    for (const k of ['st', 'theme', 'role', 'motion', 'chrome']) if (q.get(k)) S[k] = q.get(k);
    if (q.get('p')) { const [ov, id] = q.get('p').split(':'); if (['people', 'groups', 'news', 'departments'].includes(ov)) S.p.view = ov; else { S.p.overlay = ov; S.p.id = id; } }
    if (q.get('d')) { const [ty, id] = q.get('d').split(':'); if (['people', 'groups', 'news', 'departments'].includes(ty)) S.d.view = ty; else S.d.detail = { type: ty, id }; }
    if (S.st === 'nonews' && !q.get('d')) S.d.detail = { type: 'person', id: 'p1' };
    if (q.get('noanim')) S.animate = false;
    render();
  });
})();
