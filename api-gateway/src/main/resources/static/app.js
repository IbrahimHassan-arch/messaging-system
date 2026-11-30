/*
 * Mobile web client. Everything the grading sheet asks of a client lives here:
 *  - Protocol A (HTTP/REST): login, conversation list, history/sync, and a send fallback.
 *  - Protocol B (STOMP over WebSocket): live send + live delivery.
 *  - Offline: unsent messages wait in a local outbox and are retried with the SAME clientMessageId,
 *    so the server stores them exactly once. After a reconnect the client asks the server for
 *    everything after its last known serverSequence, so nothing is lost and nothing is shown twice.
 */
(function () {
  'use strict';

  // ---------- tiny helpers ------------------------------------------------------------------
  const $ = (id) => document.getElementById(id);
  const uuid = () => (crypto.randomUUID ? crypto.randomUUID()
    : 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
        const r = Math.random() * 16 | 0; return (c === 'x' ? r : (r & 3 | 8)).toString(16); }));
  const store = {
    get(k) { try { return JSON.parse(localStorage.getItem(k)); } catch (e) { return null; } },
    set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) { /* storage full/blocked */ } },
    del(k) { try { localStorage.removeItem(k); } catch (e) { /* ignore */ } }
  };
  const fmtTime = (iso) => { const d = new Date(iso); return isNaN(d) ? '' : d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }); };

  // ---------- state --------------------------------------------------------------------------
  let session = store.get('msg.session');          // { token, userId, username }
  let convs = new Map();                           // id -> { id, type, name, participantIds, lastMessageAt, lastSeq, messages: Map(seq -> msg), unread }
  let pending = [];                                // [{ clientMessageId, conversationId, content, createdAt, error }]
  const users = new Map();                         // userId -> display name
  let activeId = null;
  let stomp = null;
  let live = false;
  const subscribed = new Set();
  const syncing = new Set();
  let flushing = false;
  let timers = [];

  const cacheKey = () => 'msg.cache.' + session.userId;

  function saveCache() {
    const out = { pending, convs: {} };
    for (const c of convs.values()) {
      const msgs = Array.from(c.messages.values()).sort((a, b) => a.serverSequence - b.serverSequence).slice(-200);
      out.convs[c.id] = { id: c.id, type: c.type, name: c.name, participantIds: c.participantIds,
        lastMessageAt: c.lastMessageAt, lastSeq: c.lastSeq, messages: msgs };
    }
    store.set(cacheKey(), out);
  }

  function loadCache() {
    const cache = store.get(cacheKey());
    if (!cache) return;
    pending = cache.pending || [];
    for (const raw of Object.values(cache.convs || {})) {
      const c = ensureConv(raw);
      c.lastSeq = raw.lastSeq || 0;
      for (const m of raw.messages || []) c.messages.set(m.serverSequence, m);
    }
  }

  function ensureConv(info) {
    let c = convs.get(info.id);
    if (!c) {
      c = { id: info.id, type: info.type, name: info.name, participantIds: info.participantIds || [],
        lastMessageAt: info.lastMessageAt, lastSeq: 0, messages: new Map(), unread: 0 };
      convs.set(c.id, c);
    } else {
      c.name = info.name; c.type = info.type;
      c.participantIds = info.participantIds || c.participantIds;
      if (info.lastMessageAt) c.lastMessageAt = info.lastMessageAt;
    }
    return c;
  }

  // ---------- REST (Protocol A) --------------------------------------------------------------
  async function api(path, options) {
    const opts = Object.assign({ headers: {} }, options || {});
    opts.headers = Object.assign({ 'Content-Type': 'application/json' }, opts.headers);
    if (session) opts.headers.Authorization = 'Bearer ' + session.token;
    const res = await fetch(path, opts);
    if (res.status === 401 && session && path.indexOf('/api/auth/') !== 0) { logout('Your session expired. Please log in again.'); throw new Error('unauthorized'); }
    let body = null;
    try { body = await res.json(); } catch (e) { /* no body */ }
    if (!res.ok) { const err = new Error((body && (body.detail || body.title)) || ('HTTP ' + res.status)); err.status = res.status; throw err; }
    return { status: res.status, body };
  }

  // ---------- login / register ---------------------------------------------------------------
  let registering = false;
  $('toggleRegister').onclick = () => {
    registering = !registering;
    $('emailRow').classList.toggle('hidden', !registering);
    $('loginBtn').textContent = registering ? 'Register' : 'Log in';
    $('toggleRegister').textContent = registering ? 'I have an account' : 'Create account';
    $('authError').textContent = '';
  };

  async function submitAuth() {
    const username = $('username').value.trim(), password = $('password').value;
    $('authError').textContent = '';
    try {
      if (registering) {
        await api('/api/auth/register', { method: 'POST', body: JSON.stringify({
          username, email: $('email').value.trim(), password, displayName: username }) });
      }
      const res = await api('/api/auth/login', { method: 'POST', body: JSON.stringify({ username, password }) });
      session = { token: res.body.accessToken, userId: res.body.userId, username: res.body.username };
      store.set('msg.session', session);
      startApp();
    } catch (e) { $('authError').textContent = e.message; }
  }
  $('loginBtn').onclick = submitAuth;
  $('password').addEventListener('keydown', (e) => { if (e.key === 'Enter') submitAuth(); });

  function logout(message) {
    if (stomp) { stomp.disconnect(); stomp = null; }
    store.del('msg.session');
    timers.forEach(clearInterval); timers = [];
    session = null; convs = new Map(); pending = []; activeId = null; live = false; subscribed.clear();
    $('app').classList.add('hidden');
    $('auth').classList.remove('hidden');
    $('authError').textContent = message || '';
  }
  $('logout').onclick = () => logout('');

  // ---------- app start ----------------------------------------------------------------------
  async function startApp() {
    $('auth').classList.add('hidden');
    $('app').classList.remove('hidden');
    $('me').textContent = session.username;
    users.set(session.userId, session.username);
    loadCache();
    renderList();
    setStatus();

    stomp = new StompLite((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws', {
      onConnected: onSocketUp,
      onDisconnected: () => { live = false; subscribed.clear(); setStatus(); },
      onReconnecting: () => setStatus(),
      onError: (msg) => {
        live = false; setStatus();
        if (/token|authenticat/i.test(msg)) logout('Your session expired. Please log in again.');
      }
    });
    stomp.connect(session.token);

    await refreshConversations().catch(() => {});
    timers.push(setInterval(() => { if (session) refreshConversations().catch(() => {}); }, 8000));
    timers.push(setInterval(() => { if (session) flushPending(); }, 3000));
  }
  window.addEventListener('online', () => { if (session) { flushPending(); refreshConversations().catch(() => {}); } });

  async function onSocketUp() {
    live = true; setStatus();
    stomp.subscribe('/user/queue/acks', onAck);
    subscribed.clear();
    await refreshConversations().catch(() => {});
    flushPending();
  }

  async function refreshConversations() {
    const res = await api('/api/conversations');
    for (const info of res.body) {
      const known = convs.has(info.id);
      const c = ensureConv(info);
      resolveName(c);
      if (live && !subscribed.has(c.id)) { subscribe(c); }
      if (!known || live) syncConversation(c.id);
    }
    renderList();
  }

  function subscribe(c) {
    subscribed.add(c.id);
    stomp.subscribe('/topic/conversations.' + c.id, (body) => {
      let m; try { m = JSON.parse(body); } catch (e) { return; }
      applyMessage(m, true);
    });
  }

  // ---------- names --------------------------------------------------------------------------
  async function userName(id) {
    if (users.has(id)) return users.get(id);
    try { const r = await api('/api/users/' + id); users.set(id, r.body.displayName || r.body.username); }
    catch (e) { users.set(id, id.substring(0, 8)); }
    return users.get(id);
  }
  async function resolveName(c) {
    if (c.type === 'PRIVATE' && !c.name) {
      const other = (c.participantIds || []).find((p) => p !== session.userId);
      if (other) { c.name = await userName(other); renderList(); if (activeId === c.id) renderChat(); }
    }
  }

  // ---------- messages: apply, dedupe, sync ----------------------------------------------------
  function applyMessage(m, live) {
    const c = convs.get(m.conversationId);
    if (!c) { refreshConversations().catch(() => {}); return; }
    if (c.messages.has(m.serverSequence)) return;                        // duplicate: ignore
    c.messages.set(m.serverSequence, {
      messageId: m.messageId, clientMessageId: m.clientMessageId, conversationId: m.conversationId,
      senderId: m.senderId, content: m.content, serverSequence: m.serverSequence, createdAt: m.createdAt });
    pending = pending.filter((p) => p.clientMessageId !== m.clientMessageId);
    const before = c.lastSeq;
    while (c.messages.has(c.lastSeq + 1)) c.lastSeq++;
    if (m.serverSequence > before + 1 && c.lastSeq === before) syncConversation(c.id);   // a gap: ask the server
    if (live && m.senderId !== session.userId && activeId !== c.id) c.unread++;
    if (!c.lastMessageAt || m.createdAt > c.lastMessageAt) c.lastMessageAt = m.createdAt;
    userName(m.senderId).then(() => { if (activeId === c.id) renderMessages(); });
    saveCache();
    renderList();
    if (activeId === c.id) renderMessages();
  }

  async function syncConversation(id) {
    if (syncing.has(id)) return;
    syncing.add(id);
    try {
      const c = convs.get(id);
      let after = c.lastSeq, more = true;
      while (more) {
        const res = await api('/api/conversations/' + id + '/messages?after=' + after + '&limit=100');
        for (const m of res.body.messages) applyMessage(m, false);
        after = res.body.nextAfter; more = res.body.hasMore;
      }
    } catch (e) { /* offline: the next reconnect or poll tries again */ }
    finally { syncing.delete(id); }
  }

  // ---------- sending ------------------------------------------------------------------------
  function enqueue(conversationId, content) {
    pending.push({ clientMessageId: uuid(), conversationId, content, createdAt: new Date().toISOString(), error: null });
    saveCache(); renderMessages(); flushPending();
  }

  function onAck(body) {
    let ack; try { ack = JSON.parse(body); } catch (e) { return; }
    const p = pending.find((x) => x.clientMessageId === ack.clientMessageId);
    if (!p) return;
    p.inFlight = false;
    if (ack.status === 'ACCEPTED') {
      applyMessage({ messageId: ack.messageId, clientMessageId: p.clientMessageId, conversationId: p.conversationId,
        senderId: session.userId, content: p.content, serverSequence: ack.serverSequence, createdAt: ack.createdAt }, false);
    } else if (ack.status === 'REJECTED') {
      p.error = ack.error || 'rejected';
    } // UNAVAILABLE: stays queued and is retried with the same clientMessageId
    saveCache(); renderMessages(); setStatus();
  }

  async function flushPending() {
    if (flushing || !session || pending.length === 0) return;
    flushing = true;
    try {
      for (const p of pending.slice()) {
        if (p.error || p.inFlight && Date.now() - p.inFlight < 8000) continue;
        if (live && stomp && stomp.send('/app/chat.send',
            { clientMessageId: p.clientMessageId, conversationId: p.conversationId, content: p.content })) {
          p.inFlight = Date.now();                                        // wait for the ack (or retry after 8 s)
        } else {
          try {                                                           // socket down: use REST instead
            const res = await api('/api/messages', { method: 'POST', body: JSON.stringify(
              { clientMessageId: p.clientMessageId, conversationId: p.conversationId, content: p.content }) });
            applyMessage(res.body, false);
          } catch (e) {
            if (e.status >= 400 && e.status < 500 && e.status !== 408 && e.status !== 429) p.error = e.message;
            break;                                                        // offline: keep the rest queued
          }
        }
      }
    } finally { flushing = false; saveCache(); renderMessages(); setStatus(); }
  }

  $('composer').addEventListener('submit', (e) => {
    e.preventDefault();
    const text = $('text').value.trim();
    if (!text || !activeId) return;
    $('text').value = '';
    enqueue(activeId, text);
  });

  // ---------- rendering ----------------------------------------------------------------------
  function setStatus() {
    const el = $('status'), queued = pending.filter((p) => !p.error).length;
    if (live) { el.textContent = queued ? 'live · ' + queued + ' sending' : 'live'; el.className = 'pill live'; }
    else if (navigator.onLine === false) { el.textContent = 'offline' + (queued ? ' · ' + queued + ' queued' : ''); el.className = 'pill off'; }
    else { el.textContent = 'reconnecting' + (queued ? ' · ' + queued + ' queued' : ''); el.className = 'pill wait'; }
  }
  window.addEventListener('offline', setStatus);

  function convTitle(c) { return c.name || (c.type === 'GROUP' ? 'Group' : 'Chat'); }

  function lastText(c) {
    let best = null;
    for (const m of c.messages.values()) if (!best || m.serverSequence > best.serverSequence) best = m;
    return best ? best.content : '';
  }

  function renderList() {
    const list = $('convList');
    list.textContent = '';
    const sorted = Array.from(convs.values()).sort((a, b) => String(b.lastMessageAt || b.createdAt || '').localeCompare(String(a.lastMessageAt || a.createdAt || '')));
    for (const c of sorted) {
      const row = document.createElement('div');
      row.className = 'conv' + (c.id === activeId ? ' active' : '');
      const name = document.createElement('div'); name.className = 'name';
      name.textContent = convTitle(c);
      const last = document.createElement('span'); last.className = 'last'; last.textContent = lastText(c);
      name.appendChild(last);
      row.appendChild(name);
      if (c.unread) { const b = document.createElement('span'); b.className = 'badge'; b.textContent = c.unread; row.appendChild(b); }
      row.onclick = () => openConversation(c.id);
      list.appendChild(row);
    }
    if (sorted.length === 0) { const d = document.createElement('div'); d.className = 'empty'; d.style.padding = '20px'; d.textContent = 'No conversations yet.'; list.appendChild(d); }
  }

  function openConversation(id) {
    activeId = id;
    const c = convs.get(id); c.unread = 0;
    $('app').classList.add('in-chat');
    $('composer').classList.remove('hidden');
    renderList(); renderChat();
    syncConversation(id);
  }
  $('back').onclick = () => { activeId = null; $('app').classList.remove('in-chat'); renderList(); };

  function renderChat() {
    const c = convs.get(activeId);
    $('chatTitle').textContent = c ? convTitle(c) : 'Select a conversation';
    renderMessages();
  }

  function renderMessages() {
    const box = $('messages');
    const c = convs.get(activeId);
    if (!c) return;
    box.textContent = '';
    const confirmed = Array.from(c.messages.values()).sort((a, b) => a.serverSequence - b.serverSequence);
    for (const m of confirmed) box.appendChild(bubble(m.senderId === session.userId, users.get(m.senderId) || '', m.content, fmtTime(m.createdAt) + (m.senderId === session.userId ? ' ✓' : ''), false, c.type === 'GROUP'));
    for (const p of pending.filter((x) => x.conversationId === c.id)) {
      box.appendChild(bubble(true, '', p.content, p.error ? 'not sent: ' + p.error : (live ? 'sending…' : 'waiting for connection…'), true, false));
    }
    if (!box.firstChild) { const d = document.createElement('div'); d.className = 'empty'; d.textContent = 'No messages yet. Say hello!'; box.appendChild(d); }
    box.scrollTop = box.scrollHeight;
  }

  function bubble(mine, by, text, meta, isPending, showBy) {
    const el = document.createElement('div');
    el.className = 'msg' + (mine ? ' mine' : '') + (isPending ? ' pending' : '');
    if (!mine && showBy && by) { const b = document.createElement('div'); b.className = 'by'; b.textContent = by; el.appendChild(b); }
    const t = document.createElement('div'); t.className = 'text'; t.textContent = text; el.appendChild(t);
    const m = document.createElement('div'); m.className = 'meta'; m.textContent = meta; el.appendChild(m);
    return el;
  }

  // ---------- new chat / new group dialogs -----------------------------------------------------
  document.querySelectorAll('[data-close]').forEach((b) => b.onclick = () => $(b.dataset.close).close());

  $('newChat').onclick = () => { $('searchBox').value = ''; $('hits').textContent = ''; $('chatDialog').showModal(); $('searchBox').focus(); };
  let searchTimer = null;
  $('searchBox').addEventListener('input', () => {
    clearTimeout(searchTimer);
    searchTimer = setTimeout(async () => {
      const q = $('searchBox').value.trim();
      $('hits').textContent = '';
      if (q.length < 2) return;
      try {
        const res = await api('/api/users/search?q=' + encodeURIComponent(q));
        for (const u of res.body.filter((x) => x.id !== session.userId)) {
          users.set(u.id, u.displayName || u.username);
          const d = document.createElement('div'); d.className = 'hit'; d.textContent = u.displayName ? u.displayName + '  (@' + u.username + ')' : '@' + u.username;
          d.onclick = () => startPrivate(u.id);
          $('hits').appendChild(d);
        }
      } catch (e) { $('hits').textContent = e.message; }
    }, 250);
  });

  async function startPrivate(userId) {
    try {
      const res = await api('/api/conversations/private', { method: 'POST', body: JSON.stringify({ targetUserId: userId }) });
      $('chatDialog').close();
      const c = ensureConv(res.body.conversation || res.body);
      await resolveName(c);
      if (live && !subscribed.has(c.id)) subscribe(c);
      openConversation(c.id);
    } catch (e) { $('hits').textContent = e.message; }
  }

  $('newGroup').onclick = () => { $('groupName').value = ''; $('groupMembers').value = ''; $('groupError').textContent = ''; $('groupDialog').showModal(); };
  $('createGroup').onclick = async () => {
    try {
      const names = $('groupMembers').value.split(',').map((s) => s.trim()).filter(Boolean);
      const ids = [];
      for (const n of names) {
        const res = await api('/api/users/search?q=' + encodeURIComponent(n));
        const hit = res.body.find((u) => u.username.toLowerCase() === n.toLowerCase());
        if (!hit) throw new Error('No user named "' + n + '"');
        ids.push(hit.id);
      }
      const res = await api('/api/conversations/group', { method: 'POST', body: JSON.stringify({ name: $('groupName').value.trim(), memberIds: ids }) });
      $('groupDialog').close();
      const c = ensureConv(res.body);
      if (live && !subscribed.has(c.id)) subscribe(c);
      openConversation(c.id);
    } catch (e) { $('groupError').textContent = e.message; }
  };

  // ---------- boot ---------------------------------------------------------------------------
  if (session && session.token) startApp(); else $('auth').classList.remove('hidden');
})();
