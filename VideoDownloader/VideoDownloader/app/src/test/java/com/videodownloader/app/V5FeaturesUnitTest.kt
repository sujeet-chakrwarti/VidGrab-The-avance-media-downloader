package com.videodownloader.app

import com.videodownloader.app.data.engine.PlaylistEngine
import com.videodownloader.app.data.model.*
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
}
