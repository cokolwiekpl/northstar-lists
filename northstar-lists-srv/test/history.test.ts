import { after, test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import type { AddressInfo } from 'node:net';
import { createApp } from '../server/app.ts';

const PASSWORD = 'test-password';
const HOUR = 60 * 60 * 1000;
const DAY = 24 * HOUR;

interface Word {
  id: string;
  text: string;
  textAt: number;
  count: number;
  firstAt: number;
  lastAt: number;
  deleted: boolean;
  deletedAt: number;
}

interface SyncResult {
  rev: number;
  items: Record<string, unknown>[];
  history: Word[];
}

const cleanups: (() => void)[] = [];
after(() => {
  for (const cleanup of cleanups.reverse()) cleanup();
});

/** A server with an empty database and its own clock. */
const start = async () => {
  const dir = mkdtempSync(join(tmpdir(), 'northstar-lists-history-'));
  const state = { clock: 1_700_000_000_000, dir, base: '', app: null as unknown as ReturnType<typeof createApp> };

  const open = async () => {
    state.app = createApp({ dataDir: dir, password: PASSWORD, now: () => state.clock });
    await new Promise<void>((resolve) => state.app.server.listen(0, '127.0.0.1', resolve));
    state.base = `http://127.0.0.1:${(state.app.server.address() as AddressInfo).port}`;
  };
  await open();
  cleanups.push(() => {
    state.app.close();
    rmSync(dir, { recursive: true, force: true });
  });

  const post = (path: string, body: unknown, token?: string) =>
    fetch(state.base + path, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
      body: JSON.stringify(body),
    });

  const login = async () => ((await (await post('/api/login', { password: PASSWORD })).json()) as { token: string }).token;

  const sync = async (token: string, body: Record<string, unknown> = {}): Promise<SyncResult> => {
    const res = await post('/api/sync', { since: 0, ...body }, token);
    assert.equal(res.status, 200);
    return (await res.json()) as SyncResult;
  };

  /** The live word with the given text, as a device that pulls everything sees it. */
  const word = async (token: string, text: string) =>
    (await sync(token)).history.find((h) => h.text === text && !h.deleted);

  /** Restarts the server; `whileDown` runs when the database is closed. */
  const restart = async (whileDown: () => void = () => {}) => {
    state.app.close();
    whileDown();
    await open();
  };

  return { state, post, login, sync, word, restart };
};

const item = (id: string, text: string, at: number, over: Record<string, unknown> = {}) => ({
  id, listId: 'l1', text, textAt: at, checked: false, checkedAt: at,
  position: 1, positionAt: at, deleted: false, deletedAt: 0, ...over,
});

const list = { id: 'l1', name: 'Groceries', nameAt: 1, position: 1, positionAt: 1, deleted: false, deletedAt: 0 };

test('every new item counts as a use of its word, ignoring case', async () => {
  const { state, login, sync, word } = await start();
  const a = await login();
  const b = await login();
  const t = state.clock;

  const first = await sync(a, { items: [item('i1', 'Milk', t)] });
  assert.equal(first.history.length, 1);
  assert.deepEqual(
    { ...first.history[0], id: '' },
    { id: '', text: 'Milk', textAt: t, count: 1, firstAt: t, lastAt: t, deleted: false, deletedAt: 0 },
  );

  await sync(a, { items: [item('i2', ' milk ', t + 50)] });
  const seenByOther = await word(b, 'Milk');
  assert.equal(seenByOther?.count, 2);
  assert.equal(seenByOther?.lastAt, t + 50);
  assert.equal((await sync(b)).history.length, 1);
});

test('sending the same item again does not count twice', async () => {
  const { state, login, sync, word } = await start();
  const a = await login();
  const t = state.clock;

  await sync(a, { items: [item('i1', 'Milk', t)] });
  const before = (await sync(a)).rev;
  await sync(a, { items: [item('i1', 'Milk', t)] });
  await sync(a, { items: [item('i1', 'Milk', t, { position: 5, positionAt: t + 10 })] });

  assert.equal((await word(a, 'Milk'))?.count, 1);
  assert.equal((await sync(a)).rev, before + 1, 'only the move changed anything');
});

