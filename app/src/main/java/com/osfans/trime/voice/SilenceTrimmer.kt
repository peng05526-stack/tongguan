// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import kotlin.math.sqrt

/**
 * 首尾静音修剪器（纯函数，不碰 Android API，可直接在 JVM 单测里跑）。
 *
 * 为什么要有它：录音开头/结尾的长静音会让 VAD 把一句话切成碎段，甚至让 SenseVoice
 * 把整段判成静音而漏字。识别前先剪掉首尾静音，切分与识别都会更稳。
 *
 * 做法：按 10ms 一帧算 RMS，门限取「整段峰值 RMS 的固定比例」与一个绝对底噪门限的较大者；
 * 找到第一个与最后一个「有声音」的帧，再向两侧各放 [guardMillis]（默认 100ms）的保护音。
 * 保护音是必须的：塞音/擦音（b/p/d/t/s/x…）的起始能量很低，贴着能量边界切会把字头字尾削掉。
 */
object SilenceTrimmer {
    /** 采样率：AudioRecord 与 sherpa-onnx 都是 16kHz 单声道 */
    const val SAMPLE_RATE = 16000

    /** 两侧保护音时长（毫秒） */
    const val GUARD_MILLIS = 100

    /** 能量统计窗口（毫秒） */
    private const val FRAME_MILLIS = 10

    /** 绝对底噪门限（RMS，约 -44 dBFS）：麦克风底噪与 16bit 量化噪声都在它之下 */
    private const val ABSOLUTE_RMS_FLOOR = 0.006f

    /** 相对整段峰值 RMS 的比例，低于它的帧当静音 */
    private const val RELATIVE_RMS_TO_PEAK = 0.12f

    private val EMPTY = FloatArray(0)

    /**
     * 剪掉 [samples] 首尾的静音，返回新的（可能更短的）数组。
     *
     * - 全静音（或整段能量低于绝对底噪门限）→ 返回空数组；
     * - 整段都有声音 → 原样返回入参；
     * - 其它情况 → 返回「首个有声帧 - 保护音」到「末个有声帧 + 保护音」的那一段（会 clamp 到入参范围）。
     */
    fun trimEnds(
        samples: FloatArray,
        sampleRate: Int = SAMPLE_RATE,
        guardMillis: Int = GUARD_MILLIS,
    ): FloatArray {
        require(sampleRate > 0) { "sampleRate must be positive: $sampleRate" }
        require(guardMillis >= 0) { "guardMillis must not be negative: $guardMillis" }
        if (samples.isEmpty()) return EMPTY

        val frameSize = maxOf(1, sampleRate * FRAME_MILLIS / 1000)
        val frames = frameRms(samples, frameSize)
        var peak = 0f
        for (rms in frames) if (rms > peak) peak = rms
        if (peak < ABSOLUTE_RMS_FLOOR) return EMPTY

        val threshold = maxOf(ABSOLUTE_RMS_FLOOR, peak * RELATIVE_RMS_TO_PEAK)
        var firstVoice = -1
        var lastVoice = -1
        for (i in frames.indices) {
            if (frames[i] >= threshold) {
                if (firstVoice < 0) firstVoice = i
                lastVoice = i
            }
        }
        if (firstVoice < 0) return EMPTY

        val guard = sampleRate * guardMillis / 1000
        val start = (firstVoice * frameSize - guard).coerceAtLeast(0)
        val end = ((lastVoice + 1) * frameSize + guard).coerceAtMost(samples.size)
        if (start <= 0 && end >= samples.size) return samples
        return samples.copyOfRange(start, end)
    }

    /** 逐帧 RMS；最后一帧允许不足 [frameSize] 个样本 */
    private fun frameRms(samples: FloatArray, frameSize: Int): FloatArray {
        val count = (samples.size + frameSize - 1) / frameSize
        val out = FloatArray(count)
        for (i in 0 until count) {
            val from = i * frameSize
            val to = minOf(from + frameSize, samples.size)
            var sum = 0.0
            for (j in from until to) {
                val v = samples[j].toDouble()
                sum += v * v
            }
            out[i] = sqrt(sum / (to - from)).toFloat()
        }
        return out
    }
}
