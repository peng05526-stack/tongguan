/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 */

package com.osfans.trime.ui.main

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.util.NvBenwei

/**
 * 「自己的词表」：用户自己加的替换规则。
 *
 * 与「同步词表更新」的分工：
 *   · 同步词表 = 大家投票 + 管理员定案的统一表，自动拉取
 *   · 自己的词表 = 只在这台手机上生效，不用投票，改完立刻能用
 *
 * 2026-12-11 芃羽要求：**在输入框里打字时就要能看出这个词是不是已经有规则了**，
 * 不用等提交，防止重复添加。所以这里给「原词」输入框挂了实时检查：
 *   · 统一词表已有同词同写法 → 提示「统一词表已经是这样了」
 *   · 统一词表有同词不同写法 → 提示统一写法是什么，并让用户决定
 *   · 自己词表已有 → 提示「你已经加过」
 */
class YushuMyDictActivity : AppCompatActivity() {
    private lateinit var fromInput: EditText
    private lateinit var toInput: EditText
    private lateinit var hintView: TextView
    private lateinit var rulesBox: LinearLayout

    /** 输入框里当前原词命中的情况 */
    private var hitServer: String? = null // 统一词表里这个词的写法
    private var hitMine: String? = null // 自己词表里这个词的写法
    private var hitMineActive = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "自己的词表"

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val pad = dp(16)
                setPadding(pad, pad, pad, pad)
            }

        root.addView(
            TextView(this).apply {
                text =
                    "这里写的规则只在这台手机上生效，不用投票，改完立刻能用。\n" +
                        "想让大家都用，就在规则上点「提入复议」。"
                textSize = 13f
                setTextColor(0xFF666666.toInt())
            },
        )

        fromInput =
            EditText(this).apply {
                hint = "原词（要被替换的）"
                textSize = 15f
                setSingleLine()
            }
        toInput =
            EditText(this).apply {
                hint = "改成"
                textSize = 15f
                setSingleLine()
            }
        hintView =
            TextView(this).apply {
                textSize = 12.5f
                setPadding(0, dp(4), 0, dp(4))
            }

        root.addView(fromInput, lp())
        root.addView(hintView, lp())
        root.addView(toInput, lp())

        // 实时检查：一边打字一边看有没有重复
        fromInput.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    checkDuplicate(s?.toString()?.trim() ?: "")
                }
            },
        )

        root.addView(
            Button(this).apply {
                text = "添加"
                setOnClickListener { add() }
            },
            lp(),
        )

        root.addView(
            TextView(this).apply {
                text = "已添加的规则（点一下可以改状态或删除）"
                textSize = 14f
                setTextColor(0xFF222222.toInt())
                setPadding(0, dp(18), 0, dp(6))
            },
        )
        rulesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(rulesBox)

        setContentView(ScrollView(this).apply { addView(root) })
        paintRules()
    }

    private fun lp() =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(6) }

    /**
     * 输入时的实时重复检查（芃羽 2026-12-11 要求）。
     * 这里只查表、不写文件，开销很小（表在内存里）。
     */
    private fun checkDuplicate(from: String) {
        hitServer = null
        hitMine = null
        hitMineActive = true
        if (from.isEmpty()) {
            hintView.text = ""
            return
        }

        // 统一词表（同步下来的）
        val server = NvBenwei.serverTableSnapshot()
        val sv = server[from]

        // 自己词表
        val mine = NvBenwei.userRules(this).firstOrNull { it.from == from }

        hitServer = sv
        hitMine = mine?.to
        hitMineActive = mine?.active ?: true

        val parts = ArrayList<String>()
        when {
            mine != null && !mine.active -> parts.add("你已经加过「$from → ${mine.to}」，现在是让位给统一词表的状态")
            mine != null -> parts.add("你已经加过「$from → ${mine.to}」")
            else -> {}
        }
        if (sv != null) {
            parts.add(
                if (mine != null && mine.to == sv) {
                    "统一词表里也是这个写法，重复了"
                } else {
                    "统一词表里已经有「$from → $sv」"
                },
            )
        }
        if (parts.isEmpty()) {
            hintView.setTextColor(0xFF2E7D32.toInt())
            hintView.text = "「$from」还没有规则，可以加"
        } else {
            val dup = (mine != null && (sv == null || mine.to == sv)) || (sv != null && mine == null)
            hintView.setTextColor(if (dup) 0xFFC0392B.toInt() else 0xFFE67E22.toInt())
            hintView.text = parts.joinToString("；") + if (dup) "（重复，不用再加）" else ""
        }
    }

    private fun add() {
        val f = fromInput.text.toString().trim()
        val t = toInput.text.toString().trim()
        if (f.isEmpty() || t.isEmpty() || f == t) {
            toast("两个词都要填，且不能相同")
            return
        }
        // 已经和统一词表一模一样，就没必要加个人规则
        if (hitServer != null && hitServer == t) {
            toast("统一词表里已经是这个写法了，不用加")
            return
        }
        // 自己词表里已有同词不同写法 → 覆盖前问一句
        if (hitMine != null && hitMine != t) {
            android.app.AlertDialog.Builder(this)
                .setTitle("已有规则")
                .setMessage("「$f」你已经设成「$hitMine」，要改成「$t」吗？")
                .setPositiveButton("改") { _, _ -> doAdd(f, t) }
                .setNegativeButton("不改", null)
                .show()
            return
        }
        doAdd(f, t)
    }

    private fun doAdd(
        f: String,
        t: String,
    ) {
        if (!NvBenwei.addUserRule(this, f, t)) {
            toast("保存失败")
            return
        }
        NvBenwei.applyUserChange(this)
        fromInput.setText("")
        toInput.setText("")
        hintView.text = ""
        paintRules()
        toast("已添加，键盘马上生效")
    }

    private fun paintRules() {
        rulesBox.removeAllViews()
        val rules = NvBenwei.userRules(this)
        if (rules.isEmpty()) {
            rulesBox.addView(
                TextView(this).apply {
                    text = "还没有自己的规则"
                    textSize = 13f
                    setTextColor(0xFF999999.toInt())
                    setPadding(0, dp(8), 0, 0)
                },
            )
            return
        }
        rules.forEach { r ->
            rulesBox.addView(
                TextView(this).apply {
                    val state = if (!r.active) "（让位给统一词表）" else if (r.conflict) "（与统一词表冲突）" else ""
                    text = "%s → %s%s".format(r.from, r.to, state)
                    textSize = 15f
                    setTextColor(
                        when {
                            !r.active -> 0xFF999999.toInt()
                            r.conflict -> 0xFFC0392B.toInt()
                            else -> 0xFF222222.toInt()
                        },
                    )
                    setPadding(dp(4), dp(11), dp(4), dp(11))
                    isClickable = true
                    setOnClickListener { showMenu(r) }
                },
                lp(),
            )
        }
    }

    private fun showMenu(r: NvBenwei.UserRule) {
        val items =
            arrayOf(
                if (r.active) "让位给统一词表" else "改用我的写法",
                "提入复议",
                "删除",
            )
        android.app.AlertDialog.Builder(this)
            .setTitle("%s → %s".format(r.from, r.to))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        NvBenwei.setUserRuleActive(this, r.from, !r.active)
                        NvBenwei.applyUserChange(this)
                        paintRules()
                        toast(if (r.active) "已改用统一词表的写法" else "已改用自己的写法")
                    }

                    1 -> submitToReview(r)

                    2 -> {
                        NvBenwei.removeUserRule(this, r.from)
                        NvBenwei.applyUserChange(this)
                        paintRules()
                        toast("已删除")
                    }
                }
            }
            .show()
    }

    /** 提入复议：走 App 内置网页窗口，原词和改法带过去。 */
    private fun submitToReview(r: NvBenwei.UserRule) {
        val base = com.osfans.trime.BuildConfig.YUSHU_HUB.trimEnd('/')
        val url =
            "%s/review?from=%s&to=%s".format(
                base,
                java.net.URLEncoder.encode(r.from, "UTF-8"),
                java.net.URLEncoder.encode(r.to, "UTF-8"),
            )
        runCatching {
            startActivity(
                android.content.Intent(this, YushuMarketActivity::class.java)
                    .putExtra(YushuMarketActivity.EXTRA_URL, url)
                    .putExtra(YushuMarketActivity.EXTRA_TITLE, "提入复议"),
            )
        }.onFailure { toast("打不开复议页") }
    }

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
