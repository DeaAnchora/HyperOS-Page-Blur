package com.chiha.hyperos.pageblur.xposed

import android.app.KeyguardManager
import android.app.WallpaperManager.FLAG_SYSTEM
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.wallpaper.WallpaperService
import android.util.Log
import com.chiha.hyperos.pageblur.*
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Member
import java.util.IdentityHashMap
import kotlin.math.round

class MainHook : IXposedHookLoadPackage {
    override fun handleLoadPackage(param: XC_LoadPackage.LoadPackageParam) {
        if (param.packageName != WALLPAPER || param.processName != WALLPAPER) return
        runCatching { WallpaperHooks(WallpaperAbi(param.classLoader)).install() }
            .onFailure { Log.e(TAG, "Wallpaper ABI mismatch; not activating", it) }
    }
}

internal class WallpaperHooks(private val abi: WallpaperAbi) {
    private val monitor = Any()
    private val states = IdentityHashMap<Any, DesktopRender>()
    private val main = Handler(Looper.getMainLooper())
    private val hooks = mutableListOf<XC_MethodHook.Unhook>()
    private val panDepth = ThreadLocal<Int>()
    private val desktopOwnerFactory = ThreadLocal<Boolean>()
    private val desktopFactory = ThreadLocal<Boolean>()
    private val upgradeGlass = ThreadLocal<Boolean>()
    @Volatile private var application: Context? = null
    @Volatile private var controllerLocked = false
    @Volatile private var unlockGraceUntil = 0L
    private var lastOffsetLogAt = -250L
    private var wallpaperUid = -1
    @Volatile private var config = runCatching { Config.from(XSharedPreferences(MODULE, PREFS)) }
        .onFailure { Log.w(TAG, "Shared preferences not available; waiting for settings delivery", it) }
        .getOrDefault(Config())
    @Volatile private var lastError: String? = null
    @Volatile private var spanEnabled = false

    fun install() {
        try {
            bindLifecycle()
            bindPan()
            bindRender()
            hook(abi.method(abi.app, "onCreate"), after = { register(it.thisObject as Context) })
        } catch (failure: Throwable) {
            hooks.asReversed().forEach { it.unhook() }
            throw failure
        }
        Log.i(TAG, "Wallpaper hooks installed in $WALLPAPER")
    }

