package app.flacora.android.engine

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import java.io.File

object MediaPublisher {
    private val AUDIO_EXTENSIONS = setOf("flac", "mp3", "m4a", "opus", "ogg", "wav")

    /**
     * Publishes downloaded audio files to Android's shared Music/Flacora MediaStore collection
     * (Android 10+ Scoped Storage friendly, no storage permission needed), triggers MediaScanner,
     * and mirrors into any user-selected SAF directory.
     */
    fun publishToAndroid(
        context: Context,
        savedPaths: List<String>,
        customTreeUri: String?,
    ) {
        if (savedPaths.isEmpty()) return
        MediaScannerConnection.scanFile(
            context,
            savedPaths.toTypedArray(),
            null,
            null,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            for (path in savedPaths) {
                val src = File(path)
                if (!src.isFile || src.extension.lowercase() !in AUDIO_EXTENSIONS) continue
                publishToMediaStore(context, src)
            }
        }

        if (!customTreeUri.isNullOrBlank()) {
            runCatching {
                val tree = DocumentFile.fromTreeUri(context, Uri.parse(customTreeUri)) ?: return
                for (path in savedPaths) {
                    val src = File(path)
                    if (!src.isFile) continue
                    val mime = mimeForExtension(src.extension)
                    tree.findFile(src.name)?.delete()
                    val doc = tree.createFile(mime, src.name) ?: continue
                    context.contentResolver.openOutputStream(doc.uri)?.use { out ->
                        src.inputStream().use { inp -> inp.copyTo(out) }
                    }
                }
            }
        }
    }

    private fun publishToMediaStore(context: Context, src: File) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val resolver = context.contentResolver
            val relPath = "${Environment.DIRECTORY_MUSIC}/Flacora"
            val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val selection = "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.RELATIVE_PATH} = ?"
            val args = arrayOf(src.name, "$relPath/")
            resolver.query(collection, arrayOf(MediaStore.Audio.Media._ID), selection, args, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    resolver.delete(Uri.withAppendedPath(collection, id.toString()), null, null)
                }
            }
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, src.name)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeForExtension(src.extension))
                put(MediaStore.Audio.Media.RELATIVE_PATH, relPath)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: return
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { inp -> inp.copyTo(out) }
                }
                val done = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
    }

    private fun mimeForExtension(ext: String): String = when (ext.lowercase()) {
        "flac" -> "audio/flac"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "opus" -> "audio/opus"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        "lrc", "txt" -> "text/plain"
        "json" -> "application/json"
        else -> "application/octet-stream"
    }
}
