// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.calc

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import org.kodein.di.DI
import org.kodein.di.instance

/**
 * 数字键盘「计算」键弹出的算式面板：显示算式与结果，点「上屏」才把
 * "expr=结果" 写进输入框（替换光标前的算式区间）。
 */
class CalcWindow(
    di: DI,
    private val expr: String,
    private val start: Int,
    private val end: Int,
) : BoardWindow.BarBoardWindow(di) {
    private val service: TrimeInputMethodService by instance()
    private val windowManager: BoardWindowManager by instance()
    private val scope: ThemeScope by instance()

    private val result: Double? = Calc.eval(expr)
    private val formatted: String? = result?.let { Calc.format(it) }
    private val fullText: String = if (formatted != null) "$expr=$formatted" else ""
    private val bareText: String = formatted ?: ""

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    override fun onAttached() {}

    override fun onDetached() {}

    override fun onCreateView(): View {
        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundColor(scope.colors.keyboardBackColor)
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setPadding(dp(24), dp(24), dp(24), dp(24))
            }

        val exprView =
            TextView(context).apply {
                text = expr
                setTextColor(scope.colors.keyTextColor)
                textSize = 22f
                gravity = Gravity.CENTER
                maxLines = 3
                setPadding(0, dp(8), 0, dp(8))
            }

        val resultView =
            TextView(context).apply {
                if (formatted != null) {
                    text = "= $formatted"
                    setTextColor(0xFF98A2B3.toInt())
                } else {
                    text = "无法计算"
                    setTextColor(0xFFEF4444.toInt())
                }
                textSize = 34f
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(20))
            }

        val hintView =
            TextView(context).apply {
                if (formatted != null) {
                    text = "点下面任一个上屏"
                    setTextColor(0xFF98A2B3.toInt())
                    textSize = 12f
                }
                gravity = Gravity.CENTER
            }

        val btnRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }

        val cancelBtn =
            Button(context).apply {
                text = "取消"
                setTextColor(0xFF98A2B3.toInt())
                textSize = 16f
                background = null
                setOnClickListener { cancelAndClose() }
            }

        val fullBtn =
            Button(context).apply {
                text = if (fullText.isNotEmpty()) fullText else "上屏"
                setTextColor(Color.WHITE)
                textSize = 14f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(12), 0, dp(12), 0)
                setBackgroundColor(0xFF1D9BF0.toInt())
                isEnabled = formatted != null
                alpha = if (formatted != null) 1f else 0.4f
                setOnClickListener { commitAndClose(fullText) }
            }

        val bareBtn =
            Button(context).apply {
                text = if (bareText.isNotEmpty()) bareText else "上屏"
                setTextColor(Color.WHITE)
                textSize = 14f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(12), 0, dp(12), 0)
                setBackgroundColor(0xFF1D9BF0.toInt())
                isEnabled = formatted != null
                alpha = if (formatted != null) 1f else 0.4f
                setOnClickListener { commitAndClose(bareText) }
            }

        btnRow.addView(fullBtn, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(8) })
        btnRow.addView(bareBtn, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(8) })
        btnRow.addView(cancelBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)))

        root.addView(exprView)
        root.addView(resultView)
        root.addView(hintView)
        root.addView(btnRow)
        return root
    }

    private fun cancelAndClose() {
        windowManager.attachWindow(KeyboardWindow)
    }

    private fun commitAndClose(text: String) {
        val ic = service.currentInputConnection ?: run {
            windowManager.attachWindow(KeyboardWindow)
            return
        }
        // 首选：精确选中算式区间后替换
        val selected = runCatching { ic.setSelection(start, end) }.getOrElse { false }
        if (selected == true && runCatching { ic.getSelectedText(0)?.toString() == expr }.getOrNull() == true) {
            ic.commitText(text, 1)
        } else {
            // 退化：从光标前删掉 end-start 个字符再上屏
            val len = (end - start).coerceAtLeast(0)
            ic.deleteSurroundingText(len, 0)
            ic.commitText(text, 1)
        }
        windowManager.attachWindow(KeyboardWindow)
    }
}