    private fun hook(member: Member, before: ((XC_MethodHook.MethodHookParam) -> Unit)? = null,
                     after: ((XC_MethodHook.MethodHookParam) -> Unit)? = null) {
        hooks += XposedBridge.hookMethod(member, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) = guarded { before?.invoke(param); Unit }
            override fun afterHookedMethod(param: MethodHookParam) = guarded { after?.invoke(param); Unit }
        })
    }

    private fun scopedFlag(member: Member, flag: ThreadLocal<Boolean>,
                           condition: (XC_MethodHook.MethodHookParam) -> Boolean,
                           after: ((XC_MethodHook.MethodHookParam) -> Unit)? = null) {
        val key = "pageblur.scope.${member.declaringClass.name}.${member.name}"
        hook(member, before = {
            it.setObjectExtra(key, flag.get() == true)
            flag.remove() // Mask any enclosing scope until this invocation has been checked.
            if (condition(it)) flag.set(true)
        }, after = {
            if (it.getObjectExtra(key) == true) flag.set(true) else flag.remove()
            after?.invoke(it)
        })
    }

    private fun guarded(block: () -> Unit) {
        try { block() } catch (e: Exception) {
            val name = "${e.javaClass.simpleName}: ${e.message}"
            if (lastError != name) { lastError = name; Log.e(TAG, "Wallpaper callback failed", e) }
        }
    }

    private fun state(owner: Any): DesktopRender? = synchronized(monitor) { states[owner] }
    private fun snapshot(): List<DesktopRender> = synchronized(monitor) { states.values.toList() }
    private fun byRenderer(renderer: Any) = synchronized(monitor) { states.values.singleOrNull { it.renderer === renderer } }
    private fun byImpl(impl: Any) = synchronized(monitor) { states.values.singleOrNull { it.impl === impl } }
    private fun byGlass(glass: Any) = synchronized(monitor) { states.values.singleOrNull { it.pass?.glass === glass }?.pass }
    private fun usableOwner(owner: Any) = abi.desktop.isInstance(owner) && (owner as WallpaperService.Engine).let {
        !it.isPreview && it.wallpaperFlags and FLAG_SYSTEM != 0
    }

    private fun bind(owner: Any, supplied: Any? = null): DesktopRender? {
        if (!usableOwner(owner)) return null
        val impl = (supplied ?: abi.implOf(owner))?.takeIf { it.javaClass == abi.impl }
        val renderer = impl?.let(abi::rendererOf)?.takeIf { it.javaClass == abi.renderer }
        val handler = impl?.let(abi::handlerOf)
        return synchronized(monitor) {
            val current = states[owner]
            if (current != null && current.impl === impl && current.renderer === renderer) return@synchronized current
            states.remove(owner)?.finish()
            if (impl == null || renderer == null || handler == null) return@synchronized null
            DesktopRender(abi, owner as WallpaperService.Engine, impl, renderer, handler, main,
                { config }, { isLockedNow() }, syntheticGlass = { systemEffect() == 0 })
                .also { states[owner] = it }
        }
    }

    private fun bindLifecycle() {
        abi.idleTeardownRun?.let { run ->
            runCatching {
                hook(run, before = idle@{ p ->
                    val impl = abi.idleTeardownImpl(p.thisObject) ?: return@idle
                    // This runnable class is shared. Suppress only this engine's idle teardown.
                    if (abi.idleTeardownOf(impl) === p.thisObject && byImpl(impl)?.shouldKeepEglWarm() == true) {
                        p.result = null
                    }
                })
            }.onFailure { Log.w(TAG, "Idle teardown hook unavailable", it) }
        }
        abi.setKeyguardLocked?.let { setter ->
            runCatching {
                hook(setter, after = { p ->
                    if (!p.hasThrowable()) (p.args[0] as? Boolean)?.let(::onLockChanged)
                })
            }.onFailure { Log.w(TAG, "Wallpaper keyguard hook unavailable", it) }
        }
        abi.onCommand?.let { command ->
            runCatching {
                hook(command, before = unlock@{ p ->
                    when (p.args[0]) {
                        "android.wallpaper.keyguardgoingaway", "miui.wallpaper.unlock", "action_keyguard_going_away" -> {
                            val s = state(p.thisObject) ?: bind(p.thisObject) ?: return@unlock
                            allowUnlock(900L)
                            resumeUnlockedEngine(s)
                        }
                    }
                })
            }.onFailure { Log.w(TAG, "Wallpaper unlock command hook unavailable", it) }
        }
        // a(String,int,EngineService) is the verified install path for both initial and replacement services.
        val install = abi.method(abi.engine, "a", String::class.java, Int::class.javaPrimitiveType!!, abi.engineService)
        hook(install, before = { bind(it.thisObject, it.args[2]) }, after = {
            if (usableOwner(it.thisObject)) bind(it.thisObject)?.let { s -> capture(s, abi.animatorOf(s.renderer)); s.syncOffsets(spanEnabled) }
        })
        hook(abi.method(abi.desktop, "b"), after = {
            if (!it.hasThrowable()) bind(it.thisObject, it.result)
        })
        hook(abi.method(abi.engine, "onCreate", abi.holderClass), after = {
            bind(it.thisObject)?.let { s -> capture(s, abi.animatorOf(s.renderer)); s.syncOffsets(spanEnabled) }
        })
        hook(abi.method(abi.engine, "onSurfaceCreated", abi.holderClass), before = {
            bind(it.thisObject)?.let { s -> s.surface(true); s.invalidateFrame() }
        })
        hook(abi.method(abi.engine, "onSurfaceDestroyed", abi.holderClass), before = {
            state(it.thisObject)?.surface(false)
        })
        hook(abi.method(abi.engine, "onDestroy"), before = {
            synchronized(monitor) { states.remove(it.thisObject) }?.finish()
        })
        hook(abi.method(abi.engine, "onVisibilityChanged", Boolean::class.javaPrimitiveType!!), after = {
            val s = state(it.thisObject) ?: return@hook
            if (it.args[0] == true) {
                capture(s, abi.animatorOf(s.renderer))
                s.syncOffsets(spanEnabled)
                if (!resumeFromLockIfUnlocked(s)) {
                    s.invalidateFrame()
                    s.request()
                }
            } else {
                s.cancelUnlockFade()
                s.scheduleIdleRelease()
            }
        })
        hook(abi.offsets, before = { p ->
            val s = state(p.thisObject) ?: bind(p.thisObject) ?: return@hook
            val x = p.args[0] as Float
            val step = p.args[2] as Float
            if (x.isFinite() && step.isFinite() && step > .0001f && step <= 1.0001f) {
                val pages = (round(1f / step).toInt() + 1).coerceIn(2, 20)
                s.notePage(x / step, pages)
            } else if (x == 0f && step.isFinite() && step <= 0f) {
                s.notePage(0f) // No count signal; keep any previously detected page count.
            }
            if (controllerLocked || s.lockClearing) resumeFromLockIfUnlocked(s)
            val panLocked = s.wantPanLock()
            if (config.debug) {
                val now = SystemClock.uptimeMillis()
                if (now - lastOffsetLogAt >= 250L) {
                    lastOffsetLogAt = now
                    Log.d(TAG, "onOffsetsChanged: x=$x step=$step page=${s.page} pages=${s.detectedPages} " +
                        "panLocked=$panLocked type3=${s.pass != null} locked=${isLockedNow()}")
                }
            }
            // Keep y/yStep/yPixels intact. J consumes xStep to derive the crop's page count.
            if (panLocked) {
                p.args[0] = .5f
                p.args[2] = 0f
                p.args[4] = 0
            }
            s.request()
        })
    }

    private fun bindPan() {
        val scrollSetting = abi.method(abi.system, "p")
        hook(scrollSetting, before = { if ((panDepth.get() ?: 0) > 0) it.result = false })
        fun scoped(m: Member, condition: (XC_MethodHook.MethodHookParam) -> Boolean) {
            val key = "pageblur.pan.${m.declaringClass.name}.${m.name}"
            hook(m, before = {
                if (condition(it)) {
                    it.setObjectExtra(key, true)
                    panDepth.set((panDepth.get() ?: 0) + 1)
                }
            }, after = {
                if (it.getObjectExtra(key) == true) {
                    val depth = (panDepth.get() ?: 1) - 1
                    if (depth == 0) panDepth.remove() else panDepth.set(depth)
                }
            })
        }
        // The desktop factory can also build streaming engines, which call the same renderer factory.
        // Keep animator eligibility separate from the optional crop lock.
        val desktopCtor = abi.impl.getDeclaredConstructor(abi.outer)
        scopedFlag(abi.method(abi.desktop, "b"), desktopOwnerFactory, condition = {
            usableOwner(it.thisObject) && config.enabled && systemEffect().let { e -> e == 0 || e == 3 }
        })
        scopedFlag(desktopCtor, desktopFactory, condition = {
            desktopOwnerFactory.get() == true && it.thisObject.javaClass == abi.impl
        })
        scoped(desktopCtor) {
            desktopOwnerFactory.get() == true && it.thisObject.javaClass == abi.impl && config.lockPan
        }
        scoped(abi.method(abi.impl, "c0")) { byImpl(it.thisObject)?.wantPanLock() == true }
        hook(abi.method(abi.impl, "e0"), after = { p ->
            // The OEM computes (1-y)/(A-1) even at A=1; Z multiplies it by the page index.
            if (byImpl(p.thisObject)?.wantPanLock() == true && abi.pages.getInt(p.thisObject) == 1) {
                abi.cropStep.setFloat(p.thisObject, 0f)
            }
        })
        scoped(abi.makeAnimator) { byRenderer(it.thisObject)?.wantPanLock() == true }
        scoped(abi.method(abi.imageUpdateJob, "run")) {
            abi.jobImpl(it.thisObject)?.let(::byImpl)?.wantPanLock() == true
        }
    }

    private fun systemEffect(): Int = application?.let {
        Settings.Secure.getInt(it.contentResolver, EFFECT, 0)
    } ?: -1

    private fun capture(s: DesktopRender, animator: Any?) {
        if (animator == null) return
        if (!abi.animator.isInstance(animator) || abi.effectType.invoke(animator) != 3) {
            if (s.pass != null) {
                s.pass = null
                main.post { s.syncOffsets(spanEnabled) }
            }
            return
        }
        val glass = abi.glassOf(animator) ?: return
        if (s.capture(animator, glass)) main.post { s.syncOffsets(spanEnabled) }
    }

    private fun bindRender() {
        hook(abi.getEffect, after = { p ->
            if (upgradeGlass.get() == true && p.args[0] == FLAG_SYSTEM && p.result == 0) {
                p.result = 3
                if (config.debug) Log.d(TAG, "getAnimatorProgram: desktop effect 0 -> 3 (shaderId=0)")
            }
        })
        scopedFlag(abi.makeAnimator, upgradeGlass, condition = { p ->
            config.enabled && p.thisObject.javaClass == abi.renderer &&
                (byRenderer(p.thisObject) != null || desktopFactory.get() == true) && abi.shaderIdOf(FLAG_SYSTEM) == 0
        }, after = { p ->
            if (!p.hasThrowable()) byRenderer(p.thisObject)?.let { capture(it, p.result) }
        })
        hook(abi.rendererDraw, before = { p ->
            val s = byRenderer(p.thisObject) ?: return@hook
            capture(s, abi.animatorOf(s.renderer))
            s.beginFrame()?.let { p.setObjectExtra("pageblur.frame", it) }
        }, after = { p -> (p.getObjectExtra("pageblur.frame") as? DesktopRender.Frame)?.close() })
        hook(abi.draw, before = { p ->
            val frame = DesktopRender.frame.get() ?: return@hook
            if (frame.pass.glass === p.thisObject) frame.apply()
        })
        for ((setter, radius) in listOf(abi.setRadius to true, abi.setShadow to false)) {
            hook(setter, before = { p ->
                if (DesktopRender.internalWrite.get() != true) {
                    byGlass(p.thisObject)?.let { pass ->
                        pass.io.lock()
                        p.setObjectExtra("pageblur.setter", pass)
                    }
                }
            }, after = { p ->
                val pass = p.getObjectExtra("pageblur.setter") as? DesktopRender.Pass ?: return@hook
                try {
                    val value = p.args[0] as Float
                    if (!p.hasThrowable() && value.isFinite()) pass.noteNative(radius, value)
                } finally { pass.io.unlock() }
            })
        }
    }

    private fun isKeyguardLocked(): Boolean =
        application?.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    private fun isLockedNow(): Boolean {
        if (controllerLocked) return true
        if (SystemClock.uptimeMillis() < unlockGraceUntil) return false
        return isKeyguardLocked()
    }

    private fun allowUnlock(graceMs: Long) = synchronized(monitor) {
        // A follow-up signal must not shorten the grace from keyguardgoingaway.
        unlockGraceUntil = maxOf(unlockGraceUntil, SystemClock.uptimeMillis() + graceMs)
        controllerLocked = false
    }

    private fun onLockChanged(locked: Boolean) {
        if (locked) {
            synchronized(monitor) {
                controllerLocked = true
                unlockGraceUntil = 0L
            }
        } else {
            allowUnlock(500L)
        }
        snapshot().forEach { s ->
            guarded { if (locked) s.flushForLock() else resumeUnlockedEngine(s) }
        }
    }

    private fun resumeUnlockedEngine(s: DesktopRender) {
        try { s.syncOffsets(spanEnabled) } finally { s.resumeFromLock(animate = true) }
    }

    private fun resumeFromLockIfUnlocked(s: DesktopRender): Boolean {
        if (isLockedNow()) return false
        s.resumeFromLock(animate = true)
        return true
    }

    private fun register(context: Context) {
        if (application != null) return
        val app = context.applicationContext ?: context
        application = app
        wallpaperUid = android.os.Process.myUid()
        fun updateSpan() {
            spanEnabled = Settings.Secure.getInt(app.contentResolver, SPAN, 0) == 1
            snapshot().forEach { it.syncOffsets(spanEnabled) }
        }
        updateSpan()
        app.contentResolver.registerContentObserver(Settings.Secure.getUriFor(SPAN), false, object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) { guarded { updateSpan() } }
        })
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = guarded {
                val action = intent.action
                when {
                    action == Intent.ACTION_SCREEN_OFF -> onLockChanged(true)
                    action == Intent.ACTION_USER_PRESENT ||
                        (action == Intent.ACTION_SCREEN_ON && !isKeyguardLocked()) -> onLockChanged(false)
                    else -> Unit
                }
            }
        }, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }, Context.RECEIVER_EXPORTED)
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = guarded {
                if (!isOrderedBroadcast || sentFromPackage != MODULE) return@guarded
                // Android attaches package/UID to the broadcast; neither comes from sender extras.
                if (sentFromUid < 0 || sentFromUid == wallpaperUid) return@guarded
                when (intent.action) {
                    ACTION_SETTINGS_CHANGED -> intent.getBundleExtra("config")?.let { bundle ->
                        val old = config
                        config = Config.from(bundle)
                        snapshot().forEach { s ->
                            if (!config.enabled) {
                                s.cancelUnlockFade()
                                s.scheduleIdleRelease()
                            }
                            s.syncOffsets(spanEnabled)
                            if (old.enabled != config.enabled ||
                                (old.lockPan && old.enabled) != (config.lockPan && config.enabled)) s.rebuildCrop()
                            s.invalidateFrame()
                            s.request()
                        }
                    }
                    ACTION_PING -> Unit
                    else -> return@guarded
                }
                val all = snapshot()
                val s = all.firstOrNull { it.owner.isVisible && it.pass != null }
                    ?: all.firstOrNull { it.pass != null } ?: all.firstOrNull()
                setResult(ACK, null, Bundle().apply {
                    putLong("nonce", intent.getLongExtra("nonce", 0L))
                    putString("engine", s?.let { "DesktopEngine / ${it.impl.javaClass.simpleName}" } ?: "尚无受支持的桌面图片引擎")
                    putBoolean("type3", s?.pass != null)
                    putBoolean("synthetic", s?.syntheticGlass?.invoke() == true)
                    putInt("systemEffect", systemEffect())
                    putFloat("page", s?.page ?: Float.NaN)
                    putFloat("radius", s?.pass?.lastFrame?.radius ?: Float.NaN)
                    putBoolean("locked", isLockedNow())
                    putInt("detectedPages", s?.detectedPages ?: 0)
                    putString("error", lastError)
                })
            }
        }, IntentFilter().apply { addAction(ACTION_SETTINGS_CHANGED); addAction(ACTION_PING) }, Context.RECEIVER_EXPORTED)
    }
}
