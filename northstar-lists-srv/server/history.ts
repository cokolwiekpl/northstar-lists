import type { DatabaseSync } from 'node:sqlite';
import { randomUUID } from 'node:crypto';

/*
 * Suggestion history: every word entered on any list, how often and when it was last used.
 *
 * The server owns the counters: it counts a use whenever a synced item shows that a word was
 * entered again, so two devices never overwrite each other's numbers. Devices keep a copy for
 * offline suggestions and may only change a word's text or delete it; both merge by timestamp
 * like the fields of a list item.
 *
 * At most one row per word (compared ignoring case) is live. Deleted rows stay as flags so that
 * the deletion reaches every device.
 */

const DAY_MS = 24 * 60 * 60 * 1000;
/** A word used once is forgotten this long after it was entered. */
export const ONCE_TTL_MS = 30 * DAY_MS;
/** A word used more than once is forgotten this long after its last use. */
export const REPEATED_TTL_MS = 365 * DAY_MS;
/** Number of uses from which a word counts as repeated. */
export const REPEATED_FROM = 2;

/** What a device may send about a word. */
export interface HistoryInput {
  id: string;
  text: string;
  textAt: number;
  deleted: boolean;
  deletedAt: number;
}

/** A word as sent to devices. */
export interface HistoryRow extends HistoryInput {
  count: number;
  firstAt: number;
  lastAt: number;
}

interface Stored extends HistoryRow {
  key: string;
  /** Deleted by the server for lack of use, not by the user: any later use brings the word back. */
  expired: boolean;
}

/** Words are the same when they differ only in case or surrounding spaces. */
export const historyKey = (text: string): string => text.trim().toLowerCase();

type Db = Record<string, string | number>;

const fromDb = (r: Db): Stored => ({
  id: r.id as string,
  key: r.key as string,
  text: r.text as string,
  textAt: r.text_at as number,
  count: r.count as number,
  firstAt: r.first_at as number,
  lastAt: r.last_at as number,
  deleted: r.deleted === 1,
  deletedAt: r.deleted_at as number,
  expired: r.expired === 1,
});

const toWire = ({ key: _key, expired: _expired, ...row }: Stored): HistoryRow => row;

