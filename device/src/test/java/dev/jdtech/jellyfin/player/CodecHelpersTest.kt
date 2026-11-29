package dev.jdtech.jellyfin.player

import android.media.MediaCodecInfo.CodecProfileLevel
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

/** The codec and profile names the probe gives a decoder's capabilities. */
class CodecHelpersTest {

    @Test
    fun `av1 decoder profiles are mapped`() {
        // #1029: AV1 fell through to no profile, so the export listed "av1": [].
        assertEquals(
            "Main 8",
            CodecHelpers.getVideoProfile("av1", CodecProfileLevel.AV1ProfileMain8),
        )
        assertEquals(
            "Main 10",
            CodecHelpers.getVideoProfile("av1", CodecProfileLevel.AV1ProfileMain10),
        )
        assertEquals(
            "Main 10 HDR10",
            CodecHelpers.getVideoProfile("av1", CodecProfileLevel.AV1ProfileMain10HDR10),
        )
        assertEquals(
            "Main 10 HDR10+",
            CodecHelpers.getVideoProfile("av1", CodecProfileLevel.AV1ProfileMain10HDR10Plus),
        )
    }

    @Test
    fun `av1 levels are the server's seq_level_idx`() {
        assertEquals(0, CodecHelpers.getVideoLevel("av1", CodecProfileLevel.AV1Level2))
        assertEquals(1, CodecHelpers.getVideoLevel("av1", CodecProfileLevel.AV1Level21))
        assertEquals(8, CodecHelpers.getVideoLevel("av1", CodecProfileLevel.AV1Level4))
        assertEquals(13, CodecHelpers.getVideoLevel("av1", CodecProfileLevel.AV1Level51))
        assertEquals(15, CodecHelpers.getVideoLevel("av1", CodecProfileLevel.AV1Level53))
        assertEquals(23, CodecHelpers.getVideoLevel("av1", CodecProfileLevel.AV1Level73))
    }

    @Test
    fun `an unknown av1 profile maps to nothing`() {
        assertNull(CodecHelpers.getVideoProfile("av1", 0x40000))
    }

    @Test
    fun `av1 is the codec of its mime type`() {
        assertEquals("av1", CodecHelpers.getVideoCodec("video/av01"))
    }
}
