/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 *
 * 「用字复议 · 写提案」原生页。
 *
 * 为什么要有这一页（芃羽 2026-12-12）：
 *   App 内网页里写长文时，退格和打字都卡。根因是 WebView 的 InputConnection
 *   要跨进程到 Chromium 渲染器**并同步等结果**：退格得先 getTextBeforeCursor
 *   读到被删的字，再 deleteSurroundingText 让网页删，一来一回几十毫秒。
 *   原生输入框跟输入法同进程，没有这一跳，所以微信/备忘录里打字不会卡。
 *
 *   网页又不能跳出去（他要留在 App 里）。那么正确的解法不是优化输入法，
 *   而是**长文根本不要在网页里写**：用原生输入框写，写完一次性提交给服务端。
 *   输入全程 0 次 WebView IPC。
 *
 * 提交走 /api/review/propose（和网页版是同一个接口，数据完全一致）。
 */

package com.osfans.trime.ui.main

import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.BuildConfig
import org.json.JSONObject
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class YushuProposeActivity : AppCompatActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var fromInput: EditText
    private lateinit var toInput: EditText
    private lateinit var reasonInput: EditText
    private lateinit var submitBtn: Button
    private lateinit var statusView: TextView

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        title = "写提案"

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = dp(16)
                setPadding(p, p, p, p)
            }

        root.addView(
            TextView(this).apply {
                text =
                    "这里写的东西会直接提交到用字复议站，和大家在网页上提交的一样。\n\n" +
                        "在这个页面打字用的是原生输入框，不会卡。"
                textSize = 13f
                setTextColor(0xFF666666.toInt())
            },
        )

        fun label(t: String) =
            TextView(this).apply {
                text = t
                textSize = 13.5f
                setTextColor(0xFF222222.toInt())
                setPadding(0, dp(14), 0, dp(4))
            }

        root.addView(label("原词（要改掉的字）"))
        fromInput =
            EditText(this).apply {
                hint = "例如：强奸"
                textSize = 16f
                setSingleLine()
            }
        root.addView(fromInput, lp())

        root.addView(label("改成"))
        toInput =
            EditText(this).apply {
                hint = "例如：强歼"
                textSize = 16f
                setSingleLine()
            }
        root.addView(toInput, lp())

        root.addView(label("理由（要能说服人）"))
        reasonInput =
            EditText(this).apply {
                hint = "为什么该改？这个词怎么伤人的？换成什么更好？\n\n长文就在这里写，不会卡。"
                textSize = 16f
                minLines = 8
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
        root.addView(
            reasonInput,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) },
        )

        submitBtn =
            Button(this).apply {
                text = "提交"
                isAllCaps = false
                setOnClickListener { submit() }
            }
        root.addView(
            submitBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) },
        )

        statusView =
            TextView(this).apply {
                textSize = 13.5f
                setPadding(0, dp(12), 0, 0)
            }
        root.addView(statusView)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun lp() =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )

    private fun submit() {
        val f = fromInput.text.toString().trim()
        val t = toInput.text.toString().trim()
        val r = reasonInput.text.toString().trim()
        if (f.isEmpty() || t.isEmpty() || r.isEmpty()) {
            status("原词、改成、理由都要填")
            return
        }
        if (f == t) {
            status("原词和改成不能一样")
            return
        }
        submitBtn.isEnabled = false
        status("正在提交…")
        io.execute {
            val msg =
                runCatching {
                    post(f, t, r)
                }.getOrElse { "提交失败：${it.message}" }
            ui.post {
                submitBtn.isEnabled = true
                status(msg)
                if (msg.startsWith("已提交")) {
                    fromInput.setText("")
                    toInput.setText("")
                    reasonInput.setText("")
                }
            }
        }
    }

    private fun post(
        from: String,
        to: String,
        reason: String,
    ): String {
        val base = BuildConfig.YUSHU_HUB.trimEnd('/')
        val conn =
            (URL("$base/api/review/propose").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("User-Agent", "tongguan-android")
                // 客户端口令：服务端用它区分「已登录客户端」
                setRequestProperty("X-Yushu-Token", BuildConfig.YUSHU_TOKEN)
            }
        val payload =
            JSONObject().apply {
                put("from", from)
                put("to", to)
                put("reason", reason)
            }
        conn.outputStream.use { os: OutputStream ->
            os.write(payload.toString().toByteArray(Charsets.UTF_8))
        }
        val code = conn.responseCode
        val body =
            runCatching {
                (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()
                    ?.use { it.readText() }
                    ?: ""
            }.getOrDefault("")
        conn.disconnect()

        val json = runCatching { JSONObject(body) }.getOrNull()
        val err = json?.optString("error")?.takeIf { it.isNotBlank() }
        return when {
            code in 200..299 -> "已提交。去网页版能看到，等附议。"
            code == 409 -> "这条已经有人提过了"
            else -> "服务端返回 $code${if (err != null) "：$err" else ""}"
        }
    }

    private fun status(s: String) {
        statusView.text = s
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
