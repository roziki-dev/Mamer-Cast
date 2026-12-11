package com.mamercast.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamQualityTest {

    @Test
    fun scalesPortrait1080pDownTo720pAlignedTo16() {
        val (w, h) = StreamQuality.HD_720P_60.computeAlignedSize(1080, 2400)
        assertEquals(720, w)
        assertEquals(0, w % 16)
        assertEquals(0, h % 16)
        assertEquals(1600, h)
    }

    @Test
    fun keepsSmallerResolutionUnscaledButAligned() {
        val (w, h) = StreamQuality.FHD_1080P_60.computeAlignedSize(720, 1280)
        assertEquals(720, w)
        assertEquals(1280, h)
    }
}
