// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import android.os.Handler
import android.os.Looper
import com.osfans.trime.core.data.UserDataManager
import com.osfans.trime.data.clip.ClipboardHelper
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 彤管：手机 → 服务器（Hub）的剪贴板推送。
 *
 * 之前只有「拉」没有「推」，所以手机上复制的东西永远到不了电脑。这里补上：
 *
 * - 用自增 id 做游标，增量推送，不会重复也不会漏（同毫秒多条也安全）；
 * - 推送失败就把游标停住，下次（新复制内容 / 打开面板 / 定时）自动续推，
 *   相当于一个本地离线队列，断网期间复制的内容联网后会补上去；
 * - 服务器按 id 去重（INSERT OR IGNORE），重复推送无副作用。
 */
object ClipboardSync {
    private const val TAG = "ClipboardSync"

    private const val CURSOR_FILE = "yushu_clip_cursor.txt"
    private const val BATCH = 100
    private const val DEBOUNCE_MS = 2000L
    private const val RETRY_MS = 3 * 60 * 1000L

    private val busy = AtomicBoolean(false)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val pulse = Runnable { kick() }

    @Volatile
    private var installed = false

    /** 最近一次推送结果，给面板显示用 */
    @Volatile
    var lastResult: String = ""
        private set

    /** 已推送到的本地 id */
    @Volatile
    var cursor: Int = -1
        private set

    fun install() {
        if (installed) return
        installed = true
        cursor = readCursor()
        // 有新剪贴内容就推（防抖：连续复制只发最后一次）
        ClipboardHelper.addOnUpdateListener {
            mainHandler.removeCallbacks(pulse)
            mainHandler.postDelayed(pulse, DEBOUNCE_MS)
        }
        // 兜底：定时补推，处理断网/进程重启后遗漏的部分
        mainHandler.postDelayed(pulse, 8000L)
        mainHandler.postDelayed(object : Runnable {
            override fun run() {
                mainHandler.postDelayed(this, RETRY_MS)
                kick()
            }
        }, RETRY_MS)
    }

    /** 立刻在后台推一次 */
    fun kick() {
        Thread({ pushOnce() }, "yushu-clip-push").apply { isDaemon = true }.start()
    }

    private fun cursorFile() = File(UserDataManager.userDataDir, CURSOR_FILE)

    private fun readCursor(): Int =
        runCatching { cursorFile().readText().trim().toInt() }.getOrDefault(0)

    private fun writeCursor(value: Int) {
        cursor = value
        runCatching {
            cursorFile().parentFile?.mkdirs()
            cursorFile().writeText(value.toString())
        }
    }

    private fun clipId(text: String, ts: Long): String {
        val d = MessageDigest.getInstance("SHA-1").digest("$text@$ts".toByteArray())
        val sb = StringBuilder("ph")
        for (b in d) sb.append(String.format("%02x", b))
        return sb.substring(0, 26)
    }

    /**
     * 把本地新增的剪贴记录推到服务器。返回 true 表示本轮至少成功推了一批。
     */
    fun pushOnce(): Boolean {
        if (!busy.compareAndSet(false, true)) return false
        try {
            // 数据库被清空/重装过：游标比最大 id 还大，说明本地已经对不上，从头来
            val maxLocal = runBlocking { ClipboardHelper.maxId() }
            if (cursor > maxLocal) writeCursor(0)
            if (maxLocal <= cursor) {
                lastResult = "没有新内容"
                return false
            }
            var pushedAny = false
            while (true) {
                val rows = runBlocking { ClipboardHelper.afterId(cursor, BATCH) }
                if (rows.isEmpty()) break
                val items = JSONArray()
                for (e in rows) {
                    val text = e.text
                    if (text.isBlank()) continue
                    items.put(
                        JSONObject().apply {
                            put("id", clipId(text, e.timestamp))
                            put("kind", "text")
                            put("text", text)
                            put("ts", e.timestamp)
                            put("source", "phone")
                            put("origin", "trime")
                        },
                    )
                }
                val lastId = rows.last().id
                if (items.length() == 0) {
                    writeCursor(lastId)
                    continue
                }
                if (!YushuSync.postClips(items)) {
                    // 推不上去：游标不动，下次重试（等于离线队列）
                    lastResult = "推送失败，稍后重试"
                    return pushedAny
                }
                writeCursor(lastId)
                lastResult = "已推送 ${items.length()} 条"
                pushedAny = true
                if (rows.size < BATCH) break
            }
            return pushedAny
        } catch (e: Throwable) {
            android.util.Log.w(TAG, "push failed: ${e.message}")
            lastResult = "推送异常：${e.message}"
            return false
        } finally {
            busy.set(false)
        }
    }
}
