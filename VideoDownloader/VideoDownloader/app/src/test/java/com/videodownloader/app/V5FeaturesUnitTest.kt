package com.videodownloader.app

import com.videodownloader.app.data.engine.DownloadRouter
import com.videodownloader.app.data.engine.N3u8DlEngine
import com.videodownloader.app.data.engine.PlaylistEngine
import com.videodownloader.app.data.model.*
import com.videodownloader.app.ui.playlist.PlaylistQueueHelper
import org.junit.Assert.*
import org.junit.Test

class V5FeaturesUnitTest {

    private fun vidStream(id: String, height: Int, codec: String = "avc1", container: String = "mp4") =
        StreamFormat(
            id = id,
            kind = StreamKind.VIDEO_ONLY,
            qualityLabel = "${height}p",
            codec = codec,
            container = container,
            estimatedSizeBytes = null,
            effectiveResolutionPx = height,
            directUrl = "https://example.com/$id.$container",
        )

    private fun audStream(id: String, kbps: Int, codec: String = "mp4a", container: String = "m4a") =
        StreamFormat(
            id = id,
            kind = StreamKind.AUDIO_ONLY,
            qualityLabel = "$kbps kbps",
            codec = codec,
            container = container,
            estimatedSizeBytes = null,
            bitrateBps = kbps * 1000L,
            directUrl = "https://example.com/$id.$container",
        )

    @Test
    fun playlistCommonQualities_intersectsHeightAndCodec() {
        val v1Streams = listOf(
            vidStream("v1_1080", 1080),
            vidStream("v1_720", 720),
            vidStream("v1_480_vp9", 480, codec = "vp9", container = "webm"),
        )
        val v1Audio = listOf(
            audStream("a1_128", 128),
            audStream("a1_60", 60, codec = "opus", container = "webm"),
        )
        val v2Streams = listOf(
            vidStream("v2_720", 720),
            vidStream("v2_360", 360),
        )
        val v2Audio = listOf(
            audStream("a2_128", 128),
        )

        val e1 = PlaylistEntry("id1", "First", "https://example.com/1", playlistIndex = 0)
        val e2 = PlaylistEntry("id2", "Second", "https://example.com/2", playlistIndex = 1)
        val a1 = PlaylistVideoAnalysis(
            e1,
            PlaylistVideoState.READY,
            FetchResult("https://example.com/1", "First", null, emptyList(), v1Streams, v1Audio, emptyList(), RequestHeaders(), 5)
        )
        val a2 = PlaylistVideoAnalysis(
            e2,
            PlaylistVideoState.READY,
            FetchResult("https://example.com/2", "Second", null, emptyList(), v2Streams, v2Audio, emptyList(), RequestHeaders(), 3)
        )

        val common = PlaylistEngine.computeCommonQualities(listOf(a1, a2))
        assertEquals(1, common.videoQualities.size)
        assertEquals(720, common.videoQualities.first().heightPx)
        assertEquals("AVC", common.videoQualities.first().codecFamily)

        assertEquals(1, common.audioQualities.size)
        assertEquals(128, common.audioQualities.first().bitrateKbps)
        assertEquals("AAC", common.audioQualities.first().codecFamily)
    }

    @Test
    fun playlistMatchQualityToStreams_skipsMissingOrSelectsExact() {
        val streams = FetchResult(
            sourceUrl = "https://example.com/v",
            pageTitle = "Video",
            thumbnailUrl = null,
            mixStreams = emptyList(),
            videoOnlyStreams = listOf(
                vidStream("v1080", 1080),
                vidStream("v720", 720),
            ),
            audioOnlyStreams = listOf(
                audStream("a128", 128),
            ),
            subtitles = emptyList(),
            headers = RequestHeaders(),
            rawStreamCount = 3,
        )

        val choice720 = PlaylistQualityChoice(PlaylistQualityKind.VIDEO, heightPx = 720, codecFamily = null, displayLabel = "720p")
        val match720 = PlaylistEngine.matchQualityToStreams(choice720, streams)
        assertNotNull(match720)
        assertEquals("v720", match720?.video?.id)
        assertEquals("a128", match720?.audio?.firstOrNull()?.id)

        val choice4k = PlaylistQualityChoice(PlaylistQualityKind.VIDEO, heightPx = 2160, codecFamily = null, displayLabel = "4K")
        assertNull(PlaylistEngine.matchQualityToStreams(choice4k, streams))
    }

