# Northstar Lists: server

Sync server for the [northstar-lists-app](../northstar-lists-app) Android app. It stores one person's lists and exchanges changes between their devices. One Docker container, data in SQLite, access protected by a single password.

The server has no user interface of its own: lists are viewed and edited in the app.

## Environment variables

| Variable | Required | Default | Meaning |
| --- | --- | --- | --- |
| `APP_PASSWORD` | yes | — | Password entered once on each device, at least 8 characters. Ideally long and random. |
| `TUNNEL_TOKEN` | with the tunnel variant | — | Cloudflare Tunnel token. |
| `BIND` | no | `127.0.0.1:3002` | Address and port the server is published on, on the host (variant without a tunnel only). |

## Deploying with Portainer

1. Push the project to a git repository.
2. In Portainer: **Stacks → Add stack → Repository**.
3. Fill in:
   - **Name:** `northstar-lists`
   - **Repository URL:** the repository address
   - **Repository reference:** `refs/heads/main`
   - **Compose path:** `northstar-lists-srv/docker-compose.yml` (your own reverse proxy, e.g. Caddy) or `northstar-lists-srv/docker-compose.tunnel.yml` (Cloudflare Tunnel). If the server lives in its own repository, drop the `northstar-lists-srv/` prefix.
4. Under **Environment variables** add `APP_PASSWORD` and, if needed, `BIND` (proxy variant) or `TUNNEL_TOKEN` (tunnel variant).
5. **Deploy the stack.**

To update after changes in the repository, open the stack and choose **Pull and redeploy**. Data is kept because it lives in a volume.

### Caddy

Use `docker-compose.yml`. The server speaks plain HTTP, so the proxy has to provide HTTPS.

- **Caddy on the host itself:** keep the default `BIND` and add to your `Caddyfile`:

  ```
  lists.example.com {
      reverse_proxy 127.0.0.1:3002
  }
  ```

- **Caddy in a container:** the container cannot see the host's `127.0.0.1`. Set `BIND` to an address Caddy can reach (e.g. `172.17.0.1:3002`, the Docker bridge address) and point `reverse_proxy` at it. Avoid `0.0.0.0:3002`: the port would be open to the world, bypassing HTTPS.

Caddy needs no extra settings for live notifications (`/api/events`).

### Cloudflare Tunnel

`docker-compose.tunnel.yml` runs a `cloudflared` container next to the server, and the server publishes no port. In the Cloudflare dashboard go to **Zero Trust → Networks → Tunnels**, create a tunnel, copy its token into `TUNNEL_TOKEN`, and under **Public Hostname** point an `HTTP` service at `northstar-lists:3000`.

Do not put Cloudflare Access sign-in in front of this hostname: the phone app cannot get through its login page. Access is guarded by `APP_PASSWORD`.

## Deploying from the console

```bash
cp .env.example .env
nano .env                      # set APP_PASSWORD
docker compose up -d
```

## Data and backups

Everything lives in the `northstar-lists-data` volume: the `lists.db` database, a `backups/` folder with daily copies of it (the seven most recent) and an `app/` folder with the latest Android build uploaded by the app's `release.ps1`, which installed apps download to update themselves.

If a reverse proxy sits in front of the server, it must let the upload through (about 2 MB today). Anyone who knows the password can upload a build, but phones refuse one that is not signed with the app's own key.

To copy the whole folder, on the Docker host:

```bash
docker cp $(docker ps -qf name=northstar-lists):/data ./backup-$(date +%F)
```

After restoring an older copy of the database, open the app on each device: a device that notices the change number went backwards uploads everything it has.

## Changing the password

Change `APP_PASSWORD` in the stack variables and redeploy. Every device is signed out and asks for the new password; the lists on them stay.

A device that has not contacted the server for 90 days is signed out the same way, so a lost or forgotten phone does not keep its access forever.

## Local development

Requires Node.js 24. The server has no npm dependencies; `npm install` is only needed for type checking.

```bash
APP_PASSWORD=some-password npm start   # server on port 3000
npm test                               # API tests
npm run check                          # type check
```

## Code layout

- `server/app.ts`: HTTP server (`node:http`), sign-in, sync, live notifications.
- `server/history.ts`: suggestion history: counting uses, corrections from devices, forgetting unused words.
- `server/release.ts`: the latest Android app build, for the app's self-update.
- `server/db.ts`: SQLite database (built-in `node:sqlite` module) and daily backups.
- `server/index.ts`: startup from environment variables.

### API

Every request except `health` and `login` needs an `Authorization: Bearer <token>` header. Error responses are `{error}` with an English message; the app shows its own translated text based on the HTTP status.

| Request | Meaning |
| --- | --- |
| `GET /api/health` | Checks that the server is up; also reports the server's version from `package.json`. |
| `POST /api/login` | `{password, device}` → `{token, serverId}`. At most 20 failed attempts per 15 minutes. The token stops working after 90 days without a request. |
| `POST /api/logout` | Revokes the token. |
| `POST /api/sync` | `{since, lists, items, history}` → `{serverId, rev, lists, items, history}`. Accepts the device's changes and returns rows changed after `since`. |
| `GET /api/events` | SSE stream: the current change number after connecting and after every change. |
| `GET /api/app` | `{versionCode, versionName, size, sha256}` of the app build on the server; 404 when there is none. |
| `GET /api/app/apk` | Downloads that build. |
| `PUT /api/app?versionCode=…&versionName=…` | Uploads a new build (the APK as the request body, at most 200 MB; `versionCode` at most 2100000000), replacing the previous one. |

### How sync works

Each device works on its own copy of the data and keeps working offline. Every field of a list or item (name, checked state, order, deletion) has a last-change timestamp. The server merges incoming changes field by field and keeps the newer value, so checking an item on one phone and renaming it on another do not overwrite each other. Deletion is a flag, so it also reaches devices that were offline at the time.

Every change on the server gets the next number (`rev`). A device remembers the last number it has seen and only asks for newer rows.

### Suggestion history

The server keeps one list of words for the suggestions the app shows while typing, shared by all lists and devices. It counts the uses itself, from the items devices sync, so two devices never overwrite each other's numbers. A use is counted when:

- a new item arrives,
- an item's text changes to a different word,
- an item is unchecked after staying checked for at least an hour (a quick check and uncheck is treated as a slip).

Words are compared ignoring case and surrounding spaces. Devices keep a copy of the history, so suggestions also work offline, and may only correct a word's text or delete it; both merge by timestamp like the fields of an item. Correcting a word into one that already exists merges the two and adds their uses up. A deleted word comes back when it is entered again later.

A few times a day the server forgets words nobody uses: a word used once goes a month after it was entered, a word used more often a year after its last use. A word that is on some list at the moment is never forgotten.

When a server from before this feature is updated, the history is built once from the items already in the database, and those words get a fresh month before any of them is forgotten. **Update the server before the app**: the app also works with an older server, but then its history stays on the device and shows up as changes waiting to be sent.
