package com.chiha.hyperos.pageblur.xposed

import android.app.WallpaperManager.FLAG_SYSTEM
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.view.SurfaceHolder
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

internal class WallpaperAbi(private val loader: ClassLoader) {
    private fun type(suffix: String) = Class.forName("com.miui.miwallpaper.$suffix", false, loader)
    val outer = type("wallpaperservice.UniversalWallpaper")
    val engine = type("wallpaperservice.UniversalWallpaper\$UniversalEngine")
    val desktop = type("wallpaperservice.ImageWallpaper\$DesktopEngine")
    val app = type("MiWallpaperApplication")
    val engineService = type("wallpaperservice.service.EngineService")
    val image = type("wallpaperservice.impl.ImageEngineImpl")
    val impl = type("wallpaperservice.impl.desktop.DesktopImageEngineImpl")
    val renderer = type("container.openGL.DesktopAnimImageWallpaperRenderer")
    val rendererBase = type("opengl.ImageWallpaperRenderer")
    val animatorBase = type("opengl.ordinary.AnimatorProgram")
    val animator = type("opengl.guass.BlurGlassAnimatorProgram")
    val glass = type("opengl.guass.BlurGlassAnimGLProgram")
    val up = type("opengl.guass.UpSamplingAnimGLProgram")
    val system = type("utils.SystemSettingUtils")
    private val build = type("utils.SystemBuildUtil")
    val imageUpdateJob = type("utils.f")

