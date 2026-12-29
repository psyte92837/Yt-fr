/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A WebView without network that plays a page of [HtmlShow] on its virtual clock and gives its frames as pictures.
 * The view has the size of the video in pixels and is shown small in the box of [attach]: it must stay in the window
 * while it draws. [load] and the results of [frame] are waited for on a worker thread.
 */
class HtmlHost(private val act: Activity) {
    /** The page does not play: the message is for the author (and the AI that fixes it). */
    class PageError(msg: String) : Exception(msg)

    private var web: WebView? = null
    private var pageReady: (() -> Unit)? = null
    @Volatile private var dead = false
    private var ticket = 0L

    @SuppressLint("SetJavaScriptEnabled")
    private fun make(): WebView = WebView(act).also { w ->
        w.settings.apply {
            javaScriptEnabled = true
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            useWideViewPort = true
            // the font size of the phone must not move the texts of the video
            textZoom = 100
            offscreenPreRaster = true
        }
        w.isVerticalScrollBarEnabled = false
        w.isHorizontalScrollBarEnabled = false
        w.setBackgroundColor(Color.BLACK)
        w.setOnTouchListener { _, _ -> true }
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            // nothing leaves the phone: every request except inline data is answered empty
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (request.url.scheme == "data" || request.url.scheme == "blob") null
                else WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

            override fun onPageFinished(view: WebView, url: String?) {
                pageReady?.invoke()
                pageReady = null
            }

            // a page too heavy for the phone must not take the app with it
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                dead = true
                if (web === view) web = null
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                return true
            }
        }
    }

    /** Puts a fresh view of [w]×[h] pixels into [box] of [boxW] pixels width (main thread). */
    fun attach(box: FrameLayout, boxW: Int, w: Int, h: Int) {
        destroy()
        dead = false
        val v = make()
        web = v
        box.clipChildren = true
        box.addView(v, FrameLayout.LayoutParams(w, h))
        v.pivotX = 0f
        v.pivotY = 0f
        v.scaleX = boxW / w.toFloat()
        v.scaleY = boxW / w.toFloat()
    }

    fun destroy() {
        web?.let { w ->
            (w.parent as? ViewGroup)?.removeView(w)
            w.destroy()
        }
        web = null
        pageReady = null
    }

    private fun gone(): Nothing = throw PageError(t("страница слишком тяжёлая для телефона: WebView остановился. Выберите 720p или попросите ИИ упростить графику",
        "the page is too heavy for the phone: the WebView stopped. Choose 720p or ask the AI for simpler graphics"))

    private fun <T : Any> await(q: ArrayBlockingQueue<T>, sec: Long): T? {
        val end = System.currentTimeMillis() + sec * 1000
        while (System.currentTimeMillis() < end) {
            q.poll(200, TimeUnit.MILLISECONDS)?.let { return it }
            if (dead) gone()
            if (act.isDestroyed) throw java.util.concurrent.CancellationException()
        }
        return null
    }

    private fun js(script: String): String {
        val q = ArrayBlockingQueue<String>(1)
        act.runOnUiThread { web?.evaluateJavascript(script) { q.offer(it ?: "null") } ?: q.offer("null") }
        val r = await(q, 30) ?: throw PageError(t("страница не отвечает: возможно, бесконечный цикл в коде", "the page does not answer: maybe an endless loop in the code"))
        return runCatching { JSONArray("[$r]").getString(0) }.getOrDefault(r)
    }

    private fun check(s: String) {
        if (s.startsWith("ERR:")) throw PageError(s.removePrefix("ERR:").trim())
    }

    /** Loads [html] (made by [HtmlShow.page]) and brings it to its first frame with the stage over the whole view. */
    fun load(html: String) {
        // the size of the page is the size of the view: wait for the layout first
        for (i in 0 until 60) {
            val q = ArrayBlockingQueue<Boolean>(1)
            act.runOnUiThread { q.offer(web?.let { it.isAttachedToWindow && it.width > 0 } ?: false) }
            if (await(q, 5) == true) break
            Thread.sleep(50)
        }
        val ready = ArrayBlockingQueue<Boolean>(1)
        act.runOnUiThread {
            pageReady = { ready.offer(true) }
            web?.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        }
        await(ready, 30) ?: throw PageError(t("страница не загрузилась", "the page did not load"))
        for (i in 0 until 40) {
            if (js("window.__lv?__lv.ready():'ERR:'").let { it.contains('x') && !it.startsWith("0x") }) break
            Thread.sleep(50)
        }
        check(js("window.__lv?__lv.start():'ERR:no page'"))
    }

    /** Moves the page to [ms] of its time without a picture. */
    fun step(ms: Double) = check(js("__lv.step(" + String.format(java.util.Locale.US, "%.2f", ms) + ")"))

    /** Asks for the frame at [ms] of the page drawn into [into]; the returned function waits for it. */
    fun frame(ms: Double, into: Bitmap): () -> Unit {
        val q = ArrayBlockingQueue<String>(1)
        val script = "__lv.step(" + String.format(java.util.Locale.US, "%.2f", ms) + ")"
        act.runOnUiThread {
            val w = web
            if (w == null) q.offer("ERR:closed") else w.evaluateJavascript(script) { r ->
                if (r == null || "ERR:" in r) q.offer(runCatching { JSONArray("[$r]").getString(0) }.getOrDefault("ERR:" + r)) else {
                    // the page has moved; the picture is right only when the changes have reached the view
                    w.postVisualStateCallback(++ticket, object : WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) {
                            q.offer(try {
                                into.eraseColor(Color.BLACK)
                                w.draw(Canvas(into))
                                "OK"
                            } catch (e: Throwable) {
                                "ERR:" + (e.message ?: e.javaClass.simpleName)
                            })
                        }
                    })
                }
            }
        }
        return { check(await(q, 30) ?: throw PageError(t("кадр не нарисовался: не сворачивайте приложение и не гасите экран во время сборки",
            "the frame was not drawn: keep the app open and the screen on while building"))) }
    }
}
