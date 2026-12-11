// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 语音识别（按句增量定稿）：
 *  1. 说话时 zipformer-14M 流式识别，实时出字；
 *  2. 每说完一句（端点），立刻用 SenseVoice 把这一句定稿（准、带标点），
 *     定稿在独立线程做，不阻塞录音；
 *  3. 松手时只剩最后一句要定稿，所以几乎立刻出结果。
 */
class AsrEngine(private val context: Context) {
    private val streaming: OnlineRecognizer
    private var stream: OnlineStream? = null

    @Volatile private var offline: OfflineRecognizer? = null
    private var offlineLoading = false

    // 已定稿的句子：序号 -> 文本
    private val refinedText = ConcurrentHashMap<Int, String>()
    // 待定稿的音频段
    private class Segment(val seq: Int, val samples: FloatArray)
    private val queue = LinkedBlockingQueue<Segment>()
    private val workerAlive = AtomicBoolean(true)
    private var segSeq = 0
    private var segChunks = ArrayList<FloatArray>()
    private var segSamples = 0

    private val refineWorker =
        Thread {
            while (workerAlive.get()) {
                val seg = try {
                    queue.poll(200, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    null
                } ?: continue
                val text = decodeOffline(seg.samples)
                if (!text.isNullOrBlank()) refinedText[seg.seq] = text
            }
        }.apply {
            isDaemon = true
            start()
        }

    init {
        val streamConfig =
            OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig =
                    OnlineModelConfig(
                        transducer =
                            OnlineTransducerModelConfig(
                                encoder = "model/encoder-epoch-99-avg-1.int8.onnx",
                                decoder = "model/decoder-epoch-99-avg-1.onnx",
                                joiner = "model/joiner-epoch-99-avg-1.int8.onnx",
                            ),
                        tokens = "model/tokens.txt",
                        numThreads = 2,
                        debug = false,
                        provider = "cpu",
                        modelType = "zipformer",
                    ),
                endpointConfig =
                    EndpointConfig(
                        // 彤管：句子被切碎的主因是尾部静音门槛太短——中文句内停顿常到 0.8~1.2s，
                        // rule2 的 0.7s 一触发就切断，一句话被拆成好几段。rule2 抬到 1.0s；
                        // rule1 同步抬到 1.2s，保持「rule2 先触发、rule1 兜底」的原有关系。
                        // 多留的尾部静音在 commitSentence/decodeOffline 里会被 SilenceTrimmer 剪掉，
                        // 不会作为死气送进 SenseVoice，所以只会让切分更完整，不会拖慢识别。
                        rule1 = EndpointRule(false, 1.2f, 0.0f),
                        rule2 = EndpointRule(true, 1.0f, 0.0f),
                        // 最长段上限保持 20s：没有实测证据说明需要更短，按「没依据就保持原值」处理
                        rule3 = EndpointRule(false, 0.0f, 20.0f),
                    ),
                enableEndpoint = true,
                decodingMethod = "greedy_search",
                maxActivePaths = 4,
            )
        streaming = OnlineRecognizer(context.assets, streamConfig)
        Thread { ensureOffline() }.apply { isDaemon = true }.start()
    }

