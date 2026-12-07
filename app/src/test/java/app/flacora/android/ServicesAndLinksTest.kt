package app.flacora.android

import app.flacora.android.core.Services
import app.flacora.android.core.TrackLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class ServicesAndLinksTest {
    @Test
    fun hostsResolveToExpectedServicesAndExcludeRetired() {
        assertEquals("tidal", Services.detect("listen.tidal.com")?.key)
        assertEquals("qobuz", Services.detect("open.qobuz.com")?.key)
        assertEquals("amazon", Services.detect("music.amazon.com")?.key)
        assertEquals("monochrome", Services.detect("tracks.monochrome.st")?.key)
        assertNull(Services.detect("example.com"))
        assertEquals("youtube-music", Services.detect("music.youtube.com")?.key)
        assertEquals("youtube", Services.detect("www.youtube.com")?.key)
        assertEquals("spotify", Services.detect("open.spotify.com")?.key)
        assertEquals("apple", Services.detect("geo.music.apple.com")?.key)
        assertEquals("amazon", Services.byName("Amazon Music")?.key)
        assertTrue(Services.isExcludedHost("music.yandex.ru"))
        assertTrue(Services.isExcludedService("Yandex Music"))
        assertEquals(listOf("qobuz", "tidal", "deezer", "amazon"), Services.SERVICES.take(Services.PRIMARY_DOWNLOAD_COUNT).map { it.key })
    }

    @Test
    fun recognizesCollectionRoutesAndLeavesTracksAndShortLinks() {
        val collections = listOf(
            "https://open.spotify.com/album/7aJuG4TFXa2hmE4z1yxc3n",
            "https://open.spotify.com/intl-id/playlist/37i9dQZEVXbNG2KDcFcKOF",
            "https://open.spotify.com/intl-en/embed/album/7aJuG4TFXa2hmE4z1yxc3n",
            "https://open.spotify.com/user/spotify/playlist/37i9dQZEVXbNG2KDcFcKOF",
            "https://open.spotify.com/artist/06HL4z0CvFAxyc27GXpf02",
            "https://tidal.com/browse/album/441821356",
            "https://www.deezer.com/en/artist/330311461",
            "https://music.amazon.com/albums/B0FD256Q8D?trackAsin=bad",
            "https://music.amazon.fr/albums/B0FD256Q8D",
            "https://music.amazon.com.au/user-playlists/example",
            "https://music.apple.com/us/album/golden/1820264137",
            "https://music.youtube.com/playlist?list=OLAK5uy_example",
            "https://a.bandcamp.com/album/example",
        )
        for (link in collections) {
            assertTrue("Expected collection: $link", TrackLinks.isCollection(URI(link)))
        }

        val tracks = listOf(
            "https://open.spotify.com/track/1CPZ5BxNNd0n0nF4Orb9JS",
            "https://tidal.com/browse/track/441821360",
            "https://www.deezer.com/en/track/3412534581",
            "https://music.amazon.com/albums/B0FD256Q8D?trackAsin=B0FD256Q8F",
            "https://geo.music.apple.com/us/album/golden/1820264137?i=1820264150",
            "https://music.youtube.com/watch?v=9_bTl2vvYQg&list=OLAK5uy_example",
            "https://a.bandcamp.com/track/example",
            "https://spotify.link/abcdef",
            "https://deezer.page.link/abcdef",
            "https://song.link/s/1CPZ5BxNNd0n0nF4Orb9JS",
            "https://squigly.link/f99fhc",
        )
        for (link in tracks) {
            assertFalse("Expected non-collection: $link", TrackLinks.isCollection(URI(link)))
        }
    }

    @Test
    fun catalogUrlRoutingMatchesDesktop() {
        assertTrue(TrackLinks.isCatalogUrl("https://music.apple.com/id/new"))
        assertTrue(TrackLinks.isCatalogUrl("https://music.apple.com/us/album/hey-jude/1441133100"))
        assertTrue(TrackLinks.isCatalogUrl("https://music.youtube.com/explore"))
        assertTrue(TrackLinks.isCatalogUrl("https://music.youtube.com/browse/MPREb_EB1GQowDeAh"))
        assertFalse(TrackLinks.isCatalogUrl("https://music.apple.com/us/album/hey-jude/1441133100?i=1441133277"))
        assertFalse(TrackLinks.isCatalogUrl("https://music.apple.com/us/song/hey-jude/1441133277"))
        assertFalse(TrackLinks.isCatalogUrl("https://music.youtube.com/watch?v=KQetemT1sWc&list=OLAK5uy_example"))
    }
}
