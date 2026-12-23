import { yahooAttributionFooter } from '../attribution.js';
/** The pages a phone sees while it pairs a TV: small, plain, and readable on any phone. */

const STYLE = [
  'body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0b0f17;color:#e8edf5;',
  'font:18px/1.45 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}',
  'main{width:100%;max-width:26rem;padding:2rem 1.5rem;box-sizing:border-box}',
  'h1{font-size:1.5rem;margin:0 0 .75rem}p{margin:0 0 1rem;color:#b5bfcc}.problem{color:#ffb4a8}',
  'label{display:block;margin-bottom:.5rem}',
  'input{font:inherit;font-size:1.4rem;letter-spacing:.15em;text-transform:uppercase;width:100%;box-sizing:border-box;',
  'padding:.6rem .8rem;border-radius:.6rem;border:1px solid #3a4558;background:#141b27;color:inherit}',
  'button{font:inherit;font-weight:600;margin-top:1rem;width:100%;padding:.7rem;border:0;border-radius:.6rem;background:#3ddc97;color:#06281a}',
  'input.name{letter-spacing:normal;text-transform:none}.done{color:#3ddc97}',
  'section{margin-top:2rem;padding-top:1.5rem;border-top:1px solid #253042}h2{font-size:1.15rem;margin:0 0 .5rem}',
  '.team{display:flex;gap:.75rem;align-items:center;margin:0 0 .6rem}.team input{width:auto;margin:0;transform:scale(1.3)}',
  '.owner{color:#8794a8}',
].join('');

/**
 * The optional Sleeper step after a sign-in (docs/bridge-api.md, Pairing): a username for
 * this TV's Sleeper leagues. [ticket] lets the form set it for the TV just paired, and only
 * that one, for a few minutes; it never names the device.
 */
export type SleeperForm = { ticket: string; action: string; problem?: string; saved?: string; typed?: string };

function sleeperSection(form: SleeperForm): string {
  if (form.saved) {
    return `<section><h2>Sleeper</h2><p class="done">Your TV follows ${escapeHtml(form.saved)}'s Sleeper leagues too. Add them from the TV's Teams menu.</p></section>`;
  }
  return (
    '<section><h2>On Sleeper too?</h2>' +
    "<p>Type your Sleeper username and your TV can follow your Sleeper leagues as well. Sleeper needs no password. You can skip this, or set it later in the TV's Teams menu.</p>" +
    (form.problem ? `<p class="problem">${escapeHtml(form.problem)}</p>` : '') +
    `<form method="post" action="${escapeHtml(form.action)}">` +
    `<input type="hidden" name="ticket" value="${escapeHtml(form.ticket)}">` +
    '<label for="username">Sleeper username</label>' +
    `<input class="name" id="username" name="username" required autocomplete="username" autocapitalize="none" spellcheck="false" maxlength="64" value="${escapeHtml(form.typed ?? '')}">` +
    '<button type="submit">Save</button></form></section>'
  );
}

/** One team to pick on the ESPN step: ESPN's team number, its name and its manager's. `mine` when the device's ESPN cookies say it's theirs. */
export type EspnTeamChoice = { team: number; name: string; owner: string | null; mine?: boolean };

/**
 * The optional ESPN step after a sign-in (docs/bridge-api.md, Pairing): a public ESPN league
 * by its ID or link, then the TV's team in it. [picking] is a league found, whose teams to
 * pick from; [saved] are the teams added so far, as "team in league". Names are user-written,
 * so every one is escaped.
 */
export type EspnForm = {
  ticket: string;
  action: string;
  problem?: string;
  typed?: string;
  picking?: { league: string; name: string | null; teams: readonly EspnTeamChoice[] };
  saved?: readonly string[];
  /** Private leagues: `ask` shows optional espn_s2 and SWID boxes, `saved` says they're kept, `off` neither. */
  cookies?: 'ask' | 'saved' | 'off';
};

/**
 * The optional boxes for a private league's cookies. They're never filled in from the
 * server: a value typed once is kept, sealed, and never shown again.
 */
