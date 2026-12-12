/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 *
 * 「皮肤」页 —— 两档：
 *
 *   基础：几个现成配色，点一下整套换掉。
 *         走 ColorManager.setColorScheme()，立即生效、不用重新部署。
 *
 *   高阶（DIY）：每一项颜色单独调（按键底/按键字/键盘底/高亮/退格/空格/回车/候选区…）。
 *         调完写进共享主题文件里的 `yushu_custom` 方案，再 selectTheme() 重载，
 *         这样重启也不丢，而且随时能切回预设。
 *
 * 为什么 DIY 要写文件：Theme.presetColorSchemes 是不可变 Map，
 * 内存里改不了；只能落盘后让 ThemeManager 重新读。
 * 写的是 /sdcard/Android/data/<pkg>/files/shared/tongwenfeng.trime.yaml
 * （DataManager.sharedDataDir 下的那个副本，不是 APK 里的 assets）。
 */

package com.osfans.trime.ui.main

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.ThemeManager
import kotlinx.coroutines.launch
import java.io.File

class YushuSkinActivity : AppCompatActivity() {
    /** 高阶档可以单独调的颜色项：(主题 key, 显示名, 默认值) */
    private data class Item(
        val key: String,
        val label: String,
        val def: Long,
    )

    private val items =
        listOf(
            Item("key_back_color", "按键背景", 0xFF3A3A3C),
            Item("key_text_color", "按键文字", 0xFFFFFFFF),
            Item("keyboard_back_color", "键盘底色", 0xFF1C1C1E),
            Item("hilited_key_back_color", "按下时的按键背景", 0xFF505054),
            Item("hilited_key_text_color", "按下时的按键文字", 0xFFFFFFFF),
            Item("bbs", "退格键背景", 0xFF2C2C2E),
            Item("tbs", "退格键文字", 0xFFEDEDED),
            Item("bkg", "空格键背景", 0xFF3A3A3C),
            Item("tkg", "空格键文字", 0xFFFFFFFF),
            Item("benter", "回车键背景", 0xFF0A84FF),
            Item("tenter", "回车键文字", 0xFFFFFFFF),
            Item("bgn", "功能键背景", 0xFF2C2C2E),
            Item("tgn", "功能键文字", 0xFFEDEDED),
            Item("back_color", "候选区背景", 0xFF1C1C1E),
            Item("candidate_text_color", "候选文字", 0xFFEDEDED),
            Item("hilited_candidate_back_color", "选中候选背景", 0xFF48484A),
            Item("hilited_candidate_text_color", "选中候选文字", 0xFFFFFFFF),
            Item("text_color", "输入编码颜色", 0xFF0A84FF),
            Item("off_key_back_color", "关闭状态的键背景", 0xFF2C2C2E),
            Item("off_key_text_color", "关闭状态的键文字", 0xFF8E8E93),
        )

