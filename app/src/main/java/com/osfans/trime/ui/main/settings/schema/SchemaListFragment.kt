/*
 * 彤管（本 fork 修改，非上游原样）
 *
 * 已修改：2026-12-11
 * 上游：https://github.com/osfans/trime （GPL-3.0-or-later）
 * 本 fork：https://github.com/peng05526-stack/tongguan-rime
 * 修改内容见仓库根目录 MODIFICATIONS.md
 */
/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings.schema

import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.osfans.trime.core.SchemaItem
import com.osfans.trime.core.data.UserDataManager
import com.osfans.trime.ui.common.OnItemChangedListener
import com.osfans.trime.ui.main.settings.ProgressFragment
import com.osfans.trime.util.NaiveDustman
import kotlinx.coroutines.launch
import timber.log.Timber

class SchemaListFragment :
    ProgressFragment(),
    OnItemChangedListener<SchemaItem> {
    private lateinit var ui: SchemaListUi

    private val dustman = NaiveDustman<SchemaItem>()

    override suspend fun initialize(): View {
        val available = rime.runOnReady { availableSchemata().toSet() }
        val enabled = rime.runOnReady { enabledSchemata().map { it.id } }
        val entries = available.filter { enabled.contains(it.id) }

        // 彤管 2026-12-11：以前这里空就返回一个空列表，什么也不说。
        // 实际上「空」几乎总是因为 Rime 还没部署成功（拿不到 availableSchemata）。
        if (available.isEmpty()) {
            return buildEmptyStateView(hasAvailable = false)
        }
        if (entries.isEmpty()) {
            return buildEmptyStateView(hasAvailable = true)
        }

        ui =
            SchemaListUi(
                requireContext(),
                initialEntries = entries,
                contentSource = { (available - adapter.items.toSet()).toTypedArray() },
            )
        resetDustman()
        ui.adapter.setViewModel(viewModel)
        ui.adapter.addOnItemChangedListener(this)
        // 不能只看 enabled：一个都没启用时也得能进编辑去加，
        // 否则「空 → 无按钮 → 加不了 → 永远空」。
        viewModel.enableToolbarEditButton(available.isNotEmpty()) {
            ui.adapter.enterMultiSelect(requireActivity().onBackPressedDispatcher)
        }
        return ui.root
    }

    /**
     * 彤管 2026-12-11：方案页空的时候，把「为什么空」和「怎么办」直接写在页面上。
     *
     * 之前是纯空列表，用户只会觉得坏了 —— 实际上多半是引擎还没部署好。
     */
    private fun buildEmptyStateView(hasAvailable: Boolean): View {
        val ctx = requireContext()
        val scroll = android.widget.ScrollView(ctx)
        val box =
            android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                val pad = (24 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
            }

        fun text(
            s: String,
            size: Float,
            color: Int,
            topDp: Int = 0,
        ) = android.widget.TextView(ctx).apply {
            text = s
            textSize = size
            setTextColor(color)
            setLineSpacing(0f, 1.2f)
            setPadding(0, (topDp * resources.displayMetrics.density).toInt(), 0, 0)
        }

        val dark = 0xFF222222.toInt()
        val gray = 0xFF666666.toInt()

        box.addView(text("输入方案", 19f, dark))
        if (hasAvailable) {
            box.addView(
                text(
                    "方案文件都在（雾凇拼音、九键、双拼…），但一个都没被启用，所以这里没法显示。\n\n" +
                        "点下面的按钮重新部署一次，让引擎重新读一遍配置。",
                    14.5f, gray, 12,
                ),
            )
        } else {
            box.addView(
                text(
                    "引擎没读到一个可用方案 —— 通常是**部署没成功**。\n\n" +
                        "方案文件本身是齐全的（包里有 26 个 .schema.yaml），" +
                        "所以先重新部署一次：Rime 会把配置编译成方案库，编译完这里才会出现列表。\n\n" +
                        "如果部署反复失败，多半是词库文件有问题，把错误日志发我。",
                    14.5f, gray, 12,
                ),
            )
        }

        val btn =
            android.widget.Button(ctx).apply {
                text = "重新部署"
                setOnClickListener {
                    isEnabled = false
                    text = "正在部署…"
                    viewLifecycleOwner.lifecycleScope.launch {
                        val ok =
                            runCatching {
                                rime.runOnReady { deploy() }
                            }.isSuccess
                        isEnabled = true
                        text = "重新部署"
                        if (!ok) {
                            android.widget.Toast.makeText(
                                ctx,
                                "部署失败，把错误日志发我",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                        if (ok) {
                            // 不在这里硬刷视图：部署会重建 Rime 引擎，
                            // 当前页面拿着的 rime 引用已经失效，重建视图容易出错。
                            // 让用户返回再进来最简单可靠（正常用不到这一步）。
                            android.widget.Toast.makeText(
                                ctx,
                                "部署完成，请返回上一页再进来查看方案列表",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }
        val lp =
            android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        lp.topMargin = (22 * resources.displayMetrics.density).toInt()
        box.addView(btn, lp)

        scroll.addView(box)
        return scroll
    }

    override fun onStart() {
        super.onStart()
        if (::ui.isInitialized) {
            viewModel.enableToolbarEditButton(ui.adapter.items.isNotEmpty()) {
                ui.adapter.enterMultiSelect(requireActivity().onBackPressedDispatcher)
            }
        }
    }

    override fun onStop() {
        persistSchemaList()
        if (::ui.isInitialized) {
            ui.adapter.exitMultiSelect()
        }
        viewModel.disableToolbarEditButton()
        super.onStop()
    }

    override fun onDestroy() {
        if (::ui.isInitialized) {
            ui.adapter.removeItemChangedListener()
        }
        super.onDestroy()
    }

    override fun onItemAdded(
        idx: Int,
        item: SchemaItem,
    ) {
        dustman.addOrUpdate(item.toString(), item)
    }

    override fun onItemRemoved(
        idx: Int,
        item: SchemaItem,
    ) {
        dustman.remove(item.toString())
    }

    override fun onItemAddedBatch(items: List<SchemaItem>) {
        items.forEach { dustman.addOrUpdate(it.toString(), it) }
    }

    override fun onItemRemovedBatch(items: List<SchemaItem>) {
        items.forEach { dustman.remove(it.toString()) }
    }

    private fun persistSchemaList() {
        if (!dustman.dirty) return
        val schemaIds = ui.adapter.items.map { it.id }.toTypedArray()
        resetDustman()
        Timber.d("Persisting schema list: ${schemaIds.joinToString()}")
        viewModel.viewModelScope.launch {
            viewModel.rime.runOnReady {
                setEnabledSchemata(schemaIds)
                deploy()
                UserDataManager.sync()
            }
        }
    }

    private fun resetDustman() {
        dustman.reset(ui.adapter.items.associateBy { it.toString() })
    }
}
