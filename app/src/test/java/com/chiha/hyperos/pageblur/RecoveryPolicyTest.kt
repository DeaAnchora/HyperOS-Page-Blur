package com.chiha.hyperos.pageblur

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryPolicyTest {
    @Test fun `before user unlock span maintenance needs a loaded config`() {
        assertFalse(canMaintainSpan(false, false))
        assertTrue(canMaintainSpan(false, true))
        assertTrue(canMaintainSpan(true, false))
        assertTrue(canMaintainSpan(true, true))
    }

    @Test fun `intercept only exact zero when both switches are enabled`() {
        for (enabled in listOf(false, true)) for (keepSpan in listOf(false, true)) {
            for (value in listOf(null, -1, 0, 1, 2, Int.MAX_VALUE)) {
                val intercepted = shouldInterceptSpanReset(enabled, keepSpan, value)
                if (enabled && keepSpan && value == 0) assertTrue(intercepted) else assertFalse(intercepted)
            }
        }
    }

    @Test fun `span restoration requires opt in zero and an unused attempt`() {
        assertFalse(shouldRestoreSpan(false, true, 0, 0))
        assertFalse(shouldRestoreSpan(true, false, 0, 0))
        assertFalse(shouldRestoreSpan(true, true, 1, 0))
        assertFalse(shouldRestoreSpan(true, true, -1, 0))
        assertTrue(shouldRestoreSpan(true, true, 0, 2))
        assertFalse(shouldRestoreSpan(true, true, 0, 3))
        assertFalse(shouldRestoreSpan(true, true, 0, 4))
    }

    @Test fun `three attempts fit in a sliding window and expire individually`() {
        val budget = SpanRestoreBudget()
        assertTrue(budget.tryAcquire(true, true, 0, 0))
        assertTrue(budget.tryAcquire(true, true, 0, 2_000))
        assertTrue(budget.tryAcquire(true, true, 0, 4_000))
        assertFalse(budget.tryAcquire(true, true, 0, 9_999))
        assertTrue(budget.tryAcquire(true, true, 0, 10_000))
        assertFalse(budget.tryAcquire(true, true, 0, 11_999))
        assertTrue(budget.tryAcquire(true, true, 0, 12_000))
        assertFalse(budget.tryAcquire(true, true, 0, 12_001))
        repeat(3) { assertTrue(budget.tryAcquire(true, true, 0, 22_000)) }
        assertFalse(budget.tryAcquire(true, true, 0, 22_000))
    }

    @Test fun `ineligible observations do not spend the span budget`() {
        val budget = SpanRestoreBudget()
        repeat(5) {
            assertFalse(budget.tryAcquire(false, true, 0, 5))
            assertFalse(budget.tryAcquire(true, false, 0, 5))
            assertFalse(budget.tryAcquire(true, true, 1, 5))
        }
        repeat(3) { assertTrue(budget.tryAcquire(true, true, 0, 5)) }
        assertFalse(budget.tryAcquire(true, true, 0, 5))
    }

    @Test fun `heal only enabled unbound desktop with effect zero or three and no shader`() {
        assertTrue(shouldTriggerType3Heal(true, false, 0, 0, 0, null))
        assertTrue(shouldTriggerType3Heal(true, false, 3, 0, 0, null))
        assertFalse(shouldTriggerType3Heal(false, false, 0, 0, 0, null))
        assertFalse(shouldTriggerType3Heal(true, true, 0, 0, 0, null))
        for (effect in listOf(-1, 1, 2, 4, Int.MAX_VALUE)) {
            assertFalse(shouldTriggerType3Heal(true, false, effect, 0, 0, null))
        }
        for (shader in listOf(-1, 1, Int.MAX_VALUE)) {
            assertFalse(shouldTriggerType3Heal(true, false, 0, shader, 0, null))
        }
    }

    @Test fun `type three cooldown includes its exact boundary and handles a first heal at boot`() {
        assertFalse(shouldTriggerType3Heal(true, false, 0, 0, 0, 0))
        assertFalse(shouldTriggerType3Heal(true, false, 0, 0, 2_999, 0))
        assertTrue(shouldTriggerType3Heal(true, false, 0, 0, 3_000, 0))
        assertTrue(shouldTriggerType3Heal(true, false, 3, 0, 3_001, 0))
    }

    @Test fun `ignore unreadable or empty prefs without overwriting active configuration`() {
        assertFalse(shouldAcceptReloadedPrefs(false, false))
        assertFalse(shouldAcceptReloadedPrefs(false, true))
        assertFalse(shouldAcceptReloadedPrefs(true, false))
        assertTrue(shouldAcceptReloadedPrefs(true, true))
    }
}