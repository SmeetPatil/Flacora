package app.flacora.android.state

import app.flacora.android.core.AppRelease
import app.flacora.android.core.AppSettings
import app.flacora.android.core.CatalogResultPage
import app.flacora.android.core.ExtensionKind
import app.flacora.android.core.ExtensionStatus
import app.flacora.android.core.ExtensionUpdateCheckState
import app.flacora.android.core.InstalledExtension
import app.flacora.android.core.LibraryEntry
import app.flacora.android.core.MusicService
import app.flacora.android.core.SemVer
import app.flacora.android.core.SidecarInfo
import app.flacora.android.core.ToolsInfo
import app.flacora.android.core.TrackSpecs
import app.flacora.android.engine.CatalogQuery

enum class AppPage(val label: String) {
    DOWNLOADS("Downloads"),
    CATALOG("Catalog"),
    LIBRARY("Library"),
    EXTENSIONS("Extensions"),
    SETTINGS("Settings"),
}

enum class QueueFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    CHOOSING("Choosing"),
    FAILED("Failed"),
    DONE("Done"),
}

enum class LibraryStatusFilter {
    ALL,
    HAS_LYRICS,
    MISSING,
}

enum class LibrarySort(val label: String) {
    NEWEST("Newest"),
    TITLE("Title"),
    ARTIST("Artist"),
}

sealed class ConfirmAction {
    data object CancelAll : ConfirmAction()
    data class RemoveExtension(val id: String) : ConfirmAction()
    data object RemoveAllExtensions : ConfirmAction()
}

enum class ToastTone {
    SUCCESS,
    WARNING,
    ERROR,
}

data class ToastMessage(
    val id: Long,
    val tone: ToastTone,
    val message: String,
    val hasUndo: Boolean = false,
)

sealed class UndoAction {
    data class History(val entries: List<LibraryEntry>) : UndoAction()
    data class FinishedJobs(val jobs: List<DownloadJob>) : UndoAction()
}

data class CatalogRequest(
    val provider: String,
    val query: CatalogQuery,
)

data class CatalogTrailEntry(
    val request: CatalogRequest,
    val result: CatalogResultPage,
    val selected: Set<String>,
)

data class CatalogState(
    val input: String = "",
    val provider: String? = null,
    val result: CatalogResultPage? = null,
    val selected: Set<String> = emptySet(),
    val error: String? = null,
    val request: CatalogRequest? = null,
    val lastFailed: Pair<CatalogRequest, String?>? = null,
    val trail: List<CatalogTrailEntry> = emptyList(),
    val hiddenHome: Triple<CatalogRequest?, CatalogResultPage, Set<String>>? = null,
    val busy: Boolean = false,
    val activeProvider: String? = null,
) {
    fun showingHome(): Boolean {
        if (result?.sections?.isNotEmpty() == true) return true
        val req = request ?: return false
        return when (val q = req.query) {
            is CatalogQuery.Home -> true
            is CatalogQuery.Open -> {
                val path = q.url.substringBefore('?').substringBefore('#').trimEnd('/')
                path.endsWith("/browse") || path.endsWith("/home") || path.count { it == '/' } <= 2
            }
            is CatalogQuery.Search -> false
        }
    }

    fun homeFeedActive(): Boolean {
        return if (busy) {
            request?.query is CatalogQuery.Home || showingHome()
        } else {
            result != null && showingHome()
        }
    }

    val canGoBack: Boolean get() = trail.isNotEmpty()
    val canRetry: Boolean get() = lastFailed != null && !busy
}

data class AudioPlayerState(
    val filePath: String,
    val title: String,
    val artist: String,
    val coverPath: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

data class SidecarPreview(
    val title: String,
    val path: String,
    val content: String,
)

data class FlacoraUiState(
    val page: AppPage = AppPage.DOWNLOADS,
    val urlInput: String = "",
    val batchDestination: Pair<String, MusicService>? = null,
    val searchInput: String = "",
    val catalog: CatalogState = CatalogState(),
    val loaded: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val installed: List<InstalledExtension> = emptyList(),
    val removing: Set<String> = emptySet(),
    val jobs: List<DownloadJob> = emptyList(),
    val queuePaused: Boolean = false,
    val queueFilter: QueueFilter = QueueFilter.ALL,
    val history: List<LibraryEntry> = emptyList(),
    val librarySort: LibrarySort = LibrarySort.NEWEST,
    val libraryService: String? = null,
    val libraryStatusFilter: LibraryStatusFilter = LibraryStatusFilter.ALL,
    val librarySelectMode: Boolean = false,
    val librarySelected: Set<Pair<Long, String>> = emptySet(),
    val libraryBatchLookupOpen: Boolean = false,
    val libraryFiles: Map<String, SidecarInfo> = emptyMap(),
    val lookupPicker: Pair<Long, String>? = null,
    val trackInspector: Pair<Long, String>? = null,
    val trackSpecs: Map<String, TrackSpecs?> = emptyMap(),
    val extensionSettingsOpenId: String? = null,
    val extensionFilter: ExtensionKind? = null,
    val tools: ToolsInfo? = null,
    val availableUpdate: AppRelease? = null,
    val checkingAppUpdate: Boolean = false,
    val extensionVersions: Map<String, SemVer> = emptyMap(),
    val extensionUpdateCheck: ExtensionUpdateCheckState = ExtensionUpdateCheckState.IDLE,
    val extensionUpdateError: String? = null,
    val extensionStatus: Map<String, ExtensionStatus> = emptyMap(),
    val checkingExtensions: Set<String> = emptySet(),
    val infoToast: ToastMessage? = null,
    val noticeToast: ToastMessage? = null,
    val confirmAction: ConfirmAction? = null,
    val importingCount: Int = 0,
    val player: AudioPlayerState? = null,
    val sidecarPreview: SidecarPreview? = null,
    val pendingExportEntries: List<LibraryEntry>? = null,
) {
    val activeJobCount: Int get() = jobs.count { it.isActive }
}
