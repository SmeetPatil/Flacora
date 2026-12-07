package app.flacora.android.engine

import app.flacora.android.core.Extensions
import app.flacora.android.core.ProtocolEvent
import app.flacora.android.core.Services
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.net.URLEncoder

object ResolverEngines {
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val PLATFORM_MAP = listOf(
        "tidal" to "Tidal",
        "qobuz" to "Qobuz",
        "deezer" to "Deezer",
        "amazonMusic" to "Amazon Music",
        "spotify" to "Spotify",
        "appleMusic" to "Apple Music",
        "youtubeMusic" to "YouTube Music",
        "youtube" to "YouTube",
        "bandcamp" to "Bandcamp",
    )

    suspend fun runOdesli(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))
        callbacks.onEvent(ProtocolEvent.Stage("Resolving links"))
        val encodedUrl = URLEncoder.encode(request.url, "UTF-8")
        val endpoint = "https://api.song.link/v1-alpha.1/links?url=$encodedUrl&userCountry=US"
        callbacks.onLog("Odesli: GET $endpoint")

        val apiResult = fetchOdesliApi(runtime, endpoint)
        if (apiResult != null) {
            return@withContext emitOdesliJson(runtime, request, callbacks, apiResult)
        }

        // Try scraping Songlink/Odesli page __NEXT_DATA__ when api.song.link rejects unauthenticated requests (HTTP 401/403)
        val pageJson = fetchSonglinkPageJson(runtime, encodedUrl, callbacks)
        if (pageJson != null) {
            val fromPage = emitOdesliPageState(request, callbacks, pageJson)
            if (fromPage.isSuccess) return@withContext fromPage
        }

        if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))

        // Cross-platform metadata search fallback (Apple iTunes / Spotify oEmbed -> Tidal HiFi + Deezer)
        callbacks.onEvent(ProtocolEvent.Stage("Matching track across services"))
        callbacks.onLog("Odesli API restricted; resolving via track metadata search")
        val meta = extractTrackMeta(runtime, request)
        if (meta == null) {
            val msg = "Could not resolve track metadata from link"
            callbacks.onLog("Error: $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }
        val (title, artist, album, cover) = meta
        callbacks.onEvent(ProtocolEvent.Track(title, artist, album, cover))
        val query = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ")
        val resolved = mutableListOf<Pair<String, String>>()

        findTidalTrackUrl(runtime, query)?.let { tidalUrl ->
            resolved.add("Tidal" to tidalUrl)
            callbacks.onLog("Tidal: $tidalUrl")
            if (request.monochromeAvailable) {
                val id = tidalUrl.substringAfterLast("/").substringBefore("?").takeIf { it.all(Char::isDigit) }
                if (id != null) {
                    val monoUrl = "https://tracks.monochrome.st/track/$id"
                    resolved.add("Monochrome" to monoUrl)
                    callbacks.onLog("Monochrome: $monoUrl")
                }
            }
        }

        findDeezerTrackUrl(runtime, query)?.let { deezerUrl ->
            resolved.add("Deezer" to deezerUrl)
            callbacks.onLog("Deezer: $deezerUrl")
        }

        if (resolved.isEmpty()) {
            val msg = "No downloadable sources found for \"$query\""
            callbacks.onLog("Error: $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }
        callbacks.onEvent(ProtocolEvent.Links(resolved))
        Result.success(Unit)
    }

    private fun fetchOdesliApi(runtime: ExtensionRuntime, endpoint: String): String? {
        return try {
            val req = Request.Builder()
                .url(endpoint)
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "application/json")
                .build()
            runtime.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string()?.takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchSonglinkPageJson(
        runtime: ExtensionRuntime,
        encodedUrl: String,
        callbacks: JobCallbacks,
    ): JsonObject? {
        return try {
            val req = Request.Builder()
                .url("https://song.link/$encodedUrl")
                .header("User-Agent", BROWSER_UA)
                .build()
            runtime.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    callbacks.onLog("Songlink page returned HTTP ${resp.code}")
                    return null
                }
                val html = resp.body?.string().orEmpty()
                val marker = "<script id=\"__NEXT_DATA__\" type=\"application/json\">"
                val start = html.indexOf(marker)
                if (start < 0) return null
                val end = html.indexOf("</script>", start + marker.length)
                if (end < 0) return null
                val jsonText = html.substring(start + marker.length, end)
                runtime.json.parseToJsonElement(jsonText).jsonObject
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun emitOdesliPageState(
        request: JobRunRequest,
        callbacks: JobCallbacks,
        nextData: JsonObject,
    ): Result<Unit> {
        return try {
            val pageProps = nextData["props"]?.jsonObject?.get("pageProps")?.jsonObject
            val initial = pageProps?.get("initialProps")?.jsonObject ?: pageProps ?: return Result.failure(IllegalStateException("Missing props"))
            val entityData = initial["pageData"]?.jsonObject ?: initial
            val sections = entityData["sections"]?.jsonArray
            val links = mutableListOf<Pair<String, String>>()
            sections?.forEach { sec ->
                val linksArr = sec.jsonObject["links"] as? JsonArray ?: return@forEach
                linksArr.forEach { linkElem ->
                    val obj = linkElem as? JsonObject ?: return@forEach
                    val platform = obj["platform"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                    val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                    val name = PLATFORM_MAP.firstOrNull { it.first == platform }?.second ?: return@forEach
                    if (!Services.isExcludedService(name) && links.none { it.first == name }) {
                        links.add(name to url)
                    }
                }
            }
            if (links.isEmpty()) return Result.failure(IllegalStateException("No platform links in Songlink page"))
            appendMonochromeIfTidal(request, links, callbacks)
            callbacks.onEvent(ProtocolEvent.Links(links))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun emitOdesliJson(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
        body: String,
    ): Result<Unit> {
        return try {
            val root = runtime.json.parseToJsonElement(body).jsonObject
            val entityUniqueId = root["entityUniqueId"]?.jsonPrimitive?.contentOrNull
            val entities = root["entitiesByUniqueId"]?.jsonObject
            val entity = entityUniqueId?.let { entities?.get(it)?.jsonObject }
                ?: entities?.values?.firstOrNull()?.jsonObject

            val title = entity?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty()
            val artist = entity?.get("artistName")?.jsonPrimitive?.contentOrNull.orEmpty()
            val cover = entity?.get("thumbnailUrl")?.jsonPrimitive?.contentOrNull
            if (title.isNotEmpty() || artist.isNotEmpty()) {
                callbacks.onEvent(ProtocolEvent.Track(title, artist, "", cover))
            }

            val linksObj = root["linksByPlatform"]?.jsonObject ?: return Result.success(Unit)
            val resolvedLinks = mutableListOf<Pair<String, String>>()
            for ((platformKey, displayName) in PLATFORM_MAP) {
                val url = linksObj[platformKey]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull ?: continue
                if (!Services.isExcludedService(displayName)) {
                    resolvedLinks.add(displayName to url)
                    callbacks.onLog("$displayName: $url")
                }
            }
            appendMonochromeIfTidal(request, resolvedLinks, callbacks)
            callbacks.onEvent(ProtocolEvent.Links(resolvedLinks))
            Result.success(Unit)
        } catch (e: Exception) {
            val msg = "Invalid Odesli response: ${e.message}"
            callbacks.onLog("Error: $msg")
            Result.failure(IllegalStateException(msg))
        }
    }

    private fun appendMonochromeIfTidal(
        request: JobRunRequest,
        resolvedLinks: MutableList<Pair<String, String>>,
        callbacks: JobCallbacks,
    ) {
        if (!request.monochromeAvailable) return
        val tidalUrl = resolvedLinks.firstOrNull { it.first == "Tidal" }?.second ?: return
        val tidalId = tidalUrl.substringAfterLast("/").substringBefore("?").takeIf { it.all(Char::isDigit) } ?: return
        val monoUrl = "https://tracks.monochrome.st/track/$tidalId"
        if (resolvedLinks.none { it.first == "Monochrome" }) {
            resolvedLinks.add("Monochrome" to monoUrl)
            callbacks.onLog("Monochrome: $monoUrl")
        }
    }

    private data class ResolvedMeta(
        val title: String,
        val artist: String,
        val album: String,
        val cover: String?,
    )

    private fun extractTrackMeta(runtime: ExtensionRuntime, request: JobRunRequest): ResolvedMeta? {
        val url = request.url
        val host = Extensions.urlHost(url).orEmpty()
        try {
            when {
                host in setOf("music.apple.com", "itunes.apple.com", "geo.music.apple.com") -> {
                    val trackId = Regex("[?&]i=(\\d+)").find(url)?.groupValues?.get(1)
                        ?: Regex("/(\\d+)(?:\\?|$)").findAll(url).lastOrNull()?.groupValues?.get(1)
                    if (trackId != null) {
                        val req = Request.Builder().url("https://itunes.apple.com/lookup?id=$trackId").build()
                        runtime.httpClient.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) {
                                val arr = (runtime.json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject)
                                    ?.get("results") as? JsonArray
                                val obj = arr?.firstOrNull() as? JsonObject
                                val title = (obj?.get("trackName") as? JsonPrimitive)?.contentOrNull
                                    ?: (obj?.get("collectionName") as? JsonPrimitive)?.contentOrNull
                                val artist = (obj?.get("artistName") as? JsonPrimitive)?.contentOrNull.orEmpty()
                                val album = (obj?.get("collectionName") as? JsonPrimitive)?.contentOrNull.orEmpty()
                                val cover = (obj?.get("artworkUrl100") as? JsonPrimitive)?.contentOrNull?.replace("100x100", "600x600")
                                if (!title.isNullOrBlank()) return ResolvedMeta(title, artist, album, cover)
                            }
                        }
                    }
                }
                host == "open.spotify.com" -> {
                    val oembed = "https://open.spotify.com/oembed?url=${URLEncoder.encode(url, "UTF-8")}"
                    val req = Request.Builder().url(oembed).build()
                    runtime.httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val obj = runtime.json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                            val title = (obj["title"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                            val thumb = (obj["thumbnail_url"] as? JsonPrimitive)?.contentOrNull
                            if (title.isNotBlank()) return ResolvedMeta(title, "", "", thumb)
                        }
                    }
                }
                host == "music.youtube.com" || host == "www.youtube.com" || host == "youtube.com" || host == "youtu.be" -> {
                    val oembed = "https://www.youtube.com/oembed?url=${URLEncoder.encode(url, "UTF-8")}&format=json"
                    val req = Request.Builder().url(oembed).build()
                    runtime.httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val obj = runtime.json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                            val rawTitle = (obj["title"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                            val author = (obj["author_name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                                .removeSuffix(" - Topic").trim()
                            val thumb = (obj["thumbnail_url"] as? JsonPrimitive)?.contentOrNull
                            if (rawTitle.isNotBlank()) return ResolvedMeta(rawTitle, author, "", thumb)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    private fun findTidalTrackUrl(runtime: ExtensionRuntime, query: String): String? {
        val bases = listOf("https://hifi.odskyler.com", "https://tracks.monochrome.st")
        for (base in bases) {
            val hit = runCatching {
                val url = "$base/search/?s=${URLEncoder.encode(query, "UTF-8")}"
                runtime.httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val root = runtime.json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    val items = (root["data"] as? JsonObject)?.get("items") as? JsonArray
                        ?: root["items"] as? JsonArray
                    val first = items?.firstOrNull() as? JsonObject ?: return@use null
                    val id = (first["id"] as? JsonPrimitive)?.contentOrNull ?: return@use null
                    "https://tidal.com/browse/track/$id"
                }
            }.getOrNull()
            if (hit != null) return hit
        }
        return null
    }

    private fun findDeezerTrackUrl(runtime: ExtensionRuntime, query: String): String? {
        return runCatching {
            val url = "https://api.deezer.com/search?q=${URLEncoder.encode(query, "UTF-8")}&limit=1"
            runtime.httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val root = runtime.json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val first = (root["data"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return@use null
                val id = (first["id"] as? JsonPrimitive)?.contentOrNull ?: return@use null
                "https://www.deezer.com/track/$id"
            }
        }.getOrNull()
    }

    suspend fun runSquigly(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (request.cancellation.isCancelled()) return@withContext Result.failure(IllegalStateException("Cancelled"))
        callbacks.onEvent(ProtocolEvent.Stage("Resolving with Squigly"))
        val host = Extensions.urlHost(request.url).orEmpty()
        val endpoint = if (host == "squigly.link" || host.endsWith(".squigly.link")) {
            val slug = request.url.trimEnd('/').substringAfterLast('/')
            "https://squigly.link/api/resolve/$slug"
        } else {
            val encoded = URLEncoder.encode(request.url, "UTF-8")
            "https://squigly.link/api/resolve?url=$encoded"
        }
        callbacks.onLog("Squigly: GET $endpoint")
        val req = Request.Builder().url(endpoint).build()
        try {
            runtime.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    callbacks.onLog("Squigly returned HTTP ${resp.code}, falling back to Odesli")
                    return@withContext runOdesli(runtime, request, callbacks)
                }
                val body = resp.body?.string().orEmpty()
                val obj = runtime.json.parseToJsonElement(body).jsonObject
                val linksNode = obj["links"]?.jsonObject ?: obj["platforms"]?.jsonObject
                if (linksNode == null) {
                    callbacks.onLog("Squigly returned no links map, falling back to Odesli")
                    return@withContext runOdesli(runtime, request, callbacks)
                }
                val resolved = mutableListOf<Pair<String, String>>()
                for ((k, v) in linksNode) {
                    val url = v.jsonPrimitive.contentOrNull ?: continue
                    val svc = Services.byName(k)?.name ?: k.replaceFirstChar { it.uppercase() }
                    if (!Services.isExcludedService(svc)) {
                        resolved.add(svc to url)
                        callbacks.onLog("$svc: $url")
                    }
                }
                callbacks.onEvent(ProtocolEvent.Links(resolved))
                Result.success(Unit)
            }
        } catch (e: Exception) {
            callbacks.onLog("Squigly unreachable (${e.message}), trying Odesli")
            runOdesli(runtime, request, callbacks)
        }
    }
}
