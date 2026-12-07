package app.flacora.android

import app.flacora.android.core.CatalogItem
import app.flacora.android.core.CatalogItemKind
import app.flacora.android.core.CatalogResultPage
import app.flacora.android.core.Extensions
import app.flacora.android.core.FeedSection
import app.flacora.android.core.Protocol
import app.flacora.android.core.ProtocolEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolAndExtensionsTest {
    @Test
    fun eventsParseAndFilterExcludedServices() {
        val track = """@flacora {"event":"track","title":"Golden","artist":"HUNTR/X","album":"KPop","cover":"https://x/1.jpg"}"""
        assertEquals(
            ProtocolEvent.Track("Golden", "HUNTR/X", "KPop", "https://x/1.jpg"),
            Protocol.parse(track),
        )
        assertEquals(ProtocolEvent.Progress(1.0f), Protocol.parse("""@flacora {"event":"progress","value":1.7}"""))
        assertEquals(ProtocolEvent.Saved("/music/a.flac"), Protocol.parse("""@flacora {"event":"saved","path":"/music/a.flac"}"""))
        assertNull(Protocol.parse("Track: HUNTR/X - Golden"))

        val links = Protocol.parse(
            """@flacora {"event":"links","links":{"Tidal":"https://tidal.com/track/1","Bad":"http://x","Yandex Music":"https://example.com/track/1","Unknown":"https://music.yandex.ru/track/1","Pandora":"https://example.org/track/1","Other":"https://www.pandora.com./TR:1"}}""",
        )
        assertEquals(ProtocolEvent.Links(listOf("Tidal" to "https://tidal.com/track/1")), links)

        val services = Protocol.parse("""@flacora {"event":"services","services":["Qobuz"," Yandex Music ","Pandora","Amazon Music"]}""")
        assertEquals(ProtocolEvent.ServicesList(listOf("Qobuz", "Amazon Music")), services)

        val insecure = Protocol.parse("""@flacora {"event":"track","title":"a","cover":"http://x"}""")
        assertEquals(ProtocolEvent.Track("a", "", "", null), insecure)
    }

    @Test
    fun savedAndErrorLinesParse() {
        assertEquals("out/A - B.flac", Protocol.savedLine("Saved out/A - B.flac (12 bytes)"))
        assertEquals("out/Song (Remix).flac", Protocol.savedLine("Saved out/Song (Remix).flac"))
        assertNull(Protocol.savedLine("Saved   "))
        assertEquals("FLAC CD is not available", Protocol.errorLine("Error: FLAC CD is not available"))
    }

    @Test
    fun manifestValidationRejectsUnsafePathsAndEnvOverrides() {
        val validJson = """
            {
              "id": "demo-dl",
              "name": "Demo",
              "version": "1.0.2",
              "hosts": ["tidal.com", "music.yandex.ru"],
              "services": ["Tidal", "Yandex Music"],
              "executable": {"android": "demo"},
              "args": ["{url}", "{output}"]
            }
        """.trimIndent()
        val parsed = Extensions.parseManifest(validJson).getOrThrow()
        assertEquals(listOf("tidal.com"), parsed.hosts)
        assertEquals(listOf("Tidal"), parsed.services)

        val unsafeExe = validJson.replace("\"demo\"", "\"../evil\"")
        assertTrue(Extensions.parseManifest(unsafeExe).isFailure)

        val badEnv = validJson.replace("}", """, "env": {"LD_PRELOAD": "evil.so"}}""")
        assertTrue(Extensions.parseManifest(badEnv).isFailure)
    }

    @Test
    fun appendedFeedPageExtendsShelfWithoutDuplicates() {
        fun feed(ids: List<String>, next: String?): CatalogResultPage {
            val urls = ids.map { "https://www.qobuz.com/playlist/$it" }
            return CatalogResultPage(
                title = "Qobuz Home",
                items = urls.map { CatalogItem(CatalogItemKind.PLAYLIST, "Playlist", url = it) },
                sections = listOf(FeedSection("Featured Playlists", urls)),
                next = next,
            )
        }
        val merged = feed(listOf("1", "2"), "50").append(feed(listOf("2", "3"), "100"))
        assertEquals(1, merged.sections.size)
        assertEquals(3, merged.items.size)
        assertEquals(merged.items.map { it.url }, merged.sections[0].urls)
        assertEquals("100", merged.next)
    }
}
