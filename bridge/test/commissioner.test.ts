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

function tempDb() {
  const dir = mkdtempSync(join(tmpdir(), 'couchside-commish-'));
  dirs.push(dir);
  return openDb(dir);
}

describe("Commissioner's Room", () => {
  it('creates, pins, lists, and deletes league updates and serves /commissioner', async () => {
    const db = tempDb();
    const app = await buildApp({ config: { logLevel: 'silent' }, db });

    const page = await app.inject({ method: 'GET', url: '/commissioner' });
    expect(page.statusCode).toBe(200);
    expect(page.body).toContain("Commissioner's Room");

    const r1 = await app.inject({
      method: 'POST',
      url: '/api/commissioner/posts',
      payload: { title: 'Week 14 Rankings', body: '1. Chuckles\n2. Doo Doo', category: 'rankings', author: 'Commish' },
    });
    expect(r1.statusCode).toBe(201);
    const id1 = (r1.json() as { post: { id: string } }).post.id;

    const r2 = await app.inject({
      method: 'POST',
      url: '/api/commissioner/posts',
      payload: { title: 'Trade Deadline Tonight', body: 'All trades due by 8pm ET.', category: 'alert', pinned: true },
    });
    expect(r2.statusCode).toBe(201);

    const list = await app.inject({ method: 'GET', url: '/api/commissioner/posts' });
    expect(list.statusCode).toBe(200);
    const posts = (list.json() as { posts: Array<{ id: string; title: string; pinned: boolean }> }).posts;
    expect(posts).toHaveLength(2);
    // Pinned post appears first
    expect(posts[0]?.title).toBe('Trade Deadline Tonight');
    expect(posts[0]?.pinned).toBe(true);

    const patch = await app.inject({ method: 'PATCH', url: `/api/commissioner/posts/${id1}`, payload: { pinned: true } });
    expect(patch.statusCode).toBe(200);

    const del = await app.inject({ method: 'DELETE', url: `/api/commissioner/posts/${id1}` });
    expect(del.statusCode).toBe(200);

    const after = await app.inject({ method: 'GET', url: '/api/commissioner/posts' });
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
    const app = await buildApp({ config: { logLevel: 'silent' }, db });

    const created = await app.inject({
      method: 'POST',
      url: '/api/commissioner/polls',
      payload: { question: 'Move trade deadline?', options: ['Yes', 'No'] },
    });
    expect(created.statusCode).toBe(201);
    const pollId = (created.json() as { poll: { id: string } }).poll.id;

    const v1 = await app.inject({
      method: 'POST',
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
      url: `/api/commissioner/polls/${pollId}/vote`,
      payload: { voterId: 'team-1', optionIdx: 1 },
    });
    expect((v2.json() as { poll: { counts: number[]; totalVotes: number } }).poll).toMatchObject({
      counts: [0, 1],
      totalVotes: 1,
    });

    const del = await app.inject({ method: 'DELETE', url: `/api/commissioner/polls/${pollId}` });
    expect(del.statusCode).toBe(200);

    await app.close();
    db.close();
  });

  it('votes cleanly on polls beyond the first 10', async () => {
    const db = tempDb();
    const app = await buildApp({ config: { logLevel: 'silent' }, db });

    let oldestPollId = '';
    for (let i = 0; i < 12; i++) {
      const created = await app.inject({
        method: 'POST',
        url: '/api/commissioner/polls',
        payload: { question: `Poll ${i + 1}?`, options: ['Yes', 'No'] },
      });
      expect(created.statusCode).toBe(201);
      if (i === 0) oldestPollId = (created.json() as { poll: { id: string } }).poll.id;
    }

    const vote = await app.inject({
      method: 'POST',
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
    const app = await buildApp({ config: { logLevel: 'silent' }, db });

    const created = await app.inject({
      method: 'POST',
      url: '/api/commissioner/bets',
      payload: { title: 'Highest Flex scorer wins', stakes: 'Wings', proposer: 'David' },
    });
    expect(created.statusCode).toBe(201);
    const betId = (created.json() as { bet: { id: string; status: string } }).bet.id;
    expect((created.json() as { bet: { status: string } }).bet.status).toBe('open');

    const accepted = await app.inject({
      method: 'PATCH',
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
      url: `/api/commissioner/bets/${betId}`,
      payload: { status: 'settled', winner: 'David' },
    });
    expect(settled.statusCode).toBe(200);
    expect((settled.json() as { bet: { status: string; winner: string } }).bet).toMatchObject({
      status: 'settled',
      winner: 'David',
    });

    const listed = await app.inject({ method: 'GET', url: '/api/commissioner/bets' });
    expect((listed.json() as { bets: unknown[] }).bets).toHaveLength(1);

    const del = await app.inject({ method: 'DELETE', url: `/api/commissioner/bets/${betId}` });
    expect(del.statusCode).toBe(200);

    await app.close();
    db.close();
  });
});
