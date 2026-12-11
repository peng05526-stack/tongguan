// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe
import kotlin.math.PI
import kotlin.math.sin

/**
 * 首尾静音修剪器的 JVM 单元测试（纯函数，不依赖 Android API）。
 *
 * 覆盖三种必需情形：
 *  1. 全静音段 → 返回空；
 *  2. 短词（约 300ms 有效音 + 首尾各约 1s 静音）→ 修剪后主体完整保留；
 *  3. 正常句 → 只去掉首尾静音。
 */
class SilenceTrimmerTest :
    BehaviorSpec({
        val sampleRate = 16000
        val guardMillis = 100
        val guardSamples = sampleRate * guardMillis / 1000 // 1600

        /** 440Hz 正弦，幅度 0.3（RMS ≈ 0.21，远高于底噪门限） */
        fun tone(millis: Int, amplitude: Float = 0.3f): FloatArray {
            val n = sampleRate * millis / 1000
            return FloatArray(n) { (amplitude * sin(2.0 * PI * 440.0 * it / sampleRate)).toFloat() }
        }

        /** 纯数字静音（全 0） */
        fun silence(millis: Int): FloatArray = FloatArray(sampleRate * millis / 1000)

        /** 带一点点底噪的静音（模拟麦克风自噪声，幅度 5e-4，低于绝对底噪门限 0.006） */
        fun noisySilence(millis: Int): FloatArray {
            val n = sampleRate * millis / 1000
            return FloatArray(n) { if (it % 2 == 0) 5e-4f else -5e-4f }
        }

        fun concat(vararg parts: FloatArray): FloatArray {
            val out = FloatArray(parts.sumOf { it.size })
            var off = 0
            for (p in parts) {
                p.copyInto(out, off)
                off += p.size
            }
            return out
        }

        given("一个全静音的片段") {
            `when`("整段都是数字静音") {
                val input = silence(1000)
                then("修剪结果为空") {
                    SilenceTrimmer.trimEnds(input).size shouldBe 0
                }
            }
            `when`("整段只有麦克风底噪") {
                val input = noisySilence(1500)
                then("修剪结果同样为空") {
                    SilenceTrimmer.trimEnds(input).size shouldBe 0
                }
            }
            `when`("入参是空数组") {
                then("修剪结果为空且不抛异常") {
                    SilenceTrimmer.trimEnds(FloatArray(0)).size shouldBe 0
                }
            }
        }

        given("一个短词：首尾各约 1s 静音 + 中间约 300ms 有效音") {
            val word = tone(300)
            val input = concat(silence(1000), word, silence(1000)) // 36800 样本
            val trimmed = SilenceTrimmer.trimEnds(input)

            then("主体（300ms 有效音）完整保留，一个样本都没少") {
                // 有效音起于 16000，止于 20800
                trimmed.size shouldBe word.size + 2 * guardSamples
                trimmed.copyOfRange(guardSamples, guardSamples + word.size).toList() shouldBe word.toList()
            }
            then("首尾静音只留 100ms 保护音") {
                trimmed.copyOfRange(0, guardSamples).all { it == 0f } shouldBe true
                trimmed.copyOfRange(guardSamples + word.size, trimmed.size).all { it == 0f } shouldBe true
            }
            then("修剪后长度仍高于 2400 样本的「空段」门槛") {
                (trimmed.size >= 2400) shouldBe true
            }
        }

        given("一个有正常句长的片段：首尾各 500ms 静音 + 1500ms 有效音") {
            val sentence = tone(1500)
            val input = concat(silence(500), sentence, silence(500)) // 40000 样本
            val trimmed = SilenceTrimmer.trimEnds(input)

            then("只去掉首尾静音，两侧各留 100ms 保护音") {
                trimmed.size shouldBe sentence.size + 2 * guardSamples
                trimmed.copyOfRange(guardSamples, guardSamples + sentence.size).toList() shouldBe sentence.toList()
            }
            then("比原始片段短，但保留全部有效音") {
                (trimmed.size < input.size) shouldBe true
                (trimmed.size >= sentence.size) shouldBe true
            }
        }

        given("一段没有任何静音的声音") {
            val input = tone(800)
            then("整段保留（原样返回）") {
                SilenceTrimmer.trimEnds(input).toList() shouldBe input.toList()
            }
        }

        given("保护音时长可配置") {
            val word = tone(300)
            val input = concat(silence(1000), word, silence(1000))
            then("保护音设为 0 时只留有效音本身") {
                val trimmed = SilenceTrimmer.trimEnds(input, guardMillis = 0)
                trimmed.size shouldBe word.size
                trimmed.toList() shouldBe word.toList()
            }
            then("保护音设为 200ms 时两侧各留 200ms") {
                val trimmed = SilenceTrimmer.trimEnds(input, guardMillis = 200)
                trimmed.size shouldBe word.size + 2 * (sampleRate * 200 / 1000)
            }
            then("非法参数被拒绝") {
                runCatching { SilenceTrimmer.trimEnds(input, sampleRate = 0) }.isFailure shouldBe true
                runCatching { SilenceTrimmer.trimEnds(input, guardMillis = -1) }.isFailure shouldBe true
            }
        }
    })
