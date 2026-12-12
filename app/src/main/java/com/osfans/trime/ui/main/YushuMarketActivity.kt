// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ui.main

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 彤管 · 女本文市集
 *
 * 内嵌打开市场页（词频市场 + 女杰资料库），媎妹装包后从设置里点一下就能看，
 * 不用自己敲网址，也不用翻墙（服务器在阿里云国内节点，明文 HTTP 直连）。
 *
 * **换域名只改 [MARKET_URL] 这一处。** 域名备案完成后把这里换成
 * `https://你的域名/lexicon` 就行，其余代码不用动。
 *
 * 注：App 的 AndroidManifest 里已有 `android:usesCleartextTraffic="true"`，
 * 所以现在用 http:// 也能正常加载；换 https 后这条不再起决定作用。
 */
class YushuMarketActivity : AppCompatActivity() {
    private lateinit var targetUrl: String
    private lateinit var pageTitle: String

    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var errorBox: LinearLayout
    private lateinit var errorText: TextView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 默认是女杰资料站；「用字复议」用 EXTRA_URL 传 /review 进来
        targetUrl = intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() } ?: MARKET_URL
        pageTitle = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: "媎文"
        title = pageTitle

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = ViewGroup.LayoutParams(MATCH, MATCH)
            }

        progress =
            ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                visibility = ProgressBar.GONE
            }
        root.addView(
            progress,
            LinearLayout.LayoutParams(MATCH, dp(3)),
        )

        webView =
            WebView(this).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    builtInZoomControls = false
                    displayZoomControls = false
                    // 2026-12-10：以前是 LOAD_DEFAULT，WebView 可能拿着旧页面不放，
                    // 网页这边改了登录逻辑，手机上却还是老的。
                    // 这两个页面都很小（50 KB 级），每次全新拉取不会有感知成本。
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                }
                webChromeClient =
                    object : WebChromeClient() {
                        override fun onProgressChanged(
                            view: WebView?,
                            newProgress: Int,
                        ) {
                            // 必须显式限定：这里嵌在 WebView(this).apply{} 里，
                            // 不加限定符会解析到 View 的成员，编译报 Unresolved reference。
                            val bar = this@YushuMarketActivity.progress
                            if (newProgress >= 100) {
                                bar.visibility = ProgressBar.GONE
                            } else {
                                bar.visibility = ProgressBar.VISIBLE
                                bar.progress = newProgress
                            }
                        }
                    }
                webViewClient = MarketWebClient()
            }
        root.addView(webView)

        errorBox = buildErrorBox()
        root.addView(errorBox, LinearLayout.LayoutParams(MATCH, 0, 1f))
        errorBox.visibility = LinearLayout.GONE

        setContentView(root)
        webView.loadUrl(targetUrl)
    }

    private fun buildErrorBox(): LinearLayout {
        val box =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                setPadding(dp(24), dp(24), dp(24), dp(24))
            }
        errorText =
            TextView(this).apply {
                textSize = 14f
                setTextColor(0xFF6B7280.toInt())
                gravity = android.view.Gravity.CENTER
                text = "打不开市场页"
            }
        box.addView(errorText)
        box.addView(
            Button(this).apply {
                text = "重试"
                setOnClickListener {
                    errorBox.visibility = LinearLayout.GONE
                    webView.visibility = LinearLayout.VISIBLE
                    webView.loadUrl(targetUrl)
                }
            },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(12) },
        )
        return box
    }

    /**
     * 把 App 的登录状态注入网页（2026-12-13，芃羽要求网页不再单独登录）。
     *
     * 网页读的是 localStorage 里这几个键：
     *     yushu_token / yushu_name / yushu_role / lib_token
     * 这里在页面脚本运行**之前**（onPageStarted）写进去，网页一打开就是登录状态。
     *
     * 用 evaluateJavascript 而不是 Cookie：token 本来就在 localStorage 里，
     * 走 Cookie 还得改服务端，没必要。
     */
    private fun injectLoginState(view: WebView?) {
        val v = view ?: return
        val token = com.osfans.trime.util.YushuStats.token(this)
        if (token.isBlank()) return
        val name = com.osfans.trime.util.YushuStats.name(this)
        // 用 JSON 转义，名字里带引号也不会破坏脚本
        val js =
            """
            (function(){
              try {
                localStorage.setItem('yushu_token', ${org.json.JSONObject.quote(token)});
                localStorage.setItem('lib_token', ${org.json.JSONObject.quote(token)});
                localStorage.setItem('yushu_name', ${org.json.JSONObject.quote(name)});
                localStorage.setItem('yushu_role', '');
              } catch (e) {}
            })();
            """.trimIndent()
        v.evaluateJavascript(js, null)
    }

    private inner class MarketWebClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
        ): Boolean = false // 一律在 App 内打开

        override fun onPageStarted(
            view: WebView?,
            url: String?,
            favicon: android.graphics.Bitmap?,
        ) {
            super.onPageStarted(view, url, favicon)
            // 页面脚本还没跑，先把登录状态种进去
            injectLoginState(view)
        }

        override fun onPageFinished(
            view: WebView?,
            url: String?,
        ) {
            super.onPageFinished(view, url)
            // 再补一次：有些页面会在 DOMContentLoaded 后才读 localStorage
            injectLoginState(view)
            webView.visibility = LinearLayout.VISIBLE
            errorBox.visibility = LinearLayout.GONE
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
        ) {
            super.onReceivedError(view, request, error)
            // 只对主文档报错，子资源失败（图片等）不打断页面
            if (request?.isForMainFrame != true) return
            val reason =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    error?.description?.toString().orEmpty()
                } else {
                    ""
                }
            errorText.text =
                "打不开市场页\n\n" +
                    "地址：$targetUrl\n" +
                    (if (reason.isNotEmpty()) "原因：$reason\n" else "") +
                    "\n检查一下手机能不能上网（不需要翻墙）。"
            webView.visibility = LinearLayout.GONE
            errorBox.visibility = LinearLayout.VISIBLE
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        // 避免 WebView 泄漏
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        /** 传要打开的网址；不传就用 MARKET_URL */
        const val EXTRA_URL = "com.osfans.trime.extra.MARKET_URL"

        /** 传标题栏文字；不传就用「媎文」 */
        const val EXTRA_TITLE = "com.osfans.trime.extra.MARKET_TITLE"

        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        /**
         * 市场地址。**换域名只改这一行。**
         *
         * 现在用 IP + 端口（域名还在备案）。备案下来后换成
         * `https://你的域名/lexicon`，重新打包即可。
         */
        const val MARKET_URL = "http://101.37.189.41:57896/lexicon"

        /** 用字复议 */
        const val REVIEW_URL = "http://101.37.189.41:57896/review"
    }
}
