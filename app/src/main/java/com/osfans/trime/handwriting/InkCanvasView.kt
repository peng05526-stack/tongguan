// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.handwriting

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.max

/**
 * 手写画布：采集单指多笔笔迹并绘制。
 *
 * - 按 ACTION_DOWN / ACTION_MOVE / ACTION_UP 分笔；
 * - 抬笔时回调 [onStrokeFinished]，由上层触发识别；
 * - 支持撤销上一笔（[undo]）与清空（[clear]）；
 * - 笔画坐标按 View 尺寸自适应：识别时由 [ZinniaRecognizer.normalize] 做整体
 *   居中缩放，所以画布大小变化不会让字变形；
 * - 限制单笔点数与总笔画数，防止长按复制导致卡死。
 */
class InkCanvasView(
    context: Context,
) : View(context) {

    /** 抬笔回调（主线程），参数是当前全部笔画。 */
    var onStrokeFinished: ((strokes: List<List<FloatPoint>>) -> Unit)? = null

    /** 笔画被撤销或清空时的回调。 */
    var onStrokesChanged: ((strokes: List<List<FloatPoint>>) -> Unit)? = null

    private val strokes = mutableListOf<MutableList<FloatPoint>>()
    private var currentStroke: MutableList<FloatPoint>? = null

    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.BLACK
            strokeWidth = 8f
        }

    private val guidePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(48, 128, 128, 128)
            strokeWidth = 2f
        }

    private val path = Path()

    init {
        isFocusable = true
        isClickable = true
        setBackgroundColor(Color.TRANSPARENT)
    }

    /** 设置笔画颜色（跟随主题）。 */
    fun setStrokeColor(color: Int) {
        strokePaint.color = color
        invalidate()
    }

    /** 设置笔画粗细（跟随画布尺寸自适应）。 */
    fun updateStrokeWidth() {
        val base = max(width, height).toFloat()
        strokePaint.strokeWidth = (base / 90f).coerceIn(3f, 24f)
        guidePaint.strokeWidth = (base / 400f).coerceIn(1f, 4f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateStrokeWidth()
    }

    /** 当前笔画（副本）。 */
    fun currentStrokes(): List<List<FloatPoint>> =
        strokes.map { stroke -> stroke.map { FloatPoint(it.x, it.y) } }

    /** 是否没有任何笔画。 */
    fun isEmpty(): Boolean = strokes.isEmpty() && currentStroke == null

    /** 撤销最后一笔。返回是否真的撤销了。 */
    fun undo(): Boolean {
        if (strokes.isEmpty()) return false
        strokes.removeAt(strokes.size - 1)
        invalidate()
        onStrokesChanged?.invoke(currentStrokes())
        return true
    }

    /** 清空所有笔画。 */
    fun clear() {
        strokes.clear()
        currentStroke = null
        invalidate()
        onStrokesChanged?.invoke(emptyList())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // 参考框：田字格的十字线，帮助定位
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawLine(cx, 0f, cx, height.toFloat(), guidePaint)
        canvas.drawLine(0f, cy, width.toFloat(), cy, guidePaint)
        for (stroke in strokes) {
            drawStroke(canvas, stroke)
        }
        currentStroke?.let { drawStroke(canvas, it) }
    }

    private fun drawStroke(canvas: Canvas, stroke: List<FloatPoint>) {
        if (stroke.isEmpty()) return
        path.reset()
        path.moveTo(stroke[0].x, stroke[0].y)
        if (stroke.size == 1) {
            // 单点：画一个点
            canvas.drawCircle(stroke[0].x, stroke[0].y, strokePaint.strokeWidth / 2f, strokePaint)
            return
        }
        for (i in 1 until stroke.size) {
            path.lineTo(stroke[i].x, stroke[i].y)
        }
        canvas.drawPath(path, strokePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.pointerCount > 1) {
                    // 多指：忽略本次，避免手掌误触
                    currentStroke = null
                    return true
                }
                if (strokes.size >= MAX_STROKES) return true
                currentStroke = mutableListOf(FloatPoint(event.x, event.y))
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val stroke = currentStroke ?: return true
                val index = event.actionIndex
                if (index >= event.pointerCount) return true
                // 忽略多指带来的额外 pointer
                if (event.pointerCount > 1) return true
                val x = event.getX(index)
                val y = event.getY(index)
                val last = stroke.lastOrNull()
                // 抽稀：距离太近的点不记录，减少后续特征计算量
                if (last == null || distance(last, x, y) >= MIN_POINT_DISTANCE) {
                    if (stroke.size < MAX_POINTS_PER_STROKE) {
                        stroke.add(FloatPoint(x, y))
                    } else if (stroke.size == MAX_POINTS_PER_STROKE) {
                        // 到达上限：均匀降采样，保留首尾点
                        downsample(stroke)
                    }
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val stroke = currentStroke ?: return true
                currentStroke = null
                if (stroke.isNotEmpty()) {
                    strokes.add(stroke)
                    invalidate()
                    onStrokeFinished?.invoke(currentStrokes())
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                currentStroke = null
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun distance(p: FloatPoint, x: Float, y: Float): Float {
        val dx = p.x - x
        val dy = p.y - y
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    /** 均匀降采样到上限的一半，保留首尾点。 */
    private fun downsample(stroke: MutableList<FloatPoint>) {
        val target = MAX_POINTS_PER_STROKE / 2
        if (stroke.size <= target) return
        val sampled = ArrayList<FloatPoint>(target)
        val step = (stroke.size - 1).toFloat() / (target - 1)
        var index = 0f
        while (index < stroke.size && sampled.size < target) {
            sampled.add(stroke[index.toInt()])
            index += step
        }
        if (sampled.lastOrNull() !== stroke.last()) {
            sampled[sampled.size - 1] = stroke.last()
        }
        stroke.clear()
        stroke.addAll(sampled)
    }

    private companion object {
        const val MAX_STROKES = 48
        const val MAX_POINTS_PER_STROKE = 512
        const val MIN_POINT_DISTANCE = 1.5f
    }
}
