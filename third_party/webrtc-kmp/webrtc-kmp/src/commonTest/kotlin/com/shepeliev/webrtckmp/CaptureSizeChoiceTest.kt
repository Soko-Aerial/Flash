package com.shepeliev.webrtckmp

import com.shepeliev.webrtckmp.capturer.CaptureSizeChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CaptureSizeChoiceTest {
    private val phone = listOf(1920 to 1080, 1280 to 720, 960 to 540, 640 to 480, 640 to 360, 320 to 240)

    @Test
    fun anExactModeIsOpened() {
        assertEquals(960 to 540, CaptureSizeChoice.largestWithin(phone, 960, 540))
    }

    @Test
    fun neverSnapsUpToABiggerMode() {
        val noQhd = phone - (960 to 540)
        // getClosestSupportedSize would pick 1280x720 here (|320|+|180| < |320|+|60|... it is the nearer sum).
        assertEquals(640 to 360, CaptureSizeChoice.largestWithin(noQhd, 960, 540))
    }

    @Test
    fun aPortraitRequestMatchesLandscapeModes() {
        assertEquals(960 to 540, CaptureSizeChoice.largestWithin(phone, 540, 960))
    }

    @Test
    fun theRequestedShapeWinsOverALargerOtherShape() {
        assertEquals(640 to 360, CaptureSizeChoice.largestWithin(listOf(640 to 480, 640 to 360), 960, 540))
        assertEquals(640 to 480, CaptureSizeChoice.largestWithin(listOf(640 to 480, 320 to 240), 960, 540))
    }

    @Test
    fun nothingFitsMeansTheCallerFallsBack() {
        assertNull(CaptureSizeChoice.largestWithin(listOf(1920 to 1080), 640, 360))
        assertNull(CaptureSizeChoice.largestWithin(phone, 0, 0))
        assertNull(CaptureSizeChoice.largestWithin(emptyList(), 640, 360))
    }
}
