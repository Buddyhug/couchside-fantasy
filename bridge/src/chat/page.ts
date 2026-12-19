/**
 * Mobile chat web page (`GET /chat`, HANDOFF 4.8 & 4.9): lets leaguemates join Trash Talk
 * from a phone browser without installing an app. All league, team, owner and message
 * strings are rendered via textContent (never innerHTML) so user-written text is always
 * escaped.
 */
export function chatWebPage(options: { demoLeague: boolean }): string {
  const demoHint = options.demoLeague
    ? '<p class="hint">Demo league is active — tap <b>Join demo league</b> to chat right away.</p><button id="demoJoin" class="btn accent">Join demo league</button>'
    : '<p class="hint">Paste a paired device token or open from your Couchside pairing link to join your league chat.</p>';

  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover" />
<title>Couchside · Trash Talk</title>
<style>
  :root{--bg:#0b0e14;--panel:#131823;--line:rgba(255,255,255,.1);--text:#eef2f7;--mute:#8a95a8;--accent:#3cf0a0;--hot:#ff4d6d;--opp:#ff8fa3}
  *{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:15px/1.4 -apple-system,BlinkMacSystemFont,Segoe UI,Roboto,sans-serif;height:100dvh;display:flex;flex-direction:column}
  header{padding:12px 16px;border-bottom:1px solid var(--line);display:flex;align-items:center;gap:10px;background:var(--panel)}
  header h1{margin:0;font-size:16px;font-weight:800}header .meta{margin-left:auto;font-size:12px;color:var(--mute)}
  .presence{padding:8px 16px;border-bottom:1px solid var(--line);font-size:12px;color:var(--accent);display:flex;gap:10px;overflow-x:auto;white-space:nowrap}
  #auth{padding:24px 16px;display:flex;flex-direction:column;gap:12px;max-width:420px;margin:auto;width:100%}
  .hint{color:var(--mute);margin:0;font-size:13px}
  input,button{font:inherit;border-radius:10px;border:1px solid var(--line);padding:10px 12px;background:var(--panel);color:var(--text)}
  .btn{cursor:pointer;font-weight:700}.btn.accent{background:var(--accent);color:#04120b;border-color:transparent}
  #chat{flex:1;display:none;flex-direction:column;min-height:0}
  #msgs{flex:1;overflow-y:auto;padding:12px 16px;display:flex;flex-direction:column;gap:10px}
  .msg{background:var(--panel);border:1px solid var(--line);border-radius:12px;padding:10px 12px}
  .msg .hd{display:flex;gap:8px;font-size:12px;color:var(--mute);margin-bottom:4px}.msg .hd b{color:var(--text)}
  .msg .rx{display:flex;gap:6px;margin-top:6px;flex-wrap:wrap}
  .rx button{padding:3px 8px;font-size:12px;border-radius:999px;cursor:pointer}
  .taunts{display:flex;gap:6px;padding:8px 12px 0;overflow-x:auto}.taunts button{white-space:nowrap;font-size:12px;padding:6px 10px;cursor:pointer}
  form{display:flex;gap:8px;padding:10px 12px calc(10px + env(safe-area-inset-bottom));border-top:1px solid var(--line);background:var(--panel)}
  form input{flex:1}
</style>
</head>
<body>
<header><span style="width:10px;height:10px;border-radius:50%;background:var(--accent)"></span><h1 id="title">Couchside Trash Talk</h1><span class="meta" id="status">Offline</span></header>
<div class="presence" id="presence" style="display:none"></div>
<section id="auth">
  ${demoHint}
  <input id="token" type="password" placeholder="Device token" autocomplete="off" />
  <button id="connect" class="btn accent">Connect</button>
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
<script>
const $ = (id) => document.getElementById(id);
let ws = null;
const byId = new Map();
const msgData = new Map();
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
function connectWith(token) {
  $('err').textContent = '';
  const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
  // Browser WebSockets cannot set custom Authorization headers; pass token via subprotocol or query if supported.
  ws = new WebSocket(proto + '//' + location.host + '/ws?token=' + encodeURIComponent(token));
  ws.onopen = () => {
    $('status').textContent = 'Live';
    $('auth').style.display = 'none';
    $('chat').style.display = 'flex';
    ws.send(JSON.stringify({ t: 'hello', v: 1, device: 'web', appVersion: 'web' }));
  };
  ws.onmessage = (ev) => {
    const msg = JSON.parse(ev.data);
    if (msg.t === 'snapshot') {
      if (msg.matchup && msg.matchup.leagueName) $('title').textContent = msg.matchup.leagueName;
      $('msgs').textContent = ''; byId.clear();
      for (const m of (msg.chat && msg.chat.recent) || []) renderMsg(m);
      renderPresence(msg.presence);
    } else if (msg.t === 'chat' && msg.message) renderMsg(msg.message);
    else if (msg.t === 'react') {
      const m = msgData.get(msg.messageId);
      if (m) renderMsg({ ...m, reactions: msg.reactions || {} });
    } else if (msg.t === 'presence') renderPresence(msg.presence);
    else if (msg.t === 'error') $('err').textContent = msg.message || msg.code;
  };
  ws.onclose = () => { $('status').textContent = 'Disconnected'; };
}
$('connect').onclick = () => { const t = $('token').value.trim(); if (t) connectWith(t); };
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
if ($('demoJoin')) {
  $('demoJoin').onclick = async () => {
    const r = await fetch('/pair', { method: 'POST' });
    const p = await r.json();
    await fetch(p.url);
    const sock = new WebSocket((location.protocol === 'https:' ? 'wss:' : 'ws:') + '//' + location.host + '/ws?token=' + encodeURIComponent(p.pairingToken));
    sock.onmessage = (ev) => { const m = JSON.parse(ev.data); if (m.t === 'paired') { sock.close(); connectWith(m.deviceToken); } };
  };
}
</script>
</body>
</html>`;
}
