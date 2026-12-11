/*
 * SPDX-FileCopyrightText: 2026 Yushu
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.voice

import com.osfans.trime.core.data.UserDataManager
import java.io.File

/**
 * 把语音/手写说出来的**词**记进 Rime 的自定义短语库，让它下次成为候选。
 *
 * 为什么需要：
 * 键盘打的字走 Rime 引擎，选词时引擎会自己学习，所以打过的词下次有候选。
 * 但**语音和手写是直接 commitText 的**，完全不经过引擎 ——
 * 你对着手机说十遍同一个词，键盘打它还是没候选。
 *
 * 复用 NumberMemory 那套机制：写进 `custom_phrase.txt`（编码 = 文字本身），
 * 再让引擎部署一次，这个词就进候选池了。
 *
 * 只收「像词的东西」：2~6 个汉字、不含数字/字母/标点。
 * 整句话不记（那是句子不是词，记进去会污染候选）。
 * 上限 [MAX_ENTRIES] 条，超了就不再自动加，防止无限膨胀。
 */
object PhraseMemory {
    private const val CUSTOM_PHRASE = "custom_phrase.txt"
    private const val MAX_ENTRIES = 500
    private const val MIN_LEN = 2
    private const val MAX_LEN = 6

    /** 只认汉字，别的都不算「词」 */
    private fun isAllHan(s: String): Boolean =
        s.isNotEmpty() && s.all { it.code in 0x4E00..0x9FFF }

    /**
     * 判断这段文字值不值得记成词。
     * 返回 true 表示可以记。
     */
    fun worthLearning(text: String): Boolean {
        val t = text.trim()
        if (t.length < MIN_LEN || t.length > MAX_LEN) return false
        return isAllHan(t)
    }

    /**
     * 记一个词。返回 true 表示真的写入了新条目（调用方据此触发部署）。
     */
    fun learn(raw: String): Boolean {
        val text = raw.trim()
        if (!worthLearning(text)) return false
        return runCatching {
            val file = File(UserDataManager.userDataDir, CUSTOM_PHRASE)
            val content = if (file.exists()) file.readText() else ""
            // 已经有这个编码就不重复写
            if (content.lineSequence().any { line -> line.startsWith("$text\t") }) return false
            // 自动记的条目数上限
            val autoCount = content.lineSequence().count { it.contains("#auto") }
            if (autoCount >= MAX_ENTRIES) return false
            if (!file.exists()) {
                file.parentFile?.mkdirs()
                file.writeText(DEFAULT_HEADER + "\n")
            }
            file.appendText("$text\t$text\t0\t#auto\n")
            true
        }.getOrDefault(false)
    }

    private val DEFAULT_HEADER = """
        # Rime table
        # coding: utf-8
        #@/db_name	custom_phrase.txt
        #@/db_type	tabledb
        #
        # 彤管自动记忆的词（语音/手写说过的短词，可手工整理）
    """.trimIndent()
}