test('renaming an item counts the new word', async () => {
  const { state, login, sync, word } = await start();
  const a = await login();
  const t = state.clock;

  await sync(a, { items: [item('i1', 'Mlik', t)] });
  await sync(a, { items: [item('i1', 'Milk', t + 10)] });
  await sync(a, { items: [item('i1', 'MILK', t + 20)] });

  assert.equal((await word(a, 'Mlik'))?.count, 1);
  assert.equal((await word(a, 'Milk'))?.count, 1, 'a change of case alone is not a new use');
});

test('unchecking counts as a use only after the item stayed checked for a while', async () => {
  const { state, login, sync, word } = await start();
  const a = await login();
  const t = state.clock;

  await sync(a, { items: [item('i1', 'Milk', t)] });
  await sync(a, { items: [item('i1', 'Milk', t, { checked: true, checkedAt: t + 1000 })] });
  await sync(a, { items: [item('i1', 'Milk', t, { checked: false, checkedAt: t + 2000 })] });
  assert.equal((await word(a, 'Milk'))?.count, 1, 'a slip of the finger');

  state.clock += 3 * HOUR;
  await sync(a, { items: [item('i1', 'Milk', t, { checked: true, checkedAt: t + 3000 })] });
  await sync(a, { items: [item('i1', 'Milk', t, { checked: false, checkedAt: t + 3000 + 2 * HOUR })] });
  const milk = await word(a, 'Milk');
  assert.equal(milk?.count, 2);
  assert.equal(milk?.lastAt, t + 3000 + 2 * HOUR);
});

test('a device can correct a word and the correction reaches other devices', async () => {
  const { state, login, sync, word } = await start();
  const a = await login();
  const b = await login();
  const t = state.clock;

  await sync(a, { items: [item('i1', 'Mlik', t), item('i2', 'mlik', t)] });
  const typo = (await word(a, 'Mlik'))!;

  const res = await sync(a, { history: [{ ...typo, text: 'Milk', textAt: t + 10 }] });
  assert.equal(res.history.length, 1);
  const fixed = await word(b, 'Milk');
  assert.equal(fixed?.id, typo.id);
  assert.equal(fixed?.count, 2);

  // An older edit from another device loses.
  await sync(b, { history: [{ ...typo, text: 'Old', textAt: t + 5 }] });
  assert.equal((await word(a, 'Milk'))?.id, typo.id);
});

test('correcting a word into one that exists merges them', async () => {
  const { state, login, sync } = await start();
  const a = await login();
  const t = state.clock;

  await sync(a, { items: [item('i1', 'Tomatos', t), item('i2', 'Tomatoes', t + 1), item('i3', 'tomatoes', t + 2)] });
  const all = (await sync(a)).history;
  const typo = all.find((h) => h.text === 'Tomatos')!;
  const right = all.find((h) => h.text === 'Tomatoes')!;

  // The device also hides the duplicate itself; the outcome is the same whichever row comes first.
  await sync(a, {
    history: [
      { ...right, deleted: true, deletedAt: t + 10 },
      { ...typo, text: 'Tomatoes', textAt: t + 10 },
    ],
  });

  const after = (await sync(a)).history;
  const live = after.filter((h) => !h.deleted);
  assert.equal(live.length, 1);
  assert.equal(live[0]!.id, typo.id);
  assert.equal(live[0]!.text, 'Tomatoes');
  assert.equal(live[0]!.count, 3);
  assert.equal(after.find((h) => h.id === right.id)!.deleted, true);
});

test('a deleted word stays deleted until it is used again', async () => {
  const { state, login, sync, word } = await start();
  const a = await login();
  const b = await login();
  const t = state.clock;

  await sync(a, { items: [item('i1', 'Milk', t), item('i2', 'Milk', t + 1)] });
  const milk = (await word(a, 'Milk'))!;
  await sync(a, { history: [{ ...milk, deleted: true, deletedAt: t + 100 }] });
  assert.equal(await word(b, 'Milk'), undefined);
  assert.equal((await sync(b)).history[0]!.deleted, true);

  // An item entered on an offline device before the deletion does not bring the word back.
  await sync(b, { items: [item('i3', 'Milk', t + 50)] });
  assert.equal(await word(a, 'Milk'), undefined);

  await sync(b, { items: [item('i4', 'milk', t + 200)] });
  const back = await word(a, 'milk');
  assert.equal(back?.id, milk.id);
  assert.equal(back?.count, 1, 'counting starts over');
  assert.equal((await sync(a)).history.length, 1);
});

