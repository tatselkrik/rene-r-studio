package com.idphoto.printing.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputSamplingTest {
    @Test fun landscapeMaintainsPrintDetailAcrossSamplingBoundaries() {
        for (width in 1..50000) {
            val sample = sampleForWidth(width, 2100)
            assertTrue(width / sample >= minOf(2100, width))
            assertTrue(width / sample < 4200)
        }
        assertEquals(1, sampleForWidth(2800, 2100))
        assertEquals(2, sampleForWidth(4900, 2100))
    }
}
