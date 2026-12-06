package com.chiha.hyperos.pageblur

internal const val SPAN_RESTORE_WINDOW_MS = 10_000L
internal const val MAX_SPAN_RESTORE_ATTEMPTS = 3
internal const val TYPE3_HEAL_COOLDOWN_MS = 3_000L

internal fun canMaintainSpan(userUnlocked: Boolean, hasLoadedUserConfig: Boolean): Boolean =
    userUnlocked || hasLoadedUserConfig

internal fun shouldInterceptSpanReset(enabled: Boolean, keepSpan: Boolean, targetValue: Int?): Boolean =
    enabled && keepSpan && targetValue == 0

internal fun shouldRestoreSpan(enabled: Boolean, keepSpan: Boolean, currentSpan: Int, attemptsInWindow: Int): Boolean =
    shouldInterceptSpanReset(enabled, keepSpan, currentSpan) && attemptsInWindow < MAX_SPAN_RESTORE_ATTEMPTS

// Main-thread confined. Failed writes count, too, so a denied write cannot cause a loop.
internal class SpanRestoreBudget {
    private val attempts = ArrayDeque<Long>()

    fun tryAcquire(enabled: Boolean, keepSpan: Boolean, currentSpan: Int, nowMs: Long): Boolean {
        while (attempts.isNotEmpty() && nowMs - attempts.first() >= SPAN_RESTORE_WINDOW_MS) {
            attempts.removeFirst()
        }
        if (!shouldRestoreSpan(enabled, keepSpan, currentSpan, attempts.size)) return false
        attempts.addLast(nowMs)
        return true
    }
}

internal fun shouldTriggerType3Heal(
    enabled: Boolean, hasPass: Boolean, systemEffect: Int, shaderId: Int, nowMs: Long, lastHealMs: Long?,
): Boolean = enabled && !hasPass && (systemEffect == 0 || systemEffect == 3) && shaderId == 0 &&
    (lastHealMs == null || nowMs - lastHealMs >= TYPE3_HEAL_COOLDOWN_MS)

internal fun shouldAcceptReloadedPrefs(canRead: Boolean, hasAnyKey: Boolean): Boolean = canRead && hasAnyKey
