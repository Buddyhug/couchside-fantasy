import { yahooAttributionFooter } from '../attribution.js';
/** Self-contained dark frosted-glass web UI for the Commissioner's Room (/commissioner). */
export function commissionerWebPage(opts: { pinRequired: boolean; enabled?: boolean }): string {
  // Everything here needs the PIN, a paired device or a chat sign-in (routes.ts).
  const pinField =
    opts.enabled === false
      ? `<p class="sub">Posting and polls are off. Set <code>COMMISSIONER_PIN</code> in the bridge's <code>.env</code> and restart it.</p>`
      : opts.pinRequired
        ? `<label class="field"><span>Commissioner PIN</span><input id="pin" type="password" placeholder="Enter PIN" autocomplete="off" /></label>`
        : '';
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Couchside — Commissioner's Room</title>
<style>
  :root { color-scheme: dark; --bg:#070a10; --panel:rgba(18,24,38,.82); --border:rgba(255,255,255,.12); --accent:#3cf0a0; --accent2:#4aa8ff; --gold:#ffd54a; --text:#eef2f7; --mute:#8a95a8; }
  * { box-sizing: border-box; }
  body { margin:0; font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif; background:radial-gradient(circle at top,#141d30 0%,var(--bg) 55%); color:var(--text); min-height:100vh; }
  .wrap { max-width:860px; margin:0 auto; padding:24px 16px 64px; }
  header { display:flex; align-items:center; justify-content:space-between; gap:12px; margin-bottom:20px; }
  h1 { margin:0; font-size:24px; letter-spacing:-.02em; }
  .sub { color:var(--mute); font-size:14px; margin-top:4px; }
  .nav { display:flex; gap:8px; }
  .pill { text-decoration:none; color:var(--text); background:var(--panel); border:1px solid var(--border); padding:8px 14px; border-radius:999px; font-size:13px; font-weight:600; }
  .card { background:var(--panel); border:1px solid var(--border); border-radius:18px; padding:18px; backdrop-filter:blur(16px); margin-bottom:16px; }
  .grid { display:grid; grid-template-columns:1fr 1fr; gap:12px; }
  @media (max-width:640px) { .grid { grid-template-columns:1fr; } }
  .field { display:flex; flex-direction:column; gap:6px; margin-bottom:12px; font-size:13px; color:var(--mute); }
  input, select, textarea { background:#0c111b; color:var(--text); border:1px solid var(--border); border-radius:12px; padding:10px 12px; font:inherit; }
  textarea { min-height:100px; resize:vertical; }
  .row { display:flex; flex-wrap:wrap; align-items:center; gap:14px; justify-content:space-between; margin-top:6px; }
  .checks { display:flex; flex-wrap:wrap; gap:16px; font-size:13px; color:var(--text); }
  .checks label { display:flex; align-items:center; gap:6px; cursor:pointer; }
  button { cursor:pointer; border:none; border-radius:999px; padding:10px 18px; font-weight:700; font-size:14px; background:var(--accent); color:#04110b; }
  button.ghost { background:transparent; color:var(--mute); border:1px solid var(--border); padding:6px 12px; font-size:12px; }
  button.ghost:hover { color:var(--text); border-color:rgba(255,255,255,.3); }
  .post { position:relative; }
  .post.pinned { border-color:rgba(255,213,74,.45); }
  .meta { display:flex; align-items:center; gap:8px; flex-wrap:wrap; font-size:12px; color:var(--mute); margin-bottom:6px; }
  .badge { padding:3px 9px; border-radius:999px; font-weight:700; font-size:11px; text-transform:uppercase; background:rgba(74,168,255,.16); color:var(--accent2); }
  .badge.pin { background:rgba(255,213,74,.18); color:var(--gold); }
  .badge.alert { background:rgba(255,77,109,.18); color:#ff6b81; }
  .post h3 { margin:4px 0 8px; font-size:18px; }
  .post p { margin:0; white-space:pre-wrap; line-height:1.5; color:#d8e1ee; }
  .actions { display:flex; gap:8px; margin-top:12px; }
  #status { font-size:13px; color:var(--accent); min-height:18px; }
</style>
</head>
<body>
<div class="wrap">
  <header>
    <div>
      <h1>🏛️ Commissioner's Room</h1>
      <div class="sub">Post league bulletins, power rankings, trade notes &amp; Sunday reminders directly to every TV.</div>
    </div>
    <nav class="nav">
      <a class="pill" href="/chat">💬 Chat</a>
      <a class="pill" href="/admin">☁️ Admin</a>
    </nav>
  </header>

  <section class="card">
    <form id="postForm">
      <div class="grid">
        <label class="field"><span>Headline</span><input id="title" required maxlength="120" placeholder="Week 14 Power Rankings &amp; Playoff Picture" /></label>
        <label class="field"><span>Category</span>
          <select id="category">
            <option value="update">League Update</option>
            <option value="rankings">Power Rankings</option>
            <option value="trade">Trade / Waiver Note</option>
            <option value="rules">Rules &amp; Deadlines</option>
            <option value="alert">Urgent Alert</option>
          </select>
        </label>
      </div>
      <div class="grid">
        <label class="field"><span>Signed By</span><input id="author" maxlength="60" value="Commissioner" /></label>
        ${pinField}
      </div>
      <label class="field"><span>Update Message</span><textarea id="body" required maxlength="2000" placeholder="Write your update for the league..."></textarea></label>
      <div class="row">
        <div class="checks">
          <label><input id="pinned" type="checkbox" /> Pin to top</label>
          <label><input id="broadcast" type="checkbox" checked /> Broadcast to TV Chat &amp; GroupMe</label>
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap">
          <button type="button" class="ghost" onclick="draftRankings()">✨ Auto-Draft Power Rankings</button>
          <button type="submit">Publish Update</button>
        </div>
      </div>
      <div id="status"></div>
    </form>
  </section>

  <section class="card">
    <h3 style="margin:0 0 10px">🗳️ League Polls</h3>
    <form id="pollForm" style="margin-bottom:14px">
      <div class="grid">
        <label class="field"><span>Poll Question</span><input id="pollQ" required maxlength="180" placeholder="Move trade deadline to Week 12?" /></label>
        <label class="field"><span>Options (comma separated)</span><input id="pollOpts" required placeholder="Yes, No, Keep Week 11" /></label>
      </div>
      <button type="submit">Create Poll</button>
    </form>
    <div id="polls"></div>
  </section>

  <section class="card">
    <h3 style="margin:0 0 10px">🤝 Friendly Side Bets</h3>
    <form id="betForm" style="margin-bottom:14px">
      <div class="grid">
        <label class="field"><span>Challenge</span><input id="betTitle" required maxlength="140" placeholder="Highest Flex scorer this week wins" /></label>
        <label class="field"><span>Stakes</span><input id="betStakes" maxlength="80" value="Wings" placeholder="Wings, Coffee, Bragging rights" /></label>
      </div>
      <div class="grid">
        <label class="field"><span>Proposed By</span><input id="betProposer" maxlength="60" value="Commissioner" /></label>
        <label class="field"><span>Opponent (optional)</span><input id="betOpponent" maxlength="60" placeholder="Leave blank for open challenge" /></label>
      </div>
      <button type="submit">Post Side Bet</button>
    </form>
    <div id="bets"></div>
  </section>

  <section id="feed"></section>
</div>
<script>
const feed = document.getElementById('feed');
const statusEl = document.getElementById('status');
const pinEl = document.getElementById('pin');
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));

function headers() {
  const h = { 'Content-Type': 'application/json' };
  if (pinEl && pinEl.value) h['x-commissioner-pin'] = pinEl.value;
  return h;
}

async function load() {
  const res = await fetch('/api/commissioner/posts', { headers: headers() });
  if (!res.ok) { feed.innerHTML = '<div class="card"><div class="sub">Enter the Commissioner PIN, or sign in on the chat page, to see the Commissioner\\'s Room.</div></div>'; return; }
  const data = await res.json();
  if (!data.posts.length) {
    feed.innerHTML = '<div class="card"><div class="sub">No commissioner updates yet. Publish the first one above!</div></div>';
    return;
  }
  feed.innerHTML = data.posts.map((p) => {
    const when = new Date(p.createdAt).toLocaleString();
    return \`<article class="card post \${p.pinned ? 'pinned' : ''}">
      <div class="meta">
        \${p.pinned ? '<span class="badge pin">📌 Pinned</span>' : ''}
        <span class="badge \${p.category === 'alert' ? 'alert' : ''}">\${esc(p.category)}</span>
        <span>\${esc(p.author)} · \${esc(when)}</span>
      </div>
      <h3>\${esc(p.title)}</h3>
      <p>\${esc(p.body)}</p>
      <div class="actions">
        <button class="ghost" data-pin-id="\${esc(p.id)}" data-pin-next="\${!p.pinned}">\${p.pinned ? 'Unpin' : 'Pin'}</button>
        <button class="ghost" data-del-post="\${esc(p.id)}">Delete</button>
      </div>
    </article>\`;
  }).join('');
}

feed.addEventListener('click', async (ev) => {
  const pinBtn = ev.target.closest('[data-pin-id]');
  if (pinBtn) {
    const id = pinBtn.dataset.pinId;
    const pinned = pinBtn.dataset.pinNext === 'true';
    const res = await fetch('/api/commissioner/posts/' + encodeURIComponent(id), {
      method: 'PATCH', headers: headers(), body: JSON.stringify({ pinned })
    });
    if (!res.ok) { statusEl.textContent = 'Check Commissioner PIN.'; return; }
    statusEl.textContent = pinned ? 'Pinned update.' : 'Unpinned update.';
    load();
    return;
  }
  const delBtn = ev.target.closest('[data-del-post]');
  if (delBtn) {
    const id = delBtn.dataset.delPost;
    const res = await fetch('/api/commissioner/posts/' + encodeURIComponent(id), {
      method: 'DELETE', headers: headers()
    });
    if (!res.ok) { statusEl.textContent = 'Check Commissioner PIN.'; return; }
    statusEl.textContent = 'Deleted update.';
    load();
  }
});

document.getElementById('postForm').addEventListener('submit', async (e) => {
  e.preventDefault();
  statusEl.textContent = 'Publishing...';
  const payload = {
    title: document.getElementById('title').value,
    body: document.getElementById('body').value,
    category: document.getElementById('category').value,
    author: document.getElementById('author').value,
    pinned: document.getElementById('pinned').checked,
    broadcast: document.getElementById('broadcast').checked,
  };
  const res = await fetch('/api/commissioner/posts', {
    method: 'POST', headers: headers(), body: JSON.stringify(payload)
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({}));
    statusEl.textContent = err.error || 'Could not publish update.';
    return;
  }
  document.getElementById('title').value = '';
  document.getElementById('body').value = '';
  document.getElementById('pinned').checked = false;
  statusEl.textContent = 'Published to Commissioner\\'s Room!';
  load();
});

window.draftRankings = async () => {
  statusEl.textContent = 'Drafting Power Rankings from standings...';
  const params = new URLSearchParams(location.search);
  const lid = params.get('leagueId');
  const url = lid ? '/api/league/standings?leagueId=' + encodeURIComponent(lid) : '/api/league/standings';
  const res = await fetch(url, { headers: headers() });
  if (!res.ok) { statusEl.textContent = 'Could not load standings. Check the Commissioner PIN.'; return; }
  const d = await res.json();
  document.getElementById('title').value = 'Week ' + d.week + ' Power Rankings — ' + d.leagueName;
  document.getElementById('category').value = 'rankings';
  const lines = d.standings.map((r) => '#' + r.rank + ' ' + r.teamName + ' (' + r.wins + '-' + r.losses + ', ' + r.pointsFor + ' PF' + (r.streak ? ', ' + r.streak : '') + ')');
  document.getElementById('body').value = lines.join('\\n') + '\\n\\nTop ' + d.playoffTeams + ' make the playoffs!';
  statusEl.textContent = d.isDemo
    ? 'Draft ready (demo standings — connect a live league to pull real data).'
    : 'Draft ready — edit and click Publish Update.';
};

const pollsEl = document.getElementById('polls');
async function loadPolls() {
  const res = await fetch('/api/commissioner/polls', { headers: headers() });
  if (!res.ok) { pollsEl.innerHTML = ''; return; }
  const data = await res.json();
  if (!data.polls.length) {
    pollsEl.innerHTML = '<div class="sub">No active polls yet.</div>';
    return;
  }
  pollsEl.innerHTML = data.polls.map((p) => {
    const opts = p.options.map((o, i) => {
      const c = p.counts[i] || 0;
      const pct = p.totalVotes ? Math.round((c / p.totalVotes) * 100) : 0;
      return \`<div style="margin:6px 0"><button class="ghost" style="width:100%;text-align:left" data-vote-poll="\${esc(p.id)}" data-vote-idx="\${i}">\${esc(o)} — <strong>\${c}</strong> (\${pct}%)</button></div>\`;
    }).join('');
    return \`<div style="border-top:1px solid var(--border);padding-top:10px;margin-top:10px"><div style="display:flex;justify-content:space-between;align-items:center"><strong>\${esc(p.question)}</strong><button class="ghost" data-del-poll="\${esc(p.id)}">Delete</button></div>\${opts}</div>\`;
  }).join('');
}

pollsEl.addEventListener('click', async (ev) => {
  const voteBtn = ev.target.closest('[data-vote-poll]');
  if (voteBtn) {
    const id = voteBtn.dataset.votePoll;
    const optionIdx = Number(voteBtn.dataset.voteIdx);
    await fetch('/api/commissioner/polls/' + encodeURIComponent(id) + '/vote', {
      method: 'POST', headers: headers(), body: JSON.stringify({ optionIdx })
    });
    loadPolls();
    return;
  }
  const delBtn = ev.target.closest('[data-del-poll]');
  if (delBtn) {
    const id = delBtn.dataset.delPoll;
    const res = await fetch('/api/commissioner/polls/' + encodeURIComponent(id), { method: 'DELETE', headers: headers() });
    if (!res.ok) { statusEl.textContent = 'Check Commissioner PIN.'; return; }
    loadPolls();
  }
});

document.getElementById('pollForm').addEventListener('submit', async (e) => {
  e.preventDefault();
  const question = document.getElementById('pollQ').value;
  const options = document.getElementById('pollOpts').value.split(',').map((s) => s.trim()).filter(Boolean);
  const res = await fetch('/api/commissioner/polls', {
    method: 'POST', headers: headers(), body: JSON.stringify({ question, options })
  });
  if (!res.ok) { statusEl.textContent = 'Check PIN and enter at least 2 options.'; return; }
  document.getElementById('pollQ').value = '';
  document.getElementById('pollOpts').value = '';
  loadPolls();
});

const betsEl = document.getElementById('bets');
async function loadBets() {
  const res = await fetch('/api/commissioner/bets', { headers: headers() });
  if (!res.ok) { betsEl.innerHTML = ''; return; }
  const data = await res.json();
  if (!data.bets.length) {
    betsEl.innerHTML = '<div class="sub">No side bets yet. Propose a friendly challenge above!</div>';
    return;
  }
  betsEl.innerHTML = data.bets.map((b) => {
    const versus = b.opponent ? esc(b.proposer + ' vs ' + b.opponent) : esc(b.proposer + ' (open challenge)');
    const badge = b.status === 'settled'
      ? '<span class="badge pin">🏆 Winner: ' + esc(b.winner || 'Settled') + '</span>'
      : b.status === 'accepted'
        ? '<span class="badge">Active</span>'
        : '<span class="badge">Open</span>';
    const actions = [];
    if (b.status === 'open') {
      actions.push('<button class="ghost" data-accept-bet="' + esc(b.id) + '">Accept</button>');
    }
    if (b.status !== 'settled') {
      actions.push('<button class="ghost" data-settle-bet="' + esc(b.id) + '" data-winner="' + esc(b.proposer) + '">🏆 ' + esc(b.proposer) + ' Won</button>');
      if (b.opponent) {
        actions.push('<button class="ghost" data-settle-bet="' + esc(b.id) + '" data-winner="' + esc(b.opponent) + '">🏆 ' + esc(b.opponent) + ' Won</button>');
      }
    }
    actions.push('<button class="ghost" data-del-bet="' + esc(b.id) + '">Delete</button>');
    return \`<div style="border-top:1px solid var(--border);padding-top:10px;margin-top:10px">
      <div class="meta">\${badge}<span>\${versus}</span><span>· Stakes: \${esc(b.stakes)}</span></div>
      <strong>\${esc(b.title)}</strong>
      <div class="actions">\${actions.join('')}</div>
    </div>\`;
  }).join('');
}

betsEl.addEventListener('click', async (ev) => {
  const accBtn = ev.target.closest('[data-accept-bet]');
  if (accBtn) {
    const opp = document.getElementById('betProposer').value.trim() || 'Challenger';
    await fetch('/api/commissioner/bets/' + encodeURIComponent(accBtn.dataset.acceptBet), {
      method: 'PATCH', headers: headers(), body: JSON.stringify({ status: 'accepted', opponent: opp })
    });
    loadBets();
    return;
  }
  const settleBtn = ev.target.closest('[data-settle-bet]');
  if (settleBtn) {
    await fetch('/api/commissioner/bets/' + encodeURIComponent(settleBtn.dataset.settleBet), {
      method: 'PATCH', headers: headers(), body: JSON.stringify({ status: 'settled', winner: settleBtn.dataset.winner })
    });
    loadBets();
    return;
  }
  const delBtn = ev.target.closest('[data-del-bet]');
  if (delBtn) {
    const res = await fetch('/api/commissioner/bets/' + encodeURIComponent(delBtn.dataset.delBet), {
      method: 'DELETE', headers: headers()
    });
    if (!res.ok) { statusEl.textContent = 'Check Commissioner PIN.'; return; }
    loadBets();
  }
});

document.getElementById('betForm').addEventListener('submit', async (e) => {
  e.preventDefault();
  const title = document.getElementById('betTitle').value;
  const stakes = document.getElementById('betStakes').value;
  const proposer = document.getElementById('betProposer').value;
  const opponent = document.getElementById('betOpponent').value;
  const res = await fetch('/api/commissioner/bets', {
    method: 'POST', headers: headers(), body: JSON.stringify({ title, stakes, proposer, opponent, broadcast: true })
  });
  if (!res.ok) { statusEl.textContent = 'Could not post side bet.'; return; }
  document.getElementById('betTitle').value = '';
  document.getElementById('betOpponent').value = '';
  loadBets();
});

if (pinEl) pinEl.addEventListener('change', () => { load(); loadPolls(); loadBets(); });
load();
loadPolls();
loadBets();
</script>
${yahooAttributionFooter()}
</body>
</html>`;
}
