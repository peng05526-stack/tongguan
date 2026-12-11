/*
 * SPDX-FileCopyrightText: 2026 Yushu
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 彤管（本 fork 新增，非上游文件）
 *
 * 自动更新，做法参照 DSH Go（同为 GitHub Releases 分发）：
 *   1. 请求 releases/latest，取 tag_name 与 assets
 *   2. 用 versionName 比对，有新版才继续
 *   3. 挑出 arm64-v8a 的 APK 资产
 *   4. 下载到 cacheDir
 *   5. 交给系统安装器（FileProvider + ACTION_VIEW）
 *
 * 与 DSH Go 的差别：不做 root/Shizuku 静默安装，只走普通安装流程。
 * 下载完必须由用户点「安装」——这是 Android 的系统限制，绕不过去。
 */

package com.osfans.trime.ui.main

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object TongguanUpdate {
    /** 仓库地址：改这里就能换更新源 */
    private const val API = "https://api.github.com/repos/peng05526-stack/tongguan/releases/latest"

    /** APK 资产名形如 tongguan-trime-v20261211j-arm64-v8a.apk */
    private val ASSET = Regex("""^tongguan-trime-(v[\w.]+)-(arm64-v8a)\.apk$""")

    data class Release(
        val version: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val size: Long,
    )

    /**
     * 查有没有新版本。网络请求，必须在后台线程调用。
     * 返回 null 表示没有新版或查询失败（失败不打扰用户）。
     */
    fun check(currentVersion: String): Release? =
        runCatching {
            val conn = (URL(API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "tongguan-android")
            }
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val json = JSONObject(body)
            val tag = json.optString("tag_name").removePrefix("v")
            if (!isNewer(tag, currentVersion)) return null

            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                val m = ASSET.find(name) ?: continue
                return Release(
                    version = m.groupValues[1],
                    notes = json.optString("body").take(1500),
                    apkUrl = a.optString("browser_download_url"),
                    apkName = name,
                    size = a.optLong("size"),
                )
            }
            null
        }.getOrNull()

    /**
     * 版本比较：把 "20261211j" / "1.2.3" 这类按段拆开比。
     * 字母段按字典序（j > i > h），数字段按数值。
     */
    fun isNewer(
        remote: String,
        local: String,
    ): Boolean {
        if (remote == local) return false
        val r = split(remote)
        val l = split(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrNull(i) ?: ""
            val b = l.getOrNull(i) ?: ""
            if (a == b) continue
            val na = a.toIntOrNull()
            val nb = b.toIntOrNull()
            if (na != null && nb != null) return na > nb
            if (na != null) return true // 数字 > 字母
            if (nb != null) return false
            return a > b
        }
        return false
    }

    private fun split(v: String): List<String> =
        v.trim().removePrefix("v").split('.', '-', '_').filter { it.isNotEmpty() }

    /** 下载 APK 到 cacheDir，返回文件。必须在后台线程调用。 */
    fun download(
        context: Context,
        release: Release,
        onProgress: (Int) -> Unit = {},
    ): File {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        // 清掉上次留下的，避免越积越多
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, release.apkName)
        val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 60000
            setRequestProperty("User-Agent", "tongguan-android")
            instanceFollowRedirects = true
        }
        conn.inputStream.use { input ->
            out.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                    total += n
                    if (release.size > 0) {
                        onProgress(((total * 100) / release.size).toInt())
                    }
                }
            }
        }
        conn.disconnect()
        if (release.size > 0 && out.length() != release.size) {
            throw IllegalStateException("下载不完整：${out.length()} / ${release.size}")
        }
        return out
    }

    /** 交给系统安装器。 */
    fun install(
        context: Context,
        apk: File,
    ) {
        val uri: Uri =
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apk,
            )
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}
