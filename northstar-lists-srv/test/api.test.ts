import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { AddressInfo } from 'node:net';
import { createApp } from '../server/app.ts';

const PASSWORD = 'test-password';
const dir = mkdtempSync(join(tmpdir(), 'northstar-lists-'));
let clock = 1_000_000;
let app = createApp({ dataDir: dir, password: PASSWORD, now: () => clock });
let base = '';

const listen = async () => {
  await new Promise<void>((resolve) => app.server.listen(0, '127.0.0.1', resolve));
  base = `http://127.0.0.1:${(app.server.address() as AddressInfo).port}`;
};

before(listen);
after(() => {
  app.close();
  rmSync(dir, { recursive: true, force: true });
});

const post = (path: string, body: unknown, token?: string) =>
  fetch(base + path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify(body),
  });

const login = async () => {
  const res = await post('/api/login', { password: PASSWORD, device: 'test' });
  assert.equal(res.status, 200);
  return ((await res.json()) as { token: string }).token;
};

interface SyncResult {
  serverId: string;
  rev: number;
  lists: Record<string, unknown>[];
  items: Record<string, unknown>[];
}

const sync = async (token: string, body: unknown): Promise<SyncResult> => {
  const res = await post('/api/sync', body, token);
  assert.equal(res.status, 200);
  return (await res.json()) as SyncResult;
};

const list = (id: string, over: Record<string, unknown> = {}) => ({
  id, name: 'Groceries', nameAt: 100, position: 1, positionAt: 100, deleted: false, deletedAt: 0, ...over,
});

const item = (id: string, over: Record<string, unknown> = {}) => ({
  id, listId: 'l1', text: 'Milk', textAt: 100, checked: false, checkedAt: 100,
  position: 1, positionAt: 100, deleted: false, deletedAt: 0, ...over,
});

test('health works without signing in', async () => {
  const res = await fetch(base + '/api/health');
  const { version } = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8')) as { version: string };
  assert.deepEqual(await res.json(), { ok: true, app: 'northstar-lists', version });
});

test('sync requires a token', async () => {
  assert.equal((await post('/api/sync', { since: 0 })).status, 401);
  assert.equal((await post('/api/sync', { since: 0 }, 'zly-token')).status, 401);
  assert.equal((await fetch(base + '/api/events')).status, 401);
});

test('a wrong password is rejected', async () => {
  assert.equal((await post('/api/login', { password: 'not-the-password' })).status, 401);
});

test('changes from one device reach another', async () => {
  const a = await login();
  const b = await login();

  const pushed = await sync(a, { since: 0, lists: [list('l1')], items: [item('i1')] });
  assert.equal(pushed.rev, 1);

  const pulled = await sync(b, { since: 0 });
  assert.equal(pulled.rev, 1);
  assert.deepEqual(pulled.lists, [list('l1')]);
  assert.deepEqual(pulled.items, [item('i1')]);

  const nothing = await sync(b, { since: pulled.rev });
  assert.deepEqual([nothing.lists, nothing.items], [[], []]);
});

test('changes to different fields of the same item merge', async () => {
  const a = await login();
  const b = await login();
  const start = (await sync(a, { since: 0 })).rev;

  await sync(a, { since: start, items: [item('i1', { text: '2% milk', textAt: 200 })] });
  // The second device has not seen the rename and checks the item under its old name.
  const merged = await sync(b, { since: start, items: [item('i1', { checked: true, checkedAt: 300 })] });

  assert.deepEqual(merged.items, [item('i1', { text: '2% milk', textAt: 200, checked: true, checkedAt: 300 })]);
});

test('an older change loses and the device gets the server state', async () => {
  const a = await login();
  const since = (await sync(a, { since: 0 })).rev;

  const res = await sync(a, { since, items: [item('i1', { text: 'Old', textAt: 150 })] });
  assert.equal(res.rev, since, 'nothing changed, so the change number stays put');
  assert.equal(res.items.length, 1);
  assert.equal(res.items[0]!.text, '2% milk');
});

test('a deletion arrives as a flag', async () => {
  const a = await login();
  const b = await login();
  const since = (await sync(b, { since: 0 })).rev;

  await sync(a, { since, items: [item('i1', { deleted: true, deletedAt: 400 })] });
  const pulled = await sync(b, { since });
  assert.equal(pulled.items.length, 1);
  assert.equal(pulled.items[0]!.deleted, true);
});

