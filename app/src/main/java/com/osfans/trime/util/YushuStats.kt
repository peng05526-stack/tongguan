/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 *
 * 输入字数统计：本地记账 + 分批上报 + 热词。
 *
 * 芃羽 2026-12-13 定的架构（全部采纳）：
 *   · 今日字数、近 7 天、累计字数 —— **全部本地存，0 服务器成本**
 *   · 「战胜全国 xx%」—— 不做
 *   · 今日热词 —— 服务器聚合全网词频，App 拉静态结果
 *   · 书籍对照 —— 本地写死字数表
 *
 * 隐私边界（写在这里，改代码的人先看这段）：
 *   · 字数统计只上传**数字**。
 *   · 热词会上传「词 + 次数」，但**不带上任何句子、上下文、时间戳**。
 *   · 热词可以在设置里关掉；关掉后完全不上传词。
 *   · 所有上传都在后台线程，绝不在按键路径上做 IO。
 */

package com.osfans.trime.util

import android.content.Context
import com.osfans.trime.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

object YushuStats {
    private const val PREF = "tongguan_stats"
    private const val K_ANON = "anon_id"
    private const val K_TOKEN = "token"
    private const val K_NAME = "name"
    private const val K_PENDING = "pending"
    private const val K_LOCAL = "local_total"
    private const val K_DAYS = "days" // {"2026-12-13": 651}
    private const val K_WORDS = "words" // {"姐妹": 12}
    private const val K_WORDS_ON = "words_on"
    private const val FLUSH_AT = 200
    private const val KEEP_DAYS = 30
    private const val KEEP_WORDS = 60

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "yushu-stats").apply { isDaemon = true }
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun anonId(c: Context): String {
        val p = prefs(c)
        p.getString(K_ANON, null)?.let { if (it.isNotBlank()) return it }
        val id = UUID.randomUUID().toString().replace("-", "").take(16)
        p.edit().putString(K_ANON, id).apply()
        return id
    }

    fun token(c: Context): String = prefs(c).getString(K_TOKEN, "") ?: ""

    fun name(c: Context): String = prefs(c).getString(K_NAME, "") ?: ""

    fun setLogin(
        c: Context,
        name: String,
        token: String,
    ) {
        prefs(c).edit().putString(K_NAME, name.trim()).putString(K_TOKEN, token.trim()).apply()
    }

    fun logout(c: Context) {
        prefs(c).edit().remove(K_NAME).remove(K_TOKEN).apply()
    }

    fun displayName(c: Context): String {
        val n = name(c)
        if (n.isNotBlank()) return n
        return "匿名·" + anonId(c).takeLast(4)
    }

    /** 是否参与热词统计（默认开）。 */
    fun wordsEnabled(c: Context): Boolean = prefs(c).getBoolean(K_WORDS_ON, true)

    fun setWordsEnabled(
        c: Context,
        on: Boolean,
    ) {
        prefs(c).edit().putBoolean(K_WORDS_ON, on).apply()
    }

    fun localTotal(c: Context): Long = prefs(c).getLong(K_LOCAL, 0L)

    fun pending(c: Context): Int = prefs(c).getInt(K_PENDING, 0)

    /** 今日已输入字数。 */
    fun todayCount(c: Context): Long = daysMap(c)[today()] ?: 0L

    /** 最近 N 天的每日字数，按日期升序。 */
    fun lastDays(
        c: Context,
        n: Int,
    ): List<Pair<String, Long>> {
        val map = daysMap(c)
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.DAY_OF_YEAR, -(n - 1))
        val out = ArrayList<Pair<String, Long>>(n)
        repeat(n) {
            val k = fmt.format(cal.time)
            out.add(k to (map[k] ?: 0L))
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return out
    }

    private fun daysMap(c: Context): Map<String, Long> {
        val raw = prefs(c).getString(K_DAYS, "") ?: ""
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val o = JSONObject(raw)
            val m = HashMap<String, Long>(o.length())
            o.keys().forEach { k -> m[k] = o.optLong(k) }
            m
        }.getOrDefault(emptyMap())
    }

    /** 记一次上屏：字数 + 词频。主线程只做内存/SP 累加，网络交给后台。 */
    fun add(
        c: Context,
        text: CharSequence?,
    ) {
        val n = countChars(text)
        if (n <= 0) return
        val p = prefs(c)
        val day = today()

        // 1) 总字数 + 今日 + 待上报
        val days = HashMap(daysMap(c))
        days[day] = (days[day] ?: 0L) + n
        if (days.size > KEEP_DAYS) {
            days.keys.sorted().drop(days.size - KEEP_DAYS).forEach { days.remove(it) }
        }
        val daysJson = JSONObject().apply { days.forEach { (k, v) -> put(k, v) } }.toString()

        val ed =
            p.edit()
                .putLong(K_LOCAL, p.getLong(K_LOCAL, 0L) + n)
                .putInt(K_PENDING, p.getInt(K_PENDING, 0) + n)
                .putString(K_DAYS, daysJson)

        // 2) 词频（只在开启时记）
        if (wordsEnabled(c) && text != null) {
            val w = normalizeWord(text.toString())
            if (w != null) {
                val words = wordsMap(c)
                words[w] = (words[w] ?: 0) + 1
                val trimmed =
                    if (words.size > KEEP_WORDS) {
                        words.entries.sortedByDescending { it.value }.take(KEEP_WORDS)
                            .associate { it.key to it.value }
                    } else {
                        words
                    }
                ed.putString(
                    K_WORDS,
                    JSONObject().apply { trimmed.forEach { (k, v) -> put(k, v) } }.toString(),
                )
            }
        }
        ed.apply()

        if (p.getInt(K_PENDING, 0) >= FLUSH_AT) flush(c)
    }

    private fun wordsMap(c: Context): HashMap<String, Int> {
        val raw = prefs(c).getString(K_WORDS, "") ?: ""
        if (raw.isBlank()) return HashMap()
        return runCatching {
            val o = JSONObject(raw)
            val m = HashMap<String, Int>(o.length())
            o.keys().forEach { k -> m[k] = o.optInt(k) }
            m
        }.getOrDefault(HashMap())
    }

    /**
     * 判断一段上屏内容能不能算作「一个词」。
     * 只收 2–6 个汉字、纯中文的片段 —— 单个字不算词，带标点/数字/英文的也不算。
     */
    private fun normalizeWord(s: String): String? {
        val t = s.trim()
        if (t.length !in 2..6) return null
        for (ch in t) {
            if (ch.code !in 0x4E00..0x9FFF) return null
        }
        return t
    }

    /** 把攒下的字数 + 词频报上去（后台线程）。 */
    fun flush(c: Context) {
        val app = c.applicationContext
        io.execute {
            val p = prefs(app)
            val pend = p.getInt(K_PENDING, 0)
            if (pend > 0) {
                val ok = runCatching { postCount(app, pend) }.getOrDefault(false)
                if (ok) {
                    val now = prefs(app).getInt(K_PENDING, 0)
                    prefs(app).edit().putInt(K_PENDING, (now - pend).coerceAtLeast(0)).apply()
                }
            }
            // 词频：报完就清空（服务端自己累加）
            if (wordsEnabled(app)) {
                val words = wordsMap(app)
                if (words.isNotEmpty()) {
                    val ok = runCatching { postWords(app, words) }.getOrDefault(false)
                    if (ok) prefs(app).edit().remove(K_WORDS).apply()
                }
            }
        }
    }

    private fun openPost(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8000
            readTimeout = 12000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("User-Agent", "tongguan-android")
        }

    private fun ident(c: Context, o: JSONObject) {
        val t = token(c)
        if (t.isNotBlank()) o.put("token", t) else o.put("anon", anonId(c))
    }

    private fun postCount(
        c: Context,
        delta: Int,
    ): Boolean {
        val conn = openPost(BuildConfig.YUSHU_HUB.trimEnd('/') + "/api/stats/report")
        val body = JSONObject().put("delta", delta).also { ident(c, it) }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        runCatching { conn.inputStream?.close() }
        conn.disconnect()
        return code in 200..299
    }

    private fun postWords(
        c: Context,
        words: Map<String, Int>,
    ): Boolean {
        val conn = openPost(BuildConfig.YUSHU_HUB.trimEnd('/') + "/api/stats/words")
        val arr = JSONObject().apply { words.forEach { (k, v) -> put(k, v) } }
        val body = JSONObject().put("words", arr).also { ident(c, it) }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        runCatching { conn.inputStream?.close() }
        conn.disconnect()
        return code in 200..299
    }

    /** 拉今日热词（后台线程）。 */
    fun fetchHotWords(): JSONArray? =
        runCatching {
            val conn =
                (URL(BuildConfig.YUSHU_HUB.trimEnd('/') + "/api/stats/hot").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 12000
                    setRequestProperty("User-Agent", "tongguan-android")
                }
            if (conn.responseCode != 200) {
                conn.disconnect()
                return null
            }
            val txt = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            JSONObject(txt).optJSONArray("words")
        }.getOrNull()

    /** 拉今日榜。 */
    fun fetchRank(): JSONObject? =
        runCatching {
            val conn =
                (URL(BuildConfig.YUSHU_HUB.trimEnd('/') + "/api/stats/rank").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 15000
                    setRequestProperty("User-Agent", "tongguan-android")
                }
            if (conn.responseCode != 200) {
                conn.disconnect()
                return null
            }
            val txt = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            JSONObject(txt)
        }.getOrNull()

    /**
     * 统计一段上屏文字里有多少「字」。按码点算（emoji 记 1），空白不算。
     */
    fun countChars(text: CharSequence?): Int {
        if (text.isNullOrEmpty()) return 0
        var n = 0
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            i += Character.charCount(cp)
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) n++
        }
        return n
    }

    // ---- 书籍对照表（本地写死，0 服务器成本）----
    // 字数是常见版本的约数，够用就行。
    private val BOOKS =
        listOf(
            30_000L to "《小王子》",
            70_000L to "《活着》",
            110_000L to "《动物庄园》",
            180_000L to "《围城》",
            260_000L to "《百年孤独》",
            300_000L to "《三体》",
            400_000L to "《白鹿原》",
            730_000L to "《红楼梦》",
            1_100_000L to "《战争与和平》",
            1_700_000L to "《追忆似水年华》",
            3_000_000L to "《冰与火之歌》",
            4_500_000L to "《哈利·波特》全七册",
        )

    /**
     * 累计字数对应的「征服了什么书」。
     * 返回 (书名, 相当于几遍)；字数太少时返回 null。
     */
    fun bookFor(total: Long): Pair<String, Double>? {
        var best: Pair<Long, String>? = null
        for ((n, t) in BOOKS) {
            if (total >= n) best = n to t
        }
        val b = best ?: return null
        return b.second to (total.toDouble() / b.first)
    }

    /** 305.49 万 这种写法。 */
    fun formatWan(n: Long): String =
        if (n >= 10_000) {
            val w = n / 10_000.0
            if (w >= 100) "%.0f 万".format(w) else "%.2f 万".format(w)
        } else {
            "$n"
        }
}
