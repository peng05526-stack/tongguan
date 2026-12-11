/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 *
 * 「检查更新」页：查 GitHub Releases、显示新版说明、下载并交给系统安装器。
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
import com.osfans.trime.BuildConfig
import java.util.concurrent.Executors

class YushuUpdateActivity : AppCompatActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var statusView: TextView
    private lateinit var actionView: Button
    private var pending: TongguanUpdate.Release? = null

    private val current = BuildConfig.VERSION_NAME

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        title = "检查更新"

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = dp(16)
                setPadding(p, p, p, p)
            }

        root.addView(
            TextView(this).apply {
                text = "当前版本：$current\n更新源：GitHub Releases"
                textSize = 13f
                setTextColor(0xFF666666.toInt())
            },
        )

        statusView =
            TextView(this).apply {
                text = "\n正在检查…"
                textSize = 14.5f
                setTextColor(0xFF222222.toInt())
            }
        root.addView(statusView)

        actionView =
            Button(this).apply {
                text = "重新检查"
                setOnClickListener { if (pending == null) checkNow() else doDownload() }
            }
        root.addView(
            actionView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) },
        )

        setContentView(ScrollView(this).apply { addView(root) })
        checkNow()
    }

    private fun checkNow() {
        pending = null
        statusView.text = "\n正在检查…"
        actionView.text = "重新检查"
        actionView.isEnabled = false
        io.execute {
            val r = TongguanUpdate.check(current)
            ui.post {
                actionView.isEnabled = true
                if (r == null) {
                    statusView.text = "\n已经是最新的（$current）。\n\n" +
                        "如果确认有新版但这里没显示，可能是刚发布还没同步到，过几分钟再试。"
                } else {
                    pending = r
                    statusView.text = "\n发现新版本：${r.version}\n\n${r.notes}\n\n" +
                        "文件大小：${"%.1f".format(r.size / 1048576.0)} MB"
                    actionView.text = "下载并安装"
                }
            }
        }
    }

    private fun doDownload() {
        val r = pending ?: return
        actionView.isEnabled = false
        statusView.append("\n\n开始下载…")
        io.execute {
            runCatching {
                val f =
                    TongguanUpdate.download(this, r) { pct ->
                        ui.post { statusView.text = "\n发现新版本：${r.version}\n\n正在下载 $pct%" }
                    }
                ui.post {
                    statusView.text = "\n下载完成，正在打开安装程序…\n\n" +
                        "如果没弹出安装界面，去系统「下载」里找 ${f.name}"
                    runCatching { TongguanUpdate.install(this, f) }
                        .onFailure { statusView.append("\n打开安装器失败：${it.message}") }
                    actionView.isEnabled = true
                    actionView.text = "重新检查"
                    pending = null
                }
            }.onFailure { e ->
                ui.post {
                    statusView.text = "\n下载失败：${e.message}"
                    actionView.isEnabled = true
                    actionView.text = "重试"
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
