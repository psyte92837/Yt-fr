/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONTokener
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Pages that do not answer a plain request: some sites keep silent for anything that does not look like a browser of a
 * phone. Tried in turn: the usual request, a modern client (HTTP/2) with the name of the phone's own browser, and that
 * browser itself without a window.
 */
internal object RetellPage {
    private const val QUICK_SEC = 10L
    private const val BROWSER_MS = 35_000L

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(QUICK_SEC, TimeUnit.SECONDS).readTimeout(QUICK_SEC, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()
    }
    private val still by lazy { http.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    /** The name of the phone's browser without the mark of a page inside an app. */
    private val ua: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(Lumen.app) }.getOrNull()?.replace("; wv)", ")")?.replace(Regex(" Version/[\\d.]+"), "")
            ?: "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"
    }

    private fun ask(url: String) = Request.Builder().url(url).header("User-Agent", ua).header("Accept-Language", "ru,en;q=0.7").header("Cookie", "SOCS=CAI; CONSENT=YES+")

    /** The address behind the redirects of "Share" links: the site itself is not asked for its page. */
    fun follow(id: String, link: String): String {
        var url = link
        for (k in 0 until 6) {
            if (!Retell.leads(url)) break
            val next = try {
                still.newCall(ask(url).build()).execute().use { r -> if (r.isRedirect) r.header("Location")?.let { r.request.url.resolve(it)?.toString() } else null }
            } catch (e: IOException) {
                RemakeLog.w(id, "redirect of ${url.take(100)}: ${e.message}")
                null
            } ?: break
            url = next
        }
        return Retell.clean(url).also { if (it != link) RemakeLog.i(id, "leads to $it") }
    }

    fun get(url: String): Pair<ByteArray, String> = http.newCall(ask(url).header("Accept", "*/*").build()).execute().use { r ->
        if (!r.isSuccessful) error("HTTP ${r.code}")
        val b = r.body ?: error("no body")
        if (b.contentLength() > MOST) error("too large")
        val src = b.source()
        src.request(MOST)
        src.buffer.readByteArray() to r.request.url.toString()
    }
    private const val MOST = 15_000_000L

    /** HTML and address of [url] by the client of the phone's browser name. */
    fun modern(url: String): Pair<String, String> = http.newCall(ask(url).header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8").build()).execute().use { r ->
        if (!r.isSuccessful) error("HTTP ${r.code}")
        val bytes = (r.body ?: error("no body")).source().let { it.request(5_000_000); it.buffer.readByteArray() }
        News.text(bytes, r.body?.contentType()?.charset()?.name()) to r.request.url.toString()
    }

    /**
     * [url] opened in the phone's browser without a window; its HTML once [ready] likes it, or whatever there is at the
     * end of the time. Worker thread.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun browser(url: String, ready: (String, String) -> Boolean): Pair<String, String> {
        val main = Handler(Looper.getMainLooper())
        val web = AtomicReference<WebView?>()
        val bad = AtomicReference<String?>()
        /** Runs [f] on the main thread and waits for what it gives through its argument. */
        fun <T> onMain(f: ((T?) -> Unit) -> Unit): T? {
            val got = AtomicReference<T?>()
            val latch = CountDownLatch(1)
            main.post { runCatching { f { got.set(it); latch.countDown() } }.onFailure { bad.set(it.message ?: it.javaClass.simpleName); latch.countDown() } }
            latch.await(8, TimeUnit.SECONDS)
            return got.get()
        }
        try {
            onMain<Unit> { done ->
                web.set(WebView(Lumen.app).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = ua
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mediaPlaybackRequiresUserGesture = true
                    // the pictures are taken by their addresses later
                    settings.blockNetworkImage = true
                    webViewClient = object : WebViewClient() {
                        @Deprecated("Deprecated in Java")
                        override fun shouldOverrideUrlLoading(view: WebView, u: String): Boolean = !u.startsWith("http")
                        // without this a page that breaks the browser would take the app with it
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { bad.set("the page broke the browser"); return true }
                    }
                    // a page lays itself out only in a frame of some size
                    layout(0, 0, 1080, 2200)
                    loadUrl(url)
                })
                done(Unit)
            }
            bad.get()?.let { error(it) }
            val end = System.currentTimeMillis() + BROWSER_MS
            var last: Pair<String, String>? = null
            while (System.currentTimeMillis() < end) {
                for (k in 0 until 5) { BgTasks.checkpoint(); Thread.sleep(300) }
                bad.get()?.let { error(it) }
                val now = onMain<Pair<String, String>> { done ->
                    val w = web.get() ?: return@onMain done(null)
                    w.evaluateJavascript("document.documentElement ? document.documentElement.outerHTML : ''") { s ->
                        done((runCatching { JSONTokener(s).nextValue() as? String }.getOrNull().orEmpty()) to w.url.orEmpty())
                    }
                }?.takeIf { it.first.length > 200 && it.second.startsWith("http") } ?: continue
                // the same twice: the page has stopped growing
                if (last != null && last.first.length == now.first.length && ready(now.first, now.second)) return now
                last = now
            }
            return last ?: error("the browser got nothing")
        } finally {
            main.post { web.getAndSet(null)?.let { runCatching { it.stopLoading(); it.destroy() } } }
        }
    }

    /** The first way that gives a page [ready] likes; the last error when none does. */
    fun load(id: String, url: String, say: (String) -> Unit, ready: (String, String) -> Boolean): Pair<String, String> {
        var short: Pair<String, String>? = null
        var fail: Exception? = null
        val ways = listOf<Pair<String, () -> Pair<String, String>>>(
            "request" to { RemakeNews.load(url, wait = QUICK_SEC.toInt() * 1000) },
            "modern client" to { modern(url) },
            "browser" to { say(t("Сайт не отвечает на простой запрос, открываю его как браузер…", "The site ignores a plain request, opening it like a browser…")); browser(url, ready) }
        )
        for ((name, way) in ways) {
            BgTasks.checkpoint()
            try {
                val got = way()
                if (ready(got.first, got.second)) { RemakeLog.i(id, "page by $name: ${got.first.length} chars of HTML"); return got }
                RemakeLog.w(id, "page by $name: no text in ${got.first.length} chars of HTML")
                short = got
            } catch (e: Exception) {
                if (e is CancellationException || e is InterruptedException) throw e
                RemakeLog.w(id, "page by $name ${url.take(150)}: ${e.javaClass.simpleName}: ${e.message}")
                fail = e
            }
        }
        return short ?: throw fail!!
    }
}
