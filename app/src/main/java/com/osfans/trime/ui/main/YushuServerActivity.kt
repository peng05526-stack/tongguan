/*
 * SPDX-FileCopyrightText: 2026 Yushu
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.voice.HubConfig
import java.net.HttpURLConnection
import java.net.URL

/**
 * 「我的服务器」—— 电脑和手机之间同步剪贴板/词频用的中转站。
 *
 * 芃羽 2026-12-10：「（我的服务器）要加上解释，如果需要电脑和手机剪切板和词频同步，
 * 再琢磨这个，一般不需要」
 *
 * 所以这页的定位是**进阶可选项**，默认不配也能正常用：
 * 不填 → 剪贴板只存本机、词频也只留本机；填了 → 她的电脑和手机连同一台，才实现跨设备同步。
 */
class YushuServerActivity : AppCompatActivity() {
    private lateinit var urlInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HubConfig.init(this)
        title = "我的服务器"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(32))
        }

        // ── 先说清楚：一般不需要 ──
        root.addView(
            card(
                "这个一般不用管",
                "不填也能正常用：剪贴板只存在这台手机本地，词频也只留本机。\n\n" +
                    "只有一种情况才要填 —— 你想让**电脑和手机**的剪贴板和词频**自动同步**。" +
                    "那需要先在一台自己的机器/云服务器上跑一个中转程序，然后在两台设备上都填同一个地址和口令。",
            ),
        )

        root.addView(label("服务器地址"))
        urlInput = input("例如 http://101.37.189.41:57896")
        urlInput.setText(HubConfig.url)
        root.addView(urlInput)
        root.addView(gray("填你自己那台中转服务器的地址，必须带 http:// 或 https://"))

        root.addView(label("口令"))
        tokenInput = input("服务器上配的令牌")
        tokenInput.setText(HubConfig.token)
        root.addView(tokenInput)
        root.addView(gray("中转程序里配的 Token，用来证明这台设备有权同步"))

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(20), 0, 0)
        }
        btnRow.addView(
            button("保存") {
                HubConfig.url = urlInput.text.toString()
                HubConfig.token = tokenInput.text.toString()
                refresh()
                Toast.makeText(this, if (HubConfig.ready()) "已保存" else "已保存（还缺内容，暂时不同步）", Toast.LENGTH_SHORT).show()
            },
        )
        btnRow.addView(
            button("测试连接") {
                saveQuietly()
                testConnection()
            },
        )
        btnRow.addView(
            button("清除") {
                HubConfig.clear()
                urlInput.setText("")
                tokenInput.setText("")
                refresh()
                Toast.makeText(this, "已清除，回到只存本地", Toast.LENGTH_SHORT).show()
            },
        )
        root.addView(btnRow)

        status = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(14), 0, 0)
        }
        root.addView(status)

        // ── 不填会怎样，写明白 ──
        root.addView(
            section("不填和填了的区别"),
        )
        root.addView(item("不填（默认）", "剪贴板只在这台手机上；换设备看不到，但也不会传到任何地方"))
        root.addView(item("填了", "这台手机和你的电脑都连同一台中转，两边剪贴板、词频自动汇合"))
        root.addView(item("女本位词表", "和这里无关 —— 它始终由中央站统一更新，保证所有人用字一致"))

        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    private fun saveQuietly() {
        HubConfig.url = urlInput.text.toString()
        HubConfig.token = tokenInput.text.toString()
    }

    private fun refresh() {
        status.text =
            when {
                HubConfig.ready() -> "当前：${HubConfig.url}　（已启用同步）"
                HubConfig.url.isEmpty() && HubConfig.token.isEmpty() -> "当前：未配置　→　剪贴板与词频只存本机"
                else -> "当前：信息不全　→　暂时不同步"
            }
        status.setTextColor(if (HubConfig.ready()) 0xFF2E7D32.toInt() else 0xFF757575.toInt())
    }

    private fun testConnection() {
        if (!HubConfig.ready()) {
            status.text = "先填地址和口令再测"
            status.setTextColor(0xFFC62828.toInt())
            return
        }
        status.text = "正在连接…"
        status.setTextColor(0xFF757575.toInt())
        val base = HubConfig.url.trimEnd('/')
        val tok = HubConfig.token
        Thread {
            val msg =
                runCatching {
                    val c = URL("$base/api/rime/index").openConnection() as HttpURLConnection
                    c.requestMethod = "GET"
                    c.connectTimeout = 6000
                    c.readTimeout = 8000
                    c.setRequestProperty("X-Yushu-Token", tok)
                    val code = c.responseCode
                    c.disconnect()
                    when (code) {
                        200 -> "连接正常，可以同步"
                        401, 403 -> "连上了，但口令不对（$code）"
                        404 -> "连上了，但对方不是彤管的中转服务（404）"
                        else -> "服务器返回 $code"
                    }
                }.getOrElse { e ->
                    "连不上：${e.message ?: e.javaClass.simpleName}"
                }
            runOnUiThread {
                status.text = msg
                status.setTextColor(if (msg.contains("正常")) 0xFF2E7D32.toInt() else 0xFFC62828.toInt())
            }
        }.start()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String): TextView =
        TextView(this).apply {
            text = t
            textSize = 13f
            setPadding(0, dp(16), 0, dp(4))
        }

    private fun gray(t: String): TextView =
        TextView(this).apply {
            text = t
            textSize = 12.5f
            setTextColor(0xFF757575.toInt())
            setPadding(0, dp(4), 0, 0)
        }

    private fun input(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            textSize = 15f
            setSingleLine(true)
            layoutParams =
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

    private fun button(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            textSize = 14f
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

    private fun section(t: String): TextView =
        TextView(this).apply {
            text = t
            textSize = 14f
            setPadding(0, dp(24), 0, dp(2))
        }

    private fun item(title: String, desc: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            addView(
                TextView(this@YushuServerActivity).apply {
                    text = title
                    textSize = 15f
                },
            )
            addView(
                TextView(this@YushuServerActivity).apply {
                    text = desc
                    textSize = 12.5f
                    setTextColor(0xFF757575.toInt())
                    setPadding(0, dp(3), 0, 0)
                },
            )
        }

    private fun card(title: String, body: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF5F5F5.toInt())
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(
                TextView(this@YushuServerActivity).apply {
                    text = title
                    textSize = 15f
                    setTextColor(Color.BLACK)
                },
            )
            addView(
                TextView(this@YushuServerActivity).apply {
                    text = body
                    textSize = 13f
                    setTextColor(0xFF424242.toInt())
                    setPadding(0, dp(6), 0, 0)
                },
            )
        }
}
