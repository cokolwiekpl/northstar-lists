import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import { createHash, randomBytes, timingSafeEqual } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { backup, openDb } from './db.ts';
import { createReleases, ReleaseError } from './release.ts';
import { createHistory, historyKey, type HistoryInput, type HistoryRow } from './history.ts';

export interface Options {
  /** Directory holding the database and its backups. */
  dataDir: string;
  /** Login password, at least 8 characters. */
  password: string;
  /** Clock; replaced in tests. */
  now?: () => number;
}

interface ListRow {
  id: string;
  name: string;
  nameAt: number;
  position: number;
  positionAt: number;
  deleted: boolean;
  deletedAt: number;
}

interface ItemRow {
  id: string;
  listId: string;
  text: string;
  textAt: number;
  checked: boolean;
  checkedAt: number;
  position: number;
  positionAt: number;
  deleted: boolean;
  deletedAt: number;
}

/** An error returned to the client as a response with the given status. */
class HttpError extends Error {
  status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

const MAX_BODY_BYTES = 5 * 1024 * 1024;
const MAX_ROWS = 5000;
const MAX_TEXT = 500;
/** How far a device clock may run ahead of the server clock before a timestamp is clamped. */
const MAX_CLOCK_SKEW_MS = 5 * 60 * 1000;
const LOGIN_WINDOW_MS = 15 * 60 * 1000;
const LOGIN_MAX_FAILURES = 20;
const KEEPALIVE_MS = 25 * 1000;
const DAY_MS = 24 * 60 * 60 * 1000;
/** A device that has not contacted the server for this long has to sign in again. */
const SESSION_TTL_MS = 90 * DAY_MS;
/** Unchecking an item counts as using its word again only if it had been checked for at least this long. */
const REUSE_AFTER_CHECKED_MS = 60 * 60 * 1000;
const HISTORY_EXPIRY_EVERY_MS = DAY_MS / 4;

/** The server's own version, from package.json; reported by `health` so a release can wait for a deployment. */
const VERSION = (JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8')) as { version: string }).version;

const sha = (s: string) => createHash('sha256').update(s).digest();

export function createApp(opts: Options): { server: Server; close: () => void } {
  if (opts.password.length < 8) throw new Error('The password must be at least 8 characters long.');
  const now = opts.now ?? Date.now;
  const db = openDb(opts.dataDir);

  const meta = (key: string) =>
    (db.prepare('SELECT value FROM meta WHERE key = ?').get(key) as { value: string } | undefined)?.value;
  const setMeta = db.prepare('INSERT OR REPLACE INTO meta (key, value) VALUES (?, ?)');

  const serverId = meta('server_id')!;
  let rev = Number(meta('rev'));

  /** Runs a change under the next change number, which is used up only when something really changed. */
  const change = (fn: (next: number) => boolean): boolean => {
    const next = rev + 1;
    let changed = false;
    db.exec('BEGIN IMMEDIATE');
    try {
      changed = fn(next);
      if (changed) setMeta.run('rev', String(next));
      db.exec('COMMIT');
    } catch (e) {
      db.exec('ROLLBACK');
      throw e;
    }
    if (changed) rev = next;
    return changed;
  };

  // ---------- suggestion history ----------

  const history = createHistory(db);

  // A database from before the history existed: build it from the items, once.
  if (meta('history_since') === undefined) {
    change((next) => {
      setMeta.run('history_since', String(now()));
      return history.backfill(next);
    });
  }
  const historySince = Number(meta('history_since'));

  let historyExpiredAt = -Infinity;
  /** Forgets unused words a few times a day; devices learn about it like about any other change. */
  const expireHistory = () => {
    if (now() - historyExpiredAt < HISTORY_EXPIRY_EVERY_MS) return;
    historyExpiredAt = now();
    if (change((next) => history.expire(now(), historySince, next))) broadcast();
  };

  // Changing the password signs out every device.
  const passwordHash = sha(opts.password);
  const fingerprint = sha('northstar-lists-fingerprint:' + opts.password).toString('hex');
  if (meta('password') !== fingerprint) {
    db.exec('DELETE FROM sessions');
    setMeta.run('password', fingerprint);
  }

  // ---------- sessions ----------

  const findSession = db.prepare('SELECT last_seen_at FROM sessions WHERE token_hash = ?');
  const touchSession = db.prepare('UPDATE sessions SET last_seen_at = ? WHERE token_hash = ?');
  const insertSession = db.prepare(
    'INSERT INTO sessions (token_hash, device, created_at, last_seen_at) VALUES (?, ?, ?, ?)',
  );
  const deleteSession = db.prepare('DELETE FROM sessions WHERE token_hash = ?');
  const deleteUnusedSessions = db.prepare('DELETE FROM sessions WHERE last_seen_at < ?');

  const tokenHash = (req: IncomingMessage): string | null => {
    const m = /^Bearer (.+)$/.exec(req.headers.authorization ?? '');
    return m ? sha(m[1]!).toString('hex') : null;
  };

  const requireAuth = (req: IncomingMessage): string => {
    const hash = tokenHash(req);
    const session = hash && (findSession.get(hash) as { last_seen_at: number } | undefined);
    if (!hash || !session || now() - session.last_seen_at > SESSION_TTL_MS) throw new HttpError(401, 'Unauthorized.');
    if (now() - session.last_seen_at > 60 * 60 * 1000) touchSession.run(now(), hash);
    return hash;
  };

  let loginFailures: number[] = [];

  const login = (body: unknown) => {
    const t = now();
    loginFailures = loginFailures.filter((f) => t - f < LOGIN_WINDOW_MS);
    if (loginFailures.length >= LOGIN_MAX_FAILURES) {
      throw new HttpError(429, 'Too many failed attempts. Try again in a few minutes.');
    }
    const b = (body ?? {}) as Record<string, unknown>;
    const given = typeof b.password === 'string' ? b.password : '';
    if (!timingSafeEqual(sha(given), passwordHash)) {
      loginFailures.push(t);
      throw new HttpError(401, 'Wrong password.');
    }
    deleteUnusedSessions.run(t - SESSION_TTL_MS);
    const device = typeof b.device === 'string' ? b.device.slice(0, 100) : '';
    const token = randomBytes(32).toString('base64url');
    insertSession.run(sha(token).toString('hex'), device, t, t);
    return { token, serverId };
  };

  // ---------- sync ----------

  const getList = db.prepare('SELECT * FROM lists WHERE id = ?');
  const insertList = db.prepare(
    'INSERT INTO lists (id, name, name_at, position, position_at, deleted, deleted_at, rev) VALUES (?, ?, ?, ?, ?, ?, ?, ?)',
  );
  const updateList = db.prepare(
    'UPDATE lists SET name = ?, name_at = ?, position = ?, position_at = ?, deleted = ?, deleted_at = ?, rev = ? WHERE id = ?',
  );
  const listsSince = db.prepare('SELECT * FROM lists WHERE rev > ?');

  const getItem = db.prepare('SELECT * FROM items WHERE id = ?');
  const insertItem = db.prepare(
    'INSERT INTO items (id, list_id, text, text_at, checked, checked_at, position, position_at, deleted, deleted_at, rev) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
  );
  const updateItem = db.prepare(
    'UPDATE items SET text = ?, text_at = ?, checked = ?, checked_at = ?, position = ?, position_at = ?, deleted = ?, deleted_at = ?, rev = ? WHERE id = ?',
  );
  const itemsSince = db.prepare('SELECT * FROM items WHERE rev > ?');

  type Db = Record<string, string | number>;

  const listFromDb = (r: Db): ListRow & { rev: number } => ({
    id: r.id as string,
    name: r.name as string,
    nameAt: r.name_at as number,
    position: r.position as number,
    positionAt: r.position_at as number,
    deleted: r.deleted === 1,
    deletedAt: r.deleted_at as number,
    rev: r.rev as number,
  });

  const itemFromDb = (r: Db): ItemRow & { rev: number } => ({
    id: r.id as string,
    listId: r.list_id as string,
    text: r.text as string,
    textAt: r.text_at as number,
    checked: r.checked === 1,
    checkedAt: r.checked_at as number,
    position: r.position as number,
    positionAt: r.position_at as number,
    deleted: r.deleted === 1,
    deletedAt: r.deleted_at as number,
    rev: r.rev as number,
  });

  /**
   * Accepts changes from a device and returns everything the device has not seen yet.
   *
   * Every field has its own timestamp and the newer value wins, so e.g. checking an item
   * on one phone and renaming it on another do not overwrite each other. On equal timestamps
   * the value already on the server stays. The response also contains every row the device
   * has just sent, in its merged form.
   *
   * Item changes that mean a word was entered again are counted in the suggestion history.
   */
  const sync = (body: unknown) => {
    const input = parseSync(body, now() + MAX_CLOCK_SKEW_MS);
    // The device knows a change number the server does not have (e.g. after a restored backup): return everything.
    const since = input.since > rev ? 0 : input.since;
    const pushedLists = new Map<string, ListRow & { rev: number }>();
    const pushedItems = new Map<string, ItemRow & { rev: number }>();
    const pushedHistory = new Map<string, HistoryRow & { rev: number }>();

    expireHistory();

    const changed = change((next) => {
      // History rows go first: a word a device has just added is then counted on its own row.
      const applied = history.apply(input.history, next, now());
      let changed = applied.changed;

      for (const inc of input.lists) {
        const row = getList.get(inc.id) as Db | undefined;
        if (!row) {
          insertList.run(inc.id, inc.name, inc.nameAt, inc.position, inc.positionAt, +inc.deleted, inc.deletedAt, next);
          pushedLists.set(inc.id, { ...inc, rev: next });
          changed = true;
          continue;
        }
        const cur = listFromDb(row);
        let dirty = false;
        if (inc.nameAt > cur.nameAt) (cur.name = inc.name), (cur.nameAt = inc.nameAt), (dirty = true);
        if (inc.positionAt > cur.positionAt) (cur.position = inc.position), (cur.positionAt = inc.positionAt), (dirty = true);
        if (inc.deletedAt > cur.deletedAt) (cur.deleted = inc.deleted), (cur.deletedAt = inc.deletedAt), (dirty = true);
        if (dirty) {
          cur.rev = next;
          updateList.run(cur.name, cur.nameAt, cur.position, cur.positionAt, +cur.deleted, cur.deletedAt, next, cur.id);
          changed = true;
        }
        pushedLists.set(cur.id, cur);
      }

      for (const inc of input.items) {
        const row = getItem.get(inc.id) as Db | undefined;
        if (!row) {
          insertItem.run(
            inc.id, inc.listId, inc.text, inc.textAt, +inc.checked, inc.checkedAt,
            inc.position, inc.positionAt, +inc.deleted, inc.deletedAt, next,
          );
          pushedItems.set(inc.id, { ...inc, rev: next });
          history.use(inc.text, inc.textAt, next);
          changed = true;
          continue;
        }
        const cur = itemFromDb(row);
        const before = { ...cur };
        let dirty = false;
        if (inc.textAt > cur.textAt) (cur.text = inc.text), (cur.textAt = inc.textAt), (dirty = true);
        if (inc.checkedAt > cur.checkedAt) (cur.checked = inc.checked), (cur.checkedAt = inc.checkedAt), (dirty = true);
        if (inc.positionAt > cur.positionAt) (cur.position = inc.position), (cur.positionAt = inc.positionAt), (dirty = true);
        if (inc.deletedAt > cur.deletedAt) (cur.deleted = inc.deleted), (cur.deletedAt = inc.deletedAt), (dirty = true);
        if (dirty) {
          cur.rev = next;
          updateItem.run(
            cur.text, cur.textAt, +cur.checked, cur.checkedAt,
            cur.position, cur.positionAt, +cur.deleted, cur.deletedAt, next, cur.id,
          );
          changed = true;
          if (historyKey(cur.text) !== historyKey(before.text)) {
            history.use(cur.text, cur.textAt, next);
          } else if (
            before.checked && !cur.checked && !cur.deleted &&
            cur.checkedAt - before.checkedAt >= REUSE_AFTER_CHECKED_MS
          ) {
            history.use(cur.text, cur.checkedAt, next);
          }
        }
        pushedItems.set(cur.id, cur);
      }

      for (const inc of input.history) {
        const row = history.get(inc.id);
        const rejected = applied.rejected.get(inc.id);
        if (row) pushedHistory.set(inc.id, row);
        else if (rejected) pushedHistory.set(inc.id, { ...rejected, rev: 0 });
      }
      return changed;
    });

    if (changed) broadcast();

    const strip = <T extends { rev: number }>({ rev: _rev, ...rest }: T) => rest;
    const lists = (listsSince.all(since) as Db[]).map(listFromDb).map(strip);
    const items = (itemsSince.all(since) as Db[]).map(itemFromDb).map(strip);
    const words = history.since(since);
    for (const l of pushedLists.values()) if (l.rev <= since) lists.push(strip(l));
    for (const i of pushedItems.values()) if (i.rev <= since) items.push(strip(i));
    for (const h of pushedHistory.values()) if (h.rev <= since) words.push(strip(h));
    return { serverId, rev, lists, items, history: words };
  };

  // ---------- live notifications (SSE) ----------

  const streams = new Set<ServerResponse>();

  const broadcast = () => {
    for (const res of streams) res.write(`data: ${rev}\n\n`);
  };

  const keepalive = setInterval(() => {
    for (const res of streams) res.write(': ping\n\n');
  }, KEEPALIVE_MS);
  keepalive.unref();

  const openStream = (req: IncomingMessage, res: ServerResponse) => {
    res.writeHead(200, {
      'Content-Type': 'text/event-stream',
      'Cache-Control': 'no-cache, no-transform',
      Connection: 'keep-alive',
      'X-Accel-Buffering': 'no',
    });
    res.write(`data: ${rev}\n\n`);
    streams.add(res);
    req.on('close', () => streams.delete(res));
  };

  // ---------- app updates ----------

  const releases = createReleases(opts.dataDir);

  // ---------- backups ----------

  const runBackup = () => {
    try {
      backup(db, opts.dataDir, now());
    } catch (e) {
      console.error('Backup failed:', e);
    }
  };
  runBackup();
  const backupTimer = setInterval(runBackup, DAY_MS / 4);
  backupTimer.unref();

  // ---------- HTTP ----------

  const json = (res: ServerResponse, status: number, body: unknown) => {
    const data = JSON.stringify(body);
    res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
    res.end(data);
  };

  const handle = async (req: IncomingMessage, res: ServerResponse) => {
    const url = new URL(req.url ?? '/', 'http://localhost');
    const path = url.pathname;
    const route = `${req.method} ${path}`;

    switch (route) {
      case 'GET /api/health':
        return json(res, 200, { ok: true, app: 'northstar-lists', version: VERSION });
      case 'POST /api/login':
        return json(res, 200, login(await readJson(req)));
      case 'POST /api/logout':
        deleteSession.run(requireAuth(req));
        return json(res, 200, { ok: true });
      case 'POST /api/sync':
        requireAuth(req);
        return json(res, 200, sync(await readJson(req)));
      case 'GET /api/events':
        requireAuth(req);
        return openStream(req, res);
      case 'GET /api/app': {
        requireAuth(req);
        const release = releases.latest();
        if (!release) throw new HttpError(404, 'No app build on the server.');
        return json(res, 200, release);
      }
      case 'GET /api/app/apk':
        requireAuth(req);
        return releases.download(res);
      case 'PUT /api/app':
        requireAuth(req);
        return json(res, 200, await releases.upload(req, url.searchParams));
      default:
        throw new HttpError(404, 'Not found.');
    }
  };

  const server = createServer((req, res) => {
    handle(req, res).catch((e: unknown) => {
      if (res.headersSent) return res.destroy();
      // The rest of an abandoned request body is never read, so the connection cannot carry another request.
      if (req.destroyed && !req.complete) res.setHeader('Connection', 'close');
      if (e instanceof HttpError || e instanceof ReleaseError) return json(res, e.status, { error: e.message });
      console.error(e);
      json(res, 500, { error: 'Server error.' });
    });
  });

  const close = () => {
    clearInterval(keepalive);
    clearInterval(backupTimer);
    for (const res of streams) res.destroy();
    server.close();
    server.closeAllConnections();
    db.close();
  };

  return { server, close };
}

// ---------- input ----------

async function readJson(req: IncomingMessage): Promise<unknown> {
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const chunk of req as AsyncIterable<Buffer>) {
    size += chunk.length;
    if (size > MAX_BODY_BYTES) throw new HttpError(413, 'Request too large.');
    chunks.push(chunk);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8'));
  } catch {
    throw new HttpError(400, 'Invalid JSON.');
  }
}

function parseSync(
  body: unknown,
  maxAt: number,
): { since: number; lists: ListRow[]; items: ItemRow[]; history: HistoryInput[] } {
  const bad = (what: string): never => {
    throw new HttpError(400, `Invalid data: ${what}.`);
  };
  const obj = (v: unknown, what: string) =>
    (typeof v === 'object' && v !== null && !Array.isArray(v) ? v : bad(what)) as Record<string, unknown>;
  const rows = (v: unknown, what: string) => {
    if (v === undefined) return [];
    if (!Array.isArray(v) || v.length > MAX_ROWS) bad(what);
    return v as unknown[];
  };
  const id = (v: unknown, what: string) =>
    typeof v === 'string' && /^[A-Za-z0-9_-]{1,64}$/.test(v) ? v : bad(what);
  const text = (v: unknown, what: string) => (typeof v === 'string' ? v.slice(0, MAX_TEXT) : bad(what));
  const bool = (v: unknown, what: string) => (typeof v === 'boolean' ? v : bad(what));
  const num = (v: unknown, what: string) => (typeof v === 'number' && Number.isFinite(v) ? v : bad(what));
  // A timestamp from the future would beat every later change, so it is clamped.
  const at = (v: unknown, what: string) =>
    typeof v === 'number' && Number.isSafeInteger(v) && v >= 0 ? Math.min(v, maxAt) : bad(what);

  const b = obj(body, 'request body');
  const since = b.since === undefined ? 0 : at(b.since, 'since');

  const lists = rows(b.lists, 'lists').map((v): ListRow => {
    const r = obj(v, 'list');
    return {
      id: id(r.id, 'list id'),
      name: text(r.name, 'name'),
      nameAt: at(r.nameAt, 'nameAt'),
      position: num(r.position, 'position'),
      positionAt: at(r.positionAt, 'positionAt'),
      deleted: bool(r.deleted, 'deleted'),
      deletedAt: at(r.deletedAt, 'deletedAt'),
    };
  });

  const items = rows(b.items, 'items').map((v): ItemRow => {
    const r = obj(v, 'item');
    return {
      id: id(r.id, 'item id'),
      listId: id(r.listId, 'listId'),
      text: text(r.text, 'text'),
      textAt: at(r.textAt, 'textAt'),
      checked: bool(r.checked, 'checked'),
      checkedAt: at(r.checkedAt, 'checkedAt'),
      position: num(r.position, 'position'),
      positionAt: at(r.positionAt, 'positionAt'),
      deleted: bool(r.deleted, 'deleted'),
      deletedAt: at(r.deletedAt, 'deletedAt'),
    };
  });

  const history = rows(b.history, 'history').map((v): HistoryInput => {
    const r = obj(v, 'history row');
    const word = text(r.text, 'text').trim();
    return {
      id: id(r.id, 'history id'),
      text: word || bad('text'),
      textAt: at(r.textAt, 'textAt'),
      deleted: bool(r.deleted, 'deleted'),
      deletedAt: at(r.deletedAt, 'deletedAt'),
    };
  });

  return { since, lists, items, history };
}
