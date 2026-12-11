// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.theme

import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 语枢：主题 yaml 里必须存在的两处改动，以及「设备副本不更新」的兜底关键字。
 *
 * 1. `handwriting` 预设键 —— 缺了主题会把键名当普通文字上屏（历史老坑）。
 * 2. 数字盘第一列的中文标点 `？` / `！`。
 *
 * 这些关键字同时被 [com.osfans.trime.core.data.DataManager] 的
 * `verifyDeployedThemes()` 用来判断设备上的主题副本是否过期。
 */
class ThemeHandwritingAndPunctuationTest :
    BehaviorSpec({
        val themes =
            listOf(
                "trime.yaml",
                "tongwenfeng.trime.yaml",
            )

        given("the built-in theme yaml files") {
            themes.forEach { name ->
                val file = File("src/main/assets/shared/$name")

                When("the $name file is inspected") {
                    then("it exists") {
                        file.isFile shouldBe true
                    }
                    then("it defines the handwriting preset key") {
                        val text = file.readText()
                        text.contains("handwriting: {label: \"✍\", send: FUNCTION, command: \"handwriting\"}") shouldBe true
                    }
                    then("it puts a handwriting key on a keyboard layout") {
                        file.readText().contains("click: handwriting") shouldBe true
                    }
                    then("it defines the full-width question mark on the number pad") {
                        file.readText().contains("click: '？'") shouldBe true
                    }
                    then("it defines the full-width exclamation mark on the number pad") {
                        file.readText().contains("click: '！'") shouldBe true
                    }
                    then("the number pad no longer uses the old brace/underscore symbols") {
                        val text = file.readText()
                        // 数字盘（number / 数字+）的第一列不再出现 {} 或 _
                        val numberLayout = ThemeTestSupport.numberKeyboardBlock(text)
                        numberLayout.isNotEmpty() shouldBe true
                        Regex("click:\\s*['\"]?[{}_]['\"]?\\s*[,}]").containsMatchIn(numberLayout) shouldBe false
                    }
                }
            }
        }
    })
