# wZip — Feature Inventory and Gap Analysis

_Prepared 2026-12-08 against `master` @ 97f2a4d._

## 1. Features currently in wZip

| Area | What exists today | Where |
|---|---|---|
| Public API | `WZip.zip(...)` and `WZip.unzip(...)`, Kotlin companion methods marked `@JvmStatic` so they can be called from Java | `WZip.kt` |
| Storage access | Input and output are `DocumentFile`s, read and written through `ContentResolver`, so they work with Storage Access Framework URIs (scoped storage) | all workers |
| Zip creation | Takes a list of files and writes each one as a top-level entry named after `DocumentFile.name`, using DEFLATE (the `ZipOutputStream` default) with a 256 KiB buffer | `WZipWorker.kt` |
| Extraction | Reads entries with `ZipInputStream` and creates a file for each one in the target folder | `WUnzipWorker.kt` |
| Threading | Each call starts its own `Thread` and does not block the caller | `BaseWorker.kt`, `WZip.kt` |
| Callbacks | `onStart`, `onZipComplete`, `onUnzipComplete`, `onError`, each with a worker id and a `Mode` (ZIP/UNZIP) | `WZipCallback.kt` |
| Input validation | Zip: the file list is not empty and the destination exists as a file. Unzip: the destination is an existing, non-virtual directory. Invalid input is reported through `onError(InvalidParameterException)` | `WZip.kt` |
| Distribution | Published on JitPack as `com.github.wwdablu:wZip` | README |
| Sample app | Demo that zips and then unzips files | `app/` |

### Limitations of the current features
- Folders are not added recursively, and zip entries have no paths: the archive is always flat.
- On unzip, entry paths are not turned into subfolders, folder entries are not handled, and every file is created as `text/plain`.
- Unzip copies one byte at a time with `zis.read()`, which is very slow for large archives.
- An error while opening a stream happens outside the `try`, so the thread crashes instead of calling `onError`.
- Callbacks run on the worker thread, so the caller has to switch to the main thread itself.
- There is no way to cancel an operation or track its progress.
- `minSdk 31` means the library runs only on Android 12 and later (it was 34 when this analysis started).
- There are no real tests.

## 2. Comparable open-source libraries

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

## 3. Features wZip lacks (ordered by likely value)

### High priority: correctness and basics
1. **Recursive folders and entry paths.** Every library above can zip a folder tree and restore it on extraction. wZip flattens everything.
2. **Fast, safe extraction.** Use buffered copies instead of byte-by-byte reads. Sanitise entry names to guard against Zip Slip (`../` paths). Infer the MIME type from the file extension.
3. **Reliable error reporting.** Every failure, including stream opening, should reach `onError`.
4. **Progress reporting** with bytes and entries done out of the total (zip4j `ProgressMonitor`, SimpleStorage callbacks).
5. **Cancellation** of a running job (zip4j, SimpleStorage).
6. **Callbacks on the main thread, or coroutine/`suspend` and `Flow` APIs** (SimpleStorage uses coroutines). The raw-`Thread` model is out of date.
7. **Lower `minSdk`.** Competitors support API 16–21. The current API 34 minimum excludes most devices.

### Medium priority: zip feature parity
8. **Password protection and encryption** (AES-256 / ZipCrypto), the main reason teams choose zip4j.
9. **Choice of compression level and method** (STORE vs DEFLATE, levels 0–9).
10. **Zip64** for archives over 4 GB or with more than 65,535 entries. `java.util.zip` supports this partly, but it hasn't been tested in wZip.
11. **Listing and inspecting entries** without extracting them: names, sizes, CRCs and timestamps (AndroidZip, Okio, zip4j).
12. **Extracting a single entry or a selected set.**
13. **Changing an existing archive:** adding, removing or renaming entries (zip4j, Kzip).
14. **Conflict policy on extraction** (overwrite, skip or rename). SimpleStorage offers this.
15. **Keeping metadata:** timestamps, comments, and UTF-8 names via an explicit charset option.
16. **Stream and `File`/`Uri` input,** not only `DocumentFile`.

### Lower priority: wider scope
17. **Split or spanned archives** (zip4j).
18. **Other formats:** RAR (extract only, Mzip). For 7z, `.tar.gz` and `.tar.xz` see the wishlist in section 4.
19. **Integrity checking and test mode** (CRC verification without writing output).
20. **Java-friendly builder or options object** in place of positional parameters.
21. **Unit and instrumented tests, CI, and published KDoc.**

### Selected for implementation (decided and implemented 2026-12-08)

| # | Item | Status | Scope |
|---|---|---|---|
| 1 | Folders and entry paths | ✅ Done | Walk `DocumentFile` trees when zipping and store relative paths (`dir/sub/file.txt`). On unzip, create the subfolders and handle folder entries |
| 2 | Fast, safe extraction | ✅ Done | Copy through a buffer; reject entries that are absolute or contain `..`; get the MIME type from `MimeTypeMap` |
| 3 | Reliable error reporting | ✅ Done | Open every stream inside the `try`, so any failure reaches `onError` |
| 4 | Progress reporting | ✅ Done | New progress callback with bytes and entries done out of the total |
| 5 | Cancellation | ✅ Done | `zip`/`unzip` return a handle with `cancel()`. The worker checks for it between buffers, deletes partial output and reports the cancellation |
| 6 | Main-thread callbacks / coroutines | ✅ Done | Deliver callbacks on the main thread by default (with an option to choose), and add `suspend` versions of the APIs |
| 7 | Lower `minSdk` | ✅ Done | Lowered from 34 to 31 (Android 12) in `wzip` and `app` |

