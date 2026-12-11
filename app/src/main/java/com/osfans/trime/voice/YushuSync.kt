// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import com.osfans.trime.BuildConfig
import com.osfans.trime.core.data.UserDataManager
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * 彤管同步：把手机上的「预测表」和「常用短语」推到服务器，也把别处（电脑/另一台手机）改的拉回来合并。
 *
 * - 预测表：按词对次数**相加合并**，所以两边都学过的会更准；
 * - 常用短语：按行合并，缺的补上。
 *
 * 地址与令牌在构建时写入 BuildConfig（个人自用包）。
 */
object YushuSync {
    private const val TAG = "YushuSync"
    // 彤管：词频/剪贴板走**用户自己填的服务器**（HubConfig），不再用打包时写死的地址。
    // 没配置就抛异常，调用方的 runCatching 会把它变成「同步失败/跳过」，等于完全关闭。
    // 中央站（BuildConfig.YUSHU_HUB）只留给「统一女本位词表」、用字复议、媎文资料。
    private val baseUrl: String get() = HubConfig.url.trimEnd('/')
    private val token: String get() = HubConfig.token

    private const val PATH_PREDICT = "yushu/predict.json"
    private const val PATH_PHRASE = "yushu/custom_phrase.txt"

    private var lastSyncAt = 0L
    private var running = false

    private fun sha1(bytes: ByteArray): String {
        val d = MessageDigest.getInstance("SHA-1").digest(bytes)
        val sb = StringBuilder()
        for (b in d) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    private fun open(path: String, method: String): HttpURLConnection {
        // 没填自己的服务器就完全不联网（默认状态）。词频/剪贴板只留本机。
        if (!HubConfig.ready()) throw IllegalStateException("未配置同步服务器")
        val c = URL("$baseUrl$path").openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 8000
        c.readTimeout = 15000
        c.setRequestProperty("X-Yushu-Token", token)
        c.setRequestProperty("User-Agent", "trime-yushu/1.0")
        return c
    }

    private fun put(remotePath: String, bytes: ByteArray): Boolean =
        runCatching {
            val c = open("/api/rime/file?path=" + URLEncoder.encode(remotePath, "UTF-8"), "PUT")
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.outputStream.use { it.write(bytes) }
            val ok = c.responseCode == 200
            c.disconnect()
            ok
        }.getOrDefault(false)

    private fun get(remotePath: String): ByteArray? =
        runCatching {
            val c = open("/api/rime/file?path=" + URLEncoder.encode(remotePath, "UTF-8"), "GET")
            if (c.responseCode != 200) {
                c.disconnect()
                return null
            }
            val bytes = c.inputStream.use { it.readBytes() }
            c.disconnect()
            bytes
        }.getOrNull()

    private fun index(): Map<String, String> =
        runCatching {
            val c = open("/api/rime/index", "GET")
            if (c.responseCode != 200) {
                c.disconnect()
                return emptyMap()
            }
            val text = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val obj = JSONObject(text)
            val arr = obj.optJSONArray("files") ?: return emptyMap()
            val m = HashMap<String, String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                m[o.optString("path")] = o.optString("sha1")
            }
            m
        }.getOrDefault(emptyMap())

    /** 合并两份预测表：同词对次数相加，取各自较大的那侧 */
    private fun mergePredict(localBytes: ByteArray?, remoteBytes: ByteArray): JSONObject {
        val merged = JSONObject()
        fun absorb(b: ByteArray?) {
            if (b == null || b.isEmpty()) return
            val o = runCatching { JSONObject(String(b, Charsets.UTF_8)) }.getOrNull() ?: return
            for (prev in o.keys()) {
                val bucket = o.optJSONObject(prev) ?: continue
                val target = merged.optJSONObject(prev) ?: JSONObject().also { merged.put(prev, it) }
                for (next in bucket.keys()) {
                    target.put(next, target.optInt(next) + bucket.optInt(next))
                }
            }
        }
        absorb(remoteBytes)
        absorb(localBytes)
        return merged
    }

    private fun mergePhrase(local: File, remoteBytes: ByteArray) {
        val localText = if (local.exists()) local.readText() else ""
        val have = localText.lineSequence().filter { it.isNotBlank() }.map { it.substringBefore('\t') }.toHashSet()
        val add =
            String(remoteBytes, Charsets.UTF_8).lineSequence()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .filter { it.substringBefore('\t') !in have }
                .toList()
        if (add.isEmpty()) return
        local.parentFile?.mkdirs()
        local.appendText(add.joinToString("\n", postfix = "\n"))
    }

