package app.flacora.android.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

data class SidecarInfo(
    val exists: Boolean = false,
    val sidecars: List<Pair<String, String>> = emptyList(),
)

data class TrackSpecs(
    val path: String,
    val sizeBytes: Long,
    val sampleRate: Int? = null,
    val bitsPerSample: Int? = null,
    val channels: Int? = null,
    val durationSecs: Long? = null,
    val coverSummary: String? = null,
    val tags: List<Pair<String, String>> = emptyList(),
)

data class TaggedTrack(
    val file: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverPath: String? = null,
)

@Serializable
data class LibraryEntry(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val service: String = "",
    val extension: String = "",
    val quality: String = "",
    val url: String = "",
    val files: List<String> = emptyList(),
    val cover: String? = null,
    val date: Long = 0L,
) {
    fun flacFile(): String? = files.firstOrNull { File(it).extension.equals("flac", ignoreCase = true) }

    fun mainFile(): String? = files.firstOrNull { OutputSecurity.isAudioFile(it) } ?: files.firstOrNull()
}

object LibraryStore {
    const val LIMIT = 500
    private const val MAX_COVER_BYTES = 10L shl 20

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val INSPECT_TAGS = listOf(
        "TITLE" to "Title",
        "ARTIST" to "Artist",
        "ALBUMARTIST" to "Album Artist",
        "ALBUM" to "Album",
        "DATE" to "Date",
        "TRACKNUMBER" to "Track",
        "DISCNUMBER" to "Disc",
        "GENRE" to "Genre",
        "ISRC" to "ISRC",
    )

    fun inspectFiles(audioPaths: List<String>): Map<String, SidecarInfo> {
        val dirCache = mutableMapOf<File, List<Triple<String, String, File>>>()
        val results = mutableMapOf<String, SidecarInfo>()
        for (raw in audioPaths) {
            if (raw in results) continue
            val path = File(raw)
            val exists = path.isFile
            val sidecars = mutableListOf<Pair<String, String>>()
            val parent = path.parentFile
            val stem = path.nameWithoutExtension
            if (parent != null && stem.isNotEmpty()) {
                val entries = dirCache.getOrPut(parent) {
                    parent.listFiles()?.mapNotNull { child ->
                        if (!child.isFile) return@mapNotNull null
                        val label = sidecarLabel(child) ?: return@mapNotNull null
                        Triple(child.name.lowercase(), label, child)
                    } ?: emptyList()
                }
                val prefix = "${stem.lowercase()}."
                val seenLabels = mutableSetOf<String>()
                for ((lower, label, candidate) in entries) {
                    if (!lower.startsWith(prefix)) continue
                    val rest = lower.removePrefix(prefix)
                    val matchesExact = if (label == "Meta") {
                        rest == "json" || rest.indexOf('.').let { idx ->
                            idx > 0 && !rest.substring(0, idx).contains('.') && rest.substring(idx + 1) == "json"
                        }
                    } else {
                        !rest.contains('.')
                    }
                    if (!matchesExact) continue
                    if (seenLabels.add(label)) {
                        sidecars.add(label to candidate.absolutePath)
                    }
                }
                sidecars.sortBy { it.first }
            }
            results[raw] = SidecarInfo(exists = exists, sidecars = sidecars)
        }
        return results
    }

    private fun sidecarLabel(file: File): String? {
        return when (file.extension.lowercase()) {
            "lrc" -> "LRC"
            "ttml" -> "TTML"
            "srt" -> "SRT"
            "json" -> "Meta"
            else -> null
        }
    }

    fun readTrackSpecs(file: File): TrackSpecs? {
        if (!file.isFile) return null
        val sizeBytes = file.length()
        if (!file.extension.equals("flac", ignoreCase = true)) {
            return TrackSpecs(path = file.absolutePath, sizeBytes = sizeBytes)
        }
        val meta = FlacCodec.readMetadata(file)
            ?: return TrackSpecs(path = file.absolutePath, sizeBytes = sizeBytes)
        val pic = meta.frontPicture()
        val coverSummary = pic?.let {
            val kb = (it.data.size + 1023) / 1024
            val dims = if (it.width > 0 && it.height > 0) "${it.width}x${it.height}, " else ""
            "$dims${it.mimeType} ($kb KB)"
        }
        val tags = INSPECT_TAGS.mapNotNull { (key, label) ->
            val values = meta.getVorbis(key).map { it.trim() }.filter { it.isNotEmpty() }
            if (values.isEmpty()) null else label to values.joinToString(", ")
        }
        return TrackSpecs(
            path = file.absolutePath,
            sizeBytes = sizeBytes,
            sampleRate = meta.streamInfo?.sampleRate,
            bitsPerSample = meta.streamInfo?.bitsPerSample,
            channels = meta.streamInfo?.channels,
            durationSecs = meta.streamInfo?.durationSecs,
            coverSummary = coverSummary,
            tags = tags,
        )
    }

    fun load(paths: AppPaths): List<LibraryEntry> {
        val file = paths.historyFile()
        if (!file.isFile) return emptyList()
        return try {
            json.decodeFromString<List<LibraryEntry>>(file.readText())
        } catch (_: Exception) {
            ExtensionPackageStore.backupCorrupt(file)
            emptyList()
        }
    }

