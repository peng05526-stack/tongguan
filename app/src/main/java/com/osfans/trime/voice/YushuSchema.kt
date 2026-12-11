// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

import com.osfans.trime.core.data.UserDataManager
import java.io.File

/**
 * 把手机方案的默认列表切到雾凇（rime_ice）。
 *
 * Trime 首次设置时会写入 `default.custom.yaml`（指向 pinyin_simp），
 * 那份补丁会盖掉 default.yaml 里的 schema_list，所以这里直接改写，
 * 让 rime_ice 成为唯一的默认方案。
 */
object YushuSchema {
    private const val FILE_NAME = "default.custom.yaml"

    /** 一次性标记：落盘后不再改写/部署，避免每次进输入框都触发 rime deploy */
    private const val MARKER_NAME = ".yushu_ice_applied"

    private val CONTENT =
        """
        # 彤管：默认使用雾凇拼音
        patch:
          schema_list:
            - schema: rime_ice
        """.trimIndent() + "\n"

    /**
     * 只在首次执行一次：把默认方案切到雾凇（rime_ice）。
     * 标记文件 [MARKER_NAME] 落盘后不再改写配置、不再触发部署，
     * 彻底避免每次进输入框都因内容比较而重写 default.custom.yaml、
     * 进而触发占用 rime 串行队列的 deploy（导致首键卡顿）。
     *
     * @return true 表示本次改写了配置，调用方需要触发一次部署；
     *         false 表示已应用过（或写文件失败待下次重试），不应再 deploy。
     */
    fun ensureRimeIce(): Boolean {
        val dir = UserDataManager.userDataDir
        val marker = File(dir, MARKER_NAME)
        // 标记已存在：说明之前已经应用过，直接返回 false，不做任何改写/部署
        if (marker.exists()) return false
        val file = File(dir, FILE_NAME)
        val ok =
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(CONTENT)
                // 只有写入成功才建立标记；写失败不建标记，下次还能重试
                runCatching { marker.writeText("applied\n") }.getOrDefault(false)
                true
            }.getOrDefault(false)
        // 写文件失败时不返回 true，也不建立标记（上面已保证），下次重试
        return if (ok && marker.exists()) true else false
    }
}
