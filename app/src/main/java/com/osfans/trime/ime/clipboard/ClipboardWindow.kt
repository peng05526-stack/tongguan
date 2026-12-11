/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.paging.insertSeparators
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.map
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.osfans.trime.R
import com.osfans.trime.data.clip.ClipboardHelper
import com.osfans.trime.data.clip.FavoriteHelper
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.InputTabLayout
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.segments.SegmentsWindow
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.ui.main.ClipEditActivity
import com.osfans.trime.util.AppUtils
import com.osfans.trime.voice.ClipboardSync
import com.osfans.trime.voice.YushuSync
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.kodein.di.DI
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.recyclerview.verticalLayoutManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ClipboardWindow(di: DI, private val initialTab: Int = 0) : BoardWindow.BarBoardWindow(di) {

    private val service: TrimeInputMethodService by instance()
    private val windowManager: BoardWindowManager by instance()
    private val scope: ThemeScope by instance()
    private val theme: Theme get() = scope.theme

    private lateinit var clipboardLayout: ClipboardLayout
    private lateinit var clipboardPagesAdapter: ClipboardPagesAdapter
    private var wasAttached = false

    private val prefs = AppPrefs.defaultInstance().clipboard
    private val clipboardReturnAfterPaste by prefs.clipboardReturnAfterPaste
    private val clipboardMaskSensitive by prefs.clipboardMaskSensitive

    /** 彤管：当前搜索词。空串 = 显示全部。Pager 的工厂每次 refresh 都会读它。 */
    @Volatile
    private var searchQuery: String = ""

    private val searchDebounce = android.os.Handler(android.os.Looper.getMainLooper())

    private val clipboardEntitiesPager by lazy {
        Pager(PagingConfig(pageSize = 16)) {
            if (searchQuery.isBlank()) {
                ClipboardHelper.allEntities()
            } else {
                ClipboardHelper.searchEntities(searchQuery)
            }
        }
    }
    private val favoriteEntitiesPager by lazy {
        Pager(PagingConfig(pageSize = 16)) { FavoriteHelper.allEntities() }
    }
    private var clipboardEntitiesSubmitJob: Job? = null
    private var favoriteEntitiesSubmitJob: Job? = null

    private val clipboardEntitiesAdapter by lazy {
        object : ClipboardAdapter(scope, clipboardMaskSensitive) {
            override fun onPaste(item: ClipboardItem) {
                service.commitText(item.text)
                if (clipboardReturnAfterPaste) {
                    windowManager.attachWindow(KeyboardWindow)
                }
            }

            override fun onPin(id: Int) {
                service.lifecycleScope.launch { ClipboardHelper.pin(id) }
            }

            override fun onUnpin(id: Int) {
                service.lifecycleScope.launch { ClipboardHelper.unpin(id) }
            }

            override fun onEdit(id: Int) {
                AppUtils.launchClipEdit(context, id, ClipEditActivity.FROM_CLIPBOARD)
            }

            override fun onShare(item: ClipboardItem) {
                launchTextSharing(item.text)
            }

            override fun onSegment(item: ClipboardItem) {
                windowManager.attachWindow(SegmentsWindow(di, item.text, item.mask))
            }

            override fun onFavorite(item: ClipboardItem) {
                FavoriteHelper.addNewEntity(item.text)
            }

            override fun onDelete(id: Int) {
                service.lifecycleScope.launch { ClipboardHelper.delete(id) }
            }

            override val enableClipActions: Boolean = true
        }
    }

    private val favoriteEntitiesAdapter by lazy {
        object : ClipboardAdapter(scope, false) {
            override fun onPaste(item: ClipboardItem) {
                service.commitText(item.text)
                if (clipboardReturnAfterPaste) {
                    windowManager.attachWindow(KeyboardWindow)
                }
            }

            override fun onEdit(id: Int) {
                AppUtils.launchClipEdit(context, id, ClipEditActivity.FROM_COLLECTION)
            }

            override fun onShare(item: ClipboardItem) {
                launchTextSharing(item.text)
            }

            override fun onSegment(item: ClipboardItem) {
                windowManager.attachWindow(SegmentsWindow(di, item.text, item.mask))
            }

            override fun onDelete(id: Int) {
                service.lifecycleScope.launch { FavoriteHelper.delete(id) }
            }

            override val enableClipActions: Boolean = false
        }
    }

    private val clipboardPage by lazy {
        ClipboardPageUi(context).apply {
            recyclerView.apply {
                layoutManager = verticalLayoutManager()
                adapter = clipboardEntitiesAdapter
            }
        }
    }

    private val favoritePage by lazy {
        ClipboardPageUi(context).apply {
            recyclerView.apply {
                layoutManager = verticalLayoutManager()
                adapter = favoriteEntitiesAdapter
            }
        }
    }

    // 彤管：云端页——直接显示服务器上的剪贴板（电脑 + 手机）
    private val cloudItems = mutableListOf<YushuSync.CloudClip>()
    private val cloudAdapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(
                parent: ViewGroup,
                viewType: Int,
            ): RecyclerView.ViewHolder {
                val tv =
                    TextView(parent.context).apply {
                        setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
                        setTextColor(scope.colors.keyTextColor)
                        textSize = 16f
                        maxLines = 4
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                return object : RecyclerView.ViewHolder(tv) {}
            }

            override fun onBindViewHolder(
                holder: RecyclerView.ViewHolder,
                position: Int,
            ) {
                val item = cloudItems.getOrNull(position) ?: return
                val src = if (item.source == "phone") "手机" else "电脑"
                val time = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(item.ts))
                (holder.itemView as TextView).apply {
                    text = "$src · $time\n${item.text}"
                    setOnClickListener {
                        service.commitText(item.text)
                        if (clipboardReturnAfterPaste) windowManager.attachWindow(KeyboardWindow)
                    }
                }
            }

            override fun getItemCount(): Int = cloudItems.size
        }

    private val cloudPage by lazy {
        ClipboardPageUi(context).apply {
            recyclerView.apply {
                layoutManager = verticalLayoutManager()
                adapter = cloudAdapter
            }
        }
    }

    private fun refreshCloud() {
        service.lifecycleScope.launch {
            // 顺手把本地新增的剪贴内容推上去，保证「同步」是双向的
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ClipboardSync.kick() }
            val (items, error) =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { YushuSync.recentClips(100) }
            cloudItems.clear()
            cloudItems.addAll(items)
            cloudAdapter.notifyDataSetChanged()
            // 以前这里失败是静默空列表，看不出到底连没连上，现在明确告诉你
            if (error != null) {
                Toast.makeText(context, "云端连接失败：$error", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreateView() = ClipboardLayout(context, scope).apply {
        clipboardLayout = this
        clipboardPagesAdapter = object : ClipboardPagesAdapter() {
            override fun getItemCount(): Int = 3
            override fun onCreatePage(position: Int): ClipboardPageUi = when (position) {
                0 -> clipboardPage
                1 -> favoritePage
                else -> cloudPage
            }
        }
        viewPager.apply {
            adapter = clipboardPagesAdapter
        }
        // 彤管：搜索框 —— 输完 250ms 才查，避免每敲一个字都重查一遍
        clipboardLayout.searchBox.doAfterTextChanged { text ->
            val q = text?.toString().orEmpty()
            searchDebounce.removeCallbacksAndMessages(null)
            searchDebounce.postDelayed(
                {
                    if (q != searchQuery) {
                        searchQuery = q
                        clipboardEntitiesAdapter.refresh()
                    }
                },
                250,
            )
        }
        titleUi.apply {
            tabLayout.onConfigureTab(viewPager) { tabUi, position ->
                configureTab(tabUi, position)
            }
            deleteAllButton.setOnClickListener {
                val currentItem = viewPager.currentItem
                when (currentItem) {
                    0 -> promptDeleteClips()
                    1 -> promptDeleteFavorites()
                    else -> {
                        refreshCloud()
                        Toast.makeText(context, R.string.yushu_cloud_refreshed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    /**
     * 彤管：把时间戳归到「今天／昨天／最近七天／最近一月／今年更早／一年以前」。
     * 剪贴板不删旧条目，靠这些分段让长列表还能翻。
     */
    private fun timeBucketLabel(ts: Long): String {
        if (ts <= 0L) return "更早"
        val tz = java.util.TimeZone.getDefault()
        fun dayIndex(t: Long): Long = (t + tz.getOffset(t)) / 86_400_000L
        val days = dayIndex(System.currentTimeMillis()) - dayIndex(ts)
        return when {
            days <= 0L -> "今天"
            days == 1L -> "昨天"
            days <= 7L -> "最近七天"
            days <= 30L -> "最近一月"
            days <= 365L -> "今年更早"
            else -> "一年以前"
        }
    }

    private fun launchTextSharing(text: String) {
        val target = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(target, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        service.startActivity(chooser)
    }

    /**
     * 彤管：删除剪贴板记录前必须二次确认，并且只删「未固定」的条目。
     * 原来的实现是 `deleteAll(haveUnpinned())` —— 当所有条目都被固定时它会退化成
     * `deleteAll(false)`，把固定项一并删掉，这里一并修掉。
     */
    private fun promptDeleteClips() {
        service.lifecycleScope.launch {
            val count = ClipboardHelper.unpinnedCount()
            val message =
                if (count <= 0) {
                    context.getString(R.string.yushu_delete_pinned_only)
                } else {
                    context.getString(R.string.yushu_delete_all_confirm, count)
                }
            val dialog = AlertDialog.Builder(context)
                .setTitle(R.string.delete_all)
                .setMessage(message)
                .setPositiveButton(R.string.ok) { _, _ ->
                    if (count > 0) {
                        service.lifecycleScope.launch { ClipboardHelper.deleteAll(skipUnpinned = true) }
                    }
                }.setNegativeButton(R.string.cancel, null)
                .create()
            service.showDialog(dialog)
        }
    }

    private fun promptDeleteFavorites() {
        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.delete_all)
            .setMessage(R.string.ask_to_delete_all)
            .setPositiveButton(R.string.ok) { _, _ ->
                service.lifecycleScope.launch {
                    FavoriteHelper.deleteAll()
                }
            }.setNegativeButton(R.string.cancel, null)
            .create()
        service.showDialog(dialog)
    }

    private fun configureTab(
        tabUi: InputTabLayout.TabUi,
        position: Int,
    ) {
        val label =
            when (position) {
                0 -> R.string.clipboard
                1 -> R.string.collection
                else -> R.string.clipboard_cloud
            }
        tabUi.label.apply {
            setText(label)
            textSize = theme.style.candidateTextSize
            setTypeface(theme.fonts.candidate, Typeface.BOLD)
            setTextColor(scope.colors.keyTextColor)
        }
    }

    override fun onAttached() {
        wasAttached = true
        clipboardLayout.viewPager.setCurrentItem(initialTab, false)
        // 彤管：切到「云端」页时拉一次服务器上的剪贴板
        clipboardLayout.viewPager.registerOnPageChangeCallback(
            object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    if (position == 2) refreshCloud()
                }
            },
        )
        clipboardEntitiesSubmitJob = service.lifecycleScope.launch {
            clipboardEntitiesPager.flow
                .map { pagingData ->
                    pagingData
                        .map { it.toClipboardItem() }
                        .insertSeparators { before, after ->
                            val cur = after ?: return@insertSeparators null
                            val curLabel = timeBucketLabel(cur.timestamp)
                            val prevLabel = before?.let { timeBucketLabel(it.timestamp) }
                            if (curLabel != prevLabel) headerItem(curLabel) else null
                        }
                }
                .collect {
                    clipboardEntitiesAdapter.submitData(it)
                }
        }
        favoriteEntitiesSubmitJob = service.lifecycleScope.launch {
            favoriteEntitiesPager.flow
                .map { pagingData -> pagingData.map { it.toClipboardItem() } }
                .collect {
                    favoriteEntitiesAdapter.submitData(it)
                }
        }
    }

    override fun onDetached() {
        clipboardEntitiesAdapter.dismissPopupMenu()
        favoriteEntitiesAdapter.dismissPopupMenu()
        clipboardEntitiesSubmitJob?.cancel()
        favoriteEntitiesSubmitJob?.cancel()
    }

    override fun refreshColors() {
        if (!wasAttached) return
        clipboardLayout.titleUi.deleteAllButton.refreshColors()
        clipboardLayout.titleUi.tabLayout.reconfigureTabs { tabUi, position ->
            configureTab(tabUi, position)
        }
        clipboardEntitiesAdapter.refreshColors()
        favoriteEntitiesAdapter.refreshColors()
    }

    override fun onCreateBarView(): View = clipboardLayout.titleUi.root
}
