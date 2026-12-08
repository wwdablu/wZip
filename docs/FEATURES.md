# wZip — Feature Inventory and Gap Analysis

_First prepared 2026-12-08 against `master` @ 97f2a4d (version 1.2.0). Updated 2026-12-09 for version 2.0.0 on the `enhancements_2_0_0` branch._

## 1. Features in wZip 2.0.0

| Area | What exists | Where |
|---|---|---|
| Public API | `WZip.zip`, `WZip.unzip` and `WZip.list`, callable from Kotlin and Java (`@JvmStatic`, `@JvmOverloads`) | `WZip.kt` |
| Coroutines | `zipAwait`, `unzipAwait` and `listAwait` run on `Dispatchers.IO`; cancelling the coroutine cancels the operation | `WZip.kt` |
| Sources and targets | `WZipSource` / `WZipTarget` wrap a `DocumentFile`, `File`, `Uri` (`content://` document or tree, `file://`) or stream. The original `DocumentFile`-only functions still exist | `WZipSource.kt`, `Resolver.kt` |
| Zip creation | Files and folders, with folders added recursively and entries keeping relative paths. STORED or DEFLATED compression, level 0–9. Archive comment. File times stored. The archive being written is never added to itself | `ArchiveEngine.kt` |
| Extraction | Recreates the folder tree, including empty folders. 256 KB buffered copy. MIME type from the file extension. Conflict policy `OVERWRITE` (default), `SKIP` or `RENAME`. Extract everything or only selected entries (`extractOnly`, `WZipEntryFilter`). Restores file and folder times for `File` destinations | `ArchiveEngine.kt` |
| Listing | Entry name, folder flag, sizes, CRC, time, comment and method, plus the archive comment, without extracting. Random access through the central directory for files and seekable `content://` documents; streams are scanned instead | `CentralDirectory.kt`, `ArchiveEngine.kt` |
| Security | Entries with absolute, drive-letter, `..` or NUL paths make extraction fail before anything is written outside the destination (Zip Slip) | `EntryPaths.kt` |
| Character sets | Charset for entry names and comments not flagged as UTF-8 (default UTF-8) | `WZipOptions.kt` |
| Threading | Each callback-based call runs on its own `wZip-<id>` thread. Callbacks arrive on the main thread by default (`deliverOnMainThread`) | `WZip.kt`, `DispatchingCallback.kt` |
| Callbacks | `onStart`, `onZipComplete` (with a `DocumentFile` or a `WZipTarget`), `onUnzipComplete`, `onError`, and optional `onProgress` and `onCancelled` | `WZipCallback.kt` |
| Progress | `WZipProgress` with bytes and entries processed, totals and the current entry, at most every 100 ms | `ProgressReporter.kt` |
| Cancellation | `WZipTask.cancel()`; the partial archive, or everything extraction created, is deleted | `WZipTask.kt`, `ArchiveEngine.kt` |
| Error reporting | Every failure, including invalid input and streams that can't be opened, reaches `onError` (or is thrown by the suspend functions) | `WZip.kt` |
| Dependencies | Only the Android SDK, `java.util.zip` / `java.nio`, AndroidX and `kotlinx-coroutines-android` | `wzip/build.gradle` |
| Platform | `minSdk` 31 (Android 12), `targetSdk` 34 | `wzip/build.gradle` |
| Tests | 19 JVM unit tests and 29 instrumented tests (passing on an Android 15 emulator) | `wzip/src/test`, `wzip/src/androidTest` |
| Distribution | Version 2.0.0, set up for JitPack (`maven-publish`, `jitpack.yml` with JDK 17) | `wzip/build.gradle`, `jitpack.yml` |

### Current limitations
- Zip format only (by choice; see item 18).
- Zip64 archives (over 4 GB or 65,535 entries) are untested. Listing them falls back to a scan.
- Unzip progress counts bytes read from the archive, not extracted bytes, and has no total entry count.
- Timestamps can only be restored to `File` / `file://` destinations, because the Storage Access Framework can't set them.
- Listing a stream, or a provider without random access, can't return comments.
- `onProgress` for the suspend functions is called on the IO thread.
- Requires Android 12 or later.

## 2. Comparable open-source libraries

Some of these libraries handle other archive formats as well; wZip deliberately stays zip-only, so only their zip features are relevant here.

