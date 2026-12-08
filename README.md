[![](https://jitpack.io/v/wwdablu/wZip.svg)](https://jitpack.io/#wwdablu/wZip)  

# wZip
An android library the provides zip and unzip functionality. This uses the default implementation of ZipInputStream and ZipOutputStream to read and generate the zip files.  

## Gradle  
~~~  
maven { url 'https://jitpack.io' }

dependencies {
    implementation 'com.github.wwdablu:wZip:2.0.0'
}
~~~  

## Usage  
wZip library provides only 2 methods:  
* zip  
* unzip   

The process to generate a zip archive is to provide the list of files and the destination where the zip is to be generated.  
~~~  
zip(this@MainActivity, // Context
    dfList,            // List of DocumentFile pointing to the individual files
    it,                // DocumentFile pointing to the zip file to be created
    "Zipper",          // Name of the zip process
    this@MainActivity) // Callback implementation
~~~  

The process to unzip the contents and extract them to a folder is:  
~~~  
unzip(this@MainActivity, // Context
      zipFile,           // DocumentFile pointing to the zip file
      it,                // DocumentFile pointing to the directory to be extracted into
      "Unzipper",        // Name of the zip process
      this@MainActivity) // Callback implementation
~~~  

Folders in the list are zipped recursively and keep their paths; unzip recreates the folder tree. Entries with unsafe paths (absolute or containing `..`) make unzip fail instead of writing outside the destination. Files that already exist in the destination are overwritten.

Both methods return a `WZipTask`. Call `cancel()` on it to stop the operation; the partial output is deleted.
~~~
val task = zip(context, dfList, it, "Zipper", callback)
task.cancel()
~~~

wZip provides these callbacks. They arrive on the main thread unless you pass `deliverOnMainThread = false`.
~~~  
fun onStart(worker: String, mode: Mode)
fun onZipComplete(worker: String, zipFile: DocumentFile)
fun onUnzipComplete(worker: String, extractedFolder: DocumentFile)
fun onError(worker: String, e: Exception, mode: Mode)
fun onProgress(worker: String, mode: Mode, progress: WZipProgress) // optional, at most every 100 ms
fun onCancelled(worker: String, mode: Mode)                         // optional
~~~

### Coroutines
~~~
val zipFile = WZip.zipAwait(context, dfList, destination) { progress -> /* IO thread */ }
val folder = WZip.unzipAwait(context, zipFile, destinationFolder)
~~~
Cancelling the coroutine cancels the operation and deletes the partial output. Errors are thrown as exceptions.

Requires Android 12 (API 31) or later.

### Sources, targets and options
`WZipSource` and `WZipTarget` wrap a `DocumentFile`, `File`, `Uri` or stream. `WZipOptions` controls compression, conflicts, timestamps, charset and which entries to extract.
~~~
val options = WZipOptions.Builder()
    .compressionLevel(9)                                   // or compressionMethod(STORED)
    .archiveComment("Nightly backup")
    .build()
zip(context, listOf(WZipSource.of(folderFile)), WZipTarget.of(zipFile), "Zipper", callback, options)

val extractOptions = WZipOptions.Builder()
    .conflictPolicy(WZipOptions.ConflictPolicy.RENAME)     // OVERWRITE (default), SKIP or RENAME
    .extractOnly(listOf("docs/", "readme.txt"))            // or entryFilter { it.size < 10_000_000 }
    .build()
unzip(context, WZipSource.of(zipUri), WZipTarget.of(treeUri), "Unzipper", callback, extractOptions)
~~~
Stored timestamps are applied when extracting to a `File` (the Storage Access Framework can't set them). Streams you pass in are never closed. To be told when a zip written to an `OutputStream` finishes, override `onZipComplete(worker, target: WZipTarget)`.

### Listing an archive
~~~
val archive = WZip.listAwait(context, WZipSource.of(zipUri))   // or WZip.list(...) on a background thread
archive.comment
archive.entries.forEach { println("${it.name} ${it.size} ${it.lastModified}") }
~~~
Files and file-backed documents are listed from the central directory. Streams are scanned from start to end instead, and comments aren't available then.

## Migrating from 1.x
Version 2.0.0 has breaking changes; see [CHANGELOG.md](CHANGELOG.md). In short:
- Callbacks now arrive on the main thread. Pass `deliverOnMainThread = false` for the 1.x behaviour.
- `zip` / `unzip` return a `WZipTask`; rebuild any code compiled against 1.x.
- `minSdk` is now 31.
  
## Note
It uses DocumentFile for access to the files and creating the ZIP file.