function cookieFields(state: EspnForm['cookies']): string {
  if (state === 'saved') return '<p class="done">Your ESPN sign-in is saved for this TV, so private leagues you\'re in can be read.</p>';
  if (state !== 'ask') return '';
  return (
    '<details><summary>Private league?</summary>' +
    '<p>Couchside reads a private league with your ESPN sign-in cookies. On a computer signed in to espn.com, open the browser\'s developer tools, then Application (or Storage), Cookies, espn.com, and copy espn_s2 and SWID. They\'re kept encrypted on your bridge and only ever sent to ESPN.</p>' +
    '<label for="espn_s2">espn_s2</label>' +
    '<input class="name" id="espn_s2" name="espn_s2" autocomplete="off" autocapitalize="none" spellcheck="false" maxlength="2000">' +
    '<label for="swid">SWID</label>' +
    '<input class="name" id="swid" name="swid" autocomplete="off" autocapitalize="none" spellcheck="false" maxlength="40" placeholder="{XXXXXXXX-XXXX-…}">' +
    '</details>'
  );
}

function espnSection(form: EspnForm): string {
  const saved = form.saved ?? [];
  const done = saved.map((label) => `<p class="done">Your TV can follow ${escapeHtml(label)} too. Pick it from the TV's Teams menu with Follow another team.</p>`).join('');
  const problem = form.problem ? `<p class="problem">${escapeHtml(form.problem)}</p>` : '';
  const ticket = `<input type="hidden" name="ticket" value="${escapeHtml(form.ticket)}">`;
  if (form.picking) {
    const { league, name, teams } = form.picking;
    const choices = teams
      .map(
        (t, i) =>
          `<label class="team"><input type="radio" name="team" value="${t.team}"${i === 0 ? ' required' : ''}${t.mine ? ' checked' : ''}>` +
          `<span>${escapeHtml(t.name)}${t.owner ? ` <span class="owner">${escapeHtml(t.owner)}</span>` : ''}${t.mine ? ' <span class="owner">(yours on ESPN)</span>' : ''}</span></label>`,
      )
      .join('');
    return (
      `<section><h2>${escapeHtml(name ?? 'Your ESPN league')}</h2>${done}<p>Which team is yours?</p>${problem}` +
      `<form method="post" action="${escapeHtml(form.action)}">${ticket}<input type="hidden" name="league" value="${escapeHtml(league)}">` +
      `${choices}<button type="submit">Add this team</button></form></section>`
    );
  }
  return (
    `<section><h2>${saved.length ? 'ESPN' : 'On ESPN too?'}</h2>${done}` +
    (saved.length
      ? '<p>Add another ESPN league, or close this page.</p>'
      : form.cookies === 'ask' || form.cookies === 'saved'
        ? "<p>Paste your ESPN league's link, or type its ID, and pick your team. A public league needs no sign-in. You can skip this, or add it later in the TV's Teams menu.</p>"
        : "<p>Paste your ESPN league's link, or type its ID, and pick your team. Couchside reads public ESPN leagues, so there's no sign-in. You can skip this, or add it later in the TV's Teams menu.</p>") +
    problem +
    `<form method="post" action="${escapeHtml(form.action)}">${ticket}` +
    '<label for="league">ESPN league ID or link</label>' +
    `<input class="name" id="league" name="league" required autocomplete="off" autocapitalize="none" spellcheck="false" maxlength="300" inputmode="url" value="${escapeHtml(form.typed ?? '')}">` +
    cookieFields(form.cookies) +
    '<button type="submit">Find the league</button></form></section>'
  );
}

/** The optional steps after a sign-in, each shown when this bridge reads that site. */
export type PairingSteps = { sleeper?: SleeperForm; espn?: EspnForm };

/** A page with a title and a few lines. With `codeForm`, it asks for the TV's code, after `problem` if there is one. */
export function page(title: string, lines: readonly string[], codeForm?: { problem?: string }, steps: PairingSteps = {}): string {
  const paragraphs = lines.map((line) => `<p>${escapeHtml(line)}</p>`).join('');
  const form = codeForm
    ? (codeForm.problem ? `<p class="problem">${escapeHtml(codeForm.problem)}</p>` : '') +
      '<form method="get"><label for="code">The code on your TV</label>' +
      '<input id="code" name="code" required autocomplete="off" autocapitalize="characters" spellcheck="false" maxlength="12">' +
      '<button type="submit">Continue</button></form>'
    : '';
  return (
    '<!doctype html><html lang="en"><head><meta charset="utf-8">' +
    '<meta name="viewport" content="width=device-width,initial-scale=1">' +
    `<title>${escapeHtml(title)} · Couchside</title><style>${STYLE}</style></head>` +
    `<body><main><h1>${escapeHtml(title)}</h1>${paragraphs}${form}${steps.sleeper ? sleeperSection(steps.sleeper) : ''}${steps.espn ? espnSection(steps.espn) : ''}</main>${yahooAttributionFooter()}</body></html>`
  );
}

export function escapeHtml(text: string): string {
  return text.replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
}
