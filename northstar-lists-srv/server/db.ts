import { DatabaseSync } from 'node:sqlite';
import { mkdirSync, readdirSync, rmSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import { join } from 'node:path';

/**
 * Opens (and creates if needed) the database in the given directory.
 *
 * Every list and item keeps a last-change timestamp next to each field (`*_at`), so changes
 * from different devices merge field by field. `rev` is the server-side change number:
 * a device asks for rows whose `rev` is greater than the last one it saw.
 * Deleting only sets the `deleted` flag, so the deletion also reaches devices that were offline.
 *
 * `history` holds the words suggested while typing; see `history.ts`.
 */
export function openDb(dir: string): DatabaseSync {
  mkdirSync(dir, { recursive: true });
  const db = new DatabaseSync(join(dir, 'lists.db'));

  db.exec(`
    PRAGMA journal_mode = WAL;

    CREATE TABLE IF NOT EXISTS lists (
      id          TEXT PRIMARY KEY,
      name        TEXT NOT NULL,
      name_at     INTEGER NOT NULL,
      position    REAL NOT NULL,
      position_at INTEGER NOT NULL,
      deleted     INTEGER NOT NULL,
      deleted_at  INTEGER NOT NULL,
      rev         INTEGER NOT NULL
    );
    CREATE INDEX IF NOT EXISTS lists_rev ON lists(rev);

    CREATE TABLE IF NOT EXISTS items (
      id          TEXT PRIMARY KEY,
      list_id     TEXT NOT NULL,
      text        TEXT NOT NULL,
      text_at     INTEGER NOT NULL,
      checked     INTEGER NOT NULL,
      checked_at  INTEGER NOT NULL,
      position    REAL NOT NULL,
      position_at INTEGER NOT NULL,
      deleted     INTEGER NOT NULL,
      deleted_at  INTEGER NOT NULL,
      rev         INTEGER NOT NULL
    );
    CREATE INDEX IF NOT EXISTS items_rev ON items(rev);

    CREATE TABLE IF NOT EXISTS history (
      id         TEXT PRIMARY KEY,
      key        TEXT NOT NULL,
      text       TEXT NOT NULL,
      text_at    INTEGER NOT NULL,
      count      INTEGER NOT NULL,
      first_at   INTEGER NOT NULL,
      last_at    INTEGER NOT NULL,
      deleted    INTEGER NOT NULL,
      deleted_at INTEGER NOT NULL,
      expired    INTEGER NOT NULL,
      rev        INTEGER NOT NULL
    );
    CREATE INDEX IF NOT EXISTS history_rev ON history(rev);
    CREATE INDEX IF NOT EXISTS history_key ON history(key);

    CREATE TABLE IF NOT EXISTS meta (
      key   TEXT PRIMARY KEY,
      value TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS sessions (
      token_hash   TEXT PRIMARY KEY,
      device       TEXT NOT NULL,
      created_at   INTEGER NOT NULL,
      last_seen_at INTEGER NOT NULL
    );
  `);

  // Identifies this particular database: when it is replaced, devices upload everything again.
  db.prepare("INSERT OR IGNORE INTO meta (key, value) VALUES ('server_id', ?)").run(randomUUID());
  db.prepare("INSERT OR IGNORE INTO meta (key, value) VALUES ('rev', '0')").run();
  return db;
}

/** Writes a daily copy of the database to `backups/` and keeps the seven most recent ones. */
export function backup(db: DatabaseSync, dir: string, now: number): void {
  const backups = join(dir, 'backups');
  mkdirSync(backups, { recursive: true });
  const name = `lists-${new Date(now).toISOString().slice(0, 10)}.db`;
  if (readdirSync(backups).includes(name)) return;
  db.exec(`VACUUM INTO '${join(backups, name).replaceAll("'", "''")}'`);
  const old = readdirSync(backups)
    .filter((f) => /^lists-\d{4}-\d{2}-\d{2}\.db$/.test(f))
    .sort()
    .slice(0, -7);
  for (const f of old) rmSync(join(backups, f), { force: true });
}
