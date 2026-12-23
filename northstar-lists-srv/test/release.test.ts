import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdirSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { AddressInfo } from 'node:net';
import { createApp } from '../server/app.ts';

const PASSWORD = 'test-password';
const dir = mkdtempSync(join(tmpdir(), 'northstar-lists-release-'));
let app = createApp({ dataDir: dir, password: PASSWORD });
let base = '';
let token = '';

const listen = async () => {
  await new Promise<void>((resolve) => app.server.listen(0, '127.0.0.1', resolve));
  base = `http://127.0.0.1:${(app.server.address() as AddressInfo).port}`;
};

before(async () => {
  await listen();
  const res = await fetch(base + '/api/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ password: PASSWORD }),
  });
  token = ((await res.json()) as { token: string }).token;
});
after(() => {
  app.close();
  rmSync(dir, { recursive: true, force: true });
});

const auth = () => ({ Authorization: `Bearer ${token}` });
const upload = (query: string, body: Uint8Array<ArrayBuffer>, headers: Record<string, string> = auth()) =>
  fetch(`${base}/api/app?${query}`, { method: 'PUT', headers, body });

/** Something that starts like a zip archive, as every APK does. */
const apk = (fill: number, size = 300_000) => {
  const bytes = new Uint8Array(size).fill(fill);
  bytes.set([0x50, 0x4b, 0x03, 0x04]);
  return bytes;
};

test('there is no build until one is uploaded', async () => {
  assert.equal((await fetch(base + '/api/app', { headers: auth() })).status, 404);
  assert.equal((await fetch(base + '/api/app/apk', { headers: auth() })).status, 404);
});

test('app builds need a token', async () => {
  assert.equal((await fetch(base + '/api/app')).status, 401);
  assert.equal((await fetch(base + '/api/app/apk')).status, 401);
  assert.equal((await upload('versionCode=2&versionName=0.2.0', apk(1), {})).status, 401);
});

test('an uploaded build can be downloaded unchanged', async () => {
  const file = apk(7);
  const res = await upload('versionCode=2&versionName=0.2.0', file);
  assert.equal(res.status, 200);
  const expected = { versionCode: 2, versionName: '0.2.0', size: file.length, sha256: createHash('sha256').update(file).digest('hex') };
  assert.deepEqual(await res.json(), expected);

  assert.deepEqual(await (await fetch(base + '/api/app', { headers: auth() })).json(), expected);
  const download = await fetch(base + '/api/app/apk', { headers: auth() });
  assert.equal(download.headers.get('content-length'), String(file.length));
  assert.deepEqual(new Uint8Array(await download.arrayBuffer()), file);
});

test('a bad upload is rejected and the previous build stays', async () => {
  assert.equal((await upload('versionCode=3&versionName=0.3.0', new Uint8Array(1000).fill(9))).status, 400);
  assert.equal((await upload('versionCode=zero&versionName=0.3.0', apk(2))).status, 400);
  assert.equal((await upload('versionCode=3&versionName=bad name', apk(2))).status, 400);
  assert.equal((await upload('versionCode=3', apk(2))).status, 400);

  const info = (await (await fetch(base + '/api/app', { headers: auth() })).json()) as { versionCode: number };
  assert.equal(info.versionCode, 2);
});

test('a version code the app cannot read is rejected', async () => {
  for (const code of ['2100000001', '3000000000', '9007199254740991', '1e99', 'Infinity', '2.5', '0', '-1']) {
    assert.equal((await upload(`versionCode=${code}&versionName=0.3.0`, apk(2))).status, 400, code);
  }
});

test('a failed write does not take the server down', async () => {
  // A directory in place of the temporary file makes opening it for writing fail.
  const blocked = join(dir, 'app', 'app.apk.part');
  mkdirSync(blocked);
  try {
    // The connection may be cut before the error response gets through; both count as a refusal.
    const status = await upload('versionCode=3&versionName=0.3.0', apk(2)).then((r) => r.status, () => 500);
    assert.equal(status, 500);
  } finally {
    rmSync(blocked, { recursive: true, force: true });
  }

  assert.equal((await fetch(base + '/api/health')).status, 200);
  const info = (await (await fetch(base + '/api/app', { headers: auth() })).json()) as { versionCode: number };
  assert.equal(info.versionCode, 2);
});

test('a newer build replaces the old one and survives a restart', async () => {
  const file = apk(3, 1234);
  assert.equal((await upload('versionCode=3&versionName=0.3.0', file)).status, 200);

  app.close();
  app = createApp({ dataDir: dir, password: PASSWORD });
  await listen();

  const info = (await (await fetch(base + '/api/app', { headers: auth() })).json()) as { versionCode: number; size: number };
  assert.deepEqual([info.versionCode, info.size], [3, 1234]);
  const download = await fetch(base + '/api/app/apk', { headers: auth() });
  assert.deepEqual(new Uint8Array(await download.arrayBuffer()), file);
});
