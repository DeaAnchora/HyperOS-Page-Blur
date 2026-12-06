package com.chiha.hyperos.pageblur.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.Toast
import com.chiha.hyperos.pageblur.R
import com.chiha.hyperos.pageblur.WALLPAPER

private const val PROFILE_URL = "https://github.com/DeaAnchora"
private const val REPO_URL = "$PROFILE_URL/HyperOS-Page-Blur"

class AboutActivity : Activity() {
    private lateinit var ui: UiStyle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = UiStyle(this)
        val version = appVersion()
        val body = column().apply {
            setPadding(dp(16), dp(14), dp(16), dp(26))
            stack(hero(version.name))
            section("开源项目与作者", card {
                link("GitHub 用户名", "@DeaAnchora", PROFILE_URL, copyValue = "DeaAnchora")
                divider()
                link("GitHub 仓库", REPO_URL, REPO_URL)
                divider()
                link("版本发布（Releases）", "查看更新日志与最新安装包", "$REPO_URL/releases")
                divider()
                link("问题反馈（Issues）", "反馈 Bug 或提出功能建议", "$REPO_URL/issues")
            })
            section("模块信息", card {
                info("当前版本", "v${version.name} (${version.code ?: "—"})")
                divider()
                info("LSPosed 作用域", WALLPAPER)
                divider()
                info("适用系统", "Android 14+ / HyperOS")
                divider()
                info("开源协议", "MIT License")
            })
        }
        val page = column().apply {
            stack(topBar())
            addView(ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                addView(body, MATCH_PARENT, WRAP_CONTENT)
            }, LayoutParams(MATCH_PARENT, 0, 1f))
        }
        setHyperContent(page, ui)
    }

    private fun topBar() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(4))
        addView(NavIconButton(ui, NavIcon.BACK, "返回") { finish() }, LayoutParams(dp(40), dp(40)))
        addView(ui.text("关于", 20, bold = true).apply { isAccessibilityHeading = true },
            LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(12) })
    }

    private fun hero(versionName: String) = card {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(16), dp(24), dp(16), dp(22))
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_page_blur)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(dp(68), dp(68)))
        stack(ui.text(getString(R.string.app_name), 22, bold = true).apply {
            gravity = Gravity.CENTER
            isAccessibilityHeading = true
        }, 12)
        stack(ui.text("HyperOS Page Blur", 13, ui.secondary).apply { gravity = Gravity.CENTER }, 5)
        addView(ui.pill("v$versionName · MIT License", ui.accentSoft, ui.accentText, side = 12),
            LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(12) })
    }

    private fun LinearLayout.link(title: String, subtitle: String, url: String, copyValue: String = url) {
        stack(ui.disclosureRow(title, subtitle) { openLink(url) }.apply {
            setOnLongClickListener {
                copy(title, copyValue, "已复制到剪贴板")
                true
            }
        })
    }

    private fun LinearLayout.info(label: String, value: String) {
        stack(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(ui.text(label, 14, bold = true), LayoutParams(0, WRAP_CONTENT, 1f))
            addView(ui.text(value, 13, ui.secondary).apply {
                gravity = Gravity.END
                textDirection = View.TEXT_DIRECTION_LTR
            }, LayoutParams(0, WRAP_CONTENT, 1.5f).apply { marginStart = dp(12) })
        })
    }

    private fun openLink(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { copy("链接", url, "未找到浏览器，已复制链接") }
    }

    private fun copy(label: String, value: String, message: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int) = ui.dp(value)
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun card(content: LinearLayout.() -> Unit) = column().apply {
        background = ui.shape(ui.card, 22, ui.stroke)
        clipToOutline = true
        setPadding(dp(1), dp(1), dp(1), dp(1))
        content()
    }

    private fun LinearLayout.section(label: String, card: View) {
        stack(ui.text(label, 19, bold = true).apply {
            isAccessibilityHeading = true
            setPadding(dp(3), 0, dp(3), 0)
        }, 18)
        stack(card, 8)
    }

    private fun LinearLayout.stack(view: View, gap: Int = 0) {
        addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(gap) })
    }

    private fun LinearLayout.divider() {
        addView(View(context).apply { setBackgroundColor(ui.divider) }, LayoutParams(MATCH_PARENT, dp(1)).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
        })
    }
}
