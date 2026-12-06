package com.chiha.hyperos.pageblur.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

internal class UiStyle(val context: Context) {
    val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun tone(light: String, night: String) = Color.parseColor(if (dark) night else light)

    val canvas = tone("#F4F6FA", "#0D1017")
    val card = tone("#FFFFFF", "#161B26")
    val stroke = tone("#E6ECF5", "#242B3A")
    val inner = tone("#F0F3F9", "#1F2636")
    val accent = tone("#2B6BFF", "#4D8BFF")
    val accentSoft = tone("#EAF1FF", "#1A2B4C")
    val accentText = tone("#1E54D6", "#82B1FF")
    val primary = tone("#12161F", "#F2F5FA")
    val secondary = tone("#657085", "#98A3B8")
    val muted = tone("#949FB2", "#66728A")
    val divider = tone("#EDF1F7", "#232A39")
    val ok = tone("#12B76A", "#34D399")
    val okSoft = tone("#E8F8F0", "#122D25")
    val warn = tone("#E08600", "#FBBF24")
    val warnSoft = tone("#FFF4E5", "#2F2513")
    val error = tone("#E5484D", "#F87171")
    val errorSoft = tone("#FEECEE", "#33191D")
    val okText = tone("#087947", "#34D399")
    val warnText = tone("#9B5500", "#FBBF24")
    val errorText = tone("#B42C35", "#F87171")
    val clearSoft = tone("#E8F5FA", "#182E39")
    val clearText = tone("#236A80", "#A6DFED")
    val switchOff = tone("#CED7E6", "#3A455A")
    val primaryButtonText = if (dark) canvas else Color.WHITE

    fun px(dp: Float) = dp * context.resources.displayMetrics.density
    fun dp(dp: Int) = (px(dp.toFloat()) + .5f).toInt()

    fun shape(fill: Int, radius: Int, border: Int = 0, width: Int = 1) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = px(radius.toFloat())
        if (border != 0) setStroke(dp(width), border)
    }

    fun ripple(fill: Int, radius: Int, border: Int = 0, width: Int = 1, ink: Int = accent) =
        ripple(shape(fill, radius, border, width), radius, ink)

    fun ripple(surface: GradientDrawable, radius: Int, ink: Int = accent) = RippleDrawable(
        ColorStateList.valueOf((ink and 0x00FFFFFF) or 0x25000000), surface, shape(Color.WHITE, radius),
    )

    fun text(label: String, size: Int, color: Int = primary, bold: Boolean = false) = TextView(context).apply {
        text = label
        textSize = size.toFloat()
        setTextColor(color)
        includeFontPadding = false
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }

    fun pill(label: String, fill: Int, ink: Int, size: Int = 12, side: Int = 10) =
        text(label, size, ink, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(side), dp(5), dp(side), dp(5))
            background = shape(fill, 16)
        }

    fun button(
        label: String, fill: Int = inner, ink: Int = primary, outline: Int = 0,
        size: Int = 13, side: Int = 6, click: () -> Unit,
    ) = Button(context).apply {
        text = label
        textSize = size.toFloat()
        isAllCaps = false
        includeFontPadding = false
        letterSpacing = 0f
        gravity = Gravity.CENTER
        setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(muted, ink),
        ))
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(48)
        minimumHeight = dp(48)
        stateListAnimator = null
        backgroundTintList = null
        background = ripple(fill, 16, outline, ink = ink)
        setPadding(dp(side), dp(8), dp(side), dp(8))
        setOnClickListener { click() }
    }
}

internal fun Activity.setHyperContent(content: View, ui: UiStyle) {
    // Target 35 is edge-to-edge by default on Android 15; opt in on Android 14 too.
    if (Build.VERSION.SDK_INT < 35) {
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
    }
    content.setBackgroundColor(ui.canvas)
    content.setOnApplyWindowInsetsListener { view, insets ->
        val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
        insets
    }
    setContentView(content)
    content.requestApplyInsets()
    window.decorView.post {
        runCatching {
            val lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (ui.dark) 0 else lightBars, lightBars)
        }
    }
}

internal data class AppVersion(val name: String, val code: Long?)

internal fun Context.appVersion(): AppVersion {
    @Suppress("DEPRECATION")
    val info = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
    return AppVersion(info?.versionName?.takeIf { it.isNotBlank() } ?: "1.3", info?.longVersionCode)
}

