import { describe, expect, it } from 'vitest';
import { readFeed, TeamFeeds } from '../src/sports/teamfeed.js';

const now = Date.parse('2026-12-24T21:00:00Z');

// Made-up stories in the shapes the real feeds had on Dec 24 2026.
const google = `<?xml version="1.0" encoding="UTF-8"?><rss version="2.0"><channel><title>x - Google Noticias</title>
<item><title>Vuelve al campo - Colombia.com</title><link>https://news.google.com/rss/articles/AAA?oc=5</link><guid isPermaLink="false">AAA</guid><pubDate>Thu, 24 Dec 2026 04:41:04 GMT</pubDate><description>&lt;a href="https://news.google.com/x"&gt;Vuelve al campo&lt;/a&gt;&amp;nbsp;&lt;font&gt;Colombia.com&lt;/font&gt;</description><source url="https://www.colombia.com">Colombia.com</source></item>
<item><title>Richard Ríos, figura - El Tiempo</title><link>https://news.google.com/rss/articles/BBB?oc=5</link><pubDate>Wed, 23 Dec 2026 10:00:00 GMT</pubDate><source url="https://www.eltiempo.com">El Tiempo</source></item>
<item><title>Muy viejo - X</title><link>https://news.google.com/rss/articles/CCC</link><pubDate>Wed, 02 Sep 2026 10:00:00 GMT</pubDate><source url="https://x.com">X</source></item></channel></rss>`;
const tiempo = `<rss><channel><item><title><![CDATA[Richard Ríos, figura]]></title><link>https://www.eltiempo.com/a</link><description><![CDATA[<p>Jug&oacute; 90 minutos &amp; gan&#243;.</p>]]></description><pubDate>2026-12-23T05:10:00-05:00</pubDate><enclosure type="image/jpeg" length="" url="https://www.eltiempo.com/a.jpg"/></item>
<item><title>Medellín se refuerza</title><link>https://www.eltiempo.com/b</link><pubDate>2026-12-24T14:53:26-05:00</pubDate></item></channel></rss>`;
const as = `<rss><channel><item><title>La Selección Colombia, lista</title><link>https://colombia.as.com/a</link><pubDate>Thu, 24 Dec 2026 12:00:00 GMT</pubDate><media:content url="https://as.com/a.mp4" type="video/mp4"><media:title>otra cosa</media:title><media:thumbnail url="https://as.com/a.jpg"/></media:content></item></channel></rss>`;
const video = (id: string, title: string) =>
  `<entry><id>yt:video:${id}</id><yt:videoId>${id}</yt:videoId><title>${title}</title><link rel="alternate" href="https://www.youtube.com/watch?v=${id}"/><author><name>Gol Caracol</name><uri>https://www.youtube.com/channel/x</uri></author><published>2026-12-24T14:00:25+00:00</published><media:group><media:title>${title}</media:title><media:content url="https://www.youtube.com/v/${id}" type="application/x-shockwave-flash"/><media:thumbnail url="https://i2.ytimg.com/vi/${id}/hqdefault.jpg"/></media:group></entry>`;
const ittihad = `<feed>${video('ccccccccccc', 'ملخص مباراة الاتحاد والشباب').replace('Gol Caracol', 'Ittihad Club')}${video('ddddddddddd', 'التدريبات')}</feed>`;
const caracol = `<feed><title>Gol Caracol</title>${video('aaaaaaaaaaa', 'Goles de Richard Rios')}${video('bbbbbbbbbbb', 'Liga BetPlay en vivo')}</feed>`;

const answers = (url: string): string | undefined => {
  if (url.includes('news.google.com')) return google;
  if (url.includes('futbol-colombiano')) return tiempo;
  if (url.includes('as.com')) return as;
  if (url.includes('UCXXOzmyYvDtaijm5i303Tng')) return caracol;
  if (url.includes('UCivJETAP4VD7rXRgjdpVwNw')) return ittihad;
  return undefined;
};

describe('the Colombia page feeds', () => {
  it('reads RSS in the shapes the papers write it, as plain text', () => {
    expect(readFeed(google)[0]).toEqual({ kind: 'news', title: 'Vuelve al campo', source: 'Colombia.com', url: 'https://news.google.com/rss/articles/AAA?oc=5', at: '2026-12-24T04:41:04.000Z' });
    expect(readFeed(tiempo)[0]).toMatchObject({ summary: 'Jugó 90 minutos & ganó.', image: 'https://www.eltiempo.com/a.jpg', at: '2026-12-23T10:10:00.000Z' });
    expect(readFeed(as)[0]).toMatchObject({ title: 'La Selección Colombia, lista', image: 'https://as.com/a.jpg' });
  });

  it('reads a YouTube channel, and leaves out what has no safe link', () => {
    expect(readFeed(caracol)[0]).toMatchObject({ kind: 'video', videoId: 'aaaaaaaaaaa', source: 'Gol Caracol', image: 'https://i2.ytimg.com/vi/aaaaaaaaaaa/hqdefault.jpg' });
    expect(readFeed('<rss><item><title>x</title><link>javascript:alert(1)</link><pubDate>Thu, 24 Dec 2026 12:00:00 GMT</pubDate></item></rss>')).toEqual([]);
    expect(readFeed('<html><body>Not a feed</p>')).toEqual([]);
  });

  it("keeps what's about them, newest first, a story once and with its picture", async () => {
    const asked: string[] = [];
    const feeds = new TeamFeeds({
      now: () => now,
      fetch: (async (url: string) => {
        asked.push(url);
        const body = answers(url);
        return new Response(body ?? '', { status: body ? 200 : 500 });
      }) as typeof fetch,
    });
    const rios = await feeds.read('rios');
    expect(rios.items.map((i) => i.title)).toEqual(['Resumen del partido · Ittihad Club', 'Goles de Richard Rios', 'Vuelve al campo', 'Richard Ríos, figura']);
    expect(rios.items[3]).toMatchObject({ source: 'El Tiempo', image: 'https://www.eltiempo.com/a.jpg' });
    expect((await feeds.read('colombia')).items.map((i) => i.title)).toContain('La Selección Colombia, lista');
    const before = asked.filter((u) => u.includes('as.com')).length;
    await feeds.read('rios');
    expect(before).toBe(1);
    expect(asked.filter((u) => u.includes('as.com'))).toHaveLength(1);
  });

  it('says so when nothing answers', async () => {
    const feeds = new TeamFeeds({ now: () => now, fetch: (async () => new Response('', { status: 503 })) as typeof fetch });
    await expect(feeds.read('rios')).rejects.toThrow('no feed answered');
  });
});
