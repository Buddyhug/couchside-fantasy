import { randomUUID } from 'node:crypto';
import type { Db } from '../db/index.js';

export const COMMISSIONER_CATEGORIES = ['update', 'rankings', 'trade', 'rules', 'alert'] as const;
export type CommissionerCategory = (typeof COMMISSIONER_CATEGORIES)[number];

export type CommissionerPost = {
  id: string;
  leagueId: string;
  title: string;
  body: string;
  category: CommissionerCategory;
  pinned: boolean;
  author: string;
  createdAt: string;
};

type PostRow = {
  id: string;
  league_id: string;
  title: string;
  body: string;
  category: string;
  pinned: number;
  author: string;
  created_at: string;
};

export type NewCommissionerPost = {
  leagueId?: string;
  title: string;
  body: string;
  category?: CommissionerCategory;
  pinned?: boolean;
  author?: string;
};

/** Persistent store for Commissioner's Room league updates and announcements. */
export class CommissionerStore {
  private readonly db: Db;
  private readonly now: () => number;

  constructor(db: Db, now: () => number = Date.now) {
    this.db = db;
    this.now = now;
  }

  list(leagueId?: string, limit = 30): CommissionerPost[] {
    const capped = Math.max(1, Math.min(limit, 100));
    const rows = leagueId
      ? (this.db
          .prepare(
            `SELECT id, league_id, title, body, category, pinned, author, created_at
             FROM commissioner_posts
             WHERE league_id = ? OR league_id = 'all'
             ORDER BY pinned DESC, created_at DESC
             LIMIT ?`,
          )
          .all(leagueId, capped) as PostRow[])
      : (this.db
          .prepare(
            `SELECT id, league_id, title, body, category, pinned, author, created_at
             FROM commissioner_posts
             ORDER BY pinned DESC, created_at DESC
             LIMIT ?`,
          )
          .all(capped) as PostRow[]);
    return rows.map(toPost);
  }

