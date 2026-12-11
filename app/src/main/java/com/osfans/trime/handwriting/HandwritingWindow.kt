// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.handwriting

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.util.NvBenwei
import org.kodein.di.DI
import org.kodein.di.instance
import timber.log.Timber

/**
 * 键盘区域内的手写板（与语音页 [com.osfans.trime.voice.VoiceWindow] 完全同构）。
 *
 * 交互：
 * - 在画布上写字，抬笔后自动识别；
 * - 候选条显示 top-N，点候选即上屏并回到键盘；
 * - 「撤销」退一笔、「清空」清空画布、「返回」回键盘。
 *
 * 手写候选自己画，不复用 Rime 候选条，避免与 Rime 组合状态打架；
 * 上屏走 [TrimeInputMethodService.commitText]。
 */
class HandwritingWindow(di: DI) : BoardWindow.BarBoardWindow(di) {
    private val service: TrimeInputMethodService by instance()
    private val windowManager: BoardWindowManager by instance()
    private val scope: ThemeScope by instance()

    private lateinit var canvas: InkCanvasView
    private lateinit var candidateRow: LinearLayout
    private lateinit var statusView: TextView

    private var engine: HandwritingEngine? = null

    override fun onCreateView(): View {
        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(scope.colors.keyboardBackColor)
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                setPadding(dp(8), dp(4), dp(8), dp(4))
            }

        statusView =
            TextView(context).apply {
                text = "正在加载手写模型…"
                setTextColor(0xFF98A2B3.toInt())
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(2))
            }

        candidateRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

        val candidateScroller =
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(
                    candidateRow,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }

        canvas =
            InkCanvasView(context).apply {
                setStrokeColor(scope.colors.keyTextColor)
                onStrokeFinished = { strokes -> onStrokeFinished(strokes) }
                onStrokesChanged = { strokes ->
                    if (strokes.isEmpty()) clearCandidates()
                }
            }

        val buttonRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }

        val undoBtn = smallButton("撤销") { canvas.undo() }
        val clearBtn = smallButton("清空") { canvas.clear() }
        val backBtn = smallButton("返回") { goBackToKeyboard() }

        buttonRow.addView(undoBtn, LinearLayout.LayoutParams(0, dp(40), 1f))
        buttonRow.addView(clearBtn, LinearLayout.LayoutParams(0, dp(40), 1f))
        buttonRow.addView(backBtn, LinearLayout.LayoutParams(0, dp(40), 1f))

        root.addView(statusView)
        root.addView(
            candidateScroller,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)),
        )
        root.addView(
            canvas,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        root.addView(buttonRow)
        return root
    }

    private fun smallButton(text: String, onClick: () -> Unit): Button =
        Button(context).apply {
            this.text = text
            setTextColor(scope.colors.keyTextColor)
            textSize = 14f
            background = null
            setOnClickListener { onClick() }
        }

    override fun onAttached() {
        val created =
            HandwritingEngine(
                context = context.applicationContext,
                onResult = { strokes, candidates -> showCandidates(strokes, candidates) },
                onUnavailable = { message ->
                    statusView.text = message
                    Timber.e("yushu-hw: handwriting unavailable: $message")
                },
            )
        engine = created
        created.start()
    }

    override fun onDetached() {
        engine?.stop()
        engine = null
    }

    private fun onStrokeFinished(strokes: List<List<FloatPoint>>) {
        val current = engine
        if (current == null) {
            statusView.text = "手写模型未就绪"
            return
        }
        if (!current.ready) {
            statusView.text = current.errorMessage ?: "手写模型加载中…"
            return
        }
        statusView.text = "识别中…"
        current.request(strokes)
    }

    private fun showCandidates(
        strokes: List<List<FloatPoint>>,
        candidates: List<ZinniaRecognizer.Candidate>,
    ) {
        if (engine == null) return
        if (strokes.isEmpty()) {
            clearCandidates()
            return
        }
        if (candidates.isEmpty()) {
            statusView.text = "没认出来，再写一次或点「清空」"
            clearCandidates()
            return
        }
        statusView.text = "候选 ${candidates.size} 个，点字上屏"
        candidateRow.removeAllViews()
        for (candidate in candidates) {
            val button =
                Button(context).apply {
                    text = candidate.text
                    setTextColor(Color.WHITE)
                    textSize = 22f
                    setPadding(dp(14), 0, dp(14), 0)
                    setBackgroundColor(0xFF1D9BF0.toInt())
                    setOnClickListener { commitAndClose(candidate.text) }
                }
            candidateRow.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        }
    }

    private fun clearCandidates() {
        if (this::candidateRow.isInitialized) {
            candidateRow.removeAllViews()
        }
        if (this::statusView.isInitialized && engine?.ready == true) {
            statusView.text = "写一个字，抬笔后出候选"
        }
    }

    private fun commitAndClose(text: String) {
        engine?.invalidate()
        // 彤管：手写同样绕过 Rime 的 OpenCC 替换，这里补一层女本位用字
        val out = NvBenwei.apply(text)
        service.commitText(out)
        // 彤管：手写不经过引擎，引擎不会学词 —— 手动把短词记进词库
        service.learnPhraseFromInput(out)
        goBackToKeyboard()
    }

    private fun goBackToKeyboard() {
        windowManager.attachWindow(KeyboardWindow)
    }

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
}
