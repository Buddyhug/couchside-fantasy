/**
 * npm run matches -- <recording>: matches each game in a recorded game day to the
 * channels its guides listed (HANDOFF 4.3), to check the matcher against a real Sunday.
 * Phase 3's checklist wants it right for 90% of a Sunday's games (HANDOFF §7). It prints
 * each game's channels, best first, and for a game with none, the listings that came
 * closest. It reads only the recording.
 *
 *   npm run matches -- data/recordings/2026-12-20_08-00.jsonl.br
 *   npm run matches -- data/recordings/2026-12-20_08-00.jsonl.br --why
 */
import { parseArgs } from 'node:util';
import { homeMarket } from '../match/market.js';
import { matchReport, recordedDay } from '../match/recorded.js';
import { openRecording, RecordingFormatError } from '../replay/recording.js';
import { count, fail, readConfig } from './common.js';

const USAGE = 'Usage: npm run matches -- <recording> [--why]   (--why: say what each pick was scored on)';

function options(args: string[]): { path: string; why: boolean } {
  try {
    const { values, positionals } = parseArgs({ args, allowPositionals: true, options: { why: { type: 'boolean' }, help: { type: 'boolean', short: 'h' } } });
    if (values.help) {
      console.log(USAGE);
      process.exit(0);
    }
    const [path] = positionals;
    if (!path || positionals.length > 1) fail(USAGE);
    return { path, why: values.why ?? false };
  } catch (err) {
    fail(`${err instanceof Error ? err.message : String(err)}\n${USAGE}`);
  }
}

const asked = options(process.argv.slice(2));
const recording = await openRecording(asked.path).catch((err: unknown) => {
  fail(err instanceof RecordingFormatError ? err.message : `Can't read ${asked.path}: ${(err as Error).message}`);
});
const day = await recordedDay(recording.header, recording.entries);
if (day.guides.length === 0) {
  fail('This recording has no guides. Record a game day with your sources in .env (bridge/README.md, "Your guides in the recording").');
}

const home = homeMarket(readConfig().guides.homeMarket);
const report = matchReport(day, home ? { why: asked.why, home } : { why: asked.why });
console.log(`Matching ${count(report.covered, 'game')} to the channels your sources' guides listed (${day.guides.map((g) => g.sourceId).join(', ')}, in that order):\n`);
for (const line of report.lines) console.log(line);
console.log('');
if (report.covered > 0) {
  const share = Math.round((100 * report.matched) / report.covered);
  console.log(`A channel for ${report.matched} of ${report.covered} games (${share}%). Phase 3 wants 90% right: check each pick against what was on.`);
}
if (report.outside > 0) console.log(`${count(report.outside, 'game')} outside the time the guides covered left out.`);
if (day.failures > 0) console.log(`${count(day.failures, 'guide read')} failed during the day; the recording says why.`);
if (recording.truncated) console.log('The recording stops partway through its last entry: it was cut off while recording.');
