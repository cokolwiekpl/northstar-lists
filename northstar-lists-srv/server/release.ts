import type { IncomingMessage, ServerResponse } from 'node:http';
import { createHash } from 'node:crypto';
import { createReadStream, createWriteStream, existsSync, mkdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { pipeline } from 'node:stream/promises';

/*
 * The latest build of the Android app, kept next to the database so that the app can update itself.
 *
 * The server does not look inside the file: whoever uploads it says which version it is. Android
 * only installs an update signed with the same key as the installed app, so a file from anyone
 * else is refused by the phone.
 */

const MAX_APK_BYTES = 200 * 1024 * 1024;
/** The highest version code Google Play accepts; the app reads the code as a 32-bit number. */
const MAX_VERSION_CODE = 2_100_000_000;

/** What the app is told about the build on the server. */
export interface Release {
  versionCode: number;
  versionName: string;
  size: number;
  sha256: string;
}

/** A request the caller answers with the given HTTP status. */
export class ReleaseError extends Error {
  status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

export function createReleases(dataDir: string) {
  const dir = join(dataDir, 'app');
  const apk = join(dir, 'app.apk');
  const meta = join(dir, 'app.json');
  const incoming = join(dir, 'app.apk.part');

  /** The build on the server, or null when none has been uploaded. */
  const latest = (): Release | null => {
    if (!existsSync(meta) || !existsSync(apk)) return null;
    try {
      return JSON.parse(readFileSync(meta, 'utf8')) as Release;
    } catch {
      return null;
    }
  };

  /** Stores the request body as the new build. The previous one stays in place until the upload is complete. */
  const upload = async (req: IncomingMessage, query: URLSearchParams): Promise<Release> => {
    const versionCode = Number(query.get('versionCode'));
    const versionName = query.get('versionName') ?? '';
    if (!Number.isInteger(versionCode) || versionCode < 1 || versionCode > MAX_VERSION_CODE) {
      throw new ReleaseError(400, 'Invalid versionCode.');
    }
    if (!/^[0-9A-Za-z.+_-]{1,40}$/.test(versionName)) throw new ReleaseError(400, 'Invalid versionName.');

    mkdirSync(dir, { recursive: true });
    const hash = createHash('sha256');
    let size = 0;
    let start = Buffer.alloc(0);
    try {
      // pipeline also reports a failed write (e.g. a full disk), which would otherwise end the whole process.
      await pipeline(
        req,
        async function* (chunks: AsyncIterable<Buffer>) {
          for await (const chunk of chunks) {
            size += chunk.length;
            if (size > MAX_APK_BYTES) throw new ReleaseError(413, 'File too large.');
            if (start.length < 2) start = Buffer.concat([start, chunk]).subarray(0, 2);
            hash.update(chunk);
            yield chunk;
          }
        },
        createWriteStream(incoming),
      );
      // An APK is a zip archive.
      if (start.toString('latin1') !== 'PK') throw new ReleaseError(400, 'Not an APK file.');
    } catch (e) {
      rmSync(incoming, { force: true });
      throw e;
    }

    const release: Release = { versionCode, versionName, size, sha256: hash.digest('hex') };
    renameSync(incoming, apk);
    writeFileSync(meta, JSON.stringify(release));
    return release;
  };

  /** Sends the build to the app. */
  const download = (res: ServerResponse): void => {
    const release = latest();
    if (!release) throw new ReleaseError(404, 'No app build on the server.');
    res.writeHead(200, {
      'Content-Type': 'application/vnd.android.package-archive',
      'Content-Length': release.size,
      'Cache-Control': 'no-store',
    });
    createReadStream(apk).on('error', () => res.destroy()).pipe(res);
  };

  return { latest, upload, download };
}
