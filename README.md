# Northstar Lists

Shopping lists, packing lists and other simple checklists, kept on your own server and shared between your Android phones. No accounts, no third-party cloud, no ads: one small server you run yourself and one password.

It is built for one person or one household that wants the same lists on every phone and wants to know where the data lives.

<p align="center">
  <img src="docs/screenshots/lists.png" width="200" alt="Overview of all lists">
  <img src="docs/screenshots/list.png" width="200" alt="A shopping list with some items checked off">
  <img src="docs/screenshots/suggestions.png" width="200" alt="Suggestions shown while typing a new item">
  <img src="docs/screenshots/history.png" width="200" alt="Suggestion history screen">
</p>

## What makes it different

- **Your data stays with you.** Lists are stored in a SQLite file on your server and nowhere else. There is no sign-up; each phone is connected once with the server address and a single password.
- **Works without a connection.** Every phone has its own full copy of the lists. You can add, check off and reorder items in a shop with no signal, and the changes are sent once the network is back, even if the app has been closed in the meantime.
- **Changes from several phones merge instead of colliding.** Each field of an item (text, checked state, position) is merged separately, so one person checking an item off while another renames it loses nothing. While the app is open, changes from other phones appear live.
- **Suggestions that learn from you.** As you type, the app suggests what you have entered before, most used and most recent first. The history is shared by all lists and phones, a word you stop using is forgotten after a while, and you can review, correct or clear it at any time.
- **Updates without an app store.** The server also hands out new versions of the app. When one is available, the main screen offers it and one tap installs it.
- **Small and easy to keep running.** The server is a single Docker container with no runtime dependencies beyond Node.js; backing it up means copying one folder.
- **English and Polish**, following the phone's language, with a dark theme.

## How it works

```
 phone A ──┐
           ├──  HTTPS  ──▶  your server (Docker, SQLite)
 phone B ──┘
```

The app always reads and writes its local database first, so it never waits for the network. In the background it sends its changes to the server and receives the changes made elsewhere. The server keeps the newer value of every field, numbers each change, and tells connected phones right away that there is something new. Deleting is recorded as a change too, so it also reaches a phone that was offline at the time.

The server has no web interface: lists are viewed and edited in the app only.

## What is in this repository

- [northstar-lists-app](northstar-lists-app/README.md): the Android app (Kotlin, Jetpack Compose, Room).
- [northstar-lists-srv](northstar-lists-srv/README.md): the sync server (Node.js 24, TypeScript, SQLite).

## Getting started

1. **Deploy the server** and give it an `APP_PASSWORD`. The [server README](northstar-lists-srv/README.md) covers Portainer, a plain `docker compose` setup, a reverse proxy such as Caddy and Cloudflare Tunnel.
2. **Build the app** and install the APK on your phones; see the [app README](northstar-lists-app/README.md). The build is signed with your own key.
3. **Connect each phone**: on first launch enter the server address and the password.

## Releasing new versions

After the first install you do not need to copy APK files around. Raise the app version and push to `main`: a GitHub Actions workflow tests and builds the signed app and uploads it to your server, and the phones offer the update. Details are in the [app README](northstar-lists-app/README.md#releasing-an-update).

## License

The source code is released under the [MIT License](LICENSE).

The Northstar name, logos, app icon and other brand artwork are not covered by that license and remain the property of their author, all rights reserved. In this repository that means the launcher icon and logo drawables in `northstar-lists-app/app/src/main/res/` (`ic_launcher_foreground.xml`, `northstar_lists_logo.xml`). If you publish a modified version of the app, replace them with your own.
