/**
 * npm run collections [-- --es]: reads the search collections from TMDB the way the bridge does, and says
 * how many titles each has, with the first few. It lists the keywords in src/vod/collection-list.ts that
 * TMDB doesn't have, for whoever changes that list. Needs TMDB_READ_TOKEN in .env, which it never prints.
 */
import { VodCollections } from '../vod/collections.js';
import { TmdbExtras } from '../vod/extras.js';
import { fail, readConfig } from './common.js';

const { tmdbToken } = readConfig();
if (!tmdbToken) fail('TMDB_READ_TOKEN is empty in .env.');
const book = new VodCollections({ tmdb: new TmdbExtras({ token: tmdbToken }) });
const started = Date.now();
const answer = await book.read(process.argv.includes('--es') ? 'es' : 'en').catch((err: unknown) => fail(`TMDB can't be read: ${String(err)}`));
for (const c of answer.collections) {
  console.log(`${c.title} (${c.titles.length}): ${c.titles.slice(0, 12).map((i) => answer.titles[i]?.title).join(' · ')}`);
}
const { requests, failures, unknownKeywords } = book.report;
console.log(`\n${answer.collections.length} collections, ${answer.titles.length} titles, ${Math.round(JSON.stringify(answer).length / 1024)} KB, ${requests} requests in ${((Date.now() - started) / 1000).toFixed(1)} s`);
if (unknownKeywords.length > 0) console.log(`Not TMDB keywords: ${[...new Set(unknownKeywords)].join(', ')}`);
if (failures.length > 0) console.log(`${failures.length} requests failed: ${[...new Set(failures)].slice(0, 5).join('; ')}`);
