package app.flacora.android

import app.flacora.android.core.ExtensionKind
import app.flacora.android.core.InstalledExtension
import app.flacora.android.core.Manifest
import app.flacora.android.core.OutputLayout
import app.flacora.android.state.DownloadJob
import app.flacora.android.state.JobRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JobRulesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun validateSavedFilesEnforcesContainmentAndAllowlist() {
        val root = tempFolder.newFolder("jobs")
        val output = File(root, "out").apply { mkdirs() }
        val track = File(output, "Golden.flac").apply { writeText("fLaC") }
        val outside = File(root, "other.flac").apply { writeText("fLaC") }
        val exe = File(output, "bad.exe").apply { writeText("MZ") }

        val ok = JobRules.validateSavedFiles(output, listOf(track.absolutePath), enforceContainment = true).getOrThrow()
        assertEquals(1, ok.size)
        assertTrue(JobRules.validateSavedFiles(output, listOf(outside.absolutePath), enforceContainment = true).isFailure)
        assertTrue(JobRules.validateSavedFiles(output, listOf(exe.absolutePath), enforceContainment = true).isFailure)
        assertTrue(JobRules.validateSavedFiles(null, listOf(track.absolutePath), enforceContainment = true).isFailure)
    }

    @Test
    fun partialTrackEventsPreserveMetadataAndResolverFiltersExcludedLogs() {
        val ext = InstalledExtension(
            manifest = Manifest(
                id = "odesli",
                name = "Odesli",
                version = "1.0.2",
                kind = ExtensionKind.RESOLVER,
                hosts = listOf("open.spotify.com"),
                args = listOf("{url}"),
            ),
            dirPath = "/tmp",
        )
        var job = DownloadJob(
            id = 1L,
            url = "https://open.spotify.com/track/1",
            extension = ext,
            outputDir = "/tmp/out",
            layout = OutputLayout(),
        )
        job = JobRules.applyLine(job, """@flacora {"event":"track","title":"Golden","artist":"HUNTR/X","album":"KPop"}""").first
        val (job2, cover) = JobRules.applyLine(job, """@flacora {"event":"track","title":"","artist":"","album":"","cover":"https://example.com/c.jpg"}""")
        assertEquals("Golden", job2.title)
        assertEquals("HUNTR/X", job2.artist)
        assertEquals("KPop", job2.album)
        assertEquals("https://example.com/c.jpg", cover)

        val (job3, _) = JobRules.applyLine(job2, "Yandex Music: https://music.yandex.ru/track/1")
        val (job4, _) = JobRules.applyLine(job3, "Tidal: https://tidal.com/track/1")
        assertEquals(listOf("Tidal: https://tidal.com/track/1"), job4.log)
    }
}
