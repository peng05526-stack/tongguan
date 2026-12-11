// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.bar.ui

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.R
import com.osfans.trime.data.theme.ThemeScope
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

/**
 * 预测条：显示「下一个词」的候选，点一下直接上屏。
 * 数据来自 [com.osfans.trime.voice.PredictionStore]，越用越准。
 *
 * 右侧常驻一个「收起键盘」按钮（[onHideKeyboard]），点一下收起输入法。
 */
class PredictionUi(
    override val ctx: Context,
    private val scope: ThemeScope,
    private val onPick: (String) -> Unit,
    private val onHideKeyboard: () -> Unit,
) : Ui {
    override val root: LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }

    /** 预测词容器：占剩余宽度，横向排列，超宽可省略 */
    private val wordsContainer: LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

    /** 右侧「收起键盘」按钮，复用主题 ToolButton，跟随主题 scope 着色 */
    private val hideButton: ToolButton =
        ToolButton(ctx, R.drawable.ic_baseline_arrow_drop_down_24, scope).apply {
            setOnClickListener { onHideKeyboard() }
        }

    /** 彤管：预建 3 个词条 chip 并复用，避免每次上屏都 removeAllViews + new TextView */
    private val chips: MutableList<TextView> = ArrayList(3)

    init {
        val wordsLp =
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            )
        root.addView(wordsContainer, wordsLp)

        // 彤管：预建 3 个词条并复用，避免每次上屏都 removeAllViews + new TextView
        repeat(3) {
            val chip =
                TextView(ctx).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    setPadding(dp(12), dp(4), dp(12), dp(4))
                    isClickable = true
                    isFocusable = false
                    visibility = android.view.View.GONE
                }
            val lp =
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(4) }
            wordsContainer.addView(chip, lp)
            chips.add(chip)
        }

        // 退化路径：若 ToolButton 因主题依赖无法在此使用，请把 hideButton 改为下方 TextView 实现
        // val hideButton = TextView(ctx).apply {
        //     text = "⌄"
        //     setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        //     setTextColor(scope.colors.candidateTextColor)
        //     setPadding(0, 0, dp(8), 0)
        //     isClickable = true
        //     isFocusable = false
        //     setOnClickListener { onHideKeyboard() }
        // }
        val hideLp =
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
            }
        root.addView(hideButton, hideLp)
    }

    private fun dp(v: Int): Int = ctx.dp(v)

    fun render(words: List<String>) {
        val color = scope.colors.candidateTextColor
        for (i in chips.indices) {
            val chip = chips[i]
            if (i < words.size) {
                val w = words[i]
                chip.text = w
                chip.setTextColor(color)
                chip.setOnClickListener { onPick(w) }
                chip.visibility = android.view.View.VISIBLE
            } else {
                chip.setOnClickListener(null)
                chip.visibility = android.view.View.GONE
            }
        }
        root.setBackgroundColor(Color.TRANSPARENT)
    }
}
