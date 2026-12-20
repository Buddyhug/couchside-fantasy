import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { GroupMeBridge } from '../src/chat/groupme.js';
import type { ChatMessage } from '../src/chat/types.js';
import type { Fetch } from '../src/yahoo/oauth.js';
import { memoryDb } from './helpers/bridge.js';

describe('GroupMeBridge', () => {
  const sampleMsg: ChatMessage = {
    id: 'm1',
    leagueId: '470.l.1',
    userId: '470.l.1.t.3',
    userName: 'David',
    teamName: 'Couch Potatoes',
    text: 'BOOM!',
    wallTime: '2026-12-20T18:30:00Z',
    kind: 'taunt',
    reactions: {},
  };

  it('posts Couchside messages to GroupMe and skips GroupMe-originated messages to prevent loops', async () => {
    const calls: { url: string; body: unknown }[] = [];
    const fetch: Fetch = async (input, init) => {
      calls.push({ url: String(input), body: JSON.parse(String(init?.body)) });
      return new Response('', { status: 202 });
    };
    const gm = new GroupMeBridge({ config: { botId: 'bot-123', leagueId: '470.l.1' }, fetch });

    expect(await gm.postFromCouchside({ ...sampleMsg, userId: 'groupme:99' })).toBe(false);
    expect(await gm.postFromCouchside({ ...sampleMsg, leagueId: 'other-league' })).toBe(false);
    expect(await gm.postFromCouchside(sampleMsg)).toBe(true);
    expect(calls).toHaveLength(1);
    expect(calls[0]!.body).toEqual({ bot_id: 'bot-123', text: 'Couch Potatoes: BOOM!' });
  });

  it('parses incoming webhooks, ignores bots, deduplicates, and truncates to 140 chars', () => {
    const gm = new GroupMeBridge({ config: { groupId: 'g1', webhookSecret: 's3cr3t' } });
    expect(gm.verifyWebhookSecret('s3cr3t')).toBe(true);
    expect(gm.verifyWebhookSecret('wrong')).toBe(false);
    const open = new GroupMeBridge({ config: { groupId: 'g1' } });
    expect(open.acceptsWebhook).toBe(false);
    expect(open.verifyWebhookSecret(undefined)).toBe(false);
    expect(open.verifyWebhookSecret('')).toBe(false);

    expect(gm.handleWebhook({ id: '1', group_id: 'g1', sender_type: 'bot', name: 'Bot', text: 'echo' })).toBeNull();
    expect(gm.handleWebhook({ id: '2', group_id: 'other', sender_type: 'user', name: 'Mike', text: 'hi' })).toBeNull();

    const first = gm.handleWebhook({ id: '3', group_id: 'g1', sender_type: 'user', sender_id: 'u7', name: 'Mike', text: 'a'.repeat(150) });
    expect(first).toMatchObject({ groupMeId: '3', userId: 'groupme:u7', name: 'Mike' });
    expect([...first!.text].length).toBe(140);
    // Duplicate ID is ignored.
    expect(gm.handleWebhook({ id: '3', group_id: 'g1', sender_type: 'user', sender_id: 'u7', name: 'Mike', text: 'dup' })).toBeNull();
  });

  it('seeds since_id on first LAN poll and returns new user messages on subsequent polls using X-Access-Token', async () => {
    const headersSeen: string[] = [];
    const urlsSeen: string[] = [];
    let call = 0;
    const fetch: Fetch = async (input, init) => {
      urlsSeen.push(String(input));
      headersSeen.push(String((init?.headers as Record<string, string>)['X-Access-Token']));
      call++;
      if (call === 1) {
        return new Response(JSON.stringify({ response: { messages: [{ id: '100', group_id: 'g1', sender_type: 'user', sender_id: 'u1', name: 'Old', text: 'old' }] } }), { status: 200 });
      }
      return new Response(
        JSON.stringify({
          response: {
            messages: [
              { id: '102', group_id: 'g1', sender_type: 'user', sender_id: 'u2', name: 'Sarah', text: 'Touchdown!' },
              { id: '101', group_id: 'g1', sender_type: 'bot', sender_id: 'b1', name: 'Couchside', text: 'echo' },
            ],
          },
        }),
        { status: 200 },
      );
    };
    const gm = new GroupMeBridge({ config: { groupId: 'g1', accessToken: 'tok-xyz' }, fetch });

    expect(await gm.pollOnce()).toEqual([]);
    const next = await gm.pollOnce();
    expect(next).toEqual([{ groupMeId: '102', userId: 'groupme:u2', name: 'Sarah', text: 'Touchdown!' }]);
    expect(headersSeen).toEqual(['tok-xyz', 'tok-xyz']);
    expect(urlsSeen.every((u) => !u.includes('tok-xyz'))).toBe(true);
  });

  it('exposes POST /webhooks/groupme with secret validation', async () => {
    const app = await buildApp({
      config: { logLevel: 'silent', groupme: { groupId: 'g1', webhookSecret: 'abc', botId: undefined, accessToken: undefined, leagueId: undefined } },
      db: memoryDb(),
    });
    const denied = await app.inject({ method: 'POST', url: '/webhooks/groupme', payload: { id: '1', group_id: 'g1', sender_type: 'user', name: 'Mike', text: 'hi' } });
    expect(denied.statusCode).toBe(403);

    const ok = await app.inject({
      method: 'POST',
      url: '/webhooks/groupme?secret=abc',
      payload: { id: '1', group_id: 'g1', sender_type: 'user', name: 'Mike', text: 'hi' },
    });
    expect(ok.statusCode).toBe(204);
    await app.close();
  });

  it('turns the webhook down without GROUPME_WEBHOOK_SECRET, so nobody can post into chat under any name', async () => {
    const app = await buildApp({
      config: { logLevel: 'silent', groupme: { groupId: 'g1', webhookSecret: undefined, botId: 'bot-1', accessToken: undefined, leagueId: undefined } },
      db: memoryDb(),
    });
    for (const url of ['/webhooks/groupme', '/webhooks/groupme?secret=', '/webhooks/groupme?secret=anything']) {
      const res = await app.inject({ method: 'POST', url, payload: { id: '1', group_id: 'g1', sender_type: 'user', name: 'Commissioner', text: 'Trade approved' } });
      expect(res.statusCode).toBe(403);
      expect(res.json()).toMatchObject({ error: 'webhook_disabled' });
    }
    await app.close();
  });
});
