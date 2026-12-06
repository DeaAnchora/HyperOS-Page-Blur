package com.chiha.hyperos.pageblur

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepSpanConfigTest {
    @Test fun `old and empty preferences default to keeping span`() {
        val legacy = Config.from(mapOf("enabled" to false, "maxRadius" to 48, "homePageIndex" to 1))
        assertEquals(Config(enabled = false, maxRadius = 48, pageBlurStates = "001"), legacy)
        assertTrue(legacy.keepSpan)
        assertTrue(Config.from(emptyMap<String, Any>()).keepSpan)
    }

    @Test fun `invalid keepSpan value falls back to true`() {
        assertTrue(Config.from(mapOf("keepSpan" to "false")).keepSpan)
        assertTrue(Config.from(mapOf("keepSpan" to 0)).keepSpan)
    }

    @Test fun `both keepSpan values round trip without losing other settings`() {
        for (keepSpan in listOf(false, true)) {
            val original = Config(enabled = false, maxRadius = 29, curve = Curve.LINEAR,
                pageBlurStates = "101", blurBeyond = false, lockPan = false,
                smoothLight = false, debug = true, keepSpan = keepSpan)
            assertEquals(keepSpan, original.values()["keepSpan"])
            assertEquals(original, Config.from(original.values()))
        }
    }
}