internal enum class NavIcon { BACK, INFO }

internal class NavIconButton(
    private val ui: UiStyle,
    private val icon: NavIcon,
    label: String,
    click: () -> Unit,
) : View(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (icon == NavIcon.BACK) ui.primary else ui.secondary
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val arrow = Path().apply {
        moveTo(11f, 6f)
        lineTo(5f, 12f)
        lineTo(11f, 18f)
        moveTo(5f, 12f)
        lineTo(19f, 12f)
    }

    init {
        background = ui.ripple(ui.inner, 24, ink = paint.color)
        contentDescription = label
        isFocusable = true
        setOnClickListener { click() }
    }

    override fun getAccessibilityClassName() = Button::class.java.name

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = ui.px(if (icon == NavIcon.BACK) 24f else 20f) / 24f
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(if (icon == NavIcon.BACK && layoutDirection == LAYOUT_DIRECTION_RTL) -scale else scale, scale)
        canvas.translate(-12f, -12f)
        when (icon) {
            NavIcon.BACK -> {
                paint.style = Paint.Style.STROKE
                canvas.drawPath(arrow, paint)
            }
            NavIcon.INFO -> {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(12f, 6.5f, 1.4f, paint)
                paint.strokeWidth = 2.2f
                canvas.drawLine(12f, 11f, 12f, 17.5f, paint)
            }
        }
        canvas.restore()
    }
}

internal fun UiStyle.disclosureRow(
    title: String,
    subtitle: String,
    standalone: Boolean = false,
    click: () -> Unit,
) = object : LinearLayout(context) {
    override fun getAccessibilityClassName() = Button::class.java.name
}.apply {
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = dp(48)
    background = if (standalone) ripple(card, 22, stroke) else ripple(Color.TRANSPARENT, 0)
    setPadding(dp(16), dp(13), dp(16), dp(13))
    val labels = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(text(title, 15, bold = true))
        addView(text(subtitle, 13, secondary), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }
    addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
    addView(text("›", 22, muted).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) scaleX = -1f
    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
    contentDescription = "$title，$subtitle"
    isFocusable = true
    setOnClickListener { click() }
}

