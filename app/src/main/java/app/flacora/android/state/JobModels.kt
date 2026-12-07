package app.flacora.android.state

import app.flacora.android.core.InstalledExtension
import app.flacora.android.core.MusicService
import app.flacora.android.core.OutputLayout
import app.flacora.android.core.OutputSecurity
import app.flacora.android.core.Protocol
import app.flacora.android.core.ProtocolEvent
import app.flacora.android.core.Services
import app.flacora.android.core.Extensions
import app.flacora.android.engine.CancellationToken
import java.io.File

sealed class JobStatus {
    data object Queued : JobStatus()
    data object Running : JobStatus()
    data object Choosing : JobStatus()
    data object Done : JobStatus()
    data class Failed(val reason: String) : JobStatus()
    data object Cancelled : JobStatus()
}

data class ResolverChoice(
    val service: MusicService,
    val url: String,
    val downloaderId: String,
    val downloaderName: String,
)

data class DownloadJob(
    val id: Long,
    val url: String,
    val lookupFile: String? = null,
    val service: MusicService? = null,
    val extension: InstalledExtension,
    val picks: List<Int> = emptyList(),
    val outputDir: String,
    val layout: OutputLayout,
    val autoTag: Boolean = false,
    val stagingDir: File? = null,
    val status: JobStatus = JobStatus.Queued,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val quality: String? = null,
    val stage: String? = null,
    val progress: Float? = null,
    val cover: String? = null,
    val log: List<String> = emptyList(),
    val saved: List<String> = emptyList(),
    val fallbackSaved: List<String> = emptyList(),
    val showLog: Boolean = false,
    val cancelling: Boolean = false,
    val finished: Long? = null,
    val links: List<Pair<String, String>> = emptyList(),
    val choices: List<ResolverChoice> = emptyList(),
    val batchService: MusicService? = null,
    val resolved: Pair<String, MusicService?>? = null,
    val cancellation: CancellationToken? = null,
) {
    val isRunning: Boolean get() = status == JobStatus.Running
    val isFinished: Boolean get() = status is JobStatus.Done || status is JobStatus.Failed || status is JobStatus.Cancelled
    val isActive: Boolean get() = status == JobStatus.Queued || status == JobStatus.Running || status == JobStatus.Choosing

    fun mainFile(): String? {
        return saved.firstOrNull { OutputSecurity.isAudioFile(it) } ?: saved.firstOrNull()
    }
}

object JobRules {
    const val LOG_LIMIT = 400

    fun validateSavedFiles(
        baseDir: File?,
        files: List<String>,
        enforceContainment: Boolean,
    ): Result<List<String>> {
        val baseCanon = if (enforceContainment) {
            baseDir?.takeIf { it.exists() }?.canonicalFile
                ?: return Result.failure(IllegalStateException("The output folder could not be resolved"))
        } else {
            null
        }
        val validated = mutableListOf<String>()
        for (raw in files) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.contains('\u0000')) continue
            val path = File(trimmed)
            if (!OutputSecurity.isSafeOpenFile(path)) {
                return Result.failure(IllegalStateException("The extension reported an unsupported file type"))
            }
            if (baseCanon != null) {
                val resolved = try {
                    (if (path.isAbsolute) path else File(baseCanon, trimmed)).canonicalFile
                } catch (_: Exception) {
                    return Result.failure(IllegalStateException("The extension reported a missing saved file"))
                }
                if (!resolved.isFile || !resolved.path.startsWith(baseCanon.path + File.separator)) {
                    return Result.failure(IllegalStateException("The extension reported a file outside its output folder"))
                }
                if (!OutputSecurity.isSafeOpenFile(resolved)) {
                    return Result.failure(IllegalStateException("The extension reported an unsupported file type"))
                }
                val cleaned = resolved.absolutePath
                if (cleaned !in validated) validated.add(cleaned)
            } else if (trimmed !in validated) {
                validated.add(trimmed)
            }
        }
        if (validated.isEmpty()) {
            return Result.failure(IllegalStateException("The extension did not report a saved file"))
        }
        return Result.success(validated)
    }

    fun applyLine(job: DownloadJob, line: String): Pair<DownloadJob, String?> {
        val event = Protocol.parse(line)
        return when (event) {
            is ProtocolEvent.Track -> {
                val updated = job.copy(
                    title = if (event.title.isNotEmpty()) event.title else job.title,
                    artist = if (event.artist.isNotEmpty()) event.artist else job.artist,
                    album = if (event.album.isNotEmpty()) event.album else job.album,
                )
                val coverToFetch = if (job.cover == null) event.cover else null
                updated to coverToFetch
            }
            is ProtocolEvent.Quality -> job.copy(quality = event.text) to null
            is ProtocolEvent.Stage -> job.copy(stage = event.text, progress = null) to null
            is ProtocolEvent.Progress -> job.copy(progress = event.value) to null
            is ProtocolEvent.Saved -> {
                val next = if (event.path in job.saved) job.saved else job.saved + event.path
                job.copy(saved = next) to null
            }
            is ProtocolEvent.Links -> job.copy(links = event.links) to null
            is ProtocolEvent.ServicesList, is ProtocolEvent.Catalog -> job to null
            null -> {
                if (line.startsWith(Protocol.PREFIX)) {
                    return job to null
                }
                if (job.extension.manifest.kind == app.flacora.android.core.ExtensionKind.RESOLVER) {
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val svcName = line.substring(0, colon)
                        val linkText = line.substring(colon + 1).trim()
                        val excluded = Services.isExcludedService(svcName) ||
                            Extensions.urlHost(linkText)?.let { Services.isExcludedHost(it) } == true
                        if (excluded) return job to null
                    }
                }
                val fallback = Protocol.savedLine(line)?.let { p ->
                    if (p in job.fallbackSaved) job.fallbackSaved else job.fallbackSaved + p
                } ?: job.fallbackSaved
                val nextLog = (job.log + line).let { if (it.size > LOG_LIMIT) it.takeLast(LOG_LIMIT) else it }
                job.copy(fallbackSaved = fallback, log = nextLog) to null
            }
        }
    }

    fun resetForRetry(job: DownloadJob): DownloadJob {
        return job.copy(
            status = JobStatus.Queued,
            cancelling = false,
            log = emptyList(),
            saved = emptyList(),
            fallbackSaved = emptyList(),
            links = emptyList(),
            choices = emptyList(),
            stagingDir = null,
            progress = null,
            stage = null,
            finished = null,
            quality = null,
            cancellation = null,
            title = if (job.lookupFile == null) null else job.title,
            artist = if (job.lookupFile == null) null else job.artist,
            album = if (job.lookupFile == null) null else job.album,
            cover = if (job.lookupFile == null) null else job.cover,
        )
    }
}
