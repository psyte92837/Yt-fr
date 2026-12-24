/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * "🎓 Lesson": an HTML5 page written by an AI (the one of the app, or any chat: copy the task, paste the answer) becomes an
 * MP4 with a voice-over. The page runs in a WebView without network on the clock of [StudioPage]; see [PageHost].
 */
class StudioPageActivity : LumenBase() {
    companion object {
        private const val REQ_FILE = 7430
        private const val FPS = 30
        /** Frames per second between the pictures of a preview: enough for the timers of a page. */
        private const val STEP = 15

        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, StudioPageActivity::class.java))
    }

    private object Prefs {
        private val p get() = Lumen.prefs
        var topic: String
            get() = p.getString("studio_page_topic", "") ?: ""
            set(v) = p.edit().putString("studio_page_topic", v).apply()
        var aspect: StudioAspect
            get() = StudioAspect.of(p.getString("studio_page_aspect", "16:9") ?: "16:9")
            set(v) = p.edit().putString("studio_page_aspect", v.id).apply()
        var seconds: Int
            get() = p.getInt("studio_page_seconds", 30)
            set(v) = p.edit().putInt("studio_page_seconds", v).apply()
        var voice: Boolean
            get() = p.getBoolean("studio_page_voice", true)
            set(v) = p.edit().putBoolean("studio_page_voice", v).apply()
        var savedAs: String
            get() = p.getString("studio_page_saved", "") ?: ""
            set(v) = p.edit().putString("studio_page_saved", v).apply()
    }

    private val dir by lazy { File(filesDir, "lumen/studio/page").apply { mkdirs() } }
    private val pageFile by lazy { File(dir, "page.html") }
    private val video by lazy { File(dir, "Lumen_Lesson.mp4") }
    private val host by lazy { PageHost(this) }
    private var page = ""
    /** "" (idle), "ai", "preview" or "build". */
    private var busy = ""
    @Volatile private var cancel = false
    private var previews: List<Bitmap> = emptyList()
    private var warning = ""
    private var topicEdit: EditText? = null
    private var statusView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = if (pageFile.exists()) pageFile.readText() else ""
        render()
    }

    override fun onStart() {
        super.onStart()
        host.shown = true
    }

    override fun onStop() {
        host.shown = false
        saveTopic()
        super.onStop()
    }

    override fun onDestroy() {
        cancel = true
        host.destroy()
        super.onDestroy()
    }

    private fun alive() = !isFinishing && !isDestroyed

    private fun saveTopic() {
        topicEdit?.let { Prefs.topic = it.text.toString().trim() }
    }

    private fun status(s: String) = runOnUiThread { statusView?.text = s }

    // ---------- the page ----------

    private fun textLang(s: String) = Studio.voiceLang(StudioPrefs.voiceLang, EdgeTts.detectLang(s), Settings.lang)

    /** The task for a new page, or null when there is no topic. */
    private fun request(): String? {
        saveTopic()
        if (Prefs.topic.isEmpty()) {
            toast(t("Напишите тему урока", "Write the topic of the lesson"))
            return null
        }
        return StudioPage.brief(Prefs.topic, Prefs.aspect, Prefs.seconds, Prefs.voice, Studio.langName(textLang(Prefs.topic)))
    }

    /** A new page instead of the present one, with "Undo"; the preview starts at once. */
    private fun take(raw: String) {
        if (!StudioPage.looksLikePage(raw)) return toast(t("Не похоже на HTML-страницу", "This does not look like an HTML page"))
        val old = page
        put(StudioPage.extract(raw))
        if (!alive()) return
        if (old.isNotEmpty()) snack(t("Страница заменена", "The page was replaced"), t("Отменить", "Undo")) {
            if (busy.isEmpty()) {
                put(old)
                render()
            }
        }
        preview()
    }

    private fun put(p: String) {
        page = p
        previews = emptyList()
        warning = ""
        runCatching { pageFile.writeText(p) }.onFailure { L.w("studio", "page: ${it.message}") }
    }

    private fun ask(prompt: String) {
        val prov = try {
            AiTasks.requireProvider()
        } catch (e: Exception) {
            return err(e)
        }
        busy = "ai"
        render()
        Lumen.async({ Llm.complete(prov, prov.smartModel, StudioPage.SYSTEM, prompt, maxTokens = 24_000, task = "studio_page", pid = "studio").text }, { e ->
            busy = ""
            if (alive()) {
                render()
                err(e) { ask(prompt) }
            }
        }) { answer ->
            busy = ""
            if (alive()) render()
            take(answer)
        }
    }

    private fun change() {
        if (page.length > StudioPage.MAX_EDIT) return toast(t("Страница слишком большая для правки через ИИ", "The page is too large to be changed by AI"))
        prompt(t("Что изменить?", "What to change?"), t("Например: крупнее текст, добавь пример с графиком", "For example: larger text, add an example with a chart"), multiline = true) { wish ->
            if (wish.isBlank()) return@prompt
            val sec = StudioPage.durationMs(page).let { if (it > 0) (it / 1000).toInt() else Prefs.seconds }
            val text = StudioPage.cues(page).joinToString(" ") { it.say }.ifBlank { Prefs.topic.ifBlank { StudioPage.title(page) } }
            ask(StudioPage.brief(Prefs.topic, Prefs.aspect, sec, Prefs.voice, Studio.langName(textLang(text)), page, wish))
        }
    }

    private fun copyTask() {
        val s = RelayText.request("studio_page", StudioPage.SYSTEM, request() ?: return, false, null, false, "")
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Lumen", s))
        toast(t("Скопировано. Вставьте в чат, а его ответ верните сюда.", "Copied. Paste it into the chat and bring its answer here."))
    }

    private fun paste() {
        val s = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (s.isBlank()) toast(t("Буфер пуст", "The clipboard is empty"))
        else if (s.trimStart().startsWith(RelayText.HEAD)) toast(t("Это само задание — скопируйте ответ чата", "This is the task itself — copy the answer of the chat"))
        else take(s)
    }

    private fun pick() {
        try {
            // chats and file managers call these files by many types
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_FILE)
        } catch (e: Exception) {
            err(e)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != REQ_FILE || resultCode != RESULT_OK) return
        Lumen.async({
            val out = java.io.ByteArrayOutputStream()
            contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > StudioPage.MAX_PAGE) error(t("Файл больше 8 МБ", "The file is over 8 MB"))
                }
            }
            out.toString("UTF-8")
        }, { if (alive()) err(it) }) { if (alive() && busy.isEmpty()) take(it) }
    }

    // ---------- pictures ----------

    private fun lengthMs(): Long = StudioPage.durationMs(page).takeIf { it > 0 } ?: (Prefs.seconds * 1000L)

    /** Finds the stage of [p] and starts it from the beginning in a view of the size of the video; returns that size (worker thread). */
    private fun start(p: String, short: Int): Pair<Int, Int> {
        val (dw, dh) = StudioPage.design(Prefs.aspect)
        host.load(p, dw, dw, dh)
        val st = host.measure()
        val (w, h) = if (st.found) StudioPage.outSize(st.w, st.h, short) else Prefs.aspect.size(short)
        host.load(p, if (st.found) st.w else dw, w, h)
        host.only()
        return w to h
    }

    private fun work(kind: String, job: () -> Unit, done: () -> Unit) {
        if (busy.isNotEmpty() || page.isBlank()) return
        saveTopic()
        busy = kind
        cancel = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        render()
        fun end() {
            busy = ""
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        Lumen.async({ job() }, { e ->
            end()
            if (alive()) {
                render()
                if (e !is CancellationException) err(e)
            }
        }) {
            end()
            done()
            if (alive()) render()
        }
    }

    private fun check() {
        BgTasks.checkpoint()
        if (cancel) throw CancellationException()
    }

    private fun preview() {
        val p = page
        val len = lengthMs()
        var shots: List<Bitmap> = emptyList()
        var bad = ""
        work("preview", {
            val (w, h) = start(p, 720)
            val times = WebLayer.previewTimes(len).map { (it * 1000).toLong() }
            val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            var at = 0L
            shots = times.map { ms ->
                while (at < ms) {
                    check()
                    host.to(at.toDouble())
                    at += 1000 / STEP
                }
                host.to(ms.toDouble())
                host.draw(full) { check() }
                Bitmap.createScaledBitmap(full, 480, 480 * h / w, true)
            }
            full.recycle()
            bad = host.pageError
        }) {
            previews = shots
            warning = bad
        }
    }

    private fun build() {
        val p = page
        val len = lengthMs()
        val speak = Prefs.voice
        val app = applicationContext
        val tmp = File(dir, "build.mp4")
        var bad = ""
        work("build", {
            val cues = if (speak) StudioPage.cues(p) else emptyList()
            val (rate, voiced) = if (cues.isEmpty()) 24_000 to emptyList() else
                StudioVoice.read(app, cues.map { it.say }, textLang(cues.joinToString(" ") { it.say }), "page_tts", { cancel }) { status(it) }
            val pcm = voiced.map { it?.first ?: ShortArray(0) }
            val time = PageTime(len, cues, pcm.map { Studio.durationMs(it.size, rate) })
            check()
            val audio = if (cues.isEmpty()) null else StudioAudio.encodeAac(time.mix(pcm, rate), rate, { cancel }) { }
            status(t("Подготовка страницы…", "Preparing the page…"))
            val (w, h) = start(p, StudioPrefs.quality)
            val frames = Studio.frameCount(time.totalMs, FPS)
            val enc = FrameEncoder(tmp, w, h, FPS, audio)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val argb = IntArray(w * h)
            val began = System.currentTimeMillis()
            var ok = false
            try {
                for (f in 0 until frames) {
                    check()
                    host.to(time.pageAt(f * 1000L / FPS))
                    host.draw(bmp) { check() }
                    bmp.getPixels(argb, 0, w, 0, 0, w, h)
                    enc.frame(f, argb) { cancel }
                    if (f % 10 == 0 || f == frames - 1) {
                        val left = if (f > 20) (System.currentTimeMillis() - began) * (frames - f - 1) / (f + 1) / 1000 else -1
                        val eta = if (left >= 0) "${left / 60}:" + "%02d".format(left % 60) else ""
                        status(t("Кадры ${f + 1}/$frames", "Frames ${f + 1}/$frames") + if (eta.isNotEmpty()) t(" · осталось ~$eta", " · ~$eta left") else "")
                    }
                }
                enc.finish(frames)
                ok = true
            } finally {
                enc.close(ok)
                bmp.recycle()
            }
            status(t("Сохранение…", "Saving…"))
            video.delete()
            if (!tmp.renameTo(video)) error("rename failed")
            Prefs.savedAs = StudioJob.saveToMovies(app, video, "Lumen_Lesson_" + System.currentTimeMillis() / 1000 + ".mp4")
            bad = host.pageError
        }) { warning = bad }
    }

    // ---------- layout ----------

    private fun render() {
        saveTopic()
        topicEdit = null
        statusView = null
        val c = Col(this)
        c.add(StudioActivity.tabs(this, StudioActivity.PAGE_TAB) { i -> if (i != StudioActivity.PAGE_TAB) StudioActivity.openTab(this, i) }, 0)
        if (busy.isNotEmpty()) {
            working(c)
            // the page is drawn at the top of the screen, where it is always visible
            return page(t("🎓 Урок", "🎓 Lesson"), c.root)
        }
        host.detach()
        c.muted(t("Обучающий ролик из HTML5-анимации: ИИ пишет страницу, телефон снимает её по кадрам и собирает MP4 с озвучкой.",
            "An educational video of an HTML5 animation: AI writes the page, the phone takes its frames and builds an MP4 with a voice-over."))
        topicCard(c)
        if (page.isNotBlank()) {
            pageCard(c)
            videoCard(c)
        }
        page(t("🎓 Урок", "🎓 Lesson"), c.root, keepScroll = true)
    }

    private fun working(c: Col) {
        val first = when (busy) {
            "ai" -> t("ИИ пишет страницу…", "AI writes the page…")
            "preview" -> t("Снимаю кадры для проверки…", "Taking frames for a check…")
            else -> t("Озвучка…", "Voice-over…")
        }
        statusView = c.working(first).first
        if (busy == "ai") return
        val bw = resources.displayMetrics.widthPixels - dp(48)
        val box = FrameLayout(this).apply { setBackgroundColor(0xFF202024.toInt()) }
        host.attach(box, bw, dp(300))
        c.add(box, 8)
        c.muted(t("Держите экран открытым: страница рисуется, только пока видна.", "Keep this screen open: the page is drawn only while it is visible."))
        c.button(t("Остановить", "Stop"), style = BtnStyle.OUTLINED) { cancel = true }
    }

    private fun topicCard(c: Col) = c.card {
        add(text(ctx, t("1. Тема", "1. Topic"), Type.TITLE_M, bold = true), 0)
        topicEdit = edit(t("Чему учит ролик? Например: как работает HTTP-запрос", "What does it teach? For example: how an HTTP request works"), Prefs.topic, multiline = true)
        spinner(t("Кадр", "Frame"), StudioAspect.entries.map { it to it.label }, Prefs.aspect) { Prefs.aspect = it }
        spinner(t("Длина", "Length"), StudioPage.SECONDS.map { it to t("$it с", "$it s") }, Prefs.seconds) { Prefs.seconds = it }
        check(t("🎙 Озвучка (бесплатный голос Edge, нужен интернет)", "🎙 Voice-over (free Edge voice, needs internet)"), Prefs.voice) { Prefs.voice = it }
        button(t("✨ Сделать с ИИ в приложении", "✨ Make it with the AI of the app"), primary = page.isBlank(), style = if (page.isBlank()) null else BtnStyle.TONAL) { request()?.let { ask(it) } }
        muted(t("Или без ключа: скопируйте задание в Gemini, Claude или ChatGPT и вставьте ответ. Подойдёт и готовый файл .html.",
            "Or without a key: copy the task to Gemini, Claude or ChatGPT and paste the answer. A ready .html file works too."))
        row(
            btn(ctx, t("📋 Скопировать задание", "📋 Copy the task"), style = BtnStyle.TONAL) { copyTask() },
            btn(ctx, t("Вставить ответ", "Paste the answer"), style = BtnStyle.TONAL) { paste() }
        )
        row(
            btn(ctx, t("📥 Открыть файл", "📥 Open a file"), style = BtnStyle.TEXT) { pick() },
            btn(ctx, t("🧪 Пример", "🧪 Example"), style = BtnStyle.TEXT) { take(StudioPage.sample()) }
        )
    }

    private fun pageCard(c: Col) = c.card {
        add(text(ctx, t("2. Проверка", "2. Check"), Type.TITLE_M, bold = true), 0)
        val cues = StudioPage.cues(page).size
        muted(listOfNotNull(StudioPage.title(page).takeIf { it.isNotEmpty() }?.let { "«$it»" }, Studio.clock(lengthMs()),
            if (cues > 0) t("фраз озвучки: $cues", "voice-over phrases: $cues") else t("без озвучки в коде", "no voice-over in the code")).joinToString(" · "))
        for (w in StudioPage.problems(page)) add(text(ctx, "⚠ $w", 14f), 4)
        if (warning.isNotEmpty()) add(text(ctx, t("⚠ Ошибка в коде страницы: ", "⚠ An error in the code of the page: ") + warning, 14f), 4)
        previews.chunked(2).forEach { pair ->
            add(LinearLayout(ctx).apply {
                pair.forEach { b ->
                    addView(ImageView(ctx).apply {
                        setImageBitmap(b)
                        adjustViewBounds = true
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        contentDescription = t("Кадр ролика", "Frame of the video")
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
                }
            }, 4)
        }
        row(
            btn(ctx, t("👁 Кадры", "👁 Frames"), style = BtnStyle.TONAL) { preview() },
            btn(ctx, t("✏️ Изменить с ИИ", "✏️ Change with AI"), style = BtnStyle.TONAL) { change() }
        )
    }

    private fun videoCard(c: Col) = c.card {
        add(text(ctx, t("3. Ролик", "3. Video"), Type.TITLE_M, bold = true), 0)
        button(t("🎬 Собрать видео", "🎬 Build the video"), primary = true) { build() }
        if (!video.exists()) return@card
        add(text(ctx, "✅ " + t("Сохранено в галерею: ", "Saved to the gallery: ") + Prefs.savedAs.ifBlank { video.name }, 14f, bold = true), 12)
        row(
            btn(ctx, t("▶ Открыть", "▶ Open")) { openVideo() },
            btn(ctx, t("↗ Поделиться", "↗ Share"), style = BtnStyle.TONAL) { ReportKit.share(this@StudioPageActivity, video, false, video.name, "video/mp4") },
            btn(ctx, t("✏️ В Редактор", "✏️ To the Editor"), style = BtnStyle.TEXT) { startActivity(StudioEditorActivity.intentFor(this@StudioPageActivity, video)) }
        )
    }

    private fun openVideo() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(StudioJob.uriOf(this, video), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            ReportKit.share(this, video, false, video.name, "video/mp4")
        }
    }
}

/**
 * The WebView of a page that is filmed. It has the size of the video in real pixels and is shown scaled down; [draw] waits
 * until the page has come to the time of [to] and draws the whole of it (not a canvas only) into a bitmap. Everything but
 * [attach], [detach] and [destroy] is called on a worker thread.
 */
class PageHost(private val act: Activity) {
    /** The screen is visible: a hidden WebView makes no frames, so [draw] waits. */
    @Volatile var shown = true
    /** The first error of the scripts of the page. */
    @Volatile var pageError = ""
        private set

    private var web: WebView? = null
    private var ready: (() -> Unit)? = null
    private var boxW = 1
    private var boxH = 1

    @SuppressLint("SetJavaScriptEnabled")
    private fun view(): WebView = web ?: WebView(act).also { w ->
        w.settings.apply {
            javaScriptEnabled = true
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            useWideViewPort = true
            loadWithOverviewMode = true
            // the font size of the phone must not change the picture
            textZoom = 100
        }
        w.setBackgroundColor(Color.WHITE)
        w.isVerticalScrollBarEnabled = false
        w.isHorizontalScrollBarEnabled = false
        w.setOnTouchListener { _, _ -> true }
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            // nothing leaves the phone: every request except inline data is answered empty
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (request.url.scheme == "data") null else WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

            override fun onPageFinished(view: WebView, url: String?) {
                ready?.invoke()
                ready = null
            }
        }
        web = w
    }

    /** Shows the page in [parent], at most [maxW]×[maxH] pixels. */
    fun attach(parent: FrameLayout, maxW: Int, maxH: Int) {
        boxW = maxW
        boxH = maxH
        val w = view()
        if (w.parent !== parent) {
            (w.parent as? ViewGroup)?.removeView(w)
            parent.addView(w, FrameLayout.LayoutParams(1280, 720))
        }
        size(1280, 720)
    }

    fun detach() {
        web?.let { w -> (w.parent as? ViewGroup)?.removeView(w) }
    }

    fun destroy() {
        detach()
        web?.destroy()
        web = null
    }

    private fun size(w: Int, h: Int) {
        val v = web ?: return
        val k = minOf(boxW.toFloat() / w, boxH.toFloat() / h)
        v.pivotX = 0f
        v.pivotY = 0f
        v.scaleX = k
        v.scaleY = k
        v.layoutParams = FrameLayout.LayoutParams(w, h)
        (v.parent as? ViewGroup)?.let { p -> p.layoutParams = p.layoutParams?.apply { width = (w * k).toInt(); height = (h * k).toInt() } }
    }

    private fun js(script: String): String {
        val q = ArrayBlockingQueue<String>(1)
        act.runOnUiThread {
            val w = web
            if (w == null) q.offer("null") else w.evaluateJavascript(script) { q.offer(it ?: "null") }
        }
        val r = q.poll(30, TimeUnit.SECONDS) ?: throw CanvasHost.LayerError(t("WebView не ответил", "The WebView gave no answer"))
        return runCatching { JSONArray("[$r]").getString(0) }.getOrDefault(r)
    }

    /** Loads [page] with a viewport of [cssW] CSS pixels into a view of [w]×[h] real pixels. */
    fun load(page: String, cssW: Int, w: Int, h: Int) {
        pageError = ""
        val sized = CountDownLatch(1)
        act.runOnUiThread {
            size(w, h)
            web?.post { sized.countDown() }
        }
        sized.await(3, TimeUnit.SECONDS)
        for (i in 0 until 60) {
            if (web?.width == w && web?.height == h) break
            Thread.sleep(50)
        }
        val html = StudioPage.prepare(page, cssW, w / act.resources.displayMetrics.density.toDouble() / cssW)
        val latch = CountDownLatch(1)
        act.runOnUiThread {
            ready = { latch.countDown() }
            web?.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        }
        if (!latch.await(20, TimeUnit.SECONDS)) throw CanvasHost.LayerError(t("Страница не загрузилась", "The page did not load"))
        if (js("window.__lumen?'OK':'NO'") != "OK") throw CanvasHost.LayerError(t("Страница не запустилась", "The page did not start"))
    }

    fun measure(): PageStage = JSONObject(js("__lumen.measure()")).let { PageStage(it.optInt("w"), it.optInt("h"), it.optBoolean("found")) }

    /** Leaves only the stage on the screen, over the whole view. */
    fun only() {
        js("__lumen.only()")
    }

    /** Moves the page forward to [ms]. */
    fun to(ms: Double) {
        val r = js("__lumen.to(" + String.format(java.util.Locale.US, "%.3f", ms) + ")")
        if (r.startsWith("ERR:") && pageError.isEmpty()) pageError = r.removePrefix("ERR:")
    }

    /** The picture of the page as it is now; [check] throws when the work was stopped. */
    fun draw(out: Bitmap, check: () -> Unit) {
        while (!shown) {
            check()
            Thread.sleep(200)
        }
        val latch = CountDownLatch(1)
        var failed: Throwable? = null
        act.runOnUiThread {
            val w = web ?: return@runOnUiThread latch.countDown()
            // called when the changes made by the last script are in the next drawing
            w.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    try {
                        val c = Canvas(out)
                        c.drawColor(Color.WHITE)
                        w.draw(c)
                    } catch (e: Throwable) {
                        failed = e
                    }
                    latch.countDown()
                }
            })
        }
        var waited = 0
        while (!latch.await(500, TimeUnit.MILLISECONDS)) {
            check()
            // the time on another screen does not count
            if (shown && ++waited > 40) throw CanvasHost.LayerError(t("Страница перестала рисоваться", "The page stopped drawing"))
        }
        failed?.let { throw it }
    }
}