| Library | Language | Main capabilities | Notes |
|---|---|---|---|
| **[zip4j](https://github.com/srikanth-lingala/zip4j)** | Java | Create, extract, add to and remove from zips; AES-128/256 and ZipCrypto passwords; split archives (`.z01…`); `ProgressMonitor`; can run in a background thread; folders and recursion; compression level; Zip64; streams | The most widely used zip library on Android. Supports JDK 7 for older Android versions |
| **[Apache Commons Compress](https://commons.apache.org/proper/commons-compress/)** | Java | ZIP (with Zip64), TAR, 7z, AR, CPIO, GZIP, BZIP2, XZ, Zstd and more; random-access `ZipFile`; reads encrypted 7z | Large library. 7z/LZMA needs XZ for Java as well |
| **[Kompress](https://github.com/TheLuckyCoder/kompress)** | Kotlin | A Kotlin version of Commons Compress for zip/unzip | Android 4.1+ |
| **[SimpleStorage](https://github.com/anggrayudi/SimpleStorage)** | Kotlin | SAF/`DocumentFile` extension functions including compress and unzip, with progress and conflict callbacks, built on coroutines | Closest to wZip's SAF approach, but it is a full storage toolkit rather than a zip library |
| **[AndroidZip](https://github.com/buggysofts-com/AndroidZip)** | Java | Browses a zip from a `DocumentFile` source with a `ZipFile`-like API (list entries, read one entry) | Small project. Read-only |
| **[Kzip](https://github.com/jojo4gh/kzip)** | Kotlin Multiplatform | Read, write and modify zips; folders | Has no SAF integration of its own |
| **[Mzip-Android](https://github.com/yanshaohua1/Mzip-Android)** | Java/native | Zip and RAR extraction | Covers multiple formats |
| **Okio `FileSystem.openZip`** | Kotlin | Read-only zip filesystem with random access to entries | Part of Okio, which is already common in Android apps |

## 3. Gap analysis and status

The gaps found in the 1.2.0 review, ordered by value, and what happened to each. Items were selected on 2026-12-08; everything marked done is on `enhancements_2_0_0`.

| # | Priority | Item | Status | Notes |
|---|---|---|---|---|
| 1 | High | Recursive folders and entry paths | ✅ Done | Folders zipped recursively with relative paths; unzip recreates the tree |
| 2 | High | Fast, safe extraction | ✅ Done | Buffered copy, Zip Slip checks, MIME type from the extension |
| 3 | High | Reliable error reporting | ✅ Done | Every failure reaches `onError` |
| 4 | High | Progress reporting | ✅ Done | `onProgress` with `WZipProgress` |
| 5 | High | Cancellation | ✅ Done | `WZipTask.cancel()`, partial output deleted |
| 6 | High | Main-thread callbacks / coroutines | ✅ Done | Main thread by default; `zipAwait`, `unzipAwait`, `listAwait` |
| 7 | High | Lower `minSdk` | ✅ Done | 34 → 31 (Android 12) |
| 8 | Medium | Password protection / encryption | ⏸ Not selected | Large effort without a third-party library |
| 9 | Medium | Compression level and method | ✅ Done | STORED or DEFLATED, level 0–9 |
| 10 | Medium | Zip64 | ⏸ Not selected | Untested; listing falls back to a scan |
| 11 | Medium | List and inspect entries | ✅ Done | `list` / `listAwait` |
| 12 | Medium | Extract one entry or a selection | ✅ Done | `extractOnly`, `WZipEntryFilter` |
| 13 | Medium | Change an existing archive | ⏸ Not selected | |
| 14 | Medium | Conflict policy on extraction | ✅ Done | `OVERWRITE`, `SKIP`, `RENAME` |
| 15 | Medium | Keep metadata | ✅ Done | Timestamps, archive comment, charset |
| 16 | Medium | Stream, `File` and `Uri` input | ✅ Done | `WZipSource` / `WZipTarget` |
| 17 | Lower | Split or spanned archives | Open | |
| 18 | Lower | Other formats (7z, tar.gz, tar.xz, RAR) | ✖ Dropped | wZip stays zip-only; other formats add complexity and, for 7z and xz, third-party dependencies (decided 2026-12-08) |
| 19 | Lower | Integrity check / test mode | Open | Verify each entry's CRC without writing output |
| 20 | Lower | Java-friendly builder or options object | ✅ Done | `WZipOptions.Builder` |
| 21 | Lower | Tests, CI and published KDoc | ◐ Partly done | Unit and instrumented tests done; no CI and no generated API docs |

Items 9–16 were built with only the Android SDK and `java.*`, adding no dependencies. Listing reads the central directory with a small `java.nio` reader (`CentralDirectory.kt`) that works for files and seekable `content://` descriptors; other sources are scanned with `ZipInputStream`. Selective extraction is a single streaming pass that skips unselected entries.

## 4. Open items

**Features**
- Item 17: split or spanned archives.
- Item 19: integrity check / test mode.
- Item 21: CI to run the tests, and published API documentation (KDoc).
- Not selected: items 8 (encryption), 10 (Zip64) and 13 (changing an existing archive).

**Release**
- Merge `enhancements_2_0_0` into `master`, then create and push the `2.0.0` tag. The JitPack build has not been tested yet; it runs when the tag is pushed.

**Decisions**
- `kotlinx-coroutines-android` (JetBrains) is a third-party dependency, added in 2.0.0 for the suspend functions. Keep it, or remove or rewrite the `...Await` functions to follow the no-third-party rule strictly.

**Testing gaps**
- Folders picked through the system file picker (tree `content://` URIs).
- Extracting with `RENAME` into a document folder rather than a `File` folder.

**Cleanups**
- The library declares `appcompat` and `core-ktx` but doesn't use them.
- The sample app doesn't demonstrate options, listing or the new source and target types.

## Sources
- zip4j README: https://sources.debian.org/src/zip4j/2.11.5-1/README.md
- Commons Compress: https://commons.apache.org/compress, https://commons.apache.org/compress/limitations.html
- SimpleStorage: https://github.com/anggrayudi/SimpleStorage/releases
- AndroidZip: https://github.com/buggysofts-com/AndroidZip
- Kzip: https://github.com/jojo4gh/kzip
- Kompress: https://awesome.ecosyste.ms/projects/github.com%2Ftheluckycoder%2Fkompress
- Mzip-Android: https://github.com/yanshaohua1/Mzip-Android
