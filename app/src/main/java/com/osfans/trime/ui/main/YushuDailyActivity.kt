/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 *
 * 「输入日报」页。
 *
 * 芃羽 2026-12-13 定的内容（截图同款）：
 *   ① 日历卡片：日期 + 宜 / 忌 + 一句毒鸡汤（全部本地写死，按日期轮换）
 *   ② 今天输入 N 个字（本地）
 *   ③ 近 7 天折线图（本地自绘，不用第三方图表库）
 *   ④ 累计输入 N 字 + 相当于征服了哪本书（本地字数表）
 *   ⑤ 今日热词（服务器聚合，可关）
 *
 * 除了⑤，全部 0 服务器成本。
 */

package com.osfans.trime.ui.main

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.util.YushuStats
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

class YushuDailyActivity : AppCompatActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var hotView: TextView

    /** card{} 的 lambda 里 this 是 LinearLayout，所以另外留一个 Activity 引用。 */
    private val ctx: Context get() = this

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        title = "输入日报"

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFFF5F5F7.toInt())
                val p = dp(14)
                setPadding(p, p, p, p)
            }

        root.addView(calendarCard())
        root.addView(gap())
        root.addView(todayCard())
        root.addView(gap())
        root.addView(totalCard())
        root.addView(gap())
        root.addView(hotCard())

        setContentView(ScrollView(this).apply { addView(root) })

        // 热词走网络，先显示占位
        hotView.text = "正在拉取…"
        io.execute {
            runCatching { YushuStats.flush(applicationContext) }
            val arr = YushuStats.fetchHotWords()
            ui.post { renderHot(arr) }
        }
    }

    // ---------------- ① 日历卡片 ----------------

    private fun calendarCard(): View {
        val cal = Calendar.getInstance()
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val yearMonth = SimpleDateFormat("yyyy.MM", Locale.US).format(cal.time)
        val week = "星期" + "日一二三四五六"[cal.get(Calendar.DAY_OF_WEEK) - 1]
        val doy = cal.get(Calendar.DAY_OF_YEAR)

        val good = YI[doy % YI.size]
        val bad = JI[doy % JI.size]
        val quote = QUOTES[doy % QUOTES.size]

        return card(0xFF4A5568.toInt()) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

            // 左边：大数字日期
            row.addView(
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        TextView(this@YushuDailyActivity).apply {
                            text = "$day"
                            textSize = 52f
                            setTextColor(Color.WHITE)
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                        },
                    )
                    addView(
                        TextView(this@YushuDailyActivity).apply {
                            text = "$yearMonth · $week"
                            textSize = 12.5f
                            setTextColor(0xCCFFFFFF.toInt())
                        },
                    )
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )

            // 右边：宜 / 忌
            row.addView(
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(badge("宜", good, 0xFFE53E3E.toInt()))
                    addView(badge("忌", bad, 0xFF805AD5.toInt()))
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(row)

            addView(
                TextView(this@YushuDailyActivity).apply {
                    text = quote
                    textSize = 13f
                    setTextColor(0xE6FFFFFF.toInt())
                    setPadding(0, dp(12), 0, 0)
                },
            )
        }
    }

    private fun badge(
        label: String,
        text: String,
        color: Int,
    ): View =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(3), 0, dp(3))
            addView(
                TextView(this@YushuDailyActivity).apply {
                    this.text = label
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    setBackgroundColor(color)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                },
            )
            addView(
                TextView(this@YushuDailyActivity).apply {
                    this.text = text
                    textSize = 12.5f
                    setTextColor(Color.WHITE)
                    setPadding(dp(7), 0, 0, 0)
                },
            )
        }

    // ---------------- ②③ 今日 + 折线 ----------------

    private fun todayCard(): View {
        val todayN = YushuStats.todayCount(this)
        val days = YushuStats.lastDays(this, 7)
        return card(Color.WHITE) {
            val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            head.addView(
                TextView(this@YushuDailyActivity).apply {
                    text = "今天输入 "
                    textSize = 15f
                    setTextColor(0xFF333333.toInt())
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(head)
            addView(
                TextView(this@YushuDailyActivity).apply {
                    text = "$todayN"
                    textSize = 42f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(0xFFE6A23C.toInt())
                    setPadding(0, dp(2), 0, 0)
                },
            )
            addView(
                TextView(this@YushuDailyActivity).apply {
                    text = "个字"
                    textSize = 13f
                    setTextColor(0xFF999999.toInt())
                },
            )
            addView(WeekChart(ctx).apply { setData(days) }, lp(dp(10)))
        }
    }

    // ---------------- ④ 累计 + 书籍 ----------------

    private fun totalCard(): View {
        val total = YushuStats.localTotal(this)
        val book = YushuStats.bookFor(total)
        return card(Color.WHITE) {
            addView(
                TextView(this@YushuDailyActivity).apply {
                    text = "累计输入字数"
                    textSize = 15f
                    setTextColor(0xFF333333.toInt())
                },
            )
            addView(
                TextView(this@YushuDailyActivity).apply {
                    text = YushuStats.formatWan(total)
                    textSize = 34f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(0xFF2D3748.toInt())
                    setPadding(0, dp(2), 0, 0)
                },
            )
            addView(
                TextView(this@YushuDailyActivity).apply {
                    text =
                        if (book == null) {
                            "再打 ${30_000 - total} 字就能读完《小王子》"
                        } else {
                            "已征服${book.first}" +
                                if (book.second >= 1.5) "，相当于 ${"%.1f".format(book.second)} 遍" else ""
                        }
                    textSize = 13f
                    setTextColor(0xFF718096.toInt())
                    setPadding(0, dp(6), 0, 0)
                },
            )
        }
    }

    // ---------------- ⑤ 今日热词 ----------------

    private fun hotCard(): View =
        card(0xFFED8936.toInt()) {
            addView(
                TextView(this@YushuDailyActivity).apply {
                    text = "今日热词"
                    textSize = 14f
                    setTextColor(0xE6FFFFFF.toInt())
                },
            )
            hotView =
                TextView(this@YushuDailyActivity).apply {
                    textSize = 22f
                    setTextColor(Color.WHITE)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(0, dp(6), 0, 0)
                }
            addView(hotView)
        }

    private fun renderHot(arr: org.json.JSONArray?) {
        if (arr == null || arr.length() == 0) {
            hotView.text = "还没有数据"
            hotView.textSize = 15f
            return
        }
        val sb = StringBuilder()
        for (i in 0 until minOf(6, arr.length())) {
            val o = arr.optJSONObject(i) ?: continue
            val w = o.optString("word")
            if (w.isBlank()) continue
            if (i == 0) {
                hotView.text = w
                hotView.textSize = 22f
            }
            sb.append(if (sb.isEmpty()) "" else " · ").append(w)
        }
        if (sb.isNotEmpty()) {
            // 第一行大字已经在 hotView 里，这里把其余的词追加成小字
            val extra = TextView(ctx).apply {
                text = sb.toString()
                textSize = 13f
                setTextColor(0xD9FFFFFF.toInt())
                setPadding(0, dp(6), 0, 0)
            }
            (hotView.parent as? LinearLayout)?.addView(extra)
        }
    }

    // ---------------- 工具 ----------------

    private fun card(
        bg: Int,
        build: LinearLayout.() -> Unit,
    ): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            val p = dp(16)
            setPadding(p, p, p, p)
            build()
        }

    private fun gap() =
        View(this).apply {
            layoutParams =
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(10),
                )
        }

    private fun lp(top: Int) =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(150),
        ).apply { topMargin = top }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    private companion object {
        val YI =
            listOf(
                "兴高采烈～", "早睡早起", "喝热水", "写长文", "夸自己一句",
                "把话说完", "读十页书", "回老朋友消息", "发一次呆", "换条路回家",
                "大声笑", "整理桌面", "对自己好一点", "删掉一个不喜欢的词", "认真吃饭",
            )
        val JI =
            listOf(
                "无精打采～", "熬夜", "自我怀疑", "替别人找借口", "在深夜做决定",
                "翻旧聊天记录", "说「我不行」", "饿着肚子干活", "跟人比字数", "硬撑",
                "连轴转", "忍着不说", "把自己排最后", "反复检查同一件事", "空着肚子喝咖啡",
            )
        val QUOTES =
            listOf(
                "不是我爱熬夜，而是黑夜需要我这颗星。",
                "你今天打出的每一个字，都是你脑子跑过的路。",
                "写下去，比写得漂亮重要。",
                "慢一点没关系，别停。",
                "你不是没话说，你只是还没找到听的人。",
                "把想说的写出来，它会替你记住。",
                "一天三百字，一年就是十万。",
                "手比脑子慢的时候，正好想一想。",
                "字是留给自己的一封信。",
                "今天也是把日子过成句子的一天。",
            )
    }
}

