package app.flacora.android

import app.flacora.android.core.AppPaths
import app.flacora.android.core.ExtensionPackageStore
import app.flacora.android.core.LibraryEntry
import app.flacora.android.core.LibraryStore
import app.flacora.android.core.SemVer
import app.flacora.android.core.UpdateCheckers
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class StoreAndUpdatesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeFext(entries: Map<String, ByteArray>): ByteArray {
        val zipStream = ByteArrayOutputStream()
        ZipOutputStream(zipStream).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        val header = byteArrayOf('F'.code.toByte(), 'E'.code.toByte(), 'X'.code.toByte(), 'T'.code.toByte(), 0x01)
        val key = "Flacora extension package key v1".toByteArray(Charsets.US_ASCII)
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(header)
        val encrypted = cipher.doFinal(zipStream.toByteArray())
        return header + nonce + encrypted
    }

    @Test
    fun fextDecryptionAndInstallWorksAndRejectsTamperedOrDesktopOnly() {
        val root = tempFolder.newFolder("flacora")
        val paths = AppPaths(root, File(root, "Music"))
        val manifest = """
            {
              "id": "odesli",
              "name": "Odesli",
              "version": "1.0.2",
              "kind": "resolver",
              "hosts": ["open.spotify.com"],
              "executable": {"windows-x64": "odesli.exe"},
              "args": ["{url}"]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val fext = makeFext(mapOf("extension.json" to manifest))
        val installed = ExtensionPackageStore.installFromBytes(
            paths,
            fext,
            canReplace = { true },
            supportedBuiltInIds = setOf("odesli"),
        ).getOrThrow()
        assertEquals("odesli", installed.manifest.id)

        // Tampered byte fails GCM verification
        val tampered = fext.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
        assertTrue(ExtensionPackageStore.decryptFext(tampered).isFailure)

        // Unknown desktop-only extension is rejected cleanly
        val unknownManifest = """
            {
              "id": "unknown-ext",
              "name": "Unknown",
              "version": "1.0.0",
              "hosts": ["example.com"],
              "executable": {"windows-x64": "unknown.exe"},
              "args": ["{url}", "{output}"]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val desktopOnly = makeFext(mapOf("extension.json" to unknownManifest, "unknown.exe" to byteArrayOf(1)))
        assertTrue(
            ExtensionPackageStore.installFromBytes(paths, desktopOnly, { true }, setOf("odesli")).isFailure,
        )
    }

    @Test
    fun libraryInspectsSidecarsAndExportsCsvAndJson() {
        val dir = tempFolder.newFolder("lib")
        val track = File(dir, "Artist - Song.flac").apply { writeText("fLaC") }
        val lrc = File(dir, "Artist - Song.lrc").apply { writeText("[00:01.00] hi") }
        File(dir, "Artist - Song.pt2.lrc").apply { writeText("ignored") }
        File(dir, "Artist - Song.musicbrainz.json").apply { writeText("{}") }
        val missing = File(dir, "Missing.flac")

        val info = LibraryStore.inspectFiles(listOf(track.absolutePath, missing.absolutePath))
        assertTrue(info[track.absolutePath]!!.exists)
        assertEquals(listOf("LRC", "Meta"), info[track.absolutePath]!!.sidecars.map { it.first })
        assertEquals(lrc.absolutePath, info[track.absolutePath]!!.sidecars[0].second)
        assertFalse(info[missing.absolutePath]!!.exists)

        val entries = listOf(
            LibraryEntry(
                title = "Song, \"Live\"",
                artist = "HUNTR/X",
                album = "OST",
                service = "Tidal",
                extension = "Rhythmax",
                quality = "FLAC 24-bit",
                url = "https://tidal.com/track/1",
                files = listOf(track.absolutePath),
                date = 1_700_000_000L,
            ),
        )
        val csv = LibraryStore.buildExportPayload(entries, isCsv = true).toString(Charsets.UTF_8)
        assertTrue(csv.startsWith("title,artist,album,service,extension,quality,url,file,date\n"))
        assertTrue(csv.contains("\"Song, \"\"Live\"\"\",HUNTR/X,OST,Tidal"))
    }

    @Test
    fun updateCheckersParseReleasesAndExtensionFeed() {
        assertEquals(null, UpdateCheckers.fromTag("0.0.0").getOrThrow())
        assertEquals(null, UpdateCheckers.fromTag("v1.0.4+build").getOrThrow())
        val newer = UpdateCheckers.fromTag("v1.5.0").getOrThrow()
        assertNotNull(newer)
        assertEquals(SemVer(1, 5, 0), newer!!.version)

        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"tag_name":"v1.9.0"}"""))
        server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
        server.start()
        try {
            val client = OkHttpClient()
            val url = server.url("/releases/latest").toString()
            assertEquals(SemVer(1, 9, 0), UpdateCheckers.checkAppUpdate(client, url).getOrThrow()?.version)
            assertNull(UpdateCheckers.checkAppUpdate(client, url).getOrThrow())
            assertTrue(UpdateCheckers.checkAppUpdate(client, url).isFailure)
        } finally {
            server.shutdown()
        }

        val feedJson = """{"schema_version":1,"extensions":{"odesli":{"version":"1.0.5"},"bad id!":{"version":"1.0.0"}}}"""
        val feed = UpdateCheckers.parseExtensionFeed(feedJson.toByteArray(Charsets.UTF_8)).getOrThrow()
        assertEquals(SemVer(1, 0, 5), UpdateCheckers.newer(feed, "odesli", "1.0.2"))
        assertNull(UpdateCheckers.newer(feed, "odesli", "1.0.5"))
    }

    @Test
    fun bundledManifestsParseCleanlyWithAndroidExecutablePath() {
        val assetFile = File("src/main/assets/manifests.json").takeIf { it.isFile }
            ?: File("app/src/main/assets/manifests.json")
        assertTrue("manifests.json must exist", assetFile.isFile)
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val list = json.decodeFromString<List<app.flacora.android.core.Manifest>>(assetFile.readText())
        assertTrue(list.isNotEmpty())
        for (m in list) {
            val withAndroid = m.copy(executable = m.executable + ("android" to "android/${m.id}"))
            val reencoded = json.encodeToString(app.flacora.android.core.Manifest.serializer(), withAndroid)
            val parsed = app.flacora.android.core.Extensions.parseManifest(reencoded)
            assertTrue("Manifest ${m.id} failed: ${parsed.exceptionOrNull()}", parsed.isSuccess)
        }
    }

    @Test
    fun loadSettingsMigratesUnwritablePathToDefault() {
        val root = tempFolder.newFolder("settings-test")
        val defaultOut = File(root, "Music/Flacora").apply { mkdirs() }
        val paths = AppPaths(root, defaultOut)
        // Simulate an unreachable path when a file occupies the configured parent directory
        val blockerFile = File(root, "blocked-parent").apply { writeText("not a directory") }
        val unreachable = File(blockerFile, "Music")
        paths.settingsFile().writeText("""{"output":"${unreachable.absolutePath.replace("\\", "\\\\")}"}""")
        val loaded = ExtensionPackageStore.loadSettings(paths)
        assertEquals(defaultOut.absolutePath, loaded.output)
    }
}
