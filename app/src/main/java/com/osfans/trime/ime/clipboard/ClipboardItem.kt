/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import com.osfans.trime.data.clip.ClipboardEntity
import com.osfans.trime.data.clip.FavoriteEntity

/**
 * Read-only row model shared by the clipboard and favorite pages.
 * Favorites never show the pin action, hence [pinned] is always false for them.
 *
 * 彤管（2026-12-10）：加了 [timestamp] 和 [header]。
 * 剪贴板不再按条数删除旧内容，条数会一直长；列表用 [header] 做「今天／昨天／最近七天…」分段，
 * 这样不删东西也不会被旧条目淹没。[header] 非空的那一行就是分组标题，不是真正的剪贴条目。
 */
data class ClipboardItem(
    val id: Int,
    val text: String,
    val pinned: Boolean,
    val mask: Boolean,
    val timestamp: Long = 0L,
    val header: String? = null,
)

fun ClipboardEntity.toClipboardItem() =
    ClipboardItem(
        id = id,
        text = text,
        pinned = pinned,
        mask = sensitive,
        timestamp = timestamp,
    )

fun FavoriteEntity.toClipboardItem() = ClipboardItem(id = id, text = text, pinned = false, mask = false)

/** 造一个分组标题行。id 用负数，保证不会和真实条目（正数自增）撞。 */
fun headerItem(label: String) = ClipboardItem(id = -1000 - label.hashCode(), text = "", pinned = false, mask = false, header = label)
