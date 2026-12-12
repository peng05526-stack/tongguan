/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 *
 * 登录页。
 *
 * 芃羽 2026-12-13：设置页右上角的循环符号换成登录键，要能在 App 里看到登录状态。
 *
 * 登录成功后 token 存在 YushuStats 里，然后：
 *   · 字数上报带上 token → 榜单显示真名而不是「匿名·xxxx」
 *   · 打开内置网页时把 token 注入 WebView，网页不用再单独登录
 *
 * 服务端接口（复用现有的，没新增）：
 *   POST /api/library/login  {"name": "...", "password": "..."}
 *     → 200 {"ok":true,"name":"...","uid":"001","token":"..."}
 *     → 401 名字或密码不对
 *     → 429 试太多次（每分钟 5 次）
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
import com.osfans.trime.util.YushuStats
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class YushuLoginActivity : AppCompatActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var nameInput: EditText
    private lateinit var pwdInput: EditText
    private lateinit var statusView: TextView
    private lateinit var actionBtn: Button

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        title = "登录"

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = dp(18)
                setPadding(p, p, p, p)
            }

        val who = YushuStats.name(this)
        if (who.isNotBlank()) {
            root.addView(
                TextView(this).apply {
                    text = "现在登录的是：$who\n\n换个账号就在下面重新登录。"
                    textSize = 14.5f
                    setTextColor(0xFF333333.toInt())
                },
            )
        } else {
            root.addView(
                TextView(this).apply {
                    text = "登录后：字数榜显示你的名字；打开内置网页不用再登一次。\n\n不登录也能用，只是榜上显示「匿名」。"
                    textSize = 13.5f
                    setTextColor(0xFF666666.toInt())
                },
            )
        }

        root.addView(
            TextView(this).apply {
                text = "名字"
                textSize = 13.5f
                setTextColor(0xFF222222.toInt())
                setPadding(0, dp(16), 0, dp(4))
            },
        )
        nameInput =
            EditText(this).apply {
                hint = "比如 芃羽"
                textSize = 16f
                setSingleLine()
                setText(YushuStats.name(this@YushuLoginActivity))
            }
        root.addView(nameInput, matchWidth())

        root.addView(
            TextView(this).apply {
                text = "密码"
                textSize = 13.5f
                setTextColor(0xFF222222.toInt())
                setPadding(0, dp(12), 0, dp(4))
            },
        )
        pwdInput =
            EditText(this).apply {
                hint = "密码"
                textSize = 16f
                setSingleLine()
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        root.addView(pwdInput, matchWidth())

        actionBtn =
            Button(this).apply {
                text = "登录"
                isAllCaps = false
                setOnClickListener { doLogin() }
            }
        root.addView(
            actionBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(18) },
        )

        if (who.isNotBlank()) {
            root.addView(
                Button(this).apply {
                    text = "退出登录"
                    isAllCaps = false
                    setOnClickListener {
                        YushuStats.logout(this@YushuLoginActivity)
                        finish()
                    }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) },
            )
        }

        statusView =
            TextView(this).apply {
                textSize = 13.5f
                setPadding(0, dp(14), 0, 0)
            }
        root.addView(statusView)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun matchWidth() =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )

    private fun doLogin() {
        val n = nameInput.text.toString().trim()
        val p = pwdInput.text.toString()
        if (n.isEmpty() || p.isEmpty()) {
            statusView.text = "名字和密码都要填"
            return
        }
        actionBtn.isEnabled = false
        statusView.text = "正在登录…"
        io.execute {
            val msg =
                runCatching { login(n, p) }.getOrElse { "登录失败：${it.message}" }
            ui.post {
                actionBtn.isEnabled = true
                statusView.text = msg
                if (msg.startsWith("登录成功")) {
                    // 登录状态变了，把待上报的字数用新身份补报一次
                    runCatching { YushuStats.flush(this) }
                    ui.postDelayed({ finish() }, 700)
                }
            }
        }
    }

    private fun login(
        name: String,
        pwd: String,
    ): String {
        val base = BuildConfig.YUSHU_HUB.trimEnd('/')
        val conn =
            (URL("$base/api/library/login").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12000
                readTimeout = 15000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("User-Agent", "tongguan-android")
            }
        val body = JSONObject().put("name", name).put("password", pwd).toString()
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val txt =
            runCatching {
                (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()
                    ?.use { it.readText() }
                    ?: ""
            }.getOrDefault("")
        conn.disconnect()

        val json = runCatching { JSONObject(txt) }.getOrNull()
        val err = json?.optString("error")?.takeIf { it.isNotBlank() }
        return when {
            code in 200..299 -> {
                val token = json?.optString("token") ?: ""
                if (token.isBlank()) {
                    "登录失败：服务端没给 token"
                } else {
                    YushuStats.setLogin(this, json?.optString("name") ?: name, token)
                    "登录成功，欢迎回来"
                }
            }
            code == 429 -> "试太多次了，等一分钟再试"
            code == 401 -> "名字或密码不对"
            else -> "服务端返回 $code${if (err != null) "：$err" else ""}"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
