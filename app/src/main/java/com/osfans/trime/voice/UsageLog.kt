// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 彤管：本地用量记账。
 *
 * 为什么不用服务端额度：MiniMax 的 `/v1/token_plan/remains` 只返回 general / video 且全为 0，
 * `/account/query_balance` 对本项目这把 key 也返回 0.00 —— 也就是说**没有可用的 ASR 额度接口**。
 * 所以这里自己记：每次语音识别/语序整理落一行 JSON，页面据此汇总次数、音频时长、耗时与成功率。
 *
 * 存储：`filesDir/yushu/usage.jsonl`（追加写，永不自动清理，符合「记录」定位）。
 */
object UsageLog {
    private const val DIR = "yushu"
    private const val FILE = "usage.jsonl"

    @Volatile
    private var dir: File? = null

    fun init(context: Context) {
        if (dir == null) dir = File(context.filesDir, DIR)
    }

    private fun logFile(context: Context): File {
        init(context)
        return File(dir ?: context.filesDir, FILE)
    }

    /** 一条记录 */
    data class Record(
        val ts: Long,
        val kind: String, // asr / polish
        val engine: String, // cloud / local
        val ok: Boolean,
        val seconds: Double,
        val chars: Int,
        val costMs: Long,
    )

    fun record(
        context: Context,
        kind: String,
        engine: String,
        ok: Boolean,
        seconds: Double = 0.0,
        chars: Int = 0,
        costMs: Long = 0,
    ) {
        runCatching {
            val o =
                JSONObject().apply {
                    put("ts", System.currentTimeMillis())
                    put("kind", kind)
                    put("engine", engine)
                    put("ok", ok)
                    put("sec", (seconds * 100).toLong() / 100.0)
                    put("chars", chars)
                    put("ms", costMs)
                }
            val f = logFile(context)
            f.parentFile?.mkdirs()
            f.appendText(o.toString() + "\n")
        }
    }

    fun readAll(context: Context): List<Record> {
        val f = logFile(context)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Record>()
        runCatching {
            f.forEachLine { line ->
                val s = line.trim()
                if (s.isEmpty()) return@forEachLine
                runCatching {
                    val o = JSONObject(s)
                    out.add(
                        Record(
                            ts = o.optLong("ts"),
                            kind = o.optString("kind", "asr"),
                            engine = o.optString("engine", "cloud"),
                            ok = o.optBoolean("ok", true),
                            seconds = o.optDouble("sec", 0.0),
                            chars = o.optInt("chars", 0),
                            costMs = o.optLong("ms", 0),
                        ),
                    )
                }
            }
        }
        return out.sortedByDescending { it.ts }
    }

    fun clear(context: Context) {
        runCatching { logFile(context).delete() }
    }

    /** 某段时间内的汇总 */
    data class Summary(
        val calls: Int = 0,
        val okCalls: Int = 0,
        val seconds: Double = 0.0,
        val chars: Int = 0,
        val avgCostMs: Long = 0,
    ) {
        val successRate: Int get() = if (calls == 0) 0 else okCalls * 100 / calls
        val avgSeconds: Double get() = if (calls == 0) 0.0 else seconds / calls
    }

    fun summarize(records: List<Record>, sinceMs: Long): Summary {
        val sel = records.filter { it.ts >= sinceMs && it.kind == "asr" }
        if (sel.isEmpty()) return Summary()
        return Summary(
            calls = sel.size,
            okCalls = sel.count { it.ok },
            seconds = sel.sumOf { it.seconds },
            chars = sel.sumOf { it.chars },
            avgCostMs = (sel.sumOf { it.costMs } / sel.size).toLong(),
        )
    }

    fun startOfToday(): Long {
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun daysAgo(days: Int): Long = startOfToday() - days.toLong() * 24 * 3600 * 1000

    fun formatTime(ts: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ts))

    fun formatSeconds(sec: Double): String =
        if (sec < 60) String.format(Locale.US, "%.1f 秒", sec)
        else String.format(Locale.US, "%d 分 %.0f 秒", (sec / 60).toInt(), sec % 60)
}
