// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.handwriting

import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 手写识别器的 JVM 单元测试。
 *
 * 直接从 `src/main/assets/models/handwriting/` 读取打包进 APK 的模型文件，
 * 用真实笔画样本验证：
 *  1. 模型能被解析（字符数 > 3000）；
 *  2. 识别返回非空的 top-5；
 *  3. 目标字命中 top-5。
 */
class HandwritingRecognizerTest :
    BehaviorSpec({
        val assetsDir = File("src/main/assets/models/handwriting")
        val modelFile = File(assetsDir, "handwriting-zh_CN.model")

        given("the bundled handwriting model in assets") {
            `when`("the assets folder is inspected") {
                then("the model and both license files are present") {
                    modelFile.isFile shouldBe true
                    File(assetsDir, "COPYING").isFile shouldBe true
                    File(assetsDir, "ZINNIA-COPYING").isFile shouldBe true
                    File(assetsDir, "SOURCE.txt").isFile shouldBe true
                }
                then("the model is larger than 6 MB") {
                    modelFile.length() shouldBe modelFile.length()
                    (modelFile.length() > 6_000_000L) shouldBe true
                }
                then("SOURCE.txt records the model provenance") {
                    val source = File(assetsDir, "SOURCE.txt").readText()
                    source.contains("c652150e428ab1d7e64ba2a16eeb706349c34f0586ef034c564cee0c2c432cd9") shouldBe true
                    source.contains("LGPL") shouldBe true
                    source.contains("BSD-3-Clause") shouldBe true
                    source.startsWith("语枢输入法") shouldBe true
                }
            }

            `when`("the model is parsed") {
                val recognizer = ZinniaRecognizer.parse(modelFile.readBytes())
                then("the class count is larger than 3000") {
                    (recognizer.classCount > 3000) shouldBe true
                }
                then("the model carries the simplified Chinese single-character set") {
                    // 6,763 是 Tegaki v0.3 light 简中模型的类别数
                    recognizer.classCount shouldBe 6763
                }
            }
        }

        given("a parsed handwriting model") {
            val recognizer = ZinniaRecognizer.parse(modelFile.readBytes())

            // 真实笔画样本（1000x1000 坐标系下的折线，模拟真实运笔方向）。
            val one = listOf(
                listOf(
                    FloatPoint(100f, 500f),
                    FloatPoint(500f, 500f),
                    FloatPoint(900f, 500f),
                ),
            )
            val two = listOf(
                listOf(
                    FloatPoint(200f, 300f),
                    FloatPoint(500f, 300f),
                    FloatPoint(800f, 300f),
                ),
                listOf(
                    FloatPoint(100f, 700f),
                    FloatPoint(500f, 700f),
                    FloatPoint(900f, 700f),
                ),
            )
            val three = listOf(
                listOf(
                    FloatPoint(200f, 200f),
                    FloatPoint(500f, 200f),
                    FloatPoint(800f, 200f),
                ),
                listOf(
                    FloatPoint(250f, 500f),
                    FloatPoint(500f, 500f),
                    FloatPoint(750f, 500f),
                ),
                listOf(
                    FloatPoint(150f, 800f),
                    FloatPoint(500f, 800f),
                    FloatPoint(850f, 800f),
                ),
            )

            `when`("a single horizontal stroke is recognized") {
                val candidates = recognizer.recognize(one, 1000f, 1000f, 5)
                then("the result is not empty") {
                    candidates shouldHaveSize 5
                    candidates.all { it.text.isNotEmpty() } shouldBe true
                }
                then("the target character is in the top 5") {
                    candidates.map { it.text } shouldContain "一"
                }
            }

            `when`("two horizontal strokes are recognized") {
                val candidates = recognizer.recognize(two, 1000f, 1000f, 5)
                then("the result is not empty") {
                    candidates shouldHaveSize 5
                }
                then("the target character is in the top 5") {
                    candidates.map { it.text } shouldContain "二"
                }
            }

            `when`("three horizontal strokes are recognized") {
                val candidates = recognizer.recognize(three, 1000f, 1000f, 5)
                then("the target character is in the top 5") {
                    candidates.map { it.text } shouldContain "三"
                }
            }

            `when`("the strokes are normalized before recognition") {
                val direct = recognizer.recognize(two, 1000f, 1000f, 5)
                val normalized = recognizer.recognizeNormalized(two, 5)
                then("both routes find the target character") {
                    direct.map { it.text } shouldContain "二"
                    normalized.map { it.text } shouldContain "二"
                }
                then("the normalized route is independent of the canvas size") {
                    val scaled = two.map { stroke ->
                        stroke.map { FloatPoint(it.x * 0.5f + 200f, it.y * 0.5f + 100f) }
                    }
                    val scaledCandidates = recognizer.recognizeNormalized(scaled, 5)
                    scaledCandidates.map { it.text } shouldContain "二"
                }
            }

            `when`("the scores are inspected") {
                val candidates = recognizer.recognize(two, 1000f, 1000f, 16)
                then("the candidates are sorted by descending score") {
                    val scores = candidates.map { it.score }
                    scores.zipWithNext().all { (a, b) -> a >= b } shouldBe true
                }
                then("the scores are finite") {
                    candidates.all { it.score.isFinite() } shouldBe true
                }
            }

            `when`("malformed input is given") {
                then("an empty stroke list is rejected") {
                    runCatching { recognizer.recognize(emptyList(), 1000f, 1000f, 5) }
                        .isFailure shouldBe true
                }
                then("a zero width is rejected") {
                    runCatching { recognizer.recognize(two, 0f, 1000f, 5) }.isFailure shouldBe true
                }
                then("a non-finite coordinate is rejected") {
                    val broken = listOf(listOf(FloatPoint(Float.NaN, 1f)))
                    runCatching { recognizer.recognize(broken, 1000f, 1000f, 5) }
                        .isFailure shouldBe true
                }
                then("a corrupt model is rejected") {
                    runCatching { ZinniaRecognizer.parse(ByteArray(32)) }.isFailure shouldBe true
                }
            }
        }
    })
