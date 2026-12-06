package com.chiha.hyperos.pageblur.xposed

import android.os.Handler
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import com.chiha.hyperos.pageblur.Config
import com.chiha.hyperos.pageblur.RenderTarget
import com.chiha.hyperos.pageblur.TAG
import com.chiha.hyperos.pageblur.renderTarget
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.abs

internal class DesktopRender(
    val abi: WallpaperAbi,
    val owner: WallpaperService.Engine,
    val impl: Any,
    val renderer: Any,
    private val worker: Handler,
    private val main: Handler,
    private val config: () -> Config,
    private val locked: () -> Boolean,
    val syntheticGlass: () -> Boolean,
) {
    @Volatile var pass: Pass? = null
    @Volatile var page: Float? = null
        private set
    @Volatile var detectedPages: Int? = null
        private set
    @Volatile var lockClearing = false
        private set
    @Volatile private var alive = true
    @Volatile private var hasSurface = owner.surfaceHolder.surface?.isValid == true
    private val pendingRefresh = AtomicBoolean()
    private val pendingRetry = AtomicBoolean()
    private val pendingCrop = AtomicBoolean()
    private var optedInOffsets = false
    @Volatile private var lastRequestTime = 0L
    @Volatile private var lastDebugAt = 0L

    companion object {
        val internalWrite = ThreadLocal<Boolean>()
        val frame = ThreadLocal<Frame>()
    }

    class Pass(val animator: Any, val glass: Any, radius: Float, shadow: Float) {
        val io = ReentrantLock()
        @Volatile var nativeRadius = radius
            private set
        @Volatile var nativeShadow = shadow
            private set
        @Volatile var lastFrame: RenderTarget? = null
        fun noteNative(radius: Boolean, value: Float) {
            if (radius) nativeRadius = value else nativeShadow = value
        }
        fun native() = RenderTarget(nativeRadius, nativeShadow)
    }

    fun notePage(value: Float, pages: Int? = null) {
        if (value.isFinite()) page = value
        if (pages != null && pages in 1..20) detectedPages = pages
    }

    fun invalidateFrame() { pass?.lastFrame = null }

    private fun surfaceReady(): Boolean = hasSurface ||
        (owner.surfaceHolder.surface?.isValid == true).also { if (it) hasSurface = true }

    fun shouldKeepEglWarm(): Boolean =
        alive && config().enabled && owner.isVisible && !locked() && !lockClearing && surfaceReady()

    fun scheduleIdleRelease(delayMs: Long = 1000L) {
        if (!alive) return
        val r = abi.idleTeardownOf(impl) ?: return
        worker.removeCallbacks(r)
        worker.postDelayed(r, delayMs)
    }

    fun flushForLock() {
        lockClearing = true
        invalidateFrame()
        try {
            val p = pass
            if (alive && surfaceReady() && p != null && differs(p.lastFrame, target(p))) {
                // Bypass normal redraw gating/coalescing to clear the shared lockscreen buffer.
                worker.post {
                    try {
                        if (alive && lockClearing && surfaceReady() && pass === p) abi.refresh.invoke(p.animator)
                    } catch (e: Exception) {
                        Log.w(TAG, "Native lockscreen clear request failed", e)
                    }
                }
            }
        } finally {
            scheduleIdleRelease()
        }
    }

    fun resumeFromLock() {
        lockClearing = false
        invalidateFrame()
        request()
    }

    fun surface(available: Boolean) {
        hasSurface = available
        if (!available) {
            pass = null
            pendingRefresh.set(false)
        }
    }
    fun finish() {
        alive = false
        surface(false)
    }

    @Synchronized fun capture(animator: Any, glass: Any): Boolean {
        if (!alive || !surfaceReady()) return false
        if (pass?.let { it.animator === animator && it.glass === glass } == true) return false
        val radius = (abi.getRadius.invoke(glass) as Float).takeIf { it.isFinite() } ?: 76f
        val shadow = abi.initialShadow(glass).takeIf { it.isFinite() } ?: 0f
        pass = Pass(animator, glass, radius, shadow)
        if (config().debug) Log.d(TAG, "capture: ${animator.javaClass.simpleName}, synthetic=${syntheticGlass()}, native radius=$radius, shadow=$shadow")
        return true
    }

    fun syncOffsets(span: Boolean) {
        if (!alive || abi.implOf(owner) !== impl) return
        if (!span && page != null) { page = null; request() }
        val want = span && config().enabled
        if (want == optedInOffsets) return
        owner.setOffsetNotificationsEnabled(want || !abi.nativeSuppressesOffsets())
        optedInOffsets = want
        if (config().debug) Log.d(TAG, "Desktop offset notifications: opted in=$want, span=$span")
    }

    fun wantPanLock(): Boolean {
        val settings = config()
        return alive && settings.enabled && settings.lockPan && abi.rendererPanCandidate()
    }

    fun rebuildCrop() {
        if (!alive || !surfaceReady() || !pendingCrop.compareAndSet(false, true)) return
        if (!main.post {
            try {
                if (!alive || !surfaceReady() || abi.implOf(owner) !== impl) return@post
                val source = abi.imageSource.get(impl) as? String ?: return@post
                // Reuse the OEM texture/SurfaceHolder resize path (DesktopImageEngineImpl.onWallpaperUpdate).
                abi.updateImage.invoke(impl, source, android.app.WallpaperManager.FLAG_SYSTEM)
            } catch (e: Exception) { Log.w(TAG, "Could not refresh desktop crop; restart wallpaper to apply", e) }
            finally { pendingCrop.set(false) }
        }) pendingCrop.set(false)
    }

    private fun target(p: Pass): RenderTarget {
        val cfg = config()
        val synth = syntheticGlass()
        if (!cfg.enabled) return if (synth) RenderTarget(0f, 1f) else p.native()
        if (lockClearing || locked()) return if (synth) RenderTarget(0f, 1f) else p.native()
        if (!owner.isVisible && !synth) return p.native()
        val baseRadius = if (synth) 76f else p.nativeRadius
        return renderTarget(cfg, page, baseRadius, p.nativeShadow, detectedPages)
    }

    private fun differs(a: RenderTarget?, b: RenderTarget): Boolean = a == null ||
        (a.radius >= 1f) != (b.radius >= 1f) || abs(a.radius - b.radius) > .05f || abs(a.shadow - b.shadow) > .003f

    fun request() = request(retryIfPending = true)

    private fun request(retryIfPending: Boolean) {
        val p = pass ?: return
        if (!alive || !surfaceReady() || !owner.isVisible || lockClearing || locked()) return
        val desired = target(p)
        if (!differs(p.lastFrame, desired)) return
        if (pendingRefresh.get()) {
            // Native U() can decline to draw while switching engines. Keep one retry for
            // a coalesced update (e.g. settings/unlock) even if no further offsets arrive.
            val remaining = 250L - (SystemClock.uptimeMillis() - lastRequestTime)
            if (remaining > 0) {
                if (retryIfPending && pendingRetry.compareAndSet(false, true) && !worker.postDelayed({
                        pendingRetry.set(false)
                        request(retryIfPending = false)
                    }, remaining)) pendingRetry.set(false)
                return
            }
            pendingRefresh.set(false)
        }
        if (!pendingRefresh.compareAndSet(false, true)) return
        lastRequestTime = SystemClock.uptimeMillis()
        if (!worker.post {
            try {
                val current = pass
                if (!alive || !surfaceReady() || current == null || !owner.isVisible || lockClearing || locked()) {
                    pendingRefresh.set(false)
                    return@post
                }
                val latest = target(current)
                if (!differs(current.lastFrame, latest)) { pendingRefresh.set(false); return@post }
                if (config().debug && SystemClock.uptimeMillis() - lastDebugAt >= 300L) {
                    lastDebugAt = SystemClock.uptimeMillis()
                    Log.d(TAG, "Request redraw: page=$page radius=${latest.radius} shadow=${latest.shadow}")
                }
                abi.refresh.invoke(current.animator)
            } catch (e: Exception) {
                pendingRefresh.set(false)
                Log.w(TAG, "Native redraw request failed", e)
            }
        }) pendingRefresh.set(false)
    }

    fun beginFrame(): Frame? {
        val p = pass ?: return null
        if (!alive || !surfaceReady() || frame.get() != null) return null
        p.io.lock()
        return try {
            Frame(this, p, p.native(), target(p)).also { frame.set(it) }
        } catch (e: Throwable) {
            p.io.unlock()
            throw e
        }
    }

    internal class Frame(
        private val state: DesktopRender, val pass: Pass,
        private val native: RenderTarget, private val target: RenderTarget,
    ) {
        private var began = false
        private var changedRadius = false
        private var changedShadow = false
        private var drawn = native

        fun apply() {
            if (began) return
            began = true
            try {
                internalWrite.set(true)
                if (native.radius != target.radius) {
                    changedRadius = true
                    state.abi.setRadius.invoke(pass.glass, target.radius)
                }
                if (native.shadow != target.shadow) {
                    changedShadow = true
                    state.abi.setShadow.invoke(pass.glass, target.shadow)
                }
                drawn = target
            } finally { internalWrite.remove() }
        }

        fun close() {
            try {
                internalWrite.set(true)
                try {
                    if (changedRadius) state.abi.setRadius.invoke(pass.glass, pass.nativeRadius)
                } finally {
                    if (changedShadow) state.abi.setShadow.invoke(pass.glass, pass.nativeShadow)
                }
            } finally {
                internalWrite.remove()
                frame.remove()
                pass.io.unlock()
                pass.lastFrame = drawn
                state.pendingRefresh.set(false)
                // If an offset arrived during this draw, request a single follow-up using the newest snapshot.
                if (began && state.pass === pass) state.request()
            }
        }
    }
}
