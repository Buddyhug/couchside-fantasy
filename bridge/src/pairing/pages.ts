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
].join('');

/** A page with a title and a few lines. With `codeForm`, it asks for the TV's code, after `problem` if there is one. */
export function page(title: string, lines: readonly string[], codeForm?: { problem?: string }): string {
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
    `<body><main><h1>${escapeHtml(title)}</h1>${paragraphs}${form}</main></body></html>`
  );
}

export function escapeHtml(text: string): string {
  return text.replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
}
