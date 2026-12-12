/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 *
 * 「输入字数榜」——每日冲榜。
 *
 * 芃羽 2026-12-13：要一个输入字数的排名榜单，核心玩法是「每日打字冲榜」。
 *
 * 数据来源：
 *   · 今日榜：/api/stats/rank（服务端 30 秒缓存）
 *   · 我的：/api/stats/me
 *   · 本机：SharedPreferences（还没上报的那部分也显示出来，让数字对得上）
 *
 * 页面结构：
 *   顶部  —— 今天我打了多少字 / 排名第几 / 还有多少没上报
 *   中间  —— 排行榜列表（前三名加粗）
 *   底部  —— 刷新按钮
 */

package com.osfans.trime.ui.main

import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.util.YushuStats
import org.json.JSONObject
import java.util.concurrent.Executors

class YushuRankActivity : AppCompatActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var headerView: TextView
    private lateinit var listView: LinearLayout
    private lateinit var refreshBtn: Button
    private lateinit var hintView: TextView

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        title = "输入字数榜"

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = dp(16)
                setPadding(p, p, p, p)
            }

        headerView =
            TextView(this).apply {
                textSize = 15f
                setTextColor(0xFF222222.toInt())
            }
        root.addView(headerView)

        hintView =
            TextView(this).apply {
                textSize = 12.5f
                setTextColor(0xFF888888.toInt())
                setPadding(0, dp(6), 0, 0)
            }
        root.addView(hintView)

        refreshBtn =
            Button(this).apply {
                text = "刷新"
                isAllCaps = false
                setOnClickListener { load() }
            }
        root.addView(
            refreshBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) },
        )

        listView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(
            listView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) },
        )

        setContentView(ScrollView(this).apply { addView(root) })
        load()
    }

    private fun load() {
        refreshBtn.isEnabled = false
        hintView.text = "正在拉取…"

        val app = applicationContext
        // 先把本机数字显示出来，不等网络
        val local = YushuStats.localTotal(app)
        val pend = YushuStats.pending(app)
        headerView.text =
            "我是：${YushuStats.displayName(app)}\n" +
                "本机累计：$local 字" +
                if (pend > 0) "（其中 $pend 字待上报）" else ""

        io.execute {
            // 先尽量把待上报的送上去，这样榜单上是新数字
            runCatching { YushuStats.flush(app) }
            Thread.sleep(300)
            val rank = YushuStats.fetchRank()
            ui.post {
                refreshBtn.isEnabled = true
                if (rank == null) {
                    hintView.text = "拉不到榜单（网络或服务器问题），稍后再试"
                    return@post
                }
                render(rank)
            }
        }
    }

    private fun render(rank: JSONObject) {
        val day = rank.optString("day")
        val players = rank.optInt("players")
        val total = rank.optLong("total")
        hintView.text =
            "$day · $players 人上榜 · 全网今日共 $total 字\n" +
                "只统计字数，不记录任何输入内容。"

        listView.removeAllViews()
        val items = rank.optJSONArray("items")
        if (items == null || items.length() == 0) {
            listView.addView(
                TextView(this).apply {
                    text = "今天还没有人上榜。打几个字就能上去。"
                    textSize = 14f
                    setTextColor(0xFF888888.toInt())
                },
            )
            return
        }

        val me = YushuStats.displayName(applicationContext)
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val r = o.optInt("rank")
            val name = o.optString("name")
            val n = o.optLong("total")
            val isMe = name == me
            val medal =
                when (r) {
                    1 -> "🥇"
                    2 -> "🥈"
                    3 -> "🥉"
                    else -> "%2d.".format(r)
                }
            listView.addView(
                TextView(this).apply {
                    text = "$medal  $name    $n 字"
                    textSize = if (r <= 3) 17f else 15.5f
                    setTextColor(if (isMe) 0xFFC2185B.toInt() else 0xFF222222.toInt())
                    setPadding(0, dp(7), 0, dp(7))
                    if (r <= 3 || isMe) {
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    }
                },
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