    /** 编辑中的颜色（还没保存） */
    private val draft = HashMap<String, Long>()
    private lateinit var preview: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "皮肤"

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = dp(16)
                setPadding(p, p, p, p)
            }

        root.addView(sectionTitle("基础：整套换"))
        root.addView(
            TextView(this).apply {
                text = "点一下立刻换，不用重新部署。"
                textSize = 12.5f
                setTextColor(0xFF888888.toInt())
            },
        )

        val theme = runCatching { ThemeManager.activeTheme }.getOrNull()
        val schemes = theme?.presetColorSchemes ?: emptyMap()
        val activeId = runCatching { ThemeManager.prefs.normalModeColor.getValue() }.getOrNull()
        val group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        for ((id, scheme) in schemes) {
            val name = scheme["name"] ?: id
            val author = scheme["author"]
            group.addView(
                RadioButton(this).apply {
                    text = if (author.isNullOrBlank()) name else "$name　·　$author"
                    textSize = 15.5f
                    isChecked = id == activeId
                    setPadding(0, dp(8), 0, dp(8))
                    setOnClickListener {
                        runCatching { ColorManager.setColorScheme(id) }
                            .onSuccess { toast("已换成「$name」") }
                            .onFailure { toast("切换失败：${it.message}") }
                    }
                },
            )
        }
        if (schemes.isEmpty()) {
            root.addView(hint("读不到配色方案，回上一页再进来试试。", 0xFFC62828.toInt()))
        } else {
            root.addView(group, lp(dp(6)))
        }

        root.addView(divider())
        root.addView(sectionTitle("高阶：逐项调色"))
        root.addView(
            TextView(this).apply {
                text = "每一项点一下选颜色。改完点下面的「保存并应用」，会存成「我的配色」，重启也不丢。"
                textSize = 12.5f
                setTextColor(0xFF888888.toInt())
            },
        )

        preview =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
            }
        root.addView(preview, lp(dp(10)))

        rowsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(rowsBox, lp(dp(4)))

        root.addView(
            Button(this).apply {
                text = "保存并应用"
                isAllCaps = false
                setOnClickListener { saveAndApply() }
            },
            lp(dp(14)),
        )
        root.addView(
            Button(this).apply {
                text = "从当前配色重新开始"
                isAllCaps = false
                setOnClickListener {
                    draft.clear()
                    rebuildRows()
                    toast("已重置，点各项重新调")
                }
            },
            lp(dp(8)),
        )

        setContentView(ScrollView(this).apply { addView(root) })
        rebuildRows()
    }

    // ---------------- 逐项调色行 ----------------

    private lateinit var rowsBox: LinearLayout

    private fun rebuildRows() {
        rowsBox.removeAllViews()
        for (it in items) rowsBox.addView(colorRow(it))
        refreshPreview()
    }

    private fun colorRow(item: Item): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(9), 0, dp(9))
            gravity = android.view.Gravity.CENTER_VERTICAL

            addView(
                TextView(this@YushuSkinActivity).apply {
                    text = item.label
                    textSize = 14.5f
                    setTextColor(0xFF333333.toInt())
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )

            val cur = draft[item.key] ?: item.def
            addView(
                TextView(this@YushuSkinActivity).apply {
                    text = "   "
                    setBackgroundColor(cur.toInt())
                    setOnClickListener { pickColor(item) }
                    minimumWidth = dp(54)
                    minimumHeight = dp(30)
                },
                LinearLayout.LayoutParams(dp(54), dp(30)).apply { rightMargin = dp(8) },
            )
            addView(
                TextView(this@YushuSkinActivity).apply {
                    text = String.format("#%06X", cur and 0xFFFFFF)
                    textSize = 12f
                    setTextColor(0xFF888888.toInt())
                    setOnClickListener { pickColor(item) }
                },
            )
        }

    /** 简易调色板：常用颜色格子 + 手填 #RRGGBB */
    private fun pickColor(item: Item) {
        val presets =
            longArrayOf(
                0xFF000000, 0xFF1C1C1E, 0xFF2C2C2E, 0xFF3A3A3C, 0xFF48484A, 0xFF505054,
                0xFF6B6B70, 0xFF8E8E93, 0xFFAEAEB2, 0xFFC7C7CC, 0xFFEDEDED, 0xFFFFFFFF,
                0xFF0A84FF, 0xFF409CFF, 0xFF30D158, 0xFFFF9F0A, 0xFFFF453A, 0xFFFF375F,
                0xFFBF5AF2, 0xFF5E5CE6, 0xFF64D2FF, 0xFFFFD60A, 0xFFC2185B, 0xFF7B1FA2,
                0xFFFFE4E1, 0xFFFFF3E0, 0xFFE8F5E9, 0xFFE3F2FD, 0xFFF3E5F5, 0xFFFAFAFA,
            )

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var row: LinearLayout? = null
        presets.forEachIndexed { i, c ->
            if (i % 6 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(row)
            }
            row?.addView(
                TextView(this).apply {
                    text = "   "
                    setBackgroundColor(c.toInt())
                    setOnClickListener {
                        draft[item.key] = c
                        rebuildRows()
                        currentDialog?.dismiss()
                    }
                },
                LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                },
            )
        }
        box.addView(grid)

        val hex =
            EditText(this).apply {
                hint = "也可以填 #RRGGBB"
                textSize = 15f
                setSingleLine()
                inputType = InputType.TYPE_CLASS_TEXT
                setPadding(0, dp(10), 0, dp(6))
            }
        box.addView(hex)

        currentDialog =
            AlertDialog.Builder(this)
                .setTitle(item.label)
                .setView(box)
                .setPositiveButton("确定") { _, _ ->
                    val s = hex.text.toString().trim().removePrefix("#")
                    val v = runCatching { s.toLong(16) }.getOrNull()
                    if (v != null && s.length == 6) {
                        draft[item.key] = 0xFF000000 or v
                        rebuildRows()
                    } else {
                        toast("颜色格式不对，要 #RRGGBB")
                    }
                }
                .setNegativeButton("取消", null)
                .show()
    }

    private var currentDialog: AlertDialog? = null

    private fun refreshPreview() {
        if (!::preview.isInitialized) return
        preview.removeAllViews()
        val bg = (draft["keyboard_back_color"] ?: 0xFF1C1C1E).toInt()
        val keyBg = (draft["key_back_color"] ?: 0xFF3A3A3C).toInt()
        val keyTx = (draft["key_text_color"] ?: 0xFFFFFFFF).toInt()
        val candBg = (draft["back_color"] ?: 0xFF1C1C1E).toInt()
        val candTx = (draft["candidate_text_color"] ?: 0xFFEDEDED).toInt()

        preview.setBackgroundColor(bg)

        // 候选条
        preview.addView(
            TextView(this).apply {
                text = "媎妹　姐妹　她们"
                textSize = 14f
                setTextColor(candTx)
                setBackgroundColor(candBg)
                setPadding(dp(8), dp(6), dp(8), dp(6))
            },
        )
        // 一排按键
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Q", "W", "E", "R").forEach { k ->
            row.addView(
                TextView(this).apply {
                    text = k
                    textSize = 16f
                    gravity = android.view.Gravity.CENTER
                    setTextColor(keyTx)
                    setBackgroundColor(keyBg)
                },
                LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    setMargins(dp(3), dp(6), dp(3), dp(3))
                },
            )
        }
        preview.addView(row)
    }

    // ---------------- 保存 ----------------

    private fun saveAndApply() {
        val themeId = runCatching { ThemeManager.prefs.selectedTheme.getValue() }.getOrNull()
        if (themeId.isNullOrBlank()) {
            toast("读不到当前主题")
            return
        }
        val f = File(com.osfans.trime.core.data.DataManager.sharedDataDir, "$themeId.trime.yaml")
        if (!f.isFile) {
            toast("找不到主题文件：${f.name}")
            return
        }

        // 以「彤管·暗夜」为底，叠加用户改过的项
        val base = HashMap<String, Long>()
        items.forEach { base[it.key] = draft[it.key] ?: it.def }
        // 补几个暗夜方案里必须有、但界面没列出来的
        base.putIfAbsent("dark_scheme", 0) // 占位，下面单独处理
        base.remove("dark_scheme")

        val block = StringBuilder()
        block.append("  yushu_custom:\n")
        block.append("    name: \"我的配色\"\n")
        block.append("    author: 我\n")
        block.append("    dark_scheme: yushu_custom\n")
        // 高亮态跟随主色，避免调完高亮还是旧的
        val merged = HashMap(base)
        merged["hilited_key_back_color"] = base["hilited_key_back_color"] ?: base["key_back_color"]!!
        merged["hilited_key_text_color"] = base["hilited_key_text_color"] ?: base["key_text_color"]!!
        merged["hilited_candidate_back_color"] =
            base["hilited_candidate_back_color"] ?: base["key_back_color"]!!
        merged["hilited_candidate_text_color"] =
            base["hilited_candidate_text_color"] ?: base["key_text_color"]!!
        merged.forEach { (k, v) ->
            block.append("    %s: 0x%08X\n".format(k, v))
        }
        // 让三行键盘也跟着主色走，不然只有部分按键变色
        val kb = base["key_back_color"]!!
        val kt = base["key_text_color"]!!
        for (i in 1..3) {
            block.append("    bh%d: 0x%08X\n".format(i, kb))
            block.append("    th%d: 0x%08X\n".format(i, kt))
        }
        block.append("    baoe: 0x%08X\n".format(kb))
        block.append("    taoe: 0x%08X\n".format(base["key_symbol_color"] ?: 0xFFAEAEB2))
        block.append("    text_back_color: 0x%08X\n".format(base["back_color"]!!))
        block.append("    preview_back_color: 0x%08X\n".format(kb))
        block.append("    preview_text_color: 0x%08X\n".format(kt))
        block.append("    label_color: 0x%08X\n".format(base["key_symbol_color"] ?: 0xFFAEAEB2))
        block.append("    key_symbol_color: 0x%08X\n".format(base["key_symbol_color"] ?: 0xFFAEAEB2))
        block.append("\n")

        val text = f.readText()
        val replaced =
            if (text.contains("  yushu_custom:")) {
                // 替换已有块：从 "  yushu_custom:" 到下一个顶层方案（两空格开头且非空行）
                val lines = text.split("\n").toMutableList()
                val start = lines.indexOfFirst { it.startsWith("  yushu_custom:") }
                if (start >= 0) {
                    var end = start + 1
                    while (end < lines.size) {
                        val l = lines[end]
                        if (l.startsWith("  ") && !l.startsWith("    ") && l.trim().isNotEmpty()) break
                        end++
                    }
                    val newLines = block.toString().trimEnd('\n').split("\n")
                    repeat(end - start) { lines.removeAt(start) }
                    lines.addAll(start, newLines)
                }
                lines.joinToString("\n")
            } else {
                // 插到 preset_color_schemes 下的第一个方案前面
                val marker = "preset_color_schemes:"
                val i = text.indexOf(marker)
                if (i < 0) {
                    toast("主题文件里找不到 preset_color_schemes")
                    return
                }
                val nl = text.indexOf("\n", i) + 1
                text.substring(0, nl) + block + text.substring(nl)
            }

        runCatching { f.writeText(replaced) }
            .onFailure {
                toast("写入失败：${it.message}")
                return
            }

        // 重新加载主题（selectTheme 会重新读文件并 apply）
        lifecycleScope.launch {
            val real =
                runCatching { ThemeManager.selectTheme(themeId) }
                    .getOrElse {
                        toast("重载失败：${it.message}")
                        return@launch
                    }
            runCatching { ColorManager.setColorScheme("yushu_custom") }
            toast("已保存并应用「我的配色」")
        }
    }

    // ---------------- 小工具 ----------------

    private fun sectionTitle(t: String) =
        TextView(this).apply {
            text = t
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFF222222.toInt())
            setPadding(0, dp(14), 0, dp(4))
        }

    private fun hint(t: String, color: Int) =
        TextView(this).apply {
            text = t
            textSize = 13f
            setTextColor(color)
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun divider() =
        android.view.View(this).apply {
            setBackgroundColor(0xFFE0E0E0.toInt())
            layoutParams =
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(1),
                ).apply { topMargin = dp(16) }
        }

    private fun lp(top: Int) =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = top }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