  create(input: NewCommissionerPost): CommissionerPost {
    const title = input.title.trim().slice(0, 120);
    const body = input.body.trim().slice(0, 2000);
    if (!title || !body) throw new Error('Title and body are required');
    const category: CommissionerCategory = COMMISSIONER_CATEGORIES.includes(input.category ?? 'update')
      ? (input.category ?? 'update')
      : 'update';
    const post: CommissionerPost = {
      id: randomUUID(),
      leagueId: input.leagueId?.trim() || 'all',
      title,
      body,
      category,
      pinned: Boolean(input.pinned),
      author: input.author?.trim().slice(0, 60) || 'Commissioner',
      createdAt: new Date(this.now()).toISOString(),
    };
    this.db
      .prepare(
        `INSERT INTO commissioner_posts (id, league_id, title, body, category, pinned, author, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
      )
      .run(post.id, post.leagueId, post.title, post.body, post.category, post.pinned ? 1 : 0, post.author, post.createdAt);
    return post;
  }

  setPinned(id: string, pinned: boolean): boolean {
    const res = this.db.prepare('UPDATE commissioner_posts SET pinned = ? WHERE id = ?').run(pinned ? 1 : 0, id);
    return res.changes > 0;
  }

  remove(id: string): boolean {
    const res = this.db.prepare('DELETE FROM commissioner_posts WHERE id = ?').run(id);
    return res.changes > 0;
  }

  listPolls(leagueId?: string, limit = 10): CommissionerPoll[] {
    const capped = Math.max(1, Math.min(limit, 30));
    const rows = leagueId
      ? (this.db
          .prepare(
            `SELECT id, league_id, question, options_json, closed, created_at
             FROM commissioner_polls
             WHERE league_id = ? OR league_id = 'all'
             ORDER BY created_at DESC
             LIMIT ?`,
          )
          .all(leagueId, capped) as PollRow[])
      : (this.db
          .prepare(
            `SELECT id, league_id, question, options_json, closed, created_at
             FROM commissioner_polls
             ORDER BY created_at DESC
             LIMIT ?`,
          )
          .all(capped) as PollRow[]);
    const countStmt = this.db.prepare(
      'SELECT option_idx, COUNT(*) AS c FROM commissioner_votes WHERE poll_id = ? GROUP BY option_idx',
    );
    return rows.map((row) => this.#hydratePoll(row, countStmt));
  }

  #hydratePoll(
    row: PollRow,
    countStmt = this.db.prepare('SELECT option_idx, COUNT(*) AS c FROM commissioner_votes WHERE poll_id = ? GROUP BY option_idx'),
  ): CommissionerPoll {
    let options: string[] = [];
    try {
      const parsed: unknown = JSON.parse(row.options_json);
      if (Array.isArray(parsed)) options = parsed.filter((x): x is string => typeof x === 'string');
    } catch {
      options = [];
    }
    const counts = options.map(() => 0);
    const tally = countStmt.all(row.id) as Array<{ option_idx: number; c: number }>;
    for (const t of tally) {
      if (t.option_idx >= 0 && t.option_idx < counts.length) counts[t.option_idx] = t.c;
    }
    return {
      id: row.id,
      leagueId: row.league_id,
      question: row.question,
      options,
      counts,
      totalVotes: counts.reduce((a, b) => a + b, 0),
      closed: row.closed !== 0,
      createdAt: row.created_at,
    };
  }

  createPoll(input: { leagueId?: string; question: string; options: string[] }): CommissionerPoll {
    const question = input.question.trim().slice(0, 180);
    const options = input.options.map((o) => o.trim().slice(0, 80)).filter(Boolean).slice(0, 6);
    if (!question || options.length < 2) throw new Error('Question and at least 2 options are required');
    const id = randomUUID();
    const leagueId = input.leagueId?.trim() || 'all';
    const createdAt = new Date(this.now()).toISOString();
    this.db
      .prepare(
        `INSERT INTO commissioner_polls (id, league_id, question, options_json, closed, created_at)
         VALUES (?, ?, ?, ?, 0, ?)`,
      )
      .run(id, leagueId, question, JSON.stringify(options), createdAt);
    return {
      id,
      leagueId,
      question,
      options,
      counts: options.map(() => 0),
      totalVotes: 0,
      closed: false,
      createdAt,
    };
  }

  votePoll(pollId: string, voterId: string, optionIdx: number): CommissionerPoll | null {
    const row = this.db
      .prepare('SELECT id, league_id, question, options_json, closed, created_at FROM commissioner_polls WHERE id = ?')
      .get(pollId) as PollRow | undefined;
    if (!row || row.closed !== 0) return null;
    const options = JSON.parse(row.options_json) as string[];
    if (!Number.isInteger(optionIdx) || optionIdx < 0 || optionIdx >= options.length) return null;
    const cleanVoter = voterId.trim().slice(0, 64) || 'anonymous';
    this.db
      .prepare(
        `INSERT INTO commissioner_votes (poll_id, voter_id, option_idx, voted_at)
         VALUES (?, ?, ?, ?)
         ON CONFLICT(poll_id, voter_id) DO UPDATE SET option_idx = excluded.option_idx, voted_at = excluded.voted_at`,
      )
      .run(pollId, cleanVoter, optionIdx, new Date(this.now()).toISOString());
    return this.#hydratePoll(row);
  }

  removePoll(pollId: string): boolean {
    const res = this.db.prepare('DELETE FROM commissioner_polls WHERE id = ?').run(pollId);
    return res.changes > 0;
  }
}

export type CommissionerPoll = {
  id: string;
  leagueId: string;
  question: string;
  options: string[];
  counts: number[];
  totalVotes: number;
  closed: boolean;
  createdAt: string;
};

type PollRow = {
  id: string;
  league_id: string;
  question: string;
  options_json: string;
  closed: number;
  created_at: string;
};

function toPost(row: PostRow): CommissionerPost {
  const cat = COMMISSIONER_CATEGORIES.includes(row.category as CommissionerCategory)
    ? (row.category as CommissionerCategory)
    : 'update';
  return {
    id: row.id,
    leagueId: row.league_id,
    title: row.title,
    body: row.body,
    category: cat,
    pinned: row.pinned !== 0,
    author: row.author,
    createdAt: row.created_at,
  };
}