/** 近 7 天折线图（自绘，不引第三方库）。 */
class WeekChart(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private var data: List<Pair<String, Long>> = emptyList()

    private val linePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * resources.displayMetrics.density
            color = 0xFFE6A23C.toInt()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 10f * resources.displayMetrics.density
            color = 0xFFAAAAAA.toInt()
        }
    private val dotPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFE6A23C.toInt()
        }

    fun setData(d: List<Pair<String, Long>>) {
        data = d
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (data.isEmpty()) return
        val padL = 6f * resources.displayMetrics.density
        val padR = 6f * resources.displayMetrics.density
        val padT = 10f * resources.displayMetrics.density
        val padB = 22f * resources.displayMetrics.density
        val w = width - padL - padR
        val h = height - padT - padB
        if (w <= 0 || h <= 0) return

        val max = (data.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(1L)
        val stepX = if (data.size > 1) w / (data.size - 1) else 0f

        val pts =
            data.mapIndexed { i, (_, v) ->
                val x = padL + stepX * i
                val y = padT + h - (v.toFloat() / max.toFloat()) * h
                x to y
            }

        // 渐变填充
        val path = Path()
        path.moveTo(pts.first().first, padT + h)
        pts.forEach { path.lineTo(it.first, it.second) }
        path.lineTo(pts.last().first, padT + h)
        path.close()
        fillPaint.shader =
            LinearGradient(
                0f, padT, 0f, padT + h,
                intArrayOf(0x55E6A23C, 0x05E6A23C),
                null,
                Shader.TileMode.CLAMP,
            )
        canvas.drawPath(path, fillPaint)

        // 折线
        val lp = Path()
        lp.moveTo(pts.first().first, pts.first().second)
        pts.drop(1).forEach { lp.lineTo(it.first, it.second) }
        canvas.drawPath(lp, linePaint)

        // 点 + 日期
        data.forEachIndexed { i, (day, _) ->
            val (x, y) = pts[i]
            canvas.drawCircle(x, y, 3f * resources.displayMetrics.density, dotPaint)
            val label = day.substring(5).replace("-", ".")
            val tw = textPaint.measureText(label)
            canvas.drawText(label, x - tw / 2, height - 6f * resources.displayMetrics.density, textPaint)
        }
    }
}
