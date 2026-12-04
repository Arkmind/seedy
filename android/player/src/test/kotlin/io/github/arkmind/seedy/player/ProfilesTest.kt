package io.github.arkmind.seedy.player

import org.jellyfin.sdk.model.api.DlnaProfileType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ProfilesTest {
    private fun caps(vararg video: String) = Capabilities(
        videoLevels = video.associateWith { 0 },
        hevc10 = false,
        av1Main10 = false,
        maxSize = emptyMap(),
        videoRanges = setOf("SDR"),
        audioCodecs = setOf("aac", "ac3"),
        outputChannels = 2,
    )

    @Test
    fun vc1IsConvertedEvenWithADecoder() {
        val profile = Profiles.build(caps("h264", "vc1"), 120_000_000)
        val video = profile.directPlayProfiles.orEmpty().filter { it.type == DlnaProfileType.VIDEO }
        for (p in video) assertFalse("${p.container}: ${p.videoCodec}", "vc1" in p.videoCodec.orEmpty().split(","))
        assertEquals("h264", video.first { it.container == "mkv" }.videoCodec)
    }
}
