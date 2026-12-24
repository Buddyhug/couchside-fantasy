import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import Database from 'better-sqlite3';

export type Db = Database.Database;

export type Migration = { id: number; name: string; sql: string };

/**
 * Schema changes, applied in id order. Append only: never edit a migration that
 * has run on a real server; add a new one instead.
 */
export const MIGRATIONS: readonly Migration[] = [
  {
    id: 1,
    name: 'devices, Yahoo tokens and pairings',
    sql: `
      -- A TV or phone paired with the bridge. Its token is kept only as a SHA-256 hash.
      CREATE TABLE devices (
        id           TEXT PRIMARY KEY,
        token_hash   TEXT NOT NULL UNIQUE,
        created_at   TEXT NOT NULL,
        last_seen_at TEXT
      );

      -- A device's Yahoo sign-in. Both tokens are sealed (src/secrets.ts).
      CREATE TABLE yahoo_tokens (
        device_id         TEXT PRIMARY KEY REFERENCES devices (id) ON DELETE CASCADE,
        refresh_token     TEXT NOT NULL,
        access_token      TEXT NOT NULL,
        access_expires_at TEXT NOT NULL,
        yahoo_guid        TEXT,
        needs_reauth      INTEGER NOT NULL DEFAULT 0,
        updated_at        TEXT NOT NULL
      );

      -- A TV pairing through a phone, for ten minutes. The pairing token and the OAuth
      -- state are kept as hashes; device_token is sealed, and kept only until the TV
      -- connects with it.
      CREATE TABLE pairings (
        id           TEXT PRIMARY KEY,
        code         TEXT NOT NULL UNIQUE,
        token_hash   TEXT NOT NULL UNIQUE,
        state_hash   TEXT UNIQUE,
        device_id    TEXT REFERENCES devices (id) ON DELETE CASCADE,
        device_token TEXT,
        created_at   TEXT NOT NULL,
        expires_at   TEXT NOT NULL
      );
    `,
  },
  {
    id: 2,
    name: 'device settings',
    sql: `
      -- What a device follows: a Yahoo league and team, and the sources it watches from.
      -- The sources are sealed (src/secrets.ts), since their links can hold a login.
      CREATE TABLE device_settings (
        device_id  TEXT PRIMARY KEY REFERENCES devices (id) ON DELETE CASCADE,
        league_id  TEXT NOT NULL,
        team_id    TEXT NOT NULL,
        sources    TEXT,
        updated_at TEXT NOT NULL
      );
    `,
  },
  {
    id: 3,
    name: 'channel overrides',
    sql: `
      -- A channel picked by hand for a game (match.override, HANDOFF 4.3). It always comes
      -- first. The sources are the bridge's own (.env), so one pick serves every device.
      CREATE TABLE channel_overrides (
        game_id    TEXT PRIMARY KEY,
        source_id  TEXT NOT NULL,
        channel_id TEXT NOT NULL,
        device_id  TEXT REFERENCES devices (id) ON DELETE SET NULL,
        updated_at TEXT NOT NULL
      );
    `,
  },
  {
    id: 4,
    name: 'league chat and reactions',
    sql: `
      -- League-only chat messages (HANDOFF 4.9): 140 chars max, kept for 7 days.
      CREATE TABLE chat_messages (
        id          TEXT PRIMARY KEY,
        league_id   TEXT NOT NULL,
        user_id     TEXT NOT NULL,
        user_name   TEXT NOT NULL,
        team_name   TEXT NOT NULL,
        text        TEXT NOT NULL,
        wall_time   TEXT NOT NULL,
        kind        TEXT NOT NULL,
        ref_play_id TEXT
      );
      CREATE INDEX idx_chat_messages_league_time ON chat_messages (league_id, wall_time);

      CREATE TABLE chat_reactions (
        message_id TEXT NOT NULL REFERENCES chat_messages (id) ON DELETE CASCADE,
        user_id    TEXT NOT NULL,
        emoji      TEXT NOT NULL,
        PRIMARY KEY (message_id, user_id, emoji)
      );
    `,
  },
  {
    id: 5,
    name: 'commissioner room posts',
    sql: `
      -- Commissioner's Room league updates, power rankings, trade & rule notes.
      CREATE TABLE commissioner_posts (
        id         TEXT PRIMARY KEY,
        league_id  TEXT NOT NULL,
        title      TEXT NOT NULL,
        body       TEXT NOT NULL,
        category   TEXT NOT NULL DEFAULT 'update',
        pinned     INTEGER NOT NULL DEFAULT 0,
        author     TEXT NOT NULL DEFAULT 'Commissioner',
        created_at TEXT NOT NULL
      );
      CREATE INDEX idx_commish_league_time ON commissioner_posts (league_id, pinned DESC, created_at DESC);
    `,
  },
  {
    id: 6,
    name: 'cloud settings backups',
    sql: `
      -- Non-secret TV UI preferences synced for cloud management (NFL team theme, island/chat layout).
      CREATE TABLE cloud_backups (
        profile_id TEXT PRIMARY KEY,
        payload    TEXT NOT NULL,
        updated_at TEXT NOT NULL
      );
    `,
  },
  {
    id: 7,
    name: 'commissioner polls and votes',
    sql: `
      -- League polls created in the Commissioner's Room (rule votes, trade vetoes, Game of the Week).
      CREATE TABLE commissioner_polls (
        id           TEXT PRIMARY KEY,
        league_id    TEXT NOT NULL,
        question     TEXT NOT NULL,
        options_json TEXT NOT NULL,
        closed       INTEGER NOT NULL DEFAULT 0,
        created_at   TEXT NOT NULL
      );
      CREATE TABLE commissioner_votes (
        poll_id    TEXT NOT NULL REFERENCES commissioner_polls (id) ON DELETE CASCADE,
        voter_id   TEXT NOT NULL,
        option_idx INTEGER NOT NULL,
        voted_at   TEXT NOT NULL,
        PRIMARY KEY (poll_id, voter_id)
      );
    `,
  },
  {
    id: 8,
    name: 'apns live activity tokens',
    sql: `
      -- iPhone companion ActivityKit push-to-update hex tokens (HANDOFF §4.8).
      CREATE TABLE apns_tokens (
        device_id  TEXT PRIMARY KEY REFERENCES devices (id) ON DELETE CASCADE,
        push_token TEXT NOT NULL,
        updated_at TEXT NOT NULL
      );
    `,
  },
  {
    id: 9,
    name: 'commissioner side bets',
    sql: `
      -- Friendly league side bets (wings, coffee, bragging rights; HANDOFF §7 Phase 5).
      CREATE TABLE side_bets (
        id         TEXT PRIMARY KEY,
        league_id  TEXT NOT NULL,
        title      TEXT NOT NULL,
        stakes     TEXT NOT NULL,
        proposer   TEXT NOT NULL,
        opponent   TEXT NOT NULL DEFAULT '',
        status     TEXT NOT NULL DEFAULT 'open',
        winner     TEXT NOT NULL DEFAULT '',
        created_at TEXT NOT NULL
      );
      CREATE INDEX idx_side_bets_league_time ON side_bets (league_id, created_at DESC);
    `,
  },
  {
    id: 10,
    name: 'sleeper usernames per device',
    sql: `
      -- The Sleeper username a device follows leagues for. Sleeper's API is public and
      -- read-only, so this is no secret. A device without a row uses SLEEPER_USERNAME.
      CREATE TABLE sleeper_accounts (
        device_id  TEXT PRIMARY KEY REFERENCES devices (id) ON DELETE CASCADE,
        username   TEXT NOT NULL,
        updated_at TEXT NOT NULL
      );
    `,
  },
  {
    id: 11,
    name: 'followed teams',
    sql: `
      -- Every team a device follows (HANDOFF 4.10): up to 8, across leagues and providers.
      -- device_settings keeps the active one. team_key is the team's id, which names its league too.
      CREATE TABLE device_teams (
        device_id  TEXT NOT NULL REFERENCES devices (id) ON DELETE CASCADE,
        team_key   TEXT NOT NULL,
        league_id  TEXT NOT NULL,
        position   INTEGER NOT NULL,
        added_at   TEXT NOT NULL,
        PRIMARY KEY (device_id, team_key)
      );
      INSERT INTO device_teams (device_id, team_key, league_id, position, added_at)
        SELECT device_id, team_id, league_id, 0, updated_at FROM device_settings;
    `,
  },
  {
    id: 12,
    name: 'espn leagues per device',
    sql: `
      -- The public ESPN leagues a device added, with its team in each (HANDOFF 4.11). ESPN's
      -- public leagues need no sign-in, so nothing here is a secret. league_id is ESPN's own ID.
      CREATE TABLE espn_leagues (
        device_id  TEXT NOT NULL REFERENCES devices (id) ON DELETE CASCADE,
        league_id  TEXT NOT NULL,
        team_id    INTEGER NOT NULL,
        added_at   TEXT NOT NULL,
        PRIMARY KEY (device_id, league_id)
      );
    `,
  },
  {
    id: 13,
    name: 'espn cookies per device',
    sql: `
      -- A device's ESPN sign-in cookies, for private ESPN leagues: espn_s2 and SWID, each
      -- sealed with TOKEN_ENCRYPTION_KEY (src/secrets.ts), never kept or logged in the clear.
      CREATE TABLE espn_cookies (
        device_id  TEXT PRIMARY KEY REFERENCES devices (id) ON DELETE CASCADE,
        espn_s2    TEXT NOT NULL,
        swid       TEXT NOT NULL,
        updated_at TEXT NOT NULL
      );
    `,
  },
  {
    id: 14,
    name: 'chat game threads',
    sql: `
      -- A chat message can belong to one NFL game's thread inside the league's chat (still league-only).
      ALTER TABLE chat_messages ADD COLUMN game_id TEXT;
    `,
  },
  {
    id: 15,
    name: 'league money rules',
    sql: `
      -- A league's money rules (fees, survivor pool weeks, payouts), as JSON. They are the league's
      -- own rules, not Yahoo's data: scores and transactions are read live and never kept.
      CREATE TABLE league_rules (
        league_id  TEXT PRIMARY KEY,
        rules      TEXT NOT NULL,
        updated_at TEXT NOT NULL
      );
    `,
  },
  {
    id: 16,
    name: 'spotify sign-in per device',
    sql: `
      -- A TV's Spotify sign-in, to read playlist names for karaoke. Sealed with TOKEN_ENCRYPTION_KEY
      -- (src/secrets.ts). Playlists and songs are never kept here.
      CREATE TABLE spotify_tokens (
        device_id     TEXT PRIMARY KEY REFERENCES devices (id) ON DELETE CASCADE,
        refresh_token TEXT NOT NULL,
        updated_at    TEXT NOT NULL
      );
    `,
  },
  {
    id: 17,
    name: 'approving new devices on a paired TV',
    sql: `
      -- A device that said it can show "Let this device pair?" (hello, approvals: true).
      ALTER TABLE devices ADD COLUMN approves INTEGER NOT NULL DEFAULT 0;
      -- 'approved': a paired device started the pairing or said yes to it. 'pending': the phone
      -- finished and a paired TV still has to say yes. NULL: nobody is asked.
      ALTER TABLE pairings ADD COLUMN approval TEXT;
    `,
  },
];

