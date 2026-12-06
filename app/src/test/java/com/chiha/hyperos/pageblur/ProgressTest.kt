package com.chiha.hyperos.pageblur

import org.junit.Assert.*
import org.junit.Test

class ProgressTest {
    @Test fun curvesHaveFixedEndpointsAndNoReversals() {
        for (curve in Curve.entries) {
            assertEquals(0f, curve.map(0f), 0f)
            assertEquals(1f, curve.map(1f), 0f)
            var previous = 0f
            for (i in 1..1000) {
                val next = curve.map(i / 1000f)
                assertTrue("$curve at $i", next >= previous && next <= 1f)
                previous = next
            }
        }
    }

    @Test fun adjacentPageStatesBlendWithEveryCurve() {
        for (curve in Curve.entries) {
            val clear = Config(pageBlurStates = "00", curve = curve)
            val blurred = clear.copy(pageBlurStates = "11")
            val rising = clear.copy(pageBlurStates = "01")
            val falling = clear.copy(pageBlurStates = "10")
            for (frac in listOf(0f, .125f, .25f, .5f, .75f, 1f)) {
                assertEquals(0f, clear.progress(frac), 0f)
                assertEquals(1f, blurred.progress(frac), 0f)
                assertEquals(curve.map(frac), rising.progress(frac), 0f)
                assertEquals(1f - curve.map(frac), falling.progress(frac), 0f)
            }
        }
    }

