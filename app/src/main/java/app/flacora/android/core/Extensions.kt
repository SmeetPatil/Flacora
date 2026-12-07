package app.flacora.android.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI

data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        return compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)
    }

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        fun parse(raw: String): SemVer? {
            val cleaned = raw.trim().removePrefix("v").removePrefix("V")
                .substringBefore('+').substringBefore('-')
            val parts = cleaned.split('.')
            if (parts.size != 3) return null
            val maj = parts[0].toIntOrNull() ?: return null
            val min = parts[1].toIntOrNull() ?: return null
            val pat = parts[2].toIntOrNull() ?: return null
            if (maj < 0 || min < 0 || pat < 0) return null
            return SemVer(maj, min, pat)
        }
    }
}

@Serializable
data class Choice(
    val value: String,
    val label: String,
)

@Serializable
data class ExtOption(
    val key: String,
    val label: String,
    val choices: List<Choice>,
    val default: String? = null,
    val args: List<String> = emptyList(),
) {
    fun defaultIndex(): Int {
        if (default == null) return 0
        val idx = choices.indexOfFirst { it.value == default }
        return if (idx >= 0) idx else 0
    }
}

@Serializable
enum class ExtensionKind {
    @SerialName("downloader") DOWNLOADER,
    @SerialName("resolver") RESOLVER,
    @SerialName("lyrics") LYRICS,
    @SerialName("metadata") METADATA;

    fun isLookup(): Boolean = this == LYRICS || this == METADATA

    fun label(): String = when (this) {
        DOWNLOADER -> "Downloader"
        RESOLVER -> "Link Resolver"
        LYRICS -> "Lyrics"
        METADATA -> "Metadata"
    }
}

@Serializable
data class Manifest(
    val id: String,
    val name: String,
    val version: String,
    val kind: ExtensionKind = ExtensionKind.DOWNLOADER,
    val description: String = "",
    val services: List<String> = emptyList(),
    val hosts: List<String> = emptyList(),
    val executable: Map<String, String> = emptyMap(),
    val args: List<String> = emptyList(),
    val catalog: Boolean = false,
    @SerialName("catalog_only") val catalogOnly: Boolean = false,
    @SerialName("writes_tags") val writesTags: Boolean = false,
    val status: List<String> = emptyList(),
    @SerialName("status_url") val statusUrl: String? = null,
    val options: List<ExtOption> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val browser: Boolean = false,
    val requires: List<String> = emptyList(),
) {
    fun supportsLookup(): Boolean = kind.isLookup() && !catalogOnly

    fun tagWriterUpdate(): String? {
        val needsVersion = writesTags ||
            Extensions.legacyWebId(id) != null ||
            Extensions.webReplacement(id) != null
        val parsed = SemVer.parse(version)
        return if (needsVersion && (parsed == null || parsed < Extensions.MIN_TAG_WRITER_VERSION)) {
            "Update $name to v${Extensions.MIN_TAG_WRITER_VERSION} or newer to tag FLAC files."
        } else {
            null
        }
    }

    fun canWriteTags(): Boolean = writesTags && tagWriterUpdate() == null
}

data class InstalledExtension(
    val manifest: Manifest,
    val dirPath: String,
    val isBuiltIn: Boolean = false,
)

object Extensions {
    val MIN_TAG_WRITER_VERSION = SemVer(1, 0, 1)

    private val jsonParser = Json { ignoreUnknownKeys = true }

    private val KNOWN_RANK = listOf(
        "flacdownloader", "odskyler", "cyan-dl", "lucida",
        "doubledouble", "monochrome", "zarz", "odesli", "squigly",
    )

    private val WEB_RENAMES = listOf(
        "spotify-metadata" to "spotify-web",
        "tidal-metadata" to "tidal-web",
        "deezer-metadata" to "deezer-web",
        "qobuz-metadata" to "qobuz-web",
        "amazon-metadata" to "amazon-web",
    )

