import { existsSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import Database from 'better-sqlite3';
import { afterEach, describe, expect, it } from 'vitest';
import { isDbHealthy, migrate, MIGRATIONS, openDb, type Db, type Migration } from '../src/db/index.js';

const openDbs: Db[] = [];
const tempDirs: string[] = [];

afterEach(() => {
  // Close before deleting: Windows won't remove a database file that is still open.
  for (const db of openDbs.splice(0)) if (db.open) db.close();
  for (const dir of tempDirs.splice(0)) rmSync(dir, { recursive: true, force: true });
});

function track(db: Db): Db {
  openDbs.push(db);
  return db;
}

/** A data folder path that doesn't exist yet, inside a fresh temp folder. */
function newDataDir(): string {
  const parent = mkdtempSync(join(tmpdir(), 'couchside-bridge-'));
  tempDirs.push(parent);
  return join(parent, 'data');
}

// Listed out of order on purpose: id 2 needs the table that id 1 creates.
const NOTES: Migration[] = [
  { id: 2, name: 'add body', sql: 'ALTER TABLE notes ADD COLUMN body TEXT' },
  { id: 1, name: 'create notes', sql: 'CREATE TABLE notes (id INTEGER PRIMARY KEY)' },
];

describe('openDb', () => {
  it('creates the data folder and a WAL-mode database', () => {
    const dataDir = newDataDir();
    const db = track(openDb(dataDir));

    expect(existsSync(join(dataDir, 'bridge.db'))).toBe(true);
    expect(db.pragma('journal_mode', { simple: true })).toBe('wal');
    expect(db.pragma('foreign_keys', { simple: true })).toBe(1);
    expect(isDbHealthy(db)).toBe(true);
  });

  it("makes the bridge's tables", () => {
    const db = track(openDb(newDataDir()));
    const tables = db.prepare("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").pluck().all();
    expect(tables).toEqual(['apns_tokens', 'channel_overrides', 'chat_messages', 'chat_reactions', 'cloud_backups', 'commissioner_polls', 'commissioner_posts', 'commissioner_votes', 'device_settings', 'device_teams', 'devices', 'espn_cookies', 'espn_leagues', 'league_rules', 'pairings', 'schema_migrations', 'side_bets', 'sleeper_accounts', 'spotify_tokens', 'yahoo_tokens']);
    expect(db.prepare('SELECT id FROM schema_migrations').pluck().all()).toEqual(MIGRATIONS.map((m) => m.id));
  });

  it('keeps applied migrations across restarts', () => {
    const dataDir = newDataDir();
    track(openDb(dataDir, NOTES)).close();
    const db = track(openDb(dataDir, NOTES));

    expect(db.prepare('SELECT id FROM schema_migrations ORDER BY id').pluck().all()).toEqual([1, 2]);
  });
});

describe('migrate', () => {
  it('applies pending migrations once, in id order', () => {
    const db = track(new Database(':memory:'));

    expect(migrate(db, NOTES)).toEqual([1, 2]);
    expect(migrate(db, NOTES)).toEqual([]);
    expect(migrate(db, [...NOTES, { id: 3, name: 'index body', sql: 'CREATE INDEX notes_body ON notes (body)' }])).toEqual([3]);
  });

  it('rolls back a failing migration and records nothing for it', () => {
    const db = track(new Database(':memory:'));

    expect(() => migrate(db, [{ id: 1, name: 'broken', sql: 'CREATE TABLE half (id INTEGER); NOT SQL' }])).toThrow();
    expect(db.prepare('SELECT count(*) FROM schema_migrations').pluck().get()).toBe(0);
    expect(db.prepare("SELECT count(*) FROM sqlite_master WHERE name = 'half'").pluck().get()).toBe(0);
  });

  it('refuses duplicate ids', () => {
    const db = track(new Database(':memory:'));
    const first = NOTES[1]!;
    expect(() => migrate(db, [first, { ...first, name: 'again' }])).toThrow(/Duplicate migration ids/);
  });
});

describe('isDbHealthy', () => {
  it('is false once the connection is closed', () => {
    const db = new Database(':memory:');
    db.close();
    expect(isDbHealthy(db)).toBe(false);
  });
});

describe('the followed teams migration', () => {
  it("copies each device's team into its followed teams", () => {
    const db = new Database(':memory:');
    migrate(db, MIGRATIONS.filter((m) => m.id < 11));
    db.prepare("INSERT INTO devices (id, token_hash, created_at) VALUES ('tv-1', 'h', '2026-12-01T00:00:00.000Z')").run();
    db.prepare(
      "INSERT INTO device_settings (device_id, league_id, team_id, sources, updated_at) VALUES ('tv-1', '470.l.10001', '470.l.10001.t.3', NULL, '2026-12-02T00:00:00.000Z')",
    ).run();
    migrate(db, MIGRATIONS);
    expect(db.prepare('SELECT device_id, team_key, league_id, position FROM device_teams').all()).toEqual([
      { device_id: 'tv-1', team_key: '470.l.10001.t.3', league_id: '470.l.10001', position: 0 },
    ]);
  });
});
