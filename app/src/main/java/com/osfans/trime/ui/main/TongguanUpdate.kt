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
    private const val API = "https://api.github.com/repos/peng05526-stack/tongguan-rime/releases/latest"

    /** 通道②用的两个地址：最新 release 的跳转、资产下载前缀 */
    private const val LATEST = "https://github.com/peng05526-stack/tongguan-rime/releases/latest"
    private const val DL = "https://github.com/peng05526-stack/tongguan-rime/releases/download"

    /** APK 资产名形如 tongguan-trime-v20261211j-arm64-v8a.apk */
    private val ASSET = Regex("""^tongguan-trime-(v[\w.]+)-(arm64-v8a)\.apk$""")

    data class Release(
        val version: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val size: Long,
    )

    /** 查一次的结果。没新版时也带着远端版本号，方便看出「到底比了什么」。 */
    data class Check(
        val currentTag: String,
        val remoteTag: String?,
        val release: Release?,
        val error: String? = null,
    )

    /**
     * 查有没有新版本。网络请求，必须在后台线程调用。
     *
     * 2026-12-12 重排通道（芃羽实测：手机连不上 github.com:443，20 秒超时）：
     *   ① **自己的服务器** `/api/apk/latest` —— 主通道。DSH Go 下载之所以顺，
     *      就是因为它主要走自己的服务器，GitHub 只是备选。
     *   ② GitHub API —— 备选（有说明文字、体积）
     *   ③ github.com 的 302 跳转 —— 再备选
     * 三条都不通时把原因全带回去，界面看得见。
     *
     * 服务器上**只保留最新一个 APK**（上传新版本时服务端会删掉旧的），
     * 所以主通道永远是「当前最新」，不会出现拉到旧包的情况。
     */
    fun checkDetailed(currentVersion: String): Check {
        val viaOwn = tryOwnServer(currentVersion)
        if (viaOwn.error == null) return viaOwn

        val viaApi = tryApi(currentVersion)
        if (viaApi.error == null) return viaApi

        val viaHtml = tryRedirect(currentVersion)
        if (viaHtml.error == null) return viaHtml

        return Check(
            currentVersion,
            null,
            null,
            "查不到更新：\n· 自己的服务器：${viaOwn.error}\n· GitHub API：${viaApi.error}\n· GitHub 跳转：${viaHtml.error}",
        )
    }

    /**
     * 通道①：自己的服务器。
     * 返回的 url 是站内路径（/apk/xxx.apk），要拼上 HUB 前缀。
     */
    private fun tryOwnServer(currentVersion: String): Check =
        runCatching {
            val base = com.osfans.trime.BuildConfig.YUSHU_HUB.trimEnd('/')
            val conn = (URL("$base/api/apk/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 12000
                setRequestProperty("User-Agent", "tongguan-android")
            }
            val code = conn.responseCode
            if (code == 404) {
                conn.disconnect()
                return Check(currentVersion, null, null, "服务器上还没有 APK")
            }
            if (code != 200) {
                conn.disconnect()
                return Check(currentVersion, null, null, "服务器返回 $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val json = JSONObject(body)
            val remote = json.optString("version").removePrefix("v")
            if (remote.isBlank()) return Check(currentVersion, null, null, "服务器没给版本号")
            if (!isNewer(remote, currentVersion)) {
                return Check(currentVersion, remote, null)
            }
            val name = json.optString("name")
            Check(
                currentVersion,
                remote,
                Release(
                    version = "v$remote",
                    notes = "从自己的服务器下载（比 GitHub 稳）。",
                    apkUrl = base + json.optString("url"),
                    apkName = name,
                    size = json.optLong("size"),
                ),
            )
        }.getOrElse {
            Check(currentVersion, null, null, "${it.javaClass.simpleName}：${it.message}")
        }

    /** 通道①：GitHub API */
    private fun tryApi(currentVersion: String): Check {
        val conn =
            runCatching {
                (URL(API).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "tongguan-android")
                }
            }.getOrElse {
                return Check(currentVersion, null, null, "建连接失败：${it.message}")
            }

        val code =
            runCatching { conn.responseCode }.getOrElse {
                return Check(currentVersion, null, null, "${it.javaClass.simpleName}：${it.message}")
            }
        if (code != 200) return Check(currentVersion, null, null, "服务器返回 $code")

        val body =
            runCatching { conn.inputStream.bufferedReader().use { it.readText() } }.getOrElse {
                return Check(currentVersion, null, null, "读响应失败：${it.message}")
            }
        conn.disconnect()

        val json = runCatching { JSONObject(body) }.getOrElse {
            return Check(currentVersion, null, null, "解析 JSON 失败")
        }
        val tag = json.optString("tag_name")
        if (tag.isBlank()) return Check(currentVersion, null, null, "没拿到 tag_name")

        val remote = tag.removePrefix("v")
        if (!isNewer(remote, currentVersion)) {
            return Check(currentVersion, remote, null)
        }

        val assets = json.optJSONArray("assets")
            ?: return Check(currentVersion, remote, null, "这个 release 没有附件")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val m = ASSET.find(a.optString("name")) ?: continue
            return Check(
                currentVersion,
                remote,
                Release(
                    version = m.groupValues[1],
                    notes = json.optString("body").take(1500),
                    apkUrl = a.optString("browser_download_url"),
                    apkName = a.optString("name"),
                    size = a.optLong("size"),
                ),
            )
        }
        return Check(currentVersion, remote, null, "新版里没找到 arm64-v8a 的 APK")
    }

    /** 通道②：读 releases/latest 的 302，从 Location 里取 tag。不依赖 api.github.com。 */
    private fun tryRedirect(currentVersion: String): Check =
        runCatching {
            val conn = (URL(LATEST).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 15000
                // 不要自动跟随：我们要的就是 Location 本身
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "tongguan-android")
            }
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location")
            conn.disconnect()
            if (loc.isNullOrBlank()) {
                return Check(currentVersion, null, null, "跳转地址为空（HTTP $code）")
            }
            val tag = loc.substringAfterLast("/releases/tag/", "").trim()
            if (tag.isBlank()) {
                return Check(currentVersion, null, null, "没从跳转里取到 tag")
            }
            val remote = tag.removePrefix("v")
            if (!isNewer(remote, currentVersion)) {
                return Check(currentVersion, remote, null)
            }
            // 资产名按约定拼：tongguan-trime-<tag>-arm64-v8a.apk
            val name = "tongguan-trime-v$remote-arm64-v8a.apk"
            val url = "$DL/$tag/$name"
            Check(
                currentVersion,
                remote,
                Release(
                    version = "v$remote",
                    notes = "（这次走的是备用通道，看不到新版说明。装完就有完整说明了。）",
                    apkUrl = url,
                    apkName = name,
                    size = 0, // 大小未知，下载完不校验字节数
                ),
            )
        }.getOrElse {
            Check(currentVersion, null, null, "${it.javaClass.simpleName}：${it.message}")
        }

    /**
     * 查有没有新版本。网络请求，必须在后台线程调用。
     * 返回 null 表示没有新版或查询失败（失败不打扰用户）。
     */
    fun check(currentVersion: String): Release? = checkDetailed(currentVersion).release

    /**
     * 版本比较。
     *
     * 2026-12-11 修：原来只按 `'.' '-' '_'` 切段，于是
     *   isNewer("20261211l", "3.3.14")
     * 第一段 "20261211l" 不是纯数字、"3" 是数字 → 直接判 false，
     * **结果永远显示「已是最新」**（芃羽发现的问题）。
     *
     * 现在：先把每段里的「数字串」和「字母串」分开再逐段比，
     * "20261211l" → ["20261211", "l"]，"v20261211k" → ["20261211", "k"]，
     * 这样 k < l 能正确判出来；同时兼容 "1.2.3" 这类语义版本。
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
            val na = a.toLongOrNull()
            val nb = b.toLongOrNull()
            if (na != null && nb != null) return na > nb
            // 一边是纯数字（多出来的段），另一边没有了：数字那边更新
            if (na != null) return true
            if (nb != null) return false
            // 都是字母：按字典序
            return a > b
        }
        return false
    }

    /** 把版本串拆成「数字/字母」交替的段，例如 "20261211l" → [20261211, l] */
    private fun split(v: String): List<String> {
        val s = v.trim().removePrefix("v")
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var lastDigit: Boolean? = null
        for (ch in s) {
            if (!ch.isLetterOrDigit()) {
                if (sb.isNotEmpty()) {
                    out.add(sb.toString())
                    sb.setLength(0)
                }
                lastDigit = null
                continue
            }
            val isDigit = ch.isDigit()
            if (lastDigit != null && lastDigit != isDigit) {
                out.add(sb.toString())
                sb.setLength(0)
            }
            sb.append(ch)
            lastDigit = isDigit
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    /** 下载 APK 到 cacheDir，返回文件。必须在后台线程调用。 */
    fun download(
        context: Context,
        release: Release,
        onProgress: (Int) -> Unit = {},
    ): File {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        val out = File(dir, release.apkName)
        // 2026-12-12：自己的服务器只有 3 Mbps，83 MB 要下几分钟，
        // 中途断一次不能从头再来 —— 支持 Range 续传，最多重试 5 次。
        // （服务器端 hub_apk.py 已经实现了 Range。）
        val buf = ByteArray(64 * 1024)
        var attempt = 0
        var lastErr: Exception? = null
        while (attempt < 5) {
            attempt += 1
            val have = if (out.isFile) out.length() else 0L
            if (release.size > 0 && have >= release.size) break
            try {
                val conn =
                    (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20000
                        // 3 Mbps 下一块 64KB 大约 0.2 秒，90 秒足够宽松
                        readTimeout = 90000
                        setRequestProperty("User-Agent", "tongguan-android")
                        instanceFollowRedirects = true
                        if (have > 0) setRequestProperty("Range", "bytes=$have-")
                    }
                val code = conn.responseCode
                val resuming = code == 206
                if (code !in 200..299) {
                    conn.disconnect()
                    throw IllegalStateException("服务器返回 $code")
                }
                conn.inputStream.use { input ->
                    java.io.FileOutputStream(out, resuming && have > 0).use { output ->
                        var done = if (resuming) have else 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (release.size > 0) {
                                onProgress(((done * 100) / release.size).toInt().coerceIn(0, 100))
                            }
                        }
                    }
                }
                conn.disconnect()
                if (release.size <= 0 || out.length() >= release.size) break
                lastErr = IllegalStateException("下载不完整：${out.length()} / ${release.size}")
            } catch (e: Exception) {
                lastErr = e
                if (attempt >= 5) break
                Thread.sleep(1200L * attempt) // 退避一下再续传
            }
        }
        if (release.size > 0 && out.length() != release.size) {
            throw IllegalStateException(
                "下载失败（试了 $attempt 次）：${lastErr?.message ?: "文件不完整"}",
            )
        }
        return out
    }

    /** 交给系统安装器。 */
    /** 能不能装 APK（Android 8+ 需要用户给「安装未知应用」授权）。 */
    fun canInstall(context: Context): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    /**
     * 跳到系统的「安装未知应用」授权页。
     * 2026-12-12：芃羽装 v20261212c 时报「彤管没有权限安装」，
     * 根因是 Manifest 少了 REQUEST_INSTALL_PACKAGES，而且用户也没授权。
     * 这里直接把用户送到该授权的地方，省得自己去翻设置。
     */
    fun openInstallPermission(context: Context) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            runCatching {
                context.startActivity(
                    Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .setData(Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure {
                runCatching {
                    context.startActivity(
                        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
        }
    }

    /** 交给系统安装器。调用前请先确认 [canInstall]。 */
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
