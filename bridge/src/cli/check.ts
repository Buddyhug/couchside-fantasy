/**
 * npm run check: whether this bridge is ready for a real Yahoo sign-in (HANDOFF §7,
 * Phase 1). It looks at .env, asks Yahoo whether it knows the app, checks that the
 * bridge runs and that PUBLIC_URL reaches it, and, once this computer is paired, shows
 * the matchup the bridge would send a TV. Then it reads your sources' channel lists and
 * guides (Phase 3) and shows what they list about the NFL this week. It changes nothing,
 * and never prints a secret or a source's link.
 *
 *   npm run check                                    # the bridge at http://localhost:<PORT>
 *   npm run check -- --bridge http://localhost:8787
 *   npm run check -- --no-guides                     # skip reading the guides
 */
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { runChecks, type Mark, type Section } from '../setup/check.js';
import { guideSection } from '../setup/guides.js';
import { count, fail, readConfig } from './common.js';

const USAGE = 'Usage: npm run check -- [--bridge <address>] [--no-guides]   (default: http://localhost:<PORT in .env>)';
const TOKEN_FILE = join('data', 'device-token');
const MARKS: Record<Mark, string> = { ok: 'ok', problem: '!!', note: '..' };

function options(args: string[]): { bridge: string | undefined; guides: boolean } {
  try {
    const { values } = parseArgs({
      args,
      options: { bridge: { type: 'string' }, 'no-guides': { type: 'boolean' }, help: { type: 'boolean', short: 'h' } },
    });
    if (values.help) {
      console.log(USAGE);
      process.exit(0);
    }
    if (values.bridge !== undefined && !URL.canParse(values.bridge)) fail(`Not an address: ${values.bridge}`);
    return { bridge: values.bridge, guides: !values['no-guides'] };
  } catch (err) {
    fail(`${err instanceof Error ? err.message : String(err)}\n${USAGE}`);
  }
}

const asked = options(process.argv.slice(2));
const config = readConfig();
const bridge = asked.bridge ?? `http://localhost:${config.port}`;
const deviceToken = existsSync(TOKEN_FILE) ? readFileSync(TOKEN_FILE, 'utf8').trim() || undefined : undefined;

console.log("Is the bridge ready for a real Yahoo sign-in (Phase 1), and can it read your sources' guides (Phase 3)? (HANDOFF §7)");
let problems = 0;
function print(section: Section): void {
  console.log(`\n${section.title}`);
  for (const finding of section.findings) {
    if (finding.mark === 'problem') problems++;
    console.log(`  ${MARKS[finding.mark]}  ${finding.text}`);
    for (const line of finding.detail ?? []) console.log(`        ${line}`);
  }
}
for (const section of await runChecks({ config, bridge, deviceToken })) print(section);
if (asked.guides) {
  console.log("\nReading your sources' channel lists and guides. A big guide can take a few minutes (--no-guides skips this).");
  print(await guideSection(config));
}
console.log(problems ? `\n${count(problems, 'problem')} to fix (marked !!).` : '\nNo problems found.');
process.exit(problems ? 1 : 0);