    /**
     * 做一次同步（后台线程调用）。返回 true 表示有更新。
     */
    fun syncOnce(force: Boolean = false): Boolean {
        if (running) return false
        val now = System.currentTimeMillis()
        if (!force && now - lastSyncAt < 5 * 60 * 1000L) return false
        running = true
        lastSyncAt = now
        var changed = false
        try {
            val dir = UserDataManager.userDataDir
            val predict = File(dir, "yushu_predict.json")
            val phrase = File(dir, "custom_phrase.txt")

            // 1) 先上传本地
            if (predict.exists() && predict.length() > 2) put(PATH_PREDICT, predict.readBytes())
            if (phrase.exists() && phrase.length() > 2) put(PATH_PHRASE, phrase.readBytes())

            // 2) 再看远端有没有更新的
            val idx = index()
            idx[PATH_PREDICT]?.let { remoteSha ->
                val localBytes = if (predict.exists()) predict.readBytes() else null
                if (localBytes == null || sha1(localBytes) != remoteSha) {
                    get(PATH_PREDICT)?.let { remote ->
                        val merged = mergePredict(localBytes, remote)
                        val text = merged.toString()
                        if (text != String(localBytes ?: ByteArray(0), Charsets.UTF_8)) {
                            predict.parentFile?.mkdirs()
                            predict.writeText(text)
                            changed = true
                        }
                    }
                }
            }
            idx[PATH_PHRASE]?.let {
                get(PATH_PHRASE)?.let { remote -> mergePhrase(phrase, remote) }
            }
        } catch (e: Throwable) {
            android.util.Log.w(TAG, "sync failed: ${e.message}")
        } finally {
            running = false
        }
        return changed
    }

    /**
     * 拉取电脑那边的词频快照（rime_ice.userdb.txt），放进 Rime 的 sync 目录。
     * 之后调用 RimeApi.syncUserData() 就会把它合并进本机用户词典。
     * 返回 true 表示有新的快照需要合并。
     */
    fun pullUserdbSnapshot(): Boolean {
        val dir = UserDataManager.userDataDir
        val installationId = readInstallationId(dir) ?: return false
        val idx = index()
        val targets = idx.keys.filter { it.endsWith("rime_ice.userdb.txt") }
        if (targets.isEmpty()) return false
        var changed = false
        for (remotePath in targets) {
            val bytes = get(remotePath) ?: continue
            val local = File(dir, "sync/$installationId/rime_ice.userdb.txt")
            val same = local.exists() && runCatching { sha1(local.readBytes()) == sha1(bytes) }.getOrDefault(false)
            if (same) continue
            local.parentFile?.mkdirs()
            local.writeBytes(bytes)
            changed = true
        }
        return changed
    }

    private fun readInstallationId(dir: File): String? {
        return runCatching {
            val f = File(dir, "installation.yaml")
            if (!f.exists()) return null
            f.readLines().firstOrNull { it.startsWith("installation_id:") }
                ?.substringAfter(':')?.trim()?.trim('"')
                ?.ifEmpty { null }
        }.getOrNull()
    }

    /** 彤管：把一批剪贴板条目推到服务器（手机 → 电脑） */
    fun postClips(items: org.json.JSONArray): Boolean {
        if (items.length() == 0) return true
        return runCatching {
            val c = open("/api/clips", "POST")
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body = JSONObject().put("items", items).toString().toByteArray(Charsets.UTF_8)
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            runCatching { c.inputStream?.close() }
            c.disconnect()
            code == 200
        }.getOrDefault(false)
    }

    /** 云端的一条剪贴记录 */
    data class CloudClip(
        val text: String,
        val ts: Long,
        val source: String,
    )

    /**
     * 拉取服务器上的剪贴板（电脑 + 手机），给剪贴窗口的「云端」页用。
     * 返回 (条目, 错误信息)；成功时错误信息为 null。
     */
    fun recentClips(limit: Int = 100): Pair<List<CloudClip>, String?> {
        return runCatching {
            val c = open("/api/clips?since=0&limit=$limit", "GET")
            val code = c.responseCode
            if (code != 200) {
                c.disconnect()
                return emptyList<CloudClip>() to "服务器返回 $code"
            }
            val text = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val arr = JSONObject(text).optJSONArray("items") ?: return emptyList<CloudClip>() to null
            val out = ArrayList<CloudClip>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("kind") != "text") continue
                val t = o.optString("text").trim()
                if (t.isEmpty()) continue
                out.add(CloudClip(t, o.optLong("ts"), o.optString("source")))
            }
            out to null
        }.getOrElse {
            emptyList<CloudClip>() to (it.message ?: it.javaClass.simpleName)
        }
    }

    /** 后台执行，不阻塞输入 */
    fun syncAsync(force: Boolean = false) {
        Thread { syncOnce(force) }.apply { isDaemon = true }.start()
    }
}
