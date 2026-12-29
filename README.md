# Trydent Files

A Material 3 file manager for Android, in the spirit of Google Files. It adds root browsing,
a two-pane layout for foldables and tablets, and fast file name search.

Local and root storage, network shares (SMB, SFTP, WebDAV, FTP/FTPS) and Google Drive work
today. Dropbox and OneDrive are built but not yet tested against real accounts.

## Features

- **Browse** internal storage and other volumes. Copy, move, rename, delete, share, open with,
  and file properties (with permissions when browsing as root).
- **Categories:** images, videos, audio, documents, downloads and apps (APKs), from MediaStore.
  **Recents** (files added in the last week) is a button on Home and an optional category.
- **Trash:** deleted files on the phone go to Android's own trash for 30 days, the same one
  Google Files and Photos use, with Undo right after deleting. With root, app data, Android/data
  and other files on /data go to a separate trash in /data/trydent-trash. Home › Tools › Trash
  restores or deletes them for good. Settings › Browsing can turn either off.
- **Open with:** other apps can open videos, photos, audio, PDFs and text files in Trydent's
  built-in viewers ("Trydent Player", "Trydent Photos" and so on in Android's chooser).
- **Copy to other apps:** copied files can also be pasted in other apps, like Messages
  (Settings › Browsing).
- **Attach files in other apps:** your storage, servers and clouds are listed in the ☰ menu of
  Android's own file picker (read-only, never root storage). No root needed.
- **Optional LSPosed module**, with a scope for each of its two extras:
  - System UI: hides Android's "Copied" clipboard popup for files copied in the app. Other apps
    keep theirs.
  - System framework (needs a reboot): Trydent Files can open instead of Android's picker when an
    app asks for a file. Off until you choose it in Settings › Opening files › When an app asks
    for a file.
- **Sorting:** by name, date, size or type, folders first or mixed. The default is date, newest
  first. Each folder can keep its own order.
- **Root:** browse the whole file system through a root service (libsu). The app detects the
  root manager, including renamed or hidden ones, and shows read-only views of installed
  KernelSU/Magisk modules and LSPosed modules with their scopes.
  - **Source:** each module's sheet shows its zip or APK on the phone (to share or show in its
    folder) and a link to its repository. The link comes from, in order: one you set, a git
    checkout in your project folders (Modules › Project folders), `source=`, `homepage=` or
    `updateJson=` in the module's `module.prop`, then the update json's `zipUrl` or the LSPosed
    module repository.
  - **Module authors:** for a root module, add `updateJson=` (raw GitHub link to an update json)
    to `module.prop`. For an LSPosed module, add `source=https://github.com/you/repo` to
    `META-INF/xposed/module.prop`. LSPosed ignores keys it doesn't know.
- **Two panes when unfolded** (on windows 800dp wide or more): the divider follows a vertical
  hinge or can be dragged. Drag the divider to either edge to close a pane. Move or copy
  between panes with the transfer bar or by dragging files across.
- **Search** in three scopes: this folder, all files, or everywhere. It matches parts of
  names, word initials ("ssm" finds `super_secret_movie`) and small typos.
  - **Index (optional):** the app offers to keep a name index for instant results. It's
    rebuilt in the background and only folders that changed are re-read.
  - **Exclusions:** keep files or folders out of search and the index, from their ⋮ menu.
    A search started inside an excluded folder still searches it.
- **Network and cloud:** SMB, SFTP, WebDAV (Nextcloud, ownCloud, NAS) and FTP/FTPS
  connections, found on your Wi-Fi or typed in. A self-signed certificate can be trusted after
  checking its fingerprint; only that exact certificate is accepted afterwards. Cloud storage:
  Google Drive, Dropbox and OneDrive, with more than one account each.
- **In-app updates:** when a new release is published here on GitHub, a banner in the app
  offers it. The app downloads it, checks that it's signed like the installed app, and installs
  it. Settings › About can check by hand or turn the automatic check off.
- **Look:** Material 3 expressive, dynamic color, pure black dark theme, and a smoother back
  gesture.

## Requirements

- Android 8.0 (API 26) or newer
- Storage access: "All files access" on Android 11 and newer, storage permission before that.
  The Home screen asks for it.
- Root (KernelSU, KernelSU Next, Magisk or APatch) is optional; it's only for root browsing and
  the module views

## Install

Download the APK from the [latest release](https://github.com/htryban/trydent-files/releases/latest)
and open it on your phone (allow your browser or file manager to install apps when asked).
After that, new versions show up as a banner inside the app.

## Building

Standard Gradle Android project (AGP 9, Kotlin 2.5, Compose, Navigation 3):

```sh
./gradlew assembleDebug
```

`gradle.properties` sets `android.aapt2FromMavenOverride=/usr/bin/aapt2`, because the app is
developed on an arm64 phone (in a Debian chroot), and Google ships aapt2 only for x86_64. On a
regular x86_64 machine, delete that line. To set up an SDK on arm64 Linux, see
`tools/setup-sdk.sh`: it downloads the SDK packages and uses `tools/patch_arsc.py` to make the
platform jar readable by Debian's older aapt2.

Signing: if a `keystore.properties` file exists in the project root (`storeFile`,
`storePassword`, `keyAlias`, `keyPassword`), both debug and release builds use that key.
Otherwise debug builds use the standard debug key.

Cloud sign-in: Dropbox and OneDrive need an app registered with each service. Put the ids in a
`cloud.properties` file in the project root (`dropboxAppKey=…`, `onedriveClientId=…`; it's
ignored by git). Without it, the app asks for them the first time you sign in. Register Dropbox
with the redirect URI `http://localhost:53139/`, and OneDrive (Microsoft Entra, "Mobile and
desktop applications") with `trydentfiles://oauth/onedrive`.

## License

Copyright (C) 2026 Henry Tryban

Trydent Files is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License, version 3](LICENSE). Anyone who shares this app or a version of it
must share its full source under the same license. Versions before this license change
(commit `8b82c8b` and earlier) were released under the MIT License.

**Additional permission under GNU GPL version 3 section 7:** if you modify this program, or any
covered work, by linking or combining it with Google Play services (or a modified version of that
library), containing parts covered by the terms of the Android Software Development Kit License,
the licensors of this program grant you additional permission to convey the resulting work.

### Name and icon

The license covers the code, not the Trydent Files name or its icon. Use them only to refer to
this app or in unmodified builds of it. If you publish a modified version, give it a different
name, icon and application ID so it isn't mistaken for this app.
