/*
 * SPDX-FileCopyrightText: 2026 Yushu
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.voice

import android.content.Context
import android.content.SharedPreferences

/**
 * 语音输入的取舍开关。
 *
 * 起因（芃羽 2026-12-10）：
 * 「AI 识别语音非常的慢，应该是后面有一个 AI 整理的步骤，然后就把整个进度弄得很慢」
 *
 * 原来的流程是串行三步，全部跑完才上屏：
 *   本地 SenseVoice（录音时就有结果）→ 云端再识别一遍（≤20s）→ AI 整理（≤12s）→ 才 commitText
 * 最坏要等 32 秒，而**本地结果其实早就在手上了**。
 *
 * 现在：
 *   - 本地有结果就立刻上屏，不联网（默认）
 *   - 「云端识别优先」：想要云端质量再开
 *   - 「AI 整理语序」：默认关；开了才会等，等于用时间换通顺
 */
object VoicePrefs {
    private const val PREFS = "yushu_voice"
    private const val K_CLOUD_FIRST = "cloud_preferred"
    private const val K_POLISH = "polish_enabled"

    @Volatile
    private var prefs: SharedPreferences? = null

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

    /** 云端识别优先（默认 false：本地有结果就直接用，快且不花钱） */
    var cloudPreferred: Boolean
        get() = p()?.getBoolean(K_CLOUD_FIRST, false) ?: false
        set(v) {
            p()?.edit()?.putBoolean(K_CLOUD_FIRST, v)?.apply()
        }

    /** 语音后自动整理语序（默认 false：这一步是纯加时间） */
    var polishEnabled: Boolean
        get() = p()?.getBoolean(K_POLISH, false) ?: false
        set(v) {
            p()?.edit()?.putBoolean(K_POLISH, v)?.apply()
        }
}
