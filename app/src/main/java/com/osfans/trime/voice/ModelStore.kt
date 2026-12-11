// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import android.content.Context
import com.osfans.trime.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 语音模型按需下载（和 DSH Go 一个思路：安装包不带大模型）。
 *
 * hub 会先返回 302，签一个 OSS 的临时链接，手机直接从 OSS 下载；
 * 下载完放在 App 的外部目录，之后完全离线可用。
 */
object ModelStore {
    private const val DIR = "models/sensevoice"
    private const val MODEL = "model.int8.onnx"
    private const val TOKENS = "tokens.txt"
    private const val MIRROR_BASE = "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main"

    fun dir(context: Context): File = File(context.getExternalFilesDir(null), DIR)

    fun modelFile(context: Context): File = File(dir(context), MODEL)

    fun tokensFile(context: Context): File = File(dir(context), TOKENS)

    fun isReady(context: Context): Boolean {
        val m = modelFile(context)
        val t = tokensFile(context)
        return m.exists() && m.length() > 10_000_000 && t.exists() && t.length() > 1000
    }

    /**
     * 确保模型就位；缺就下载。返回 true 表示可用。
     * [onProgress] 回调 0..100（未知总大小时用 -1）。
     */
    fun ensure(context: Context, onProgress: (Int) -> Unit = {}): Boolean {
        if (isReady(context)) return true
        val d = dir(context)
        d.mkdirs()
        val okModel = download(context, MODEL, File(d, MODEL), onProgress)
        if (!okModel) return false
        val okTokens = download(context, TOKENS, File(d, TOKENS), null)
        return okTokens && isReady(context)
    }

    private fun download(
        context: Context,
        name: String,
        target: File,
        onProgress: ((Int) -> Unit)?,
    ): Boolean {
        // 优先走公开镜像（国内可直连），失败再回退到自己的 hub
        val sources =
            listOf(
                "$MIRROR_BASE/$name" to false,
                "${BuildConfig.YUSHU_HUB.trimEnd('/')}/api/model/$name" to true,
            )
        for ((url, needToken) in sources) {
            if (fetch(url, needToken, target, onProgress)) return true
        }
        return false
    }

    private fun fetch(
        urlString: String,
        needToken: Boolean,
        target: File,
        onProgress: ((Int) -> Unit)?,
    ): Boolean {
        val tmp = File(target.parentFile, target.name + ".part")
        return runCatching {
            var url = URL(urlString)
            var redirects = 0
            var conn: HttpURLConnection
            while (true) {
                conn = url.openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15000
                conn.readTimeout = 60000
                if (needToken) conn.setRequestProperty("X-Yushu-Token", BuildConfig.YUSHU_TOKEN)
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location") ?: return false
                    conn.disconnect()
                    url = URL(loc)
                    if (++redirects > 5) return false
                    continue
                }
                if (code != 200) {
                    conn.disconnect()
                    return false
                }
                break
            }
            val total = conn.contentLengthLong
            var read = 0L
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        read += n
                        if (onProgress != null) {
                            val pct = if (total > 0) ((read * 100) / total).toInt() else -1
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            conn.disconnect()
            if (read < 1000) return false
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        }.getOrDefault(false)
    }
}