internal class HyperSwitch(
    private val ui: UiStyle,
    initial: Boolean,
    label: String,
    onChange: (Boolean) -> Unit,
) : View(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val colors = ArgbEvaluator()
    private var checked = initial
    private var fraction = if (checked) 1f else 0f
    private var animation: ValueAnimator? = null

    init {
        minimumWidth = ui.dp(56)
        minimumHeight = ui.dp(48)
        contentDescription = label
        background = ui.ripple(Color.TRANSPARENT, 20)
        isFocusable = true
        setOnClickListener {
            setChecked(!checked)
            onChange(checked)
        }
    }

    fun setChecked(value: Boolean) {
        if (checked == value) return
        checked = value
        animation?.cancel()
        animation = ValueAnimator.ofFloat(fraction, if (checked) 1f else 0f).apply {
            duration = 180L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                fraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(minimumWidth, widthMeasureSpec), resolveSize(minimumHeight, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val halfWidth = ui.px(24f)
        val halfHeight = ui.px(14f)
        val left = width * .5f - halfWidth
        val cy = height * .5f
        paint.color = colors.evaluate(fraction, ui.switchOff, ui.accent) as Int
        canvas.drawRoundRect(left, cy - halfHeight, left + 2 * halfWidth, cy + halfHeight, halfHeight, halfHeight, paint)
        val travel = ui.px(20f)
        val cx = left + halfHeight + travel * (if (layoutDirection == LAYOUT_DIRECTION_RTL) 1f - fraction else fraction)
        paint.color = Color.WHITE
        paint.setShadowLayer(ui.px(2f), 0f, ui.px(1f), 0x400D1936)
        canvas.drawCircle(cx, cy, ui.px(10.5f), paint)
        paint.clearShadowLayer()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.Switch::class.java.name
        info.isCheckable = true
        info.isChecked = checked
    }

    override fun onDetachedFromWindow() {
        animation?.cancel()
        animation = null
        fraction = if (checked) 1f else 0f
        super.onDetachedFromWindow()
    }
}

internal class SegmentedControl(
    private val ui: UiStyle,
    labels: List<String>,
    selected: Int,
    private val onSelect: (Int) -> Unit,
) : LinearLayout(ui.context) {
    private var selection = selected
    private val segments = labels.mapIndexed { index, label ->
        val display = label.replace(" · ", "\n")
        object : Button(ui.context) {
            override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(info)
                info.isCheckable = true
                info.isChecked = index == selection
            }
        }.apply {
            text = display
            contentDescription = label
            isAllCaps = false
            letterSpacing = 0f
            textSize = 11f
            includeFontPadding = false
            minWidth = 0
            minimumWidth = 0
            minHeight = ui.dp(48)
            minimumHeight = ui.dp(48)
            gravity = Gravity.CENTER
            stateListAnimator = null
            backgroundTintList = null
            setOnClickListener {
                if (index != selection) {
                    selection = index
                    render()
                    onSelect(index)
                }
            }
        }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ui.shape(ui.inner, 14)
        val inset = ui.dp(3)
        setPadding(inset, inset, inset, inset)
        segments.forEachIndexed { index, item ->
            addView(item, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                if (index > 0) marginStart = ui.dp(2)
            })
        }
        render()
    }

    private fun render() {
        segments.forEachIndexed { index, segment ->
            val active = index == selection
            segment.background = ui.ripple(
                if (!active) Color.TRANSPARENT else if (ui.dark) ui.accentSoft else ui.card,
                11, if (active && !ui.dark) ui.stroke else 0,
            )
            segment.setPadding(ui.dp(2), ui.dp(6), ui.dp(2), ui.dp(6))
            segment.elevation = if (active && !ui.dark) ui.px(1f) else 0f
            segment.setTextColor(if (active) ui.accentText else ui.secondary)
            segment.setTypeface(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
            segment.isSelected = active
        }
    }
}

internal fun UiStyle.radiusSeekBar(value: Int) = SeekBar(context).apply {
    val track = shape(inner, 4)
    val fill = ClipDrawable(shape(accent, 4), Gravity.START, ClipDrawable.HORIZONTAL)
    progressTintList = null
    progressBackgroundTintList = null
    secondaryProgressTintList = null
    progressDrawable = LayerDrawable(arrayOf(track, fill)).apply {
        setId(0, android.R.id.background)
        setId(1, android.R.id.progress)
        for (i in 0..1) {
            setLayerHeight(i, dp(8))
            setLayerGravity(i, Gravity.FILL_HORIZONTAL or Gravity.CENTER_VERTICAL)
        }
    }
    splitTrack = false
    background = ripple(Color.TRANSPARENT, 14)
    thumbTintList = null
    thumb = shape(Color.WHITE, 16, accent, 2).apply { setSize(dp(22), dp(22)) }
    thumbOffset = dp(11)
    setPadding(dp(12), 0, dp(12), 0)
    min = 10
    max = 100
    progress = value
    contentDescription = "最大模糊半径"
}

internal fun TextView.setStatusDot(ui: UiStyle, color: Int, size: Int = 6, gap: Int = 5) {
    val dot = ui.shape(color, size).apply { setBounds(0, 0, ui.dp(size), ui.dp(size)) }
    compoundDrawablePadding = ui.dp(gap)
    setCompoundDrawablesRelative(dot, null, null, null)
}

internal class PagePreviewCard(
    private val ui: UiStyle,
    index: Int,
    onClick: () -> Unit,
) : LinearLayout(ui.context) {
    private val title = "第 ${index + 1} 页"
    private val live = ui.text("当前", 9, ui.okText, true).apply { setStatusDot(ui, ui.ok, 4, 2) }
    private val preview = WallpaperPreview(ui)
    private val surface = ui.shape(ui.card, 15, ui.stroke)
    private val state = ui.pill("", ui.clearSoft, ui.clearText, size = 11, side = 9)
    private var lastState: Pair<Boolean, Boolean>? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        background = ui.ripple(surface, 15)
        setPadding(ui.dp(7), ui.dp(9), ui.dp(7), ui.dp(8))
        isFocusable = true
        setOnClickListener { onClick() }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.text(title, 11, bold = true), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(live)
        }
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(preview, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(62)).apply { topMargin = ui.dp(7) })
        addView(state, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(7) })
        listOf(header, preview, state).forEach { it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
    }

    fun bind(blurred: Boolean, current: Boolean) {
        val next = blurred to current
        if (next == lastState) return
        if (lastState?.first != blurred) {
            surface.setStroke(ui.dp(if (blurred) 2 else 1), if (blurred) ui.accent else ui.stroke)
            preview.blurred = blurred
            state.text = if (blurred) "模糊" else "清晰"
            state.setTextColor(if (blurred) ui.accentText else ui.clearText)
            state.background = ui.shape(if (blurred) ui.accentSoft else ui.clearSoft, 12)
        }
        lastState = next
        live.visibility = if (current) VISIBLE else GONE
        contentDescription = "$title，${state.text}" + if (current) "，当前页" else ""
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }
}

