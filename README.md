# Amethyst Mod Browser

Android companion application for Minecraft Java Edition. This repository stage is focused on finding a working, device-tested way to access Amethyst / Amethyst Offline game files. Mod catalog search, downloads, and installation are intentionally out of scope for this commit.

## Current stage: launcher access diagnostics

The app exposes independent tests for the following routes:

1. **SAF directory tree** — launches `ACTION_OPEN_DOCUMENT_TREE`, stores a persistable grant when the provider supplies one, lists the selected directory, and can create/read/delete a temporary diagnostic file.
2. **SAF single document** — launches `ACTION_OPEN_DOCUMENT`, opens a selected JAR, and tries to persist its URI grant.
3. **Content picker** — tests `ACTION_GET_CONTENT` separately. It reads the selected file immediately and does not claim a persistent grant.
4. **Create-document route** — launches `ACTION_CREATE_DOCUMENT`, writes and reads a small text probe, then attempts to delete it.
5. **Amethyst DocumentsProvider discovery** — lists providers registered for `android.content.action.DOCUMENTS_PROVIDER`. Discovery is metadata only; the app does not directly call a provider protected by `MANAGE_DOCUMENTS`.
6. **Normal File API** — probes the expected Amethyst external-files directory in the app process, including a separate temporary write/read/delete test.
7. **All files access** — offers the Android settings page for `MANAGE_EXTERNAL_STORAGE`, then lets the user rerun the same path test.
8. **Shizuku ADB** — optional Shizuku `UserService` probe. It accepts only the ADB shell UID 2000, checks read/list access, and creates a short-lived temporary test file for write verification. Root-backed mode is deliberately rejected.
9. **Intent / Share** — accepts shared JAR files in the browser app and copies them into its private `files/integration-inbox` directory. It also checks whether the selected launcher declares an external JAR `ACTION_SEND` / `ACTION_VIEW` handler.

The test screen defaults to the Amethyst access path shape:
`/storage/emulated/0/Android/data/<launcher-package>/files`.
Installed launcher candidates are discovered by their visible app label or package name. The detected package and path are not treated as authoritative; the path remains editable so the result can be checked against the actual installation.

## Important platform limits

- Android 11+ prevents `ACTION_OPEN_DOCUMENT` and `ACTION_OPEN_DOCUMENT_TREE` from selecting individual files or folders inside `Android/data` and `Android/obb`. A third-party DocumentsProvider may expose its own hierarchy in SAF, but only a real user-selected URI grant and device test can establish whether it works.
- `MANAGE_EXTERNAL_STORAGE` is not considered a guaranteed bypass for another app's app-specific `Android/data` directory. Its status and the actual File API test are shown separately.
- A DocumentsProvider protected by `android.permission.MANAGE_DOCUMENTS` is intended to be mediated by system DocumentsUI. The app must not call it directly; SAF user selection grants narrow URI access.
- Shizuku in this build is intentionally tested in ADB mode (UID 2000), not root. ADB-shell capabilities can still vary by Android release and OEM implementation.
- Existing Amethyst code that selects a `.jar` uses that file to launch a Java installer UI. It is not evidence of ordinary single-mod installation into the selected profile's `mods` directory.
- The diagnostic screen never scans Minecraft mods, edits launcher profiles, copies files into game folders, or installs anything.

## Shizuku setup

Install and start Shizuku, then start its non-root server using Android Wireless debugging. Grant Amethyst Mod Browser permission in Shizuku and press **Check Shizuku / connect ADB** in the diagnostic screen. If the returned UID is not 2000, this diagnostic path is intentionally refused. Shizuku must normally be started again after a device reboot when using the wireless-debugging backend.

Official guide: https://shizuku.rikka.app/guide/setup/

## Manual device test plan

Run these checks on the target iQOO device, not only in an emulator:

1. Verify that Amethyst and Amethyst Offline appear in installed launcher candidates. Record each displayed package and generated files path.
2. Refresh DocumentsProvider discovery. Check whether an Amethyst/Pojav provider is listed and record its package, authority, and protection permission.
3. Launch the SAF tree picker. Navigate to the Amethyst provider if it is offered. Select its root only if Android allows it. Confirm listing and the temporary write/read/delete test.
4. Force-stop and relaunch Amethyst Mod Browser. Confirm whether the selected tree grant remains listed as persisted.
5. Test a single JAR with `ACTION_OPEN_DOCUMENT` and separately with `ACTION_GET_CONTENT`. Record whether the picker can reach the source and whether the file stream opens. Confirm which route retains a grant.
6. Test `ACTION_CREATE_DOCUMENT` in a user-selected writable staging folder. Confirm the probe file is removed; otherwise delete it manually.
7. Test normal File API access to the detected Amethyst files path. Request All files access only as a separate experiment, return to the app, and rerun the test.
8. Start Shizuku via Wireless debugging, grant permission, confirm UID 2000, and test read/list plus temporary write/read/delete. Repeat for Amethyst Offline.
9. From a file manager, use Share on a harmless test JAR and select Amethyst Mod Browser. Confirm the copy appears in the private inbox. This does not test mod installation.
10. Compare all results. Do not select an installation architecture until at least one route has passed on the actual device.

## Build and tests

The repository currently has no Gradle wrapper. With JDK 17 and a compatible Gradle 8.13 installation:

```bash
gradle testDebugUnitTest assembleDebug
```

Unit tests cover the pure path-access classification rules. SAF, package discovery, MANAGE_EXTERNAL_STORAGE, and Shizuku require device testing and cannot be proven by JVM unit tests alone.

## Existing foundation

The project remains a single Android app module using Kotlin, Jetpack Compose, and Material 3. Modrinth/CurseForge adapters, local mod library, compatibility logic, and launcher installation adapters will be implemented only after the access tests identify a working route.
