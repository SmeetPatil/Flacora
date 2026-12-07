package app.flacora.android.state

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.flacora.android.core.AppPaths
import app.flacora.android.core.AppSettings
import app.flacora.android.core.CatalogItemKind
import app.flacora.android.core.CatalogResultPage
import app.flacora.android.core.ExtOption
import app.flacora.android.core.ExtensionKind
import app.flacora.android.core.ExtensionPackageStore
import app.flacora.android.core.ExtensionStatus
import app.flacora.android.core.ExtensionUpdateCheckState
import app.flacora.android.core.Extensions
import app.flacora.android.core.InstalledExtension
import app.flacora.android.core.LibraryEntry
import app.flacora.android.core.LibraryStore
import app.flacora.android.core.MusicService
import app.flacora.android.core.OutputLayout
import app.flacora.android.core.Protocol
import app.flacora.android.core.ProtocolEvent
import app.flacora.android.core.Services
import app.flacora.android.core.ThemeMode
import app.flacora.android.core.ThemePreset
import app.flacora.android.core.ToolsInfo
import app.flacora.android.core.TrackLinks
import app.flacora.android.core.TrackNames
import app.flacora.android.core.UpdateCheckers
import app.flacora.android.engine.BuiltInExtensions
import app.flacora.android.engine.CancellationToken
import app.flacora.android.engine.CatalogQuery
import app.flacora.android.engine.ExtensionRuntime
import app.flacora.android.engine.JobCallbacks
import app.flacora.android.engine.JobRunRequest
import app.flacora.android.engine.MediaPublisher
import app.flacora.android.engine.StatusChecker
import app.flacora.android.service.DownloadForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.ArrayDeque

class FlacoraViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        const val RESOLVER_KEY = "resolver"
        const val MISSING_CATALOG_EXTENSION =
            "No catalog extension found for this link. Install a compatible extension."
        private const val MAX_TRAIL = 20
        private const val MAX_CONCURRENT_CHECKS = 4
    }

    val paths: AppPaths by lazy {
        val appFiles = File(application.filesDir, "flacora")
        val appMusic = application.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: appFiles
        val defaultOut = File(appMusic, "Flacora")
        AppPaths(root = appFiles, defaultDownloadsDir = defaultOut)
    }

    private val runtime = ExtensionRuntime(application)
    private val _state = MutableStateFlow(FlacoraUiState())
    val state: StateFlow<FlacoraUiState> = _state.asStateFlow()

    private var nextJobId = 1L
    private var nextToastId = 1L
    private var libraryScanSerial = 0L
    private var undoAction: UndoAction? = null
    private var infoDismissJob: Job? = null
    private var noticeDismissJob: Job? = null
    private var catalogJob: Job? = null
    private var catalogCancelToken: CancellationToken? = null

    private val statusQueue = ArrayDeque<String>()
    private val activeChecks = mutableMapOf<String, Long>()
    private var statusSerial = 0L
    private val pendingChecksAfterImport = mutableSetOf<String>()
    private val importQueue = ArrayDeque<Pair<String, ByteArray>>()
    private var importRunning = false

    private val settingsMutex = Any()
    private var settingsSaving = false
    private var settingsDirty = false

    private val historyMutex = Any()
    private var historySaving = false
    private var historyDirty = false

    private var exoPlayer: ExoPlayer? = null
    private var playerTickJob: Job? = null

    init {
        startup()
    }

    private fun startup() {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                ExtensionPackageStore.cleanupStaleTemps(paths)
                BuiltInExtensions.seedIfNeeded(getApplication(), paths)
                val installed = ExtensionPackageStore.loadInstalled(paths, BuiltInExtensions.SUPPORTED_IDS)
                val settings = ExtensionPackageStore.loadSettings(paths)
                val history = LibraryStore.load(paths)
                Triple(installed, settings, history)
            }
            _state.update { s ->
                s.copy(
                    installed = loaded.first,
                    settings = loaded.second,
                    history = loaded.third,
                    loaded = true,
                )
            }
            refreshTools()
            refreshLibraryFiles()
            checkAllExtensions()
            checkAppUpdateBackground()
            checkExtensionUpdates()
        }
    }

    fun setPage(page: AppPage) {
        _state.update { it.copy(page = page, confirmAction = null) }
        if (page == AppPage.LIBRARY) {
            refreshLibraryFiles()
        }
    }

    fun setConfirmAction(action: ConfirmAction?) {
        _state.update { it.copy(confirmAction = action) }
    }

    // ------------------------------------------------------------ Routing

    fun setUrlInput(text: String) {
        _state.update { it.copy(urlInput = text) }
    }

    fun clearUrlInput() {
        _state.update { it.copy(urlInput = "", batchDestination = null) }
    }

    fun setBatchService(service: MusicService?) {
        _state.update { s ->
            s.copy(batchDestination = service?.let { s.urlInput to it })
        }
    }

    fun pastedLinks(text: String = _state.value.urlInput): List<String> {
        return text.split(Regex("\\s+")).filter { Extensions.urlHost(it) != null }
    }

    fun firstHost(text: String = _state.value.urlInput): String? {
        return text.split(Regex("\\s+")).firstNotNullOfOrNull { Extensions.urlHost(it) }
    }

    fun detectedService(text: String = _state.value.urlInput): MusicService? {
        return firstHost(text)?.let { Services.detect(it) }
    }

    fun batchHasDownloader(service: MusicService, s: FlacoraUiState = _state.value): Boolean {
        return installedDownloadersFor(service.primaryHost, s).any { it.manifest.id !in s.removing }
    }

    fun activeBatchService(s: FlacoraUiState = _state.value): MusicService? {
        val (draft, service) = s.batchDestination ?: return null
        return if (draft == s.urlInput && batchHasDownloader(service, s)) service else null
    }

    fun installedDownloadersFor(host: String, s: FlacoraUiState = _state.value): List<InstalledExtension> {
        if (Services.isExcludedHost(host)) return emptyList()
        return s.installed
            .filter { it.manifest.kind == ExtensionKind.DOWNLOADER && Extensions.hostMatches(it.manifest.hosts, host) }
            .sortedWith(compareBy({ Extensions.rank(it.manifest.id) }, { it.manifest.name.lowercase() }))
    }

    fun candidatesFor(host: String, s: FlacoraUiState = _state.value): List<InstalledExtension> {
        val service = Services.detect(host)
        return installedDownloadersFor(host, s)
            .filter { it.manifest.id !in s.removing }
            .filter { ext ->
                val status = s.extensionStatus[ext.manifest.id]
                if (status is ExtensionStatus.Services && service != null) {
                    status.services.any { it.equals(service.name, ignoreCase = true) }
                } else {
                    true
                }
            }
            .sortedWith(
                compareBy(
                    { s.extensionStatus[it.manifest.id] is ExtensionStatus.Offline },
                    { Extensions.rank(it.manifest.id) },
                    { it.manifest.name.lowercase() },
                ),
            )
    }

    fun resolversFor(host: String, s: FlacoraUiState = _state.value): List<InstalledExtension> {
        if (Services.isExcludedHost(host)) return emptyList()
        return s.installed
            .filter {
                it.manifest.kind == ExtensionKind.RESOLVER &&
                    it.manifest.id !in s.removing &&
                    Extensions.hostMatches(it.manifest.hosts, host)
            }
            .sortedWith(compareBy({ Extensions.rank(it.manifest.id) }, { it.manifest.name.lowercase() }))
    }

    fun selectedFor(host: String, s: FlacoraUiState = _state.value): InstalledExtension? {
        val candidates = candidatesFor(host, s)
        val key = serviceKey(host)
        val preferred = s.settings.preferred[key]
        return candidates.firstOrNull { it.manifest.id == preferred } ?: candidates.firstOrNull()
    }

    fun resolverFor(host: String, s: FlacoraUiState = _state.value): InstalledExtension? {
        if (candidatesFor(host, s).isNotEmpty()) return null
        val found = resolversFor(host, s)
        val preferred = s.settings.preferred[RESOLVER_KEY]
        return found.firstOrNull { it.manifest.id == preferred } ?: found.firstOrNull()
    }

    fun serviceKey(host: String): String = Services.detect(host)?.key ?: host

    fun pickIndex(extensionId: String, option: ExtOption, s: FlacoraUiState = _state.value): Int {
        val saved = s.settings.options["$extensionId/${option.key}"]
        if (saved != null) {
            val idx = option.choices.indexOfFirst { it.value == saved }
            if (idx >= 0) return idx
        }
        return option.defaultIndex()
    }

    fun setPick(extensionId: String, optionKey: String, index: Int) {
        val ext = _state.value.installed.firstOrNull { it.manifest.id == extensionId } ?: return
        val option = ext.manifest.options.firstOrNull { it.key == optionKey } ?: return
        val choice = option.choices.getOrNull(index) ?: return
        updateSettings { it.copy(options = it.options + ("$extensionId/$optionKey" to choice.value)) }
    }

    fun setPreferred(serviceKey: String, extensionId: String?) {
        updateSettings { settings ->
            val next = settings.preferred.toMutableMap()
            if (extensionId == null) next.remove(serviceKey) else next[serviceKey] = extensionId
            settings.copy(preferred = next)
        }
    }

    // ------------------------------------------------------------ Enqueue & Jobs

    fun handleIncomingShareText(sharedText: String) {
        val urls = sharedText.split(Regex("\\s+")).filter { Extensions.urlHost(it) != null }
        if (urls.isEmpty()) return
        val joined = urls.joinToString(" ")
        _state.update { it.copy(page = AppPage.DOWNLOADS, urlInput = joined, batchDestination = null) }
        if (_state.value.loaded && urls.size == 1 && !TrackLinks.isCatalogUrl(urls[0])) {
            enqueue()
        }
    }

    fun enqueue() {
        val s = _state.value
        if (s.importingCount > 0) {
            warn("Wait for the extension packages to finish installing.")
            return
        }
        val links = pastedLinks(s.urlInput)
        if (links.isEmpty()) return
        if (links.size == 1 && TrackLinks.isCatalogUrl(links[0])) {
            _state.update { it.copy(urlInput = "", batchDestination = null) }
            openCatalog(links[0], nested = false)
            return
        }

        val unsupported = mutableListOf<String>()
        val newJobs = mutableListOf<DownloadJob>()
        val batchSvc = if (links.size > 1) activeBatchService(s) else null

        for (url in links) {
            if (TrackLinks.isCatalogUrl(url)) {
                warn("Open a catalog link on its own to choose tracks from it.")
                continue
            }
            val host = Extensions.urlHost(url).orEmpty()
            val ext = selectedFor(host, s) ?: resolverFor(host, s)
            if (ext == null) {
                if (host !in unsupported) unsupported.add(host)
                continue
            }
            val picks = ext.manifest.options.map { pickIndex(ext.manifest.id, it, s) }
            val job = DownloadJob(
                id = nextJobId++,
                url = url,
                service = Services.detect(host),
                extension = ext,
                picks = picks,
                outputDir = writableOutputDir(s.settings),
                layout = s.settings.layout,
                autoTag = s.settings.autoTag,
                batchService = if (ext.manifest.kind == ExtensionKind.RESOLVER) batchSvc else null,
            )
            newJobs.add(job)
        }

        _state.update { cur ->
            cur.copy(
                urlInput = if (newJobs.isNotEmpty()) "" else cur.urlInput,
                batchDestination = if (newJobs.isNotEmpty()) null else cur.batchDestination,
                jobs = cur.jobs + newJobs,
            )
        }
        if (unsupported.isNotEmpty()) {
            warn("No installed extension handles ${unsupported.joinToString(", ")}.")
        }
        pump()
    }

    fun enqueueLookup(historyIndex: Int, extensionId: String) {
        val s = _state.value
        if (s.importingCount > 0) {
            warn("Wait for the extension packages to finish installing.")
            return
        }
        val entry = s.history.getOrNull(historyIndex) ?: return
        val ext = s.installed.firstOrNull { it.manifest.id == extensionId && it.manifest.supportsLookup() } ?: return
        if (extensionId in s.removing) return
        ext.manifest.tagWriterUpdate()?.let { msg ->
            warn(msg)
            return
        }
        val job = createLookupJob(entry, ext, warnDuplicate = true) ?: return
        _state.update {
            it.copy(
                jobs = it.jobs + job,
                lookupPicker = null,
                page = AppPage.DOWNLOADS,
            )
        }
        pump()
    }

    fun enqueueBatchLookup(extensionId: String) {
        val s = _state.value
        if (s.importingCount > 0 || s.librarySelected.isEmpty()) return
        val ext = s.installed.firstOrNull { it.manifest.id == extensionId && it.manifest.supportsLookup() } ?: return
        if (extensionId in s.removing) return
        ext.manifest.tagWriterUpdate()?.let { msg ->
            warn(msg)
            return
        }
        val selectedEntries = s.history.filter { entry ->
            entrySelectionKey(entry) in s.librarySelected && !entryIsMissing(entry, s)
        }
        val created = mutableListOf<DownloadJob>()
        for (entry in selectedEntries) {
            createLookupJob(entry, ext, warnDuplicate = false, pendingJobs = created)?.let(created::add)
        }
        _state.update {
            it.copy(
                jobs = it.jobs + created,
                libraryBatchLookupOpen = false,
                librarySelected = emptySet(),
                librarySelectMode = false,
                page = if (created.isNotEmpty()) AppPage.DOWNLOADS else it.page,
            )
        }
        if (created.isNotEmpty()) {
            success("Queued ${created.size} track${if (created.size == 1) "" else "s"} for ${ext.manifest.name}")
            pump()
        } else {
            warn("No eligible FLAC tracks were queued.")
        }
    }

    fun quickQueueCatalogTrack(url: String, title: String) {
        val s = _state.value
        if (s.importingCount > 0) {
            warn("Wait for the extension packages to finish installing.")
            return
        }
        val host = Extensions.urlHost(url)
        if (host == null) {
            warn("Invalid track link.")
            return
        }
        val ext = selectedFor(host, s) ?: resolverFor(host, s)
        if (ext == null) {
            warn("No installed extension handles $host.")
            return
        }
        val picks = ext.manifest.options.map { pickIndex(ext.manifest.id, it, s) }
        val cleanTitle = title.trim()
        val job = DownloadJob(
            id = nextJobId++,
            url = url,
            service = Services.detect(host),
            extension = ext,
            picks = picks,
            outputDir = writableOutputDir(s.settings),
            layout = s.settings.layout,
            autoTag = s.settings.autoTag,
            title = cleanTitle.takeIf { it.isNotEmpty() },
        )
        _state.update { it.copy(jobs = it.jobs + job) }
        val label = if (cleanTitle.isEmpty()) "track" else "\"$cleanTitle\""
        success("Queued $label for download")
        pump()
    }

    private fun createLookupJob(
        entry: LibraryEntry,
        ext: InstalledExtension,
        warnDuplicate: Boolean,
        pendingJobs: List<DownloadJob> = emptyList(),
    ): DownloadJob? {
        val flac = entry.flacFile() ?: return null
        val absPath = File(flac).absolutePath
        val s = _state.value
        val duplicate = (s.jobs + pendingJobs).any { j ->
            !j.isFinished && j.extension.manifest.id == ext.manifest.id && j.lookupFile == absPath
        }
        if (duplicate) {
            if (warnDuplicate) warn("This lookup is already in the queue.")
            return null
        }
        val picks = ext.manifest.options.map { pickIndex(ext.manifest.id, it, s) }
        return DownloadJob(
            id = nextJobId++,
            url = entry.url,
            lookupFile = absPath,
            extension = ext,
            picks = picks,
            outputDir = writableOutputDir(s.settings),
            layout = s.settings.layout,
            autoTag = s.settings.autoTag,
            title = entry.title.takeIf { it.isNotEmpty() },
            artist = entry.artist.takeIf { it.isNotEmpty() },
            album = entry.album.takeIf { it.isNotEmpty() },
            cover = entry.cover,
        )
    }

    fun pump() {
        val s = _state.value
        if (s.queuePaused || s.importingCount > 0 || !s.loaded) {
            updateForegroundService()
            return
        }
        val limit = s.settings.maxConcurrentJobs.coerceIn(1, 4)

        while (true) {
            val cur = _state.value
            val runningCount = cur.jobs.count { it.isRunning }
            if (runningCount >= limit) break

            val browserBusy = cur.jobs.any { it.isRunning && it.extension.manifest.browser } ||
                cur.installed.any {
                    it.manifest.browser && it.manifest.status.isNotEmpty() && it.manifest.id in cur.checkingExtensions
                }

            val nextIndex = cur.jobs.indexOfFirst { job ->
                if (job.status != JobStatus.Queued) return@indexOfFirst false
                val live = cur.installed.firstOrNull { it.manifest.id == job.extension.manifest.id }
                val needsBrowser = live?.manifest?.browser ?: job.extension.manifest.browser
                !(needsBrowser && browserBusy)
            }
            if (nextIndex < 0) break

            val job = cur.jobs[nextIndex]
            val id = job.extension.manifest.id
            val live = cur.installed.firstOrNull { it.manifest.id == id }
            if (id in cur.removing || live == null) {
                updateJob(job.id) {
                    it.copy(status = JobStatus.Failed("Install ${job.extension.manifest.name} to run this job."))
                }
                continue
            }

            val alignedPicks = live.manifest.options.mapIndexed { idx, opt ->
                job.picks.getOrNull(idx)?.takeIf { it < opt.choices.size }
                    ?: pickIndex(live.manifest.id, opt, cur)
            }
            val token = CancellationToken()
            val updatedJob = job.copy(
                extension = live,
                picks = alignedPicks,
                status = JobStatus.Running,
                stage = "Starting",
                cancellation = token,
            )
            updateJob(job.id) { updatedJob }
            launchJobExecution(updatedJob)
        }
        updateForegroundService()
    }

    private fun launchJobExecution(job: DownloadJob) {
        viewModelScope.launch {
            val manifest = job.extension.manifest
            val outputDir = File(job.outputDir)
            val stagingDir = if (manifest.kind == ExtensionKind.DOWNLOADER) {
                withContext(Dispatchers.IO) {
                    runCatching { job.layout.staging(outputDir) }.getOrNull()
                }
            } else {
                null
            }
            if (stagingDir != null) {
                updateJob(job.id) { it.copy(stagingDir = stagingDir) }
            }

            val optionValues = manifest.options.mapIndexedNotNull { idx, opt ->
                val choice = opt.choices.getOrNull(job.picks.getOrElse(idx) { opt.defaultIndex() })
                choice?.let { opt.key to it.value }
            }.toMap()

            val monochromeAvailable = manifest.kind == ExtensionKind.RESOLVER &&
                candidatesFor("tracks.monochrome.st").isNotEmpty()

            val req = JobRunRequest(
                extension = job.extension,
                url = job.url,
                lookupFile = job.lookupFile?.let(::File),
                outputDir = stagingDir ?: outputDir,
                dataDir = paths.dataDir(manifest.id),
                optionValues = optionValues,
                monochromeAvailable = monochromeAvailable,
                cancellation = job.cancellation ?: CancellationToken(),
            )

            val callbacks = object : JobCallbacks {
                override fun onEvent(event: ProtocolEvent) {
                    val serialized = when (event) {
                        is ProtocolEvent.Track ->
                            "${Protocol.PREFIX}{\"event\":\"track\",\"title\":${jsonStr(event.title)},\"artist\":${jsonStr(event.artist)},\"album\":${jsonStr(event.album)},\"cover\":${event.cover?.let(::jsonStr) ?: "null"}}"
                        is ProtocolEvent.Quality ->
                            "${Protocol.PREFIX}{\"event\":\"quality\",\"text\":${jsonStr(event.text)}}"
                        is ProtocolEvent.Stage ->
                            "${Protocol.PREFIX}{\"event\":\"stage\",\"text\":${jsonStr(event.text)}}"
                        is ProtocolEvent.Progress ->
                            "${Protocol.PREFIX}{\"event\":\"progress\",\"value\":${event.value}}"
                        is ProtocolEvent.Saved ->
                            "${Protocol.PREFIX}{\"event\":\"saved\",\"path\":${jsonStr(event.path)}}"
                        is ProtocolEvent.Links -> {
                            val entries = event.links.joinToString(",") { (k, v) -> "${jsonStr(k)}:${jsonStr(v)}" }
                            "${Protocol.PREFIX}{\"event\":\"links\",\"links\":{$entries}}"
                        }
                        is ProtocolEvent.ServicesList, is ProtocolEvent.Catalog -> return
                    }
                    handleJobLine(job.id, serialized)
                }

                override fun onLog(line: String) {
                    handleJobLine(job.id, line)
                }
            }

            val result = runtime.runJob(req, callbacks)
            handleJobExit(job.id, result)
        }
    }

    private fun jsonStr(s: String): String {
        val esc = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")
        return "\"$esc\""
    }

    private fun handleJobLine(jobId: Long, line: String) {
        val cur = _state.value.jobs.firstOrNull { it.id == jobId && it.isRunning } ?: return
        if (cur.cancelling) return
        val (updated, coverUrl) = JobRules.applyLine(cur, line)
        updateJob(jobId) { updated }
        if (updated.stage != null || updated.progress != null) {
            updateForegroundService()
        }
        if (coverUrl != null) {
            viewModelScope.launch(Dispatchers.IO) {
                val cachedPath = LibraryStore.coverFromUrl(paths, runtime.httpClient, coverUrl) ?: return@launch
                withContext(Dispatchers.Main) {
                    onJobCover(jobId, cachedPath)
                }
            }
        }
    }

    private suspend fun handleJobExit(jobId: Long, result: Result<Unit>) {
        val job = _state.value.jobs.firstOrNull { it.id == jobId && it.isRunning } ?: return
        val cancelled = job.cancelling || job.cancellation?.isCancelled() == true
        val mergedSaved = if (job.saved.isEmpty() && job.fallbackSaved.isNotEmpty()) job.fallbackSaved else job.saved

        val nextStatus = when {
            cancelled -> JobStatus.Cancelled
            result.isSuccess -> JobStatus.Done
            else -> {
                val errLine = job.log.lastOrNull()?.let { Protocol.errorLine(it) }
                    ?: job.log.asReversed().firstNotNullOfOrNull { Protocol.errorLine(it) }
                JobStatus.Failed(errLine ?: result.exceptionOrNull()?.message ?: "Extension failed")
            }
        }

        val cleared = job.copy(
            status = nextStatus,
            cancelling = false,
            progress = null,
            stage = null,
            cancellation = null,
            saved = mergedSaved,
            fallbackSaved = emptyList(),
            stagingDir = null,
        )
        updateJob(jobId) { cleared }

        if (nextStatus == JobStatus.Done) {
            val staging = job.stagingDir
            val kind = job.extension.manifest.kind
            when {
                kind == ExtensionKind.RESOLVER -> offerChoices(jobId)
                mergedSaved.isEmpty() -> {
                    updateJob(jobId) { it.copy(status = JobStatus.Failed("The extension did not report a saved file")) }
                }
                kind == ExtensionKind.DOWNLOADER && staging != null -> {
                    updateJob(jobId) { it.copy(status = JobStatus.Running, stage = "Organizing Download") }
                    val placed = withContext(Dispatchers.IO) {
                        job.layout.place(
                            staging,
                            File(job.outputDir),
                            mergedSaved,
                            TrackNames(job.title, job.artist, job.album),
                        )
                    }
                    onDownloadPlaced(jobId, placed)
                    return
                }
                kind == ExtensionKind.DOWNLOADER -> {
                    updateJob(jobId) { it.copy(status = JobStatus.Running, stage = "Verifying Download") }
                    val validated = withContext(Dispatchers.IO) {
                        JobRules.validateSavedFiles(File(job.outputDir), mergedSaved, enforceContainment = true)
                    }
                    onJobValidated(jobId, validated)
                    return
                }
                else -> {
                    val lookupParent = job.lookupFile?.let { File(it).parentFile }
                    updateJob(jobId) { it.copy(status = JobStatus.Running, stage = "Verifying Output") }
                    if (job.extension.manifest.canWriteTags() && job.lookupFile != null) {
                        val tagRes = withContext(Dispatchers.IO) {
                            JobRules.validateSavedFiles(lookupParent, mergedSaved, enforceContainment = true).fold(
                                onSuccess = { valid ->
                                    val expected = File(job.lookupFile).canonicalFile
                                    if (valid.size != 1 || File(valid[0]).canonicalFile != expected) {
                                        Result.failure(IllegalStateException("The extension did not report the original FLAC as tagged"))
                                    } else {
                                        LibraryStore.readTaggedTrack(paths, valid[0])
                                    }
                                },
                                onFailure = { Result.failure(it) },
                            )
                        }
                        onTagsWritten(jobId, tagRes)
                    } else {
                        val validated = withContext(Dispatchers.IO) {
                            JobRules.validateSavedFiles(lookupParent, mergedSaved, enforceContainment = true)
                        }
                        onJobValidated(jobId, validated)
                    }
                    return
                }
            }
        } else {
            job.stagingDir?.let { withContext(Dispatchers.IO) { it.deleteRecursively() } }
        }
        pump()
        pumpStatusChecks()
    }

    private fun onDownloadPlaced(jobId: Long, result: Result<List<String>>) {
        val job = _state.value.jobs.firstOrNull { it.id == jobId && it.isRunning } ?: return
        if (job.cancelling) {
            updateJob(jobId) { it.copy(cancelling = false, stage = null, status = JobStatus.Cancelled) }
            result.getOrNull()?.forEach { File(it).delete() }
            pump()
            pumpStatusChecks()
            return
        }
        result.fold(
            onSuccess = { files ->
                updateJob(jobId) { it.copy(saved = files, status = JobStatus.Done, stage = null) }
                MediaPublisher.publishToAndroid(getApplication(), files, _state.value.settings.outputTreeUri)
                recordHistory(jobId)
            },
            onFailure = { err ->
                updateJob(jobId) {
                    it.copy(status = JobStatus.Failed(err.message ?: "Failed to organize files"), stage = null)
                }
            },
        )
        pump()
        pumpStatusChecks()
    }

    private fun onJobValidated(jobId: Long, result: Result<List<String>>) {
        val job = _state.value.jobs.firstOrNull { it.id == jobId && it.isRunning } ?: return
        if (job.cancelling) {
            updateJob(jobId) { it.copy(cancelling = false, stage = null, status = JobStatus.Cancelled) }
            pump()
            pumpStatusChecks()
            return
        }
        val isDownloader = job.extension.manifest.kind == ExtensionKind.DOWNLOADER
        result.fold(
            onSuccess = { valid ->
                updateJob(jobId) { it.copy(saved = valid, status = JobStatus.Done, stage = null) }
                MediaPublisher.publishToAndroid(getApplication(), valid, _state.value.settings.outputTreeUri)
                if (isDownloader) recordHistory(jobId) else refreshLibraryFiles()
            },
            onFailure = { err ->
                updateJob(jobId) {
                    it.copy(status = JobStatus.Failed(err.message ?: "Validation failed"), stage = null)
                }
            },
        )
        pump()
        pumpStatusChecks()
    }

    private fun onTagsWritten(jobId: Long, result: Result<app.flacora.android.core.TaggedTrack>) {
        val job = _state.value.jobs.firstOrNull { it.id == jobId && it.isRunning } ?: return
        if (job.cancelling) {
            onJobValidated(jobId, Result.success(emptyList()))
            return
        }
        val track = result.getOrElse { err ->
            onJobValidated(jobId, Result.failure(err))
            return
        }
        val lookupFile = job.lookupFile ?: run {
            onJobValidated(jobId, Result.failure(IllegalStateException("The job has no FLAC file to tag")))
            return
        }
        updateJob(jobId) {
            it.copy(
                title = track.title.ifEmpty { it.title },
                artist = track.artist.ifEmpty { it.artist },
                album = track.album.ifEmpty { it.album },
                cover = track.coverPath ?: it.cover,
            )
        }
        val expected = File(lookupFile).absolutePath
        var historyUpdated = false
        val updatedHistory = _state.value.history.map { entry ->
            val flac = entry.flacFile()?.let { File(it).absolutePath }
            if (flac == expected) {
                historyUpdated = true
                entry.copy(
                    title = track.title.ifEmpty { entry.title },
                    artist = track.artist.ifEmpty { entry.artist },
                    album = track.album.ifEmpty { entry.album },
                    cover = track.coverPath ?: entry.cover,
                )
            } else {
                entry
            }
        }
        if (historyUpdated) {
            _state.update { it.copy(history = updatedHistory) }
            saveHistory()
        }
        // Invalidate cached specs for this file
        _state.update { it.copy(trackSpecs = it.trackSpecs - lookupFile) }
        onJobValidated(jobId, Result.success(listOf(track.file)))
    }

    private fun offerChoices(jobId: Long) {
        val s = _state.value
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return
        val choices = mutableListOf<Triple<Int, Int, ResolverChoice>>()
        for ((_, url) in job.links) {
            val host = Extensions.urlHost(url) ?: continue
            val downloader = selectedFor(host, s) ?: continue
            val service = Services.detect(host) ?: continue
            if (choices.any { it.third.service.key == service.key }) continue
            val serviceRank = Services.SERVICES.indexOfFirst { it.key == service.key }.let {
                if (it >= 0) it else Int.MAX_VALUE
            }
            choices.add(
                Triple(
                    Extensions.rank(downloader.manifest.id),
                    serviceRank,
                    ResolverChoice(service, url, downloader.manifest.id, downloader.manifest.name),
                ),
            )
        }
        choices.sortWith(compareBy({ it.first }, { it.second }))
        if (choices.isEmpty()) {
            val found = job.links.map { it.first }
            val reason = if (found.isEmpty()) {
                "${job.extension.manifest.name} found this track on no other service"
            } else {
                "Found on ${found.joinToString(", ")}, but no installed extension downloads from there"
            }
            updateJob(jobId) { it.copy(status = JobStatus.Failed(reason)) }
            return
        }
        val mapped = choices.map { it.third }
        updateJob(jobId) { it.copy(choices = mapped, status = JobStatus.Choosing) }
        if (s.importingCount == 0) {
            applyBatchService(jobId)
        }
    }

    private fun applyBatchService(jobId: Long) {
        val s = _state.value
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return
        val svc = job.batchService ?: return
        val choice = job.choices.firstOrNull { it.service == svc } ?: return
        val host = Extensions.urlHost(choice.url) ?: return
        val downloader = selectedFor(host, s) ?: return
        queueResolvedJob(jobId, svc, choice.url, downloader)
    }

    fun choose(jobId: Long, choiceIndex: Int) {
        val s = _state.value
        if (s.importingCount > 0) {
            warn("Wait for the extension packages to finish installing.")
            return
        }
        val job = s.jobs.firstOrNull { it.id == jobId && it.status == JobStatus.Choosing } ?: return
        val picked = job.choices.getOrNull(choiceIndex) ?: return
        val downloader = s.installed.firstOrNull {
            it.manifest.id == picked.downloaderId && it.manifest.id !in s.removing
        }
        if (downloader == null) {
            updateJob(jobId) { it.copy(status = JobStatus.Failed("${picked.downloaderName} is no longer installed")) }
            return
        }
        queueResolvedJob(jobId, picked.service, picked.url, downloader)
        pump()
    }

    fun chooseAllWithService(service: MusicService) {
        val s = _state.value
        if (s.importingCount > 0) {
            warn("Wait for the extension packages to finish installing.")
            return
        }
        for (job in s.jobs.filter { it.status == JobStatus.Choosing }) {
            val choice = job.choices.firstOrNull { it.service == service } ?: continue
            val downloader = s.installed.firstOrNull {
                it.manifest.id == choice.downloaderId && it.manifest.id !in s.removing
            } ?: continue
            queueResolvedJob(job.id, choice.service, choice.url, downloader)
        }
        pump()
    }

    private fun queueResolvedJob(
        jobId: Long,
        service: MusicService,
        url: String,
        downloader: InstalledExtension,
    ) {
        val s = _state.value
        val picks = downloader.manifest.options.map { pickIndex(downloader.manifest.id, it, s) }
        updateJob(jobId) { job ->
            val resolverName = job.extension.manifest.name
            job.copy(
                log = job.log + "$resolverName: chose ${service.name}, downloading with ${downloader.manifest.name}",
                resolved = resolverName to job.service,
                service = service,
                url = url,
                picks = picks,
                extension = downloader,
                choices = emptyList(),
                status = JobStatus.Queued,
            )
        }
    }

    private fun recordHistory(jobId: Long) {
        val s = _state.value
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return
        val date = System.currentTimeMillis() / 1000L
        val fallbackTitle = job.mainFile()?.let { File(it).nameWithoutExtension }
        val entry = LibraryEntry(
            title = job.title ?: fallbackTitle ?: job.url,
            artist = job.artist.orEmpty(),
            album = job.album.orEmpty(),
            service = job.service?.name.orEmpty(),
            extension = job.extension.manifest.name,
            quality = job.quality.orEmpty(),
            url = job.url,
            files = job.saved,
            cover = job.cover,
            date = date,
        )
        val flac = job.saved.firstOrNull { it.lowercase().endsWith(".flac") }
        val needsCover = job.cover == null

        var tagJob: DownloadJob? = null
        if (job.autoTag) {
            val tagger = tagWriterFor(entry.url, s)
            if (tagger != null) {
                tagJob = createLookupJob(entry, tagger, warnDuplicate = false)
            }
        }

        val updatedHistory = (listOf(entry) + s.history).take(LibraryStore.LIMIT)
        val evicted = s.history.size + 1 > LibraryStore.LIMIT

        _state.update { cur ->
            val jobs = cur.jobs.map { if (it.id == jobId) it.copy(finished = date) else it }.toMutableList()
            if (tagJob != null) {
                val insertAt = jobs.indexOfFirst { it.status == JobStatus.Queued }.let { if (it >= 0) it else jobs.size }
                jobs.add(insertAt, tagJob)
            }
            cur.copy(jobs = jobs, history = updatedHistory)
        }
        saveHistory()
        refreshLibraryFiles()
        if (evicted) pruneUnusedCovers()

        if (needsCover && flac != null) {
            viewModelScope.launch(Dispatchers.IO) {
                val coverPath = LibraryStore.coverFromFlac(paths, File(flac)) ?: return@launch
                withContext(Dispatchers.Main) {
                    onJobCover(jobId, coverPath)
                }
            }
        }
    }

    private fun tagWriterFor(url: String, s: FlacoraUiState): InstalledExtension? {
        val host = Extensions.urlHost(url) ?: return null
        val matches = s.installed.filter { ext ->
            ext.manifest.canWriteTags() &&
                ext.manifest.id !in s.removing &&
                ext.manifest.hosts.isNotEmpty() &&
                Extensions.hostMatches(ext.manifest.hosts, host)
        }
        return matches.singleOrNull()
    }

    fun downloadTagWriters(s: FlacoraUiState = _state.value): List<InstalledExtension> {
        return s.installed.filter {
            it.manifest.canWriteTags() && it.manifest.id !in s.removing && it.manifest.hosts.isNotEmpty()
        }
    }

    private fun onJobCover(jobId: Long, coverPath: String) {
        updateJob(jobId) { it.copy(cover = coverPath) }
        val job = _state.value.jobs.firstOrNull { it.id == jobId } ?: return
        val finished = job.finished ?: return
        var changed = false
        val nextHistory = _state.value.history.map { entry ->
            if (entry.date == finished && entry.url == job.url && entry.cover == null) {
                changed = true
                entry.copy(cover = coverPath)
            } else {
                entry
            }
        }
        if (changed) {
            _state.update { it.copy(history = nextHistory) }
            saveHistory()
        }
    }

    fun cancelJob(jobId: Long) {
        val job = _state.value.jobs.firstOrNull { it.id == jobId } ?: return
        when (job.status) {
            JobStatus.Running -> {
                job.cancellation?.cancel()
                updateJob(jobId) { it.copy(cancelling = true) }
            }
            JobStatus.Queued, JobStatus.Choosing -> {
                updateJob(jobId) { it.copy(choices = emptyList(), status = JobStatus.Cancelled) }
                updateForegroundService()
            }
            else -> {}
        }
    }

    fun retryJob(jobId: Long) {
        if (_state.value.importingCount > 0) {
            warn("Wait for the extension packages to finish installing.")
            return
        }
        val job = _state.value.jobs.firstOrNull { it.id == jobId && it.isFinished } ?: return
        updateJob(jobId) { JobRules.resetForRetry(job) }
        pump()
    }

    fun moveJobToTop(jobId: Long) {
        _state.update { s ->
            val pos = s.jobs.indexOfFirst { it.id == jobId && it.status == JobStatus.Queued }
            val firstQueued = s.jobs.indexOfFirst { it.status == JobStatus.Queued }
            if (pos > firstQueued && firstQueued >= 0) {
                val list = s.jobs.toMutableList()
                val item = list.removeAt(pos)
                list.add(firstQueued, item)
                s.copy(jobs = list)
            } else {
                s
            }
        }
    }

    fun removeJob(jobId: Long) {
        _state.update { s -> s.copy(jobs = s.jobs.filterNot { it.id == jobId && !it.isRunning }) }
        updateForegroundService()
    }

    fun clearFinishedJobs() {
        val removed = mutableListOf<DownloadJob>()
        val kept = mutableListOf<DownloadJob>()
        for (job in _state.value.jobs) {
            if (job.isFinished) removed.add(job) else kept.add(job)
        }
        _state.update { it.copy(jobs = kept) }
        if (removed.isNotEmpty()) {
            successUndo(
                "Cleared ${removed.size} finished job${if (removed.size == 1) "" else "s"}",
                UndoAction.FinishedJobs(removed),
            )
        }
    }

    fun cancelAllJobs() {
        val ids = _state.value.jobs.filter { it.isActive }.map { it.id }
        ids.forEach(::cancelJob)
    }

    fun retryFailedJobs() {
        if (_state.value.importingCount > 0) {
            warn("Wait for the extension packages to finish installing.")
            return
        }
        var any = false
        _state.update { s ->
            s.copy(
                jobs = s.jobs.map { job ->
                    if (job.status is JobStatus.Failed || job.status == JobStatus.Cancelled) {
                        any = true
                        JobRules.resetForRetry(job)
                    } else {
                        job
                    }
                },
            )
        }
        if (any) pump()
    }

    fun toggleJobLog(jobId: Long) {
        updateJob(jobId) { it.copy(showLog = !it.showLog) }
    }

    fun toggleQueuePause() {
        _state.update { it.copy(queuePaused = !it.queuePaused) }
        if (!_state.value.queuePaused) pump()
    }

    fun setQueueFilter(filter: QueueFilter) {
        _state.update { it.copy(queueFilter = filter) }
    }

    fun failedUrls(): List<String> =
        _state.value.jobs.filter { it.status is JobStatus.Failed }.map { it.url }

    private fun updateJob(jobId: Long, transform: (DownloadJob) -> DownloadJob) {
        _state.update { s ->
            s.copy(jobs = s.jobs.map { if (it.id == jobId) transform(it) else it })
        }
    }

    private fun updateForegroundService() {
        val active = _state.value.jobs.filter { it.isRunning }
        if (active.isEmpty()) {
            DownloadForegroundService.stop(getApplication())
            return
        }
        val first = active.first()
        val title = first.title ?: first.extension.manifest.name
        val detail = first.stage ?: "Working"
        val pct = first.progress?.let { (it * 100).toInt().coerceIn(0, 100) } ?: -1
        DownloadForegroundService.update(getApplication(), title, detail, pct)
    }

    // ------------------------------------------------------------ Catalog

    fun catalogProviders(s: FlacoraUiState = _state.value): List<InstalledExtension> {
        return s.installed.filter { it.manifest.catalog && it.manifest.id !in s.removing }
    }

    fun chosenCatalogProvider(s: FlacoraUiState = _state.value): InstalledExtension? {
        val providers = catalogProviders(s)
        s.catalog.provider?.let { id ->
            providers.firstOrNull { it.manifest.id == id }?.let { return it }
        }
        return providers.singleOrNull() ?: providers.firstOrNull()
    }

    fun setCatalogInput(text: String) {
        _state.update { it.copy(catalog = it.catalog.copy(input = text)) }
    }

    fun selectCatalogProvider(id: String) {
        cancelCatalog()
        _state.update {
            it.copy(
                catalog = it.catalog.copy(
                    provider = id,
                    result = null,
                    request = null,
                    lastFailed = null,
                    trail = emptyList(),
                    hiddenHome = null,
                    selected = emptySet(),
                    error = null,
                ),
            )
        }
    }

    fun submitCatalog() {
        val input = _state.value.catalog.input.trim()
        if (input.isEmpty()) return
        if (input.contains("://")) {
            openCatalog(input, nested = false)
        } else {
            val provider = chosenCatalogProvider()?.manifest?.id
            if (provider != null) {
                _state.update { it.copy(catalog = it.catalog.copy(trail = emptyList())) }
                startCatalog(CatalogRequest(provider, CatalogQuery.Search(input)), cursor = null)
            } else {
                _state.update { it.copy(catalog = it.catalog.copy(error = "Choose a catalog extension first.")) }
            }
        }
    }

    fun openCatalog(url: String, nested: Boolean) {
        _state.update { s ->
            s.copy(
                page = AppPage.CATALOG,
                catalog = if (!nested) s.catalog.copy(input = url) else s.catalog,
            )
        }
        val providerId = catalogProviderFor(url).getOrElse { err ->
            _state.update { s ->
                s.copy(
                    catalog = if (!nested) {
                        s.catalog.copy(
                            result = null,
                            selected = emptySet(),
                            trail = emptyList(),
                            error = err.message,
                        )
                    } else {
                        s.catalog.copy(error = err.message)
                    },
                )
            }
            return
        }
        if (_state.value.importingCount > 0) {
            warn("Wait for the extension packages to finish installing.")
            return
        }
        if (nested) {
            _state.update { s ->
                val prevReq = s.catalog.request
                val prevRes = s.catalog.result
                val nextTrail = if (prevReq != null && prevRes != null) {
                    (s.catalog.trail + CatalogTrailEntry(prevReq, prevRes, s.catalog.selected)).takeLast(MAX_TRAIL)
                } else {
                    s.catalog.trail
                }
                s.copy(catalog = s.catalog.copy(trail = nextTrail))
            }
        } else {
            _state.update { it.copy(catalog = it.catalog.copy(trail = emptyList())) }
        }
        startCatalog(CatalogRequest(providerId, CatalogQuery.Open(url)), cursor = null)
    }

    private fun catalogProviderFor(url: String): Result<String> {
        val uri = TrackLinks.validHttpsUrl(url)
            ?: return Result.failure(IllegalArgumentException(MISSING_CATALOG_EXTENSION))
        val host = uri.host ?: return Result.failure(IllegalArgumentException(MISSING_CATALOG_EXTENSION))
        if (Services.isExcludedHost(host)) {
            return Result.failure(IllegalArgumentException(MISSING_CATALOG_EXTENSION))
        }
        val matches = catalogProviders().filter { Extensions.hostMatches(it.manifest.hosts, host) }
        if (matches.isEmpty()) return Result.failure(IllegalArgumentException(MISSING_CATALOG_EXTENSION))
        if (matches.size == 1) return Result.success(matches[0].manifest.id)
        val chosen = chosenCatalogProvider()?.takeIf { Extensions.hostMatches(it.manifest.hosts, host) }
            ?: return Result.failure(IllegalArgumentException("Choose a catalog extension that supports this link."))
        return Result.success(chosen.manifest.id)
    }

    fun toggleCatalogHome() {
        val cat = _state.value.catalog
        if (cat.homeFeedActive()) {
            cancelCatalog()
            val hidden = cat.result?.let { Triple(cat.request, it, cat.selected) }
            _state.update {
                it.copy(
                    catalog = it.catalog.copy(
                        request = null,
                        result = null,
                        selected = emptySet(),
                        hiddenHome = hidden,
                        trail = emptyList(),
                        error = null,
                        lastFailed = null,
                    ),
                )
            }
            return
        }
        val provider = chosenCatalogProvider()?.manifest?.id
        if (provider == null) {
            _state.update { it.copy(catalog = it.catalog.copy(error = "Choose a catalog extension first.")) }
            return
        }
        val hidden = cat.hiddenHome
        if (cat.provider == provider && hidden != null) {
            _state.update {
                it.copy(
                    catalog = it.catalog.copy(
                        request = hidden.first,
                        result = hidden.second,
                        selected = hidden.third,
                        hiddenHome = null,
                        error = null,
                    ),
                )
            }
            return
        }
        _state.update { it.copy(catalog = it.catalog.copy(trail = emptyList())) }
        startCatalog(CatalogRequest(provider, CatalogQuery.Home), cursor = null)
    }

    fun catalogMore() {
        val cat = _state.value.catalog
        if (cat.busy) return
        val req = cat.request ?: return
        val next = cat.result?.next ?: return
        startCatalog(req, cursor = next)
    }

    fun retryCatalog() {
        val (req, cursor) = _state.value.catalog.lastFailed ?: return
        startCatalog(req, cursor)
    }

    fun cancelCatalog() {
        catalogCancelToken?.cancel()
        catalogCancelToken = null
        catalogJob?.cancel()
        catalogJob = null
        _state.update { it.copy(catalog = it.catalog.copy(busy = false, activeProvider = null)) }
    }

    fun catalogBack() {
        cancelCatalog()
        _state.update { s ->
            val last = s.catalog.trail.lastOrNull() ?: return@update s
            s.copy(
                catalog = s.catalog.copy(
                    provider = last.request.provider,
                    request = last.request,
                    result = last.result,
                    selected = last.selected,
                    trail = s.catalog.trail.dropLast(1),
                    lastFailed = null,
                    error = null,
                ),
            )
        }
    }

    fun toggleCatalogTrackSelected(url: String) {
        _state.update { s ->
            val next = if (url in s.catalog.selected) s.catalog.selected - url else s.catalog.selected + url
            s.copy(catalog = s.catalog.copy(selected = next))
        }
    }

    fun selectAllCatalogTracks() {
        _state.update { s ->
            val page = s.catalog.result ?: return@update s
            val tracks = page.items.filter { it.kind == CatalogItemKind.TRACK }.map { it.url }.toSet()
            val allSelected = tracks.isNotEmpty() && tracks.all { it in s.catalog.selected }
            s.copy(catalog = s.catalog.copy(selected = if (allSelected) emptySet() else tracks))
        }
    }

    fun clearCatalogSelection() {
        _state.update { it.copy(catalog = it.catalog.copy(selected = emptySet())) }
    }

    fun prepareCatalogTracks() {
        val s = _state.value
        val result = s.catalog.result ?: return
        val existing = s.urlInput.split(Regex("\\s+")).toSet()
        val urls = result.items
            .filter { it.kind == CatalogItemKind.TRACK && it.url in s.catalog.selected && it.url !in existing }
            .map { it.url }
        val draft = s.urlInput.trim()
        val added = urls.joinToString(" ")
        val nextUrl = if (urls.isEmpty()) {
            s.urlInput
        } else if (draft.isEmpty()) {
            added
        } else {
            "$draft $added"
        }
        _state.update {
            it.copy(
                urlInput = nextUrl,
                batchDestination = if (urls.isNotEmpty()) null else it.batchDestination,
                catalog = it.catalog.copy(selected = emptySet()),
                page = if (s.catalog.selected.isNotEmpty()) AppPage.DOWNLOADS else it.page,
            )
        }
    }

    private fun startCatalog(request: CatalogRequest, cursor: String?) {
        if (_state.value.importingCount > 0) {
            warn("Wait for the extension packages to finish installing.")
            return
        }
        val installed = catalogProviders().firstOrNull { it.manifest.id == request.provider }
        if (installed == null) {
            _state.update { it.copy(catalog = it.catalog.copy(error = "The catalog extension is unavailable.")) }
            return
        }
        cancelCatalog()
        val cleanCursor = cursor?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
        val append = cleanCursor != null
        _state.update { s ->
            s.copy(
                catalog = s.catalog.copy(
                    provider = request.provider,
                    error = null,
                    busy = true,
                    activeProvider = request.provider,
                    result = if (!append) null else s.catalog.result,
                    hiddenHome = if (!append) null else s.catalog.hiddenHome,
                    selected = if (!append) emptySet() else s.catalog.selected,
                ),
            )
        }
        val token = CancellationToken()
        catalogCancelToken = token
        catalogJob = viewModelScope.launch {
            val res = runtime.runCatalog(installed, request.query, cleanCursor, token)
            if (token.isCancelled()) return@launch
            _state.update { s ->
                res.fold(
                    onSuccess = { page ->
                        val merged = if (append && s.catalog.result != null) {
                            s.catalog.result.append(page)
                        } else {
                            page
                        }
                        s.copy(
                            catalog = s.catalog.copy(
                                busy = false,
                                activeProvider = null,
                                result = merged,
                                request = request,
                                lastFailed = null,
                            ),
                        )
                    },
                    onFailure = { err ->
                        s.copy(
                            catalog = s.catalog.copy(
                                busy = false,
                                activeProvider = null,
                                lastFailed = request to cleanCursor,
                                error = err.message ?: "The extension returned no catalog results.",
                            ),
                        )
                    },
                )
            }
        }
    }

    // ------------------------------------------------------------ Library

    fun setSearchInput(text: String) {
        _state.update { it.copy(searchInput = text) }
    }

    fun setLibrarySort(sort: LibrarySort) {
        _state.update { it.copy(librarySort = sort) }
    }

    fun setLibraryService(service: String?) {
        _state.update { it.copy(libraryService = service) }
    }

    fun setLibraryStatusFilter(filter: LibraryStatusFilter) {
        _state.update { it.copy(libraryStatusFilter = filter) }
    }

    fun entrySelectionKey(entry: LibraryEntry): Pair<Long, String> {
        return entry.date to (entry.mainFile() ?: entry.url)
    }

    fun entryIsMissing(entry: LibraryEntry, s: FlacoraUiState = _state.value): Boolean {
        val main = entry.mainFile() ?: return false
        return s.libraryFiles[main]?.exists == false
    }

    fun entryHasLyrics(entry: LibraryEntry, s: FlacoraUiState = _state.value): Boolean {
        val main = entry.mainFile() ?: return false
        return s.libraryFiles[main]?.sidecars?.any { (label, _) ->
            label in setOf("LRC", "TTML", "SRT")
        } == true
    }

    fun libraryUrlSet(s: FlacoraUiState = _state.value): Set<String> {
        return s.history.filter { entry ->
            entry.url.isNotEmpty() && (entry.mainFile()?.let { s.libraryFiles[it]?.exists } ?: true)
        }.map { it.url }.toSet()
    }

    fun activeLibraryService(s: FlacoraUiState = _state.value): String? {
        val svc = s.libraryService ?: return null
        return if (s.history.any { it.service.equals(svc, ignoreCase = true) }) svc else null
    }

    fun activeLibraryStatusFilter(s: FlacoraUiState = _state.value): LibraryStatusFilter {
        return when (s.libraryStatusFilter) {
            LibraryStatusFilter.ALL -> LibraryStatusFilter.ALL
            LibraryStatusFilter.MISSING ->
                if (s.history.any { entryIsMissing(it, s) }) LibraryStatusFilter.MISSING else LibraryStatusFilter.ALL
            LibraryStatusFilter.HAS_LYRICS ->
                if (s.history.any { entryHasLyrics(it, s) }) LibraryStatusFilter.HAS_LYRICS else LibraryStatusFilter.ALL
        }
    }

    fun filteredHistory(s: FlacoraUiState = _state.value): List<Pair<Int, LibraryEntry>> {
        val query = s.searchInput.trim()
        val serviceFilter = activeLibraryService(s)
        val statusFilter = activeLibraryStatusFilter(s)
        val filtered = s.history.mapIndexed { idx, entry -> idx to entry }
            .filter { (_, e) ->
                if (serviceFilter != null && !e.service.equals(serviceFilter, ignoreCase = true)) {
                    return@filter false
                }
                when (statusFilter) {
                    LibraryStatusFilter.MISSING -> if (!entryIsMissing(e, s)) return@filter false
                    LibraryStatusFilter.HAS_LYRICS -> if (!entryHasLyrics(e, s)) return@filter false
                    LibraryStatusFilter.ALL -> {}
                }
                if (query.isEmpty()) return@filter true
                listOf(e.title, e.artist, e.album, e.service, e.extension, e.quality).any {
                    it.contains(query, ignoreCase = true)
                }
            }
        return when (s.librarySort) {
            LibrarySort.NEWEST -> filtered
            LibrarySort.TITLE -> filtered.sortedWith(compareBy({ it.second.title.lowercase() }, { it.second.artist.lowercase() }))
            LibrarySort.ARTIST -> filtered.sortedWith(compareBy({ it.second.artist.lowercase() }, { it.second.title.lowercase() }))
        }
    }

    fun toggleLibrarySelectMode() {
        _state.update { s ->
            val next = !s.librarySelectMode
            s.copy(
                librarySelectMode = next,
                librarySelected = if (!next) emptySet() else s.librarySelected,
                libraryBatchLookupOpen = if (!next) false else s.libraryBatchLookupOpen,
            )
        }
    }

    fun toggleLibraryEntrySelected(index: Int) {
        _state.update { s ->
            val entry = s.history.getOrNull(index) ?: return@update s
            val key = entrySelectionKey(entry)
            val next = if (key in s.librarySelected) s.librarySelected - key else s.librarySelected + key
            s.copy(
                librarySelected = next,
                libraryBatchLookupOpen = if (next.isEmpty()) false else s.libraryBatchLookupOpen,
            )
        }
    }

    fun selectVisibleLibrary() {
        _state.update { s ->
            val visible = filteredHistory(s).map { entrySelectionKey(it.second) }.toSet()
            s.copy(librarySelected = s.librarySelected + visible)
        }
    }

    fun clearLibrarySelection() {
        _state.update { it.copy(librarySelected = emptySet(), libraryBatchLookupOpen = false) }
    }

    fun toggleLibraryBatchLookup() {
        _state.update { it.copy(libraryBatchLookupOpen = !it.libraryBatchLookupOpen) }
    }

    fun removeSelectedEntries() {
        val s = _state.value
        if (s.librarySelected.isEmpty()) return
        val kept = mutableListOf<LibraryEntry>()
        val removed = mutableListOf<LibraryEntry>()
        for (entry in s.history) {
            if (entrySelectionKey(entry) in s.librarySelected) removed.add(entry) else kept.add(entry)
        }
        _state.update {
            it.copy(
                history = kept,
                librarySelected = emptySet(),
                libraryBatchLookupOpen = false,
                librarySelectMode = if (kept.isEmpty()) false else it.librarySelectMode,
                lookupPicker = null,
                trackInspector = null,
            )
        }
        if (removed.isNotEmpty()) {
            saveHistory()
            refreshLibraryFiles()
            successUndo(
                "Removed ${removed.size} selected item${if (removed.size == 1) "" else "s"}",
                UndoAction.History(removed),
            )
        }
    }

    fun removeEntry(index: Int) {
        val s = _state.value
        if (index !in s.history.indices) return
        val removed = s.history[index]
        val nextHistory = s.history.toMutableList().apply { removeAt(index) }
        val nextSelected = s.librarySelected - entrySelectionKey(removed)
        _state.update {
            it.copy(
                history = nextHistory,
                librarySelected = nextSelected,
                libraryBatchLookupOpen = if (nextSelected.isEmpty()) false else it.libraryBatchLookupOpen,
                lookupPicker = null,
                trackInspector = null,
            )
        }
        saveHistory()
        refreshLibraryFiles()
        successUndo("Removed \"${removed.title}\" from Library", UndoAction.History(listOf(removed)))
    }

    fun clearHistory() {
        val s = _state.value
        if (s.history.isEmpty()) return
        val saved = s.history
        _state.update {
            it.copy(
                history = emptyList(),
                librarySelectMode = false,
                librarySelected = emptySet(),
                libraryBatchLookupOpen = false,
                lookupPicker = null,
                trackInspector = null,
            )
        }
        saveHistory()
        refreshLibraryFiles()
        successUndo(
            "Cleared ${saved.size} library item${if (saved.size == 1) "" else "s"}",
            UndoAction.History(saved),
        )
    }

    fun removeMissingEntries() {
        val s = _state.value
        val kept = mutableListOf<LibraryEntry>()
        val removed = mutableListOf<LibraryEntry>()
        val nextSel = s.librarySelected.toMutableSet()
        for (entry in s.history) {
            if (entryIsMissing(entry, s)) {
                nextSel.remove(entrySelectionKey(entry))
                removed.add(entry)
            } else {
                kept.add(entry)
            }
        }
        _state.update {
            it.copy(
                history = kept,
                librarySelected = nextSel,
                libraryBatchLookupOpen = if (nextSel.isEmpty()) false else it.libraryBatchLookupOpen,
                lookupPicker = if (removed.isNotEmpty()) null else it.lookupPicker,
                trackInspector = if (removed.isNotEmpty()) null else it.trackInspector,
            )
        }
        if (removed.isNotEmpty()) {
            saveHistory()
            refreshLibraryFiles()
            successUndo(
                "Removed ${removed.size} missing item${if (removed.size == 1) "" else "s"}",
                UndoAction.History(removed),
            )
        }
    }

    fun toggleLookupPicker(date: Long, flacFile: String) {
        val target = date to flacFile
        _state.update {
            it.copy(
                trackInspector = null,
                lookupPicker = if (it.lookupPicker == target) null else target,
            )
        }
    }

    fun toggleTrackInspector(date: Long, mainFile: String) {
        val target = date to mainFile
        val current = _state.value.trackInspector
        if (current == target) {
            _state.update { it.copy(trackInspector = null) }
            return
        }
        _state.update { it.copy(lookupPicker = null, trackInspector = target) }
        if (mainFile !in _state.value.trackSpecs) {
            viewModelScope.launch(Dispatchers.IO) {
                val specs = LibraryStore.readTrackSpecs(File(mainFile))
                withContext(Dispatchers.Main) {
                    _state.update { it.copy(trackSpecs = it.trackSpecs + (mainFile to specs)) }
                }
            }
        }
    }

    fun redownloadEntry(index: Int) {
        val url = _state.value.history.getOrNull(index)?.url?.trim()?.takeIf { it.isNotEmpty() } ?: return
        _state.update { it.copy(urlInput = url, batchDestination = null, page = AppPage.DOWNLOADS) }
        enqueue()
    }

    fun entriesForExport(): List<LibraryEntry> {
        val s = _state.value
        return if (s.librarySelected.isNotEmpty()) {
            s.history.filter { entrySelectionKey(it) in s.librarySelected }
        } else {
            filteredHistory(s).map { it.second }
        }
    }

    fun exportLibraryToUri(uri: Uri, isCsv: Boolean) {
        val entries = entriesForExport()
        if (entries.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val payload = LibraryStore.buildExportPayload(entries, isCsv)
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload)
                } ?: throw IllegalStateException("Could not open export file")
                entries.size
            }
            withContext(Dispatchers.Main) {
                res.fold(
                    onSuccess = { count ->
                        success("Exported $count track${if (count == 1) "" else "s"}")
                    },
                    onFailure = { err ->
                        error("Could not export library: ${err.message}")
                    },
                )
            }
        }
    }

    fun refreshLibraryFiles() {
        val serial = ++libraryScanSerial
        val history = _state.value.history
        if (history.isEmpty()) {
            _state.update { it.copy(libraryFiles = emptyMap()) }
            return
        }
        val audioPaths = history.mapNotNull { it.mainFile() }
        viewModelScope.launch(Dispatchers.IO) {
            val inspected = LibraryStore.inspectFiles(audioPaths)
            withContext(Dispatchers.Main) {
                if (serial == libraryScanSerial) {
                    _state.update { it.copy(libraryFiles = inspected) }
                }
            }
        }
    }

    private fun saveHistory() {
        synchronized(historyMutex) {
            if (historySaving) {
                historyDirty = true
                return
            }
            historySaving = true
        }
        val snapshot = _state.value.history
        viewModelScope.launch(Dispatchers.IO) {
            val res = LibraryStore.save(paths, snapshot)
            val rerun: Boolean
            synchronized(historyMutex) {
                historySaving = false
                rerun = historyDirty
                historyDirty = false
            }
            withContext(Dispatchers.Main) {
                res.onFailure { error("Could not save the history: ${it.message}") }
                if (rerun) saveHistory()
            }
        }
    }

    // ------------------------------------------------------------ Extensions

    fun setExtensionFilter(kind: ExtensionKind?) {
        _state.update { it.copy(extensionFilter = kind) }
    }

    fun toggleExtensionSettings(id: String) {
        _state.update {
            it.copy(extensionSettingsOpenId = if (it.extensionSettingsOpenId == id) null else id)
        }
    }

    fun importPackageUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val context = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val queued = mutableListOf<Pair<String, ByteArray>>()
            val rejected = mutableListOf<String>()
            for (uri in uris) {
                val name = resolveDisplayName(uri) ?: "package.fext"
                val ext = File(name).extension.lowercase()
                if (ext !in ExtensionPackageStore.PACKAGE_EXTENSIONS) {
                    rejected.add(name)
                    continue
                }
                val bytes = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
                if (bytes != null) queued.add(name to bytes) else rejected.add(name)
            }
            withContext(Dispatchers.Main) {
                if (rejected.isNotEmpty()) {
                    warn("${rejected.joinToString(", ")} is not an extension. Pick a .fext file to install one.")
                }
                if (queued.isNotEmpty()) {
                    importQueue.addAll(queued)
                    _state.update { it.copy(importingCount = it.importingCount + queued.size) }
                    if (!importRunning) processNextImport()
                }
            }
        }
    }

    private fun processNextImport() {
        val next = importQueue.pollFirst() ?: run {
            importRunning = false
            return
        }
        importRunning = true
        val (name, bytes) = next
        val s = _state.value
        val inUse = buildSet {
            addAll(s.removing)
            addAll(s.installed.filter { it.manifest.status.isNotEmpty() && it.manifest.id in s.checkingExtensions }.map { it.manifest.id })
            s.catalog.activeProvider?.let(::add)
            addAll(s.jobs.filter { !it.isFinished }.map { it.extension.manifest.id })
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = ExtensionPackageStore.installFromBytes(
                paths = paths,
                packageBytes = bytes,
                canReplace = { id -> id !in inUse },
                supportedBuiltInIds = BuiltInExtensions.SUPPORTED_IDS,
            )
            withContext(Dispatchers.Main) {
                _state.update { it.copy(importingCount = (it.importingCount - 1).coerceAtLeast(0)) }
                res.fold(
                    onSuccess = { installed ->
                        success("Installed ${installed.manifest.name} ${installed.manifest.version} from $name")
                        addInstalled(installed)
                    },
                    onFailure = { err ->
                        error("$name: ${err.message}")
                    },
                )
                if (_state.value.importingCount == 0) {
                    importRunning = false
                    pendingChecksAfterImport.toList().also { pendingChecksAfterImport.clear() }
                        .forEach(::checkExtensionStatus)
                    applyWaitingBatchServices()
                    pump()
                } else {
                    processNextImport()
                }
            }
        }
    }

    private fun applyWaitingBatchServices() {
        val waiting = _state.value.jobs.filter { it.status == JobStatus.Choosing && it.batchService != null }.map { it.id }
        if (waiting.isEmpty()) return
        waiting.forEach(::offerChoices)
        pump()
    }

    private fun addInstalled(installed: InstalledExtension) {
        val id = installed.manifest.id
        val alias = Extensions.legacyWebId(id)
        _state.update { s ->
            val filtered = s.installed.filterNot { it.manifest.id == id || it.manifest.id == alias }
            val nextInstalled = (filtered + installed).sortedBy { it.manifest.name.lowercase() }
            val nextCat = if (alias != null && s.catalog.provider == alias) {
                s.catalog.copy(provider = id)
            } else {
                s.catalog
            }
            s.copy(
                installed = nextInstalled,
                catalog = nextCat,
                extensionStatus = s.extensionStatus - id - (alias ?: ""),
            )
        }
        pendingChecksAfterImport.add(id)
    }

    fun restoreBuiltInExtensions() {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = BuiltInExtensions.restoreMissingBuiltIns(getApplication(), paths)
            withContext(Dispatchers.Main) {
                _state.update { it.copy(installed = updated) }
                success("Restored built-in Android extensions.")
                checkAllExtensions()
            }
        }
    }

    fun removeExtension(id: String) {
        val s = _state.value
        if (s.importingCount > 0) return
        val ext = s.installed.firstOrNull { it.manifest.id == id } ?: return
        if (ext.manifest.status.isNotEmpty() && id in s.checkingExtensions) {
            warn("Wait for this extension's status check to finish before removing it.")
            return
        }
        if (runningExtension(id, s)) {
            warn("Wait for this extension's active jobs to finish before removing it.")
            return
        }
        _state.update { it.copy(removing = it.removing + id, confirmAction = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val res = ExtensionPackageStore.remove(paths, id)
            withContext(Dispatchers.Main) {
                _state.update { it.copy(removing = it.removing - id) }
                res.fold(
                    onSuccess = {
                        forgetExtension(id)
                        success("Removed ${ext.manifest.name}")
                    },
                    onFailure = { err -> error(err.message ?: "Could not remove $id") },
                )
            }
        }
    }

    fun removeAllExtensionsBlocker(s: FlacoraUiState = _state.value): String? {
        return when {
            s.importingCount > 0 -> "Wait for the current installation to finish."
            s.removing.isNotEmpty() -> "Wait for the current removal to finish."
            s.installed.any {
                runningExtension(it.manifest.id, s) ||
                    (it.manifest.status.isNotEmpty() && it.manifest.id in s.checkingExtensions)
            } -> "Wait for active jobs and extension checks to finish."
            else -> null
        }
    }

    fun removeAllExtensions() {
        val s = _state.value
        if (s.installed.isEmpty()) return
        removeAllExtensionsBlocker(s)?.let { reason ->
            warn(reason)
            return
        }
        val ids = s.installed.map { it.manifest.id }
        _state.update { it.copy(confirmAction = null, removing = it.removing + ids) }
        viewModelScope.launch(Dispatchers.IO) {
            val results = ids.map { id -> id to ExtensionPackageStore.remove(paths, id) }
            withContext(Dispatchers.Main) {
                var removedCount = 0
                var firstError: String? = null
                for ((id, res) in results) {
                    _state.update { it.copy(removing = it.removing - id) }
                    res.fold(
                        onSuccess = {
                            forgetExtension(id)
                            removedCount++
                        },
                        onFailure = { err -> if (firstError == null) firstError = err.message },
                    )
                }
                if (firstError != null) {
                    error("Removed $removedCount of ${results.size} extensions. $firstError")
                } else {
                    success("Removed $removedCount extension${if (removedCount == 1) "" else "s"}")
                }
            }
        }
    }

    private fun forgetExtension(id: String) {
        statusQueue.remove(id)
        activeChecks.remove(id)
        pendingChecksAfterImport.remove(id)
        _state.update { s ->
            val nextInstalled = s.installed.filterNot { it.manifest.id == id }
            val nextFilter = s.extensionFilter?.takeIf { k -> nextInstalled.any { it.manifest.kind == k } }
            val nextCat = if (s.catalog.provider == id) {
                s.catalog.copy(provider = null, result = null, request = null, lastFailed = null, hiddenHome = null, selected = emptySet(), error = null)
            } else {
                s.catalog
            }
            s.copy(
                installed = nextInstalled,
                extensionStatus = s.extensionStatus - id,
                checkingExtensions = s.checkingExtensions - id,
                extensionSettingsOpenId = if (s.extensionSettingsOpenId == id) null else s.extensionSettingsOpenId,
                extensionFilter = nextFilter,
                catalog = nextCat,
            )
        }
    }

    fun runningExtension(id: String, s: FlacoraUiState = _state.value): Boolean {
        return s.catalog.activeProvider == id || s.jobs.any { it.extension.manifest.id == id && !it.isFinished }
    }

    fun checkAllExtensions() {
        val s = _state.value
        if (s.importingCount > 0) return
        s.installed.forEach { checkExtensionStatus(it.manifest.id) }
    }

    fun checkExtensionStatus(id: String) {
        val s = _state.value
        if (id in activeChecks || id in s.removing || statusQueue.contains(id)) return
        if (s.installed.none { it.manifest.id == id }) return
        statusQueue.addLast(id)
        pumpStatusChecks()
    }

    private fun pumpStatusChecks() {
        val s = _state.value
        if (s.importingCount > 0) return
        var browserBusy = s.jobs.any { it.isRunning && it.extension.manifest.browser } ||
            s.installed.any { it.manifest.browser && it.manifest.status.isNotEmpty() && it.manifest.id in activeChecks }

        var scanned = 0
        val total = statusQueue.size
        while (activeChecks.size < MAX_CONCURRENT_CHECKS && scanned < total) {
            val id = statusQueue.pollFirst() ?: break
            scanned++
            if (id in activeChecks || id in s.removing) continue
            val installed = _state.value.installed.firstOrNull { it.manifest.id == id } ?: continue
            val needsBrowser = installed.manifest.browser && installed.manifest.status.isNotEmpty()
            if (needsBrowser && browserBusy) {
                statusQueue.addLast(id)
                continue
            }
            if (needsBrowser) browserBusy = true
            val checkSerial = ++statusSerial
            activeChecks[id] = checkSerial
            _state.update { it.copy(checkingExtensions = activeChecks.keys.toSet()) }

            viewModelScope.launch(Dispatchers.IO) {
                val status = StatusChecker.checkStatus(paths, installed, runtime)
                withContext(Dispatchers.Main) {
                    if (activeChecks[id] == checkSerial) {
                        activeChecks.remove(id)
                        _state.update { cur ->
                            cur.copy(
                                checkingExtensions = activeChecks.keys.toSet(),
                                extensionStatus = cur.extensionStatus + (id to status),
                            )
                        }
                        pumpStatusChecks()
                        pump()
                    }
                }
            }
        }
        _state.update { it.copy(checkingExtensions = (activeChecks.keys + statusQueue).toSet()) }
    }

    fun servicesOf(id: String, declared: List<String>, s: FlacoraUiState = _state.value): List<String> {
        val status = s.extensionStatus[id]
        return if (status is ExtensionStatus.Services) status.services else declared
    }

    fun checkExtensionUpdates() {
        if (_state.value.extensionUpdateCheck == ExtensionUpdateCheckState.CHECKING) return
        _state.update { it.copy(extensionUpdateCheck = ExtensionUpdateCheckState.CHECKING) }
        viewModelScope.launch(Dispatchers.IO) {
            val res = UpdateCheckers.checkExtensionUpdates(runtime.httpClient)
            withContext(Dispatchers.Main) {
                res.fold(
                    onSuccess = { versions ->
                        _state.update {
                            it.copy(
                                extensionVersions = versions,
                                extensionUpdateCheck = ExtensionUpdateCheckState.READY,
                                extensionUpdateError = null,
                            )
                        }
                    },
                    onFailure = { err ->
                        _state.update {
                            it.copy(
                                extensionUpdateCheck = ExtensionUpdateCheckState.FAILED,
                                extensionUpdateError = err.message,
                            )
                        }
                    },
                )
            }
        }
    }

    // ------------------------------------------------------------ Settings & Updates

    private fun writableOutputDir(settings: AppSettings = _state.value.settings): String {
        val candidate = File(settings.output)
        return if (settings.outputTreeUri == null && ExtensionPackageStore.isWritableDirectory(candidate)) {
            candidate.absolutePath
        } else {
            paths.defaultDownloadsDir.apply { mkdirs() }.absolutePath
        }
    }

    fun setOutputFolder(path: String, treeUri: String? = null) {
        updateSettings { it.copy(output = path, outputTreeUri = treeUri) }
    }

    fun resetDefaultOutput() {
        updateSettings { it.copy(output = paths.defaultDownloadsDir.absolutePath, outputTreeUri = null) }
    }

    fun setOutputLayout(layout: OutputLayout) {
        updateSettings { it.copy(layout = layout) }
    }

    fun toggleAutoTag() {
        updateSettings { it.copy(autoTag = !it.autoTag) }
    }

    fun setMaxConcurrentJobs(count: Int) {
        val clamped = count.coerceIn(1, 4)
        if (_state.value.settings.maxConcurrentJobs != clamped) {
            updateSettings { it.copy(maxConcurrentJobs = clamped) }
            pump()
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        updateSettings { it.copy(theme = mode) }
    }

    fun setThemePreset(preset: ThemePreset) {
        updateSettings { it.copy(themePreset = preset) }
    }

    fun clearCoverCache() {
        val s = _state.value
        val keep = s.jobs.mapNotNull { it.cover } + s.history.mapNotNull { it.cover }
        viewModelScope.launch(Dispatchers.IO) {
            LibraryStore.pruneUnusedCovers(paths, keep)
        }
        success("Cleaned unused cached cover artwork.")
    }

    fun refreshTools() {
        viewModelScope.launch(Dispatchers.IO) {
            val wvAvailable = runtime.webViewBridge.isAvailable()
            val info = ToolsInfo(
                flacEngine = "Built-in FLAC Codec v1.0",
                webViewEngine = if (wvAvailable) "Android System WebView" else null,
                storageReady = true,
            )
            withContext(Dispatchers.Main) {
                _state.update { it.copy(tools = info) }
            }
        }
    }

    fun recheckAppUpdate() {
        if (_state.value.checkingAppUpdate) return
        _state.update { it.copy(checkingAppUpdate = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val res = UpdateCheckers.checkAppUpdate(runtime.httpClient)
            withContext(Dispatchers.Main) {
                _state.update { it.copy(checkingAppUpdate = false) }
                res.fold(
                    onSuccess = { release ->
                        if (release != null) {
                            _state.update { it.copy(availableUpdate = release) }
                            success("Flacora v${release.version} is available.")
                        } else {
                            _state.update { it.copy(availableUpdate = null) }
                            success("Flacora v${UpdateCheckers.CURRENT_VERSION} is up to date.")
                        }
                    },
                    onFailure = { err -> warn(err.message ?: "Could not check for updates.") },
                )
            }
        }
    }

    private fun checkAppUpdateBackground() {
        viewModelScope.launch(Dispatchers.IO) {
            val release = UpdateCheckers.checkAppUpdate(runtime.httpClient).getOrNull()
            if (release != null) {
                withContext(Dispatchers.Main) {
                    _state.update { it.copy(availableUpdate = release) }
                }
            }
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        _state.update { it.copy(settings = transform(it.settings)) }
        saveSettings()
    }

    private fun saveSettings() {
        synchronized(settingsMutex) {
            if (settingsSaving) {
                settingsDirty = true
                return
            }
            settingsSaving = true
        }
        val snapshot = _state.value.settings
        viewModelScope.launch(Dispatchers.IO) {
            val res = ExtensionPackageStore.saveSettings(paths, snapshot)
            val rerun: Boolean
            synchronized(settingsMutex) {
                settingsSaving = false
                rerun = settingsDirty
                settingsDirty = false
            }
            withContext(Dispatchers.Main) {
                res.onFailure { error("Could not save settings: ${it.message}") }
                if (rerun) saveSettings()
            }
        }
    }

    // ------------------------------------------------------------ Audio Player & File Opening

    fun playOrOpenFile(
        path: String,
        title: String = File(path).nameWithoutExtension,
        artist: String = "",
        coverPath: String? = null,
    ) {
        val file = File(path)
        if (!file.isFile) {
            error("File not found: $path")
            return
        }
        val ext = file.extension.lowercase()
        if (ext in setOf("lrc", "ttml", "srt", "vtt", "txt", "json")) {
            viewModelScope.launch(Dispatchers.IO) {
                val text = runCatching { file.readText().take(256 * 1024) }.getOrElse { "Could not read file: ${it.message}" }
                withContext(Dispatchers.Main) {
                    _state.update { it.copy(sidecarPreview = SidecarPreview(file.name, path, text)) }
                }
            }
            return
        }
        if (app.flacora.android.core.OutputSecurity.isAudioFile(path)) {
            startInAppPlayback(path, title, artist, coverPath)
            return
        }
        openExternally(path)
    }

    fun dismissSidecarPreview() {
        _state.update { it.copy(sidecarPreview = null) }
    }

    private fun startInAppPlayback(path: String, title: String, artist: String, coverPath: String?) {
        val player = exoPlayer ?: ExoPlayer.Builder(getApplication()).build().also { p ->
            exoPlayer = p
            p.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.update { s -> s.copy(player = s.player?.copy(isPlaying = isPlaying)) }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        _state.update { s ->
                            s.copy(player = s.player?.copy(durationMs = p.duration.coerceAtLeast(0L)))
                        }
                    } else if (playbackState == Player.STATE_ENDED) {
                        _state.update { s ->
                            s.copy(player = s.player?.copy(isPlaying = false, positionMs = 0L))
                        }
                    }
                }
            })
        }
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
        player.prepare()
        player.play()
        _state.update {
            it.copy(
                player = AudioPlayerState(
                    filePath = path,
                    title = title,
                    artist = artist,
                    coverPath = coverPath,
                    isPlaying = true,
                    positionMs = 0L,
                    durationMs = player.duration.coerceAtLeast(0L),
                ),
            )
        }
        playerTickJob?.cancel()
        playerTickJob = viewModelScope.launch {
            while (true) {
                delay(400L)
                val p = exoPlayer ?: break
                _state.update { s ->
                    s.player?.let { cur ->
                        s.copy(
                            player = cur.copy(
                                positionMs = p.currentPosition.coerceAtLeast(0L),
                                durationMs = p.duration.coerceAtLeast(0L),
                                isPlaying = p.isPlaying,
                            ),
                        )
                    } ?: s
                }
            }
        }
    }

    fun togglePlayPause() {
        val p = exoPlayer ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    fun seekPlayer(positionMs: Long) {
        exoPlayer?.seekTo(positionMs)
        _state.update { s -> s.player?.let { cur -> s.copy(player = cur.copy(positionMs = positionMs)) } ?: s }
    }

    fun stopPlayer() {
        playerTickJob?.cancel()
        playerTickJob = null
        exoPlayer?.stop()
        _state.update { it.copy(player = null) }
    }

    fun openExternally(path: String) {
        val context = getApplication<Application>()
        val file = File(path)
        if (!file.exists()) {
            error("File not found: $path")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val mime = when (file.extension.lowercase()) {
                "flac" -> "audio/flac"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "ogg", "opus" -> "audio/ogg"
                "wav" -> "audio/wav"
                "lrc", "ttml", "srt", "txt" -> "text/plain"
                "json" -> "application/json"
                else -> "*/*"
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { err ->
            error("Could not open ${file.name}: ${err.message}")
        }
    }

    fun shareFile(path: String) {
        val context = getApplication<Application>()
        val file = File(path)
        if (!file.isFile) {
            error("File not found: $path")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "audio/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { err ->
            error("Could not share ${file.name}: ${err.message}")
        }
    }

    // ------------------------------------------------------------ Toasts & Undo

    fun success(message: String) {
        discardUndo()
        showInfo(message, hasUndo = false)
    }

    fun successUndo(message: String, action: UndoAction) {
        discardUndo()
        undoAction = action
        showInfo(message, hasUndo = true)
    }

    fun warn(message: String) {
        showNotice(ToastTone.WARNING, message)
    }

    fun error(message: String) {
        showNotice(ToastTone.ERROR, message)
    }

    fun dismissInfo() {
        infoDismissJob?.cancel()
        _state.update { it.copy(infoToast = null) }
        discardUndo()
    }

    fun dismissNotice() {
        noticeDismissJob?.cancel()
        _state.update { it.copy(noticeToast = null) }
    }

    private fun discardUndo() {
        if (undoAction is UndoAction.History) {
            undoAction = null
            pruneUnusedCovers()
        } else {
            undoAction = null
        }
    }

    private fun pruneUnusedCovers() {
        val s = _state.value
        val keep = s.history.mapNotNull { it.cover } + s.jobs.mapNotNull { it.cover }
        viewModelScope.launch(Dispatchers.IO) {
            LibraryStore.pruneUnusedCovers(paths, keep)
        }
    }

    fun undoLast() {
        infoDismissJob?.cancel()
        _state.update { it.copy(infoToast = null) }
        when (val action = undoAction.also { undoAction = null }) {
            is UndoAction.History -> {
                _state.update { s ->
                    val merged = s.history.toMutableList()
                    for (entry in action.entries) {
                        val dup = merged.any {
                            it.date == entry.date && it.url == entry.url && it.files == entry.files
                        }
                        if (!dup) merged.add(entry)
                    }
                    val sorted = merged.sortedByDescending { it.date }.take(LibraryStore.LIMIT)
                    s.copy(history = sorted)
                }
                saveHistory()
                refreshLibraryFiles()
            }
            is UndoAction.FinishedJobs -> {
                _state.update { s ->
                    s.copy(jobs = (s.jobs + action.jobs).sortedBy { it.id })
                }
            }
            null -> {}
        }
    }

    private fun showInfo(message: String, hasUndo: Boolean) {
        val id = nextToastId++
        _state.update { it.copy(infoToast = ToastMessage(id, ToastTone.SUCCESS, message, hasUndo)) }
        infoDismissJob?.cancel()
        infoDismissJob = viewModelScope.launch {
            delay(if (hasUndo) 6000L else 2500L)
            if (_state.value.infoToast?.id == id) {
                dismissInfo()
            }
        }
    }

    private fun showNotice(tone: ToastTone, message: String) {
        val id = nextToastId++
        _state.update { it.copy(noticeToast = ToastMessage(id, tone, message, false)) }
        noticeDismissJob?.cancel()
        noticeDismissJob = viewModelScope.launch {
            delay(4000L)
            if (_state.value.noticeToast?.id == id) {
                dismissNotice()
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        } ?: uri.lastPathSegment
    }

    override fun onCleared() {
        exoPlayer?.release()
        exoPlayer = null
        catalogCancelToken?.cancel()
        _state.value.jobs.forEach { it.cancellation?.cancel() }
        super.onCleared()
    }
}
