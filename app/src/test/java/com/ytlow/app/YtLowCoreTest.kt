package com.ytlow.app

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun selectFormatPrioritizesDirectHttpsAndSupportsAllPresets() {
        val lowest = YtLowCore.selectFormat(false, false, QualityPreset.LOWEST)
        assertTrue(lowest.startsWith("worstvideo[protocol=https]+worstaudio[protocol=https]/worst[protocol=https]/"))
        assertTrue(lowest.endsWith("worstvideo+worstaudio/worst"))

        val lowestMp4 = YtLowCore.selectFormat(false, true, QualityPreset.LOWEST)
        assertTrue(lowestMp4.startsWith("worstvideo[protocol=https][ext=mp4]+worstaudio[protocol=https][ext=m4a]/"))

        val p360 = YtLowCore.selectFormat(false, false, QualityPreset.P360)
        assertTrue(p360.startsWith("bestvideo[height<=360][protocol=https]+worstaudio[protocol=https]/"))

        val p720Mp4 = YtLowCore.selectFormat(false, true, QualityPreset.P720)
        assertTrue(p720Mp4.startsWith("bestvideo[height<=720][protocol=https][ext=mp4]+bestaudio[protocol=https][ext=m4a]/"))

        val best = YtLowCore.selectFormat(false, false, QualityPreset.BEST)
        assertTrue(best.startsWith("bestvideo[protocol=https]+bestaudio[protocol=https]/"))

        assertEquals(
            "worstaudio[protocol=https]/worstaudio/worst",
            YtLowCore.selectFormat(true, false, QualityPreset.LOWEST)
        )
        assertEquals(
            "bestaudio[protocol=https][ext=m4a]/bestaudio[protocol=https]/bestaudio[ext=m4a]/bestaudio/best",
            YtLowCore.selectFormat(true, true, QualityPreset.BEST)
        )
    }

    @Test
    fun formatSizeEstimationAndMbFormattingAndCleanTitle() {
        assertEquals("", YtLowCore.formatBytesMb(null))
        assertEquals("500 KB", YtLowCore.formatBytesMb(500 * 1024L))
        assertEquals("4.2 MB", YtLowCore.formatBytesMb((4.2 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", YtLowCore.formatBytesMb((1.5 * 1024 * 1024 * 1024).toLong()))

        assertEquals(
            "Hayat apartmanı",
            YtLowCore.cleanDisplayTitle("Hayat apartmanı [H5mpCESr1fs].mp4")
        )
        assertEquals(
            "01 - Ders 1",
            YtLowCore.cleanDisplayTitle("01 - Ders 1 [dQw4w9WgXcQ].webm")
        )

        val formats = JSONArray(
            """
            [
              {"vcodec": "none", "acodec": "opus", "filesize": 2097152},
              {"vcodec": "none", "acodec": "mp4a", "filesize": 4194304},
              {"vcodec": "avc1", "acodec": "none", "height": 144, "filesize": 3145728},
              {"vcodec": "avc1", "acodec": "none", "height": 360, "filesize": 10485760},
              {"vcodec": "vp9", "acodec": "none", "height": 720, "tbr": 1000.0}
            ]
            """.trimIndent()
        )
        val summary = YtLowCore.estimateFormatSizes(formats, durationSec = 100)
        assertNotNull(summary)
        assertEquals(2097152L, summary!!.audioMinBytes)
        assertEquals(4194304L, summary.audioMaxBytes)
        assertEquals(3145728L + 2097152L, summary.videoSizes[QualityPreset.LOWEST])
        assertEquals(10485760L + 2097152L, summary.videoSizes[QualityPreset.P360])
        assertTrue((summary.videoSizes[QualityPreset.P720] ?: 0L) > 15_000_000L)

        assertEquals(
            "En Düşük (Min Veri) (~5.0 MB)",
            YtLowCore.formatQualityLabel(QualityPreset.LOWEST, audioOnly = false, summary = summary)
        )
        assertEquals(
            "En Düşük (Min Veri) (~2.0 MB)",
            YtLowCore.formatQualityLabel(QualityPreset.LOWEST, audioOnly = true, summary = summary)
        )

        // Regression: when lowest DASH stream is 480p (nothing <= 240p/360p), P240/P360
        // must not fall back to max-byte 1080p; prefer height-matched muxed or smallest stream.
        val noLowDash = JSONArray(
            """
            [
              {"vcodec": "none", "acodec": "opus", "filesize": 1000000},
              {"vcodec": "avc1", "acodec": "none", "height": 480, "filesize": 8000000},
              {"vcodec": "avc1", "acodec": "none", "height": 1080, "filesize": 40000000}
            ]
            """.trimIndent()
        )
        val noLowSummary = YtLowCore.estimateFormatSizes(noLowDash, durationSec = 60)!!
        assertEquals(8000000L + 1000000L, noLowSummary.videoSizes[QualityPreset.P240])
        assertEquals(8000000L + 1000000L, noLowSummary.videoSizes[QualityPreset.P360])
        assertEquals(40000000L + 1000000L, noLowSummary.videoSizes[QualityPreset.BEST])
    }

    @Test
    fun previewJsonAndLowResThumbnailAndViewFormatting() {
        assertEquals(
            "https://i.ytimg.com/vi/H5mpCESr1fs/default.jpg",
            YtLowCore.selectLowResThumbnailUrl("H5mpCESr1fs", null)
        )
        val thumbs = JSONArray(
            """
            [
              {"url": "https://img.example.com/big.jpg", "width": 1280, "height": 720},
              {"url": "https://img.example.com/tiny.jpg", "width": 168, "height": 94}
            ]
            """.trimIndent()
        )
        assertEquals(
            "https://img.example.com/tiny.jpg",
            YtLowCore.selectLowResThumbnailUrl("non_yt_id", thumbs)
        )

        assertEquals("", YtLowCore.formatViewCount(null))
        assertEquals("850 izlenme", YtLowCore.formatViewCount(850))
        assertEquals("12.4B izlenme", YtLowCore.formatViewCount(12400))
        assertEquals("1.5M izlenme", YtLowCore.formatViewCount(1500000))

        val singleJson = """
            {
              "id": "H5mpCESr1fs",
              "title": "Tefekkür Sohbeti",
              "channel": "Kastamonu Tefekkür",
              "duration": 2305,
              "view_count": 14500,
              "description": "Kısa açıklama satırı",
              "webpage_url": "https://www.youtube.com/watch?v=H5mpCESr1fs",
              "formats": [
                {"vcodec": "none", "acodec": "opus", "filesize": 1048576},
                {"vcodec": "avc1", "acodec": "none", "height": 144, "filesize": 2097152}
              ]
            }
        """.trimIndent()
        val singlePreview = YtLowCore.parseVideoPreviewJson(singleJson, "https://youtu.be/H5mpCESr1fs")
        assertNotNull(singlePreview)
        assertFalse(singlePreview!!.isPlaylist)
        assertEquals("Tefekkür Sohbeti", singlePreview.title)
        assertEquals("https://i.ytimg.com/vi/H5mpCESr1fs/default.jpg", singlePreview.thumbnailUrl)
        assertEquals(3145728L, singlePreview.sizeSummary?.videoSizes?.get(QualityPreset.LOWEST))

        val playlistJson = """
            {
              "_type": "playlist",
              "id": "PL12345",
              "title": "Ders Serisi",
              "uploader": "Kanal",
              "playlist_count": 12,
              "entries": [{"id": "dQw4w9WgXcQ"}]
            }
        """.trimIndent()
        val plPreview = YtLowCore.parseVideoPreviewJson(playlistJson, "https://youtube.com/playlist?list=PL12345")
        assertNotNull(plPreview)
        assertTrue(plPreview!!.isPlaylist)
        assertEquals(12, plPreview.playlistCount)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/default.jpg", plPreview.thumbnailUrl)
    }

    @Test
    fun retryDetectionAndSemVerAndReleaseAssetSelection() {
        assertTrue(YtLowCore.shouldRetryWithEngineUpdate("ERROR: HTTP Error 403: Forbidden"))
        assertTrue(YtLowCore.shouldRetryWithEngineUpdate("YouTube is forcing SABR streaming"))
        assertTrue(YtLowCore.shouldRetryWithEngineUpdate("Your yt-dlp version is older than 90 days"))
        assertFalse(YtLowCore.shouldRetryWithEngineUpdate("Video unavailable"))

        assertTrue(YtLowCore.isNewerVersion("v1.3.0", "1.2.1"))
        assertTrue(YtLowCore.isNewerVersion("v1.10.0", "1.2.0"))
        assertFalse(YtLowCore.isNewerVersion("v1.3.0", "1.3.0"))
        assertFalse(YtLowCore.isNewerVersion("v1.0.9", "1.3.0"))

        val releaseJson = """
            {
              "tag_name": "v1.3.0",
              "assets": [
                {"name": "app-armeabi-v7a-debug.apk", "browser_download_url": "https://example.com/v7a.apk"},
                {"name": "app-arm64-v8a-debug.apk", "browser_download_url": "https://example.com/arm64.apk"}
              ]
            }
        """.trimIndent()
        val picked = YtLowCore.selectReleaseApkAsset(releaseJson, listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("app-arm64-v8a-debug.apk" to "https://example.com/arm64.apk", picked)

        val ok = YtLowCore.mapInstallStatus(0, "")
        assertFalse(ok.shouldOpenDownloadPage)

        val aborted = YtLowCore.mapInstallStatus(3, "User cancelled")
        assertFalse(aborted.shouldOpenDownloadPage)

        val conflict = YtLowCore.mapInstallStatus(5, "Signatures do not match")
        assertTrue(conflict.shouldOpenDownloadPage)
        assertTrue(conflict.statusText.contains("İmza çakışması"))

        val blocked = YtLowCore.mapInstallStatus(2, "Blocked by Play Protect")
        assertTrue(blocked.shouldOpenDownloadPage)

        val generic = YtLowCore.mapInstallStatus(1, "INSTALL_FAILED_INTERNAL_ERROR")
        assertTrue(generic.shouldOpenDownloadPage)
        assertTrue(generic.statusText.contains("kod=1"))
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

    @Test
    fun fastYouTubeVideoIdAndInnerTubeAndOEmbedParsing() {
        assertEquals(
            "H5mpCESr1fs",
            YtLowCore.extractYouTubeVideoId("https://youtu.be/H5mpCESr1fs")
        )
        assertEquals(
            "H5mpCESr1fs",
            YtLowCore.extractYouTubeVideoId("https://www.youtube.com/watch?v=H5mpCESr1fs&t=30")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            YtLowCore.extractYouTubeVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            YtLowCore.extractYouTubeVideoId("https://www.youtube.com/live/dQw4w9WgXcQ")
        )
        assertNull(YtLowCore.extractYouTubeVideoId("https://vimeo.com/12345"))

        val innerTubeJson = """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {
                "videoId": "H5mpCESr1fs",
                "title": "İhlas Sohbeti",
                "author": "Kastamonu Tefekkür",
                "lengthSeconds": "2377",
                "viewCount": "627",
                "shortDescription": "Açıklama metni",
                "thumbnail": {
                  "thumbnails": [
                    {"url": "https://i.ytimg.com/vi/H5mpCESr1fs/default.jpg", "width": 120, "height": 90}
                  ]
                }
              },
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "height": 360,
                    "contentLength": "30535084",
                    "bitrate": 102791
                  }
                ],
                "adaptiveFormats": [
                  {
                    "itag": 249,
                    "mimeType": "audio/webm; codecs=\"opus\"",
                    "contentLength": "12593011",
                    "bitrate": 49930
                  },
                  {
                    "itag": 244,
                    "mimeType": "video/webm; codecs=\"vp9\"",
                    "height": 480,
                    "contentLength": "2321000",
                    "bitrate": 16917
                  }
                ]
              }
            }
        """.trimIndent()

        val preview = YtLowCore.parseInnerTubePlayerJson(innerTubeJson, "https://youtu.be/H5mpCESr1fs")
        assertNotNull(preview)
        assertEquals("İhlas Sohbeti", preview!!.title)
        assertEquals("Kastamonu Tefekkür", preview.channel)
        assertEquals(2377L, preview.durationSec)
        assertEquals(627L, preview.viewCount)
        assertEquals("Açıklama metni", preview.description)
        assertEquals("https://i.ytimg.com/vi/H5mpCESr1fs/default.jpg", preview.thumbnailUrl)
        assertNotNull(preview.sizeSummary)
        assertEquals(12593011L, preview.sizeSummary!!.audioMinBytes)
        // Lowest/P480 DASH size = 2321000 + 12593011 = 14914011
        assertEquals(14914011L, preview.sizeSummary!!.videoSizes[QualityPreset.P480])

        val blockedJson = """{"playabilityStatus": {"status": "LOGIN_REQUIRED"}}"""
        assertNull(YtLowCore.parseInnerTubePlayerJson(blockedJson, "https://youtu.be/H5mpCESr1fs"))

        val oembedJson = """
            {
              "title": "İhlas Sohbeti",
              "author_name": "Kastamonu Tefekkür",
              "thumbnail_url": "https://i.ytimg.com/vi/H5mpCESr1fs/hqdefault.jpg"
            }
        """.trimIndent()
        val oembedPreview = YtLowCore.parseOEmbedJson(oembedJson, "H5mpCESr1fs", "https://youtu.be/H5mpCESr1fs")
        assertNotNull(oembedPreview)
        assertEquals("İhlas Sohbeti", oembedPreview!!.title)
        assertEquals("Kastamonu Tefekkür", oembedPreview.channel)
        assertEquals("https://i.ytimg.com/vi/H5mpCESr1fs/default.jpg", oembedPreview.thumbnailUrl)
        assertNull(oembedPreview.sizeSummary)
    }
}
