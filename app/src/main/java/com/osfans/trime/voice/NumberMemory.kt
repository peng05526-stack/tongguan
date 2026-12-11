// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import com.osfans.trime.core.data.UserDataManager
import java.io.File

/**
 * 常用号码自动记忆。
 *
 * 只记「能通过校验」的长号码，短数字（验证码）一律不记：
 *   手机号   11 位、1[3-9] 开头
 *   身份证   18 位、校验位算得通、生日合法
 *   银行卡   16–19 位、Luhn 通过
 * 记下来的方式：写进 Rime 的 custom_phrase.txt（编码 = 号码本身），
 * 配合 enable_completion 就能「打前几位补全整串」。
 */
object NumberMemory {
    private val PHONE = Regex("^1[3-9]\\d{9}$")
    private val ID_CARD = Regex("^\\d{17}[\\dXx]$")
    private const val CUSTOM_PHRASE = "custom_phrase.txt"

    private val ID_WEIGHTS = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
    private const val ID_CHECK = "10X98765432"

    /** 返回类型描述；不是可记忆号码则返回 null */
    fun classify(raw: String): String? {
        val text = raw.trim()
        if (text.length < 8 || text.length > 19) return null
        if (!text.all { it.isDigit() || it == 'X' || it == 'x' }) return null
        if (PHONE.matches(text)) return "手机号"
        if (ID_CARD.matches(text) && idCardValid(text)) return "身份证"
        if (text.length in 16..19 && text.all { it.isDigit() } && luhnValid(text)) return "银行卡"
        return null
    }

    private fun idCardValid(id: String): Boolean {
        val birth = id.substring(6, 14)
        val year = birth.substring(0, 4).toIntOrNull() ?: return false
        val month = birth.substring(4, 6).toIntOrNull() ?: return false
        val day = birth.substring(6, 8).toIntOrNull() ?: return false
        if (year !in 1900..2100 || month !in 1..12 || day !in 1..31) return false
        var sum = 0
        for (i in 0 until 17) sum += (id[i] - '0') * ID_WEIGHTS[i]
        return ID_CHECK[sum % 11] == id[17].uppercaseChar()
    }

    private fun luhnValid(number: String): Boolean {
        var sum = 0
        var double = false
        for (i in number.length - 1 downTo 0) {
            var digit = number[i] - '0'
            if (double) {
                digit *= 2
                if (digit > 9) digit -= 9
            }
            sum += digit
            double = !double
        }
        return sum % 10 == 0
    }

    /**
     * 记下这个号码。返回 true 表示写入了新条目（调用方据此触发部署）。
     */
    fun remember(raw: String): Boolean {
        val text = raw.trim()
        if (classify(text) == null) return false
        return runCatching {
            val file = File(UserDataManager.userDataDir, CUSTOM_PHRASE)
            val content = if (file.exists()) file.readText() else DEFAULT_HEADER
            // 已经记过（编码相同）就不再写
            if (content.lineSequence().any { line -> line.startsWith("$text\t") }) return false
            if (!file.exists()) {
                file.parentFile?.mkdirs()
                file.writeText(DEFAULT_HEADER + "\n")
            }
            file.appendText("$text\t$text\t0\n")
            true
        }.getOrDefault(false)
    }

    private val DEFAULT_HEADER = """
        # Rime table
        # coding: utf-8
        #@/db_name	custom_phrase.txt
        #@/db_type	tabledb
        #
        # 自动记忆的常用号码（彤管追加，可手工整理）
    """.trimIndent()
}
