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

    // 优先用彤管自己的日期版本号（构建期写入）。没有时才退回 versionName
    // —— 退回的那条路基本不会命中，因为 versionName 是上游同文的 3.3.14 常不变。
    private val current: String =
        BuildConfig.TONGUAN_TAG.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME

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
        // 每次检查都把按钮的点击行为复位（「去授权」那个分支会把它换掉）
        actionView.setOnClickListener {
            if (pending == null) checkNow() else doDownload()
        }
        io.execute {
            val r = TongguanUpdate.checkDetailed(current)
            ui.post {
                actionView.isEnabled = true
                // 不管有没有新版，都把「比了什么」显示出来 ——
                // 不然只会看到一句「已是最新」，没法判断它是不是真的查了。
                val head = "当前版本：${r.currentTag}\n线上最新：${r.remoteTag ?: "（没拿到）"}\n"
                when {
                    r.error != null ->
                        statusView.text = head + "\n检查失败：${r.error}"

                    r.release != null -> {
                        pending = r.release
                        statusView.text = head + "\n发现新版本：${r.release.version}\n\n${r.release.notes}\n\n" +
                            "文件大小：${"%.1f".format(r.release.size / 1048576.0)} MB"
                        actionView.text = "下载并安装"
                    }

                    else ->
                        statusView.text = head + "\n已经是最新的。\n\n" +
                            "如果这里显示的「当前版本」不对，说明装的不是这个包，重装一次。"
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
                    actionView.isEnabled = true
                    actionView.text = "重新检查"
                    pending = null

                    // 2026-12-12：Android 8+ 装 APK 要用户给「安装未知应用」授权。
                    // 没授权时系统只会弹一句「彤管没有权限安装」，不告诉你去哪开。
                    // 这里先查，再把人送到授权页。
                    if (!TongguanUpdate.canInstall(this)) {
                        statusView.text =
                            "\n已经下载好了：${f.name}\n\n" +
                                "但系统还没允许彤管安装应用。点下面的按钮去打开那个开关，" +
                                "回来再点一次「检查更新」就能装。"
                        actionView.text = "去授权"
                        actionView.setOnClickListener {
                            TongguanUpdate.openInstallPermission(this)
                        }
                        return@post
                    }

                    statusView.text = "\n下载完成，正在打开安装程序…\n\n" +
                        "如果没弹出安装界面，去系统「下载」里找 ${f.name}"
                    runCatching { TongguanUpdate.install(this, f) }
                        .onFailure { statusView.append("\n打开安装器失败：${it.message}") }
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
