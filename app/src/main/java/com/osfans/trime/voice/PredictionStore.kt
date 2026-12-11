// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import com.osfans.trime.core.data.UserDataManager
import org.json.JSONObject
import java.io.File

/**
 * 「下一个词」预测：记录 上一个词 -> 下一个词 的转移次数，越用越准。
 *
 * 数据只存本地一个小 JSON（用户目录/yushu_predict.json），不依赖语料，
 * 也不需要重新部署；后续可以像 custom_phrase 一样参与多端同步。
 */
object PredictionStore {
    private const val FILE_NAME = "yushu_predict.json"
    private const val MAX_NEXT_PER_WORD = 8
    private const val MIN_COUNT_TO_SHOW = 1
    private const val MAX_WORD_LEN = 12

    private var table: MutableMap<String, MutableMap<String, Int>>? = null
    private var lastWord: String? = null
    private var dirty = false
    private var saveJob: Thread? = null

    private val lock = Any()

    private fun file(): File = File(UserDataManager.userDataDir, FILE_NAME)

    private fun load(): MutableMap<String, MutableMap<String, Int>> {
        synchronized(lock) { table?.let { return it } }
        val result = HashMap<String, MutableMap<String, Int>>()
        runCatching {
            val f = file()
            if (f.exists()) {
                val root = JSONObject(f.readText())
                for (prev in root.keys()) {
                    val nexts = root.optJSONObject(prev) ?: continue
                    val m = HashMap<String, Int>()
                    for (k in nexts.keys()) m[k] = nexts.optInt(k)
                    if (m.isNotEmpty()) result[prev] = m
                }
            }
        }
        synchronized(lock) {
            table?.let { return it }
            table = result
            return result
        }
    }

    private fun isLearnable(word: String): Boolean {
        if (word.isEmpty() || word.length > MAX_WORD_LEN) return false
        // 纯标点/数字不参与预测
        if (word.all { !Character.isLetterOrDigit(it) }) return false
        if (word.all { it.isDigit() }) return false
        return true
    }

    /** 每次上屏后调用：把「上一个词 -> 这次这个词」记一笔 */
    fun observe(word: String) {
        synchronized(lock) {
            val w = word.trim()
            if (!isLearnable(w)) {
                if (w.isNotEmpty() && w.all { !Character.isLetterOrDigit(it) }) lastWord = null
                return
            }
            val prev = lastWord
            lastWord = w
            if (prev == null || prev == w) return
            val t = load()
            val bucket = t.getOrPut(prev) { HashMap() }
            bucket[w] = (bucket[w] ?: 0) + 1
            if (bucket.size > MAX_NEXT_PER_WORD) {
                val keep = bucket.entries.sortedByDescending { it.value }.take(MAX_NEXT_PER_WORD)
                bucket.clear()
                keep.forEach { bucket[it.key] = it.value }
            }
            dirty = true
            scheduleSave()
        }
    }

    /** 根据「上一个词」给出下一个词的候选 */
    fun predict(limit: Int = 3): List<String> {
        synchronized(lock) {
            val prev = lastWord ?: return emptyList()
            val bucket = load()[prev] ?: return emptyList()
            return bucket.entries
                .filter { it.value >= MIN_COUNT_TO_SHOW }
                .sortedByDescending { it.value }
                .take(limit)
                .map { it.key }
        }
    }

    /** 切换输入框时重置上下文，避免跨场景乱猜 */
    fun resetContext() {
        synchronized(lock) {
            lastWord = null
        }
    }

    /** 预热：提前把预测表读进内存，避免首次上屏时在主线程做文件 IO */
    fun warmUp() {
        synchronized(lock) {
            load()
        }
    }

    private fun scheduleSave() {
        if (saveJob?.isAlive == true) return
        saveJob =
            Thread {
                Thread.sleep(2500)
                saveNow()
            }.apply {
                isDaemon = true
                start()
            }
    }

    fun saveNow() {
        val snapshot: Map<String, Map<String, Int>>
        synchronized(lock) {
            if (!dirty) return
            val t = table ?: return
            dirty = false
            snapshot = t.mapValues { entry -> HashMap(entry.value) }
        }
        runCatching {
            val root = JSONObject()
            for ((prev, bucket) in snapshot) {
                if (bucket.isEmpty()) continue
                val obj = JSONObject()
                for ((next, count) in bucket) obj.put(next, count)
                root.put(prev, obj)
            }
            val f = file()
            f.parentFile?.mkdirs()
            f.writeText(root.toString())
        }.onFailure {
            // 写盘失败就恢复脏标记，下次再试
            synchronized(lock) { dirty = true }
        }
    }
}
