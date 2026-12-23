import { yahooAttributionFooter } from '../attribution.js';
/**
 * Mobile companion web page (`GET /chat`, HANDOFF 4.8 & 4.9): lets leaguemates join
 * Trash Talk from a phone browser without installing an app, and gives the paired TV
 * owner a live TV Remote tab (tune games, RedZone shortcut, toggle overlays, adjust
 * Spoiler Shield delay). All league, team, owner and message strings are rendered via
 * textContent (never innerHTML) so user-written text is always escaped.
 */
export function chatWebPage(options: { demoLeague: boolean; yahooAuth?: boolean }): string {
  const yahooBlock = options.yahooAuth
    ? '<a href="/chat/login" class="btn accent" style="text-align:center;text-decoration:none;display:block">Sign in with Yahoo (Leaguemates)</a><p class="hint">Verified leaguemates join Trash Talk only — no TV Remote access.</p>'
    : '';
  const demoHint = options.demoLeague
    ? '<p class="hint">Demo league is active — tap <b>Join demo league</b> to chat right away.</p><button id="demoJoin" class="btn accent">Join demo league</button>'
    : '';
  const ownerHint = options.yahooAuth
    ? '<details style="margin-top:8px"><summary class="hint" style="cursor:pointer">TV owner? Connect with device token for TV Remote</summary><div style="display:flex;flex-direction:column;gap:8px;margin-top:8px"><input id="token" type="password" placeholder="Device token" autocomplete="off" /><button id="connect" class="btn">Connect TV Owner</button></div></details>'
    : '<p class="hint">Paste a paired device token or open from your Couchside pairing link to join Trash Talk and TV Remote.</p><input id="token" type="password" placeholder="Device token" autocomplete="off" /><button id="connect" class="btn accent">Connect</button>';

  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover" />
<title>Couchside · Companion</title>
<style>
  :root{--bg:#0b0e14;--panel:#131823;--line:rgba(255,255,255,.1);--text:#eef2f7;--mute:#8a95a8;--accent:#3cf0a0;--hot:#ff4d6d;--opp:#ff8fa3}
  *{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:15px/1.4 -apple-system,BlinkMacSystemFont,Segoe UI,Roboto,sans-serif;height:100dvh;display:flex;flex-direction:column}
  header{padding:12px 16px;border-bottom:1px solid var(--line);display:flex;align-items:center;gap:10px;background:var(--panel)}
  header h1{margin:0;font-size:16px;font-weight:800}header .meta{margin-left:auto;font-size:12px;color:var(--mute)}
  .tabs{display:none;gap:8px;padding:8px 12px;border-bottom:1px solid var(--line);background:var(--panel)}
  .tabs button{flex:1;padding:8px 10px;border-radius:10px;font-weight:700;cursor:pointer;border:1px solid var(--line);background:transparent;color:var(--mute)}
  .tabs button.on{background:var(--accent);color:#04120b;border-color:transparent}
  .presence{padding:8px 16px;border-bottom:1px solid var(--line);font-size:12px;color:var(--accent);display:flex;gap:10px;overflow-x:auto;white-space:nowrap}
  #auth{padding:24px 16px;display:flex;flex-direction:column;gap:12px;max-width:420px;margin:auto;width:100%}
  .hint{color:var(--mute);margin:0;font-size:13px}
  input,button{font:inherit;border-radius:10px;border:1px solid var(--line);padding:10px 12px;background:var(--panel);color:var(--text)}
  .btn{cursor:pointer;font-weight:700}.btn.accent{background:var(--accent);color:#04120b;border-color:transparent}.btn.hot{background:var(--hot);color:#fff;border-color:transparent}
  #chat{flex:1;display:none;flex-direction:column;min-height:0}
  #msgs{flex:1;overflow-y:auto;padding:12px 16px;display:flex;flex-direction:column;gap:10px}
  .msg{background:var(--panel);border:1px solid var(--line);border-radius:12px;padding:10px 12px}
  .msg .hd{display:flex;gap:8px;font-size:12px;color:var(--mute);margin-bottom:4px}.msg .hd b{color:var(--text)}
  .msg .rx{display:flex;gap:6px;margin-top:6px;flex-wrap:wrap}
  .rx button{padding:3px 8px;font-size:12px;border-radius:999px;cursor:pointer}
  .taunts{display:flex;gap:6px;padding:8px 12px 0;overflow-x:auto}.taunts button{white-space:nowrap;font-size:12px;padding:6px 10px;cursor:pointer}
  form{display:flex;gap:8px;padding:10px 12px calc(10px + env(safe-area-inset-bottom));border-top:1px solid var(--line);background:var(--panel)}
  form input{flex:1}
  #remote{flex:1;display:none;flex-direction:column;gap:12px;padding:14px 16px calc(16px + env(safe-area-inset-bottom));overflow-y:auto}
  .card{background:var(--panel);border:1px solid var(--line);border-radius:12px;padding:12px}
  .card h2{margin:0 0 8px;font-size:12px;text-transform:uppercase;letter-spacing:.06em;color:var(--mute)}
  .grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}
  .grid3{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:8px}
  .gamebtn{width:100%;text-align:left;display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;cursor:pointer}
  .gamebtn .sub{font-size:12px;color:var(--mute)}
</style>
</head>
<body>
<header><span style="width:10px;height:10px;border-radius:50%;background:var(--accent)"></span><h1 id="title">Couchside Trash Talk</h1><a href="/commissioner" style="color:var(--mute);text-decoration:none;font-size:12px;margin-right:10px">🏛️ Commish</a><a href="/admin" style="color:var(--mute);text-decoration:none;font-size:12px;margin-right:10px">☁️ Admin</a><button id="signOut" type="button" style="display:none;padding:4px 10px;font-size:11px;margin-right:8px;cursor:pointer">Sign out</button><span class="meta" id="status">Offline</span></header>
<nav class="tabs" id="tabs">
  <button type="button" id="tabChat" class="on">Trash Talk</button>
  <button type="button" id="tabRemote">TV Remote</button>
</nav>
<div class="presence" id="presence" style="display:none"></div>
<section id="auth">
  ${yahooBlock}
  ${demoHint}
  ${ownerHint}
  <p class="hint" id="err" style="color:var(--hot)"></p>
</section>
<section id="chat">
  <div id="msgs"></div>
  <div class="taunts">
    <button type="button" data-taunt="BOOM! 💥">BOOM! 💥</button>
    <button type="button" data-taunt="Pain. 😭">Pain. 😭</button>
    <button type="button" data-taunt="Bench points don't count 😂">Bench points 😂</button>
    <button type="button" data-taunt="Red zone alert! 🔴">Red zone! 🔴</button>
  </div>
  <form id="composer"><input id="text" maxlength="140" placeholder="Talk your trash (140 chars)…" /><button class="btn accent" type="submit">Send</button></form>
</section>
<section id="remote">
  <div class="card">
    <h2>Overlay &amp; Shortcuts</h2>
    <div class="grid">
      <button type="button" class="btn hot" data-remote="tune_redzone">🔴 NFL RedZone</button>
      <button type="button" class="btn" data-remote="toggle_multiview">📺 Multiview</button>
      <button type="button" class="btn" data-remote="toggle_panel">📊 Fantasy Panel</button>
      <button type="button" class="btn" data-remote="toggle_chat">💬 Trash Talk</button>
      <button type="button" class="btn" data-remote="toggle_guide">🗺 Fantasy Guide</button>
      <button type="button" class="btn" data-remote="toggle_layout">⬛ Side-by-Side</button>
      <button type="button" class="btn" data-remote="toggle_island">🏝 Expand Island</button>
    </div>
  </div>
  <div class="card">
    <h2>Spoiler Shield Sync</h2>
    <div class="grid3">
      <button type="button" class="btn" data-delay="-5">-5s Faster</button>
      <button type="button" class="btn" data-set-delay="0">Live (0s)</button>
      <button type="button" class="btn" data-delay="5">+5s Delay</button>
    </div>
  </div>
  <div class="card">
    <h2>Tune Game on Shield</h2>
    <div id="gamesList"><p class="hint">No live games yet.</p></div>
  </div>
</section>
<script>
const $ = (id) => document.getElementById(id);
let ws = null;
let activeTab = 'chat';
let latestGames = [];
let latestMatchup = null;
const byId = new Map();
const msgData = new Map();
function setTab(tab) {
  activeTab = tab;
  $('tabChat').classList.toggle('on', tab === 'chat');
  $('tabRemote').classList.toggle('on', tab === 'remote');
  $('chat').style.display = tab === 'chat' ? 'flex' : 'none';
  $('remote').style.display = tab === 'remote' ? 'flex' : 'none';
}
$('tabChat').onclick = () => setTab('chat');
$('tabRemote').onclick = () => setTab('remote');
function sendRemote(payload) {
  if (!ws) return;
  ws.send(JSON.stringify({ t: 'remote.command', v: 1, ...payload }));
}
function renderGames() {
  const box = $('gamesList');
  box.textContent = '';
  if (!latestGames.length) {
    const p = document.createElement('p');
    p.className = 'hint';
    p.textContent = 'No NFL games on the scoreboard right now.';
    box.appendChild(p);
    return;
  }
  const mineByGame = new Map();
  if (latestMatchup && latestMatchup.me && latestMatchup.me.roster) {
    for (const p of latestMatchup.me.roster) {
      if (p.slot === 'BN' || p.slot === 'IR' || !p.gameId) continue;
      mineByGame.set(p.gameId, (mineByGame.get(p.gameId) || 0) + 1);
    }
  }
  const sorted = [...latestGames].sort((a, b) => {
    const aLive = a.status === 'live' || a.status === 'half' ? 1 : 0;
    const bLive = b.status === 'live' || b.status === 'half' ? 1 : 0;
    return (bLive - aLive) || ((mineByGame.get(b.id) || 0) - (mineByGame.get(a.id) || 0));
  });
  for (const g of sorted) {
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'gamebtn';
    const left = document.createElement('div');
    const title = document.createElement('b');
    title.textContent = g.away.abbr + ' ' + g.awayScore + ' @ ' + g.home.abbr + ' ' + g.homeScore;
    const sub = document.createElement('div');
    sub.className = 'sub';
    const mineCount = mineByGame.get(g.id) || 0;
    sub.textContent = (g.status === 'live' ? ('Q' + (g.quarter || 1) + ' ' + (g.clock || '')) : g.status.toUpperCase()) + (mineCount ? (' · ' + mineCount + ' yours') : '');
    left.append(title, sub);
    const go = document.createElement('span');
    go.textContent = g.redZone ? '🔴 Tune' : 'Tune ›';
    btn.append(left, go);
    btn.onclick = () => sendRemote({ action: 'tune_game', gameId: g.id });
    box.appendChild(btn);
  }
}
function renderMsg(m) {
  msgData.set(m.id, m);
  let el = byId.get(m.id);
  if (!el) {
    el = document.createElement('div');
    el.className = 'msg';
    byId.set(m.id, el);
    $('msgs').appendChild(el);
  }
  el.textContent = '';
  const hd = document.createElement('div');
  hd.className = 'hd';
  const b = document.createElement('b');
  b.textContent = m.teamName || m.userName;
  hd.appendChild(b);
  const tm = document.createElement('span');
  tm.textContent = new Date(m.wallTime).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
  hd.appendChild(tm);
  const body = document.createElement('div');
  body.textContent = m.text;
  const rx = document.createElement('div');
  rx.className = 'rx';
  for (const emoji of ['🔥', '😂', '💩', '😭']) {
    const btn = document.createElement('button');
    btn.type = 'button';
    const n = (m.reactions && m.reactions[emoji]) || 0;
    btn.textContent = n > 0 ? emoji + ' ' + n : emoji;
    btn.onclick = () => ws && ws.send(JSON.stringify({ t: 'chat.react', v: 1, messageId: m.id, emoji }));
    rx.appendChild(btn);
  }
  el.append(hd, body, rx);
  $('msgs').scrollTop = $('msgs').scrollHeight;
}
function renderPresence(list) {
  const p = $('presence');
  p.textContent = '';
  if (!list || !list.length) { p.style.display = 'none'; return; }
  p.style.display = 'flex';
  for (const u of list) {
    const s = document.createElement('span');
    s.textContent = '👀 ' + (u.teamName || u.name) + (u.channelLabel ? ' · ' + u.channelLabel : '');
    p.appendChild(s);
  }
}
function connectWith(token, chatOnly) {
  $('err').textContent = '';
  const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
  // Cookie-authenticated leaguemates connect to /ws with no token in the URL and no TV Remote tab.
  const url = token
    ? proto + '//' + location.host + '/ws?token=' + encodeURIComponent(token)
    : proto + '//' + location.host + '/ws';
  ws = new WebSocket(url);
  ws.onopen = () => {
    $('status').textContent = 'Live';
    $('auth').style.display = 'none';
    if (chatOnly) {
      $('tabs').style.display = 'none';
      $('signOut').style.display = 'inline-block';
      setTab('chat');
    } else {
      $('tabs').style.display = 'flex';
      setTab(activeTab);
    }
    ws.send(JSON.stringify({ t: 'hello', v: 1, device: 'web', appVersion: 'web' }));
  };
  ws.onmessage = (ev) => {
    const msg = JSON.parse(ev.data);
    if (msg.t === 'snapshot') {
      latestMatchup = msg.matchup || null;
      latestGames = msg.games || [];
      if (msg.matchup && msg.matchup.leagueName) $('title').textContent = msg.matchup.leagueName;
      $('msgs').textContent = ''; byId.clear();
      for (const m of (msg.chat && msg.chat.recent) || []) renderMsg(m);
      renderPresence(msg.presence);
      renderGames();
    } else if (msg.t === 'matchup') {
      latestMatchup = msg.matchup || null;
      renderGames();
    } else if (msg.t === 'game' && msg.game) {
      const idx = latestGames.findIndex((x) => x.id === msg.game.id);
      if (idx >= 0) latestGames[idx] = msg.game; else latestGames.push(msg.game);
      renderGames();
    } else if (msg.t === 'chat' && msg.message) renderMsg(msg.message);
    else if (msg.t === 'react') {
      const m = msgData.get(msg.messageId);
      if (m) renderMsg({ ...m, reactions: msg.reactions || {} });
    } else if (msg.t === 'presence') renderPresence(msg.presence);
    else if (msg.t === 'error') $('err').textContent = msg.message || msg.code;
  };
  ws.onclose = () => { $('status').textContent = 'Disconnected'; };
}
if ($('connect')) {
  $('connect').onclick = () => { const t = $('token').value.trim(); if (t) connectWith(t, false); };
}
$('signOut').onclick = async () => {
  await fetch('/chat/logout', { method: 'POST' });
  if (ws) ws.close();
  location.reload();
};
(async () => {
  try {
    const r = await fetch('/chat/session');
    if (!r.ok) return;
    const s = await r.json();
    if (s && s.authenticated) {
      if (s.teamName) $('title').textContent = s.teamName + ' · Trash Talk';
      connectWith(null, true);
    }
  } catch {}
})();
$('composer').onsubmit = (e) => {
  e.preventDefault();
  const text = $('text').value.trim();
  if (!text || !ws) return;
  ws.send(JSON.stringify({ t: 'chat.send', v: 1, text, kind: 'text' }));
  $('text').value = '';
};
document.querySelectorAll('[data-taunt]').forEach((b) => {
  b.onclick = () => ws && ws.send(JSON.stringify({ t: 'chat.send', v: 1, text: b.dataset.taunt, kind: 'taunt' }));
});
document.querySelectorAll('[data-remote]').forEach((b) => {
  b.onclick = () => sendRemote({ action: b.dataset.remote });
});
document.querySelectorAll('[data-delay]').forEach((b) => {
  b.onclick = () => sendRemote({ action: 'adjust_delay', delayDeltaSec: Number(b.dataset.delay) });
});
document.querySelectorAll('[data-set-delay]').forEach((b) => {
  b.onclick = () => sendRemote({ action: 'set_delay', delaySec: Number(b.dataset.setDelay) });
});
if ($('demoJoin')) {
  $('demoJoin').onclick = async () => {
    const r = await fetch('/pair', { method: 'POST' });
    const p = await r.json();
    await fetch(p.url);
    const sock = new WebSocket((location.protocol === 'https:' ? 'wss:' : 'ws:') + '//' + location.host + '/ws?token=' + encodeURIComponent(p.pairingToken));
    sock.onmessage = (ev) => { const m = JSON.parse(ev.data); if (m.t === 'paired') { sock.close(); connectWith(m.deviceToken, false); } };
  };
}
</script>
${yahooAttributionFooter()}
</body>
</html>`;
}