    private fun ensureOffline(): OfflineRecognizer? {
        offline?.let { return it }
        synchronized(this) {
            offline?.let { return it }
            if (offlineLoading) return null
            offlineLoading = true
            return runCatching {
                // 模型优先用下载到本地的（APK 里不再带），没有再回退到 assets
                val localModel = ModelStore.modelFile(context)
                val localTokens = ModelStore.tokensFile(context)
                val useLocal = localModel.exists() && localTokens.exists()
                val config =
                    OfflineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                        modelConfig =
                            OfflineModelConfig(
                                senseVoice =
                                    OfflineSenseVoiceModelConfig(
                                        model = if (useLocal) localModel.absolutePath else "model-sensevoice/model.int8.onnx",
                                        language = "zh",
                                        useInverseTextNormalization = true,
                                    ),
                                tokens = if (useLocal) localTokens.absolutePath else "model-sensevoice/tokens.txt",
                                numThreads = 2,
                                debug = false,
                                provider = "cpu",
                            ),
                    )
                OfflineRecognizer(if (useLocal) null else context.assets, config).also { offline = it }
            }.getOrNull().also { offlineLoading = false }
        }
    }

    fun start() {
        stream?.release()
        stream = streaming.createStream()
        refinedText.clear()
        queue.clear()
        segChunks = ArrayList()
        segSamples = 0
        segSeq = 0
    }

    fun accept(samples: FloatArray) {
        val s = stream ?: return
        s.acceptWaveform(samples, 16000)
        while (streaming.isReady(s)) streaming.decode(s)
        segChunks.add(samples)
        segSamples += samples.size
    }

    fun text(): String = stream?.let { streaming.getResult(it).text } ?: ""

    fun endpoint(): Boolean = stream?.let { streaming.isEndpoint(it) } ?: false

    /** 一句说完了：把这段音频丢给后台定稿，流式结果先顶上 */
    fun commitSentence() {
        val current = text().trim()
        val seq = segSeq++
        // 入队前先剪掉首尾静音：长静音会让 SenseVoice 把整段判成静音而漏字
        val audio = takeSegment()?.let { SilenceTrimmer.trimEnds(it) }
        if (audio != null && audio.size >= MIN_SEGMENT_SAMPLES) {
            queue.offer(Segment(seq, audio))
        }
        if (current.isNotEmpty()) refinedText.putIfAbsent(seq, current)
        stream?.let { streaming.reset(it) }
    }

    private fun takeSegment(): FloatArray? {
        if (segChunks.isEmpty()) return null
        val all = FloatArray(segSamples)
        var off = 0
        for (c in segChunks) {
            c.copyInto(all, off)
            off += c.size
        }
        segChunks = ArrayList()
        segSamples = 0
        return all
    }

    /** 把若干句拼成一段：前一句已有句末标点就直接接，否则补一个逗号；最后清理重复标点 */
    private fun joinSentences(parts: List<String>): String {
        val sb = StringBuilder()
        for (raw in parts) {
            val t = raw.trim().trimEnd('，', ',', '、')
            if (t.isEmpty()) continue
            if (sb.isEmpty()) {
                sb.append(t)
                continue
            }
            when (sb.last()) {
                '。', '！', '？', '!', '?', '；', ';', '：', ':' -> sb.append(t)
                else -> sb.append('，').append(t)
            }
        }
        var out =
            sb.toString()
                .replace(Regex("([，,、])\\1+"), "\$1")
                .replace(Regex("([。！？!?；;])[，,、]+"), "\$1")
        if (out.endsWith("，") || out.endsWith(",")) out = out.dropLast(1)
        return out.trim()
    }

    fun displayText(): String {
        val done = refinedText.entries.sortedBy { it.key }.map { it.value }
        val current = text().trim()
        val parts = if (current.isEmpty()) done else done + current
        return joinSentences(parts)
    }

    /** 结束：最后一句也定稿，然后按顺序拼接 */
    fun finish(): String {
        val s = stream
        var tailStreaming = ""
        if (s != null) {
            runCatching {
                s.inputFinished()
                while (streaming.isReady(s)) streaming.decode(s)
                tailStreaming = streaming.getResult(s).text.trim()
            }
            stream?.release()
            stream = null
        }
        val tailSeq = segSeq++
        // 尾巴同样先剪掉首尾静音再入队
        val tailAudio = takeSegment()?.let { SilenceTrimmer.trimEnds(it) }
        if (tailAudio != null && tailAudio.size >= MIN_SEGMENT_SAMPLES) {
            queue.offer(Segment(tailSeq, tailAudio))
        }
        if (tailStreaming.isNotEmpty()) refinedText.putIfAbsent(tailSeq, tailStreaming)

        // 等后台把剩下的段定稿（最多 6 秒），超时就用已有结果
        val deadline = System.currentTimeMillis() + 6000
        while (queue.isNotEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        if (queue.isNotEmpty()) {
            // 还堵着：把尾巴用流式兜底
            if (tailStreaming.isNotEmpty()) refinedText[tailSeq] = tailStreaming
        }
        return joinSentences(refinedText.entries.sortedBy { it.key }.map { it.value })
    }

    /** 用 SenseVoice 把一段音频识别出来 */
    private fun decodeOffline(samples: FloatArray): String? {
        // 送 SenseVoice 前再剪一次首尾静音（入队时已剪过，这里兜底其它来源的段，重复修剪是幂等的）。
        // 门槛按「修剪后」的长度算：150ms 以下才当空段。
        val trimmed = SilenceTrimmer.trimEnds(samples)
        if (trimmed.size < MIN_SEGMENT_SAMPLES) return null
        val recognizer = ensureOffline() ?: return null
        return runCatching {
            val os = recognizer.createStream()
            os.acceptWaveform(trimmed, 16000)
            recognizer.decode(os)
            val text = recognizer.getResult(os).text
            os.release()
            text.trim().ifEmpty { null }
        }.getOrNull()
    }

    fun release() {
        workerAlive.set(false)
        runCatching { stream?.release() }
        stream = null
        refinedText.clear()
        queue.clear()
    }

    /** 放弃当前会话：释放流与缓存，但不停定稿线程（单例复用） */
    fun cancel() {
        runCatching { stream?.release() }
        stream = null
        refinedText.clear()
        queue.clear()
        segChunks = ArrayList()
        segSamples = 0
    }

    private companion object {
        /**
         * 一条段的最小有效长度：150ms（16kHz 下 2400 样本）。
         *
         * 原来的 8000（0.5s）是按「修剪前」的段长定的：那时段里含着 VAD 触发的尾部静音，
         * 一段话基本都超过 0.5s。现在首尾静音被判段前剪掉，单字（如「人」）常只剩
         * 200~400ms，若仍按 8000 判，整个字会被当空段丢掉——正是「漏字」。
         * 2400 样本（150ms）比任何单个汉字/单词的有效时长都短，只用来挡纯静音段。
         */
        const val MIN_SEGMENT_SAMPLES = 2400
    }
}
