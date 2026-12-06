package com.chiha.hyperos.pageblur

internal const val UNLOCK_FADE_DURATION_MS = 360L

internal fun unlockEaseOut(t: Float): Float {
    val remaining = 1f - t.coerceIn(0f, 1f)
    return 1f - remaining * remaining * remaining
}

internal fun blendUnlockTarget(
    from: RenderTarget,
    to: RenderTarget,
    elapsedMs: Long,
    durationMs: Long = UNLOCK_FADE_DURATION_MS,
): RenderTarget {
    if (to.radius < 1f && from.radius < 1f) return to
    if (elapsedMs >= durationMs) return to
    if (elapsedMs <= 0L) return from
    val eased = unlockEaseOut(elapsedMs.toFloat() / durationMs)
    return RenderTarget(
        from.radius + (to.radius - from.radius) * eased,
        from.shadow + (to.shadow - from.shadow) * eased,
    )
}