    private val DISALLOWED_ENV_KEYS = setOf(
        "FLACORA_EVENTS", "FLACORA_HOME", "FLACORA_MONOCHROME",
        "PATH", "PATHEXT", "LD_PRELOAD", "LD_LIBRARY_PATH", "LD_AUDIT", "LD_DYNAMIC_WEAK",
        "DYLD_INSERT_LIBRARIES", "DYLD_LIBRARY_PATH", "DYLD_FRAMEWORK_PATH", "DYLD_FORCE_FLAT_NAMESPACE",
        "PYTHONSTARTUP", "PYTHONPATH", "NODE_OPTIONS", "JAVA_TOOL_OPTIONS",
        "BASH_ENV", "ENV", "SSL_CERT_FILE", "SSL_CERT_DIR",
        "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "NO_PROXY",
    )

    fun rank(id: String): Int {
        val idx = KNOWN_RANK.indexOf(id)
        return if (idx >= 0) idx else Int.MAX_VALUE
    }

    fun legacyWebId(newId: String): String? = WEB_RENAMES.firstOrNull { it.second == newId }?.first
    fun webReplacement(oldId: String): String? = WEB_RENAMES.firstOrNull { it.first == oldId }?.second

    fun parseManifest(rawJson: String): Result<Manifest> {
        val parsed = try {
            jsonParser.decodeFromString<Manifest>(rawJson)
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException("Invalid extension.json: ${e.message}"))
        }
        validId(parsed.id).onFailure { return Result.failure(it) }
        if (!parsed.kind.isLookup() && parsed.hosts.isEmpty()) {
            return Result.failure(IllegalArgumentException("extension.json lists no hosts"))
        }
        if (parsed.catalog && (parsed.kind != ExtensionKind.METADATA || parsed.hosts.isEmpty())) {
            return Result.failure(IllegalArgumentException("Catalog extensions must be metadata providers with hosts"))
        }
        if (parsed.catalogOnly && (!parsed.catalog || parsed.writesTags)) {
            return Result.failure(IllegalArgumentException("Catalog-only extensions must provide a catalog without a tag writer"))
        }
        if (parsed.writesTags && parsed.kind != ExtensionKind.METADATA) {
            return Result.failure(IllegalArgumentException("Tag writers must be metadata providers"))
        }
        if (parsed.statusUrl != null && httpsStatusUrl(parsed.statusUrl) == null) {
            return Result.failure(IllegalArgumentException("extension.json status_url must be an HTTPS URL without credentials or a fragment"))
        }
        val inputPlaceholder = if (parsed.kind.isLookup()) "{file}" else "{url}"
        if (!parsed.catalogOnly && parsed.args.none { it.contains(inputPlaceholder) }) {
            return Result.failure(IllegalArgumentException("extension.json args never pass $inputPlaceholder"))
        }
        for (path in parsed.executable.values) {
            if (!isSafeRelativePath(path)) {
                return Result.failure(IllegalArgumentException("extension.json executable must stay inside the extension"))
            }
        }
        for (key in parsed.env.keys) {
            if (isDisallowedEnvKey(key)) {
                return Result.failure(IllegalArgumentException("extension.json env cannot override $key"))
            }
        }
        val seenKeys = mutableSetOf<String>()
        for (opt in parsed.options) {
            if (opt.key.trim().isEmpty() || !seenKeys.add(opt.key)) {
                return Result.failure(IllegalArgumentException("extension.json options must have unique non-empty keys"))
            }
            if (opt.choices.isEmpty()) {
                return Result.failure(IllegalArgumentException("extension.json option \"${opt.key}\" has no choices"))
            }
        }
        for (host in parsed.hosts) {
            if (!isValidManifestHost(host)) {
                return Result.failure(IllegalArgumentException("extension.json contains an invalid host: \"$host\""))
            }
        }
        val cleaned = parsed.copy(
            hosts = parsed.hosts.filterNot { Services.isExcludedHost(it) },
            services = parsed.services.filterNot { Services.isExcludedService(it) },
        )
        return Result.success(cleaned)
    }

    fun isValidManifestHost(host: String): Boolean {
        val trimmed = host.trim()
        return trimmed.isNotEmpty() &&
            trimmed == host &&
            trimmed.contains('.') &&
            !trimmed.startsWith('.') &&
            !trimmed.endsWith('.') &&
            !trimmed.contains("..") &&
            trimmed.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '-' }
    }

    fun isSafeRelativePath(value: String): Boolean {
        if (value.isEmpty() || value.startsWith('/') || value.startsWith('\\') || value.contains(':') || value.contains('\u0000')) {
            return false
        }
        val parts = value.split('/', '\\')
        return parts.isNotEmpty() && parts.all { it.isNotEmpty() && it != "." && it != ".." }
    }

    fun isDisallowedEnvKey(key: String): Boolean = key.uppercase() in DISALLOWED_ENV_KEYS

    fun validId(id: String): Result<Unit> {
        val ok = id.isNotEmpty() && id.length <= 48 &&
            id.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
        return if (ok) Result.success(Unit)
        else Result.failure(IllegalArgumentException("Invalid extension id: \"$id\""))
    }

    fun urlHost(input: String): String? {
        val uri = Services.parseHttpUrl(input) ?: return null
        val host = uri.host?.trimEnd('.') ?: return null
        return if (host.isNotEmpty() && host.contains('.')) host.lowercase() else null
    }

    fun hostMatches(hosts: List<String>, host: String): Boolean {
        return hosts.any { h ->
            host.equals(h, ignoreCase = true) ||
                (host.length > h.length &&
                    host[host.length - h.length - 1] == '.' &&
                    host.regionMatches(host.length - h.length, h, 0, h.length, ignoreCase = true))
        }
    }

    fun statusUrl(manifest: Manifest): String? {
        manifest.statusUrl?.let { return httpsStatusUrl(it) }
        val id = webReplacement(manifest.id) ?: manifest.id
        val endpoint = when (id) {
            "betterlyrics" -> "https://api.betterlyrics.org/health"
            "cyan-dl" -> "https://cyan-dl.pages.dev/version.json"
            "deezer-web" -> "https://api.deezer.com/track/3412534581"
            "flacdownloader" -> "https://flacdownloader.com/api/qobuz/track?url=https%3A%2F%2Fopen.qobuz.com%2Ftrack%2F342213756"
            "lrc-red" -> "https://lrc.red/search.json?q=Never%20Gonna%20Give%20You%20Up%20Rick%20Astley"
            "lrclib" -> "https://lrclib.net/api/get?track_name=Never%20Gonna%20Give%20You%20Up&artist_name=Rick%20Astley"
            "lyricsplus" -> "https://lyricsplus.binimum.org/health"
            "monochrome" -> "https://tracks.monochrome.st/search/tracks?q=Golden&limit=1"
            "musicbrainz" -> "https://musicbrainz.org/ws/2/isrc/USUM71703861?fmt=json"
            "odesli" -> "https://song.link/s/1CPZ5BxNNd0n0nF4Orb9JS"
            "odskyler" -> "https://hifi.odskyler.com/"
            "qobuz-web" -> "https://open.qobuz.com/track/342213756"
            "spotify-web" -> "https://open.spotify.com/embed/track/1CPZ5BxNNd0n0nF4Orb9JS"
            "squigly" -> "https://squigly.link/api/resolve/f99fhc"
            "tidal-web" -> "https://embed.tidal.com/tracks/441821360"
            "apple-web" -> "https://itunes.apple.com/lookup?id=1441133277"
            "ytmusic-web" -> "https://music.youtube.com/"
            "amazon-web" -> "https://music.amazon.com/"
            else -> {
                val domain = manifest.description.trim().removePrefix("https://").removePrefix("http://")
                if (!domain.contains('.') || domain.any { it in charArrayOf('/', '?', '#', '@', ':', '\\') }) {
                    return null
                }
                "https://$domain/"
            }
        }
        return httpsStatusUrl(endpoint)
    }

    fun siteUrl(description: String): String? {
        val domain = description.trim().removePrefix("https://").removePrefix("http://")
        if (!domain.contains('.') || domain.any { it in charArrayOf('/', '?', '#', '@', ':', '\\') }) {
            return null
        }
        return if (httpsStatusUrl("https://$domain/") != null) "https://$domain" else null
    }

    fun httpsStatusUrl(value: String): String? {
        return try {
            val uri = URI(value)
            if (uri.scheme?.lowercase() != "https") return null
            if (uri.host.isNullOrEmpty()) return null
            if (!uri.userInfo.isNullOrEmpty()) return null
            if (uri.fragment != null) return null
            value
        } catch (_: Exception) {
            null
        }
    }
}
