/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core.data

import android.content.res.AssetManager
import com.osfans.trime.TrimeApplication
import com.osfans.trime.util.FileUtils
import com.osfans.trime.util.appContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object DataManager {
    private const val DATA_CHECKSUMS_NAME = "checksums.json"

    private val lock = ReentrantLock()

    private val json by lazy { Json }

    private fun deserializeDataChecksums(raw: String): DataChecksums = json.decodeFromString<DataChecksums>(raw)

    private fun serializeDataChecksums(checksums: DataChecksums): String = json.encodeToString(checksums)

    // The record describes one deployed tree, and the tree's directory changes with the
    // boot mode: the device-protected files dir before the first unlock, the external
    // files dir afterwards. Keep one record per mode in the internal files dir, or a
    // normal-mode run would overwrite the direct-boot record while deploying elsewhere,
    // and the next direct boot would trust it and skip deploying its own copy.
    private val filesDir get() = TrimeApplication.getInstance().directBootAwareContext.filesDir

    private fun AssetManager.dataChecksums(): DataChecksums = open(DATA_CHECKSUMS_NAME)
        .bufferedReader()
        .use { it.readText() }
        .let { deserializeDataChecksums(it) }

    private val externalFilesDir get() = TrimeApplication.getInstance().externalFilesDir

    val sharedDataDir = File(externalFilesDir, "shared").also { it.mkdirs() }
    val userDataDir = File(externalFilesDir, "rime").also { it.mkdirs() }

    val prebuiltDataDir = File(sharedDataDir, "build")
    val stagingDir = File(userDataDir, "build")

    /**
     * Return the absolute path of the compiled config file
     * based on given resource id.
     *
     * @param resourceId usually equals the config file name without the extension
     * @return the absolute path of the compiled config file
     */
    @JvmStatic
    fun resolveDeployedResourcePath(resourceId: String): String {
        val defaultPath = File(stagingDir, "$resourceId.yaml")
        if (!defaultPath.exists()) {
            val fallbackPath = File(prebuiltDataDir, "$resourceId.yaml")
            if (fallbackPath.exists()) return fallbackPath.absolutePath
        }
        return defaultPath.absolutePath
    }

    fun sync(onProgress: ((done: Int, total: Int) -> Unit)? = null) = lock.withLock {
        val destChecksumsFile = File(filesDir, DATA_CHECKSUMS_NAME)
        val oldChecksums =
            destChecksumsFile
                .runCatching { deserializeDataChecksums(bufferedReader().use { it.readText() }) }
                .getOrElse { DataChecksums("", emptyMap()) }

        val newChecksums = appContext.assets.dataChecksums()

        val diffs = DataDiff.diff(oldChecksums, newChecksums).sortedByDescending { it.ordinal }
        diffs.forEachIndexed { index, it ->
            Timber.d("Diff: $it")
            when (it) {
                is DataDiff.CreateFile,
                is DataDiff.UpdateFile,
                -> appContext.assets.copyFile(it.path)

                is DataDiff.DeleteDir,
                is DataDiff.DeleteFile,
                -> removePath(it.path).getOrThrow()
            }
            onProgress?.invoke(index + 1, diffs.size)
        }

        destChecksumsFile.bufferedWriter().use {
            it.write(serializeDataChecksums(newChecksums))
        }

        removeRetiredThemes()
        verifyDeployedThemes()

        Timber.d("Synced!")
    }

    /**
     * 彤管兜底：主题 yaml 在设备上有一份副本（用户目录 / 外部目录），而
     * [sync] 只按 checksums 差异拷贝。若设备上的副本是旧版（例如用户曾手动
     * 改过、或历史版本的差异记录不一致），改动就到不了键盘上。
     *
     * 这里在每次 sync 之后抽查几个「本 fork 必须存在」的关键字，缺了就从
     * assets 强制重拷一次，保证用户不必手动「装词库」就能看到新主题。
     */
    private fun verifyDeployedThemes() {
        for (theme in DEPLOYED_THEME_REQUIREMENTS) {
            // 共享目录是 assets 的部署目标；用户目录优先级更高，也要一起看。
            val targets =
                listOf(
                    File(sharedDataDir, theme.path.removePrefix("shared/")),
                    File(userDataDir, theme.path.removePrefix("shared/")),
                )
            var stale = false
            for (target in targets) {
                if (!target.isFile) continue
                val current = runCatching { target.readText() }.getOrElse { "" }
                if (!current.contains(theme.marker)) {
                    stale = true
                    break
                }
            }
            if (!stale) continue
            Timber.w("Deployed theme %s is stale (missing %s); re-copying from assets", theme.path, theme.marker)
            runCatching { appContext.assets.copyFile(theme.path) }
                .onFailure { Timber.e(it, "Failed to re-copy %s from assets", theme.path) }
        }
    }

    /**
     * 彤管：必须出现在设备主题副本里的关键字。
     *
     * - [THEME_HANDWRITING_MARKER]：手写入口（缺了主题会把键名当文字上屏）。
     * - [THEME_NUMBER_PUNCT_MARKER]：数字盘第一列的中文标点。
     * - [SCHEMA_NVBENWEI_MARKER]：女本位用字滤镜（缺了候选项不会被替换）。
     */
    private data class DeployedThemeRequirement(
        val path: String,
        val marker: String,
    )

    private val DEPLOYED_THEME_REQUIREMENTS =
        listOf(
            // 手写 ✍：老主题只在 default/letter 有键，主输入布局上找不到。
            // 旧副本里也有 `handwriting:`（preset_keys 定义），拿它当 marker
            // 永远命中，主题不会重拷 —— 所以这里用只有新版才有的注释标记。
            DeployedThemeRequirement("shared/tongwenfeng.trime.yaml", THEME_HANDWRITING_MARKER),
            DeployedThemeRequirement("shared/tongwenfeng.trime.yaml", THEME_NUMBER_PUNCT_MARKER),
            // 女本位滤镜：老版本设备上的 rime_ice.schema.yaml 副本没有这一行，
            // 不强制重拷的话，升级后候选项永远不会被替换。
            DeployedThemeRequirement("shared/rime_ice.schema.yaml", SCHEMA_NVBENWEI_MARKER),
        )

    private const val THEME_HANDWRITING_MARKER = "yushu-handwriting-key-v2"
    private const val THEME_NUMBER_PUNCT_MARKER = "click: '？'"
    private const val SCHEMA_NVBENWEI_MARKER = "simplifier@nvbenwei"

    /** 已下线的内置主题文件名（assets 里已无，设备上要清掉）。 */
    private const val RETIRED_THEME_FILE = "trime.yaml"

    private fun AssetManager.copyFile(filename: String) {
        open(filename).use { i ->
            File(externalFilesDir, filename)
                .also { it.parentFile?.mkdirs() }
                .outputStream()
                .use { o -> i.copyTo(o) }
        }
    }

    /**
     * 彤管：删掉已下线的内置主题。
     *
     * 「預設」(trime.yaml) 已从 assets 移除，但设备上可能还留着旧副本；
     * [ThemeFilesManager.listThemes] 是**扫磁盘**的，不清掉它就还会出现在主题列表里。
     * 这里把 shared/ 和用户目录 rime/ 下的同名文件都删掉。
     */
    private fun removeRetiredThemes() {
        val candidates =
            listOf(
                File(sharedDataDir, RETIRED_THEME_FILE),
                File(userDataDir, RETIRED_THEME_FILE),
            )
        for (f in candidates) {
            if (!f.isFile) continue
            val ok = runCatching { f.delete() }.getOrDefault(false)
            Timber.i("Retired theme %s: deleted=%s", f.absolutePath, ok)
        }
    }

    private fun removePath(path: String) = FileUtils.delete(externalFilesDir.resolve(path))
}
