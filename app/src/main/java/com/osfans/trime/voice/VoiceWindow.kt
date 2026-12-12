// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ui.main.YushuModelsActivity
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.util.NvBenwei
import org.kodein.di.DI
import org.kodein.di.instance
import splitties.dimensions.dp
import java.io.File

/**
 * 键盘区域内的语音页（替代原全屏黑底浮层）。
 * 长按空格 -> 键盘区域被本页替换，同一刻开始录音；
 * 松手不结束、继续收音；点红点 = 结束并上屏；点取消 = 丢弃回键盘。
 */
class VoiceWindow(di: DI) : BoardWindow.BarBoardWindow(di) {
    private val service: TrimeInputMethodService by instance()
    private val windowManager: BoardWindowManager by instance()
    private val scope: ThemeScope by instance()

    private val main = Handler(Looper.getMainLooper())
    private var asr: AsrEngine? = null
    private var recorder: AudioRecord? = null
    private var worker: Thread? = null
    @Volatile private var recording = false
    private var finished = false

    /** 彤管：录音原始 PCM（16bit 单声道），云端识别要用整段 */
    private val pcmChunks = ArrayList<ShortArray>()
    private var pcmTotal = 0

    /** 松手时模型可能还没加载完，记下这次结束请求 */
    private var stopRequested = false

    private lateinit var statusView: TextView
    private lateinit var transcriptView: TextView
    private lateinit var micButton: Button
    private lateinit var cancelBtn: Button
    private lateinit var downloadHintButton: Button

    override fun onCreateView(): View {
        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundColor(scope.colors.keyboardBackColor)
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setPadding(dp(24), dp(24), dp(24), dp(24))
            }

        statusView =
            TextView(context).apply {
                text = "正在加载离线模型…"
                setTextColor(0xFF98A2B3.toInt())
                textSize = 14f
                gravity = Gravity.CENTER
            }

        transcriptView =
            TextView(context).apply {
                text = ""
                setTextColor(scope.colors.keyTextColor)
                textSize = 22f
                gravity = Gravity.CENTER
                setPadding(0, dp(20), 0, dp(28))
                maxLines = 6
            }

