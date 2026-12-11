/*
 * SPDX-FileCopyrightText: 2026 Yushu
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.util

import android.content.Context
import com.osfans.trime.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 女本位用字替换。
 *
 * 为什么需要：键盘打字走 Rime 引擎，候选上屏前会过 OpenCC 的 `nvbenwei.txt`，
 * 所以「嫌」出「慊」。但 **语音转文字和手写是直接 commitText 的**，绕过了那一层 ——
 * 于是说话打出来的仍然是「嫌」。
 *
 * 芃羽 2026-12-10 用语音输入时发现了这个：
 * 「你看我现在就是在用语音转文字，然后我读嫌弃它就是这个女字旁的。」
 *
 * ## 词表从哪来
 * 芃羽定的是「打包内置 + 自动拉取」：
 *   1. 包里带一份 `assets/shared/opencc/nvbenwei.txt` —— 没网也能用
 *   2. 启动时从中央站拉 `/api/review/final`（用字复议的已定案表），
 *      存成本地覆盖文件，以后优先用这份 —— 这样网页上定了新案，所有人自动同步
 *
 * 覆盖文件只增不减地替换：拉失败就继续用旧的，不会把词表弄空。
 */
object NvBenwei {
    /** 相对 assets/ 根目录（给 context.assets.open 用）。 */
    private const val ASSET = "shared/opencc/nvbenwei.txt"

    /**
     * 相对 [com.osfans.trime.core.data.DataManager.sharedDataDir]（= files/shared）的路径。
     * 2026-12-11：不能再复用 ASSET —— 那样会拼出 files/shared/**shared**/opencc/... 多一层，
     * 导致键盘读的那份永远没被更新（诊断截图铁证）。
     */
    private const val REL = "opencc/nvbenwei.txt"
    private const val OVERRIDE = "nvbenwei_override.txt"

    /** 中央站：只用来拿统一的词表（BuildConfig.YUSHU_HUB 是中央站，不是用户自己的同步服务器） */
    private const val CENTRAL_FINAL = "/api/review/final"

    /** 个人规则文件（自己改自己的，永不参与同步、永不被拉取覆盖）。 */
    private const val USER = "nvbenwei_user.txt"

    @Volatile
    private var table: Map<String, String>? = null

    @Volatile
    private var maxKeyLen: Int = 1

    @Volatile
    private var ctxRef: Context? = null

    /** 在 Application.onCreate 里调一次即可；不调也会在首次使用时自己加载。 */
    fun init(context: Context) {
        ctxRef = context.applicationContext
        if (table == null) {
            synchronized(this) {
                if (table == null) load(context.applicationContext)
            }
        }
    }

    private fun overrideFile(context: Context): File = File(context.filesDir, OVERRIDE)

