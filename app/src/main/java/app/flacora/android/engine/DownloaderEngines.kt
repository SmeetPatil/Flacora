package app.flacora.android.engine

import android.util.Base64
import app.flacora.android.core.FlacCodec
import app.flacora.android.core.LibraryStore
import app.flacora.android.core.OutputLayout
import app.flacora.android.core.ProtocolEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder

object DownloaderEngines {
    private val FLAC_MAGIC = byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte())

    suspend fun runTidalDownloader(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))

        val trackId = extractNumericId(request.url)
        if (trackId == null) {
            val msg = "Could not extract track ID from ${request.url}"
            callbacks.onLog("Error: $msg")
            return@withContext Result.failure(IllegalArgumentException(msg))
        }

        val qualityChoice = request.optionValues["quality"] ?: "lossless"
        val allowFallback = request.optionValues["fallback"] == "cd"
        val requestedQuality = if (qualityChoice == "hires") "HI_RES_LOSSLESS" else "LOSSLESS"

        callbacks.onEvent(ProtocolEvent.Stage("Fetching track info"))
        val bases = if (request.extension.manifest.id == "monochrome") {
            listOf("https://tracks.monochrome.st", "https://api.monochrome.tf", "https://hifi.odskyler.com")
        } else {
            listOf("https://hifi.odskyler.com", "https://tidal.odskyler.com", "https://tracks.monochrome.st")
        }

        var title = "Track $trackId"
        var artist = ""
        var album = ""
        var date = ""
        var trackNum = ""
        var discNum = ""
        var isrc = ""
        var coverUrl: String? = null

        for (base in bases) {
            val infoUrl = "$base/info/?id=$trackId"
            callbacks.onLog("${request.extension.manifest.name}: GET $infoUrl")
            val infoJson = fetchJson(runtime, infoUrl)
            val data = infoJson?.get("data")?.jsonObject ?: infoJson
            if (data != null) {
                title = data["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: title
                artist = data["artist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                    ?: data["artists"]?.jsonArray?.firstOrNull()?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                    ?: artist
                val albumObj = data["album"]?.jsonObject
                album = albumObj?.get("title")?.jsonPrimitive?.contentOrNull ?: album
                date = data["streamStartDate"]?.jsonPrimitive?.contentOrNull?.take(10) ?: date
                trackNum = data["trackNumber"]?.jsonPrimitive?.contentOrNull ?: trackNum
                discNum = data["volumeNumber"]?.jsonPrimitive?.contentOrNull ?: discNum
                isrc = data["isrc"]?.jsonPrimitive?.contentOrNull ?: isrc
                val coverUuid = albumObj?.get("cover")?.jsonPrimitive?.contentOrNull
                if (!coverUuid.isNullOrBlank()) {
                    coverUrl = "https://resources.tidal.com/images/${coverUuid.replace('-', '/')}/1280x1280.jpg"
                }
                break
            }
        }

        callbacks.onEvent(ProtocolEvent.Track(title, artist, album, coverUrl))

        var streamUrl: String? = null
        var qualityText = if (requestedQuality == "HI_RES_LOSSLESS") "FLAC 24-bit" else "FLAC 16-bit / 44.1 kHz"
        val qualitiesToTry = if (requestedQuality == "HI_RES_LOSSLESS" && allowFallback) {
            listOf("HI_RES_LOSSLESS", "LOSSLESS")
        } else {
            listOf(requestedQuality)
        }

        outer@ for (q in qualitiesToTry) {
            for (base in bases) {
                if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))
                val trackUrl = "$base/track/?id=$trackId&quality=$q"
                callbacks.onLog("${request.extension.manifest.name}: GET $trackUrl")
                val obj = fetchJson(runtime, trackUrl) ?: continue
                val data = obj["data"]?.jsonObject ?: obj
                val direct = data["OriginalTrackUrl"]?.jsonPrimitive?.contentOrNull
                    ?: (data as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull
                val manifestB64 = data["manifest"]?.jsonPrimitive?.contentOrNull

                val extracted = direct ?: manifestB64?.let { extractManifestUrl(runtime, it) }
                if (!extracted.isNullOrBlank()) {
                    streamUrl = extracted
                    val bitDepth = data["bitDepth"]?.jsonPrimitive?.intOrNull
                    val sampleRate = data["sampleRate"]?.jsonPrimitive?.intOrNull
                    if (bitDepth != null && sampleRate != null) {
                        val khz = if (sampleRate % 1000 == 0) "${sampleRate / 1000}" else "${sampleRate / 1000.0}"
                        qualityText = "FLAC $bitDepth-bit / $khz kHz"
                    } else if (q == "LOSSLESS") {
                        qualityText = "FLAC 16-bit / 44.1 kHz"
                    }
                    break@outer
                }
            }
        }

        if (streamUrl == null) {
            val msg = "Stream unavailable from ${request.extension.manifest.name}. Try another extension or check status."
            callbacks.onLog("Error: $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }

        callbacks.onEvent(ProtocolEvent.Quality(qualityText))
        callbacks.onEvent(ProtocolEvent.Stage("Downloading audio"))

        val fileNameStem = OutputLayout.componentCapped(
            if (artist.isNotBlank()) "$artist - $title" else title,
            "Track-$trackId",
            140,
        )
        request.outputDir.mkdirs()
        val outFile = File(request.outputDir, "$fileNameStem.flac")
        downloadFileWithProgress(runtime, streamUrl, outFile, request.cancellation, callbacks).getOrElse {
            callbacks.onLog("Error: ${it.message}")
            return@withContext Result.failure(it)
        }

        // Verify FLAC magic header
        val isFlac = outFile.inputStream().use { inp ->
            val hdr = ByteArray(4)
            inp.read(hdr) == 4 && hdr.contentEquals(FLAC_MAGIC)
        }
        if (isFlac) {
            callbacks.onEvent(ProtocolEvent.Stage("Embedding tags"))
            val coverBytes = coverUrl?.let { LibraryStore.fetchImage(runtime.httpClient, it, 10L shl 20) }
            val tags = buildMap {
                if (title.isNotBlank()) put("TITLE", title)
                if (artist.isNotBlank()) put("ARTIST", artist)
                if (album.isNotBlank()) put("ALBUM", album)
                if (date.isNotBlank()) put("DATE", date)
                if (trackNum.isNotBlank()) put("TRACKNUMBER", trackNum)
                if (discNum.isNotBlank()) put("DISCNUMBER", discNum)
                if (isrc.isNotBlank()) put("ISRC", isrc)
            }
            if (tags.isNotEmpty() || coverBytes != null) {
                FlacCodec.writeTags(
                    outFile,
                    tags,
                    coverBytes,
                    if (coverBytes != null) "image/jpeg" else null,
                )
            }
        }

        callbacks.onLog("Saved ${outFile.absolutePath}")
        callbacks.onEvent(ProtocolEvent.Saved(outFile.absolutePath))
        Result.success(Unit)
    }

    suspend fun runFlacDownloader(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))
        callbacks.onEvent(ProtocolEvent.Stage("Requesting stream"))
        val encUrl = URLEncoder.encode(request.url, "UTF-8")
        val serviceSlug = when {
            request.url.contains("qobuz.com", ignoreCase = true) -> "qobuz"
            request.url.contains("deezer.com", ignoreCase = true) -> "deezer"
            else -> "tidal"
        }
        val apiUrl = "https://flacdownloader.com/api/$serviceSlug/track?url=$encUrl"
        callbacks.onLog("FlacDownloader: GET $apiUrl")
        val obj = fetchJson(runtime, apiUrl)
        val downloadUrl = obj?.get("downloadUrl")?.jsonPrimitive?.contentOrNull
            ?: obj?.get("url")?.jsonPrimitive?.contentOrNull
            ?: obj?.get("stream_url")?.jsonPrimitive?.contentOrNull

        if (downloadUrl.isNullOrBlank()) {
            val msg = "FlacDownloader could not resolve a direct download link for this track. Try Rhythmax or Lucida."
            callbacks.onLog("Error: $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val title = obj?.get("title")?.jsonPrimitive?.contentOrNull ?: "Track"
        val artist = obj?.get("artist")?.jsonPrimitive?.contentOrNull.orEmpty()
        val album = obj?.get("album")?.jsonPrimitive?.contentOrNull.orEmpty()
        val cover = obj?.get("cover")?.jsonPrimitive?.contentOrNull
        callbacks.onEvent(ProtocolEvent.Track(title, artist, album, cover))
        callbacks.onEvent(ProtocolEvent.Stage("Downloading audio"))

        val stem = OutputLayout.componentCapped(
            if (artist.isNotBlank()) "$artist - $title" else title,
            "Track",
            140,
        )
        request.outputDir.mkdirs()
        val outFile = File(request.outputDir, "$stem.flac")
        downloadFileWithProgress(runtime, downloadUrl, outFile, request.cancellation, callbacks).getOrElse {
            callbacks.onLog("Error: ${it.message}")
            return@withContext Result.failure(it)
        }
        callbacks.onLog("Saved ${outFile.absolutePath}")
        callbacks.onEvent(ProtocolEvent.Saved(outFile.absolutePath))
        Result.success(Unit)
    }

    suspend fun runLucida(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = runBrowserSiteDownloader(
        runtime = runtime,
        request = request,
        callbacks = callbacks,
        siteName = "Lucida",
        endpoint = "https://lucida.to/api/load?url=${URLEncoder.encode(request.url, "UTF-8")}",
    )

    suspend fun runDoubleDouble(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> {
        val region = request.optionValues["region"] ?: "us"
        return runBrowserSiteDownloader(
            runtime = runtime,
            request = request,
            callbacks = callbacks,
            siteName = "DoubleDouble ($region)",
            endpoint = "https://$region.doubledouble.top/dl?url=${URLEncoder.encode(request.url, "UTF-8")}",
        )
    }

    suspend fun runCyanDl(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val quality = request.optionValues["quality"] ?: "cd"
        callbacks.onEvent(ProtocolEvent.Stage("Querying Cyan ($quality)"))
        val enc = URLEncoder.encode(request.url, "UTF-8")
        val endpoint = "https://cyan-dl.pages.dev/api/track?url=$enc&quality=$quality"
        callbacks.onLog("Cyan: GET $endpoint")
        val obj = fetchJson(runtime, endpoint)
        val dlUrl = obj?.get("url")?.jsonPrimitive?.contentOrNull
            ?: obj?.get("downloadUrl")?.jsonPrimitive?.contentOrNull
        if (dlUrl.isNullOrBlank()) {
            val msg = "Cyan did not return a download stream. Check extension status or try another downloader."
            callbacks.onLog("Error: $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }
        val title = obj?.get("title")?.jsonPrimitive?.contentOrNull ?: "Amazon Track"
        val artist = obj?.get("artist")?.jsonPrimitive?.contentOrNull.orEmpty()
        callbacks.onEvent(ProtocolEvent.Track(title, artist, "", null))
        callbacks.onEvent(ProtocolEvent.Stage("Downloading audio"))
        val stem = OutputLayout.componentCapped(if (artist.isNotBlank()) "$artist - $title" else title, "Track", 140)
        request.outputDir.mkdirs()
        val outFile = File(request.outputDir, "$stem.flac")
        downloadFileWithProgress(runtime, dlUrl, outFile, request.cancellation, callbacks).getOrElse {
            callbacks.onLog("Error: ${it.message}")
            return@withContext Result.failure(it)
        }
        callbacks.onEvent(ProtocolEvent.Saved(outFile.absolutePath))
        Result.success(Unit)
    }

    private suspend fun runBrowserSiteDownloader(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
        siteName: String,
        endpoint: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))
        callbacks.onEvent(ProtocolEvent.Stage("Connecting to $siteName"))
        callbacks.onLog("$siteName: GET $endpoint")
        val obj = fetchJson(runtime, endpoint)
        val dlUrl = obj?.get("url")?.jsonPrimitive?.contentOrNull
            ?: obj?.get("downloadUrl")?.jsonPrimitive?.contentOrNull
            ?: obj?.get("handoff")?.jsonPrimitive?.contentOrNull

        if (dlUrl.isNullOrBlank()) {
            val msg = "$siteName could not retrieve a direct download stream (the site may require browser verification or is offline)."
            callbacks.onLog("Error: $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val title = obj?.get("title")?.jsonPrimitive?.contentOrNull ?: "Track"
        val artist = obj?.get("artist")?.jsonPrimitive?.contentOrNull.orEmpty()
        val album = obj?.get("album")?.jsonPrimitive?.contentOrNull.orEmpty()
        val cover = obj?.get("cover")?.jsonPrimitive?.contentOrNull
        callbacks.onEvent(ProtocolEvent.Track(title, artist, album, cover))
        callbacks.onEvent(ProtocolEvent.Stage("Downloading audio"))

        val stem = OutputLayout.componentCapped(
            if (artist.isNotBlank()) "$artist - $title" else title,
            "Track",
            140,
        )
        request.outputDir.mkdirs()
        val outFile = File(request.outputDir, "$stem.flac")
        downloadFileWithProgress(runtime, dlUrl, outFile, request.cancellation, callbacks).getOrElse {
            callbacks.onLog("Error: ${it.message}")
            return@withContext Result.failure(it)
        }
        callbacks.onLog("Saved ${outFile.absolutePath}")
        callbacks.onEvent(ProtocolEvent.Saved(outFile.absolutePath))
        Result.success(Unit)
    }

    private fun extractNumericId(url: String): String? {
        return Regex("/track/(\\d+)").find(url)?.groupValues?.get(1)
            ?: url.substringBefore("?").trimEnd('/').substringAfterLast('/').takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
    }

    private fun extractManifestUrl(runtime: ExtensionRuntime, base64Manifest: String): String? {
        return try {
            val decoded = Base64.decode(base64Manifest, Base64.DEFAULT).toString(Charsets.UTF_8)
            if (decoded.trimStart().startsWith("{")) {
                val obj = runtime.json.parseToJsonElement(decoded).jsonObject
                obj["urls"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
            } else {
                Regex("https://[^\\s\"<>]+").find(decoded)?.value
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchJson(runtime: ExtensionRuntime, url: String): JsonObject? {
        return try {
            runtime.httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                runtime.json.parseToJsonElement(body).jsonObject
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun downloadFileWithProgress(
        runtime: ExtensionRuntime,
        url: String,
        target: File,
        cancellation: CancellationToken,
        callbacks: JobCallbacks,
    ): Result<Unit> {
        return try {
            runtime.httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return Result.failure(IllegalStateException("Download failed with HTTP ${resp.code}"))
                }
                val body = resp.body ?: return Result.failure(IllegalStateException("Empty download body"))
                val total = body.contentLength()
                var downloaded = 0L
                val buf = ByteArray(16384)
                var lastReported = -1
                body.byteStream().use { input ->
                    FileOutputStream(target).use { output ->
                        while (true) {
                            if (cancellation.isCancelled()) {
                                target.delete()
                                return Result.failure(IllegalStateException("Cancelled"))
                            }
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            if (total > 0) {
                                val pct = ((downloaded * 100) / total).toInt()
                                if (pct != lastReported && (pct % 2 == 0 || pct == 100)) {
                                    lastReported = pct
                                    callbacks.onEvent(ProtocolEvent.Progress((downloaded.toFloat() / total).coerceIn(0f, 1f)))
                                }
                            }
                        }
                    }
                }
            }
            if (!target.isFile || target.length() == 0L) {
                Result.failure(IllegalStateException("Downloaded file was empty"))
            } else {
                Result.success(Unit)
            }
        } catch (e: Exception) {
            target.delete()
            Result.failure(e)
        }
    }
}
