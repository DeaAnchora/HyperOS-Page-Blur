package com.chiha.hyperos.pageblur

import org.junit.Assert.*
import org.junit.Test

class UnlockTransitionTest {
    private val clear = RenderTarget(0f, 1f)
    private val blurred = RenderTarget(76f, 0f)

    @Test fun nonPositiveElapsedStartsAtClearFrame() {
        assertSame(clear, blendUnlockTarget(clear, blurred, -1L))
        assertSame(clear, blendUnlockTarget(clear, blurred, 0L))
        val next = blendUnlockTarget(clear, blurred, 8L)
        assertTrue(next.radius in 4f..6f)
        assertTrue(next.shadow < 1f)
    }

    @Test fun radiusAndShadowFollowMonotonicCubicEaseOut() {
        val samples = listOf(90L to .578125f, 180L to .875f, 270L to .984375f)
        var previous = clear
        for ((elapsed, eased) in samples) {
            val frame = blendUnlockTarget(clear, blurred, elapsed)
            assertEquals(eased * blurred.radius, frame.radius, .0001f)
            assertEquals(1f - eased, frame.shadow, .0001f)
            assertTrue(frame.radius > previous.radius && frame.radius < blurred.radius)
            assertTrue(frame.shadow < previous.shadow && frame.shadow > blurred.shadow)
            previous = frame
        }
    }

    @Test fun easeOutClampsAtBothEnds() {
        assertEquals(0f, unlockEaseOut(-.5f), 0f)
        assertEquals(1f, unlockEaseOut(1.5f), 0f)
    }

    @Test fun durationBoundaryReturnsExactTarget() {
        val to = RenderTarget(46.37f, .12f)
        assertSame(to, blendUnlockTarget(clear, to, 360L))
        assertSame(to, blendUnlockTarget(clear, to, 800L))
        assertSame(to, blendUnlockTarget(clear, to, 120L, durationMs = 120L))
    }

    @Test fun twoClearTargetsSkipTheAnimation() {
        assertSame(clear, blendUnlockTarget(RenderTarget(.5f, .6f), clear, 0L))
        val to = RenderTarget(.8f, .9f)
        assertSame(to, blendUnlockTarget(clear, to, 80L))
        assertNotEquals(clear, blendUnlockTarget(blurred, clear, 80L))
    }

    @Test fun swipeTowardClearRetargetsTheFadeWithoutRestartOrOvershoot() {
        val config = Config(curve = Curve.LINEAR)
        var previous = blendUnlockTarget(clear, blurred, 180L)
        for (step in 1..16) {
            val target = renderTarget(config, 1f - step / 16f, blurred.radius, blurred.shadow)
            val frame = blendUnlockTarget(clear, target, 180L + 8L * step)
            assertTrue(frame.radius in clear.radius..target.radius)
            assertTrue(frame.shadow in target.shadow..clear.shadow)
            assertTrue(previous.radius - frame.radius in 0f..6f)
            assertTrue(frame.shadow - previous.shadow in 0f..0.08f)
            previous = frame
        }
        assertEquals(clear, previous)
    }
}