        micButton =
            Button(context).apply {
                text = "●"
                textSize = 28f
                setTextColor(Color.WHITE)
                background =
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xFFEF4444.toInt())
                    }
                setOnClickListener { endAndDeliver() }
            }

        val hint =
            TextView(context).apply {
                text = "点红点结束，随后会做一次 AI 语序整理"
                setTextColor(0xFF7C8798.toInt())
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(0, dp(18), 0, dp(6))
            }

        cancelBtn =
            Button(context).apply {
                text = "取消"
                setTextColor(0xFF98A2B3.toInt())
                textSize = 15f
                background = null
                setOnClickListener { cancelAndClose() }
            }

        downloadHintButton =
            Button(context).apply {
                text = "去下载语音模型"
                setTextColor(0xFF1D9BF0.toInt())
                textSize = 15f
                background = null
                visibility = View.GONE
                setOnClickListener {
                    val intent =
                        android.content.Intent(context, YushuModelsActivity::class.java).apply {
                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    context.startActivity(intent)
                    cancelAndClose()
                }
            }

        root.addView(statusView)
        root.addView(transcriptView)
        root.addView(micButton, LinearLayout.LayoutParams(dp(96), dp(96)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        root.addView(hint)
        root.addView(downloadHintButton)
        root.addView(cancelBtn)
        return root
    }

    override fun onAttached() {
        VoiceTrigger.active = true
        // 彤管：松手不再结束语音——说话结束后再点一下红点才收尾
        VoiceTrigger.onLongPressRelease = null
        VoiceTrigger.onFinish = { endAndDeliver() }
        startListening()
    }

    override fun onDetached() {
        cleanup()
        VoiceTrigger.reset()
    }

    /**
     * 单次录音上限（毫秒）。
     *
     * 芃羽 2026-12-13：公共体验池是全站串行的，一段 15 秒的 WAV 是 480 KB，
     * 在 3 Mbps 的机器上要转发 1.3 秒；如果人人都录一分钟，队伍立刻堵死。
     * 15 秒既够说完整一句话，又保证一次往返在 2 秒内。
     */
    private val MAX_RECORD_MS = 15_000L

    /** 录音计时器（每秒跳一次，用来显示倒计时 + 到点自动停） */
    private var ticker: Runnable? = null
    private var recordStartAt = 0L

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private fun startListening() {
        Thread {
            // 彤管：云端开了就**不跑本地**（省电省 CPU），云端超时/失败时才回落本地。
            // 芃羽：「云端的开了，本地的就关了啊，云端的超时了再上本地的」
            // 三种模式：local 只跑本地；pool 走服务器公共池；own 用自己的 Key
            val mode = VoicePrefs.engineMode
            val cloud = when (mode) {
                "pool" -> true
                "own" -> CloudAsr.available()
                else -> false
            }
            val cloudMode = cloud

            if (cloudMode) {
                asr = null
                main.post {
                    statusView.text =
                        if (mode == "pool") "公共体验池 · 可能排队" else "云端识别 · 超时回落本地"
                    beginCapture()
                }
                return@Thread
            }

            // 本地模型没下载时，只要云端可用就照样能录，不再一刀切拦住。
            if (!ModelStore.isReady(context)) {
                if (cloud) {
                    main.post {
                        statusView.text = "云端识别（本地模型未下载）"
                        beginCapture()
                    }
                } else {
                    main.post {
                        statusView.text = "语音模型未下载，请到 设置 → 彤管 · 模型与词库 下载"
                        micButton.isEnabled = false
                        downloadHintButton.visibility = View.VISIBLE
                    }
                }
                return@Thread
            }
            val engine =
                runCatching { AsrHolder.get(context.applicationContext) }
                    .onFailure {
                        main.post {
                            if (cloud) {
                                statusView.text = "本地模型加载失败，改用云端"
                            } else {
                                statusView.text = "模型加载失败：${it.message}"
                                micButton.isEnabled = false
                            }
                        }
                    }.getOrNull()
            asr = engine
            main.post {
                statusView.text = if (cloud) "本地识别（云端可兜底）" else "本地识别"
                beginCapture()
            }
        }.start()
    }

    /** 每秒刷新倒计时；到 15 秒自动停止并发送。 */
    private fun startTicker() {
        stopTicker()
        recordStartAt = System.currentTimeMillis()
        val r =
            object : Runnable {
                override fun run() {
                    if (finished || !recording) return
                    val elapsed = System.currentTimeMillis() - recordStartAt
                    val leftMs = MAX_RECORD_MS - elapsed
                    if (leftMs <= 0) {
                        // 到点：自动结束并发送，不用用户松手
                        statusView.text = "够长了，正在识别…"
                        endAndDeliver()
                        return
                    }
                    val left = (leftMs + 999) / 1000
                    val base =
                        when (VoicePrefs.engineMode) {
                            "pool" -> "正在听…（公共池）"
                            "own" -> "正在听…（自己的 Key）"
                            else -> "正在听…"
                        }
                    statusView.text = "$base  剩 ${left} 秒"
                    main.postDelayed(this, 250)
                }
            }
        ticker = r
        main.post(r)
    }

    private fun stopTicker() {
        ticker?.let { main.removeCallbacks(it) }
        ticker = null
    }

    private fun beginCapture() {
        val engine = asr
        if (finished) return
        val minBuf =
            AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
            )
        val rec =
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, 6400),
            )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            statusView.text = "麦克风被占用，稍后再试"
            rec.release()
            return
        }
        recorder = rec
        engine?.start()
        pcmChunks.clear()
        pcmTotal = 0
        rec.startRecording()
        recording = true
        statusView.text =
            when (VoicePrefs.engineMode) {
                "pool" -> "正在听…（公共池）"
                "own" -> "正在听…（自己的 Key）"
                else -> "正在听…"
            }
        startTicker()
        if (stopRequested) {
            endAndDeliver()
            return
        }

        worker =
            Thread {
                val buf = ShortArray(1600)
                while (recording) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    // 彤管：留一份原始 PCM，结束时要发给云端
                    if (pcmTotal < MAX_SAMPLES) {
                        val keep = minOf(n, MAX_SAMPLES - pcmTotal)
                        pcmChunks.add(buf.copyOf(keep))
                        pcmTotal += keep
                    }
                    if (engine != null) {
                        val f = FloatArray(n) { buf[it] / 32768f }
                        engine.accept(f)
                        if (engine.endpoint()) engine.commitSentence()
                        val t = engine.displayText()
                        main.post { if (t.isNotEmpty()) transcriptView.text = t }
                    }
                }
                runCatching { rec.stop() }
                runCatching { rec.release() }
                recorder = null
            }.apply {
                isDaemon = true
                start()
            }
    }

    /** 结束并上屏（松手 / 点红点共用）。 */    fun endAndDeliver() {
        if (finished) return
        if (!recording) {
            // 模型还在加载就点了结束：记下来，开始录音后立刻收尾
            stopRequested = true
            statusView.text = "识别中…"
            return
        }
        recording = false
        stopTicker()
        statusView.text = "识别中…"
        micButton.isEnabled = false
        micButton.alpha = 0.4f
        cancelBtn.isEnabled = false
        Thread {
            runCatching { worker?.join(2500) }
            // 彤管：云端开了本地就没跑，localText 会是空的
            val localText = runCatching { asr?.finish() }.getOrNull().orEmpty().trim()
            runCatching { asr?.cancel() }
            asr = null

            val pcm = drainPcm()
            var recognized = localText
            val t0 = System.currentTimeMillis()
            var cloudUsed = false
            val engineMode = VoicePrefs.engineMode
            val cloudMode =
                when (engineMode) {
                    "pool" -> true
                    "own" -> CloudAsr.available()
                    else -> false
                }

            if (cloudMode && pcm.isNotEmpty()) {
                main.post { if (!finished) statusView.text = "云端识别中…" }
                val wav = File(context.cacheDir, "yushu_voice.wav")
                val cloud =
                    runCatching {
                        CloudAsr.writeWav(wav, pcm, SAMPLE_RATE)
                        if (engineMode == "pool") {
                            CloudAsr.transcribeViaPool(wav)
                        } else {
                            CloudAsr.transcribe(wav)
                        }
                    }.getOrNull().orEmpty().trim()
                runCatching { wav.delete() }
                if (cloud.isNotEmpty()) {
                    recognized = cloud
                    cloudUsed = true
                } else {
                    // 云端超时或失败 —— 这时才回落本地，把整段 PCM 重新喂一遍
                    main.post { if (!finished) statusView.text = "云端超时，本地识别中…" }
                    recognized = runLocalFallback(pcm)
                }
            }
            val asrMs = System.currentTimeMillis() - t0
            UsageLog.record(
                context = context,
                kind = "asr",
                engine = if (cloudUsed) "cloud" else "local",
                ok = recognized.isNotEmpty(),
                seconds = pcm.size.toDouble() / SAMPLE_RATE,
                chars = recognized.length,
                costMs = asrMs,
            )

            if (recognized.isEmpty()) {
                main.post {
                    if (finished) return@post
                    finished = true
                    goBackToKeyboard()
                }
                return@Thread
            }

            // 彤管：AI 整理默认关闭 —— 它是纯加时间的第二步网络请求（最坏 12s）。
            // 开了才等；不开就立刻上屏。这是「语音很慢」的主因。
            val polished =
                if (VoicePrefs.polishEnabled) {
                    main.post { if (!finished) statusView.text = "AI 整理中…" }
                    val p1 = System.currentTimeMillis()
                    val r = PolishClient.refine(recognized, STRENGTH)
                    UsageLog.record(
                        context = context,
                        kind = "polish",
                        engine = "cloud",
                        ok = r != null,
                        chars = recognized.length,
                        costMs = System.currentTimeMillis() - p1,
                    )
                    r
                } else {
                    null
                }

            main.post {
                if (finished) return@post
                finished = true
                goBackToKeyboard()
                // 彤管：语音绕过了 Rime 的 OpenCC 替换，这里补一层女本位用字
                val out = NvBenwei.apply(polished ?: recognized)
                service.commitText(out)
                // 彤管：语音不经过引擎，引擎不会学词 —— 手动把短词记进词库
                service.learnPhraseFromInput(out)
            }
        }.start()
    }

    /** 取出录到的整段 PCM（16k 单声道 16bit） */
    private fun drainPcm(): ShortArray {
        if (pcmTotal <= 0) return ShortArray(0)
        val all = ShortArray(pcmTotal)
        var off = 0
        for (c in pcmChunks) {
            val n = minOf(c.size, all.size - off)
            if (n <= 0) break
            c.copyInto(all, off, 0, n)
            off += n
        }
        pcmChunks.clear()
        pcmTotal = 0
        return all
    }

    private fun cancelAndClose() {
        stopTicker()
        if (finished) return
        finished = true
        recording = false
        runCatching { worker?.join(400) }
        runCatching { asr?.cancel() }
        asr = null
        pcmChunks.clear()
        pcmTotal = 0
        goBackToKeyboard()
    }

    /**
     * 云端超时/失败后的本地兜底：把已经录好的整段 PCM 重新喂给本地模型。
     *
     * 正常路径下云端开了就不加载本地模型（省电），所以这里要临时加载一次。
     * 模型没下载就返回空串 —— 调用方会当作「没识别出来」处理。
     */
    private fun runLocalFallback(pcm: ShortArray): String {
        if (pcm.isEmpty()) return ""
        if (!ModelStore.isReady(context)) return ""
        val engine = runCatching { AsrHolder.get(context.applicationContext) }.getOrNull() ?: return ""
        return runCatching {
            engine.start()
            // 分块喂，和录音时一样（1600 样本一块），避免一次性塞太多
            var i = 0
            while (i < pcm.size) {
                val n = minOf(1600, pcm.size - i)
                val f = FloatArray(n) { pcm[i + it] / 32768f }
                engine.accept(f)
                if (engine.endpoint()) engine.commitSentence()
                i += n
            }
            engine.finish().trim()
        }.getOrDefault("")
            .also { runCatching { engine.release() } }
    }

    private fun goBackToKeyboard() {
        windowManager.attachWindow(KeyboardWindow)
    }

    private fun cleanup() {
        finished = true
        recording = false
        runCatching { worker?.join(400) }
        runCatching { asr?.cancel() }
        asr = null
    }

    private companion object {
        const val SAMPLE_RATE = 16000

        /** 最多留 3 分钟音频（16k × 3min ≈ 5.7 MB），够用且不会把内存撑爆 */
        const val MAX_SAMPLES = SAMPLE_RATE * 180
        private const val STRENGTH = "light"
    }
}
