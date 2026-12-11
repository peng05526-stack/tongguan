// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import com.osfans.trime.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 语音识别结果的「AI 语序整理」。
 *
 * 走 hub 的 /api/polish：把识别出来的口语文本整理一遍语序、补标点后再上屏。
 * 失败 / 超时 / 返回空一律返回 null，由调用方回退到原文——绝不让语音流程卡住或丢文本。
 */
object PolishClient {
    /**
     * 调 hub 的 /api/polish 做语序整理；失败/超时/空结果一律返回 null（调用方用原文）
     */
    fun refine(text: String, strength: String = "light"): String? {
        if (text.isBlank()) return null
        return runCatching {
            val c = (URL(BuildConfig.YUSHU_HUB.trimEnd('/') + "/api/polish").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 12000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("X-Yushu-Token", BuildConfig.YUSHU_TOKEN)
            }
            val body = JSONObject().put("text", text).put("strength", strength).toString()
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (c.responseCode != 200) {
                c.disconnect()
                return null
            }
            val raw = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            var out = JSONObject(raw).optString("text")
            // 上游是推理模型，兜底剥掉 <think>…</think>
            out = out.replace(Regex("(?is)<think[^>]*>.*?</think>"), "")
                .replace(Regex("(?i)</?think[^>]*>"), "")
                .trim()
            out.ifEmpty { null }
        }.getOrNull()
    }
}
