/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.viewpager2.widget.ViewPager2
import com.osfans.trime.data.theme.ThemeScope

@SuppressLint("ViewConstructor")
class ClipboardLayout(context: Context, scope: ThemeScope) : ConstraintLayout(context) {

    val viewPager = ViewPager2(context).apply { id = View.generateViewId() }

    val titleUi = ClipboardTitleUi(context, scope)

    /**
     * 彤管：剪贴板搜索框。
     *
     * 芃羽 2026-12-10：「剪贴板在手机本地就行，保持剪贴板无上限，且可以搜索就行」。
     * 库里不再按条数删旧内容，所以旧东西靠这里搜。
     *
     * 用原生 ConstraintLayout 参数写约束（splitties 的 DSL 里没有 topOfParent 之类）。
     */
    val searchBox =
        EditText(context).apply {
            id = View.generateViewId()
            hint = "搜索剪贴板"
            textSize = 13f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setTextColor(Color.BLACK)
            setHintTextColor(0xFF9E9E9E.toInt())
            setBackgroundColor(0xFFF0F0F0.toInt())
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    init {
        addView(
            searchBox,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topToTop = LayoutParams.PARENT_ID
                startToStart = LayoutParams.PARENT_ID
                endToEnd = LayoutParams.PARENT_ID
            },
        )
        addView(
            viewPager,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply {
                topToBottom = searchBox.id
                startToStart = LayoutParams.PARENT_ID
                endToEnd = LayoutParams.PARENT_ID
                bottomToBottom = LayoutParams.PARENT_ID
            },
        )
    }
}
