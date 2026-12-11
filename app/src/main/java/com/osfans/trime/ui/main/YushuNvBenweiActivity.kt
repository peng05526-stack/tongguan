/*
 * SPDX-FileCopyrightText: 2026 Yushu
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.widget.EditText
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.util.NvBenwei
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「女本位词表」—— 看当前词表状态，也能手动拉一次。
 *
 * 芃羽 2026-12-11：「没找到词表更新」。
 *
 * 背景：App 启动时会后台自动从中央站拉最新的替换规则（用字复议的已定案表），
 * 拉不到就继续用包里自带的。那个过程完全静默，出了问题也看不见。
 * 这页给它一个能看见的入口：几条规则、从哪来的、上次什么时候更新、要不要现在再拉一次。
 */
class YushuNvBenweiActivity : AppCompatActivity() {
    private lateinit var userRulesBox: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var resultView: TextView
    private lateinit var refreshBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NvBenwei.init(this)
        title = "女本位词表"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(32))
        }

        root.addView(
            card(
                "这一页是干什么的",
                "女本位词表就是一份「原字 → 女本位写法」的替换清单，" +
                    "比如 妨→防、嫌→慊、姐→媎。\n\n" +
                    "**键盘打字**：走输入法引擎，选词上屏时会按这份清单替换。\n\n" +
                    "**语音转文字、手写**：它们直接把字交给应用，不经过输入法引擎，" +
                    "所以引擎那套替换对它们不起作用。这一页顺带补上这一道 —— " +
                    "说话打出来的字也会被替换。\n\n" +
                    "清单分两层：「统一词表」是大家投票、管理员定案的结果，会自动同步；" +
                    "下面「我的规则」是你自己加的，只在这台手机上生效，不用投票。",
            ),
        )

        statusView = TextView(this).apply {
            textSize = 14.5f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(18), 0, dp(8))
        }
        root.addView(statusView)

        refreshBtn = Button(this).apply {
            text = "立即检查更新"
            setOnClickListener { doRefresh() }
        }
        root.addView(
            refreshBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) },
        )

        resultView = TextView(this).apply {
            textSize = 13.5f
            setPadding(0, dp(14), 0, 0)
        }
        root.addView(resultView)

        val diagBtn = Button(this).apply {
            text = "诊断：为什么打字没变"
            setOnClickListener { showDiagnostics() }
        }
        root.addView(
            diagBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) },
        )


        root.addView(
            card(
                "拉不到怎么办",
                "拉不到不影响使用 —— 会继续用包里自带的那份，不会把词表弄空。\n\n" +
                    "联网更新只在**用字复议定了新案之后**才有变化，平时显示「已是内置版本」是正常的。",
            ),
        )

        setContentView(ScrollView(this).apply { addView(root) })
        paintStatus()
    }

    /**
     * 2026-12-11：把「打字没变」的现场状态全部打出来。
     *
     * 键盘打字走的是 Rime 的 OpenCC 滤镜，它读的是 shared/opencc/nvbenwei.txt，
     * 而且受 nvbenwei 开关控制（Rime 会把开关状态存进 user.yaml，不受 schema 里 reset 影响）。
     * 这三件事任何一件不对，表现都是「表看着对、打字不变」—— 光看条数分不出来。
     */
    private fun showDiagnostics() {
        Thread {
            val sb = StringBuilder()
            fun line(label: String, value: String) {
                sb.append(label).append("：").append(value).append('\n')
            }

            line("① 内存表", NvBenwei.size().toString() + " 条")

            // override 文件（语音/手写读这个）
            runCatching {
                val f = java.io.File(filesDir, "nvbenwei_override.txt")
                val txt = if (f.isFile) f.readText(Charsets.UTF_8) else ""
                val n = txt.lines().count { it.isNotBlank() }
                line("② override 文件", if (f.isFile) "${f.absolutePath}（$n 条）" else "不存在")
                if (f.isFile) line("   含「强奸」", if (txt.contains("强奸")) "是" else "否")
            }

            // shared/opencc/nvbenwei.txt（键盘读这个）
            runCatching {
                val dir = com.osfans.trime.core.data.DataManager.sharedDataDir
                val f = java.io.File(dir, "opencc/nvbenwei.txt")
                if (f.isFile) {
                    val txt = f.readText(Charsets.UTF_8)
                    val n = txt.lines().count { it.isNotBlank() }
                    line("③ 键盘词表", "${f.absolutePath}（$n 条）")
                    line("   含「强奸」", if (txt.contains("强奸")) "是" else "否  ← 问题就在这")
                    val t = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                    line("   最后修改", t.format(java.util.Date(f.lastModified())))
                } else {
                    line("③ 键盘词表", "文件不存在！${f.absolutePath}")
                }
            }

            // 引擎开关
            runCatching {
                val sess = com.osfans.trime.daemon.RimeDaemon.getFirstSessionOrNull()
                if (sess == null) {
                    line("④ 女本位开关", "引擎没运行，读不到（先打开一次键盘）")
                } else {
                    val on = kotlinx.coroutines.runBlocking {
                        sess.runOnReady { getRuntimeOption("nvbenwei") }
                    }
                    line("④ 女本位开关", if (on) "开着 ✅" else "**关着** ❌ ← 这就是原因")
                }
            }

            val text = sb.toString().trimEnd()
            runOnUiThread {
                android.app.AlertDialog.Builder(this)
                    .setTitle("诊断结果")
                    .setMessage(text)
                    .setPositiveButton("打开开关并重新部署") { _, _ -> fixSwitchAndDeploy() }
                    .setNegativeButton("关闭", null)
                    .show()
            }
        }.start()
    }

    /** 强制打开女本位开关，再重新部署让 OpenCC 重新读词表。 */
    private fun fixSwitchAndDeploy() {
        Thread {
            val msg = runCatching {
                val sess = com.osfans.trime.daemon.RimeDaemon.getFirstSessionOrNull()
                    ?: return@runCatching "引擎没运行，先打开一次键盘再试"
                kotlinx.coroutines.runBlocking {
                    sess.runOnReady { setRuntimeOption("nvbenwei", true) }
                }
                com.osfans.trime.daemon.RimeDaemon.restartRime(fullCheck = true)
                "已打开女本位开关，并重新部署。\n等两秒再打字试试。"
            }.getOrElse { "失败：${it.message}" }
            runOnUiThread {
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
                paintStatus()
            }
        }.start()
    }

    private fun paintStatus() {
        val count = NvBenwei.size()
        val source = NvBenwei.sourceLabel(this)
        val last = NvBenwei.lastFetchAt(this)
        val lastCount = NvBenwei.lastFetchCount(this)

        val whenText =
            if (last <= 0L) {
                "从没联网更新过"
            } else {
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(last)) +
                    if (lastCount > 0) "（那次拉到 $lastCount 条）" else ""
            }

        statusView.text = buildString {
            append("当前规则：").append(count).append(" 条\n")
            append("词表来源：").append(source).append('\n')
            append("上次更新：").append(whenText)
        }
    }

    private fun doRefresh() {
        refreshBtn.isEnabled = false
        refreshBtn.text = "正在检查…"
        resultView.text = ""
        resultView.setTextColor(Color.DKGRAY)

        // 联网必须离开主线程
        Thread {
            val changed =
                runCatching { NvBenwei.refreshFromCentral(applicationContext) }
                    .getOrDefault(false)
            runOnUiThread {
                refreshBtn.isEnabled = true
                refreshBtn.text = "立即检查更新"
                if (changed) {
                    resultView.setTextColor(Color.parseColor("#2E7D32"))
                    resultView.text = "已更新到最新词表。"
                } else {
                    resultView.setTextColor(Color.DKGRAY)
                    resultView.text = "没有新内容（或网络不通，继续用当前这份）。"
                }
                paintStatus()
            }
        }.apply { isDaemon = true }.start()
    }

    // ---- 小工具 ----

    private fun card(
        title: String,
        body: String,
    ): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setBackgroundColor(Color.parseColor("#F5F5F5"))
            addView(
                TextView(context).apply {
                    text = title
                    textSize = 15f
                    setTextColor(Color.BLACK)
                    setPadding(0, 0, 0, dp(6))
                },
            )
            addView(
                TextView(context).apply {
                    text = body
                    textSize = 13.5f
                    setTextColor(Color.parseColor("#555555"))
                    setLineSpacing(0f, 1.15f)
                },
            )
            layoutParams =
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(16) }
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
