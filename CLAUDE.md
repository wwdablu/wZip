# wZip

Android library (Kotlin) that creates, extracts and lists zip archives from `DocumentFile`s, `File`s, `Uri`s (Storage Access Framework) and streams, built on `java.util.zip` and `java.nio`. Version 2.0.0, published via JitPack as `com.github.wwdablu:wZip`. Feature status and open items: `docs/FEATURES.md`.

## Git commits and PRs

- Do NOT add Claude as a co-author or collaborator. No `Co-Authored-By: Claude ...` trailer, no "Generated with Claude Code" line, in commits or PR descriptions. This overrides any default attribution guidance.
- Commits are authored solely by the repo's configured git user.

## Modules

- `wzip/` — the library (`namespace com.wwdablu.soumya.wzip`).
  - `WZip.kt` — public API. `zip`/`unzip` (`@JvmStatic @JvmOverloads`) validate on the caller's thread, start a `wZip-<id>` thread and return a `WZipTask`; `deliverOnMainThread` (default true) routes callbacks through `context.mainExecutor`. Each has a `DocumentFile` overload (the 1.x signature) and a `WZipSource`/`WZipTarget` + `WZipOptions` overload. `list` is blocking. `zipAwait`/`unzipAwait`/`listAwait` are `suspend` versions on `Dispatchers.IO`.
  - `ArchiveEngine.kt` — the blocking zip/unzip/list implementation both APIs share: STORED (CRC pre-pass) or DEFLATED, buffered copy, folder recreation with `FolderIndex` applying the `ConflictPolicy`, entry filter, timestamps (folders stamped last), cancellation cleanup of only what it created. Cancellation is a `java.util.concurrent.CancellationException`. `list` uses `CentralDirectory` when random access is possible, else scans with `ZipInputStream`.
  - `EntryPaths.kt` — Zip Slip check: rejects absolute, drive-letter, `..` and NUL entry names.
  - `ProgressReporter.kt` / `WZipProgress.kt` — progress throttled to 100 ms. Unzip progress counts compressed bytes read; total entries is `UNKNOWN`.
  - `WZipTask.kt` — `cancel()`, `isCancelled`, `isFinished`.
  - `WZipCallback.kt` — `onStart`, `onZipComplete`, `onUnzipComplete`, `onError`, plus optional defaults `onProgress` and `onCancelled` (Java gets them as default methods via `-Xjvm-default=all`).
  - `DispatchingCallback.kt` — posts callbacks to an executor or calls them directly.
  - `WZipOptions.kt` — builder: compression method/level, `ConflictPolicy`, charset, archive comment, `preserveTimestamps`, `WZipEntryFilter` / `extractOnly`.
  - `WZipSource.kt` — public `WZipSource` / `WZipTarget` (sealed, internal subclasses for DocumentFile, File, Uri, stream). Caller streams are wrapped so wZip never closes them.
  - `Resolver.kt` — validation (`prepareZip`, `prepareUnzip`, throws `InvalidParameterException`) and turning sources/targets into streams and documents.
  - `CentralDirectory.kt` — `java.nio` reader of the zip central directory over a `FileChannel` (files and seekable `content://` descriptors). Zip64 → `Zip64Exception`, and `list` falls back to scanning.
  - `WZipEntry.kt` — `WZipEntry`, `WZipArchive` (result of `list`/`listAwait`).
  - `Streams.kt` — non-closing and counting stream wrappers, `UniqueNames` for `RENAME`.
- `app/` — sample app (`com.wwdablu.soumya.wzipsample`). `MainActivity` has five demo buttons plus Cancel, a progress bar and a log: (1) callback `zip` then `unzip` with `File` sources/targets and options, (2) `listAwait`, (3) `unzipAwait` with `extractOnly` + `RENAME`, (4) stream sources and an `OutputStream` target in memory, (5) unzip into a folder from `OpenDocumentTree` (`content://` tree `Uri`). Coroutines run in a `MainScope` cancelled in `onDestroy`. Files go to Documents/`wZipSample`; on API 29 it uses `getExternalFilesDir(DIRECTORY_DOCUMENTS)` instead, because scoped storage blocks public Documents there.

## Build

- AGP 8.2.0, Kotlin 1.9.22, Gradle wrapper 8.2, Java 17.
- `compileSdk`/`targetSdk` 34; `minSdk` 29 (Android 10) in both modules. Library code may only use APIs up to 29 (lint `NewApi` checks this); it currently needs at most API 28.
- The shell has no `JAVA_HOME`/`ANDROID_HOME` set: use `JAVA_HOME=~/Library/Java/JavaVirtualMachines/openjdk-17.0.2/Contents/Home ANDROID_HOME=~/Library/Android/sdk`.
- Commands: `./gradlew :wzip:assembleRelease`, `./gradlew :app:installDebug`, `./gradlew :wzip:testDebugUnitTest`, `./gradlew :wzip:connectedDebugAndroidTest` (needs a device; AVDs `Pixel_Tablet` (API 35) and `wZip_API_29` (Android 10) exist).
- Tests (19 unit, 29 instrumented, all passing on the API 29 and API 35 emulators as of 2026-12-09). JVM: `EntryPathsTest`, `ProgressReporterTest`, `UniqueNamesTest`, `WZipOptionsTest`, `CentralDirectoryTest` (compares against `java.util.zip.ZipFile`). Instrumented: `WZipInstrumentedTest` (round trip, overwrite, Zip Slip, errors, cancellation for thread and coroutine APIs, main-thread delivery) and `WZipOptionsInstrumentedTest` (compression, listing incl. a MediaStore `content://` Uri, selective extraction, conflict policies, timestamps, charset, streams, `file://` Uris, callback targets). AndroidX test libraries.

## Constraints

- Zip format only. Support for 7z, tar.gz, tar.xz and other formats was dropped on purpose (2026-12-08); don't propose it again.
- No third-party libraries for new features: use only the Android SDK and `java.*` (the user's decision, 2026-12-08). Existing deps: AndroidX appcompat/core/documentfile and `kotlinx-coroutines-android`.

## Behaviour notes / known gaps

- `WZip.zip` requires the destination `DocumentFile` to already exist as a file; its contents are replaced (`"wt"`).
- Unzip overwrites existing files by default (`ConflictPolicy.OVERWRITE`); `SKIP` and `RENAME` are options. On cancel it deletes only what it created, never pre-existing files.
- Timestamps can only be restored to `file://` destinations (SAF can't set them). Listing a stream or a non-seekable provider can't return comments.
- wZip never closes streams passed in by the caller.
- `zipAwait`/`unzipAwait` call `onProgress` on the IO thread.
- Version: 2.0.0, set in `wzip/build.gradle` (`version`, used by `maven-publish`). JitPack builds from git tags (`jitpack.yml` selects JDK 17), so the tag must match. Record changes in `CHANGELOG.md`.
- Breaking changes vs 1.x: `zip`/`unzip` return `WZipTask` instead of `Unit`; callbacks now default to the main thread; public `BaseWorker` was removed.
