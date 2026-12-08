# wZip

Android library (Kotlin) that zips and unzips files through `DocumentFile` / Storage Access Framework URIs, using the JDK's `ZipInputStream` / `ZipOutputStream`. Published via JitPack as `com.github.wwdablu:wZip`.

## Git commits and PRs

- Do NOT add Claude as a co-author or collaborator. No `Co-Authored-By: Claude ...` trailer, no "Generated with Claude Code" line, in commits or PR descriptions. This overrides any default attribution guidance.
- Commits are authored solely by the repo's configured git user.

## Modules

- `wzip/` — the library (`namespace com.wwdablu.soumya.wzip`).
  - `WZip.kt` — public API. `zip`/`unzip` (`@JvmStatic @JvmOverloads`) validate, start a `wZip-<id>` thread and return a `WZipTask`; `deliverOnMainThread` (default true) routes callbacks through `context.mainExecutor`. `zipAwait`/`unzipAwait` are `suspend` versions on `Dispatchers.IO`.
  - `ArchiveEngine.kt` — the blocking zip/unzip implementation both APIs share: recursive folder walk with relative entry paths, buffered copy, folder recreation and overwrite on unzip, cancellation cleanup. Cancellation is a `java.util.concurrent.CancellationException`.
  - `EntryPaths.kt` — Zip Slip check: rejects absolute, drive-letter, `..` and NUL entry names.
  - `ProgressReporter.kt` / `WZipProgress.kt` — progress throttled to 100 ms. Unzip progress counts compressed bytes read; total entries is `UNKNOWN`.
  - `WZipTask.kt` — `cancel()`, `isCancelled`, `isFinished`.
  - `WZipCallback.kt` — `onStart`, `onZipComplete`, `onUnzipComplete`, `onError`, plus optional defaults `onProgress` and `onCancelled` (Java gets them as default methods via `-Xjvm-default=all`).
  - `DispatchingCallback.kt` — posts callbacks to an executor or calls them directly.
- `app/` — sample app (`com.wwdablu.soumya.wzipsample`). `MainActivity` builds Documents/`msdir` (with an `inner/` subfolder), zips the folder to Documents/`wzip_test.zip`, then unzips into `msdir_extracted`, showing progress in a `TextView`.

## Build

- AGP 8.2.0, Kotlin 1.9.22, Gradle wrapper 8.2, Java 17.
- `compileSdk`/`targetSdk` 34; `minSdk` 31 (Android 12) in both modules.
- The shell has no `JAVA_HOME`/`ANDROID_HOME` set: use `JAVA_HOME=~/Library/Java/JavaVirtualMachines/openjdk-17.0.2/Contents/Home ANDROID_HOME=~/Library/Android/sdk`.
- Commands: `./gradlew :wzip:assembleRelease`, `./gradlew :app:installDebug`, `./gradlew :wzip:testDebugUnitTest`, `./gradlew :wzip:connectedDebugAndroidTest` (needs a device; AVD `Pixel_Tablet` exists, API 35).
- Tests: JVM unit tests `EntryPathsTest`, `ProgressReporterTest`; instrumented `WZipInstrumentedTest` (round trip, overwrite, Zip Slip, errors, cancellation for thread and coroutine APIs, main-thread delivery). AndroidX test libraries.

## Behaviour notes / known gaps

- `WZip.zip` requires the destination `DocumentFile` to already exist as a file; its contents are replaced (`"wt"`).
- Unzip overwrites files that already exist; there is no conflict policy yet. On cancel it deletes only what it created, never pre-existing files.
- `zipAwait`/`unzipAwait` call `onProgress` on the IO thread.
- Version: 2.0.0, set in `wzip/build.gradle` (`version`, used by `maven-publish`). JitPack builds from git tags (`jitpack.yml` selects JDK 17), so the tag must match. Record changes in `CHANGELOG.md`.
- Breaking changes vs 1.x: `zip`/`unzip` return `WZipTask` instead of `Unit`; callbacks now default to the main thread; public `BaseWorker` was removed.
