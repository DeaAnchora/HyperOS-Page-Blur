package com.chiha.hyperos.pageblur

import android.content.SharedPreferences
import android.os.Bundle
import kotlin.math.floor

const val MODULE = "com.chiha.hyperos.pageblur"
const val WALLPAPER = "com.miui.miwallpaper"
const val PREFS = "hyper_page_blur_prefs"
const val TAG = "HyperPageBlur"
const val SPAN = "pref_key_wallpaper_screen_scrolled_span"
const val EFFECT = "wallpaper_effect_type_1"
const val ACTION_SETTINGS_CHANGED = "$MODULE.ACTION_SETTINGS_CHANGED"
const val ACTION_PING = "$MODULE.ACTION_PING"
const val ACK = 421
const val MAX_CONFIGURED_PAGES = 12
private const val DEFAULT_PAGE_BLUR_STATES = "011"

enum class Curve(val label: String) {
    SMOOTHSTEP("柔和缓动 · Smoothstep"), LINEAR("完全线性 · Linear"),
    EASE_IN_OUT_QUAD("先慢后快再慢 · Quad"), EASE_OUT_CUBIC("快出柔和 · Cubic");

    fun map(x: Float): Float = when (this) {
        SMOOTHSTEP -> x * x * (3f - 2f * x)
        LINEAR -> x
        EASE_IN_OUT_QUAD -> if (x < .5f) 2f * x * x else 1f - 2f * (1f - x) * (1f - x)
        EASE_OUT_CUBIC -> 1f - (1f - x) * (1f - x) * (1f - x)
    }
}

data class Config(
    val enabled: Boolean = true,
    val maxRadius: Int = 76,
    val curve: Curve = Curve.SMOOTHSTEP,
    val pageBlurStates: String = DEFAULT_PAGE_BLUR_STATES,
    val blurBeyond: Boolean = true,
    val lockPan: Boolean = true,
    val smoothLight: Boolean = true,
    val debug: Boolean = false,
    val keepSpan: Boolean = true,
) {
    val configuredPages: Int get() = pageBlurStates.length

    fun isPageBlurred(index: Int): Boolean =
        pageBlurStates.getOrNull(index.coerceAtLeast(0))?.let { it == '1' } ?: blurBeyond

    fun withPageBlurred(index: Int, blurred: Boolean): Config {
        if (index !in 0 until MAX_CONFIGURED_PAGES) return this
        val states = withPageCount(maxOf(configuredPages, index + 1)).pageBlurStates
        return copy(pageBlurStates = StringBuilder(states).apply {
            setCharAt(index, if (blurred) '1' else '0')
        }.toString())
    }

    fun withPageCount(count: Int): Config {
        val size = count.coerceIn(1, MAX_CONFIGURED_PAGES)
        return copy(pageBlurStates = pageBlurStates.take(size).padEnd(size, if (blurBeyond) '1' else '0'))
    }

    fun progress(page: Float, totalPages: Int? = null): Float {
        if (!page.isFinite()) return if (isPageBlurred(0)) 1f else 0f
        val clamped = if (totalPages != null && totalPages >= 1) {
            page.coerceIn(0f, (totalPages - 1).toFloat())
        } else page.coerceAtLeast(0f)
        val left = floor(clamped).toInt()
        val frac = (clamped - left).coerceIn(0f, 1f)
        val a = if (isPageBlurred(left)) 1f else 0f
        val b = if (isPageBlurred(if (left == Int.MAX_VALUE) left else left + 1)) 1f else 0f
        return when {
            a == b -> a
            b > a -> curve.map(frac)
            else -> 1f - curve.map(frac)
        }
    }

    fun values(): Map<String, Any> = mapOf(
        "enabled" to enabled, "maxRadius" to maxRadius, "curve" to curve.name,
        "pageBlurStates" to sanitizePages(pageBlurStates), "blurBeyond" to blurBeyond,
        "lockPan" to lockPan, "smoothLight" to smoothLight, "debug" to debug,
        "keepSpan" to keepSpan,
    )

    fun write(prefs: SharedPreferences) = prefs.edit().apply {
        values().forEach { (k, v) -> when (v) {
            is Boolean -> putBoolean(k, v)
            is Int -> putInt(k, v)
            is String -> putString(k, v)
        } }
    }.apply()

    fun bundle() = Bundle().apply {
        values().forEach { (k, v) -> when (v) {
            is Boolean -> putBoolean(k, v)
            is Int -> putInt(k, v)
            is String -> putString(k, v)
        } }
    }

    companion object {
        fun from(prefs: SharedPreferences): Config = from(prefs.all)
        internal fun from(values: Map<String, *>) = decode(values::get, values::containsKey)
        @Suppress("DEPRECATION")
        fun from(bundle: Bundle) = decode(bundle::get, bundle::containsKey)

        private fun sanitizePages(states: String?): String = states.orEmpty()
            .filter { it == '0' || it == '1' }.take(MAX_CONFIGURED_PAGES)
            .ifEmpty { DEFAULT_PAGE_BLUR_STATES }

        internal fun decode(get: (String) -> Any?, contains: (String) -> Boolean): Config {
            val hasPageStates = contains("pageBlurStates")
            val states = if (hasPageStates) {
                sanitizePages(get("pageBlurStates") as? String)
            } else {
                val home = get("homePageIndex") as? Int ?: 0
                val onlyRight = get("onlyRightOfHome") as? Boolean ?: true
                val count = (home.toLong() + 2).coerceIn(3, MAX_CONFIGURED_PAGES.toLong()).toInt()
                buildString(count) {
                    for (i in 0 until count) {
                        val blurred = if (onlyRight) i > home else i != home
                        append(if (blurred) '1' else '0')
                    }
                }
            }
            return Config(
                enabled = get("enabled") as? Boolean ?: true,
                maxRadius = (get("maxRadius") as? Int ?: 76).coerceIn(10, 100),
                curve = Curve.entries.firstOrNull { it.name == get("curve") } ?: Curve.SMOOTHSTEP,
                pageBlurStates = states,
                blurBeyond = if (hasPageStates) get("blurBeyond") as? Boolean ?: true else true,
                lockPan = get("lockPan") as? Boolean ?: true,
                smoothLight = get("smoothLight") as? Boolean ?: true,
                debug = get("debug") as? Boolean ?: false,
                keepSpan = get("keepSpan") as? Boolean ?: true,
            )
        }
    }
}

data class RenderTarget(val radius: Float, val shadow: Float)

fun renderTarget(
    config: Config, page: Float?, nativeRadius: Float, nativeShadow: Float, totalPages: Int? = null,
): RenderTarget {
    if (!config.enabled) return RenderTarget(nativeRadius, nativeShadow)
    val eased = config.progress(page ?: 0f, totalPages)
    if (eased <= .004f) return RenderTarget(0f, 1f)
    val max = config.maxRadius * (nativeRadius / 76f).coerceIn(0f, 1f)
    if (max < 1f) return RenderTarget(0f, 1f)
    return RenderTarget(
        (1f + (max - 1f) * eased).coerceAtMost(config.maxRadius.toFloat()),
        if (config.smoothLight) 1f - (1f - nativeShadow) * eased else nativeShadow,
    )
}