test('a word a device added while offline is counted on the row the device made', async () => {
  const { state, login, sync, word } = await start();
  const a = await login();
  const b = await login();
  const t = state.clock;
  const mine = { id: 'h-a', text: 'Milk', textAt: t, deleted: false, deletedAt: 0 };

  const res = await sync(a, { history: [mine], items: [item('i1', 'Milk', t)] });
  assert.equal(res.history.length, 1);
  assert.equal(res.history[0]!.id, 'h-a');
  assert.equal(res.history[0]!.count, 1);

  // Another device added the same word offline: its row gives way to the one the server has.
  const since = (await sync(b)).rev;
  const other = await sync(b, {
    since,
    history: [{ id: 'h-b', text: 'milk', textAt: t + 5, deleted: false, deletedAt: 0 }],
    items: [item('i2', 'milk', t + 5)],
  });
  assert.equal(other.history.find((h) => h.id === 'h-b')!.deleted, true);
  assert.equal(other.history.find((h) => h.id === 'h-a')!.count, 2);
  assert.equal((await sync(a)).history.length, 1);
  assert.equal((await word(a, 'Milk'))?.count, 2);
});

test('unused words are forgotten: after a month when used once, after a year when repeated', async () => {
  const { state, login, sync, word } = await start();
  const a = await login();
  const t = state.clock;
  const gone = { deleted: true, deletedAt: t + 1 };

  await sync(a, {
    lists: [list],
    items: [
      item('i1', 'Once', t, gone),
      item('i2', 'Still listed', t),
      item('i3', 'Repeated', t, gone),
      item('i4', 'Repeated', t, gone),
    ],
  });

  state.clock += 29 * DAY;
  assert.ok(await word(a, 'Once'));

  state.clock += 2 * DAY;
  const afterMonth = await sync(a);
  assert.equal(afterMonth.history.find((h) => h.text === 'Once')!.deleted, true);
  assert.ok(await word(a, 'Still listed'), 'a word on a list is never forgotten');
  assert.ok(await word(a, 'Repeated'));

  // A forgotten word comes back with any later sync that uses it, even one entered offline earlier.
  await sync(a, { items: [item('i5', 'Once', t + 10 * DAY, gone)] });
  assert.equal((await word(a, 'Once'))?.count, 1);

  state.clock += 365 * DAY;
  // The first session has expired by now.
  const b = await login();
  assert.equal(await word(b, 'Repeated'), undefined);
  assert.equal(await word(b, 'Once'), undefined);
  assert.ok(await word(b, 'Still listed'));
});

test('invalid history rows are rejected', async () => {
  const { state, login, post } = await start();
  const a = await login();
  const row = { id: 'h1', text: 'Milk', textAt: state.clock, deleted: false, deletedAt: 0 };

  assert.equal((await post('/api/sync', { history: [{ ...row, text: '   ' }] }, a)).status, 400);
  assert.equal((await post('/api/sync', { history: [{ ...row, id: 'bad id!' }] }, a)).status, 400);
  assert.equal((await post('/api/sync', { history: [{ ...row, deleted: 'no' }] }, a)).status, 400);
  assert.equal((await post('/api/sync', { history: 'none' }, a)).status, 400);
});

test('a database from before the history gets one built from its items', async () => {
  const { state, login, sync, word, restart } = await start();
  const a = await login();
  const t = state.clock;

  await sync(a, {
    lists: [list],
    items: [
      item('i1', 'Milk', t - 90 * DAY, { deleted: true, deletedAt: t }),
      item('i2', 'milk', t),
      item('i3', 'Bread', t - 90 * DAY, { deleted: true, deletedAt: t }),
    ],
  });

  // Put the database back into its pre-history shape.
  await restart(() => {
    const db = new DatabaseSync(join(state.dir, 'lists.db'));
    db.exec("DELETE FROM history; DELETE FROM meta WHERE key = 'history_since'");
    db.close();
  });

  const b = await login();
  const milk = await word(b, 'milk');
  assert.equal(milk?.count, 2);
  assert.equal(milk?.firstAt, t - 90 * DAY);
  assert.equal(milk?.lastAt, t);

  // Words that were already old get a fresh month before they are forgotten.
  state.clock += 29 * DAY;
  assert.equal((await word(b, 'Bread'))?.count, 1);
  state.clock += 2 * DAY;
  assert.equal(await word(b, 'Bread'), undefined);
});
