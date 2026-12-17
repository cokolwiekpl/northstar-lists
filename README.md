# Northstar Lists

Simple lists (groceries, things to pack and so on) for one person across several Android devices. The app is available in English and Polish.

- [northstar-lists-app](northstar-lists-app/README.md): Android app (Kotlin, Jetpack Compose). Works offline and syncs in the background.
- [northstar-lists-srv](northstar-lists-srv/README.md): sync server (Node.js 24, SQLite) running as a Docker container, e.g. through Portainer behind Caddy.

Order of setup: deploy the server first and give it an `APP_PASSWORD`, then install the app on your phones and enter the server address and that password on each one.