/** Small illustrations share a normalized coordinate system; nothing is blurred at runtime. */
private class WallpaperPreview(ui: UiStyle) : View(ui.context) {
    var blurred = false
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val frame = RectF(0f, 0f, 100f, 76f)
    private val corners = Path().apply { addRoundRect(frame, 12f, 12f, Path.Direction.CW) }
    private val sky = gradient(0xff3489f8.toInt(), 0xffb4e9ff.toInt())
    private val haze = gradient(0xff667cf0.toInt(), 0xff9cbfff.toInt())
    private val snow = gradient(Color.WHITE, 0xffa2d9ff.toInt())
    private val blobs = listOf(
        glow(18f, 20f, 46f, 0xe8c5edff.toInt()), glow(85f, 3f, 52f, 0xebd5b6ff.toInt()),
        glow(71f, 72f, 50f, 0xda675be6.toInt()), glow(9f, 74f, 53f, 0xde8be9fb.toInt()),
    )
    private val farPeaks = polygon(0f, 55f, 26f, 30f, 43f, 47f, 67f, 20f, 100f, 51f, 100f, 76f, 0f, 76f)
    private val snowPeaks = polygon(0f, 58f, 28f, 37f, 44f, 51f, 67f, 26f, 100f, 57f, 100f, 76f, 0f, 76f)
    private val foreground = polygon(0f, 67f, 21f, 55f, 40f, 63f, 65f, 53f, 100f, 66f, 100f, 76f, 0f, 76f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        canvas.scale(width / frame.width(), height / frame.height())
        canvas.clipPath(corners)
        paint.color = Color.WHITE
        paint.shader = if (blurred) haze else sky
        canvas.drawRect(frame, paint)
        paint.shader = null
        if (blurred) drawHaze(canvas) else drawClear(canvas)
        canvas.restore()
    }

    private fun drawClear(canvas: Canvas) {
        paint.color = 0xdbfff8e5.toInt()
        canvas.drawCircle(26f, 21f, 6.5f, paint)
        paint.color = 0x7de5f8ff
        canvas.drawPath(farPeaks, paint)
        paint.color = Color.WHITE
        paint.shader = snow
        canvas.drawPath(snowPeaks, paint)
        paint.shader = null
        paint.color = 0xb772b9f3.toInt()
        canvas.drawPath(foreground, paint)
        paint.color = 0xa2ffffff.toInt()
        canvas.drawRoundRect(13f, 65f, 34f, 66.5f, 1f, 1f, paint)
        canvas.drawRoundRect(40f, 69f, 62f, 70.5f, 1f, 1f, paint)
    }

    private fun drawHaze(canvas: Canvas) {
        for (blob in blobs) {
            paint.shader = blob
            canvas.drawRect(frame, paint)
        }
        paint.shader = null
        paint.color = 0x35ffffff
        canvas.drawRoundRect(21f, 18f, 79f, 57f, 9f, 9f, paint)
        paint.color = 0x55ffffff
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        canvas.drawRoundRect(21f, 18f, 79f, 57f, 9f, 9f, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0x65ffffff
        canvas.drawRoundRect(31f, 32f, 69f, 35.5f, 2f, 2f, paint)
        paint.color = 0x40ffffff
        canvas.drawRoundRect(31f, 42f, 57f, 45f, 2f, 2f, paint)
    }

    private fun gradient(top: Int, bottom: Int) = LinearGradient(0f, 0f, 100f, 76f, top, bottom, Shader.TileMode.CLAMP)

    private fun glow(x: Float, y: Float, radius: Float, color: Int) = RadialGradient(
        x, y, radius, intArrayOf(color, color and 0x77FFFFFF, color and 0x00FFFFFF),
        floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP,
    )

    private fun polygon(vararg points: Float) = Path().apply {
        moveTo(points[0], points[1])
        for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
        close()
    }
}
