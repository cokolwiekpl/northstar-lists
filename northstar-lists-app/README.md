# Northstar Lists: Android app

Simple lists (groceries, things to pack and so on) for one person across several devices. The app works offline on its own copy of the data and exchanges changes with the [northstar-lists-srv](../northstar-lists-srv) server.

## Features

- Multiple lists; reorder lists and items by dragging the handle on the right.
- Tapping an item checks it off (strikethrough); a long press opens editing and deletion.
- The “Add item…” field at the bottom adds an item to the top of the list and suggests previously used items. Entering an item that is already on the list moves it back to the top, unchecked, instead of duplicating it.
- Suggestions come from one history shared by all lists and devices: words used often and recently come first, and words nobody uses are forgotten after a while (see the server README). A long press on a suggestion removes it. The clock icon on the main screen opens the whole history, where a tap on a word corrects or deletes it and the bin icon clears everything; none of this changes the items on your lists.
- The bin icon in the title bar deletes checked items; the menu next to it has “Uncheck all”, rename and delete list.
- On the main screen, a long press on a list card opens rename and delete.
- Dark theme following the system setting.
- English and Polish (see below).
- Sync: changes go to the server right away, or once the network is back when offline (even with the app closed). While the app is open, changes from other devices show up live. The person icon on the main screen shows the sync status and lets you sign the device out.

## Languages

The app follows the phone's language: Polish on a phone set to Polish, English otherwise. On Android 13 and later you can also pick the language for this app alone in **Settings → Apps → Lists → Language**.

Texts live in `app/src/main/res/values/strings.xml` (English, the default) and `app/src/main/res/values-pl/strings.xml` (Polish). When adding a text, add it to both files; `.\gradlew.bat :app:lintRelease` reports any text missing from one of them. Counts use `<plurals>`, because Polish has three plural forms (`one`, `few`, `many`).

To add another language, create `values-<code>/strings.xml` with all the keys; the language list for Android settings is generated from the `values-*` folders (`generateLocaleConfig` in `app/build.gradle.kts`).

## Installing on a phone

1. Build the APK (below) and copy `app/build/outputs/apk/release/app-release.apk` to the phone.
2. Open the file on the phone and allow installing from that source.
3. On first launch enter the server address (e.g. `lists.example.com`) and the `APP_PASSWORD` password.

A newer version installs the same way, on top of the previous one; data is kept.

## Building

Requires JDK 17 or newer and the Android SDK. The SDK path comes from `local.properties` (`sdk.dir=...`) or the `ANDROID_HOME` variable.

```powershell
.\gradlew.bat :app:assembleRelease
```

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

Before releasing a new version, bump `versionCode` and `versionName` in `app/build.gradle.kts`.

### Signing key

Releases are signed with the key in `keystore/northstar-lists.jks`; its password is in `keystore.properties`. Both files are kept out of the repository (`.gitignore`). **Back them up somewhere safe.** Android only accepts an update signed with the same key as the installed version; without the key you have to uninstall the app and install it again (the lists come back from the server after signing in).

Without `keystore.properties` the release is signed with the debug key of the machine that builds it.

## Code layout

- `data/Model.kt`, `data/Db.kt`: lists and items in the local Room database; the same classes are the wire format for the server.
- `data/Repository.kt`: every change to lists; writes to the local database and asks for a sync.
- `data/SyncManager.kt`: exchanging changes with the server, retries through WorkManager, live change notifications.
- `data/Merge.kt`: field-by-field merging and positions after a drag (tests in `app/src/test`).
- `data/History.kt`: choosing and ordering suggestions from the history (tests in `app/src/test`).
- `data/Api.kt`, `data/Settings.kt`: HTTP requests and the remembered sign-in.
- `ui/`: Jetpack Compose screens (sign-in, lists overview, single list, suggestion history) and the theme.
