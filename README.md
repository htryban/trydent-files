# Trydent Files

A Material 3 file manager for Android, in the spirit of Google Files. It adds root browsing,
a two-pane layout for foldables and tablets, and fast file name search.

Work in progress (0.1.0). Local and root storage work today. Network shares (SMB, SFTP, WebDAV,
FTP) and cloud storage (Google Drive first) are shown in the app as planned.

## Features

- **Browse** internal storage and other volumes. Copy, move, rename, delete, share, open with,
  and file properties (with permissions when browsing as root).
- **Categories:** images, videos, audio, documents, downloads and apps (APKs), from MediaStore.
- **Sorting:** by name, date, size or type, folders first or mixed. The default is date, newest
  first. Each folder can keep its own order.
- **Root:** browse the whole file system through a root service (libsu). The app detects the
  root manager, including renamed or hidden ones, and shows read-only views of installed
  KernelSU/Magisk modules and LSPosed modules with their scopes.
- **Two panes when unfolded** (on windows 800dp wide or more): the divider follows a vertical
  hinge or can be dragged. Drag the divider to either edge to close a pane. Move or copy
  between panes with the transfer bar or by dragging files across.
- **Search** in three scopes: this folder, all files, or everywhere. It matches parts of
  names, word initials ("ssm" finds `super_secret_movie`) and small typos.
  - **Index (optional):** the app offers to keep a name index for instant results. It's
    rebuilt in the background and only folders that changed are re-read.
  - **Exclusions:** keep files or folders out of search and the index, from their ⋮ menu.
    A search started inside an excluded folder still searches it.
- **Look:** Material 3 expressive, dynamic color, pure black dark theme, and a smoother back
  gesture.

## Requirements

- Android 8.0 (API 26) or newer
- Storage access: "All files access" on Android 11 and newer, storage permission before that.
  The Home screen asks for it.
- Root (KernelSU, KernelSU Next, Magisk or APatch) is optional; it's only for root browsing and
  the module views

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

## License

[MIT](LICENSE)
