/*
 * SPDX-FileCopyrightText: 2026 Yushu
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.annotation.SuppressLint
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.voice.CloudKey
import com.osfans.trime.voice.VoicePrefs
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * 云端语音模型（MiniMax）的配置页。
 *
 * 为什么要有这个页：2026-12-10 之前，MiniMax 的付费 key 是硬编码在 build.gradle.kts 里的，
 * 随 APK 发给每个人 —— 任何人 `strings` 一解就能白用，账单算在作者头上。
 * 现在包里**不带任何 key**，由用户自己在这里填，存本机 SharedPreferences。
 *
 * 没填 key 就用不了云端识别；本地 SenseVoice 不受影响。
 */
class YushuCloudActivity :
    AppCompatActivity() {
    private lateinit var keyInput: EditText
    private lateinit var statusText: TextView
    private lateinit var balanceText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "云端语音模型"
        CloudKey.init(this)

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(18), dp(20), dp(28))
            }

        // ── 说明 ──
        root.addView(
            hint(
                "这里的识别走 MiniMax 的在线接口，要你自己的 API Key。\n" +
                    "不填也能用，只是没有云端识别；本地 SenseVoice 一样能用。",
            ),
        )

        // ── 当前状态 ──
        statusText = section()
        root.addView(statusText)

        // ── Key 输入 ──
        root.addView(label("API Key"))
        keyInput =
            EditText(this).apply {
                setSingleLine()
                hint = "粘贴 sk-... 开头的 Key"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                setText(CloudKey.key)
            }
        root.addView(keyInput, matchWrap())

        val row =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
            }
        row.addView(
            Button(this).apply {
                text = "保存"
                setOnClickListener { save() }
            },
        )
        row.addView(
            Button(this).apply {
                text = "测试连接"
                setOnClickListener { test() }
            },
        )
        row.addView(
            Button(this).apply {
                text = "清除"
                setOnClickListener {
                    CloudKey.set("")
                    keyInput.setText("")
                    refreshStatus()
                    toast("已清除")
                }
            },
        )
        root.addView(row)

        // ── 速度取舍 ──
        root.addView(section("识别方式与速度"))
        root.addView(
            hint(
                "默认：本地 SenseVoice 出结果就立刻上屏，不联网，最快。\n" +
                    "下面两个开关会各加一次网络请求，开了会明显变慢。",
            ),
        )
        root.addView(
            switchRow(
                "用云端识别",
                "开：只走云端，本地不跑（省电）；云端超时或失败才回落本地",
                VoicePrefs.cloudPreferred,
            ) { on ->
                VoicePrefs.cloudPreferred = on
            },
        )
        root.addView(
            switchRow(
                "AI 整理语序",
                "识别完再让 AI 顺一遍句子（更通顺，但会多等 1-12 秒）",
                VoicePrefs.polishEnabled,
            ) { on ->
                VoicePrefs.polishEnabled = on
            },
        )

        // ── 余额 / 用量 ──
        root.addView(section("账户与用量"))
        balanceText =
            TextView(this).apply {
                text = "点「测试连接」可以顺便查余额"
                textSize = 14f
                setPadding(0, dp(6), 0, 0)
            }
        root.addView(balanceText)

        root.addView(
            Button(this).apply {
                text = "查看识别用量记录"
                setOnClickListener {
                    startActivity(
                        android.content.Intent(this@YushuCloudActivity, YushuUsageActivity::class.java),
                    )
                }
            },
        )

        // ── 站长入口 ──
        root.addView(
            hint(
                "站长可以用管理页看待定案队列、重置密码。\n" +
                    "如果这个号不是管理员，进去会提示看不到。",
            ),
        )
        root.addView(
            Button(this).apply {
                text = "打开管理页"
                setOnClickListener {
                    startActivity(
                        android.content.Intent(this@YushuCloudActivity, YushuMarketActivity::class.java)
                            .putExtra(YushuMarketActivity.EXTRA_URL, ADMIN_URL)
                            .putExtra(YushuMarketActivity.EXTRA_TITLE, "管理"),
                    )
                }
            },
        )

        setContentView(ScrollView(this).apply { addView(root) })
        refreshStatus()
    }

    private fun refreshStatus() {
        statusText.text =
            if (CloudKey.has()) {
                "当前：已配置 ${CloudKey.masked()}"
            } else {
                "当前：没有配置 Key，云端识别不可用"
            }
        statusText.setTextColor(if (CloudKey.has()) 0xFF2E7D32.toInt() else 0xFFB00020.toInt())
    }

    private fun save() {
        val v = keyInput.text.toString().trim()
        if (v.isNotEmpty() && !v.startsWith("sk-")) {
            toast("看着不像 MiniMax 的 Key（一般以 sk- 开头），还是保存了")
        }
        CloudKey.set(v)
        refreshStatus()
        toast(if (v.isEmpty()) "已清除" else "已保存")
    }

    /** 拿 /account/query_balance 探一下：能返回就算 Key 有效。 */
    private fun test() {
        val k = CloudKey.key
        if (k.isBlank()) {
            toast("先填 Key 再测")
            return
        }
        balanceText.text = "正在测试…"
        thread {
            var msg: String
            try {
                val conn =
                    (URL("https://api.minimax.cn/account/query_balance").openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8000
                        readTimeout = 12000
                        setRequestProperty("Authorization", "Bearer $k")
                    }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                msg =
                    when {
                        code in 200..299 -> "Key 有效\n$body"
                        code == 401 || code == 403 -> "Key 被拒（HTTP $code），检查有没有复制全"
                        else -> "接口返回 HTTP $code\n$body"
                    }
            } catch (e: Exception) {
                msg = "连不上：${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread { balanceText.text = msg }
        }
    }

    // ── 小工具 ──
    private fun toast(t: String) {
        android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun section(t: String? = null): TextView =
        TextView(this).apply {
            if (t != null) text = t
            textSize = 13f
            gravity = Gravity.START
            setPadding(0, dp(16), 0, dp(2))
        }

    private fun label(t: String): TextView =
        TextView(this).apply {
            text = t
            textSize = 13f
            setPadding(0, dp(14), 0, dp(4))
        }

    /** 一个带灰色说明的开关行 */
    private fun switchRow(
        title: String,
        sub: String,
        initial: Boolean = false,
        onChange: (Boolean) -> Unit,
    ): LinearLayout {
        val box =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(12), 0, dp(12))
            }
        val top =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        top.addView(
            TextView(this).apply {
                text = title
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        val sw =
            androidx.appcompat.widget.SwitchCompat(this).apply {
                isChecked = initial
            }
        top.addView(sw)
        box.addView(top)
        box.addView(
            TextView(this).apply {
                text = sub
                textSize = 12.5f
                setTextColor(0xFF757575.toInt())
                setPadding(0, dp(3), dp(8), 0)
            },
        )
        sw.setOnCheckedChangeListener { _, checked -> onChange(checked) }
        return box
    }

    @SuppressLint("SetTextI18n")
    private fun hint(t: String): TextView =
        TextView(this).apply {
            text = t
            textSize = 13f
            setPadding(0, dp(8), 0, dp(8))
            setTextColor(0xFF757575.toInt())
        }

    companion object {
        const val ADMIN_URL = "http://101.37.189.41:57896/admin"
    }
}
