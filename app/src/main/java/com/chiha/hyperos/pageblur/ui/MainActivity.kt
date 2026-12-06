package com.chiha.hyperos.pageblur.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.chiha.hyperos.pageblur.ACK
import com.chiha.hyperos.pageblur.ACTION_PING
import com.chiha.hyperos.pageblur.ACTION_SETTINGS_CHANGED
import com.chiha.hyperos.pageblur.Config
import com.chiha.hyperos.pageblur.Curve
import com.chiha.hyperos.pageblur.EFFECT
import com.chiha.hyperos.pageblur.MAX_CONFIGURED_PAGES
import com.chiha.hyperos.pageblur.PREFS
import com.chiha.hyperos.pageblur.SPAN
import com.chiha.hyperos.pageblur.TAG
import com.chiha.hyperos.pageblur.WALLPAPER
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.round

class MainActivity : Activity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var ui: UiStyle
    private lateinit var root: LinearLayout
    private lateinit var hookBadge: Button
    private lateinit var engineStatus: TextView
    private lateinit var pageMetric: Metric
    private lateinit var radiusMetric: Metric
    private lateinit var spanMetric: Metric
    private lateinit var commandStatus: TextView
    private lateinit var pageCount: TextView
    private lateinit var stepCount: TextView
    private lateinit var removePage: Button
    private lateinit var addPage: Button
    private lateinit var syncPages: Button
    private val pageRows = mutableListOf<LinearLayout>()
    private val pageTiles = mutableListOf<PagePreviewCard>()
    private var detectedPages = 0
    private var currentPage: Int? = null
    private var awaitingManualPing = false
    private var systemEffect = -1

    private val main = Handler(Looper.getMainLooper())
    private var cfg = Config()
    private var runId = 0L
    private var resumed = false
    private var hasChanges = false
    private var shared = false
    private val random = SecureRandom()
    private val delivery = Runnable {
        if (hasChanges) { hasChanges = false; send(ACTION_SETTINGS_CHANGED) }
    }
    private val poll = object : Runnable {
        override fun run() {
            if (!resumed) return
            refreshSystemStatus()
            if (!hasChanges) send(ACTION_PING)
            main.postDelayed(this, 2500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val exported = runCatching { getSharedPreferences(PREFS, Context.MODE_WORLD_READABLE) }.getOrNull()
        shared = exported != null
        prefs = exported ?: getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        cfg = Config.from(prefs)
        cfg.write(prefs)

        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        ui = UiStyle(this, night)
        // Target 35 is edge-to-edge by default on Android 15; opt in on Android 14 too.
        if (Build.VERSION.SDK_INT < 35) {
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(false)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(ui.canvas)
        }
        root = column().apply { setPadding(dp(16), dp(18), dp(16), dp(26)) }
        scroll.addView(root)
        scroll.setOnApplyWindowInsetsListener { view, insets ->
            val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(scroll)
        scroll.requestApplyInsets()
        window.decorView.post {
            runCatching {
                val lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(if (night) 0 else lightBars, lightBars)
            }
        }

        buildHeader()
        buildLiveCard()
        buildPagesCard()
        buildVisualCard()
        buildMaintenanceCard()
        root.stack(ui.text("仅需在 LSPosed 中勾选「小米壁纸」· 无需常驻后台", 11, ui.secondary).apply {
            gravity = Gravity.CENTER
        }, 20)
        setHookStatus(HookState.CHECKING, "正在检测小米壁纸…")
        renderPageSettings()
        refreshSystemStatus()
    }

    private fun buildHeader() {
        val titles = column().apply {
            stack(ui.text("桌面分页模糊", 26, bold = true).heading())
            stack(ui.text("HyperOS Page Blur · v1.3", 13, ui.muted), 5)
        }
        hookBadge = ui.button("检测中", size = 12, side = 10) { send(ACTION_PING, true) }
        root.stack(split(titles, hookBadge).apply { setPadding(dp(3), 0, dp(3), dp(4)) })
    }

    private fun buildLiveCard() = card {
        stack(setting("启用分页渐变模糊", "开启后按下方逐页配置实时渲染", cfg.enabled, titleSize = 17) {
            change(cfg.copy(enabled = it))
        })
        divider(12)
        pageMetric = metric("桌面页码", "—", "page —")
        radiusMetric = metric("模糊半径", "—", "实时值")
        spanMetric = metric("滑动信号", "—", "span —")
        stack(equalRow(pageMetric.view, radiusMetric.view, spanMetric.view), 12)
        engineStatus = note("").apply { setLineSpacing(dp(3).toFloat(), 1f) }
        stack(engineStatus, 11)
    }

    private fun buildPagesCard() = card {
        pageCount = ui.pill("", ui.accentSoft, ui.accentText)
        stack(split(sectionTitle("逐页模糊配置"), pageCount))
        stack(note("点按下方页卡切换清晰或模糊"), 5)
        for (start in 0 until MAX_CONFIGURED_PAGES step 3) {
            val tiles = (start until start + 3).map { index ->
                PagePreviewCard(ui, index) { change(cfg.withPageBlurred(index, !cfg.isPageBlurred(index))) }
                    .also(pageTiles::add)
            }
            stack(equalRow(*tiles.toTypedArray()).also(pageRows::add), if (start == 0) 13 else 8)
        }

        removePage = ui.button("−", side = 0, size = 21) { change(cfg.withPageCount(cfg.configuredPages - 1)) }
            .apply { contentDescription = "减少一页" }
        addPage = ui.button("+", side = 0, size = 21) { change(cfg.withPageCount(cfg.configuredPages + 1)) }
            .apply { contentDescription = "增加一页" }
        stepCount = ui.text("", 13, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(3), 0, dp(3), 0)
        }
        val stepper = LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = ui.shape(ui.inner, 16)
            addView(removePage, lp(dp(48)))
            addView(stepCount, lp())
            addView(addPage, lp(dp(48)))
        }
        syncPages = ui.button("", ui.accentSoft, ui.accentText, size = 12, side = 8) {
            if (detectedPages in 1..MAX_CONFIGURED_PAGES) change(cfg.withPageCount(detectedPages))
        }
        stack(LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(stepper, lp())
            addView(View(context), lp(0, 1, 1f))
            addView(syncPages, lp().apply { marginStart = dp(6) })
        }, 12)
        stack(equalRow(
            ui.button("仅首页清晰") { change(cfg.copy(pageBlurStates = "0" + "1".repeat(cfg.configuredPages - 1))) },
            ui.button("全部模糊") { change(cfg.copy(pageBlurStates = "1".repeat(cfg.configuredPages))) },
            ui.button("全部清晰") { change(cfg.copy(pageBlurStates = "0".repeat(cfg.configuredPages))) },
        ), 8)
        divider(12)
        stack(setting("超出页数默认模糊", "实际桌面页数多于上方配置时应用模糊", cfg.blurBeyond) {
            change(cfg.copy(blurBeyond = it))
        }, 9)
    }

    private fun buildVisualCard() = card {
        stack(sectionTitle("视觉与过渡参数"))
        val value = ui.pill(cfg.maxRadius.toString(), ui.accentSoft, ui.accentText, size = 13)
        stack(split(ui.text("最大模糊半径", 15, bold = true), value), 15)
        stack(ui.radiusSeekBar(cfg.maxRadius).apply {
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seek: SeekBar) = Unit
                override fun onStopTrackingTouch(seek: SeekBar) = Unit
                override fun onProgressChanged(seek: SeekBar, p: Int, fromUser: Boolean) {
                    value.text = p.toString()
                    if (fromUser) change(cfg.copy(maxRadius = p))
                }
            })
        }, height = dp(48))
        stack(split(note("轻柔 10"), note("浓郁 100")))
        divider(14)
        stack(ui.text("滑动过渡曲线", 15, bold = true), 13)
        stack(SegmentedControl(ui, Curve.entries.map { it.label }, cfg.curve.ordinal) {
            change(cfg.copy(curve = Curve.entries[it]))
        }, 9)
        divider(14)
        stack(setting("锁定壁纸防横移", "滑屏时锁定壁纸裁切，避免背景左右偏移", cfg.lockPan) {
            change(cfg.copy(lockPan = it))
        }, 9)
        divider(9)
        stack(setting("模糊时柔和压暗", "随模糊强度平滑微暗壁纸，提升桌面图标可读性", cfg.smoothLight) {
            change(cfg.copy(smoothLight = it))
        }, 9)
        divider(9)
        stack(setting("输出调试日志", "在 logcat 中记录 $TAG 运行日志", cfg.debug) {
            change(cfg.copy(debug = it))
        }, 9)
    }

    private fun buildMaintenanceCard() = card {
        stack(split(sectionTitle("系统信号与维护"), ui.pill("需要 Root", ui.warnSoft, ui.warnText)))
        stack(equalRow(
            ui.button("开启滑动信号", ui.accent, ui.primaryButtonText) { rootCommand("settings --user current put secure $SPAN 1") },
            ui.button("关闭滑动信号", ui.inner, ui.primary) { rootCommand("settings --user current put secure $SPAN 0") },
        ), 13)
        stack(ui.button("重启小米壁纸生效", ui.accentSoft, ui.accentText, ui.stroke) { confirmRestart() }, 10)
        commandStatus = note("仅在点击上方按钮时按需申请 su 权限").apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        stack(commandStatus, 10)
    }

    private fun confirmRestart() {
        val theme = if (ui.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert
        AlertDialog.Builder(this, theme).setTitle("重启小米壁纸进程？")
            .setMessage("这会暂时停止当前壁纸服务。若系统未自动重新绑定，请回桌面或重新应用壁纸。")
            .setNegativeButton("取消", null)
            .setPositiveButton("重启") { _, _ -> rootCommand("am force-stop $WALLPAPER") }
            .show().apply {
                getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ui.accentText)
                getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(ui.accentText)
            }
    }

    override fun onResume() { super.onResume(); resumed = true; main.post(poll) }
    override fun onPause() { resumed = false; main.removeCallbacks(poll); super.onPause() }
    override fun onDestroy() { main.removeCallbacksAndMessages(null); super.onDestroy() }

    private fun change(next: Config) {
        if (next == cfg) return
        val pagesChanged = cfg.pageBlurStates != next.pageBlurStates
        cfg = next
        if (pagesChanged) renderPageSettings()
        next.write(prefs)
        if (!hasChanges) { hasChanges = true; main.postDelayed(delivery, 65L) }
    }

    private fun send(action: String, manual: Boolean = false) {
        val seq = ++runId
        val nonce = random.nextLong()
        if (manual) {
            awaitingManualPing = true
            setHookStatus(HookState.CHECKING, "正在等待小米壁纸回执…")
        }
        val intent = Intent(action).setPackage(WALLPAPER).apply {
            putExtra("nonce", nonce)
            if (action == ACTION_SETTINGS_CHANGED) putExtra("config", cfg.bundle())
        }
        val result = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (seq != runId || isDestroyed) return
                val data = getResultExtras(false)
                if (resultCode != ACK || data?.getLong("nonce") != nonce) {
                    disconnect("壁纸端未回执，请检查 LSPosed 是否已勾选「小米壁纸」。")
                    return
                }
                val page = data.getFloat("page", Float.NaN)
                val radius = data.getFloat("radius", Float.NaN)
                updatePageReport(data.getInt("detectedPages"), page, radius)
                refreshSystemStatus(data.getInt("systemEffect", -1).takeIf { it >= 0 })
                awaitingManualPing = false
                val engine = data.getString("engine", "未知引擎").substringAfter("DesktopEngine / ")
                val mode = when {
                    data.getBoolean("synthetic") && data.getBoolean("type3") -> "自动接管 Type 3"
                    data.getBoolean("type3") -> "系统原生 Type 3"
                    systemEffect > 0 -> "未绑定 Type 3（系统效果 $systemEffect）"
                    else -> "未绑定 Type 3"
                }
                val status = buildString {
                    append(engine).append(" · ").append(mode)
                    if (data.getBoolean("locked")) append(" · 设备已锁屏")
                    data.getString("error")?.let { append("\n最近异常：").append(it) }
                }
                setHookStatus(HookState.CONNECTED, status)
            }
        }
        try {
            val opts = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
            sendOrderedBroadcast(intent, null, opts, result, main, 0, null, null)
        } catch (e: Exception) {
            disconnect("无法发送检测信号：${e.message}")
        }
        main.postDelayed({
            if (seq == runId && !isDestroyed && awaitingManualPing) disconnect("壁纸端响应超时，请点按状态徽章重试。")
        }, 2250L)
    }

    private enum class HookState { CHECKING, CONNECTED, DISCONNECTED }

    private fun setHookStatus(state: HookState, message: String) {
        val (label, dot, fill, ink) = when (state) {
            HookState.CHECKING -> Badge("检测中", ui.warn, ui.inner, ui.secondary)
            HookState.CONNECTED -> Badge("运行中", ui.ok, ui.okSoft, ui.okText)
            HookState.DISCONNECTED -> Badge("未连接", ui.error, ui.errorSoft, ui.errorText)
        }
        if (hookBadge.text.toString() != label || hookBadge.contentDescription == null) {
            hookBadge.text = label
            hookBadge.setTextColor(ink)
            hookBadge.setStatusDot(ui, dot)
            hookBadge.background = ui.ripple(fill, 18, ink = ink)
            hookBadge.setPadding(dp(10), dp(8), dp(10), dp(8))
            hookBadge.contentDescription = "Hook $label，点按重新检测"
        }
        val details = if (shared) message else "$message\n无法共享偏好；壁纸冷启动可能先使用默认值。"
        if (engineStatus.text.toString() != details) engineStatus.text = details
    }

    private data class Badge(val label: String, val dot: Int, val fill: Int, val ink: Int)

    private fun disconnect(message: String) {
        awaitingManualPing = false
        updatePageReport(0, Float.NaN, Float.NaN)
        setHookStatus(HookState.DISCONNECTED, message)
    }

    private fun updatePageReport(pages: Int, page: Float, radius: Float) {
        val count = pages.coerceIn(0, 20)
        val index = page.takeIf { it.isFinite() }?.let { round(it).toInt() }
        pageMetric.bind(index?.let { "第 ${it + 1} 页" } ?: "—", "page ${format(page, 2)}")
        radiusMetric.bind(format(radius, 1), "实时值")
        if (count != detectedPages || index != currentPage) {
            detectedPages = count
            currentPage = index
            renderPageSettings()
        }
    }

    private fun renderPageSettings() {
        val count = cfg.configuredPages
        pageCount.text = "共 $count 页"
        stepCount.text = "$count 页"
        removePage.isEnabled = count > 1
        addPage.isEnabled = count < MAX_CONFIGURED_PAGES
        val canSync = detectedPages in 1..MAX_CONFIGURED_PAGES && detectedPages != count
        syncPages.isEnabled = canSync
        syncPages.visibility = if (canSync) View.VISIBLE else View.GONE
        if (canSync) syncPages.text = "同步为 $detectedPages 页"
        pageRows.forEachIndexed { row, view -> view.visibility = if (row * 3 < count) View.VISIBLE else View.GONE }
        pageTiles.forEachIndexed { index, tile ->
            tile.visibility = if (index < count) View.VISIBLE else View.INVISIBLE
            if (index < count) tile.bind(cfg.isPageBlurred(index), index == currentPage)
        }
    }

    private fun refreshSystemStatus(reportedEffect: Int? = null) {
        systemEffect = reportedEffect ?: runCatching { Settings.Secure.getInt(contentResolver, EFFECT, 0) }.getOrDefault(-1)
        val span = runCatching { Settings.Secure.getInt(contentResolver, SPAN, 0) }.getOrDefault(-1)
        when (span) {
            1 -> spanMetric.bind("已开启", "span 1", ui.okText)
            0 -> spanMetric.bind("未开启", "span 0", ui.warnText)
            else -> spanMetric.bind("未知", "span —", ui.warnText)
        }
    }

    private fun rootCommand(command: String) {
        commandStatus.setTextColor(ui.secondary)
        commandStatus.text = "等待 Root 授权…"
        thread(name = "PageBlurRoot") {
            val result = runCatching {
                val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
                val output = FutureTask { process.inputStream.bufferedReader().use { it.readText().take(500) }.trim() }
                thread(name = "PageBlurRootOutput", isDaemon = true) { output.run() }
                if (!process.waitFor(18, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    return@runCatching false to "Root 授权或命令超时。"
                }
                val message = output.get(1, TimeUnit.SECONDS)
                val exit = process.exitValue()
                if (exit == 0) true to "命令已执行。" else false to "失败（退出码 $exit）${if (message.isEmpty()) "" else "：$message"}"
            }.getOrElse { false to "无法执行：${it.message}" }
            main.post {
                if (!isDestroyed) {
                    commandStatus.setTextColor(if (result.first) ui.okText else ui.errorText)
                    commandStatus.text = result.second
                    refreshSystemStatus()
                    send(ACTION_PING)
                }
            }
        }
    }

    private class Metric(val view: LinearLayout, private val value: TextView, private val detail: TextView, private val ink: Int) {
        fun bind(label: String, detailLabel: String, color: Int = ink) {
            if (value.text.toString() != label) value.text = label
            if (value.currentTextColor != color) value.setTextColor(color)
            if (detail.text.toString() != detailLabel) detail.text = detailLabel
        }
    }

    private fun metric(label: String, initial: String, detail: String): Metric {
        val value = ui.text(initial, 16, bold = true)
        val sub = ui.text(detail, 10, ui.secondary)
        val tile = column().apply {
            background = ui.shape(ui.inner, 13)
            setPadding(dp(9), dp(10), dp(9), dp(10))
            stack(ui.text(label, 11, ui.secondary))
            stack(value, 6)
            stack(sub, 4)
        }
        return Metric(tile, value, sub, ui.primary)
    }

    private fun setting(title: String, summary: String, initial: Boolean, titleSize: Int = 15, change: (Boolean) -> Unit): View {
        val labels = column().apply {
            stack(ui.text(title, titleSize, bold = true))
            stack(note(summary), 4)
        }
        return split(labels, HyperSwitch(ui, initial, "$title，$summary", change)).apply {
            labels.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    }

    private fun dp(value: Int) = ui.dp(value)
    private fun note(label: String) = ui.text(label, 12, ui.secondary)
    private fun TextView.heading() = apply { isAccessibilityHeading = true }
    private fun sectionTitle(label: String) = ui.text(label, 19, bold = true).heading()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun format(value: Float, decimals: Int) = if (value.isFinite()) String.format(Locale.ROOT, "%.${decimals}f", value) else "—"
    private fun lp(width: Int = -2, height: Int = -2, weight: Float = 0f) = LinearLayout.LayoutParams(width, height, weight)

    private fun LinearLayout.stack(child: View, gap: Int = 0, height: Int = -2) {
        addView(child, lp(-1, height).apply { topMargin = dp(gap) })
    }

    private fun split(left: View, right: View) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(left, lp(0, -2, 1f))
        addView(right, lp().apply { marginStart = dp(8) })
    }

    private fun equalRow(vararg children: View) = LinearLayout(this).apply {
        children.forEachIndexed { i, child ->
            addView(child, lp(0, -1, 1f).apply { if (i > 0) marginStart = dp(8) })
        }
    }

    private fun LinearLayout.divider(gap: Int) {
        stack(View(context).apply { setBackgroundColor(ui.divider) }, gap, dp(1))
    }

    private fun card(content: LinearLayout.() -> Unit) {
        root.stack(column().apply {
            background = ui.shape(ui.card, 22, ui.stroke)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            content()
        }, 14)
    }
}
