package app.flacora.android.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException

@Serializable
enum class FilenamePattern(val label: String) {
    @SerialName("extension-default") EXTENSION_DEFAULT("Keep Original"),
    @SerialName("artist-title") ARTIST_TITLE("Artist - Title"),
    @SerialName("title-artist") TITLE_ARTIST("Title - Artist"),
    @SerialName("title") TITLE("Title Only");

    companion object {
        val ALL = entries
    }
}

@Serializable
enum class FolderOrganization(val label: String) {
    @SerialName("single") SINGLE("Single Folder"),
    @SerialName("artist") ARTIST("By Artist"),
    @SerialName("artist-album") ARTIST_ALBUM("Artist / Album");

    companion object {
        val ALL = entries
    }
}

@Serializable
data class OutputLayout(
    val filename: FilenamePattern = FilenamePattern.EXTENSION_DEFAULT,
    val folders: FolderOrganization = FolderOrganization.SINGLE,
) {
    fun staging(outputDir: File): File? {
        if (this == OutputLayout()) return null
        val abs = outputDir.absoluteFile
        abs.mkdirs()
        return java.nio.file.Files.createTempDirectory(abs.toPath(), ".flacora-").toFile()
    }

    fun place(
        staging: File,
        outputDir: File,
        files: List<String>,
        names: TrackNames,
    ): Result<List<String>> {
        return try {
            val paths = publish(staging, outputDir, files, names)
            staging.deleteRecursively()
            Result.success(paths.map { it.absolutePath })
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException(
                    "Could not organize the download: ${e.message}. Files kept in ${staging.absolutePath}",
                    e,
                ),
            )
        }
    }

    private fun publish(
        staging: File,
        outputDir: File,
        files: List<String>,
        names: TrackNames,
    ): List<File> {
        val stagingCanon = staging.canonicalFile
        val sources = mutableListOf<File>()
        for (file in files) {
            val path = File(file)
            val source = (if (path.isAbsolute) path else File(stagingCanon, file)).canonicalFile
            if (!source.path.startsWith(stagingCanon.path + File.separator) || !source.isFile) {
                throw IOException("The extension reported a file outside its download folder")
            }
            if (!OutputSecurity.isSafeOpenFile(source)) {
                throw IOException("The extension reported an unsupported file type")
            }
            if (source !in sources) {
                sources.add(source)
            }
        }
        val main = sources.firstOrNull { it.extension.equals("flac", ignoreCase = true) }
            ?: sources.firstOrNull { OutputSecurity.isAudioFile(it.name) }
            ?: throw IOException("The extension did not report a saved audio file")

        val originalStem = main.nameWithoutExtension.ifEmpty { "Track" }
        val isFlac = main.extension.equals("flac", ignoreCase = true)
        val specs = if (isFlac) FlacCodec.readTagMap(main) else emptyMap()
        fun tag(key: String): String? = specs[key]?.firstOrNull { it.isNotBlank() }

        val artist = tag("ARTIST") ?: names.artist?.takeIf { it.isNotBlank() } ?: "Unknown Artist"
        val albumArtist = tag("ALBUMARTIST") ?: artist
        val title = tag("TITLE") ?: names.title?.takeIf { it.isNotBlank() } ?: originalStem
        val album = tag("ALBUM") ?: names.album?.takeIf { it.isNotBlank() } ?: "Unknown Album"

        val stem = when (filename) {
            FilenamePattern.EXTENSION_DEFAULT -> originalStem
            FilenamePattern.ARTIST_TITLE -> "$artist - $title"
            FilenamePattern.TITLE_ARTIST -> "$title - $artist"
            FilenamePattern.TITLE -> title
        }

        val (folderCap, fileCap) = when (folders) {
            FolderOrganization.SINGLE -> 160 to 160
            FolderOrganization.ARTIST -> 110 to 140
            FolderOrganization.ARTIST_ALBUM -> 70 to 100
        }

        outputDir.mkdirs()
        val base = outputDir.canonicalFile
        var directory = base
        if (folders != FolderOrganization.SINGLE) {
            val folderArtist = if (folders == FolderOrganization.ARTIST_ALBUM) albumArtist else artist
            directory = subfolder(directory, componentCapped(folderArtist, "Unknown Artist", folderCap), base)
        }
        if (folders == FolderOrganization.ARTIST_ALBUM) {
            directory = subfolder(directory, componentCapped(album, "Unknown Album", folderCap), base)
        }

        val mainStem = main.nameWithoutExtension
        fun sameTrack(path: File): Boolean {
            if (path.parentFile != main.parentFile) return false
            if (path.nameWithoutExtension == mainStem) return true
            return sidecarSuffixForStem(path.name, mainStem) != null
        }

        val bundle = sources.filter(::sameTrack)
        val cleanStem = componentCapped(stem, "Track", fileCap)
        for (attempt in 0 until 8) {
            val bundleStem = availableStem(directory, cleanStem, bundle, mainStem, reserveLookupFiles = true)
            val published = mutableListOf<File>()
            try {
                for (source in sources) {
                    val path = if (sameTrack(source)) {
                        targetPath(directory, bundleStem, source, mainStem)
                    } else {
                        val otherStem = availableStem(
                            directory,
                            componentCapped(source.nameWithoutExtension, "File", fileCap),
                            listOf(source),
                            mainStem = null,
                            reserveLookupFiles = false,
                        )
                        targetPath(directory, otherStem, source, null)
                    }
                    copyNoClobber(source, path)
                    published.add(path)
                }
                return published
            } catch (e: java.nio.file.FileAlreadyExistsException) {
                published.forEach { it.delete() }
                if (attempt == 7) throw e
            } catch (e: Exception) {
                published.forEach { it.delete() }
                throw e
            }
        }
        throw IOException("No free filename for the download")
    }

    private fun subfolder(parent: File, name: String, base: File): File {
        val folder = File(parent, name)
        if (folder.exists()) {
            val canon = folder.canonicalFile
            if (canon.isDirectory && canon.path.startsWith(base.path + File.separator)) {
                return canon
            }
            throw IOException("Unsafe output folder ${folder.path}")
        }
        if (!folder.mkdir()) {
            if (folder.isDirectory && folder.canonicalFile.path.startsWith(base.path + File.separator)) {
                return folder.canonicalFile
            }
            throw IOException("Could not create folder ${folder.path}")
        }
        return folder.canonicalFile
    }

    private fun copyNoClobber(source: File, target: File) {
        val parent = target.parentFile ?: throw IOException("Invalid target folder")
        parent.mkdirs()
        val temp = kotlin.io.path.createTempFile(parent.toPath(), ".flacora-", ".tmp").toFile()
        try {
            source.inputStream().use { input ->
                temp.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            java.nio.file.Files.move(
                temp.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            if (target.exists()) throw java.nio.file.FileAlreadyExistsException(target.path)
            java.nio.file.Files.move(temp.toPath(), target.toPath())
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    companion object {
        fun preview(outputPath: String, layout: OutputLayout): String {
            val file = when (layout.filename) {
                FilenamePattern.EXTENSION_DEFAULT, FilenamePattern.ARTIST_TITLE -> "HUNTR_X - Golden.flac"
                FilenamePattern.TITLE_ARTIST -> "Golden - HUNTR_X.flac"
                FilenamePattern.TITLE -> "Golden.flac"
            }
            val separator = if (outputPath.endsWith("/") || outputPath.endsWith("\\")) "" else "/"
            return when (layout.folders) {
                FolderOrganization.SINGLE -> "$outputPath$separator$file"
                FolderOrganization.ARTIST -> "$outputPath${separator}HUNTR_X/$file"
                FolderOrganization.ARTIST_ALBUM -> "$outputPath${separator}HUNTR_X/KPop Demon Hunters/$file"
            }
        }

        fun component(input: String, fallback: String): String = componentCapped(input, fallback, 160)

        fun componentCapped(input: String, fallback: String, maxBytes: Int): String {
            val replaced = buildString(input.length) {
                for (c in input) {
                    if (c.isISOControl() || c in charArrayOf('<', '>', ':', '"', '/', '\\', '|', '?', '*')) {
                        append('_')
                    } else {
                        append(c)
                    }
                }
            }
            var truncated = replaced.take(maxBytes)
            while (truncated.toByteArray(Charsets.UTF_8).size > maxBytes && truncated.isNotEmpty()) {
                truncated = truncated.dropLast(1)
            }
            val trimmed = truncated.trim { it.isWhitespace() || it == '.' }
            if (trimmed.isEmpty()) return fallback
            val first = trimmed.substringBefore('.').trimEnd().uppercase()
            val isDevice = first in setOf("CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$") ||
                listOf("COM", "LPT").any { prefix ->
                    first.startsWith(prefix) && first.removePrefix(prefix) in setOf(
                        "1", "2", "3", "4", "5", "6", "7", "8", "9", "¹", "²", "³",
                    )
                }
            return if (isDevice) "_$trimmed" else trimmed
        }

        fun sidecarSuffixForStem(name: String, stem: String): String? {
            if (!name.startsWith("$stem.")) return null
            val rest = name.removePrefix("$stem.")
            val dot = rest.indexOf('.')
            if (dot <= 0) return null
            val mid = rest.substring(0, dot)
            val ext = rest.substring(dot + 1)
            return if (!mid.contains('.') && ext.equals("json", ignoreCase = true)) rest else null
        }

        private fun targetPath(directory: File, stem: String, source: File, mainStem: String?): File {
            if (mainStem != null) {
                val multiExt = sidecarSuffixForStem(source.name, mainStem)
                if (multiExt != null) return File(directory, "$stem.$multiExt")
            }
            val ext = source.extension
            val cleanExt = if (ext.isEmpty()) "" else ".${componentCapped(ext, "file", 32)}"
            return File(directory, "$stem$cleanExt")
        }

        private val LOOKUP_RESERVE_SUFFIXES = listOf(
            "lrc", "ttml", "txt",
            "musicbrainz.json", "spotify.json", "tidal.json", "deezer.json", "qobuz.json", "amazon.json",
        )

        private fun availableStem(
            directory: File,
            stem: String,
            files: List<File>,
            mainStem: String?,
            reserveLookupFiles: Boolean,
        ): String {
            fun unused(path: File): Boolean = !java.nio.file.Files.exists(path.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
            for (number in 1..1000) {
                val candidate = if (number == 1) stem else "$stem ($number)"
                val filesFree = files.all { unused(targetPath(directory, candidate, it, mainStem)) }
                val reserveFree = !reserveLookupFiles || LOOKUP_RESERVE_SUFFIXES.all { suffix ->
                    unused(File(directory, "$candidate.$suffix"))
                }
                if (filesFree && reserveFree) return candidate
            }
            throw IOException("No free filename for the download")
        }
    }
}

data class TrackNames(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
)

object OutputSecurity {
    private val ALLOWED_OPEN_EXTENSIONS = setOf(
        "flac", "m4a", "mp3", "ogg", "wav", "opus", "aac", "alac", "aiff",
        "lrc", "ttml", "srt", "vtt", "txt", "json",
        "jpg", "jpeg", "png", "webp",
        "cue", "log", "pdf",
    )

    private val AUDIO_EXTENSIONS = setOf("flac", "m4a", "mp3", "ogg", "wav", "opus")

    fun isSafeOpenFile(file: File): Boolean {
        val ext = file.extension.lowercase()
        return ext.isNotEmpty() && ext in ALLOWED_OPEN_EXTENSIONS
    }

    fun isAudioFile(path: String): Boolean {
        val ext = File(path).extension.lowercase()
        return ext in AUDIO_EXTENSIONS
    }
}
