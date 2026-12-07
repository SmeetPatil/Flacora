package app.flacora.android.core

import java.net.URI

data class MusicService(
    val key: String,
    val name: String,
    val hosts: List<String>,
) {
    val primaryHost: String get() = hosts.first()
}

object Services {
    val AMAZON_HOSTS: List<String> = listOf(
        "music.amazon.com",
        "music.amazon.co.uk",
        "music.amazon.de",
        "music.amazon.co.jp",
        "music.amazon.fr",
        "music.amazon.it",
        "music.amazon.es",
        "music.amazon.ca",
        "music.amazon.com.au",
        "music.amazon.com.br",
        "music.amazon.com.mx",
        "music.amazon.in",
    )

    val SERVICES: List<MusicService> = listOf(
        MusicService("qobuz", "Qobuz", listOf("qobuz.com")),
        MusicService("tidal", "Tidal", listOf("tidal.com")),
        MusicService("deezer", "Deezer", listOf("deezer.com", "deezer.page.link")),
        MusicService("amazon", "Amazon Music", AMAZON_HOSTS),
        MusicService("monochrome", "Monochrome", listOf("monochrome.st")),
        MusicService("spotify", "Spotify", listOf("open.spotify.com", "spotify.link")),
        MusicService("apple", "Apple Music", listOf("music.apple.com", "geo.music.apple.com", "itunes.apple.com")),
        MusicService("youtube-music", "YouTube Music", listOf("music.youtube.com")),
        MusicService("youtube", "YouTube", listOf("youtube.com", "youtu.be")),
    )

    const val PRIMARY_DOWNLOAD_COUNT = 4

    private val EXCLUDED_HOSTS = listOf("music.yandex.ru", "music.yandex.com", "pandora.com")
    private val EXCLUDED_SERVICES = listOf("yandex", "Yandex Music", "Pandora")

    fun isExcludedHost(host: String): Boolean {
        return Extensions.hostMatches(EXCLUDED_HOSTS, host.trimEnd('.'))
    }

    fun isExcludedService(name: String): Boolean {
        val trimmed = name.trim()
        return EXCLUDED_SERVICES.any { it.equals(trimmed, ignoreCase = true) }
    }

    fun detect(host: String): MusicService? {
        return SERVICES.firstOrNull { Extensions.hostMatches(it.hosts, host) }
    }

    fun byName(name: String): MusicService? {
        return SERVICES.firstOrNull { it.name.equals(name, ignoreCase = true) || it.key == name }
    }

    fun parseHttpUrl(input: String): URI? {
        return try {
            val uri = URI(input.trim())
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "https" && scheme != "http") return null
            if (!uri.userInfo.isNullOrEmpty()) return null
            val host = uri.host ?: return null
            if (host.isEmpty()) return null
            uri
        } catch (_: Exception) {
            null
        }
    }
}
