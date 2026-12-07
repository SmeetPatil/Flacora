package app.flacora.android.engine

import app.flacora.android.core.AppPaths
import app.flacora.android.core.ExtensionStatus
import app.flacora.android.core.Extensions
import app.flacora.android.core.InstalledExtension
import app.flacora.android.core.Manifest
import app.flacora.android.core.Protocol
import app.flacora.android.core.ProtocolEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

object StatusChecker {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MUSICBRAINZ_INTERVAL_MS = 1100L
    private val mbLock = Any()
    private var mbNextAllowedMs = 0L

    val statusHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", "Flacora/1.0.4 (https://github.com/spotbye/Flacora)")
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    suspend fun checkStatus(
        paths: AppPaths,
        installed: InstalledExtension,
        runtime: ExtensionRuntime,
    ): ExtensionStatus {
        val manifest = installed.manifest
        if (manifest.status.isEmpty()) {
            return checkEndpoint(manifest)
        }
        return runtime.checkServices(paths, installed).fold(
            onSuccess = { ExtensionStatus.Services(it) },
            onFailure = { ExtensionStatus.Unknown(it.message ?: "Status check failed.") },
        )
    }

    fun checkEndpoint(manifest: Manifest): ExtensionStatus {
        val url = Extensions.statusUrl(manifest)
            ?: return ExtensionStatus.Unknown("This extension does not declare a status endpoint.")
        val builtIn = if (manifest.statusUrl == null) manifest.id else null

        val response = try {
            val builder = Request.Builder().url(url)
            if (builtIn == "musicbrainz") {
                builder.header("Accept", "application/json")
                musicbrainzRequest(builder.build())
            } else {
                statusHttpClient.newCall(builder.build()).execute()
            }
        } catch (e: SocketTimeoutException) {
            return ExtensionStatus.Offline("The status endpoint timed out.")
        } catch (e: InterruptedIOException) {
            return ExtensionStatus.Offline("The status endpoint timed out.")
        } catch (e: ConnectException) {
            return ExtensionStatus.Offline("Could not reach the status endpoint.")
        } catch (_: Exception) {
            return ExtensionStatus.Unknown("Could not complete the status request.")
        }

        return response.use { resp ->
            val code = resp.code
            if (builtIn == "musicbrainz" && (code == 429 || code == 503)) {
                return ExtensionStatus.Unknown("MusicBrainz is busy or rate limiting requests (HTTP $code).")
            }
            if (!resp.isSuccessful) {
                val reason = "The status endpoint returned HTTP $code."
                return if (code in 500..599) ExtensionStatus.Offline(reason) else ExtensionStatus.Unknown(reason)
            }
            if (builtIn in setOf("betterlyrics", "lyricsplus", "musicbrainz")) {
                val body = runCatching { resp.body?.string()?.take(64 * 1024) }.getOrNull()
                    ?: return ExtensionStatus.Unknown("The endpoint did not return the expected result.")
                reportedHealth(builtIn!!, body)
                    ?: ExtensionStatus.Unknown("The endpoint did not return the expected result.")
            } else {
                ExtensionStatus.Online
            }
        }
    }

    private fun reportedHealth(id: String, body: String): ExtensionStatus? {
        return try {
            val obj = json.parseToJsonElement(body).jsonObject
            if (id == "musicbrainz") {
                val recordings = obj["recordings"]?.jsonArray ?: return null
                val ok = recordings.any { it.jsonObject["id"]?.jsonPrimitive?.content?.isNotEmpty() == true }
                return if (ok) ExtensionStatus.Online else null
            }
            when (obj["status"]?.jsonPrimitive?.content) {
                "ok" -> ExtensionStatus.Online
                "degraded" -> ExtensionStatus.Degraded
                "unhealthy" -> ExtensionStatus.Offline("The endpoint reports a service outage.")
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun musicbrainzRequest(request: Request): Response {
        val resp = sendMusicBrainz(request)
        if (resp.code == 429 || resp.code == 503) {
            val retryAfter = resp.header("Retry-After")
            val delayMs = retryAfterDelayMs(retryAfter)
            if (delayMs != null) {
                resp.close()
                Thread.sleep(delayMs)
                return sendMusicBrainz(request)
            }
        }
        return resp
    }

    private fun retryAfterDelayMs(retryAfter: String?): Long? {
        val delay = retryAfter?.toLongOrNull()?.times(1000L)
            ?: retryAfter?.let {
                runCatching {
                    val instant = ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
                    (instant.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0L)
                }.getOrNull()
            }
            ?: 3000L
        return if (delay <= 8000L) delay.coerceAtLeast(MUSICBRAINZ_INTERVAL_MS) else null
    }

    private fun sendMusicBrainz(request: Request): Response {
        val waitMs = synchronized(mbLock) {
            val now = System.currentTimeMillis()
            val start = maxOf(now, mbNextAllowedMs)
            mbNextAllowedMs = start + MUSICBRAINZ_INTERVAL_MS
            start - now
        }
        if (waitMs > 0) Thread.sleep(waitMs)
        return statusHttpClient.newCall(request).execute()
    }
}
