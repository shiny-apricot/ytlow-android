package com.ytlow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtLowCoreTest {

    @Test
    fun isUrlAndNormalizeUrlHandleBareAndFullUrls() {
        assertTrue(YtLowCore.isUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(YtLowCore.isUrl("youtu.be/dQw4w9WgXcQ"))
        assertFalse(YtLowCore.isUrl("python dersleri"))
        assertFalse(YtLowCore.isUrl("   "))
        assertEquals(
            "https://youtu.be/dQw4w9WgXcQ",
            YtLowCore.normalizeUrl("youtu.be/dQw4w9WgXcQ")
        )
    }

    @Test
    fun extractFirstUrlExtractsSharedYouTubeLinks() {
        assertEquals(
            "https://youtu.be/dQw4w9WgXcQ",
            YtLowCore.extractFirstUrl("Harika video https://youtu.be/dQw4w9WgXcQ.")
        )
        assertNull(YtLowCore.extractFirstUrl("Sadece arama metni"))
    }

    @Test
    fun playlistDetectionProtectsMeteredDataOnPathAndQueryMixedUrls() {
        assertTrue(YtLowCore.isDedicatedPlaylistUrl("https://www.youtube.com/playlist?list=PL123"))
        assertTrue(YtLowCore.isDedicatedPlaylistUrl("https://www.youtube.com/@chan/playlist"))

        val watchMixed = "https://www.youtube.com/watch?v=abc&list=RD123"
        val shortShareMixed = "https://youtu.be/abc?list=PL123"
        val shortsMixed = "https://www.youtube.com/shorts/abc?list=PL123"
        val liveMixed = "https://www.youtube.com/live/abc?list=PL123"

        for (url in listOf(watchMixed, shortShareMixed, shortsMixed, liveMixed)) {
            assertFalse(url, YtLowCore.isDedicatedPlaylistUrl(url))
            assertTrue(url, YtLowCore.hasAmbiguousListParam(url))
            assertFalse(url, YtLowCore.shouldDownloadPlaylist(url, forcePlaylist = false))
            assertTrue(url, YtLowCore.shouldDownloadPlaylist(url, forcePlaylist = true))
        }
    }

    @Test
    fun selectFormatUsesLowestBandwidthDefaults() {
        assertEquals("worstvideo+worstaudio/worst", YtLowCore.selectFormat(false, false))
        assertEquals(
            "worstvideo[ext=mp4]+worstaudio[ext=m4a]/worstvideo+worstaudio/worst",
            YtLowCore.selectFormat(false, true)
        )
        assertEquals("worstaudio/worst", YtLowCore.selectFormat(true, false))
        assertEquals(
            "worstaudio[ext=m4a]/worstaudio/worst",
            YtLowCore.selectFormat(true, true)
        )
    }

    @Test
    fun formatDurationAndParseSearchJsonLines() {
        assertEquals("?:??", YtLowCore.formatDuration(null))
        assertEquals("?:??", YtLowCore.formatDuration(-1))
        assertEquals("02:05", YtLowCore.formatDuration(125))
        assertEquals("1:01:01", YtLowCore.formatDuration(3661))

        val stdout = """
            not-json
            {"id":"v1","title":"Test","channel":"Chan","duration":90}
            {"id":"v2","webpage_url":"https://www.youtube.com/watch?v=v2","uploader":"Up"}
        """.trimIndent()
        val parsed = YtLowCore.parseSearchJsonLines(stdout)
        assertEquals(2, parsed.size)
        assertEquals("https://www.youtube.com/watch?v=v1", parsed[0].url)
        assertEquals(90L, parsed[0].durationSec)
        assertEquals("Up", parsed[1].channel)
        assertNull(parsed[1].durationSec)
    }
}