/** Opens (or creates) DATA_DIR/bridge.db and brings its schema up to date. */
export function openDb(dataDir: string, migrations: readonly Migration[] = MIGRATIONS): Db {
  mkdirSync(dataDir, { recursive: true });
  const db = new Database(join(dataDir, 'bridge.db'));
  db.pragma('journal_mode = WAL');
  db.pragma('foreign_keys = ON');
  db.pragma('busy_timeout = 5000');
  migrate(db, migrations);
  return db;
}

/** Applies the migrations that haven't run yet. Returns the ids it applied. */
export function migrate(db: Db, migrations: readonly Migration[]): number[] {
  const ids = migrations.map((m) => m.id);
  if (new Set(ids).size !== ids.length) {
    throw new Error(`Duplicate migration ids: ${ids.join(', ')}`);
  }

  db.exec(`CREATE TABLE IF NOT EXISTS schema_migrations (
    id         INTEGER PRIMARY KEY,
    name       TEXT NOT NULL,
    applied_at TEXT NOT NULL
  )`);

  const applied = new Set(db.prepare('SELECT id FROM schema_migrations').pluck().all() as number[]);
  const record = db.prepare('INSERT INTO schema_migrations (id, name, applied_at) VALUES (?, ?, ?)');
  const ran: number[] = [];

  for (const m of [...migrations].sort((a, b) => a.id - b.id)) {
    if (applied.has(m.id)) continue;
    db.transaction(() => {
      db.exec(m.sql);
      record.run(m.id, m.name, new Date().toISOString());
    })();
    ran.push(m.id);
  }
  return ran;
}

/** True when the database answers a trivial query. */
export function isDbHealthy(db: Db): boolean {
  try {
    return db.prepare('SELECT 1').pluck().get() === 1;
  } catch {
    return false;
  }
}
