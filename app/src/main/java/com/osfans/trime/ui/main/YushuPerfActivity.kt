/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 *
 * 「输入诊断」页：把每键各环节的耗时显示出来。
 *
 * 为什么要有它：查「App 内 WebView 输入卡」查了三轮全靠猜，
 * 每轮都以为自己找到了原因，装上去还是卡。现在改成看数字。
 */

package com.osfans.trime.ui.main

import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.util.PerfTrace

class YushuPerfActivity : AppCompatActivity() {
    private lateinit var body: TextView

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        title = "输入诊断"

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = dp(16)
                setPadding(p, p, p, p)
            }

        root.addView(
            TextView(this).apply {
                text =
                    "这里记录输入法每个环节的耗时。\n\n" +
                        "用法：去出问题的那个网页输入框里打十几个字，再回来看。\n" +
                        "如果「setComposingText」「commitText」都是个位数毫秒，" +
                        "说明卡的不是输入法，是网页那边。"
                textSize = 13f
                setTextColor(0xFF666666.toInt())
            },
        )

        body =
            TextView(this).apply {
                textSize = 12f
                setTextColor(0xFF222222.toInt())
                setPadding(0, dp(14), 0, 0)
            }
        root.addView(body)

        val row =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
            }

        fun btn(label: String, onClick: () -> Unit) =
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                setOnClickListener { onClick() }
                layoutParams =
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

        row.addView(btn("刷新") { paint() })
        row.addView(btn("只看 ≥8ms") { paint(8) })
        row.addView(btn("清空") { PerfTrace.clear(); paint() })
        root.addView(row)

        root.addView(
            Button(this).apply {
                text = "导出到文件"
                isAllCaps = false
                setOnClickListener {
                    val f = PerfTrace.writeFile()
                    body.text = if (f != null) "已写入：\n${f.absolutePath}" else "写入失败"
                }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )

        setContentView(ScrollView(this).apply { addView(root) })
        paint()
    }

    private fun paint(minMs: Long = 0) {
        body.text = PerfTrace.summary() + "\n\n--- 明细 ---\n" + PerfTrace.dump(minMs)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
