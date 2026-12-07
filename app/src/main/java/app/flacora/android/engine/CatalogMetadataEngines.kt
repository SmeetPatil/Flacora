package app.flacora.android.engine

import app.flacora.android.core.CatalogItem
import app.flacora.android.core.CatalogItemKind
import app.flacora.android.core.CatalogResultPage
import app.flacora.android.core.ExtensionPackageStore
import app.flacora.android.core.FeedSection
import app.flacora.android.core.FlacCodec
import app.flacora.android.core.LibraryStore
import app.flacora.android.core.ProtocolEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.net.URLEncoder

object CatalogMetadataEngines {
    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    private fun httpsUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://" + trimmed.substring(7)
        } else {
            trimmed
        }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    private fun getString(runtime: ExtensionRuntime, url: String): Result<String> {
        return try {
            runtime.httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Result.failure(IllegalStateException("HTTP ${resp.code}"))
                } else {
                    Result.success(resp.body?.string().orEmpty())
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ------------------------------------------------------------ MusicBrainz

    suspend fun runMusicBrainz(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val file = request.lookupFile
            ?: return@withContext Result.failure(IllegalArgumentException("No FLAC file provided"))
        val meta = FlacCodec.readMetadata(file)
        val isrc = meta?.getVorbis("ISRC")?.firstOrNull { it.isNotBlank() }
        val title = meta?.getVorbis("TITLE")?.firstOrNull { it.isNotBlank() } ?: file.nameWithoutExtension
        val artist = meta?.getVorbis("ARTIST")?.firstOrNull { it.isNotBlank() }.orEmpty()

        callbacks.onEvent(ProtocolEvent.Stage("Querying MusicBrainz"))
        val endpoint = if (isrc != null) {
            "https://musicbrainz.org/ws/2/isrc/${enc(isrc)}?fmt=json&inc=artists+releases"
        } else {
            val q = buildString {
                append("recording:\"${title.replace("\"", "")}\"")
                if (artist.isNotEmpty()) append(" AND artist:\"${artist.replace("\"", "")}\"")
            }
            "https://musicbrainz.org/ws/2/recording?query=${enc(q)}&fmt=json&limit=5"
        }
        callbacks.onLog("MusicBrainz: GET $endpoint")
        val body = try {
            val req = Request.Builder().url(endpoint).header("Accept", "application/json").build()
            StatusChecker.musicbrainzRequest(req).use { resp ->
                if (!resp.isSuccessful) {
                    val msg = "MusicBrainz returned HTTP ${resp.code}"
                    callbacks.onLog("Error: $msg")
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                resp.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            val msg = "MusicBrainz request failed: ${e.message}"
            callbacks.onLog("Error: $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val parent = file.parentFile ?: File(".")
        val target = File(parent, "${file.nameWithoutExtension}.musicbrainz.json")
        ExtensionPackageStore.writeAtomic(target, body.toByteArray(Charsets.UTF_8)).map {
            callbacks.onLog("Saved ${target.absolutePath}")
            callbacks.onEvent(ProtocolEvent.Saved(target.absolutePath))
        }
    }

    // ------------------------------------------------------------ Deezer Web

    suspend fun deezerCatalog(
        runtime: ExtensionRuntime,
        query: CatalogQuery,
        cursor: String?,
    ): Result<CatalogResultPage> = withContext(Dispatchers.IO) {
        when (query) {
            is CatalogQuery.Home -> {
                val raw = getString(runtime, "https://api.deezer.com/chart").getOrElse { return@withContext Result.failure(it) }
                val root = runtime.json.parseToJsonElement(raw).jsonObject
                val items = mutableListOf<CatalogItem>()
                val sections = mutableListOf<FeedSection>()

                fun addSection(title: String, array: JsonArray?, mapper: (JsonObject) -> CatalogItem?) {
                    if (array == null) return
                    val urls = mutableListOf<String>()
                    for (elem in array) {
                        val item = mapper(elem.jsonObject) ?: continue
                        items.add(item)
                        urls.add(item.url)
                    }
                    if (urls.isNotEmpty()) sections.add(FeedSection(title, urls))
                }

                addSection("Trending Tracks", root["tracks"]?.jsonObject?.get("data")?.jsonArray, ::deezerTrackItem)
                addSection("Top Albums", root["albums"]?.jsonObject?.get("data")?.jsonArray, ::deezerAlbumItem)
                addSection("Featured Playlists", root["playlists"]?.jsonObject?.get("data")?.jsonArray, ::deezerPlaylistItem)
                addSection("Top Artists", root["artists"]?.jsonObject?.get("data")?.jsonArray, ::deezerArtistItem)

                Result.success(CatalogResultPage(title = "Deezer Charts", items = items, sections = sections).validated())
            }
            is CatalogQuery.Search -> {
                val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                val url = "https://api.deezer.com/search?q=${enc(query.query)}&index=$offset&limit=25"
                val raw = getString(runtime, url).getOrElse { return@withContext Result.failure(it) }
                val root = runtime.json.parseToJsonElement(raw).jsonObject
                val data = root["data"]?.jsonArray ?: JsonArray(emptyList())
                val items = data.mapNotNull { elem -> (elem as? JsonObject)?.let(::deezerTrackItem) }
                if (items.isEmpty() && data.isNotEmpty()) {
                    android.util.Log.w("FlacoraDeezer", "Dropped ${data.size} search items; sample=${data.firstOrNull().toString().take(400)}")
                }
                val next = if (root["next"] != null && items.isNotEmpty()) (offset + 25).toString() else null
                Result.success(
                    CatalogResultPage(
                        title = "Search: ${query.query}",
                        items = items,
                        next = next,
                    ).validated(),
                )
            }
            is CatalogQuery.Open -> browseDeezerUrl(runtime, query.url, cursor)
        }
    }

    private fun browseDeezerUrl(runtime: ExtensionRuntime, url: String, cursor: String?): Result<CatalogResultPage> {
        val clean = url.substringBefore("?").trimEnd('/')
        val segments = clean.split('/')
        val kindIdx = segments.indexOfLast { it in setOf("album", "playlist", "artist", "track") }
        if (kindIdx < 0 || kindIdx + 1 >= segments.size) {
            return Result.failure(IllegalArgumentException("Unsupported Deezer link"))
        }
        val kind = segments[kindIdx]
        val id = segments[kindIdx + 1]
        val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        return when (kind) {
            "album" -> {
                val raw = getString(runtime, "https://api.deezer.com/album/$id").getOrElse { return Result.failure(it) }
                val root = runtime.json.parseToJsonElement(raw).jsonObject
                val albumTitle = root.str("title") ?: "Album"
                val artistName = root.obj("artist")?.str("name").orEmpty()
                val cover = httpsUrl(root.str("cover_xl") ?: root.str("cover_big"))
                val tracks = root.obj("tracks")?.arr("data") ?: JsonArray(emptyList())
                val items = tracks.mapNotNull { elem ->
                    val obj = elem as? JsonObject ?: return@mapNotNull null
                    val tTitle = obj.str("title") ?: return@mapNotNull null
                    val tUrl = httpsUrl(obj.str("link"))
                        ?: obj.str("id")?.let { "https://www.deezer.com/track/$it" }
                        ?: return@mapNotNull null
                    val tArtist = obj.obj("artist")?.str("name") ?: artistName
                    val dur = obj["duration"]?.jsonPrimitive?.intOrNull?.let { "%d:%02d".format(it / 60, it % 60) }.orEmpty()
                    CatalogItem(
                        kind = CatalogItemKind.TRACK,
                        title = tTitle,
                        detail = listOf(tArtist, dur).filter { it.isNotEmpty() }.joinToString(" · "),
                        url = tUrl,
                        artwork = cover,
                    )
                }
                Result.success(
                    CatalogResultPage(
                        title = albumTitle,
                        note = artistName,
                        items = items,
                        artwork = cover,
                    ).validated(),
                )
            }
            "playlist" -> {
                val raw = getString(runtime, "https://api.deezer.com/playlist/$id").getOrElse { return Result.failure(it) }
                val root = runtime.json.parseToJsonElement(raw).jsonObject
                val title = root["title"]?.jsonPrimitive?.contentOrNull ?: "Playlist"
                val cover = root["picture_xl"]?.jsonPrimitive?.contentOrNull ?: root["picture_big"]?.jsonPrimitive?.contentOrNull
                val tracks = root["tracks"]?.jsonObject?.get("data")?.jsonArray ?: JsonArray(emptyList())
                val items = tracks.drop(offset).take(50).mapNotNull { deezerTrackItem(it.jsonObject) }
                val next = if (offset + 50 < tracks.size) (offset + 50).toString() else null
                Result.success(CatalogResultPage(title = title, items = items, next = next, artwork = cover).validated())
            }
            "artist" -> {
                val raw = getString(runtime, "https://api.deezer.com/artist/$id").getOrElse { return Result.failure(it) }
                val root = runtime.json.parseToJsonElement(raw).jsonObject
                val name = root["name"]?.jsonPrimitive?.contentOrNull ?: "Artist"
                val picture = root["picture_xl"]?.jsonPrimitive?.contentOrNull ?: root["picture_big"]?.jsonPrimitive?.contentOrNull
                val topRaw = getString(runtime, "https://api.deezer.com/artist/$id/top?limit=20").getOrNull()
                val albumsRaw = getString(runtime, "https://api.deezer.com/artist/$id/albums?limit=20").getOrNull()
                val items = mutableListOf<CatalogItem>()
                topRaw?.let {
                    runCatching { runtime.json.parseToJsonElement(it).jsonObject["data"]?.jsonArray }
                        .getOrNull()?.mapNotNull { t -> deezerTrackItem(t.jsonObject) }?.let(items::addAll)
                }
                albumsRaw?.let {
                    runCatching { runtime.json.parseToJsonElement(it).jsonObject["data"]?.jsonArray }
                        .getOrNull()?.mapNotNull { a -> deezerAlbumItem(a.jsonObject, name) }?.let(items::addAll)
                }
                Result.success(CatalogResultPage(title = name, items = items, artwork = picture).validated())
            }
            "track" -> {
                val raw = getString(runtime, "https://api.deezer.com/track/$id").getOrElse { return Result.failure(it) }
                val root = runtime.json.parseToJsonElement(raw).jsonObject
                val item = deezerTrackItem(root)
                    ?: return Result.failure(IllegalStateException("Track not found"))
                Result.success(CatalogResultPage(title = item.title, items = listOf(item), artwork = item.artwork).validated())
            }
            else -> Result.failure(IllegalArgumentException("Unsupported Deezer link"))
        }
    }

    private fun deezerTrackItem(obj: JsonObject): CatalogItem? {
        val title = obj.str("title") ?: return null
        val url = httpsUrl(obj.str("link"))
            ?: obj.str("id")?.let { "https://www.deezer.com/track/$it" }
            ?: return null
        val artist = obj.obj("artist")?.str("name").orEmpty()
        val albumObj = obj.obj("album")
        val album = albumObj?.str("title").orEmpty()
        val art = httpsUrl(albumObj?.str("cover_medium") ?: albumObj?.str("cover"))
        return CatalogItem(
            kind = CatalogItemKind.TRACK,
            title = title,
            detail = listOf(artist, album).filter { it.isNotEmpty() }.joinToString(" · "),
            url = url,
            artwork = art,
        )
    }

    private fun deezerAlbumItem(obj: JsonObject, fallbackArtist: String = ""): CatalogItem? {
        val title = obj.str("title") ?: return null
        val url = httpsUrl(obj.str("link"))
            ?: obj.str("id")?.let { "https://www.deezer.com/album/$it" }
            ?: return null
        val artist = obj.obj("artist")?.str("name") ?: fallbackArtist
        val art = httpsUrl(obj.str("cover_medium") ?: obj.str("cover"))
        return CatalogItem(CatalogItemKind.ALBUM, title, artist, url, art)
    }

    private fun deezerPlaylistItem(obj: JsonObject): CatalogItem? {
        val title = obj.str("title") ?: return null
        val url = httpsUrl(obj.str("link"))
            ?: obj.str("id")?.let { "https://www.deezer.com/playlist/$it" }
            ?: return null
        val user = obj.obj("user")?.str("name").orEmpty()
        val art = httpsUrl(obj.str("picture_medium") ?: obj.str("picture"))
        return CatalogItem(CatalogItemKind.PLAYLIST, title, user, url, art)
    }

    private fun deezerArtistItem(obj: JsonObject): CatalogItem? {
        val name = obj.str("name") ?: return null
        val url = httpsUrl(obj.str("link"))
            ?: obj.str("id")?.let { "https://www.deezer.com/artist/$it" }
            ?: return null
        val art = httpsUrl(obj.str("picture_medium") ?: obj.str("picture"))
        return CatalogItem(CatalogItemKind.ARTIST, name, "Artist", url, art)
    }

    suspend fun runDeezerLookup(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val file = request.lookupFile
            ?: return@withContext Result.failure(IllegalArgumentException("No FLAC file provided"))
        val meta = FlacCodec.readMetadata(file)
        val trackIdFromUrl = request.url.takeIf { it.contains("deezer.com") }
            ?.substringBefore("?")?.trimEnd('/')?.substringAfterLast('/')
            ?.takeIf { it.all(Char::isDigit) }

        callbacks.onEvent(ProtocolEvent.Stage("Fetching Deezer metadata"))
        val trackObj: JsonObject = if (trackIdFromUrl != null) {
            val raw = getString(runtime, "https://api.deezer.com/track/$trackIdFromUrl")
                .getOrElse { return@withContext Result.failure(it) }
            runtime.json.parseToJsonElement(raw).jsonObject
        } else {
            val title = meta?.getVorbis("TITLE")?.firstOrNull { it.isNotBlank() } ?: file.nameWithoutExtension
            val artist = meta?.getVorbis("ARTIST")?.firstOrNull { it.isNotBlank() }.orEmpty()
            val q = listOf(artist, title).filter { it.isNotEmpty() }.joinToString(" ")
            val raw = getString(runtime, "https://api.deezer.com/search?q=${enc(q)}&limit=1")
                .getOrElse { return@withContext Result.failure(it) }
            val first = runtime.json.parseToJsonElement(raw).jsonObject["data"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: return@withContext Result.failure(IllegalStateException("No matching track found on Deezer"))
            val foundId = first["id"]?.jsonPrimitive?.contentOrNull
            if (foundId != null) {
                val full = getString(runtime, "https://api.deezer.com/track/$foundId").getOrNull()
                if (full != null) runtime.json.parseToJsonElement(full).jsonObject else first
            } else {
                first
            }
        }

        val title = trackObj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val artist = trackObj["artist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
        val albumObj = trackObj["album"]?.jsonObject
        val album = albumObj?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty()
        val date = trackObj["release_date"]?.jsonPrimitive?.contentOrNull
            ?: albumObj?.get("release_date")?.jsonPrimitive?.contentOrNull.orEmpty()
        val trackNum = trackObj["track_position"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val discNum = trackObj["disk_number"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val isrc = trackObj["isrc"]?.jsonPrimitive?.contentOrNull.orEmpty()

        val coverSize = request.optionValues["cover-size"] ?: "1400"
        val coverUrl = albumObj?.get("cover_xl")?.jsonPrimitive?.contentOrNull?.let { url ->
            url.replace("1000x1000", "${coverSize}x$coverSize")
        } ?: albumObj?.get("cover_big")?.jsonPrimitive?.contentOrNull

        val coverBytes = coverUrl?.let { LibraryStore.fetchImage(runtime.httpClient, it, 10L shl 20) }
        val coverMime = coverBytes?.let {
            when {
                LibraryStore.isPng(it) -> "image/png"
                LibraryStore.isWebp(it) -> "image/webp"
                else -> "image/jpeg"
            }
        }

        val tags = buildMap {
            if (title.isNotEmpty()) put("TITLE", title)
            if (artist.isNotEmpty()) put("ARTIST", artist)
            if (album.isNotEmpty()) put("ALBUM", album)
            if (date.isNotEmpty()) put("DATE", date)
            if (trackNum.isNotEmpty()) put("TRACKNUMBER", trackNum)
            if (discNum.isNotEmpty()) put("DISCNUMBER", discNum)
            if (isrc.isNotEmpty()) put("ISRC", isrc)
        }
        FlacCodec.writeTags(file, tags, coverBytes, coverMime).getOrElse {
            return@withContext Result.failure(it)
        }
        callbacks.onLog("Tagged ${file.absolutePath}")
        callbacks.onEvent(ProtocolEvent.Saved(file.absolutePath))
        Result.success(Unit)
    }

    // ------------------------------------------------------------ Apple Music Web (iTunes API + RSS)

    suspend fun appleCatalog(
        runtime: ExtensionRuntime,
        query: CatalogQuery,
        cursor: String?,
    ): Result<CatalogResultPage> = withContext(Dispatchers.IO) {
        when (query) {
            is CatalogQuery.Home -> {
                val songsRaw = getString(runtime, "https://rss.marketingtools.apple.com/api/v2/us/music/most-played/25/songs.json")
                    .getOrElse { return@withContext Result.failure(it) }
                val songsRoot = runtime.json.parseToJsonElement(songsRaw).jsonObject["feed"]?.jsonObject
                val songItems = songsRoot?.get("results")?.jsonArray?.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val artist = obj["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val art = obj["artworkUrl100"]?.jsonPrimitive?.contentOrNull?.replace("100x100", "300x300")
                    CatalogItem(CatalogItemKind.TRACK, name, artist, url, art)
                } ?: emptyList()

                val albumsRaw = getString(runtime, "https://rss.marketingtools.apple.com/api/v2/us/music/most-played/25/albums.json").getOrNull()
                val albumItems = albumsRaw?.let { raw ->
                    runCatching {
                        runtime.json.parseToJsonElement(raw).jsonObject["feed"]?.jsonObject?.get("results")?.jsonArray
                            ?.mapNotNull { elem ->
                                val obj = elem.jsonObject
                                val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                                val artist = obj["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                                val art = obj["artworkUrl100"]?.jsonPrimitive?.contentOrNull?.replace("100x100", "300x300")
                                CatalogItem(CatalogItemKind.ALBUM, name, artist, url, art)
                            }
                    }.getOrNull()
                } ?: emptyList()

                val allItems = songItems + albumItems
                val sections = buildList {
                    if (songItems.isNotEmpty()) add(FeedSection("Top Songs", songItems.map { it.url }))
                    if (albumItems.isNotEmpty()) add(FeedSection("Top Albums", albumItems.map { it.url }))
                }
                Result.success(CatalogResultPage(title = "Apple Music Charts", items = allItems, sections = sections).validated())
            }
            is CatalogQuery.Search -> {
                val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                val url = "https://itunes.apple.com/search?term=${enc(query.query)}&media=music&entity=song,album&limit=30&offset=$offset"
                val raw = getString(runtime, url).getOrElse { return@withContext Result.failure(it) }
                val results = runtime.json.parseToJsonElement(raw).jsonObject["results"]?.jsonArray ?: JsonArray(emptyList())
                val items = results.mapNotNull { itunesItem(it.jsonObject) }
                val next = if (results.size >= 30) (offset + 30).toString() else null
                Result.success(CatalogResultPage(title = "Apple Music: ${query.query}", items = items, next = next).validated())
            }
            is CatalogQuery.Open -> {
                val id = Regex("/(\\d+)(?:\\?|$)").findAll(query.url).lastOrNull()?.groupValues?.get(1)
                    ?: return@withContext Result.failure(IllegalArgumentException("Could not find Apple Music ID in link"))
                val raw = getString(runtime, "https://itunes.apple.com/lookup?id=$id&entity=song").getOrElse {
                    return@withContext Result.failure(it)
                }
                val results = runtime.json.parseToJsonElement(raw).jsonObject["results"]?.jsonArray ?: JsonArray(emptyList())
                val header = results.firstOrNull()?.jsonObject
                val title = header?.get("collectionName")?.jsonPrimitive?.contentOrNull
                    ?: header?.get("artistName")?.jsonPrimitive?.contentOrNull
                    ?: "Apple Music"
                val art = header?.get("artworkUrl100")?.jsonPrimitive?.contentOrNull?.replace("100x100", "600x600")
                val tracks = results.filter { it.jsonObject["wrapperType"]?.jsonPrimitive?.contentOrNull == "track" }
                    .mapNotNull { itunesItem(it.jsonObject) }
                Result.success(CatalogResultPage(title = title, items = tracks, artwork = art).validated())
            }
        }
    }

    private fun itunesItem(obj: JsonObject): CatalogItem? {
        val wrapper = obj["wrapperType"]?.jsonPrimitive?.contentOrNull
        val kind = when (wrapper) {
            "collection" -> CatalogItemKind.ALBUM
            "artist" -> CatalogItemKind.ARTIST
            else -> CatalogItemKind.TRACK
        }
        val title = obj["trackName"]?.jsonPrimitive?.contentOrNull
            ?: obj["collectionName"]?.jsonPrimitive?.contentOrNull
            ?: obj["artistName"]?.jsonPrimitive?.contentOrNull
            ?: return null
        val url = obj["trackViewUrl"]?.jsonPrimitive?.contentOrNull
            ?: obj["collectionViewUrl"]?.jsonPrimitive?.contentOrNull
            ?: obj["artistLinkUrl"]?.jsonPrimitive?.contentOrNull
            ?: return null
        val artist = obj["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val album = obj["collectionName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val art = obj["artworkUrl100"]?.jsonPrimitive?.contentOrNull?.replace("100x100", "300x300")
        val detail = if (kind == CatalogItemKind.TRACK) {
            listOf(artist, album).filter { it.isNotEmpty() }.joinToString(" · ")
        } else {
            artist
        }
        return CatalogItem(kind, title, detail, url, art)
    }

    // ------------------------------------------------------------ Spotify Web / Tidal Web / Qobuz Web / YTMusic / Amazon

    suspend fun spotifyCatalog(
        runtime: ExtensionRuntime,
        query: CatalogQuery,
        cursor: String?,
    ): Result<CatalogResultPage> = withContext(Dispatchers.IO) {
        when (query) {
            is CatalogQuery.Open -> {
                val oembedUrl = "https://open.spotify.com/oembed?url=${enc(query.url)}"
                val raw = getString(runtime, oembedUrl).getOrElse { return@withContext Result.failure(it) }
                val obj = runtime.json.parseToJsonElement(raw).jsonObject
                val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: "Spotify"
                val thumb = obj["thumbnail_url"]?.jsonPrimitive?.contentOrNull
                val items = if (query.url.contains("/track/")) {
                    listOf(CatalogItem(CatalogItemKind.TRACK, title, "Spotify", query.url, thumb))
                } else {
                    emptyList()
                }
                Result.success(
                    CatalogResultPage(
                        title = title,
                        note = if (items.isEmpty()) "Paste a Spotify track link in Downloads to resolve & download via Odesli." else "",
                        items = items,
                        artwork = thumb,
                    ).validated(),
                )
            }
            else -> Result.failure(
                IllegalStateException("Spotify search requires a web session; paste a Spotify link or use Deezer/Apple Music for search."),
            )
        }
    }

    suspend fun runSpotifyLookup(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = runEmbedTagFallback(runtime, request, callbacks, "Spotify")

    suspend fun tidalCatalog(
        runtime: ExtensionRuntime,
        query: CatalogQuery,
        cursor: String?,
    ): Result<CatalogResultPage> = withContext(Dispatchers.IO) {
        when (query) {
            is CatalogQuery.Search -> {
                val url = "https://hifi.odskyler.com/search/?s=${enc(query.query)}"
                val raw = getString(runtime, url).getOrElse {
                    return@withContext Result.failure(IllegalStateException("Tidal search endpoint unreachable (${it.message})"))
                }
                val root = runtime.json.parseToJsonElement(raw).jsonObject
                val arr = root["data"]?.jsonObject?.get("items")?.jsonArray ?: root["items"]?.jsonArray ?: JsonArray(emptyList())
                val items = arr.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val artist = obj["artist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                        ?: obj["artists"]?.jsonArray?.firstOrNull()?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val album = obj["album"]?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val coverId = obj["album"]?.jsonObject?.get("cover")?.jsonPrimitive?.contentOrNull
                    val art = coverId?.replace('-', '/')?.let { "https://resources.tidal.com/images/$it/320x320.jpg" }
                    CatalogItem(
                        CatalogItemKind.TRACK,
                        title,
                        listOf(artist, album).filter { it.isNotEmpty() }.joinToString(" · "),
                        "https://tidal.com/browse/track/$id",
                        art,
                    )
                }
                Result.success(CatalogResultPage(title = "Tidal: ${query.query}", items = items).validated())
            }
            is CatalogQuery.Open -> {
                val id = query.url.substringBefore("?").trimEnd('/').substringAfterLast('/')
                Result.success(
                    CatalogResultPage(
                        title = "Tidal Item $id",
                        items = if (query.url.contains("/track/")) {
                            listOf(CatalogItem(CatalogItemKind.TRACK, "Tidal Track $id", "Tidal", query.url))
                        } else {
                            emptyList()
                        },
                    ).validated(),
                )
            }
            is CatalogQuery.Home -> Result.failure(IllegalStateException("Tidal Home Feed is unavailable without an active session. Use Search instead."))
        }
    }

    suspend fun runTidalLookup(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = runEmbedTagFallback(runtime, request, callbacks, "Tidal")

    suspend fun qobuzCatalog(
        runtime: ExtensionRuntime,
        query: CatalogQuery,
        cursor: String?,
    ): Result<CatalogResultPage> = Result.failure(
        IllegalStateException("Qobuz catalog browsing requires a Qobuz web session. Paste a Qobuz link in Downloads or browse Deezer / Apple Music."),
    )

    suspend fun runQobuzLookup(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = runEmbedTagFallback(runtime, request, callbacks, "Qobuz")

    suspend fun ytMusicCatalog(
        runtime: ExtensionRuntime,
        query: CatalogQuery,
        cursor: String?,
    ): Result<CatalogResultPage> = Result.failure(
        IllegalStateException("YouTube Music catalog search is unavailable in standalone mode. Paste a YouTube Music link in Downloads to resolve."),
    )

    suspend fun amazonCatalog(
        runtime: ExtensionRuntime,
        query: CatalogQuery,
        cursor: String?,
    ): Result<CatalogResultPage> = Result.failure(
        IllegalStateException("Amazon Music catalog browsing requires an Amazon web session. Paste an Amazon Music link in Downloads."),
    )

    suspend fun runAmazonLookup(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
    ): Result<Unit> = runEmbedTagFallback(runtime, request, callbacks, "Amazon Music")

    /**
     * Fallback tag writer that uses Deezer's open metadata + cover art API when the service's
     * private web catalog endpoint isn't directly available without cookies.
     */
    private suspend fun runEmbedTagFallback(
        runtime: ExtensionRuntime,
        request: JobRunRequest,
        callbacks: JobCallbacks,
        serviceLabel: String,
    ): Result<Unit> {
        callbacks.onLog("$serviceLabel Web: matching track metadata and cover art")
        return runDeezerLookup(runtime, request, callbacks)
    }
}
