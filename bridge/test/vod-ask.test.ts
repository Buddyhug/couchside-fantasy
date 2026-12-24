import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { Devices } from '../src/devices.js';
import { ASK_MODEL, AskTitles } from '../src/vod/ask.js';
import { memoryDb, PAIRING_CONFIG, testClock } from './helpers/bridge.js';

const KEY = 'sk-ant-made-up-for-tests-0123456789';
const TITLES = [
  { kind: 'tv', title: 'Money Heist', original: 'La casa de papel', year: 2017 },
  { kind: 'movie', title: ' El robo del siglo ', original: '', year: 2020 },
  { kind: 'tv', title: 'money heist', original: 'La casa de papel', year: 2017 },
  { kind: 'movie', title: '', original: '', year: 2020 },
];

type Sent = { url: string; headers: Headers; body: Record<string, unknown> };

/** Claude's Messages API, answering with [titles] or as told. */
function claude(sent: Sent[], how: { status?: number; error?: string; stop?: string; text?: string } = {}) {
  return (async (url: string | URL | Request, init?: RequestInit) => {
    sent.push({ url: String(url), headers: new Headers(init?.headers), body: JSON.parse(String(init?.body)) });
    if (how.status) return Response.json({ type: 'error', error: { type: 'error', message: how.error ?? 'no' } }, { status: how.status, headers: { 'x-should-retry': 'false' } });
    const stop = how.stop ?? 'end_turn';
    return Response.json({
      id: 'msg_1',
      type: 'message',
      role: 'assistant',
      model: ASK_MODEL,
      stop_reason: stop,
      stop_sequence: null,
      content: stop === 'refusal' ? [] : [{ type: 'text', text: how.text ?? JSON.stringify({ titles: TITLES }) }],
      usage: { input_tokens: 1, output_tokens: 1 },
    });
  }) as unknown as typeof fetch;
}

describe('AskTitles', () => {
  it("sends only the request's words, with the key in its header, and tidies the answer", async () => {
    const sent: Sent[] = [];
    const titles = await new AskTitles({ apiKey: KEY, fetch: claude(sent) }).read('a funny heist movie in Spanish');
    expect(titles).toEqual([
      { kind: 'tv', title: 'Money Heist', original: 'La casa de papel', year: '2017' },
      { kind: 'movie', title: 'El robo del siglo', original: 'El robo del siglo', year: '2020' },
    ]);
    expect(sent).toHaveLength(1);
    // However the SDK sends it, the key is in a header and never in the address or the body.
    expect([...(sent[0]?.headers.values() ?? [])].some((v) => v.includes(KEY))).toBe(true);
    expect(sent[0]?.url).not.toContain(KEY);
    expect(sent[0]?.body).toMatchObject({ model: ASK_MODEL, fallbacks: 'default', messages: [{ role: 'user', content: 'a funny heist movie in Spanish' }], output_config: { effort: 'low', format: { type: 'json_schema' } } });
    expect(JSON.stringify(sent[0]?.body)).not.toContain(KEY);
  });

  it('is billed once for the same words in a day, and at most so many times', async () => {
    const sent: Sent[] = [];
    let now = 0;
    const ask = new AskTitles({ apiKey: KEY, dailyLimit: 2, fetch: claude(sent), now: () => now });
    await Promise.all([ask.read('scary movies'), ask.read('Scary  movies')]);
    await ask.read('scary movies');
    expect(sent).toHaveLength(1);
    await ask.read('sad movies');
    await expect(ask.read('old movies')).rejects.toThrow('2 searches');
    await ask.read('sad movies');
    expect(sent).toHaveLength(2);
    now += 25 * 3_600_000;
    await ask.read('scary movies');
    expect(sent).toHaveLength(3);
  });

  it('suggests nothing when the request is declined, and fails on an answer cut short', async () => {
    expect(await new AskTitles({ apiKey: KEY, fetch: claude([], { stop: 'refusal' }) }).read('something')).toEqual([]);
    await expect(new AskTitles({ apiKey: KEY, fetch: claude([], { stop: 'max_tokens', text: '{"titles":[' }) }).read('something')).rejects.toThrow();
    await expect(new AskTitles({ apiKey: KEY, fetch: claude([], { stop: 'schema_enforcement_failed', text: '{}' }) }).read('something')).rejects.toThrow();
  });
});

describe('POST /vod/ask', () => {
  const post = async (ask: AskTitles | undefined, payload: object, paired = true) => {
    const clock = testClock();
    const db = memoryDb();
    const { deviceToken } = new Devices(db, clock.now).add();
    const app = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now, ...(ask ? { ask } : {}) });
    try {
      const res = await app.inject({ method: 'POST', url: '/vod/ask', payload, ...(paired ? { headers: { authorization: `Bearer ${deviceToken}` } } : {}) });
      expect(res.body).not.toContain(KEY);
      return { status: res.statusCode, body: res.json() };
    } finally {
      await app.close();
    }
  };
  const asking = (how?: Parameters<typeof claude>[1]) => new AskTitles({ apiKey: KEY, fetch: claude([], how) });

  it('answers a paired device, and says when there is no key', async () => {
    const text = 'a funny heist movie in Spanish';
    expect((await post(asking(), { text }, false)).status).toBe(401);
    expect(await post(undefined, { text })).toMatchObject({ status: 404, body: { error: 'no_ai_key' } });
    expect((await post(asking(), { text: ' a ' })).status).toBe(400);
    expect((await post(asking(), { text: 'a'.repeat(301) })).status).toBe(400);
    expect((await post(asking(), {})).status).toBe(400);
    const ok = await post(asking(), { text });
    expect(ok.status).toBe(200);
    expect(ok.body.titles).toHaveLength(2);
  });

  it('says what is wrong with the account, and nothing else Claude said', async () => {
    const text = 'a funny heist movie';
    expect(await post(asking({ status: 401 }), { text })).toMatchObject({ status: 502, body: { error: 'ai_key_refused' } });
    expect(await post(asking({ status: 400, error: 'Your credit balance is too low' }), { text })).toMatchObject({ status: 502, body: { error: 'ai_no_credit' } });
    expect(await post(asking({ status: 429 }), { text })).toMatchObject({ status: 503, body: { error: 'ai_busy' } });
    expect(await post(asking({ status: 500, error: 'inner words' }), { text })).toEqual({ status: 502, body: { error: 'ai_unavailable', message: "AI search isn't answering right now." } });
  });
});
