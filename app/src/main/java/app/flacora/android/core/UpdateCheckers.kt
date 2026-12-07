package app.flacora.android.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

data class AppRelease(
    val version: SemVer,
    val url: String,
)

enum class ExtensionUpdateCheckState {
    IDLE,
    CHECKING,
    READY,
    FAILED,
}

@Serializable
private data class GitHubReleaseJson(
    @SerialName("tag_name") val tagName: String,
)

@Serializable
private data class ExtensionUpdatesFeedJson(
    @SerialName("schema_version") val schemaVersion: Int,
    val extensions: Map<String, ExtensionVersionEntry> = emptyMap(),
)

@Serializable
private data class ExtensionVersionEntry(
    val version: String,
)

object UpdateCheckers {
    const val CURRENT_VERSION = "1.0.4"
    private const val LATEST_RELEASE = "https://api.github.com/repos/spotbye/Flacora/releases/latest"
    private const val RELEASE_PAGE = "https://github.com/spotbye/Flacora/releases/tag"
    private const val EXTENSION_FEED_URL =
        "https://gist.githubusercontent.com/afkarxyz/62556be30c357c1e8cf02e8c546ea059/raw/extension-updates.json"
    private const val MAX_RESPONSE_BYTES = 1024 * 1024
    private const val MAX_FEED_BYTES = 128 * 1024

    private val json = Json { ignoreUnknownKeys = true }

    fun checkAppUpdate(client: OkHttpClient, endpoint: String = LATEST_RELEASE): Result<AppRelease?> {
        return try {
            val req = Request.Builder()
                .url(endpoint)
                .header("Accept", "application/vnd.github+json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 404) return Result.success(null)
                if (!resp.isSuccessful) {
                    return Result.failure(IllegalStateException("GitHub returned HTTP ${resp.code}. Try again later."))
                }
                val bytes = resp.body?.bytes()
                    ?: return Result.failure(IllegalStateException("Could not read the GitHub release."))
                if (bytes.size > MAX_RESPONSE_BYTES) {
                    return Result.failure(IllegalStateException("GitHub's release response was too large."))
                }
                val parsed = json.decodeFromString<GitHubReleaseJson>(bytes.toString(Charsets.UTF_8))
                fromTag(parsed.tagName)
            }
        } catch (_: kotlinx.serialization.SerializationException) {
            Result.failure(IllegalStateException("GitHub returned invalid release information."))
        } catch (_: Exception) {
            Result.failure(IllegalStateException("Could not reach GitHub. Try again."))
        }
    }

    fun fromTag(tag: String, currentVersion: String = CURRENT_VERSION): Result<AppRelease?> {
        val cleaned = tag.trim()
        val version = SemVer.parse(cleaned)
            ?: return Result.failure(IllegalArgumentException("GitHub's release tag is not a valid version."))
        val installed = SemVer.parse(currentVersion)
            ?: return Result.failure(IllegalStateException("Invalid installed version"))
        if (version <= installed) return Result.success(null)
        val encodedTag = URLEncoder.encode(cleaned, "UTF-8").replace("+", "%20")
        return Result.success(AppRelease(version = version, url = "$RELEASE_PAGE/$encodedTag"))
    }

    fun checkExtensionUpdates(client: OkHttpClient, endpoint: String = EXTENSION_FEED_URL): Result<Map<String, SemVer>> {
        return try {
            val req = Request.Builder()
                .url(endpoint)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return Result.failure(IllegalStateException("The extension version feed returned HTTP ${resp.code}."))
                }
                val bytes = resp.body?.bytes()
                    ?: return Result.failure(IllegalStateException("Could not read extension versions."))
                if (bytes.size > MAX_FEED_BYTES) {
                    return Result.failure(IllegalStateException("The extension version feed was too large."))
                }
                parseExtensionFeed(bytes)
            }
        } catch (_: Exception) {
            Result.failure(IllegalStateException("Could not reach the extension version feed."))
        }
    }

    fun parseExtensionFeed(bytes: ByteArray): Result<Map<String, SemVer>> {
        val feed = try {
            json.decodeFromString<ExtensionUpdatesFeedJson>(bytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            return Result.failure(IllegalArgumentException("The extension version feed is invalid."))
        }
        if (feed.schemaVersion != 1) {
            return Result.failure(IllegalArgumentException("The extension version feed uses an unsupported format."))
        }
        val versions = mutableMapOf<String, SemVer>()
        var firstError: Throwable? = null
        for ((id, entry) in feed.extensions) {
            val idCheck = Extensions.validId(id)
            if (idCheck.isFailure) {
                if (firstError == null) firstError = idCheck.exceptionOrNull()
                continue
            }
            val parsed = SemVer.parse(entry.version)
            if (parsed != null) {
                versions[id] = parsed
            } else if (firstError == null) {
                firstError = IllegalArgumentException("Invalid version for extension $id.")
            }
        }
        if (feed.extensions.isNotEmpty() && versions.isEmpty() && firstError != null) {
            return Result.failure(firstError)
        }
        return Result.success(versions)
    }

    fun newer(versions: Map<String, SemVer>, id: String, installed: String): SemVer? {
        val latest = versions[id] ?: return null
        val cur = SemVer.parse(installed) ?: return null
        return if (latest > cur) latest else null
    }
}
