[![](https://jitpack.io/v/wwdablu/wZip.svg)](https://jitpack.io/#wwdablu/wZip)

# wZip

An Android library to create, extract and list **zip** archives. It works with the Storage Access Framework (`DocumentFile` and `content://` URIs) as well as plain `File`s and streams, and it is built only on the Android SDK and `java.util.zip`.

## Features

- Zip files and whole folders; entries keep their relative paths.
- Extract an archive and recreate its folder tree, or extract only selected entries.
- List an archive's entries and comment without extracting it.
- Read from and write to `DocumentFile`, `File`, `Uri` or streams.
- STORED or DEFLATED compression, with a level from 0 to 9.
- Choose what happens when an extracted file already exists: overwrite, skip or rename.
- Keep file timestamps and an archive comment, and choose the charset for entry names.
- Progress updates and cancellation.
- Callbacks on the main thread, or Kotlin `suspend` functions.
- Protection against "Zip Slip": entries with `..` or absolute paths are rejected.

Requires **Android 10 (API 29)** or later. wZip supports the zip format only.

## Installation

Add JitPack to your repositories:

```groovy
repositories {
    maven { url 'https://jitpack.io' }
}
```

Then add the dependency:

```groovy
dependencies {
    implementation 'com.github.wwdablu:wZip:2.0.0'
}
```

## Quick start

### Zip

```kotlin
val task = WZip.zip(
    context,
    listOf(WZipSource.of(photosFolder)),    // files and folders to zip
    WZipTarget.of(zipFile),                 // where the archive is written
    "backup",                               // identifier passed back in every callback
    callback
)
```

### Unzip

```kotlin
WZip.unzip(
    context,
    WZipSource.of(zipUri),                  // the archive
    WZipTarget.of(destinationTreeUri),      // folder to extract into
    "restore",
    callback
)
```

### Callbacks

```kotlin
val callback = object : WZipCallback {
    override fun onStart(worker: String, mode: WZipCallback.Mode) {}

    override fun onZipComplete(worker: String, zipFile: DocumentFile) {}

    override fun onUnzipComplete(worker: String, extractedFolder: DocumentFile) {}

    override fun onError(worker: String, e: Exception, mode: WZipCallback.Mode) {}

    // Optional
    override fun onProgress(worker: String, mode: WZipCallback.Mode, progress: WZipProgress) {
        progressBar.progress = (progress.fraction * 100).toInt()
    }

    // Optional
    override fun onCancelled(worker: String, mode: WZipCallback.Mode) {}
}
```

- Callbacks arrive on the **main thread**. Pass `deliverOnMainThread = false` to receive them on the worker thread instead.
- Each operation ends with exactly one of `onZipComplete` / `onUnzipComplete`, `onError` or `onCancelled`.
- Invalid input (for example a missing destination folder) is reported through `onError` with an `InvalidParameterException`.
- `onProgress` is called at most every 100 ms. For unzip it counts the bytes read from the archive.

### Cancel

`zip` and `unzip` return a `WZipTask`:

```kotlin
task.cancel()
```

The operation stops, and the partial archive, or the files and folders extraction created, are deleted. Files that existed before are never removed.

### Coroutines

```kotlin
lifecycleScope.launch {
    WZip.zipAwait(context, listOf(WZipSource.of(photosFolder)), WZipTarget.of(zipFile)) { progress ->
        // called on the IO thread
    }
    val folder = WZip.unzipAwait(context, WZipSource.of(zipFile), WZipTarget.of(outputFolder))
}
```

The suspend functions run on `Dispatchers.IO` and throw on errors. Cancelling the coroutine cancels the operation and deletes the partial output.

### Java

```java
WZipOptions options = new WZipOptions.Builder()
        .compressionLevel(9)
        .build();

WZipTask task = WZip.zip(context,
        Collections.singletonList(WZipSource.of(folder)),
        WZipTarget.of(zipFile),
        "backup",
        callback,
        options);
```

Java callbacks implement `WZipCallback`; `onProgress` and `onCancelled` are optional default methods.

## Sources and targets

`WZipSource` is something wZip reads; `WZipTarget` is something it writes.

| Factory | Zip: what to compress | Zip: archive written | Unzip/list: archive read | Unzip: folder written |
|---|---|---|---|---|
| `of(DocumentFile)` | ✅ file or folder | ✅ must already exist | ✅ | ✅ must already exist |
| `of(File)` | ✅ file or folder | ✅ created or replaced | ✅ | ✅ created if missing |
| `of(Uri)` | ✅ `content://` document or tree, `file://` | ✅ `content://` document, `file://` | ✅ | ✅ `content://` tree, `file://` |
| `WZipSource.of(InputStream, name)` | ✅ one entry, read once | — | ✅ read once | — |
| `WZipSource.of(name) { openStream() }` | ✅ one entry, can be read again | — | ✅ | — |
| `WZipTarget.of(OutputStream)` | — | ✅ | — | — |

wZip never closes a stream you pass in. A zip written to an `OutputStream` has no `DocumentFile`, so override `onZipComplete(worker: String, target: WZipTarget)` to be told when it finishes.

The original 1.x functions that take `DocumentFile`s directly are still available:

```kotlin
WZip.zip(context, listOfDocumentFiles, zipDocumentFile, "Zipper", callback)
WZip.unzip(context, zipDocumentFile, folderDocumentFile, "Unzipper", callback)
```

## Options

Pass a `WZipOptions` as the argument after the callback (or to the suspend functions):

```kotlin
val options = WZipOptions.Builder()
    .compressionMethod(WZipOptions.CompressionMethod.DEFLATED)
    .compressionLevel(9)
    .archiveComment("Nightly backup")
    .build()

WZip.zip(context, sources, target, "backup", callback, options)
```

| Option | Applies to | Default | Description |
|---|---|---|---|
| `compressionMethod` | zip | `DEFLATED` | `STORED` saves entries uncompressed. It reads each source twice, so single-use streams aren't allowed with it |
| `compressionLevel` | zip | `6` | DEFLATE level, `0` (fastest) to `9` (smallest) |
| `archiveComment` | zip | none | Comment stored in the archive |
| `conflictPolicy` | unzip | `OVERWRITE` | `OVERWRITE` replaces existing files, `SKIP` keeps them, `RENAME` extracts as `name (1).ext` |
| `extractOnly(names)` | unzip | everything | Extract only these entries. A name ending in `/` selects a whole folder |
| `entryFilter { }` | unzip | everything | Extract only the entries the filter accepts |
| `preserveTimestamps` | zip, unzip | `true` | Store file times when zipping, and restore them when extracting to a `File` destination |
| `charset` | zip, unzip, list | UTF-8 | Charset for entry names and comments that aren't marked as UTF-8, for archives made by older tools |

For example, extract only the `docs` folder and keep any existing files:

```kotlin
val options = WZipOptions.Builder()
    .extractOnly(listOf("docs/"))
    .conflictPolicy(WZipOptions.ConflictPolicy.SKIP)
    .build()

WZip.unzip(context, WZipSource.of(zipUri), WZipTarget.of(folderUri), "docs", callback, options)
```

## Listing an archive

```kotlin
val archive = WZip.listAwait(context, WZipSource.of(zipUri))

println(archive.comment)
archive.entries.forEach { entry ->
    println("${entry.name}  ${entry.size} bytes  modified ${Date(entry.lastModified)}")
}
```

`WZip.list(...)` is the blocking version for Java or a background thread. Each `WZipEntry` has the name, folder flag, uncompressed and compressed size, CRC, last-modified time, comment and compression method.

Files and file-backed documents are read through the archive's central directory, so listing is fast even for large archives. Streams, and providers that can't give random access, are read from start to end instead, and comments aren't available then.

## Things to know

- **Security:** an entry whose path is absolute or contains `..` makes extraction fail with a `ZipException` before anything is written outside the destination.
- **Timestamps** can only be restored to `File` or `file://` destinations, because the Storage Access Framework has no way to set them.
- **Times** in zip files have 2-second precision.
- **Large archives:** Zip64 archives (over 4 GB or 65,535 entries) haven't been tested.

## Migrating from 1.x

Version 2.0.0 has breaking changes; see [CHANGELOG.md](CHANGELOG.md) for the full list. In short:

- Callbacks now arrive on the main thread. Pass `deliverOnMainThread = false` for the 1.x behaviour.
- `zip` and `unzip` return a `WZipTask`. Existing calls compile unchanged, but code compiled against 1.x must be rebuilt.
- Unzip overwrites existing files by default.
- The public `BaseWorker` class was removed.
- `minSdk` is now 29, and the library depends on `kotlinx-coroutines-android`.

## Sample app

The `app` module has one button per feature, with a progress bar, a **Cancel** button and a log:

1. **Zip, then unzip (callbacks):** `WZip.zip` / `WZip.unzip` with `File` sources and targets, compression level 9, an archive comment and `ConflictPolicy.OVERWRITE`.
2. **List the archive:** `listAwait` prints each entry's sizes and time, and the archive comment.
3. **Extract only `inner/` (coroutines):** `unzipAwait` with `extractOnly` and `ConflictPolicy.RENAME`. Run it twice to see `name (1).ext`.
4. **Zip streams in memory:** a reusable stream opener and a single-use `InputStream` zipped into a `ByteArrayOutputStream`, then listed from memory.
5. **Unzip into a picked folder:** the system folder picker returns a `content://` tree `Uri`, which is used as the `WZipTarget`.

Files are written to Documents/`wZipSample`. On Android 10, where scoped storage blocks the public Documents folder, the app uses its own `Android/data/<package>/files/Documents` folder instead.

## Building and testing

```bash
./gradlew :wzip:assembleRelease
./gradlew :wzip:testDebugUnitTest
./gradlew :wzip:connectedDebugAndroidTest   # needs a device or emulator
```

The build needs JDK 17.

## License

wZip is released under the [MIT License](LICENSE).
