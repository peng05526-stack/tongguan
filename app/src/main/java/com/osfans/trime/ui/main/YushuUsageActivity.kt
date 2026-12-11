// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ui.main

import android.app.AlertDialog
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.voice.CloudKey
import com.osfans.trime.voice.UsageLog
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 彤管 · 用量记录
 *
 * MiniMax 没有可用的 ASR 额度接口（`token_plan/remains` 只回 general/video 且全 0，
 * `account/query_balance` 对这把 key 返回 0.00），所以次数/时长/耗时全部由 App 本地记账，
 * 页面只做汇总与展示；账户余额单独查询，仅作参考。
 */
class YushuUsageActivity : AppCompatActivity() {
    private lateinit var todayCard: TextView
    private lateinit var weekCard: TextView
    private lateinit var totalCard: TextView
    private lateinit var balanceText: TextView
    private lateinit var listBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "彤管 · 用量"
        UsageLog.init(this)

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }

        root.addView(sectionTitle("语音识别用量"))
        todayCard = statCard()
        weekCard = statCard()
        totalCard = statCard()
        root.addView(todayCard)
        root.addView(weekCard)
        root.addView(totalCard)

        root.addView(sectionTitle("账户余额（接口返回）"))
        balanceText =
            TextView(this).apply {
                text = "点下面按钮查询"
                textSize = 14f
                setTextColor(0xFF374151.toInt())
                setPadding(0, dp(4), 0, dp(8))
            }
        root.addView(balanceText)
        root.addView(
            Button(this).apply {
                text = "查询余额"
                setOnClickListener { queryBalance() }
            },
        )

        root.addView(sectionTitle("最近记录"))
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)

        root.addView(
            Button(this).apply {
                text = "清空记录"
                setOnClickListener { confirmClear() }
            },
        )

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun sectionTitle(text: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFF111827.toInt())
            setPadding(0, dp(8), 0, dp(6))
        }

    private fun statCard(): TextView =
        TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF374151.toInt())
            setBackgroundColor(0xFFF3F4F6.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams =
                LinearLayout
                    .LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(8) }
        }

    private fun refresh() {
        val all = UsageLog.readAll(this)
        val today = UsageLog.summarize(all, UsageLog.startOfToday())
        val week = UsageLog.summarize(all, UsageLog.daysAgo(6))
        val total = UsageLog.summarize(all, 0)

        todayCard.text = renderStat("今日", today)
        weekCard.text = renderStat("近 7 天", week)
        totalCard.text = renderStat("累计", total)

        listBox.removeAllViews()
        if (all.isEmpty()) {
            listBox.addView(
                TextView(this).apply {
                    text = "还没有记录。长按空格说句话就会记一条。"
                    textSize = 13f
                    setTextColor(0xFF6B7280.toInt())
                    setPadding(0, dp(4), 0, dp(4))
                },
            )
            return
        }
        all.take(50).forEach { r ->
            val engine = if (r.engine == "cloud") "云端" else "本地"
            val kind = if (r.kind == "asr") "语音" else "整理"
            val status = if (r.ok) "" else " · 失败"
            val extra =
                if (r.kind == "asr") {
                    " · ${UsageLog.formatSeconds(r.seconds)} · ${r.chars} 字 · ${r.costMs} ms"
                } else {
                    " · ${r.chars} 字 · ${r.costMs} ms"
                }
            listBox.addView(
                TextView(this).apply {
                    text = "${UsageLog.formatTime(r.ts)}  $kind/$engine$status$extra"
                    textSize = 12.5f
                    setTextColor(0xFF4B5563.toInt())
                    setPadding(0, dp(3), 0, dp(3))
                },
            )
        }
    }

    private fun renderStat(label: String, s: UsageLog.Summary): String {
        if (s.calls == 0) return "$label：暂无记录"
        return buildString {
            append("$label：${s.calls} 次")
            append(" · 音频 ${UsageLog.formatSeconds(s.seconds)}")
            append(" · 平均 ${s.avgCostMs} ms")
            append(" · 成功率 ${s.successRate}%")
        }
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("清空用量记录")
            .setMessage("将删除本地全部用量记录，无法恢复。确定吗？")
            .setPositiveButton("清空") { _, _ ->
                UsageLog.clear(this)
                refresh()
            }.setNegativeButton("取消", null)
            .show()
    }

    private fun queryBalance() {
        balanceText.text = "查询中…"
        Thread {
            val result =
                runCatching {
                    val conn =
                        (URL("https://api.minimax.cn/account/query_balance").openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 8000
                            readTimeout = 12000
                            setRequestProperty("Authorization", "Bearer ${CloudKey.key}")
                        }
                    val code = conn.responseCode
                    val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    conn.disconnect()
                    if (code !in 200..299) throw IllegalStateException("HTTP $code")
                    JSONObject(body)
                }
            runOnUiThread {
                result
                    .onSuccess { j ->
                        val available = j.optString("available_amount", "?")
                        val cash = j.optString("cash_balance", "?")
                        balanceText.text = "可用：$available　现金：$cash\n" +
                            "（若你用的是套餐额度，这里显示 0 属正常）"
                    }.onFailure {
                        balanceText.text = "查询失败：${it.message}"
                    }
            }
        }.apply { isDaemon = true }.start()
    }
}
