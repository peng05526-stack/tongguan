// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.handwriting

import android.content.Context
import timber.log.Timber

/**
 * 手写识别引擎：后台单线程 + 去抖 + 代次号（保证不会把旧结果当成新结果上屏）。
 *
 * 生命周期由 [HandwritingWindow] 管理：
 * - [start] 加载模型并起工作线程
 * - [stop] 取消在途请求、结束线程
 *
 * 隐私：不读输入框文本、不读剪贴板、不持久化任何笔画。
 */
class HandwritingEngine(
    private val context: Context,
    /** 识别完成的回调（主线程）。score 是未校准的 SVM margin。 */
    private val onResult: (strokes: List<List<FloatPoint>>, candidates: List<ZinniaRecognizer.Candidate>) -> Unit,
    /** 引擎不可用时的回调（主线程），参数是可读的错误提示。 */
    private val onUnavailable: (String) -> Unit,
) {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var worker: Thread? = null
    private var recognizer: ZinniaRecognizer? = null

    /** 代次号：每次提交新笔画或清空都会自增，旧代次的结果一律丢弃。 */
    @Volatile
    private var generation = 0

    @Volatile
    private var running = false

    /** 模型是否已经加载成功。 */
    @Volatile
    var ready: Boolean = false
        private set

    /** 加载失败时的原因（供 UI 显示）。 */
    @Volatile
    var errorMessage: String? = null
        private set

    /** 启动引擎：加载模型（后台），成功后回调 onAvailable。 */
    fun start() {
        if (running) return
        running = true
        worker = Thread({
            val bytes = HandwritingModelStore.readModelBytes(context)
            if (bytes == null) {
                fail("手写模型读取失败")
                return@Thread
            }
            val parsed = runCatching { ZinniaRecognizer.parse(bytes) }
                .onFailure { Timber.e(it, "yushu-hw: failed to parse handwriting model") }
                .getOrNull()
            if (parsed == null) {
                fail("手写模型解析失败")
                return@Thread
            }
            recognizer = parsed
            ready = true
            errorMessage = null
            main.post {
                if (running) main.post { onResult(emptyList(), emptyList()) }
            }
        }, "yushu-handwriting").apply {
            isDaemon = true
            start()
        }
    }

    private fun fail(message: String) {
        errorMessage = message
        ready = false
        main.post { if (running) onUnavailable(message) }
    }

    /**
     * 提交一笔画之后的识别请求。
     *
     * @param strokes 当前全部笔画（按书写顺序）
     */
    fun request(strokes: List<List<FloatPoint>>) {
        if (!running) return
        val model = recognizer ?: return
        if (strokes.isEmpty()) {
            main.post { onResult(emptyList(), emptyList()) }
            return
        }
        val current = ++generation
        val snapshot = strokes.map { stroke -> stroke.map { FloatPoint(it.x, it.y) } }
        Thread({
            val start = System.nanoTime()
            val candidates = runCatching {
                model.recognizeNormalized(snapshot, ZinniaRecognizer.DEFAULT_LIMIT)
            }.onFailure {
                Timber.e(it, "yushu-hw: recognition failed")
            }.getOrDefault(emptyList())
            val elapsedMs = (System.nanoTime() - start) / 1_000_000
            if (elapsedMs > LAG_LOG_THRESHOLD_MS) {
                Timber.i("yushu-hw-lag: ${elapsedMs}ms")
            }
            if (!running || current != generation) return@Thread
            main.post {
                if (running && current == generation) {
                    onResult(snapshot, candidates)
                }
            }
        }, "yushu-hw-recognize").apply {
            isDaemon = true
            start()
        }
    }

    /** 撤销/清空后调用：作废在途结果。 */
    fun invalidate() {
        generation++
    }

    /** 停止引擎：取消在途请求并结束线程。 */
    fun stop() {
        running = false
        generation++
        recognizer = null
        ready = false
        worker?.let {
            it.interrupt()
            runCatching { it.join(300) }
        }
        worker = null
    }

    private companion object {
        /** 超过这个耗时就打点，供真机排查首帧延迟。 */
        const val LAG_LOG_THRESHOLD_MS = 50L
    }
}
