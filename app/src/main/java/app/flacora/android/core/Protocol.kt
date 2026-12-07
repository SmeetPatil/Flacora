package app.flacora.android.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI

@Serializable
enum class CatalogItemKind {
    @kotlinx.serialization.SerialName("track") TRACK,
    @kotlinx.serialization.SerialName("album") ALBUM,
    @kotlinx.serialization.SerialName("playlist") PLAYLIST,
    @kotlinx.serialization.SerialName("artist") ARTIST;

    fun label(): String = when (this) {
        TRACK -> "Track"
        ALBUM -> "Album"
        PLAYLIST -> "Playlist"
        ARTIST -> "Artist"
    }

    fun plural(): String = when (this) {
        TRACK -> "Tracks"
        ALBUM -> "Albums"
        PLAYLIST -> "Playlists"
        ARTIST -> "Artists"
    }
}

@Serializable
data class CatalogItem(
    val kind: CatalogItemKind,
    val title: String,
    val detail: String = "",
    val url: String,
    val artwork: String? = null,
)

@Serializable
data class FeedSection(
    val title: String,
    val urls: List<String>,
)

@Serializable
data class CatalogResultPage(
    val title: String,
    val note: String = "",
    val items: List<CatalogItem> = emptyList(),
    val next: String? = null,
    val artwork: String? = null,
    val sections: List<FeedSection> = emptyList(),
) {
    fun validated(): CatalogResultPage {
        val seenItems = mutableSetOf<String>()
        val cleanItems = items.filter {
            it.title.trim().isNotEmpty() && TrackLinks.validHttpsUrl(it.url) != null && seenItems.add(it.url)
        }.take(250)
        val itemUrls = cleanItems.map { it.url }.toSet()
        val cleanSections = sections.take(32).mapNotNull { section ->
            if (section.title.trim().isEmpty()) return@mapNotNull null
            val seenSection = mutableSetOf<String>()
            val urls = section.urls.filter { it in itemUrls && seenSection.add(it) }
            if (urls.isEmpty()) null else section.copy(urls = urls)
        }
        return copy(items = cleanItems, sections = cleanSections)
    }

    fun append(other: CatalogResultPage): CatalogResultPage {
        val seen = items.map { it.url }.toMutableSet()
        val room = (1000 - items.size).coerceAtLeast(0)
        val mergedItems = items + other.items.filter { seen.add(it.url) }.take(room)
        val mergedNext = if (mergedItems.size >= 1000) null else other.next
        val mergedSections = sections.toMutableList()
        for (sec in other.sections) {
            val existingIdx = mergedSections.indexOfFirst { it.title == sec.title }
            if (existingIdx >= 0) {
                val cur = mergedSections[existingIdx]
                mergedSections[existingIdx] = cur.copy(urls = cur.urls + sec.urls)
            } else {
                mergedSections.add(sec)
            }
        }
        val itemUrls = mergedItems.map { it.url }.toSet()
        val validSections = mergedSections.take(32).mapNotNull { sec ->
            if (sec.title.trim().isEmpty()) return@mapNotNull null
            val seenUrl = mutableSetOf<String>()
            val urls = sec.urls.filter { it in itemUrls && seenUrl.add(it) }
            if (urls.isEmpty()) null else sec.copy(urls = urls)
        }
        return copy(
            items = mergedItems,
            next = mergedNext,
            note = other.note,
            sections = validSections,
        )
    }
}

sealed class ProtocolEvent {
    data class Track(
        val title: String,
        val artist: String,
        val album: String,
        val cover: String?,
    ) : ProtocolEvent()

    data class Quality(val text: String) : ProtocolEvent()
    data class Stage(val text: String) : ProtocolEvent()
    data class Progress(val value: Float) : ProtocolEvent()
    data class Saved(val path: String) : ProtocolEvent()
    data class Links(val links: List<Pair<String, String>>) : ProtocolEvent()
    data class ServicesList(val services: List<String>) : ProtocolEvent()
    data class Catalog(val page: CatalogResultPage) : ProtocolEvent()
}

object Protocol {
    const val PREFIX = "@flacora "
    private val json = Json { ignoreUnknownKeys = true }

    private fun httpsUrl(value: String?): String? {
        if (value == null) return null
        val trimmed = value.trim()
        return try {
            val uri = URI(trimmed)
            if (uri.scheme?.lowercase() == "https" && !uri.host.isNullOrEmpty() && uri.userInfo.isNullOrEmpty()) {
                trimmed
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun parse(line: String): ProtocolEvent? {
        if (!line.startsWith(PREFIX)) return null
        val raw = line.removePrefix(PREFIX)
        val obj = try {
            json.parseToJsonElement(raw).jsonObject
        } catch (_: Exception) {
            return null
        }
        fun text(key: String): String = obj[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        fun nonEmpty(key: String): String? = text(key).takeIf { it.isNotEmpty() }

        return when (obj["event"]?.jsonPrimitive?.contentOrNull) {
            "track" -> ProtocolEvent.Track(
                title = text("title"),
                artist = text("artist"),
                album = text("album"),
                cover = httpsUrl(obj["cover"]?.jsonPrimitive?.contentOrNull),
            )
            "quality" -> ProtocolEvent.Quality(nonEmpty("text") ?: return null)
            "stage" -> ProtocolEvent.Stage(nonEmpty("text") ?: return null)
            "progress" -> {
                val value = obj["value"]?.jsonPrimitive?.doubleOrNull ?: return null
                ProtocolEvent.Progress(value.coerceIn(0.0, 1.0).toFloat())
            }
            "saved" -> ProtocolEvent.Saved(nonEmpty("path") ?: return null)
            "links" -> {
                val linksObj = obj["links"] as? JsonObject ?: return null
                val list = linksObj.entries.mapNotNull { (service, elem) ->
                    val url = httpsUrl(elem.jsonPrimitive.contentOrNull) ?: return@mapNotNull null
                    val excluded = Services.isExcludedService(service) ||
                        Extensions.urlHost(url)?.let { Services.isExcludedHost(it) } == true
                    if (excluded) null else service to url
                }
                ProtocolEvent.Links(list)
            }
            "services" -> {
                val arr = obj["services"] as? JsonArray ?: return null
                val list = arr.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                    .filter { it.isNotEmpty() && !Services.isExcludedService(it) }
                ProtocolEvent.ServicesList(list)
            }
            "catalog" -> {
                val pageElem = obj["page"] ?: return null
                val page = try {
                    json.decodeFromJsonElement(CatalogResultPage.serializer(), pageElem).validated()
                } catch (_: Exception) {
                    return null
                }
                ProtocolEvent.Catalog(page)
            }
            else -> null
        }
    }

    fun savedLine(line: String): String? {
        if (!line.startsWith("Saved ")) return null
        val rest = line.removePrefix("Saved ").trim()
        val path = if (rest.endsWith(")")) {
            val idx = rest.lastIndexOf(" (")
            if (idx >= 0) rest.substring(0, idx).trim() else rest
        } else {
            rest
        }
        return path.takeIf { it.isNotEmpty() }
    }

    fun errorLine(line: String): String? {
        return if (line.startsWith("Error: ")) line.removePrefix("Error: ") else null
    }
}