    fun save(paths: AppPaths, entries: List<LibraryEntry>): Result<Unit> {
        return ExtensionPackageStore.withLock(paths) {
            paths.root.mkdirs()
            val kept = entries.take(LIMIT)
            val payload = json.encodeToString(kept).toByteArray(Charsets.UTF_8)
            ExtensionPackageStore.writeAtomic(paths.historyFile(), payload)
        }
    }

    fun buildExportPayload(entries: List<LibraryEntry>, isCsv: Boolean): ByteArray {
        return if (isCsv) {
            buildString {
                append("title,artist,album,service,extension,quality,url,file,date\n")
                for (entry in entries) {
                    val fields = listOf(
                        entry.title,
                        entry.artist,
                        entry.album,
                        entry.service,
                        entry.extension,
                        entry.quality,
                        entry.url,
                        entry.mainFile().orEmpty(),
                    )
                    for (field in fields) {
                        writeCsvField(this, field)
                        append(',')
                    }
                    append(entry.date)
                    append('\n')
                }
            }.toByteArray(Charsets.UTF_8)
        } else {
            json.encodeToString(entries).toByteArray(Charsets.UTF_8)
        }
    }

    fun exportEntries(path: File, entries: List<LibraryEntry>): Result<Int> {
        val isCsv = path.extension.equals("csv", ignoreCase = true)
        val payload = buildExportPayload(entries, isCsv)
        return ExtensionPackageStore.writeAtomic(path, payload).map { entries.size }
    }

    private fun writeCsvField(out: StringBuilder, field: String) {
        val needsQuotes = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuotes) {
            out.append(field)
            return
        }
        out.append('"')
        for (ch in field) {
            if (ch == '"') out.append("\"\"") else out.append(ch)
        }
        out.append('"')
    }

    fun coverFromUrl(paths: AppPaths, client: OkHttpClient, url: String): String? {
        val bytes = fetchImage(client, url, MAX_COVER_BYTES) ?: return null
        return cacheCover(paths, bytes)?.absolutePath
    }

    fun fetchImage(client: OkHttpClient, url: String, limit: Long): ByteArray? {
        val uri = TrackLinks.validHttpsUrl(url) ?: return null
        return try {
            val req = Request.Builder().url(uri.toString()).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                val bytes = body.byteStream().use { stream ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = stream.read(chunk)
                        if (n <= 0) break
                        total += n
                        if (total > limit) return null
                        buffer.write(chunk, 0, n)
                    }
                    buffer.toByteArray()
                }
                if (isImage(bytes)) bytes else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun coverFromFlac(paths: AppPaths, file: File): String? {
        val meta = FlacCodec.readMetadata(file) ?: return null
        val pic = meta.frontPicture() ?: return null
        return cacheCover(paths, pic.data)?.absolutePath
    }

    fun readTaggedTrack(paths: AppPaths, filePath: String): Result<TaggedTrack> {
        val file = File(filePath)
        val meta = FlacCodec.readMetadata(file)
            ?: return Result.failure(IllegalStateException("Could not read the updated FLAC"))
        fun field(key: String) = meta.getVorbis(key).firstOrNull { it.isNotBlank() }.orEmpty()
        val coverPath = meta.frontPicture()?.let { cacheCover(paths, it.data)?.absolutePath }
        return Result.success(
            TaggedTrack(
                file = filePath,
                title = field("TITLE"),
                artist = field("ARTIST"),
                album = field("ALBUM"),
                coverPath = coverPath,
            ),
        )
    }

    fun readCover(paths: AppPaths, path: String): ByteArray? {
        return try {
            val coversDir = paths.coversDir().canonicalFile
            val candidate = File(path).canonicalFile
            if (!candidate.path.startsWith(coversDir.path + File.separator)) return null
            if (!candidate.isFile || candidate.length() > MAX_COVER_BYTES) return null
            val bytes = candidate.readBytes()
            if (isImage(bytes)) bytes else null
        } catch (_: Exception) {
            null
        }
    }

    fun pruneUnusedCovers(paths: AppPaths, keep: List<String>) {
        val coversDir = paths.coversDir()
        if (!coversDir.isDirectory) return
        val kept = keep.mapNotNull { runCatching { File(it).canonicalFile }.getOrNull() }.toSet()
        coversDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val canon = runCatching { file.canonicalFile }.getOrNull()
                if (canon != null && canon !in kept) {
                    file.delete()
                }
            }
        }
    }

    fun cacheCover(paths: AppPaths, bytes: ByteArray): File? {
        if (!isImage(bytes) || bytes.size > MAX_COVER_BYTES) return null
        val ext = when {
            isPng(bytes) -> "png"
            isWebp(bytes) -> "webp"
            else -> "jpg"
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }.take(32)
        val dir = paths.coversDir()
        dir.mkdirs()
        val target = File(dir, "$hash.$ext")
        if (!target.isFile) {
            ExtensionPackageStore.writeAtomic(target, bytes)
        }
        return if (target.isFile) target else null
    }

    fun isWebp(bytes: ByteArray): Boolean {
        return bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
    }

    fun isPng(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()
    }

    fun isJpeg(bytes: ByteArray): Boolean {
        return bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
    }

    fun isImage(bytes: ByteArray): Boolean = isJpeg(bytes) || isPng(bytes) || isWebp(bytes)
}