### Medium priority selected for implementation (decided and implemented 2026-12-08)

| # | Item | Status | Scope |
|---|---|---|---|
| 8 | Password protection / encryption | ⏸ Not selected | — |
| 9 | Compression level and method | ✅ Done | Options object with STORE or DEFLATE and a level from 0 to 9 (default DEFLATE, level 6) |
| 10 | Zip64 | ⏸ Not selected | — |
| 11 | List and inspect entries | ✅ Done | Return each entry's name, folder flag, compressed and uncompressed size, CRC, timestamp and comment, without extracting |
| 12 | Extract one entry or a selection | ✅ Done | Extract only the entries chosen by name or filter, keeping their paths |
| 13 | Change an existing archive | ⏸ Not selected | — |
| 14 | Conflict policy on extraction | ✅ Done | `OVERWRITE` (current behaviour, default), `SKIP` or `RENAME` when the extracted file already exists |
| 15 | Keep metadata | ✅ Done | Write and read timestamps and the archive comment; choose the charset for entry names (default UTF-8) |
| 16 | Stream, `File` and `Uri` input | ✅ Done | Accept `InputStream`/`OutputStream`, `File` and `Uri` as well as `DocumentFile` |

Implemented with only the Android SDK and `java.*` (no new dependencies). Items 9, 14 and 15 share `WZipOptions`, whose builder also covers lower-priority item 20. Item 11 reads the central directory with a small `java.nio` reader (`CentralDirectory.kt`), which works for files and for seekable `content://` descriptors; other sources are scanned with `ZipInputStream`. Item 12 extracts in one streaming pass, skipping unselected entries. Item 15's timestamps can only be applied to `File`/`file://` destinations, because the Storage Access Framework can't set them.

## 4. Wishlist: more archive formats

wZip should create and extract the most widely used formats beyond `.zip`:

| Format | Create | Extract | How it could be built | Notes |
|---|---|---|---|---|
| **.7z** | ✅ wanted | ✅ wanted | Commons Compress `SevenZOutputFile` / `SevenZFile` | LZMA/LZMA2 needs `org.tukaani:xz` as well. These classes need a `SeekableByteChannel`, so a SAF `Uri` has to be opened as a `ParcelFileDescriptor` and wrapped in a `FileChannel` (it can't be a plain stream). Commons Compress reads encrypted 7z but can only write unencrypted 7z |
| **.tar.gz** (`.tgz`) | ✅ wanted | ✅ wanted | `TarArchiveOutputStream` over `GzipCompressorOutputStream`, or the JDK's `java.util.zip.GZIPOutputStream` | Stream-based, so it fits `ContentResolver` streams directly. Keeps folder trees and file modes |
| **.tar.xz** (`.txz`) | ✅ wanted | ✅ wanted | `TarArchiveOutputStream` over `XZCompressorOutputStream` | Needs `org.tukaani:xz`. Compresses better than gzip but is slower and uses more memory, so expose a preset setting (0–9) |

**What this means for the API**
- Add an `ArchiveFormat` enum (`ZIP`, `SEVEN_Z`, `TAR_GZ`, `TAR_XZ`) to the zip options, and detect the format on extraction from the file extension or its magic bytes.
- Rename the callbacks so they aren't zip-specific (for example `onArchiveComplete` / `onExtractComplete`), or add parallel ones and keep the old names for compatibility.
- Recursive folder support (gap item 1) is a prerequisite, because tar archives are mostly used for folder trees.
- Apply the same path sanitising (Zip Slip) to tar and 7z entries.
- Dependency cost: `commons-compress` plus `xz` adds roughly 1 MB before shrinking. Consider a separate optional artifact (for example `wzip-formats`) so apps that only need zip stay small.

## 5. Suggested roadmap
1. Fix the correctness issues (items 1–3) and lower `minSdk`.
2. Add an options object plus progress, cancellation and coroutine APIs (items 4–6, 9, 14, 20).
3. Add listing, single-entry extraction and Zip64 testing (items 10–12).
4. Add encryption (item 8), either by building it in or by wrapping zip4j behind wZip's SAF-friendly API.
5. Add `.tar.gz` and `.tar.xz` first, because they are stream-based and simple, then `.7z` (section 4).

## Sources
- zip4j README: https://sources.debian.org/src/zip4j/2.11.5-1/README.md
- Commons Compress: https://commons.apache.org/compress, https://commons.apache.org/compress/limitations.html
- SimpleStorage: https://github.com/anggrayudi/SimpleStorage/releases
- AndroidZip: https://github.com/buggysofts-com/AndroidZip
- Kzip: https://github.com/jojo4gh/kzip
- Kompress: https://awesome.ecosyste.ms/projects/github.com%2Ftheluckycoder%2Fkompress
- Mzip-Android: https://github.com/yanshaohua1/Mzip-Android
