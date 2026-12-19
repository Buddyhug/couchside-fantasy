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
}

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
