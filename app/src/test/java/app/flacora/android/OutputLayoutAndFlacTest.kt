package app.flacora.android

import app.flacora.android.core.FlacCodec
import app.flacora.android.core.FolderOrganization
import app.flacora.android.core.FilenamePattern
import app.flacora.android.core.LibraryStore
import app.flacora.android.core.OutputLayout
import app.flacora.android.core.TrackNames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class OutputLayoutAndFlacTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun organizesDownloadsAndMatchingSidecarsWithoutOverwriting() {
        val root = tempFolder.newFolder("out")
        val layout = OutputLayout(FilenamePattern.TITLE, FolderOrganization.ARTIST_ALBUM)
        val dest = File(root, "HUNTR_X/Soundtrack").apply { mkdirs() }
        File(dest, "Golden.flac").writeText("original")
        File(dest, "Golden (2).lrc").writeText("existing lyrics")

        val stage = layout.staging(root)!!
        File(stage, "track.flac").writeText("new FLAC")
        File(stage, "track.lrc").writeText("new lyrics")

        val saved = layout.place(
            stage,
            root,
            listOf("track.flac", "track.lrc"),
            TrackNames(title = "Golden", artist = "HUNTR/X", album = "Soundtrack"),
        ).getOrThrow()

        assertEquals(File(dest, "Golden (3).flac").canonicalPath, File(saved[0]).canonicalPath)
        assertEquals(File(dest, "Golden (3).lrc").canonicalPath, File(saved[1]).canonicalPath)
        assertEquals("new FLAC", File(saved[0]).readText())
        assertEquals("new lyrics", File(saved[1]).readText())
    }

    @Test
    fun rejectsFilesOutsideStagingAndBlocksExecutables() {
        val root = tempFolder.newFolder("sec")
        val layout = OutputLayout(FilenamePattern.TITLE, FolderOrganization.SINGLE)
        val stage = layout.staging(root)!!
        val retained = File(stage, "actual.flac").apply { writeText("keep") }
        val outside = File(root, "existing.flac").apply { writeText("existing") }

        val err = layout.place(stage, root, listOf(outside.absolutePath), TrackNames()).exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message!!.contains("outside its download folder"))
        assertEquals("keep", retained.readText())

        val stage2 = layout.staging(root)!!
        File(stage2, "track.flac").writeText("fLaC")
        File(stage2, "evil.hta").writeText("<script>")
        val err2 = layout.place(stage2, root, listOf("track.flac", "evil.hta"), TrackNames()).exceptionOrNull()
        assertNotNull(err2)
        assertTrue(err2!!.message!!.contains("unsupported file type"))
    }

    @Test
    fun sanitizesPathAndDeviceComponents() {
        assertEquals("_A_B_", OutputLayout.component("../A:B?", "Track"))
        assertEquals("_nul.backup", OutputLayout.component("  nul.backup. ", "Track"))
        assertEquals("Track", OutputLayout.component("...  ", "Track"))
        assertTrue(OutputLayout.component("é".repeat(200), "Track").toByteArray(Charsets.UTF_8).size <= 160)
    }

    @Test
    fun flacCodecWritesAndReadsVorbisTagsPictureAndStreamInfo() {
        val flac = tempFolder.newFile("sample.flac")
        // Build minimal valid FLAC: "fLaC" + last STREAMINFO (34 bytes: 44.1kHz, 2ch, 16bit, 441000 samples = 10s) + dummy frame
        val streamInfo = ByteArray(34)
        // Bytes 10..17 encode sampleRate (20 bits)=44100, channels-1 (3 bits)=1, bps-1 (5 bits)=15, totalSamples (36 bits)=441000
        val sr = 44100
        val chMinus1 = 1
        val bpsMinus1 = 15
        val totalSamples = 441000L
        streamInfo[10] = ((sr ushr 12) and 0xFF).toByte()
        streamInfo[11] = ((sr ushr 4) and 0xFF).toByte()
        streamInfo[12] = (((sr and 0x0F) shl 4) or (chMinus1 shl 1) or (bpsMinus1 ushr 4)).toByte()
        streamInfo[13] = (((bpsMinus1 and 0x0F) shl 4) or ((totalSamples ushr 32).toInt() and 0x0F)).toByte()
        streamInfo[14] = ((totalSamples ushr 24) and 0xFF).toByte()
        streamInfo[15] = ((totalSamples ushr 16) and 0xFF).toByte()
        streamInfo[16] = ((totalSamples ushr 8) and 0xFF).toByte()
        streamInfo[17] = (totalSamples and 0xFF).toByte()

        val dummyAudio = byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x01, 0x02, 0x03)
        val raw = ByteArrayOutputStream().apply {
            write("fLaC".toByteArray(Charsets.US_ASCII))
            write(0x80) // last metadata block, type 0 (STREAMINFO)
            write(0)
            write(0)
            write(34)
            write(streamInfo)
            write(dummyAudio)
        }.toByteArray()
        flac.writeBytes(raw)

        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
        FlacCodec.writeTags(
            flac,
            mapOf("TITLE" to "Golden", "ARTIST" to "HUNTR/X", "ALBUM" to "OST", "ISRC" to "US12345"),
            coverBytes = fakeJpeg,
            coverMime = "image/jpeg",
        ).getOrThrow()

        val specs = LibraryStore.readTrackSpecs(flac)!!
        assertEquals(44100, specs.sampleRate)
        assertEquals(16, specs.bitsPerSample)
        assertEquals(2, specs.channels)
        assertEquals(10L, specs.durationSecs)
        assertEquals(
            listOf("Title" to "Golden", "Artist" to "HUNTR/X", "Album" to "OST", "ISRC" to "US12345"),
            specs.tags,
        )
        val meta = FlacCodec.readMetadata(flac)!!
        assertArrayEquals(fakeJpeg, meta.frontPicture()!!.data)
        // Verify dummy audio frames remain intact at the end
        val bytesAfterEdit = flac.readBytes()
        assertArrayEquals(dummyAudio, bytesAfterEdit.copyOfRange(bytesAfterEdit.size - dummyAudio.size, bytesAfterEdit.size))
    }
}