    @Test
    fun sponsorBlockPresets_resolveExpectedCategories() {
        val off = resolveSponsorBlockFilters(false, SponsorBlockMode.RECOMMENDED, defaultSponsorBlockCustom())
        assertTrue(off.removeIds.isEmpty() && off.markIds.isEmpty())

        val recommended = resolveSponsorBlockFilters(true, SponsorBlockMode.RECOMMENDED, defaultSponsorBlockCustom())
        assertTrue("sponsor" in recommended.removeIds)
        assertTrue("selfpromo" in recommended.removeIds)
        assertFalse("filler" in recommended.removeIds)
        assertFalse("poi_highlight" in recommended.removeIds)

        val sponsorOnly = resolveSponsorBlockFilters(true, SponsorBlockMode.SPONSOR, defaultSponsorBlockCustom())
        assertEquals(listOf("sponsor"), sponsorOnly.removeIds)
        assertTrue(sponsorOnly.markIds.isEmpty())

        val all = resolveSponsorBlockFilters(true, SponsorBlockMode.ALL, defaultSponsorBlockCustom())
        assertTrue("filler" in all.removeIds)
        assertFalse("poi_highlight" in all.removeIds)

        val custom = defaultSponsorBlockCustom().toMutableMap().apply {
            clear()
            SponsorBlockCategory.entries.forEach { put(it, SponsorBlockAction.OFF) }
            put(SponsorBlockCategory.POI_HIGHLIGHT, SponsorBlockAction.CHAPTER)
            put(SponsorBlockCategory.SPONSOR, SponsorBlockAction.REMOVE)
        }
        val customRes = resolveSponsorBlockFilters(true, SponsorBlockMode.CUSTOM, custom)
        assertEquals(listOf("sponsor"), customRes.removeIds)
        assertEquals(listOf("poi_highlight"), customRes.markIds)
    }

    @Test
    fun n3u8CliProgress_parsesSpectreConsoleAndSegmentProgress() {
        val line1 = "\u001B[32mVid  1920x1080 | 45.2% 12.34MB/27.30MB 2.40MB/s 00:00:06\u001B[0m"
        val p1 = N3u8DlEngine.parseCliProgressLine(line1)
        assertNotNull(p1)
        assertEquals(45, p1?.percent)
        assertTrue((p1?.speedBps ?: 0L) > 2_000_000L)
        assertEquals(6L, p1?.etaSec)

        val line2 = "Aud ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━  35/100  70.0% 512KB/s 01:15"
        val p2 = N3u8DlEngine.parseCliProgressLine(line2)
        assertNotNull(p2)
        assertEquals(70, p2?.percent)
        assertTrue((p2?.speedBps ?: 0L) in 500_000L..600_000L)
        assertEquals(75L, p2?.etaSec)

        // Wall-clock log prefix before % must not be mistaken for an ETA
        val line3 = "13:19:37.284 INFO : Start downloading...Vid 1920x1080 | 3200 Kbps 5/10 50.00% 2.10MBps --:--:--"
        val p3 = N3u8DlEngine.parseCliProgressLine(line3)
        assertNotNull(p3)
        assertEquals(50, p3?.percent)
        assertNull(p3?.etaSec)

        assertNull(N3u8DlEngine.parseCliProgressLine("INFO : Loading URL..."))
    }

