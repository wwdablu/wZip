# Changelog

## 2.0.0

This is a major release: code compiled against 1.x must be rebuilt, and the callback threading has changed.

### Breaking changes
- `WZip.zip` and `WZip.unzip` now return a `WZipTask` instead of `Unit`. Existing calls still compile, but code compiled against 1.x without being rebuilt fails with `NoSuchMethodError`.
- Callbacks now arrive on the **main thread** by default. Pass `deliverOnMainThread = false` to get them on the worker thread as in 1.x. Don't block the main thread waiting for a callback.
- Unzip overwrites files that already exist in the destination folder by default. Use `WZipOptions.ConflictPolicy.SKIP` or `RENAME` to change this.
- Unzip reports `InvalidParameterException` through `onError` when the zip file doesn't exist.
- The public `BaseWorker` class has been removed.
- `minSdk` is 31 (Android 12).
- The library now depends on `kotlinx-coroutines-android` 1.7.3.

### New
- Folders are zipped recursively with their relative paths, and unzip recreates the folder tree (including empty folders).
- Unzip rejects entries with absolute or `..` paths (Zip Slip) and fails without writing outside the destination.
- `WZipTask.cancel()` stops an operation and deletes the partial output; `onCancelled` is called.
- Optional `onProgress` callback with `WZipProgress` (bytes, entries, current entry), at most every 100 ms.
- `WZip.zipAwait` / `WZip.unzipAwait` suspend functions; cancelling the coroutine cancels the operation.
- Extracted files get a MIME type from their extension.
- `WZipOptions` (builder): compression method (STORED or DEFLATED) and level 0–9, conflict policy (`OVERWRITE`, `SKIP`, `RENAME`), charset for entry names, archive comment, timestamp preservation, and an entry filter.
- `WZip.list` / `WZip.listAwait` read an archive's entries (name, sizes, CRC, time, comment, method) and comment without extracting.
- Selective extraction with `WZipOptions.Builder.extractOnly(names)` or a custom `WZipEntryFilter`.
- Timestamps are stored when zipping and applied when extracting to a `File` destination.
- `WZipSource` and `WZipTarget` accept `DocumentFile`, `File`, `Uri` and streams; new `zip`, `unzip`, `zipAwait` and `unzipAwait` overloads take them along with `WZipOptions`. Streams passed in are never closed.
- `WZipCallback.onZipComplete(worker, WZipTarget)` reports completion for every target, including streams.
- No new dependencies: everything is built on the Android SDK and `java.util.zip`.

### Fixed
- Unzip copied one byte at a time; it now uses a 256 KB buffer.
- Failures while opening streams crashed the worker thread instead of reaching `onError`.
- Zipping a folder failed instead of adding its contents.

## 1.2.0
- Updated to API 34 for Google Play Store compatibility.
