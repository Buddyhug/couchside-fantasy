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

/** A page with a title and a few lines. With `codeForm`, it asks for the TV's code, after `problem` if there is one. */
export function page(title: string, lines: readonly string[], codeForm?: { problem?: string }, sleeper?: SleeperForm): string {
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
    `<body><main><h1>${escapeHtml(title)}</h1>${paragraphs}${form}${sleeper ? sleeperSection(sleeper) : ''}</main></body></html>`
  );
}

export function escapeHtml(text: string): string {
  return text.replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
}
