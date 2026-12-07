package app.flacora.android.engine

import app.flacora.android.core.ExtensionPackageStore
import app.flacora.android.core.FlacCodec
import app.flacora.android.core.ProtocolEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.net.URLEncoder

object LyricsEngines {
    private data class FlacQueryInfo(
        val file: File,
        val title: String,
        val artist: String,
        val album: String,
        val durationSecs: Long?,
    )

    private fun readQueryInfo(request: JobRunRequest): Result<FlacQueryInfo> {
        val file = request.lookupFile
            ?: return Result.failure(IllegalArgumentException("No FLAC file provided for lyrics lookup"))
        if (!file.isFile) {
            return Result.failure(IllegalArgumentException("FLAC file not found"))
        }
        val meta = FlacCodec.readMetadata(file)
        val title = meta?.getVorbis("TITLE")?.firstOrNull { it.isNotBlank() }
            ?: file.nameWithoutExtension.substringAfter(" - ", file.nameWithoutExtension)
        val artist = meta?.getVorbis("ARTIST")?.firstOrNull { it.isNotBlank() }
            ?: file.nameWithoutExtension.substringBefore(" - ", "")
        val album = meta?.getVorbis("ALBUM")?.firstOrNull { it.isNotBlank() }.orEmpty()
        return Result.success(
            FlacQueryInfo(
                file = file,
                title = title.trim(),
                artist = artist.trim(),
                album = album.trim(),
                durationSecs = meta?.streamInfo?.durationSecs,
            ),
        )
    }

    private fun saveSidecar(
        flacFile: File,
        extension: String,
        content: String,
        callbacks: JobCallbacks,
    ): Result<Unit> {
        val parent = flacFile.parentFile ?: File(".")
        val target = File(parent, "${flacFile.nameWithoutExtension}.$extension")
        return ExtensionPackageStore.writeAtomic(target, content.toByteArray(Charsets.UTF_8)).map {
            callbacks.onLog("Saved ${target.absolutePath}")
            callbacks.onEvent(ProtocolEvent.Saved(target.absolutePath))
        }
    }

