package app.flacora.android.engine

import android.content.Context
import app.flacora.android.core.AppPaths
import app.flacora.android.core.CatalogResultPage
import app.flacora.android.core.InstalledExtension
import app.flacora.android.core.ProtocolEvent
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class CancellationToken {
    private val cancelled = AtomicBoolean(false)
    fun cancel() { cancelled.set(true) }
    fun isCancelled(): Boolean = cancelled.get()
}

sealed class CatalogQuery {
    data class Open(val url: String) : CatalogQuery()
    data class Search(val query: String) : CatalogQuery()
    data object Home : CatalogQuery()
}

interface JobCallbacks {
    fun onEvent(event: ProtocolEvent)
    fun onLog(line: String)
}

data class JobRunRequest(
    val extension: InstalledExtension,
    val url: String,
    val lookupFile: File?,
    val outputDir: File,
    val dataDir: File,
    val optionValues: Map<String, String>,
    val monochromeAvailable: Boolean,
    val cancellation: CancellationToken,
)

class ExtensionRuntime(private val context: Context) {
    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", "Flacora/1.0.4 (Android; https://github.com/spotbye/Flacora)")
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    val webViewBridge: WebViewBridge by lazy { WebViewBridge(context) }

    val json = Json { ignoreUnknownKeys = true }

    suspend fun checkServices(paths: AppPaths, installed: InstalledExtension): Result<List<String>> {
        val id = installed.manifest.id
        return when (id) {
            "doubledouble", "lucida" -> {
                val status = StatusChecker.checkEndpoint(installed.manifest)
                if (status is app.flacora.android.core.ExtensionStatus.Offline) {
                    Result.failure(IllegalStateException(status.reason))
                } else {
                    Result.success(installed.manifest.services)
                }
            }
            "spotify-web", "musixmatch" -> {
                val status = StatusChecker.checkEndpoint(installed.manifest)
                if (status is app.flacora.android.core.ExtensionStatus.Offline) {
                    Result.failure(IllegalStateException(status.reason))
                } else {
                    Result.success(installed.manifest.services)
                }
            }
            else -> Result.success(installed.manifest.services)
        }
    }

    suspend fun runJob(request: JobRunRequest, callbacks: JobCallbacks): Result<Unit> {
        val id = request.extension.manifest.id
        return when (id) {
            "odesli" -> ResolverEngines.runOdesli(this, request, callbacks)
            "squigly" -> ResolverEngines.runSquigly(this, request, callbacks)
            "lrclib" -> LyricsEngines.runLrclib(this, request, callbacks)
            "betterlyrics" -> LyricsEngines.runBetterLyrics(this, request, callbacks)
            "lyricsplus" -> LyricsEngines.runLyricsPlus(this, request, callbacks)
            "lrc-red" -> LyricsEngines.runLrcRed(this, request, callbacks)
            "musicbrainz" -> CatalogMetadataEngines.runMusicBrainz(this, request, callbacks)
            "deezer-web" -> CatalogMetadataEngines.runDeezerLookup(this, request, callbacks)
            "tidal-web" -> CatalogMetadataEngines.runTidalLookup(this, request, callbacks)
            "qobuz-web" -> CatalogMetadataEngines.runQobuzLookup(this, request, callbacks)
            "spotify-web" -> CatalogMetadataEngines.runSpotifyLookup(this, request, callbacks)
            "amazon-web" -> CatalogMetadataEngines.runAmazonLookup(this, request, callbacks)
            "odskyler", "monochrome" -> DownloaderEngines.runTidalDownloader(this, request, callbacks)
            "flacdownloader" -> DownloaderEngines.runFlacDownloader(this, request, callbacks)
            "lucida" -> DownloaderEngines.runLucida(this, request, callbacks)
            "doubledouble" -> DownloaderEngines.runDoubleDouble(this, request, callbacks)
            "cyan-dl" -> DownloaderEngines.runCyanDl(this, request, callbacks)
            else -> Result.failure(
                IllegalStateException(
                    "Extension ${request.extension.manifest.name} has no compatible Android runtime.",
                ),
            )
        }
    }

    suspend fun runCatalog(
        installed: InstalledExtension,
        query: CatalogQuery,
        cursor: String?,
        cancellation: CancellationToken,
    ): Result<CatalogResultPage> {
        if (cancellation.isCancelled()) {
            return Result.failure(IllegalStateException("Cancelled"))
        }
        return when (installed.manifest.id) {
            "deezer-web" -> CatalogMetadataEngines.deezerCatalog(this, query, cursor)
            "apple-web" -> CatalogMetadataEngines.appleCatalog(this, query, cursor)
            "tidal-web" -> CatalogMetadataEngines.tidalCatalog(this, query, cursor)
            "qobuz-web" -> CatalogMetadataEngines.qobuzCatalog(this, query, cursor)
            "spotify-web" -> CatalogMetadataEngines.spotifyCatalog(this, query, cursor)
            "ytmusic-web" -> CatalogMetadataEngines.ytMusicCatalog(this, query, cursor)
            "amazon-web" -> CatalogMetadataEngines.amazonCatalog(this, query, cursor)
            else -> Result.failure(
                IllegalStateException("${installed.manifest.name} does not provide an Android catalog engine."),
            )
        }
    }
}