    private fun parse(lines: Sequence<String>): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        lines.forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val parts = line.split('\t', ',').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2 && parts[0] != parts[1]) {
                map[parts[0]] = parts[1]
                if (parts[0].length > maxKeyLen) maxKeyLen = parts[0].length
            }
        }
        return map
    }

    private fun userFile(context: Context): File = File(context.filesDir, USER)

    /** 服务端那一层：拉下来的表，没有就用包里自带的。 */
    private fun serverTable(context: Context): Map<String, String> {
        var loaded: Map<String, String> = emptyMap()
        runCatching {
            val f = overrideFile(context)
            if (f.isFile && f.length() > 0) {
                loaded = parse(f.readLines(Charsets.UTF_8).asSequence())
            }
        }
        if (loaded.isEmpty()) {
            runCatching {
                context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).useLines { lines ->
                    loaded = parse(lines)
                }
            }
        }
        return loaded
    }

    /** 个人规则原始行（保留 `!` 前缀与顺序）。 */
    private fun userLines(context: Context): List<String> =
        runCatching {
            val f = userFile(context)
            if (!f.isFile) emptyList()
            else f.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        }.getOrElse { emptyList() }

    /**
     * 合并两层：服务端打底，个人规则覆盖。
     * `!原词\t改成` 表示「这条让位给同步」（保留个人写法但不生效）。
     */
    private fun merge(
        server: Map<String, String>,
        lines: List<String>,
    ): Map<String, String> {
        val merged = LinkedHashMap<String, String>()
        merged.putAll(server)
        lines.forEach { line ->
            val disabled = line.startsWith("!")
            val body = if (disabled) line.substring(1).trim() else line
            val parts = body.split('\t').map { it.trim() }
            if (parts.size < 2) return@forEach
            val from = parts[0]
            val to = parts[1]
            if (from.isEmpty() || to.isEmpty() || from == to) return@forEach
            if (disabled) {
                val sv = server[from]
                if (sv != null) merged[from] = sv else merged.remove(from)
            } else {
                merged[from] = to
            }
        }
        return merged
    }

    private fun load(context: Context) {
        val server = serverTable(context)
        val merged = merge(server, userLines(context))
        maxKeyLen = 1
        merged.keys.forEach { if (it.length > maxKeyLen) maxKeyLen = it.length }
        table = merged
    }

    /** 当前生效的表渲染成 OpenCC 文本词典（两列，TAB 分隔）。 */
    private fun mergedText(): String {
        val sb = StringBuilder()
        table?.forEach { (k, v) ->
            if (k.isNotEmpty() && v.isNotEmpty() && k != v) {
                sb.append(k).append('\t').append(v).append('\n')
            }
        }
        return sb.toString()
    }

    /** 现在有多少条替换规则（合并后） */
    fun size(): Int = table?.size ?: 0

    /** 统一词表（同步下来的那份）快照，给「自己的词表」页做输入时查重用。 */
    fun serverTableSnapshot(): Map<String, String> {
        val c = ctxRef ?: return emptyMap()
        return serverTable(c)
    }

    /** 服务端那层的条数。 */
    fun serverSize(context: Context): Int = serverTable(context).size

    /** 一条个人规则。 */
    data class UserRule(
        val from: String,
        val to: String,
        /** false = 让位给同步（文件里带 `!` 前缀） */
        val active: Boolean,
        /** 与服务端表同原词但改法不同 = 冲突 */
        val conflict: Boolean,
    )

    fun userRules(context: Context): List<UserRule> {
        val server = serverTable(context)
        val out = ArrayList<UserRule>()
        userLines(context).forEach { line ->
            val disabled = line.startsWith("!")
            val body = if (disabled) line.substring(1).trim() else line
            val parts = body.split('\t').map { it.trim() }
            if (parts.size < 2) return@forEach
            val sv = server[parts[0]]
            out.add(
                UserRule(
                    from = parts[0],
                    to = parts[1],
                    active = !disabled,
                    conflict = sv != null && sv != parts[1],
                ),
            )
        }
        return out
    }

    private fun writeUserLines(context: Context, lines: List<String>): Boolean =
        runCatching {
            val f = userFile(context)
            f.parentFile?.mkdirs()
            f.writeText(lines.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
            true
        }.getOrElse { false }

    /** 加/改一条个人规则（同原词覆盖）。 */
    fun addUserRule(context: Context, from: String, to: String): Boolean {
        val f = from.trim()
        val t = to.trim()
        if (f.isEmpty() || t.isEmpty() || f == t) return false
        val lines = userLines(context).filterNot { it.removePrefix("!").substringBefore('\t').trim() == f }
        return writeUserLines(context, lines + "$f\t$t")
    }

    fun removeUserRule(context: Context, from: String): Boolean {
        val lines = userLines(context).filterNot { it.removePrefix("!").substringBefore('\t').trim() == from }
        return writeUserLines(context, lines)
    }

    /** 个人规则与服务端冲突时，逐条选择让哪边生效。 */
    fun setUserRuleActive(context: Context, from: String, active: Boolean): Boolean {
        val lines = userLines(context).map { line ->
            val body = line.removePrefix("!")
            val key = body.substringBefore('\t').trim()
            if (key != from) line else if (active) body else "!$body"
        }
        return writeUserLines(context, lines)
    }

    /**
     * 个人规则改动后：重建内存表 + 写键盘的 OpenCC 词典 + 重新部署。
     * 和同步走的同一条落地路径，保证「键盘立刻认」。
     */
    fun applyUserChange(context: Context) {
        val ctx = context.applicationContext
        synchronized(this) {
            maxKeyLen = 1
            load(ctx)
        }
        runCatching {
            val dst = File(com.osfans.trime.core.data.DataManager.sharedDataDir, REL)
            dst.parentFile?.mkdirs()
            dst.writeText(mergedText(), Charsets.UTF_8)
            runCatching { com.osfans.trime.daemon.RimeDaemon.restartRime(fullCheck = true) }
        }
    }

    /**
     * 从中央站拉最新词表。后台线程调用，失败就静默返回 false（继续用旧的）。
     * 返回 true 表示词表变了。
     */
    fun refreshFromCentral(context: Context): Boolean {
        val base = BuildConfig.YUSHU_HUB.trimEnd('/')
        val token = BuildConfig.YUSHU_TOKEN
        if (base.isEmpty() || token.isEmpty()) return false

        val body =
            runCatching {
                val c = URL("$base$CENTRAL_FINAL").openConnection() as HttpURLConnection
                c.requestMethod = "GET"
                c.connectTimeout = 6000
                c.readTimeout = 10000
                c.setRequestProperty("X-Yushu-Token", token)
                c.setRequestProperty("User-Agent", "trime-yushu/1.0")
                if (c.responseCode != 200) {
                    c.disconnect()
                    return false
                }
                val t = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                c.disconnect()
                t
            }.getOrNull() ?: return false

        // 格式：{"ok":true,"count":9,"items":[{"from":"嫉","to":"愱",...}]}
        val pairs =
            runCatching {
                val arr = org.json.JSONObject(body).optJSONArray("items") ?: return false
                val sb = StringBuilder()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val from = o.optString("from").trim()
                    val to = o.optString("to").trim()
                    if (from.isEmpty() || to.isEmpty() || from == to) continue
                    sb.append(from).append('\t').append(to).append('\n')
                }
                sb.toString()
            }.getOrNull()

        if (pairs.isNullOrBlank()) return false

        return runCatching {
            val ctx = context.applicationContext
            val f = overrideFile(context)
            val old = if (f.isFile) f.readText(Charsets.UTF_8) else ""
            // 2026-12-11：服务端表先落盘（个人规则不动），再合并出「实际生效」的表。
            // 键盘那份要写的是**合并后**的结果，否则个人规则会被同步覆盖掉。
            f.writeText(pairs, Charsets.UTF_8)
            synchronized(this) {
                maxKeyLen = 1
                load(ctx)
            }
            val merged = mergedText()

            val sharedDst =
                File(com.osfans.trime.core.data.DataManager.sharedDataDir, REL)
            val sharedOld = if (sharedDst.isFile) sharedDst.readText(Charsets.UTF_8) else ""
            val changed = old != pairs || sharedOld != merged
            if (!changed) return false // 服务端没变、键盘那份也已一致，别白部署

            runCatching {
                // 2026-12-11 修：Rime 真正读 OpenCC 字典的是 DataManager.sharedDataDir（<extFiles>/shared），
                // 证据：data/opencc/OpenCCDictManager.kt 就是 File(DataManager.sharedDataDir, "opencc")。
                // 曾经写成 UserDataManager.userDataDir，多了一层 rime/，文件从没落到正确位置。
                // 另：REL = "opencc/nvbenwei.txt"，不能再带 "shared/" 前缀（会变成 shared/shared/...）。
                val dst = File(com.osfans.trime.core.data.DataManager.sharedDataDir, REL)
                dst.parentFile?.mkdirs()
                dst.writeText(merged, Charsets.UTF_8)
                // Rime 的 OpenCC 字典是**部署时**加载的，光写文件不生效，必须重新部署。
                runCatching {
                    com.osfans.trime.daemon.RimeDaemon.restartRime(fullCheck = true)
                }
            }
            recordFetch(context, size())
            true
        }.getOrDefault(false)
    }

    // ---- 给设置页看的词表状态（2026-12-11）----

    private val PREFS = "yushu_nvbenwei"

    /** 词表从哪来：联网更新的那份，还是包里自带的 */
    fun sourceLabel(context: Context): String {
        val f = overrideFile(context)
        return if (f.isFile && f.length() > 0) "联网更新" else "包里自带"
    }

    /** 上次成功联网更新的时刻（毫秒），0 = 从没成功过 */
    fun lastFetchAt(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("last_fetch", 0L)

    /** 上次拉到的条数 */
    fun lastFetchCount(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("last_count", 0)

    private fun recordFetch(
        context: Context,
        count: Int,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong("last_fetch", System.currentTimeMillis())
            .putInt("last_count", count)
            .apply()
    }

    /**
     * 把 text 里的女本位写法换掉。最长优先匹配，避免「妨」抢先吃掉两字词。
     */
    fun apply(text: String): String {
        val t = table ?: return text
        if (t.isEmpty() || text.isEmpty()) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            var matched = false
            var len = maxKeyLen
            while (len >= 1) {
                if (i + len <= text.length) {
                    val key = text.substring(i, i + len)
                    val rep = t[key]
                    if (rep != null) {
                        sb.append(rep)
                        i += len
                        matched = true
                        break
                    }
                }
                len--
            }
            if (!matched) {
                sb.append(text[i])
                i++
            }
        }
        return sb.toString()
    }
}
