import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { openDb } from '../src/db/index.js';

const dirs: string[] = [];

afterEach(() => {
  while (dirs.length) {
    const dir = dirs.pop();
    if (dir) rmSync(dir, { recursive: true, force: true });
  }
});

const PIN = { 'x-commissioner-pin': '4242' };
const TV_A = { authorization: 'Bearer tv-a-token' };
const TV_B = { authorization: 'Bearer tv-b-token' };

/** Two paired TVs (tv-a, tv-b) and a Commissioner PIN of 4242. */
async function commissionerApp(db: ReturnType<typeof tempDb>, pin: string | null = '4242') {
  const tokens: Record<string, string> = { 'tv-a-token': 'tv-a', 'tv-b-token': 'tv-b' };
  return buildApp({
    config: { logLevel: 'silent', ...(pin ? { commissionerPin: pin } : {}) },
    db,
    verifyDeviceToken: (token) => (tokens[token] ? { deviceId: tokens[token] } : null),
  });
}

function tempDb() {
  const dir = mkdtempSync(join(tmpdir(), 'couchside-commish-'));
  dirs.push(dir);
  return openDb(dir);
}

describe("Commissioner's Room", () => {
  it('creates, pins, lists, and deletes league updates and serves /commissioner', async () => {
    const db = tempDb();
    const app = await commissionerApp(db);

    const page = await app.inject({ method: 'GET', url: '/commissioner' });
    expect(page.statusCode).toBe(200);
    expect(page.body).toContain("Commissioner's Room");

    const r1 = await app.inject({
      method: 'POST',
      headers: PIN,
      url: '/api/commissioner/posts',
      payload: { title: 'Week 14 Rankings', body: '1. Chuckles\n2. Doo Doo', category: 'rankings', author: 'Commish' },
    });
    expect(r1.statusCode).toBe(201);
    const id1 = (r1.json() as { post: { id: string } }).post.id;

    const r2 = await app.inject({
      method: 'POST',
      headers: PIN,
      url: '/api/commissioner/posts',
      payload: { title: 'Trade Deadline Tonight', body: 'All trades due by 8pm ET.', category: 'alert', pinned: true },
    });
    expect(r2.statusCode).toBe(201);

    const list = await app.inject({ method: 'GET', url: '/api/commissioner/posts', headers: PIN });
    expect(list.statusCode).toBe(200);
    const posts = (list.json() as { posts: Array<{ id: string; title: string; pinned: boolean }> }).posts;
    expect(posts).toHaveLength(2);
    // Pinned post appears first
    expect(posts[0]?.title).toBe('Trade Deadline Tonight');
    expect(posts[0]?.pinned).toBe(true);

    const patch = await app.inject({ method: 'PATCH', url: `/api/commissioner/posts/${id1}`, headers: PIN, payload: { pinned: true } });
    expect(patch.statusCode).toBe(200);

    const del = await app.inject({ method: 'DELETE', url: `/api/commissioner/posts/${id1}`, headers: PIN });
    expect(del.statusCode).toBe(200);

    const after = await app.inject({ method: 'GET', url: '/api/commissioner/posts', headers: PIN });
    expect((after.json() as { posts: unknown[] }).posts).toHaveLength(1);

    await app.close();
    db.close();
  });

  it('enforces COMMISSIONER_PIN when configured', async () => {
    const db = tempDb();
    const app = await buildApp({ config: { logLevel: 'silent', commissionerPin: '4242' }, db });

    const denied = await app.inject({
      method: 'POST',
      url: '/api/commissioner/posts',
      payload: { title: 'Sneaky', body: 'No pin' },
    });
    expect(denied.statusCode).toBe(403);

    const allowed = await app.inject({
      method: 'POST',
      url: '/api/commissioner/posts',
      headers: { 'x-commissioner-pin': '4242' },
      payload: { title: 'Official Update', body: 'Playoffs start next week!' },
    });
    expect(allowed.statusCode).toBe(201);

    await app.close();
    db.close();
  });

  it('creates polls, records & updates votes, and deletes polls', async () => {
    const db = tempDb();
    const app = await commissionerApp(db);

    const created = await app.inject({
      method: 'POST',
      headers: PIN,
      url: '/api/commissioner/polls',
      payload: { question: 'Move trade deadline?', options: ['Yes', 'No'] },
    });
    expect(created.statusCode).toBe(201);
    const pollId = (created.json() as { poll: { id: string } }).poll.id;

    const v1 = await app.inject({
      method: 'POST',
      headers: TV_A,
      url: `/api/commissioner/polls/${pollId}/vote`,
      payload: { voterId: 'team-1', optionIdx: 0 },
    });
    expect(v1.statusCode).toBe(200);
    expect((v1.json() as { poll: { counts: number[]; totalVotes: number } }).poll).toMatchObject({
      counts: [1, 0],
      totalVotes: 1,
    });

    // Changing vote updates rather than double-counting
    const v2 = await app.inject({
      method: 'POST',
      headers: TV_A,
      url: `/api/commissioner/polls/${pollId}/vote`,
      payload: { voterId: 'team-1', optionIdx: 1 },
    });
    expect((v2.json() as { poll: { counts: number[]; totalVotes: number } }).poll).toMatchObject({
      counts: [0, 1],
      totalVotes: 1,
    });

    const del = await app.inject({ method: 'DELETE', url: `/api/commissioner/polls/${pollId}`, headers: PIN });
    expect(del.statusCode).toBe(200);

    await app.close();
    db.close();
  });

  it('votes cleanly on polls beyond the first 10', async () => {
    const db = tempDb();
    const app = await commissionerApp(db);

    let oldestPollId = '';
    for (let i = 0; i < 12; i++) {
      const created = await app.inject({
        method: 'POST',
        headers: PIN,
      url: '/api/commissioner/polls',
        payload: { question: `Poll ${i + 1}?`, options: ['Yes', 'No'] },
      });
      expect(created.statusCode).toBe(201);
      if (i === 0) oldestPollId = (created.json() as { poll: { id: string } }).poll.id;
    }

    const vote = await app.inject({
      method: 'POST',
      headers: TV_A,
      url: `/api/commissioner/polls/${oldestPollId}/vote`,
      payload: { voterId: 'team-9', optionIdx: 0 },
    });
    expect(vote.statusCode).toBe(200);
    expect((vote.json() as { poll: { id: string; counts: number[]; totalVotes: number } }).poll).toMatchObject({
      id: oldestPollId,
      counts: [1, 0],
      totalVotes: 1,
    });

    await app.close();
    db.close();
  });

  it('creates, accepts, settles, and deletes friendly side bets', async () => {
    const db = tempDb();
    const app = await commissionerApp(db);

    const created = await app.inject({
      method: 'POST',
      headers: TV_A,
      url: '/api/commissioner/bets',
      payload: { title: 'Highest Flex scorer wins', stakes: 'Wings', proposer: 'David' },
    });
    expect(created.statusCode).toBe(201);
    const betId = (created.json() as { bet: { id: string; status: string } }).bet.id;
    expect((created.json() as { bet: { status: string } }).bet.status).toBe('open');

    const accepted = await app.inject({
      method: 'PATCH',
      headers: TV_B,
      url: `/api/commissioner/bets/${betId}`,
      payload: { status: 'accepted', opponent: 'Mike' },
    });
    expect(accepted.statusCode).toBe(200);
    expect((accepted.json() as { bet: { status: string; opponent: string } }).bet).toMatchObject({
      status: 'accepted',
      opponent: 'Mike',
    });

    const settled = await app.inject({
      method: 'PATCH',
      headers: TV_B,
      url: `/api/commissioner/bets/${betId}`,
      payload: { status: 'settled', winner: 'David' },
    });
    expect(settled.statusCode).toBe(200);
    expect((settled.json() as { bet: { status: string; winner: string } }).bet).toMatchObject({
      status: 'settled',
      winner: 'David',
    });

    const listed = await app.inject({ method: 'GET', url: '/api/commissioner/bets', headers: TV_A });
    expect((listed.json() as { bets: unknown[] }).bets).toHaveLength(1);

    const del = await app.inject({ method: 'DELETE', url: `/api/commissioner/bets/${betId}`, headers: PIN });
    expect(del.statusCode).toBe(200);

    await app.close();
    db.close();
  });

  it('turns posting and polls off when no COMMISSIONER_PIN is set', async () => {
    const db = tempDb();
    const app = await commissionerApp(db, null);

    const post = await app.inject({ method: 'POST', url: '/api/commissioner/posts', payload: { title: 'Hi', body: 'There' } });
    expect(post.statusCode).toBe(403);
    expect(post.json()).toMatchObject({ error: 'commissioner_disabled' });
    const poll = await app.inject({ method: 'POST', url: '/api/commissioner/polls', headers: TV_A, payload: { question: 'Q?', options: ['a', 'b'] } });
    expect(poll.statusCode).toBe(403);
    const page = await app.inject({ method: 'GET', url: '/commissioner' });
    expect(page.body).toContain('COMMISSIONER_PIN');

    await app.close();
    db.close();
  });

  it('answers nobody who is not paired, signed in or holding the PIN', async () => {
    const db = tempDb();
    const app = await commissionerApp(db);
    const created = await app.inject({ method: 'POST', url: '/api/commissioner/polls', headers: PIN, payload: { question: 'Q?', options: ['a', 'b'] } });
    const pollId = (created.json() as { poll: { id: string } }).poll.id;

    for (const [method, url] of [
      ['GET', '/api/commissioner/posts'],
      ['GET', '/api/commissioner/polls'],
      ['GET', '/api/commissioner/bets'],
      ['POST', `/api/commissioner/polls/${pollId}/vote`],
      ['POST', '/api/commissioner/bets'],
      ['PATCH', '/api/commissioner/bets/x'],
    ] as const) {
      const res = await app.inject({ method, url, payload: { optionIdx: 0, title: 'x' } });
      expect(res.statusCode, `${method} ${url}`).toBe(401);
    }
    const wrongPin = await app.inject({ method: 'GET', url: '/api/commissioner/posts', headers: { 'x-commissioner-pin': '0000' } });
    expect(wrongPin.statusCode).toBe(401);

    await app.close();
    db.close();
  });

  it('counts one vote per device, whatever voterId the body names', async () => {
    const db = tempDb();
    const app = await commissionerApp(db);
    const created = await app.inject({ method: 'POST', url: '/api/commissioner/polls', headers: PIN, payload: { question: 'Q?', options: ['a', 'b'] } });
    const pollId = (created.json() as { poll: { id: string } }).poll.id;
    const vote = (headers: Record<string, string>, voterId: string, optionIdx: number) =>
      app.inject({ method: 'POST', url: `/api/commissioner/polls/${pollId}/vote`, headers, payload: { voterId, optionIdx } });

    await vote(TV_A, 'one', 0);
    await vote(TV_A, 'two', 0);
    await vote(TV_A, 'three', 0);
    const last = await vote(TV_B, 'one', 1);
    expect((last.json() as { poll: { counts: number[]; totalVotes: number } }).poll).toMatchObject({ counts: [1, 1], totalVotes: 2 });

    await app.close();
    db.close();
  });
});
