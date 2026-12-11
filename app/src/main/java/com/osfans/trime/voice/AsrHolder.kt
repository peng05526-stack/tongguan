// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import android.content.Context

/**
 * 进程内常驻的语音引擎单例。
 * 语音页（VoiceWindow）与对外 AIDL 服务（YushuAsrService）都从这里取同一个引擎，
 * 不再每次新建 / 释放，避免重复加载模型。
 */
object AsrHolder {
    @Volatile private var engine: AsrEngine? = null
    @Volatile private var warming = false

    fun get(context: Context): AsrEngine {
        engine?.let { return it }
        synchronized(this) {
            engine?.let { return it }
            val e = AsrEngine(context.applicationContext)
            engine = e
            return e
        }
    }

    fun peek(): AsrEngine? = engine

    /** 后台预热：只在模型已下载时做，避免白加载 */
    fun warmUpAsync(context: Context) {
        if (engine != null || warming) return
        warming = true
        Thread {
            runCatching {
                if (ModelStore.isReady(context.applicationContext)) get(context)
            }
            warming = false
        }.apply { isDaemon = true }.start()
    }

    fun isLoaded(): Boolean = engine != null
}
