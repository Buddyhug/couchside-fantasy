/** Self-contained dark frosted-glass Cloud Management Admin Console (/admin). */
export function adminWebPage(opts: { enabled: boolean }): string {
  // The console only works with ADMIN_TOKEN set (routes.ts), so it always asks for it.
  const authBar = opts.enabled
    ? `<div class="card auth-bar"><label class="field inline"><span>Admin Token</span><input id="token" type="password" placeholder="Enter ADMIN_TOKEN" autocomplete="off" /></label><button onclick="loadAll()">Unlock</button></div>`
    : `<div class="card auth-bar"><span>The admin console is off. Set <code>ADMIN_TOKEN</code> in the bridge's <code>.env</code> and restart it to turn it on.</span></div>`;
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Couchside — Cloud Management</title>
<style>
  :root { color-scheme: dark; --bg:#070a10; --panel:rgba(18,24,38,.84); --border:rgba(255,255,255,.12); --accent:#3cf0a0; --accent2:#4aa8ff; --hot:#ff4d6d; --gold:#ffd54a; --text:#eef2f7; --mute:#8a95a8; }
  * { box-sizing:border-box; }
  body { margin:0; font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif; background:radial-gradient(circle at top,#131e33 0%,var(--bg) 55%); color:var(--text); min-height:100vh; }
  .wrap { max-width:980px; margin:0 auto; padding:24px 16px 64px; }
  header { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:12px; margin-bottom:20px; }
  h1 { margin:0; font-size:24px; }
  .sub { color:var(--mute); font-size:14px; margin-top:4px; }
  .nav { display:flex; gap:8px; }
  .pill { text-decoration:none; color:var(--text); background:var(--panel); border:1px solid var(--border); padding:8px 14px; border-radius:999px; font-size:13px; font-weight:600; }
  .card { background:var(--panel); border:1px solid var(--border); border-radius:18px; padding:18px; backdrop-filter:blur(16px); margin-bottom:16px; }
  .auth-bar { display:flex; align-items:flex-end; gap:12px; }
  .grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(190px,1fr)); gap:12px; }
  .stat { background:#0c111b; border:1px solid var(--border); border-radius:14px; padding:14px; }
  .stat .k { font-size:11px; text-transform:uppercase; letter-spacing:.08em; color:var(--mute); }
  .stat .v { font-size:20px; font-weight:800; margin-top:6px; }
  .ok { color:var(--accent); } .off { color:var(--mute); }
  .field { display:flex; flex-direction:column; gap:6px; font-size:13px; color:var(--mute); flex:1; }
  input, textarea { background:#0c111b; color:var(--text); border:1px solid var(--border); border-radius:12px; padding:10px 12px; font:inherit; width:100%; }
  button { cursor:pointer; border:none; border-radius:999px; padding:9px 16px; font-weight:700; font-size:13px; background:var(--accent); color:#04110b; }
  button.danger { background:rgba(255,77,109,.16); color:var(--hot); border:1px solid rgba(255,77,109,.35); }
  table { width:100%; border-collapse:collapse; font-size:13px; }
  th, td { text-align:left; padding:10px 8px; border-bottom:1px solid var(--border); }
  th { color:var(--mute); font-size:11px; text-transform:uppercase; letter-spacing:.06em; }
  code { background:#0c111b; padding:3px 7px; border-radius:6px; font-size:12px; color:var(--accent2); }
  #msg { font-size:13px; color:var(--accent); margin-top:8px; min-height:18px; }
</style>
</head>
<body>
<div class="wrap">
  <header>
    <div>
      <h1>☁️ Couchside Cloud Management</h1>
      <div class="sub">Monitor bridge health, manage paired TVs, sync TV preferences, and verify integrations.</div>
    </div>
    <nav class="nav">
      <a class="pill" href="/commissioner">🏛️ Commissioner</a>
      <a class="pill" href="/chat">💬 Chat</a>
      <a class="pill" href="/health">❤️ Health</a>
    </nav>
  </header>

  ${authBar}

  <section class="card">
    <h3 style="margin:0 0 12px">Bridge Status &amp; Integrations</h3>
    <div id="stats" class="grid"><div class="stat"><div class="k">Loading</div><div class="v">…</div></div></div>
  </section>

  <section class="card">
    <h3 style="margin:0 0 12px">Paired TV Devices</h3>
    <div id="devices">Loading…</div>
    <div id="msg"></div>
  </section>

  <section class="card">
    <h3 style="margin:0 0 10px">Cloud Settings Sync Profiles</h3>
    <div class="sub" style="margin-bottom:12px">Back up or inspect non-secret TV UI preferences (NFL team theme, island spot, chat position, swear filter).</div>
    <div id="backups">Loading…</div>
  </section>
</div>
<script>
const tokenEl = document.getElementById('token');
const msgEl = document.getElementById('msg');
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));

function hdrs() {
  const h = { 'Content-Type': 'application/json' };
  if (tokenEl && tokenEl.value) h['x-admin-token'] = tokenEl.value;
  return h;
}

async function loadAll() {
  msgEl.textContent = '';
  const res = await fetch('/api/admin/overview', { headers: hdrs() });
  if (!res.ok) {
    document.getElementById('stats').innerHTML = '<div class="stat"><div class="k">Access</div><div class="v off">Enter Admin Token</div></div>';
    return;
  }
  const d = await res.json();
  const s = d.status;
  document.getElementById('stats').innerHTML = [
    ['Version', s.version, 'ok'],
    ['Uptime', Math.floor(s.uptimeSec / 60) + ' min', 'ok'],
    ['Mode', s.demoLeague ? 'Demo Replay' : 'Live', 'ok'],
    ['Yahoo', s.integrations.yahoo ? 'Configured' : 'Off', s.integrations.yahoo ? 'ok' : 'off'],
    ['Sleeper', s.integrations.sleeper ? 'Configured' : 'Off', s.integrations.sleeper ? 'ok' : 'off'],
    ['GroupMe', s.integrations.groupme ? 'Active' : 'Off', s.integrations.groupme ? 'ok' : 'off'],
    ['Smart Lights', s.integrations.lights ? 'Active' : 'Off', s.integrations.lights ? 'ok' : 'off'],
    ['APNs Live Activity', s.integrations.apns ? 'Active' : 'Off', s.integrations.apns ? 'ok' : 'off'],
    ['Commish Posts', String(s.counts.commissionerPosts), 'ok'],
  ].map(([k, v, cls]) => \`<div class="stat"><div class="k">\${esc(k)}</div><div class="v \${cls}">\${esc(v)}</div></div>\`).join('');

  if (!d.devices.length) {
    document.getElementById('devices').innerHTML = '<div class="sub">No paired TVs yet.</div>';
  } else {
    document.getElementById('devices').innerHTML = \`<table>
      <thead><tr><th>Device ID</th><th>League / Team</th><th>Last Seen</th><th></th></tr></thead>
      <tbody>\${d.devices.map((dev) => \`<tr>
        <td><code>\${esc(dev.id.slice(0, 12))}</code></td>
        <td>\${dev.leagueId ? esc(dev.leagueId + ' · ' + dev.teamId) : '<span class="off">Not set</span>'}</td>
        <td>\${dev.lastSeenAt ? esc(new Date(dev.lastSeenAt).toLocaleString()) : 'Never'}</td>
        <td><button class="danger" data-revoke-id="\${esc(dev.id)}">Revoke</button></td>
      </tr>\`).join('')}</tbody></table>\`;
  }

  if (!d.backups.length) {
    document.getElementById('backups').innerHTML = '<div class="sub">No cloud preference profiles saved yet.</div>';
  } else {
    document.getElementById('backups').innerHTML = \`<table>
      <thead><tr><th>Profile</th><th>Updated</th></tr></thead>
      <tbody>\${d.backups.map((b) => \`<tr><td><code>\${esc(b.profileId)}</code></td><td>\${esc(new Date(b.updatedAt).toLocaleString())}</td></tr>\`).join('')}</tbody></table>\`;
  }
}

document.getElementById('devices').addEventListener('click', async (ev) => {
  const btn = ev.target.closest('[data-revoke-id]');
  if (!btn) return;
  const id = btn.dataset.revokeId;
  const res = await fetch('/api/admin/devices/' + encodeURIComponent(id), { method: 'DELETE', headers: hdrs() });
  if (!res.ok) { msgEl.textContent = 'Could not revoke device.'; return; }
  msgEl.textContent = 'Device revoked.';
  loadAll();
});

loadAll();
</script>
</body>
</html>`;
}
