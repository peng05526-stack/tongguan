/*
 * SPDX-FileCopyrightText: 2026 Yushu
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.voice

import android.content.Context
import android.content.SharedPreferences

/**
 * 用户自己的同步服务器（词频 + 剪贴板中转）。
 *
 * 芃羽 2026-12-10 定的架构：
 * 「电脑的词频和手机的要同步，这个词频每个账号自己的，词频和剪贴板要中转同步，
 *   让她们自己填自己的服务器。这个 app 的目的只是有统一的女本位用词。」
 *
 * 所以分两个地址：
 *   - **中央站**（BuildConfig.YUSHU_HUB）：只负责「统一女本位词表」、用字复议、媎文资料。
 *     所有人共用，App 自动从这里拉词表。
 *   - **我自己的服务器**（本对象）：词频和剪贴板的中转。每个人填自己的，
 *     她的电脑和手机都连这一台，就实现了跨设备同步。没填就完全不同步。
 *
 * 服务端程序由用户自理（芃羽：我只做客户端）。
 */
object HubConfig {
    private const val PREFS = "yushu_hub"
    private const val K_URL = "server_url"
    private const val K_TOKEN = "server_token"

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

    /** 同步服务器地址，例如 http://192.168.1.10:57896；空串 = 没配置 = 不同步 */
    var url: String
        get() = p()?.getString(K_URL, "")?.trim().orEmpty()
        set(v) {
            p()?.edit()?.putString(K_URL, v.trim())?.apply()
        }

    /** 同步口令（那台服务器上配的令牌） */
    var token: String
        get() = p()?.getString(K_TOKEN, "")?.trim().orEmpty()
        set(v) {
            p()?.edit()?.putString(K_TOKEN, v.trim())?.apply()
        }

    /** 地址和口令都填了才算可用 */
    fun ready(): Boolean = url.isNotEmpty() && token.isNotEmpty()

    /** 给设置页显示的简写 */
    fun display(): String =
        when {
            url.isEmpty() -> "未配置（不同步）"
            token.isEmpty() -> "$url · 缺口令"
            else -> url
        }

    fun clear() {
        p()?.edit()?.remove(K_URL)?.remove(K_TOKEN)?.apply()
    }
}
