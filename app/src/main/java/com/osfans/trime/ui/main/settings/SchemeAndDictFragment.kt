/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 * 修改说明：本文件为彤管新增，用于把上游分开的「输入方案」与「用户词典」
 * 两个设置页合并成同一个入口（内部用两个页签切换）。
 */

package com.osfans.trime.ui.main.settings

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import com.osfans.trime.ui.main.settings.schema.SchemaListFragment
import com.osfans.trime.ui.main.settings.userdict.UserDictionaryFragment

/**
 * 「方案与词典」：一个入口，两个页签。
 *
 * 为什么这么做：上游把「输入方案」和「用户词典」做成了两个平级设置页，各自是完整的
 * CoordinatorLayout 屏幕（带悬浮按钮、滚动隐藏），用户得来回点两下才能看到这两件事，
 * 而它们本来就是同一件事的两面（一个决定怎么打字，一个决定打出来的词）。
 *
 * 这里不重写那两个页面，直接用子 Fragment 装进来，两边行为保持原样。
 */
class SchemeAndDictFragment : Fragment() {
    private var schemaFragment: Fragment? = null
    private var dictFragment: Fragment? = null
    private var container: FrameLayout? = null
    private var tabSchema: Button? = null
    private var tabDict: Button? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        parent: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val ctx = requireContext()
        val root =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
            }

        // 页签栏（用两个按钮，避免依赖 TabLayout 的主题属性）
        val tabs =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val pad = (6 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
            }

        fun makeTab(label: String, onClick: () -> Unit): Button =
            Button(ctx).apply {
                text = label
                isAllCaps = false
                textSize = 14.5f
                setOnClickListener { onClick() }
                layoutParams =
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

        tabSchema = makeTab("输入方案") { showTab(0) }
        tabDict = makeTab("用户词典") { showTab(1) }
        tabs.addView(tabSchema)
        tabs.addView(tabDict)
        root.addView(tabs)

        container = FrameLayout(ctx).apply {
            id = View.generateViewId()
            layoutParams =
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                )
        }
        root.addView(container)

        return root
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        // 两个子页面第一次进来就都建好，之后只做 show/hide —— 这样切页签不会丢状态，
        // 也不会反复触发 SchemaListFragment 的 initialize()（它会去问 Rime 引擎）。
        if (schemaFragment == null) {
            schemaFragment = SchemaListFragment()
            childFragmentManager
                .beginTransaction()
                .add(container!!.id, schemaFragment!!, TAG_SCHEMA)
                .commitNow()
        }
        if (dictFragment == null) {
            dictFragment = UserDictionaryFragment()
            childFragmentManager
                .beginTransaction()
                .add(container!!.id, dictFragment!!, TAG_DICT)
                .commitNow()
        }
        showTab(if (savedInstanceState == null) 0 else currentTab)
    }

    private var currentTab = 0

    private fun showTab(index: Int) {
        currentTab = index
        val tx = childFragmentManager.beginTransaction()
        schemaFragment?.let { if (index == 0) tx.show(it) else tx.hide(it) }
        dictFragment?.let { if (index == 1) tx.show(it) else tx.hide(it) }
        tx.commit()
        // 高亮当前页签
        val accent = 0xFF6750A4.toInt()
        val normal = 0xFF444444.toInt()
        tabSchema?.setTextColor(if (index == 0) accent else normal)
        tabDict?.setTextColor(if (index == 1) accent else normal)
    }

    companion object {
        private const val TAG_SCHEMA = "scheme"
        private const val TAG_DICT = "dict"
    }
}