    @Test
    fun dualStreamProgress_buildsTwoBarsForSeparateAndSynthMix() {
        val v = vidStream("v1080", 1080).copy(estimatedSizeBytes = 20_000_000L)
        val a = audStream("a128", 128).copy(estimatedSizeBytes = 2_000_000L)
        val sepSel = StreamSelection(video = v, audio = listOf(a))
        val sepBars = DownloadRouter.buildInitialStreamProgress(sepSel)
        assertEquals(2, sepBars.size)
        assertTrue(sepBars[0].label.startsWith("Video"))
        assertTrue(sepBars[1].label.startsWith("Audio"))

        val synthMix = StreamFormat(
            id = "synth_v1080:::a128",
            kind = StreamKind.MIX,
            qualityLabel = "1080p",
            codec = "avc1+mp4a",
            container = "mp4",
            estimatedSizeBytes = 22_000_000L,
            effectiveResolutionPx = 1080,
            directUrl = "https://example.com/v1080.mp4:::https://example.com/a128.m4a:::mp4:::m4a",
            isSynthesized = true,
        )
        val synthBars = DownloadRouter.buildInitialStreamProgress(StreamSelection(mix = synthMix))
        assertEquals(2, synthBars.size)
        assertTrue(synthBars[0].label.startsWith("Video"))
        assertTrue(synthBars[1].label.startsWith("Audio"))

        val singleMix = StreamFormat(
            id = "18",
            kind = StreamKind.MIX,
            qualityLabel = "360p",
            codec = "avc1",
            container = "mp4",
            estimatedSizeBytes = 8_000_000L,
            directUrl = "https://example.com/18.mp4",
        )
        assertTrue(DownloadRouter.buildInitialStreamProgress(StreamSelection(mix = singleMix)).isEmpty())
    }

    @Test
    fun playlistUnionAndAutoLowerQualityFallback_workAsDesigned() {
        val e1 = PlaylistEntry("id1", "Episode 01", "https://example.com/1", playlistIndex = 0)
        val e2 = PlaylistEntry("id2", "Episode 02", "https://example.com/2", playlistIndex = 1)
        val r1 = FetchResult(
            "https://example.com/1", "Episode 01", null, emptyList(),
            listOf(vidStream("v1080", 1080), vidStream("v720", 720)),
            listOf(audStream("a128", 128)),
            emptyList(), RequestHeaders(), 3,
        )
        val r2 = FetchResult(
            "https://example.com/2", "Episode 02", null, emptyList(),
            listOf(vidStream("v720_2", 720), vidStream("v360_2", 360)),
            listOf(audStream("a128_2", 128)),
            emptyList(), RequestHeaders(), 3,
        )
        val qualities = PlaylistEngine.computePlaylistQualities(
            listOf(
                PlaylistVideoAnalysis(e1, PlaylistVideoState.READY, r1),
                PlaylistVideoAnalysis(e2, PlaylistVideoState.READY, r2),
            )
        )
        val q1080 = qualities.videoQualities.firstOrNull { it.heightPx == 1080 }
        assertNotNull(q1080)
        assertEquals(1, q1080?.availableCount)
        assertEquals(2, q1080?.totalReadyCount)

        val resolved1 = PlaylistEngine.resolveEffectiveSelection(q1080!!, r1)
        assertTrue(resolved1.isExactMatch)
        assertFalse(resolved1.usedLowerFallback)

        val resolved2 = PlaylistEngine.resolveEffectiveSelection(q1080, r2)
        assertFalse(resolved2.isExactMatch)
        assertTrue(resolved2.usedLowerFallback)
        assertEquals("720p", resolved2.matchedLabel)
        assertEquals("v720_2", resolved2.selection?.video?.id)
    }

    @Test
    fun playlistRangeParserAndFormatter_andHlsDetection() {
        val parsed = PlaylistEngine.parseVideoRange("1-3, 5, 8-10", totalCount = 12)
        assertEquals(setOf(0, 1, 2, 4, 7, 8, 9), parsed)

        val entries = (1..10).map { i ->
            PlaylistEntry("id_$i", "Ep $i", "https://example.com/$i", playlistIndex = i - 1)
        }
        val excluded = entries.mapIndexedNotNull { idx, e -> if (idx !in parsed!!) e.id else null }.toSet()
        assertEquals("1-3,5,8-10", PlaylistQueueHelper.formatEntryRange(entries, excluded))

        assertTrue(PlaylistEngine.containsHlsOrDash("https://cdn.example.com/live/master.m3u8?token=abc"))
        assertTrue(PlaylistEngine.containsHlsOrDash("https://cdn.example.com/dash/manifest.mpd"))
        assertFalse(PlaylistEngine.containsHlsOrDash("https://example.com/playlist?list=PL123"))
    }
}
