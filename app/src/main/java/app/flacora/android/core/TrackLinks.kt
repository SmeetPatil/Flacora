package app.flacora.android.core

import java.net.URI

object TrackLinks {
    private val COLLECTION_KINDS = setOf("album", "albums", "playlist", "playlists", "artist", "artists")

    fun isCollection(url: URI): Boolean {
        val host = url.host?.lowercase()?.trimEnd('.') ?: return false
        val segments = (url.rawPath ?: "").split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return false
        val first = segments[0]

        return when {
            host == "open.spotify.com" -> {
                var idx = 0
                while (idx < segments.size) {
                    val part = segments[idx]
                    when {
                        part.startsWith("intl-") || part == "embed" -> idx++
                        part == "user" -> idx += 2
                        else -> break
                    }
                }
                collectionKind(segments.getOrNull(idx))
            }
            hostIs(host, "tidal.com") -> {
                val kind = if (first == "browse") segments.getOrNull(1) else first
                collectionKind(kind)
            }
            hostIs(host, "deezer.com") -> {
                val kind = if (isLocale(first)) segments.getOrNull(1) else first
                collectionKind(kind)
            }
            host in listOf("music.apple.com", "itunes.apple.com", "geo.music.apple.com") -> {
                val kind = if (isLocale(first)) segments.getOrNull(1) else first
                if (kind == "album") {
                    !hasNumericQueryParam(url.rawQuery, "i")
                } else {
                    collectionKind(kind)
                }
            }
            Services.AMAZON_HOSTS.contains(host) -> when (first) {
                "album", "albums" -> amazonTrackId(url.rawQuery) == null
                "user-playlists" -> true
                else -> collectionKind(first)
            }
            hostIs(host, "youtube.com") -> {
                first in setOf("playlist", "channel", "user", "c") || first.startsWith("@")
            }
            else -> hostIs(host, "bandcamp.com") && first == "album"
        }
    }

    fun isCatalogUrl(value: String): Boolean {
        val url = validHttpsUrl(value) ?: return false
        if (isCollection(url)) return true
        val host = url.host?.lowercase()?.trimEnd('.') ?: return false
        val path = (url.rawPath ?: "").trimEnd('/')
        val segments = path.split('/').filter { it.isNotEmpty() }

        if (host == "music.youtube.com") {
            return path in setOf("", "/home", "/explore", "/search") || path.startsWith("/browse/")
        }
        if (host in setOf("music.apple.com", "geo.music.apple.com", "itunes.apple.com")) {
            val first = segments.firstOrNull()
            val route = if (first != null && isLocale(first)) segments.getOrNull(1) else first
            return route == null || route in setOf("browse", "home", "new", "search")
        }
        val browseHost = (listOf("open.spotify.com", "tidal.com", "deezer.com", "qobuz.com") + Services.AMAZON_HOSTS)
            .any { domain -> host == domain || host.endsWith(".$domain") }
        if (browseHost && (path in setOf("", "/browse", "/home") || segments.any { it in setOf("search", "user-playlists") })) {
            return true
        }
        if (!(host == "qobuz.com" || host.endsWith(".qobuz.com"))) return false
        val fragment = url.rawFragment
        val hasTrack = !fragment.isNullOrEmpty() && fragment.all { it.isDigit() }
        return !hasTrack && segments.any { it in setOf("album", "playlist", "playlists", "artist", "interpreter") }
    }

    fun validHttpsUrl(value: String): URI? {
        return try {
            val uri = URI(value.trim())
            if (uri.scheme?.lowercase() != "https") return null
            if (!uri.userInfo.isNullOrEmpty()) return null
            if (uri.port != -1) return null
            if (uri.host.isNullOrEmpty()) return null
            uri
        } catch (_: Exception) {
            null
        }
    }

    private fun amazonTrackId(rawQuery: String?): String? {
        return queryPairs(rawQuery).firstOrNull { (k, v) ->
            k == "trackAsin" && v.length == 10 && v.all { it.isLetterOrDigit() }
        }?.second
    }

    private fun hasNumericQueryParam(rawQuery: String?, key: String): Boolean {
        return queryPairs(rawQuery).any { (k, v) ->
            k == key && v.isNotEmpty() && v.all { it.isDigit() }
        }
    }

    private fun queryPairs(rawQuery: String?): List<Pair<String, String>> {
        if (rawQuery.isNullOrEmpty()) return emptyList()
        return rawQuery.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null else pair.substring(0, idx) to pair.substring(idx + 1)
        }
    }

    private fun hostIs(host: String, domain: String): Boolean {
        return host == domain || host.endsWith(".$domain")
    }

    private fun isLocale(part: String): Boolean {
        return part.length == 2 && part.all { it in 'a'..'z' || it in 'A'..'Z' }
    }

    private fun collectionKind(kind: String?): Boolean {
        return kind != null && kind in COLLECTION_KINDS
    }
}
