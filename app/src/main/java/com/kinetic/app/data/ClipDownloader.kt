package com.kinetic.app.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kinetic.app.model.LayerType
import com.kinetic.app.ui.ImportMediaEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

class ClipJob(val id: String, name: String) {
    var name by mutableStateOf(name)
    var progress by mutableFloatStateOf(-1f)
    var status by mutableStateOf("Downloading")
    var active by mutableStateOf(true)
    var failed by mutableStateOf(false)
}

class ClipDownloader(private val context: Context, private val scope: CoroutineScope) {
    val jobs = mutableStateListOf<ClipJob>()
    var completed by mutableIntStateOf(0)
        private set
    var importer: (suspend (ImportMediaEntry, Float, Float) -> Unit)? = null
    private val importLock = Mutex()
    private val partials = ConcurrentHashMap<String, Partial>()
    private class Partial(val job: ClipJob, val file: File, val stream: FileOutputStream, val mime: String)
    private val videoTypes = mapOf("mp4" to "video/mp4", "m4v" to "video/mp4", "mov" to "video/quicktime", "webm" to "video/webm", "mkv" to "video/x-matroska")
    private val audioTypes = mapOf("mp3" to "audio/mpeg", "m4a" to "audio/mp4", "wav" to "audio/wav", "ogg" to "audio/ogg", "flac" to "audio/flac", "aac" to "audio/aac")
    private val imageTypes = mapOf("png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp", "gif" to "image/gif")

    private fun tempFile(): File = File(File(context.cacheDir, "clip-downloads").apply { mkdirs() }, UUID.randomUUID().toString())

