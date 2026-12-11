// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.handwriting

import android.content.Context
import java.io.File

/**
 * 手写模型的位置与就绪判断。
 *
 * 一期：模型随 APK 打包在 `assets/models/handwriting/`，首次使用时复制到
 * `filesDir/models/handwriting/`，之后从该文件读取（便于 mmap 与将来切换到
 * 「设置页手动下载」方案时复用同一套接口）。
 *
 * 模型是只读数据，永远不会联网下载，也不会写入用户数据。
 */
object HandwritingModelStore {
    private const val ASSET_DIR = "models/handwriting"
    private const val ASSET_MODEL = "models/handwriting/handwriting-zh_CN.model"
    private const val FILE_DIR = "models/handwriting"
    private const val FILE_MODEL = "handwriting-zh_CN.model"

    /** 打包进 APK 的模型大小下限，用于识别「模型被截断/未打包」。 */
    const val MIN_MODEL_BYTES = 6_000_000L

    fun modelFile(context: Context): File = File(File(context.filesDir, FILE_DIR), FILE_MODEL)

    /** 模型是否已经就位（可识别）。 */
    fun isReady(context: Context): Boolean {
        val file = modelFile(context)
        return file.isFile && file.length() >= MIN_MODEL_BYTES
    }

    /**
     * 确保模型文件就位：把 assets 里的模型复制到 files 目录（只复制一次）。
     *
     * @return 成功返回 true；失败返回 false（调用方应降级为「不可用提示」）。
     */
    fun ensure(context: Context): Boolean {
        val target = modelFile(context)
        if (target.isFile && target.length() >= MIN_MODEL_BYTES) return true
        return runCatching {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, FILE_MODEL + ".part")
            context.assets.open(ASSET_MODEL).use { input ->
                temp.outputStream().use { output ->
                    input.copyTo(output, 64 * 1024)
                }
            }
            if (temp.length() < MIN_MODEL_BYTES) {
                temp.delete()
                return false
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                return false
            }
            true
        }.getOrDefault(false)
    }

    /**
     * 读取模型字节。优先读 files 目录里的缓存；没有则回落到 assets。
     */
    fun readModelBytes(context: Context): ByteArray? {
        val file = modelFile(context)
        if (file.isFile && file.length() >= MIN_MODEL_BYTES) {
            return runCatching { file.readBytes() }.getOrNull()
        }
        return runCatching {
            context.assets.open(ASSET_MODEL).use { input ->
                ZinniaRecognizer.readAll(input)
            }
        }.getOrNull()
    }

    /** assets 里的模型说明文件路径（打包时保留，便于「关于」页面展示来源）。 */
    const val ASSET_SOURCE = "$ASSET_DIR/SOURCE.txt"
}
