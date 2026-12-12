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
    /** 主线程 Handler（查余量是后台线程，回来要切主线程） */
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private lateinit var statusText: TextView
    private lateinit var balanceText: TextView
    private lateinit var poolText: TextView
    private lateinit var queueText: TextView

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
        root.addView(label("自己的 API Key（填了就不走公共池，不限次数、不排队）"))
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

        // ── 公共体验池（芃羽 2026-12-13：不排队要让人看得见）──
        root.addView(section("公共体验池"))
        poolText =
            TextView(this).apply {
                text = "正在查余量…"
                textSize = 14f
                setPadding(0, dp(6), 0, dp(2))
            }
        root.addView(poolText)
        queueText =
            TextView(this).apply {
                text = ""
                textSize = 13f
                setTextColor(0xFF888888.toInt())
                setPadding(0, dp(2), 0, dp(6))
            }
        root.addView(queueText)
        root.addView(
            Button(this).apply {
                text = "刷新余量"
                setOnClickListener { fetchPool() }
            },
        )
        root.addView(
            hint(
                "公共池是站长自己的套餐，全站**同时只跑 1 路**，所以可能排队。\n" +
                    "每人每天 20 次，只算真正识别出结果的（失败不扣）。\n" +
                    "下面填了自己的 Key 就完全不走公共池 —— 不限次数、不排队。",
            ),
        )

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
        fetchPool()
    }

    /** 查公共池余量 + 排队情况（走 /api/voice/status）。 */
    private fun fetchPool() {
        poolText.text = "正在查余量…"
        Thread {
            val out =
                runCatching {
                    val base = com.osfans.trime.BuildConfig.YUSHU_HUB.trimEnd('/')
                    val anon = com.osfans.trime.util.YushuStats.anonId(this)
                    val tok = com.osfans.trime.util.YushuStats.token(this)
                    val q =
                        buildString {
                            append("?anon=").append(anon)
                            if (tok.isNotBlank()) append("&token=").append(tok)
                        }
                    val conn =
                        (java.net.URL("$base/api/voice/status$q").openConnection()
                            as java.net.HttpURLConnection).apply {
                            connectTimeout = 8000
                            readTimeout = 12000
                            requestMethod = "GET"
                        }
                    val body =
                        conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    org.json.JSONObject(body)
                }.getOrNull()

            main.post {
                if (out == null) {
                    poolText.text = "查不到余量（网络或服务器问题）"
                    queueText.text = ""
                    return@post
                }
                val limit = out.optInt("limit", 20)
                val used = out.optInt("used", 0)
                val remain = out.optInt("remain", limit)
                val pool = out.optJSONObject("pool")
                val closed = pool?.optBoolean("closed") ?: false
                val available = out.optBoolean("available", false)

                poolText.text =
                    when {
                        !available && closed ->
                            "今日公共体验额度已满。明天再来，或在下面填自己的 API Key。"
                        !available ->
                            "公共体验暂未开放。可以在下面填自己的 API Key 直接用。"
                        else ->
                            "今天还剩 $remain 次（已用 $used / $limit）"
                    }

                val ahead = out.optInt("ahead", 0)
                val eta = out.optInt("eta_seconds", 0)
                val pct = pool?.optInt("percent", 0) ?: 0
                val quota = pool?.optInt("quota", 0) ?: 0
                val sb = StringBuilder()
                if (ahead > 0) {
                    sb.append("当前排队 $ahead 位，预计等 $eta 秒")
                } else {
                    sb.append("现在没人排队，随时可用")
                }
                if (quota > 0) {
                    sb.append("　·　全站已用 $pct%")
                }
                queueText.text = sb.toString()
            }
        }.start()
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
