// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import android.content.Context
import android.content.SharedPreferences

/**
 * 云端语音（MiniMax）的 API Key 存储。
 *
 * 为什么要有这个东西：2026-12-10 发现旧包把 MiniMax 的付费 key 硬编码在
 * `build.gradle.kts` 里（`MINIMAX_ASR_KEY`），等于随 APK 发给每个人——
 * 任何人 `strings` 一解就能白用，账单算在作者头上。
 *
 * 现在改为：**包里不带任何 key**，由用户在「云端语音模型」页自己填，
 * 存在本机 SharedPreferences 里。没填就用不了云端识别，但本地 SenseVoice 不受影响。
 *
 * 用独立的 prefs 文件，避免和 AppPrefs 那套 schema 迁移机制纠缠。
 */
object CloudKey {
    private const val PREFS = "yushu_cloud"
    private const val FIELD = "asr_api_key"

    @Volatile
    private var prefs: SharedPreferences? = null

    /** 在 Application.onCreate 里调一次。 */
    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                }
            }
        }
    }

    private fun p(): SharedPreferences? = prefs

    /** 当前生效的 key（用户自填优先；没有就空串）。 */
    val key: String
        get() = p()?.getString(FIELD, "")?.trim().orEmpty()

    /** 是否已配置过自己的 key。 */
    fun has(): Boolean = key.isNotBlank()

    /** 保存/清除 key（传空串即清除）。 */
    fun set(value: String) {
        val v = value.trim()
        p()?.edit()?.putString(FIELD, v)?.apply()
    }

    /** 打码显示，给界面用：sk-cp-abcd…wxyz */
    fun masked(): String {
        val k = key
        if (k.isBlank()) return ""
        if (k.length <= 12) return "****"
        return k.take(8) + "…" + k.takeLast(4)
    }
}
