/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 *
 * 每键耗时记录。为什么要有它：
 *   「浏览器里打字不卡、App 内 WebView 卡」查了三轮都是靠猜，没有数字。
 *   这里把输入法每个环节的耗时记下来，出问题时直接看数，不再猜。
 *
 * 只记最近 400 条，写进 filesDir/ime-perf.log，页面里能看也能清。
 */

package com.osfans.trime.util

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PerfTrace {
    private const val FILE = "ime-perf.log"
    private const val MAX = 400

    private val buf = ArrayDeque<String>()
    private val lock = Any()
    private var ctx: Context? = null
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun init(c: Context) {
        if (ctx == null) ctx = c.applicationContext
    }

    /** 记一条。name 是环节名，ms 是耗时。 */
    fun mark(
        name: String,
        ms: Long,
    ) {
        if (ms < 0) return
        val line = "${fmt.format(Date())}  $name  ${ms}ms"
        synchronized(lock) {
            buf.addLast(line)
            while (buf.size > MAX) buf.removeFirst()
        }
    }

    /** 计时代码块，返回块的结果 */
    inline fun <T> timed(
        name: String,
        block: () -> T,
    ): T {
        val t0 = System.nanoTime()
        try {
            return block()
        } finally {
            mark(name, (System.nanoTime() - t0) / 1_000_000)
        }
    }

    /** 只看超过阈值的（默认 8ms：一帧的预算约 16ms，超过就容易感觉出来） */
    fun dump(minMs: Long = 0): String {
        synchronized(lock) {
            if (buf.isEmpty()) return "还没有记录。\n\n去网页输入框里打几个字，再回来这里看。"
            val lines = buf.toList()
            val shown = if (minMs <= 0) lines else lines.filter { parseMs(it) >= minMs }
            val sb = StringBuilder()
            sb.append("共 ${lines.size} 条")
            if (minMs > 0) sb.append("，其中 ≥${minMs}ms 的 ${shown.size} 条")
            sb.append("\n\n")
            sb.append(shown.takeLast(120).joinToString("\n"))
            return sb.toString()
        }
    }

    private fun parseMs(line: String): Long =
        line.substringAfterLast(' ').removeSuffix("ms").toLongOrNull() ?: 0

    /** 汇总：按环节名统计次数与总耗时，找最贵的那个 */
    fun summary(): String {
        synchronized(lock) {
            if (buf.isEmpty()) return "还没有记录。"
            val agg = HashMap<String, Pair<Int, Long>>()
            buf.forEach { line ->
                val parts = line.split("  ")
                if (parts.size >= 3) {
                    val name = parts[1]
                    val ms = parts[2].removeSuffix("ms").toLongOrNull() ?: 0
                    val (c, t) = agg[name] ?: (0 to 0L)
                    agg[name] = (c + 1) to (t + ms)
                }
            }
            return agg.entries
                .sortedByDescending { it.value.second }
                .joinToString("\n") { (name, v) ->
                    "%-28s  %4d 次   总计 %5d ms   平均 %.1f ms".format(name, v.first, v.second, v.second.toDouble() / v.first)
                }
        }
    }

    /** 写进文件（分享/排查用） */
    fun writeFile(): File? {
        val c = ctx ?: return null
        return runCatching {
            val f = File(c.filesDir, FILE)
            f.writeText(summary() + "\n\n--- 明细 ---\n" + dump())
            f
        }.getOrNull()
    }

    fun clear() {
        synchronized(lock) { buf.clear() }
    }
}
