// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import android.util.Log
import com.osfans.trime.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * 彤管：MiniMax 云端语音识别（asr-1.0）。
 *
 * 接口探明结果（2026-12-06 实测）：
 * - `POST https://api.minimax.cn/v1/speech_to_text`
 * - 鉴权 `Authorization: Bearer <key>`，语种走**请求头** `language: zh`
 * - multipart 表单：`file` + `model=asr-1.0` + `response_format=json`
 * - 单文件上限 50 MB；支持 `stream=true` 走 SSE（本项目用不到，整段更省事）
 *
 * 失败一律返回 null，由调用方回落到本地 sherpa —— 云端只做「优先」，不是唯一路径。
 */
object CloudAsr {
    private const val TAG = "CloudAsr"
    private const val ENDPOINT = "https://api.minimax.cn/v1/speech_to_text"
    private const val MODEL = "asr-1.0"
    private const val TIMEOUT_MS = 10_000

    /** 用户自己配了 key 才算可用（包里不再内置 key） */
    fun available(): Boolean = CloudKey.has()

    /**
     * 把 16bit 单声道 PCM 写成 WAV，供上传。
     */
    fun writeWav(
        file: File,
        samples: ShortArray,
        sampleRate: Int,
    ) {
        val dataLen = samples.size * 2
        val header =
            byteArrayOf(
                'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
                (dataLen + 36).toByte(), ((dataLen + 36) shr 8).toByte(),
                ((dataLen + 36) shr 16).toByte(), ((dataLen + 36) shr 24).toByte(),
                'W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte(),
                'f'.code.toByte(), 'm'.code.toByte(), 't'.code.toByte(), ' '.code.toByte(),
                16, 0, 0, 0, // fmt chunk size
                1, 0, // PCM
                1, 0, // mono
                (sampleRate and 0xFF).toByte(), ((sampleRate shr 8) and 0xFF).toByte(),
                ((sampleRate shr 16) and 0xFF).toByte(), ((sampleRate shr 24) and 0xFF).toByte(),
                (sampleRate * 2 and 0xFF).toByte(), ((sampleRate * 2 shr 8) and 0xFF).toByte(),
                ((sampleRate * 2 shr 16) and 0xFF).toByte(), ((sampleRate * 2 shr 24) and 0xFF).toByte(),
                2, 0, // block align
                16, 0, // bits per sample
                'd'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(), 'a'.code.toByte(),
                dataLen.toByte(), (dataLen shr 8).toByte(), (dataLen shr 16).toByte(), (dataLen shr 24).toByte(),
            )
        file.parentFile?.mkdirs()
        file.outputStream().use { out ->
            out.write(header)
            val buf = ByteArray(samples.size * 2)
            for (i in samples.indices) {
                val v = samples[i].toInt()
                buf[i * 2] = (v and 0xFF).toByte()
                buf[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
            out.write(buf)
            out.flush()
        }
    }

    /**
     * 上传识别。成功返回识别文本，任何失败（无 key / 无网 / 超时 / 非 200）返回 null。
     */
    fun transcribe(
        wav: File,
        language: String = "zh",
    ): String? {
        if (!available() || !wav.exists() || wav.length() == 0L) return null
        if (wav.length() > 50L * 1024 * 1024) {
            Log.w(TAG, "音频超过 50 MB，跳过云端")
            return null
        }
        var conn: HttpURLConnection? = null
        return try {
            val boundary = "----Yushu${UUID.randomUUID().toString().replace("-", "")}"
            val url = URL(ENDPOINT)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 8000
                readTimeout = TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer ${CloudKey.key}")
                setRequestProperty("language", language)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                useCaches = false
            }

            fun field(
                out: java.io.OutputStream,
                name: String,
                value: String,
            ) {
                out.write("--$boundary\r\n".toByteArray())
                out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray())
                out.write(value.toByteArray())
                out.write("\r\n".toByteArray())
            }

            conn.outputStream.use { out ->
                field(out, "model", MODEL)
                field(out, "response_format", "json")
                out.write("--$boundary\r\n".toByteArray())
                out.write("Content-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\n".toByteArray())
                out.write("Content-Type: audio/wav\r\n\r\n".toByteArray())
                wav.inputStream().use { it.copyTo(out, 16 * 1024) }
                out.write("\r\n".toByteArray())
                out.write("--$boundary--\r\n".toByteArray())
                out.flush()
            }

            val code = conn.responseCode
            val body =
                (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                Log.w(TAG, "云端识别失败 HTTP $code: ${body.take(200)}")
                return null
            }
            val text = runCatching { JSONObject(body).optString("text") }.getOrNull().orEmpty().trim()
            text.ifEmpty { null }
        } catch (e: Exception) {
            Log.w(TAG, "云端识别异常: ${e.javaClass.simpleName} ${e.message}")
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** 给 UI 显示的一句话状态 */
    fun statusLine(): String = if (available()) "云端识别 · 失败回落本地" else "本地识别（未配置云端）"
}