    @Test fun alternatingPagesAndBlurredFirstPage() {
        val alternating = Config(pageBlurStates = "0101", curve = Curve.LINEAR)
        val samples = mapOf(0f to 0f, .25f to .25f, 1f to 1f, 1.25f to .75f, 2f to 0f, 2.25f to .25f, 3f to 1f)
        for ((page, expected) in samples) assertEquals(expected, alternating.progress(page), 0f)
        val firstBlurred = alternating.copy(pageBlurStates = "100")
        assertEquals(1f, firstBlurred.progress(0f), 0f)
        assertEquals(.75f, firstBlurred.progress(.25f), 0f)
        assertEquals(0f, firstBlurred.progress(1.5f), 0f)
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(0f, alternating.progress(invalid, 4), 0f)
            assertEquals(1f, firstBlurred.progress(invalid, 3), 0f)
        }
    }

    @Test fun overscrollClampsToActualPagesWhenKnown() {
        val c = Config(pageBlurStates = "1001", curve = Curve.LINEAR)
        assertEquals(1f, c.progress(-.75f), 0f)
        assertEquals(1f, c.progress(-.75f, 3), 0f)
        assertEquals(1f, c.progress(2f, 1), 0f)
        assertEquals(0f, c.progress(2.75f, 3), 0f)
        assertEquals(1f, c.progress(3f, 4), 0f)
        assertEquals(.75f, c.progress(2.75f, 0), 0f)
    }

    @Test fun beyondConfiguredPagesUsesSelectedDefault() {
        val clear = Config(pageBlurStates = "0", curve = Curve.LINEAR, blurBeyond = true)
        val blurred = clear.copy(pageBlurStates = "1", blurBeyond = false)
        assertFalse(clear.isPageBlurred(-1))
        assertTrue(blurred.isPageBlurred(-1))
        assertTrue(clear.isPageBlurred(1))
        assertFalse(blurred.isPageBlurred(1))
        assertEquals(.25f, clear.progress(.25f), 0f)
        assertEquals(.75f, blurred.progress(.25f), 0f)
        for (page in listOf(1f, 5f, Float.MAX_VALUE)) {
            assertEquals(1f, clear.progress(page), 0f)
            assertEquals(0f, blurred.progress(page), 0f)
        }
    }

    @Test fun pageEditsRespectBoundsAndUseBeyondDefaultForNewPages() {
        val c = Config()
        assertEquals(3, c.configuredPages)
        assertEquals("010", c.withPageBlurred(2, false).pageBlurStates)
        assertEquals("011110", c.withPageBlurred(5, false).pageBlurStates)
        assertEquals("011001", c.copy(blurBeyond = false).withPageBlurred(5, true).pageBlurStates)
        assertEquals(c, c.withPageBlurred(-1, true))
        assertEquals(c, c.withPageBlurred(12, true))
        assertTrue(c.withPageBlurred(11, true).isPageBlurred(11))
        assertEquals("0", c.withPageCount(0).pageBlurStates)
        assertEquals("01", c.withPageCount(2).pageBlurStates)
        assertEquals("01111", c.withPageCount(5).pageBlurStates)
        assertEquals("01100", c.copy(blurBeyond = false).withPageCount(5).pageBlurStates)
        assertEquals(12, c.withPageCount(Int.MAX_VALUE).configuredPages)
    }

    @Test fun legacyConfigMigratesBothDirectionsAndKeepsOtherSettings() {
        assertEquals(Config(), decode())
        val right = decode("homePageIndex" to 2, "onlyRightOfHome" to true, "blurBeyond" to false,
            "enabled" to false, "maxRadius" to 89, "lockPan" to false, "curve" to "LINEAR",
            "smoothLight" to false, "debug" to true)
        assertEquals(Config(enabled = false, maxRadius = 89, curve = Curve.LINEAR, pageBlurStates = "0001",
            blurBeyond = true, lockPan = false, smoothLight = false, debug = true), right)
        assertEquals("1101", decode("homePageIndex" to 2, "onlyRightOfHome" to false).pageBlurStates)
        assertEquals("0".repeat(11) + "1", decode("homePageIndex" to 10).pageBlurStates)
        assertEquals(12, decode("homePageIndex" to Int.MAX_VALUE).configuredPages)
    }

    @Test fun storedPageStatesAreSanitizedAndTakePrecedenceOverLegacy() {
        val c = decode("pageBlurStates" to "x1 . 0" + "1".repeat(20), "homePageIndex" to 2, "blurBeyond" to false)
        assertEquals("10" + "1".repeat(10), c.pageBlurStates)
        assertFalse(c.blurBeyond)
        assertEquals(c, decode(*c.values().toList().toTypedArray()))
        assertEquals(Config(), decode("pageBlurStates" to "bad", "homePageIndex" to 5))
        assertEquals("011", decode("pageBlurStates" to null, "homePageIndex" to 5).pageBlurStates)
        assertEquals("01", Config(pageBlurStates = "y0?1").values()["pageBlurStates"])
        assertFalse("homePageIndex" in c.values())
        assertFalse("onlyRightOfHome" in c.values())
    }

    @Test fun renderTargetUsesFirstPageWhenOffsetIsUnknown() {
        val c = Config(curve = Curve.LINEAR)
        assertEquals(RenderTarget(0f, 1f), renderTarget(c, null, 76f, .25f))
        assertEquals(RenderTarget(76f, .25f), renderTarget(c.copy(pageBlurStates = "100"), null, 76f, .25f))
    }

    @Test fun renderTargetPreservesCutoffsAndRadiusAndShadowMapping() {
        val c = Config(curve = Curve.LINEAR)
        assertEquals(RenderTarget(0f, 1f), renderTarget(c, 0f, 76f, 0f))
        assertEquals(RenderTarget(0f, 1f), renderTarget(c, .004f, 76f, 0f))
        assertEquals(RenderTarget(0f, 1f), renderTarget(c, 1f, 0f, 1f))
        assertEquals(RenderTarget(76f, 0f), renderTarget(c, 1f, 76f, 0f))
        assertEquals(RenderTarget(38f, .5f), renderTarget(c, 1f, 38f, .5f))
        assertEquals(RenderTarget(38.5f, .5f), renderTarget(c, .5f, 76f, 0f))
        assertEquals(RenderTarget(38.5f, 0f), renderTarget(c.copy(smoothLight = false), .5f, 76f, 0f))
        assertEquals(RenderTarget(100f, 0f), renderTarget(c.copy(maxRadius = 100), 1f, 76f, 0f))
        assertEquals(RenderTarget(0f, 1f), renderTarget(c, 5f, 76f, 0f, totalPages = 1))
        for (page in listOf(null, 0f, .5f, 1f)) {
            assertEquals(RenderTarget(45f, .2f), renderTarget(c.copy(enabled = false), page, 45f, .2f))
        }
    }

    private fun decode(vararg entries: Pair<String, Any?>): Config {
        val values = mapOf(*entries)
        return Config.decode(values::get, values::containsKey)
    }
}