/** Every function that changes rows takes the change number to stamp them with and reports whether it changed anything. */
export function createHistory(db: DatabaseSync) {
  const byId = db.prepare('SELECT * FROM history WHERE id = ?');
  // The live row of a word or, failing that, its most recently deleted one.
  const byKey = db.prepare('SELECT * FROM history WHERE key = ? ORDER BY deleted, deleted_at DESC LIMIT 1');
  const otherLive = db.prepare('SELECT * FROM history WHERE key = ? AND deleted = 0 AND id <> ? LIMIT 1');
  const allLive = db.prepare('SELECT * FROM history WHERE deleted = 0');
  const changedSince = db.prepare('SELECT * FROM history WHERE rev > ?');
  const insertRow = db.prepare(
    'INSERT INTO history (id, key, text, text_at, count, first_at, last_at, deleted, deleted_at, expired, rev) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
  );
  const updateRow = db.prepare(
    'UPDATE history SET key = ?, text = ?, text_at = ?, count = ?, first_at = ?, last_at = ?, deleted = ?, deleted_at = ?, expired = ?, rev = ? WHERE id = ?',
  );
  const allItems = db.prepare('SELECT text, text_at FROM items ORDER BY text_at');
  const textsOnLists = db.prepare(
    'SELECT i.text FROM items i LEFT JOIN lists l ON l.id = i.list_id WHERE i.deleted = 0 AND (l.deleted IS NULL OR l.deleted = 0)',
  );

  const insert = (r: Stored, rev: number) =>
    insertRow.run(r.id, r.key, r.text, r.textAt, r.count, r.firstAt, r.lastAt, +r.deleted, r.deletedAt, +r.expired, rev);
  const save = (r: Stored, rev: number) =>
    updateRow.run(r.key, r.text, r.textAt, r.count, r.firstAt, r.lastAt, +r.deleted, r.deletedAt, +r.expired, rev, r.id);

  /** Counts one use of a word at the given time. A word the user deleted later than that stays deleted. */
  const use = (rawText: string, at: number, rev: number): boolean => {
    const text = rawText.trim();
    const key = historyKey(text);
    if (!key) return false;

    const found = byKey.get(key) as Db | undefined;
    if (!found) {
      insert(
        { id: randomUUID(), key, text, textAt: at, count: 1, firstAt: at, lastAt: at, deleted: false, deletedAt: 0, expired: false },
        rev,
      );
      return true;
    }

    const row = fromDb(found);
    if (!row.deleted) {
      row.count += 1;
      row.firstAt = Math.min(row.firstAt, at);
      row.lastAt = Math.max(row.lastAt, at);
    } else {
      if (!row.expired && at <= row.deletedAt) return false;
      row.text = text;
      row.textAt = Math.max(at, row.textAt + 1);
      row.count = 1;
      row.firstAt = at;
      row.lastAt = at;
      row.deleted = false;
      row.deletedAt = Math.max(at, row.deletedAt + 1);
      row.expired = false;
    }
    save(row, rev);
    return true;
  };

  /**
   * Applies edits and deletions sent by a device.
   *
   * `rejected` holds rows the device created for a word that already has a row here; they are
   * not stored and go back flagged as deleted, so the device drops them in favour of the server's row.
   */
  const apply = (rows: HistoryInput[], rev: number, now: number): { changed: boolean; rejected: Map<string, HistoryRow> } => {
    let changed = false;
    const rejected = new Map<string, HistoryRow>();

    // Texts first and deletions second, so the outcome does not depend on the order of rows in the request.
    for (const inc of rows) {
      const key = historyKey(inc.text);
      const found = byId.get(inc.id) as Db | undefined;
      if (!found) {
        if (byKey.get(key)) {
          rejected.set(inc.id, {
            ...inc, count: 0, firstAt: inc.textAt, lastAt: inc.textAt, deleted: true, deletedAt: Math.max(inc.deletedAt, now),
          });
          continue;
        }
        insert({ ...inc, key, count: 0, firstAt: inc.textAt, lastAt: inc.textAt, expired: false }, rev);
        changed = true;
        continue;
      }

      const cur = fromDb(found);
      if (inc.textAt <= cur.textAt) continue;
      if (key !== cur.key && !cur.deleted) {
        // The word was edited into one that already exists: the two become one and their uses add up.
        const other = otherLive.get(key, cur.id) as Db | undefined;
        if (other) {
          const o = fromDb(other);
          cur.count += o.count;
          cur.firstAt = Math.min(cur.firstAt, o.firstAt);
          cur.lastAt = Math.max(cur.lastAt, o.lastAt);
          o.deleted = true;
          o.deletedAt = Math.max(now, o.deletedAt + 1);
          o.expired = false;
          save(o, rev);
        }
      }
      cur.key = key;
      cur.text = inc.text;
      cur.textAt = inc.textAt;
      save(cur, rev);
      changed = true;
    }

    for (const inc of rows) {
      const found = byId.get(inc.id) as Db | undefined;
      if (!found) continue;
      const cur = fromDb(found);
      if (inc.deletedAt <= cur.deletedAt) continue;
      cur.deletedAt = inc.deletedAt;
      if (inc.deleted) {
        cur.deleted = true;
        cur.expired = false;
      } else if (cur.deleted && !otherLive.get(cur.key, cur.id)) {
        // Brought back by a device that used the word again while offline; the use itself is counted from the item.
        cur.deleted = false;
        cur.expired = false;
        cur.count = 0;
        cur.firstAt = inc.deletedAt;
        cur.lastAt = inc.deletedAt;
      }
      save(cur, rev);
      changed = true;
    }

    return { changed, rejected };
  };

  /**
   * Forgets words that have not been used for too long and are not on any list right now.
   * Words that were already known at `graceFrom` are treated as last used then.
   */
  const expire = (now: number, graceFrom: number, rev: number): boolean => {
    const onLists = new Set((textsOnLists.all() as Db[]).map((r) => historyKey(r.text as string)));
    let changed = false;
    for (const row of (allLive.all() as Db[]).map(fromDb)) {
      if (onLists.has(row.key)) continue;
      const ttl = row.count >= REPEATED_FROM ? REPEATED_TTL_MS : ONCE_TTL_MS;
      if (now - Math.max(row.lastAt, graceFrom) <= ttl) continue;
      row.deleted = true;
      row.deletedAt = Math.max(now, row.deletedAt + 1);
      row.expired = true;
      save(row, rev);
      changed = true;
    }
    return changed;
  };

  /** Builds the history from the items already in the database; run once, when the history is introduced. */
  const backfill = (rev: number): boolean => {
    const words = new Map<string, Stored>();
    for (const r of allItems.all() as Db[]) {
      const text = (r.text as string).trim();
      const at = r.text_at as number;
      const key = historyKey(text);
      if (!key) continue;
      const word = words.get(key);
      if (!word) {
        words.set(key, {
          id: randomUUID(), key, text, textAt: at, count: 1, firstAt: at, lastAt: at, deleted: false, deletedAt: 0, expired: false,
        });
      } else {
        word.count += 1;
        word.text = text;
        word.textAt = at;
        word.lastAt = at;
      }
    }
    for (const word of words.values()) insert(word, rev);
    return words.size > 0;
  };

  const get = (id: string): (HistoryRow & { rev: number }) | undefined => {
    const r = byId.get(id) as Db | undefined;
    return r && { ...toWire(fromDb(r)), rev: r.rev as number };
  };

  const since = (rev: number): HistoryRow[] => (changedSince.all(rev) as Db[]).map((r) => toWire(fromDb(r)));

  return { use, apply, expire, backfill, get, since };
}