    private fun clean(name: String): String =
        name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^\\p{L}\\p{N}._ ()\\[\\]-]"), "_").takeLast(120).ifBlank { "clip" }

    private fun newJob(name: String): ClipJob {
        val job = ClipJob(UUID.randomUUID().toString(), clean(name))
        jobs.add(0, job)
        return job
    }

    fun clearFinished() { jobs.removeAll { !it.active } }

    private fun fail(job: ClipJob, message: String) {
        job.status = message
        job.failed = true
        job.active = false
    }

    fun fetch(url: String, name: String, mime: String, userAgent: String, referer: String?) {
        val job = newJob(name)
        scope.launch {
            val file = tempFile()
            try {
                val type = withContext(Dispatchers.IO) {
                    if (url.startsWith("data:")) {
                        file.writeBytes(Base64.decode(url.substringAfter(','), Base64.DEFAULT))
                        url.substringAfter("data:").substringBefore(';')
                    } else {
                        var target = url
                        var connection: HttpURLConnection
                        var hops = 0
                        while (true) {
                            connection = URL(target).openConnection() as HttpURLConnection
                            connection.instanceFollowRedirects = false
                            connection.connectTimeout = 20000
                            connection.readTimeout = 60000
                            connection.setRequestProperty("User-Agent", userAgent)
                            referer?.let { connection.setRequestProperty("Referer", it) }
                            CookieManager.getInstance().getCookie(target)?.let { connection.setRequestProperty("Cookie", it) }
                            if (connection.responseCode !in 300..399 || hops++ > 6) break
                            val next = connection.getHeaderField("Location") ?: break
                            target = URL(URL(target), next).toString()
                            connection.disconnect()
                        }
                        try {
                            if (connection.responseCode !in 200..299) error("Server error " + connection.responseCode)
                            val total = connection.contentLengthLong
                            connection.inputStream.use { input ->
                                file.outputStream().use { output ->
                                    val buffer = ByteArray(65536)
                                    var done = 0L
                                    var shown = -1L
                                    while (true) {
                                        ensureActive()
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        output.write(buffer, 0, count)
                                        done += count
                                        if (total > 0 && done * 100 / total != shown) {
                                            shown = done * 100 / total
                                            job.progress = shown / 100f
                                        }
                                    }
                                }
                            }
                            connection.contentType?.substringBefore(';') ?: mime
                        } finally { connection.disconnect() }
                    }
                }
                finish(job, file, type)
            } catch (cancel: CancellationException) {
                file.delete()
                throw cancel
            } catch (error: Exception) {
                file.delete()
                fail(job, error.message ?: "Download failed")
            }
        }
    }

    fun beginBlob(name: String, mime: String): String {
        val job = newJob(name)
        val file = tempFile()
        partials[job.id] = Partial(job, file, FileOutputStream(file), mime)
        return job.id
    }

    fun appendBlob(id: String, data: String, progress: Float) {
        val partial = partials[id] ?: return
        runCatching {
            partial.stream.write(Base64.decode(data, Base64.DEFAULT))
            partial.job.progress = progress.coerceIn(0f, 1f)
        }.onFailure { abortBlob(id) }
    }

    fun endBlob(id: String) {
        val partial = partials.remove(id) ?: return
        runCatching { partial.stream.close() }
        scope.launch { finish(partial.job, partial.file, partial.mime) }
    }

    fun abortBlob(id: String) {
        val partial = partials.remove(id) ?: return
        runCatching { partial.stream.close() }
        partial.file.delete()
        scope.launch { fail(partial.job, "Download failed") }
    }

    fun abortAllBlobs() { partials.keys.toList().forEach { abortBlob(it) } }

    private fun extensionFor(file: File, name: String, mime: String): String {
        val known = videoTypes.keys + audioTypes.keys + imageTypes.keys + "zip"
        val fromName = name.substringAfterLast('.', "").lowercase()
        if (fromName in known) return fromName
        val head = ByteArray(12)
        val read = file.inputStream().use { it.read(head) }
        if (read >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return "zip"
        if (read >= 8 && String(head, 4, 4) == "ftyp") return "mp4"
        return (videoTypes.entries + audioTypes.entries + imageTypes.entries).firstOrNull { it.value == mime }?.key.orEmpty()
    }

    private suspend fun finish(job: ClipJob, file: File, mime: String) {
        try {
            job.status = "Saving"
            job.progress = -1f
            ClipPrefs.load(context)
            var zipped = false
            var skipped = 0
            var badSize = -1L
            val saved = withContext(Dispatchers.IO) {
                val extension = extensionFor(file, job.name, mime)
                if (extension == "zip") {
                    zipped = true
                    val unpacked = unzip(file)
                    skipped = unpacked.skipped
                    badSize = unpacked.firstBadSize
                    unpacked.clips
                }
                else {
                    if (extension.isEmpty()) error("Not a media file")
                    val base = if (job.name.lowercase().endsWith(".$extension")) job.name else job.name + "." + extension
                    listOf(save(file, base, extension))
                }
            }
            if (saved.isEmpty()) error(if (skipped > 0) "$skipped unreadable (${badSize / 1024} KB)" else "No media in this zip")
            completed++
            if (zipped && !ClipPrefs.addZips) {
                job.status = "${saved.size} clips saved to library"
            } else {
                var added = 0
                importLock.withLock {
                    val add = importer ?: error("Editor closed")
                    saved.forEachIndexed { index, entry ->
                        job.status = "Adding ${index + 1}/${saved.size}"
                        job.progress = index.toFloat() / saved.size
                        try {
                            add(entry, 0f, entry.duration)
                            added++
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            job.failed = true
                        }
                    }
                }
                if (added == 0) error("Import failed")
                job.status = if (added < saved.size) "$added of ${saved.size} added" else if (added == 1) "Added to timeline" else "$added clips added"
            }
            if (skipped > 0) {
                job.status = job.status + ", $skipped skipped"
                job.failed = true
            }
            job.progress = 1f
            job.active = false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            fail(job, error.message ?: "Import failed")
        } finally { file.delete() }
    }

    private class Unpacked(val clips: List<ImportMediaEntry>, val skipped: Int, val firstBadSize: Long)

    private fun unzip(zip: File): Unpacked {
        val found = mutableListOf<ImportMediaEntry>()
        var skipped = 0
        var firstBadSize = -1L
        val archive = runCatching { ZipFile(zip) }.getOrElse { error("Zip is incomplete, download again") }
        archive.use { opened ->
            for (entry in opened.entries()) {
                val name = clean(entry.name)
                val extension = name.substringAfterLast('.', "").lowercase()
                if (entry.isDirectory || entry.name.startsWith("__MACOSX") || name.startsWith("._") || extension !in videoTypes.keys + audioTypes.keys + imageTypes.keys) continue
                val part = tempFile()
                try {
                    opened.getInputStream(entry).use { input -> part.outputStream().use { input.copyTo(it) } }
                    found.add(save(part, name, extension))
                } catch (error: Exception) {
                    if (skipped == 0) firstBadSize = part.length()
                    skipped++
                } finally { part.delete() }
            }
        }
        return Unpacked(found, skipped, firstBadSize)
    }

    private fun save(source: File, name: String, extension: String): ImportMediaEntry {
        val type = when (extension) {
            in videoTypes -> LayerType.VIDEO
            in audioTypes -> LayerType.AUDIO
            else -> LayerType.IMAGE
        }
        val mime = videoTypes[extension] ?: audioTypes[extension] ?: imageTypes.getValue(extension)
        var duration = 5f
        var width = 0
        var height = 0
        if (type != LayerType.IMAGE) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(source.absolutePath)
                fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull() ?: 0L
                duration = (number(MediaMetadataRetriever.METADATA_KEY_DURATION) / 1000f).coerceAtLeast(0.1f)
                width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
                height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            } finally { retriever.release() }
        }
        val uri: Uri = if (Build.VERSION.SDK_INT >= 29) {
            val collection = when (type) {
                LayerType.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                LayerType.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val folder = when (type) {
                LayerType.VIDEO -> Environment.DIRECTORY_MOVIES
                LayerType.AUDIO -> Environment.DIRECTORY_MUSIC
                else -> Environment.DIRECTORY_PICTURES
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Kinetic")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val target = resolver.insert(collection, values) ?: error("Could not save clip")
            try {
                resolver.openOutputStream(target)?.use { output -> source.inputStream().use { it.copyTo(output) } } ?: error("Could not save clip")
                resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (error: Exception) {
                resolver.delete(target, null, null)
                throw error
            }
            target
        } else {
            val folder = File(context.getExternalFilesDir(null) ?: context.filesDir, "clips").apply { mkdirs() }
            var target = File(folder, name)
            if (target.exists()) target = File(folder, UUID.randomUUID().toString().take(8) + "-" + name)
            source.copyTo(target)
            Uri.fromFile(target)
        }
        return ImportMediaEntry(uri, name, type, duration, width, height, "Kinetic")
    }
}