    suspend fun runLrclib(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))
        val info = readQueryInfo(request).getOrElse {
            callbacks.onLog("Error: ${it.message}")
            return@withContext Result.failure(it)
        }
        val syncedOnly = request.optionValues["lyrics-format"] == "synced-only"
        callbacks.onEvent(ProtocolEvent.Stage("Searching LRCLIB"))

        val params = buildList {
            add("track_name=${enc(info.title)}")
            if (info.artist.isNotEmpty()) add("artist_name=${enc(info.artist)}")
            if (info.album.isNotEmpty()) add("album_name=${enc(info.album)}")
            if (info.durationSecs != null && info.durationSecs > 0) add("duration=${info.durationSecs}")
        }.joinToString("&")

        val exactUrl = "https://lrclib.net/api/get?$params"
        callbacks.onLog("LRCLIB: GET $exactUrl")
        val exactResp = runCatching { runtime.httpClient.newCall(Request.Builder().url(exactUrl).build()).execute() }.getOrNull()
        var obj: JsonObject? = exactResp?.use { resp ->
            if (resp.isSuccessful) {
                runCatching { runtime.json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject }.getOrNull()
            } else {
                null
            }
        }

        if (obj == null && !request.cancellation.isCancelled()) {
            val q = listOf(info.artist, info.title).filter { it.isNotEmpty() }.joinToString(" ")
            val searchUrl = "https://lrclib.net/api/search?q=${enc(q)}"
            callbacks.onLog("LRCLIB: GET $searchUrl")
            val searchResp = runCatching { runtime.httpClient.newCall(Request.Builder().url(searchUrl).build()).execute() }.getOrNull()
            obj = searchResp?.use { resp ->
                if (!resp.isSuccessful) return@use null
                val arr = runCatching { runtime.json.parseToJsonElement(resp.body?.string().orEmpty()).jsonArray }.getOrNull()
                arr?.firstOrNull { item ->
                    val synced = item.jsonObject["syncedLyrics"]?.jsonPrimitive?.contentOrNull
                    !syncedOnly || !synced.isNullOrBlank()
                }?.jsonObject ?: arr?.firstOrNull()?.jsonObject
            }
        }

        if (obj == null) {
            val msg = "No lyrics found on LRCLIB for ${info.title}"
            callbacks.onLog("Error: $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val synced = obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val plain = obj["plainLyrics"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val text = if (syncedOnly) synced else (synced ?: plain)
        if (text == null) {
            val msg = if (syncedOnly) "No synced lyrics available on LRCLIB" else "No lyrics available on LRCLIB"
            callbacks.onLog("Error: $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }
        saveSidecar(info.file, "lrc", text, callbacks)
    }

    suspend fun runBetterLyrics(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))
        val info = readQueryInfo(request).getOrElse {
            callbacks.onLog("Error: ${it.message}")
            return@withContext Result.failure(it)
        }
        callbacks.onEvent(ProtocolEvent.Stage("Fetching Better Lyrics"))
        val url = buildString {
            append("https://api.betterlyrics.org/getLyrics?s=${enc(info.title)}&a=${enc(info.artist)}")
            if (info.album.isNotEmpty()) append("&al=${enc(info.album)}")
            if (info.durationSecs != null && info.durationSecs > 0) append("&d=${info.durationSecs}")
        }
        callbacks.onLog("BetterLyrics: GET $url")
        try {
            runtime.httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val msg = "Better Lyrics returned HTTP ${resp.code}"
                    callbacks.onLog("Error: $msg")
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                val body = resp.body?.string().orEmpty()
                if (body.trimStart().startsWith("<")) {
                    return@withContext saveSidecar(info.file, "ttml", body, callbacks)
                }
                val root = runtime.json.parseToJsonElement(body).jsonObject
                val ttml = root["ttml"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                if (ttml != null) {
                    return@withContext saveSidecar(info.file, "ttml", ttml, callbacks)
                }
                val lrc = root["lrc"]?.jsonPrimitive?.contentOrNull
                    ?: root["lyrics"]?.jsonPrimitive?.contentOrNull
                if (!lrc.isNullOrBlank()) {
                    return@withContext saveSidecar(info.file, "lrc", lrc, callbacks)
                }
                val msg = "No lyrics found on Better Lyrics"
                callbacks.onLog("Error: $msg")
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            val msg = "Better Lyrics request failed: ${e.message}"
            callbacks.onLog("Error: $msg")
            Result.failure(IllegalStateException(msg))
        }
    }

    suspend fun runLyricsPlus(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))
        val info = readQueryInfo(request).getOrElse {
            callbacks.onLog("Error: ${it.message}")
            return@withContext Result.failure(it)
        }
        val syncedOnly = request.optionValues["lyrics-format"] == "synced-only"
        callbacks.onEvent(ProtocolEvent.Stage("Fetching LyricsPlus"))
        val url = buildString {
            append("https://lyricsplus.binimum.org/v2/lyrics/get?title=${enc(info.title)}&artist=${enc(info.artist)}")
            if (info.album.isNotEmpty()) append("&album=${enc(info.album)}")
            if (info.durationSecs != null && info.durationSecs > 0) append("&duration=${info.durationSecs}")
        }
        callbacks.onLog("LyricsPlus: GET $url")
        try {
            runtime.httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val msg = "LyricsPlus returned HTTP ${resp.code}"
                    callbacks.onLog("Error: $msg")
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                val body = resp.body?.string().orEmpty()
                val root = runtime.json.parseToJsonElement(body).jsonObject
                val lines = root["lyrics"] as? JsonArray
                if (lines != null && lines.isNotEmpty()) {
                    val lrc = buildString {
                        for (item in lines) {
                            val obj = item.jsonObject
                            val text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            val timeMs = obj["time"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                            if (timeMs != null) {
                                val mins = timeMs / 60000
                                val secs = (timeMs % 60000) / 1000
                                val cs = (timeMs % 1000) / 10
                                append("[%02d:%02d.%02d]%s\n".format(mins, secs, cs, text))
                            } else if (!syncedOnly && text.isNotBlank()) {
                                append("$text\n")
                            }
                        }
                    }.trim()
                    if (lrc.isNotEmpty()) {
                        return@withContext saveSidecar(info.file, "lrc", lrc, callbacks)
                    }
                }
                val msg = "No matching lyrics on LyricsPlus"
                callbacks.onLog("Error: $msg")
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            val msg = "LyricsPlus request failed: ${e.message}"
            callbacks.onLog("Error: $msg")
            Result.failure(IllegalStateException(msg))
        }
    }

    suspend fun runLrcRed(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))
        val info = readQueryInfo(request).getOrElse {
            callbacks.onLog("Error: ${it.message}")
            return@withContext Result.failure(it)
        }
        callbacks.onEvent(ProtocolEvent.Stage("Searching lrc.red"))
        val q = listOf(info.title, info.artist).filter { it.isNotEmpty() }.joinToString(" ")
        val url = "https://lrc.red/search.json?q=${enc(q)}"
        callbacks.onLog("lrc.red: GET $url")
        try {
            runtime.httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val msg = "lrc.red returned HTTP ${resp.code}"
                    callbacks.onLog("Error: $msg")
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                val body = resp.body?.string().orEmpty()
                val arr = runtime.json.parseToJsonElement(body).jsonArray
                val first = arr.firstOrNull()?.jsonObject
                val lrc = first?.get("lrc")?.jsonPrimitive?.contentOrNull
                    ?: first?.get("lyrics")?.jsonPrimitive?.contentOrNull
                if (!lrc.isNullOrBlank()) {
                    return@withContext saveSidecar(info.file, "lrc", lrc, callbacks)
                }
                val msg = "No lyrics found on lrc.red"
                callbacks.onLog("Error: $msg")
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            val msg = "lrc.red request failed: ${e.message}"
            callbacks.onLog("Error: $msg")
            Result.failure(IllegalStateException(msg))
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