    val offsetsTypes = arrayOf(Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!,
        Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    val offsets = method(engine, "onOffsetsChanged", *offsetsTypes)
    // Verified on UniversalWallpaper$UniversalEngine (RE_REPORT.md, 0x2026ac).
    val onCommand: Method? = runCatching {
        val int = Int::class.javaPrimitiveType!!
        method(engine, "onCommand", String::class.java, int, int, int, Bundle::class.java,
            Boolean::class.javaPrimitiveType!!).also {
            check(it.returnType == Bundle::class.java && !Modifier.isStatic(it.modifiers))
        }
    }.getOrNull()
    val makeAnimator = method(renderer, "getAnimatorProgram", Context::class.java)
    val draw = method(glass, "commonDraw", Boolean::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!)
    val rendererDraw = method(rendererBase, "onDrawFrame")
    val setRadius = method(glass, "setRadius", Float::class.javaPrimitiveType!!)
    val setShadow = method(glass, "setShadowRatio", Float::class.javaPrimitiveType!!)
    val getRadius = method(glass, "getBlurRadius")
    val refresh = method(animatorBase, "refresh")
    private val idleTeardownField = runCatching {
        image.getDeclaredField("p").apply { isAccessible = true }
    }.getOrNull()
    val idleTeardownRun: Method? = runCatching {
        idleTeardownField?.type?.getDeclaredMethod("run")?.apply { isAccessible = true }
    }.getOrNull()
    private val idleTeardownOwnerField: Field? = runCatching {
        idleTeardownField?.type?.declaredFields?.firstOrNull { image.isAssignableFrom(it.type) }
            ?.apply { isAccessible = true }
    }.getOrNull()
    val setKeyguardLocked: Method? = runCatching {
        method(type("manager.WallpaperServiceController"), "M", Boolean::class.javaPrimitiveType!!)
    }.getOrNull()
    val effectType = method(animatorBase, "getEffectType")
    private val suppressOffsets = method(build, "e")
    val getEffect = method(system, "i", Int::class.javaPrimitiveType!!)
    val setScrollSpan: Method? = runCatching {
        method(system, "y", Int::class.javaPrimitiveType!!).also {
            check(Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE)
        }
    }.getOrNull()
    val desktopHandleEffect = desktopReplacement("d")
    val desktopHandleUpdate = desktopReplacement("e")
    private fun desktopReplacement(name: String): Method? = runCatching {
        method(desktop, name, Int::class.javaPrimitiveType!!, String::class.java).also {
            check(!Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE)
        }
    }.getOrNull()
    private val shaderLookup by lazy {
        runCatching {
            val service = type("server.MiuiWallpaperManagerService")
            val instance = method(service, "p")
            val shader = method(service, "y", Int::class.javaPrimitiveType!!)
            check(Modifier.isStatic(instance.modifiers) && instance.returnType == service)
            check(!Modifier.isStatic(shader.modifiers) && shader.returnType == Int::class.javaPrimitiveType)
            instance to shader
        }.getOrNull()
    }

    fun shaderIdOf(which: Int): Int = runCatching {
        val (instance, shader) = shaderLookup ?: return -1
        val service = instance.invoke(null) ?: return -1
        shader.invoke(service, which) as? Int ?: -1
    }.getOrDefault(-1)

    fun nativeSuppressesOffsets() = suppressOffsets.invoke(null) == true
    fun rendererPanCandidate() = getEffect.invoke(null, FLAG_SYSTEM).let { it == 0 || it == 3 }
    val pages = impl.getDeclaredField("A").apply { isAccessible = true }
    val cropStep = impl.getDeclaredField("z").apply { isAccessible = true }
    val holderClass = SurfaceHolder::class.java

    private val serviceField = Ref("f", engineService, impl)
    private val rendererField = Ref("H", renderer, renderer)
    private val animatorField = Ref("mAnimator", animatorBase, animator)
    private val glassField = Ref("mBlurGlassAnimGLProgram", glass, glass)
    private val upField = Ref("mUpSamplingAnimGLProgram", up, up)
    private val handlerField = Ref("f", Handler::class.java, Handler::class.java)
    private val shadowField = up.getDeclaredField("mShadowRatio").apply { isAccessible = true }
    private val jobOwner = imageUpdateJob.getDeclaredField("b").apply { isAccessible = true }
    val updateImage = method(impl, "onWallpaperUpdate", String::class.java, Int::class.javaPrimitiveType!!)
    val imageSource = impl.getDeclaredField("C").apply { isAccessible = true }
    fun jobImpl(job: Any): Any? = jobOwner.get(job)?.takeIf { it.javaClass == impl }
    fun idleTeardownOf(impl: Any): Runnable? = runCatching {
        idleTeardownField?.get(impl) as? Runnable
    }.getOrNull()
    fun idleTeardownImpl(runnable: Any): Any? = runCatching {
        idleTeardownOwnerField?.get(runnable)?.takeIf { it.javaClass == impl }
    }.getOrNull()
    fun implOf(owner: Any): Any? = serviceField.read(owner)?.takeIf { it.javaClass == impl }
    fun rendererOf(owner: Any) = rendererField.read(owner)
    fun animatorOf(owner: Any) = animatorField.read(owner)
    fun glassOf(owner: Any) = glassField.read(owner)
    fun handlerOf(owner: Any) = handlerField.read(owner) as? Handler
    fun initialShadow(owner: Any): Float = upField.read(owner)?.let { shadowField.getFloat(it) } ?: 0f

    fun method(owner: Class<*>, name: String, vararg args: Class<*>): Method =
        owner.getDeclaredMethod(name, *args).apply { isAccessible = true }

    private class Ref(val preferred: String, val declared: Class<*>, val actual: Class<*>) {
        private val cache = ConcurrentHashMap<Class<*>, List<Field>>()
        fun read(owner: Any): Any? {
            val fields = cache.getOrPut(owner.javaClass) {
                generateSequence(owner.javaClass as Class<*>?) { it.superclass }.flatMap { it.declaredFields.asSequence() }
                    .filter { !Modifier.isStatic(it.modifiers) && (declared.isAssignableFrom(it.type) || actual.isAssignableFrom(it.type)) }
                    .mapNotNull { runCatching { it.apply { isAccessible = true } }.getOrNull() }.toList()
            }
            val named = fields.firstOrNull { it.name == preferred }
            named?.get(owner)?.takeIf(actual::isInstance)?.let { return it }
            var match: Any? = null
            for (field in fields) {
                val value = field.get(owner)?.takeIf(actual::isInstance) ?: continue
                if (match != null && match !== value) return null
                match = value
            }
            return match
        }
    }
}
