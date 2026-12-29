/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A WebView without network that plays a page of [HtmlShow] on its virtual clock. It lives on a virtual display of its
 * own, drawn by the GPU into the surface of [cam], so no screen of the app has to be open. Every step paints its number
 * in a strip under the picture: [HtmlCam.await] knows for sure which moment it sees. Used from one worker thread.
 */
internal class HtmlHost(private val ctx: Context, private val w: Int, private val h: Int, private val cam: HtmlCam, private val alive: () -> Unit) : java.io.Closeable {
    /** The page does not play: the message is for the author (and the AI that fixes it). */
    class PageError(msg: String) : Exception(msg)

    private val main = Handler(Looper.getMainLooper())
    private var display: VirtualDisplay? = null
    private var window: Presentation? = null
    private var web: WebView? = null
    @Volatile private var pageReady: (() -> Unit)? = null
    @Volatile private var dead = false
    @Volatile private var failure = ""
    private var ticket = 0

    @SuppressLint("SetJavaScriptEnabled")
    private fun make(c: Context): WebView = WebView(c).also { w ->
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
        }
        w.isVerticalScrollBarEnabled = false
        w.isHorizontalScrollBarEnabled = false
        w.setBackgroundColor(Color.BLACK)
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

    private fun <T : Any> onMain(f: () -> T): T {
        val q = ArrayBlockingQueue<Result<T>>(1)
        main.post { q.offer(runCatching(f)) }
        return (await(q, 30) ?: error("main thread is busy")).getOrThrow()
    }

    private fun open() = onMain {
        // the short side is 360 CSS pixels as on a phone, on every device the same
        val dpi = 160 * minOf(w, h) / 360
        val d = (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).createVirtualDisplay("lumen-html", w, h + HtmlShow.STRIP, dpi, cam.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY) ?: error("no virtual display")
        display = d
        val p = object : Presentation(ctx, d.display, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                val v = make(context)
                web = v
                setContentView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }
        p.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            setWindowAnimations(0)
        }
        window = p
        p.show()
    }

    /** From any thread; the encoder and the surface are closed by their owner after this. */
    override fun close() {
        val end = java.util.concurrent.CountDownLatch(1)
        main.post {
            runCatching { web?.apply { (parent as? ViewGroup)?.removeView(this); destroy() } }
            web = null
            runCatching { window?.dismiss() }
            runCatching { display?.release() }
            end.countDown()
        }
        runCatching { end.await(5, TimeUnit.SECONDS) }
    }

    private fun gone(): Nothing = throw PageError(t("страница слишком тяжёлая для телефона: WebView остановился. Выберите 720p или попросите ИИ упростить графику",
        "the page is too heavy for the phone: the WebView stopped. Choose 720p or ask the AI for simpler graphics"))

    private fun <T : Any> await(q: ArrayBlockingQueue<T>, sec: Long): T? {
        val end = System.currentTimeMillis() + sec * 1000
        while (System.currentTimeMillis() < end) {
            q.poll(200, TimeUnit.MILLISECONDS)?.let { return it }
            if (dead) gone()
            alive()
        }
        return null
    }

    private fun text(r: String?): String = runCatching { JSONArray("[$r]").getString(0) }.getOrDefault(r.orEmpty())

    private fun js(script: String): String {
        val q = ArrayBlockingQueue<String>(1)
        main.post { web?.evaluateJavascript(script) { q.offer(it ?: "null") } ?: q.offer("null") }
        return text(await(q, 60) ?: throw PageError(t("страница не отвечает: возможно, бесконечный цикл в коде", "the page does not answer: maybe an endless loop in the code")))
    }

    private fun check(s: String) {
        if (s.startsWith("ERR:")) throw PageError(s.removePrefix("ERR:").trim())
    }

    /** Loads [html] (made by [HtmlShow.page]) and brings it to its first frame with the stage over the whole picture. */
    fun load(html: String) {
        open()
        for (i in 0 until 100) {
            if (onMain { (web?.width ?: 0) > 0 }) break
            Thread.sleep(50)
        }
        val ready = ArrayBlockingQueue<Boolean>(1)
        onMain {
            pageReady = { ready.offer(true) }
            web?.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            true
        }
        await(ready, 60) ?: throw PageError(t("страница не загрузилась", "the page did not load"))
        for (i in 0 until 100) {
            if (js("window.__lv?__lv.ready():'ERR:'").let { it.contains('x') && !it.startsWith("0x") }) break
            Thread.sleep(50)
        }
        check(js("window.__lv?__lv.start():'ERR:no page'"))
    }

    private fun num(ms: Double) = String.format(java.util.Locale.US, "%.2f", ms)

    /** Moves the page through [times] (ms of the page) without pictures. */
    fun run(times: List<Double>) = times.chunked(15).forEach { l ->
        alive()
        check(js("__lv.run([" + l.joinToString(",") { num(it) } + "])"))
    }

    /** Subtitles of [HtmlSubs.json], drawn from the next [ask] on. */
    fun subs(json: String) = check(js("__lv.subs($json)"))

    /** What the page is and does, for the journal. */
    fun info(): String = js("window.__lv?__lv.info():'no page'")

    /** Milliseconds a step of the page takes so far. */
    fun cost(): Double = js("''+__lv.cost()").toDoubleOrNull() ?: 0.0

    /** Brings the page to [ms]; [waitFrame] then waits until this very moment is in [cam]. */
    fun ask(ms: Double, cap: Pair<Int, Int>? = null) {
        val n = ++ticket
        main.post {
            web?.evaluateJavascript("__lv.go(" + num(ms) + "," + n + (if (cap == null) "" else "," + cap.first + "," + cap.second) + ")") { r -> text(r).let { if (it.startsWith("ERR:")) failure = it } }
        }
    }

    fun waitFrame() {
        var since = System.currentTimeMillis()
        var asleep = false
        val power = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        while (!cam.await(ticket and HtmlShow.MARKS, 250)) {
            alive()
            if (dead) gone()
            if (failure.isNotEmpty()) check(failure)
            if (!power.isInteractive) {
                // some phones stop drawing with the screen off: the work goes on when it is lit again
                asleep = true
                since = System.currentTimeMillis()
            } else if (asleep || System.currentTimeMillis() - since > 4000) {
                // the frame was lost: the same moment is painted again
                asleep = false
                main.post { web?.evaluateJavascript("__lv.again()", null) }
                if (System.currentTimeMillis() - since > 45_000) throw PageError(t("кадр не нарисовался: страница слишком тяжёлая для телефона", "the frame was not drawn: the page is too heavy for the phone"))
            }
        }
        if (failure.isNotEmpty()) check(failure)
    }
}
