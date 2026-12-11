// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ui.main

import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.core.data.DataManager
import kotlinx.coroutines.runBlocking
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.voice.ModelStore
import java.io.File

/**
 * 彤管 · 模型与词库
 *
 * 两个手动安装/下载项，都带进度：
 *  - 雾凇拼音词库（内置在 APK，点「安装」走 DataManager.sync 拷到外部目录）
 *  - SenseVoice 语音模型（228MB，点「下载」走 ModelStore.ensure）
 * 不偷偷自动跑，用户点了才动。
 */
class YushuModelsActivity : AppCompatActivity() {
    private lateinit var dictStatus: TextView
    private lateinit var dictProgress: ProgressBar
    private lateinit var dictPercent: TextView
    private lateinit var dictButton: Button

    private lateinit var modelStatus: TextView
    private lateinit var modelProgress: ProgressBar
    private lateinit var modelPercent: TextView
    private lateinit var modelButton: Button

    private val dictMarker = File(DataManager.sharedDataDir, "rime_ice.dict.yaml")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "彤管 · 模型与词库"
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }
        root.addView(buildDictCard())
        root.addView(buildModelCard())
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refreshDictState()
        refreshModelState()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildDictCard(): ViewGroup {
        val card = card()
        val title =
            TextView(this).apply {
                text = "雾凇拼音词库"
                textSize = 17f
                setTextColor(0xFF1F2937.toInt())
                setPadding(0, 0, 0, dp(4))
            }
        val size =
            TextView(this).apply {
                text = "约 44MB，内置在输入法安装包内"
                textSize = 13f
                setTextColor(0xFF6B7280.toInt())
                setPadding(0, 0, 0, dp(10))
            }
        dictStatus =
            TextView(this).apply {
                text = "未安装"
                textSize = 14f
                setTextColor(0xFF374151.toInt())
            }
        dictProgress =
            ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = false
                max = 100
                progress = 0
                layoutParams =
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply {
                        setMargins(0, dp(8), 0, dp(8))
                    }
            }
        dictPercent =
            TextView(this).apply {
                text = ""
                textSize = 13f
                setTextColor(0xFF6B7280.toInt())
            }
        dictButton =
            Button(this).apply {
                text = "安装"
                setOnClickListener { installDict() }
            }
        card.addView(title)
        card.addView(size)
        card.addView(dictStatus)
        card.addView(dictProgress)
        card.addView(dictPercent)
        card.addView(dictButton)
        return card
    }

    private fun buildModelCard(): ViewGroup {
        val card = card()
        val title =
            TextView(this).apply {
                text = "SenseVoice 语音模型"
                textSize = 17f
                setTextColor(0xFF1F2937.toInt())
                setPadding(0, 0, 0, dp(4))
            }
        val size =
            TextView(this).apply {
                text = "约 228MB，首次需联网下载"
                textSize = 13f
                setTextColor(0xFF6B7280.toInt())
                setPadding(0, 0, 0, dp(10))
            }
        modelStatus =
            TextView(this).apply {
                text = "未下载"
                textSize = 14f
                setTextColor(0xFF374151.toInt())
            }
        modelProgress =
            ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = false
                max = 100
                progress = 0
                layoutParams =
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply {
                        setMargins(0, dp(8), 0, dp(8))
                    }
            }
        modelPercent =
            TextView(this).apply {
                text = ""
                textSize = 13f
                setTextColor(0xFF6B7280.toInt())
            }
        modelButton =
            Button(this).apply {
                text = "下载"
                setOnClickListener { downloadModel() }
            }
        card.addView(title)
        card.addView(size)
        card.addView(modelStatus)
        card.addView(modelProgress)
        card.addView(modelPercent)
        card.addView(modelButton)
        return card
    }

    private fun card(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF3F4F6.toInt())
            val pad = dp(16)
            setPadding(pad, pad, pad, pad)
            layoutParams =
                LinearLayout
                    .LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(16) }
        }

    // ---- 词库 ----

    private fun isDictInstalled() = dictMarker.exists()

    private fun refreshDictState() {
        if (dictButton.isEnabled) return // 安装中不要覆盖
        if (isDictInstalled()) {
            dictStatus.text = "已安装"
            dictProgress.progress = 100
            dictPercent.text = ""
            dictButton.text = "重新安装"
            dictButton.isEnabled = true
        } else {
            dictStatus.text = "未安装"
            dictProgress.progress = 0
            dictPercent.text = ""
            dictButton.text = "安装"
            dictButton.isEnabled = true
        }
    }

    private fun installDict() {
        dictButton.isEnabled = false
        dictStatus.text = "安装中 0%"
        dictProgress.progress = 0
        dictPercent.text = "0%"
        Thread {
            runCatching {
                DataManager.sync { done, total ->
                    val pct = if (total > 0) (done * 100 / total) else 0
                    runOnUiThread {
                        dictStatus.text = "安装中 $pct%"
                        dictProgress.progress = pct
                        dictPercent.text = "$pct% ($done/$total)"
                    }
                }
            }.onFailure {
                runOnUiThread {
                    dictStatus.text = "安装失败：${it.message}"
                    dictButton.isEnabled = true
                }
                return@Thread
            }
            // 部署，让 Rime 重新加载词库
            runCatching {
                val session = RimeDaemon.createSession("yushu-models")
                kotlinx.coroutines.runBlocking {
                    session.runOnReady { deploy() }
                }
            }
            runOnUiThread {
                refreshDictState()
            }
        }.apply { isDaemon = true }.start()
    }

    // ---- 语音模型 ----

    private fun refreshModelState() {
        if (modelButton.isEnabled) return // 下载中不要覆盖
        if (ModelStore.isReady(this)) {
            modelStatus.text = "已就绪"
            modelProgress.progress = 100
            modelPercent.text = ""
            modelButton.text = "重新下载"
            modelButton.isEnabled = true
        } else {
            modelStatus.text = "未下载"
            modelProgress.progress = 0
            modelPercent.text = ""
            modelButton.text = "下载"
            modelButton.isEnabled = true
        }
    }

    private fun downloadModel() {
        modelButton.isEnabled = false
        modelStatus.text = "下载中 0%"
        modelProgress.progress = 0
        modelPercent.text = "0%"
        Thread {
            val ok =
                runCatching {
                    ModelStore.ensure(this) { pct ->
                        runOnUiThread {
                            val text = if (pct >= 0) "下载中 $pct%" else "下载中…"
                            modelStatus.text = text
                            if (pct >= 0) {
                                modelProgress.progress = pct
                                modelPercent.text = "$pct%"
                            } else {
                                modelProgress.isIndeterminate = true
                            }
                        }
                    }
                }.getOrDefault(false)
            runOnUiThread {
                modelProgress.isIndeterminate = false
                if (ok) {
                    refreshModelState()
                } else {
                    modelStatus.text = "下载失败：请检查网络或存储空间"
                    modelButton.isEnabled = true
                }
            }
        }.apply { isDaemon = true }.start()
    }
}
