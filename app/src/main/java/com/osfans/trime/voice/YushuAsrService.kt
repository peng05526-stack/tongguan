// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import android.app.Service
import android.content.Intent
import android.os.IBinder
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 对外暴露的语音识别 AIDL 服务：任何 app 装上后 bind 即可使用。
 * 所有方法都用 runCatching 包住，异常不抛回 Binder（否则会让客户端崩溃）。
 */
class YushuAsrService : Service() {
    private val binder =
        object : IYushuAsr.Stub() {
            override fun isReady(): Boolean = AsrHolder.isLoaded()

            override fun start(): Boolean =
                runCatching {
                    AsrHolder.get(this@YushuAsrService).also { it.start() }
                }.isSuccess

            override fun feed(pcm16: ByteArray) {
                runCatching {
                    val shorts =
                        ByteBuffer
                            .wrap(pcm16)
                            .order(ByteOrder.LITTLE_ENDIAN)
                            .asShortBuffer()
                    val samples = FloatArray(shorts.remaining()) { shorts.get(it) / 32768f }
                    AsrHolder.peek()?.accept(samples)
                }
            }

            override fun displayText(): String = runCatching { AsrHolder.peek()?.displayText().orEmpty() }.getOrDefault("")

            override fun endpoint(): Boolean = runCatching { AsrHolder.peek()?.endpoint() ?: false }.getOrDefault(false)

            override fun commitSentence() {
                runCatching { AsrHolder.peek()?.commitSentence() }
            }

            override fun finish(): String = runCatching { AsrHolder.peek()?.finish().orEmpty() }.getOrDefault("")

            override fun cancel() {
                runCatching { AsrHolder.peek()?.cancel() }
            }
        }

    override fun onBind(intent: Intent): IBinder = binder
}