test('a change number unknown to the server returns everything', async () => {
  const a = await login();
  const all = await sync(a, { since: 999_999 });
  assert.equal(all.lists.length, 1);
  assert.equal(all.items.length, 1);
});

test('a timestamp from the future is clamped', async () => {
  const a = await login();
  const res = await sync(a, { since: 0, items: [item('i2', { textAt: clock * 1000 })] });
  const row = res.items.find((i) => i.id === 'i2')!;
  assert.equal(row.textAt, clock + 5 * 60 * 1000);
});

test('invalid data returns 400 and saves nothing', async () => {
  const a = await login();
  const before = (await sync(a, { since: 0 })).rev;
  const res = await post('/api/sync', { since: 0, lists: [list('l9')], items: [item('i9', { checked: 'tak' })] }, a);
  assert.equal(res.status, 400);
  assert.equal((await sync(a, { since: 0 })).rev, before);
  assert.equal((await post('/api/sync', 'not an object', a)).status, 400);
  assert.equal((await post('/api/sync', { lists: [list('bad id!')] }, a)).status, 400);
});

test('the event stream reports the new change number', async () => {
  const a = await login();
  const ctrl = new AbortController();
  const res = await fetch(base + '/api/events', { headers: { Authorization: `Bearer ${a}` }, signal: ctrl.signal });
  assert.equal(res.status, 200);
  const reader = res.body!.pipeThrough(new TextDecoderStream()).getReader();

  const first = (await reader.read()).value!;
  const current = Number(/^data: (\d+)/.exec(first)![1]);

  await sync(a, { since: current, lists: [list('l2', { name: 'Pharmacy' })] });
  const second = (await reader.read()).value!;
  assert.equal(second, `data: ${current + 1}\n\n`);
  ctrl.abort();
});

test('signing out invalidates the token', async () => {
  const a = await login();
  assert.equal((await post('/api/logout', {}, a)).status, 200);
  assert.equal((await post('/api/sync', { since: 0 }, a)).status, 401);
});

test('a device unused for 90 days has to sign in again', async () => {
  const DAY = 24 * 60 * 60 * 1000;
  const used = await login();
  const unused = await login();

  clock += 60 * DAY;
  assert.equal((await post('/api/sync', { since: 0 }, used)).status, 200);
  clock += 31 * DAY;
  // 31 days since the last request of one device, 91 of the other.
  assert.equal((await post('/api/sync', { since: 0 }, used)).status, 200);
  assert.equal((await post('/api/sync', { since: 0 }, unused)).status, 401);
  assert.equal((await fetch(base + '/api/events', { headers: { Authorization: `Bearer ${unused}` } })).status, 401);

  // Signing in clears the expired session away and leaves the one in use.
  await login();
  assert.equal((await post('/api/sync', { since: 0 }, unused)).status, 401);
  assert.equal((await post('/api/sync', { since: 0 }, used)).status, 200);
});

test('signing in is blocked after 20 failed attempts, then unblocked', async () => {
  for (let i = 0; i < 20; i++) await post('/api/login', { password: 'wrong' });
  assert.equal((await post('/api/login', { password: PASSWORD })).status, 429);
  clock += 16 * 60 * 1000;
  assert.equal((await post('/api/login', { password: PASSWORD })).status, 200);
});

test('a daily database backup is written', () => {
  assert.equal(readdirSync(join(dir, 'backups')).length, 1);
});

test('data survives a restart and a password change signs devices out', async () => {
  const a = await login();
  const before = await sync(a, { since: 0 });

  app.close();
  app = createApp({ dataDir: dir, password: PASSWORD, now: () => clock });
  await listen();
  const afterRestart = await sync(a, { since: 0 });
  assert.equal(afterRestart.serverId, before.serverId);
  assert.equal(afterRestart.rev, before.rev);
  assert.equal(afterRestart.items.length, before.items.length);

  app.close();
  app = createApp({ dataDir: dir, password: 'a-different-password', now: () => clock });
  await listen();
  assert.equal((await post('/api/sync', { since: 0 }, a)).status, 401);
});
