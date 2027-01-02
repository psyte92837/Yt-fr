/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView

/** The options of a translation, the same in the Share sheet and on the screen. Every change is remembered. */
class DubForm(private val a: LumenBase, private val redraw: () -> Unit) {
    var durMs = 0L
    private var more = false
    private var info: TextView? = null

    private fun set(f: (Dub.Opt) -> Dub.Opt) {
        DubJob.opt = f(DubJob.opt)
        redraw()
    }

    fun build(c: Col) = c.run {
        val o = DubJob.opt
        val signed = YaAccount.token != null
        h2(t("Голос", "Voice"))
        add(segBar(ctx, listOf(t("Живой", "Live"), t("Обычный", "Plain")), if (o.voice == Dub.VOICE_LIVE) 0 else 1) { i -> set { it.copy(voice = if (i == 0) Dub.VOICE_LIVE else Dub.VOICE_PLAIN) } }, 4)
        when {
            o.voice == Dub.VOICE_PLAIN -> muted(t("Без входа в аккаунт", "No sign-in needed"))
            o.target != "ru" -> muted(t("Живые голоса говорят только по-русски — будет обычный голос", "Live voices speak Russian only — the plain voice will be used"))
            o.proxy.isNotEmpty() -> muted(t("Через прокси живые голоса не работают — будет обычный голос", "Live voices do not work through a proxy — the plain voice will be used"))
            signed -> muted(t("Вход в Яндекс выполнен. Если живых голосов для видео нет, будет обычный.", "Signed in to Yandex. If a video has no live voices, the plain one is used."))
            else -> {
                muted(t("Нужен вход в Яндекс. Без него будет обычный голос.", "Needs a Yandex sign-in. Without it the plain voice is used."))
                button(t("Войти в Яндекс", "Sign in to Yandex"), style = BtnStyle.TONAL) { YaLoginActivity.open(a) }
            }
        }
        h2(t("Файл", "File"))
        add(segBar(ctx, listOf(t("🎬 Видео", "🎬 Video"), t("🎵 Только звук", "🎵 Sound only")), if (o.video) 0 else 1) { i -> set { it.copy(video = i == 0) } }, 4)
        if (o.video) spinner(t("Качество", "Quality"), Dub.QUALITIES.map { it to "${it}p" }, o.quality) { q -> set { it.copy(quality = q) } }
        val sounds = listOfNotNull(
            Dub.SOUND_OVER to t("Поверх оригинала", "Over the original"), Dub.SOUND_ONLY to t("Только перевод", "Translation only"),
            (Dub.SOUND_TWO to t("Две дорожки", "Two tracks")).takeIf { o.video })
        spinner(t("Звук", "Sound"), sounds, o.sound) { s -> set { it.copy(sound = s) } }
        when (o.sound) {
            Dub.SOUND_OVER -> spinner(t("Громкость оригинала", "Volume of the original"), near(listOf(5, 10, 20, 35, 50), o.under).map { it to "$it%" }, o.under) { v -> set { it.copy(under = v) } }
            Dub.SOUND_TWO -> muted(t("Первая дорожка — перевод, вторая — оригинал. Мессенджеры играют только первую.", "The first track is the translation, the second the original. Messengers play only the first."))
            else -> muted(t("Музыка и звуки видео тоже пропадут", "The music and sounds of the video go too"))
        }
        section(t("Ещё настройки", "More settings"), Dub.langName(o.target) + if (o.proxy.isNotEmpty()) " · " + o.proxy else "", more, { more = it; redraw() }) { extra(this, o, signed) }
        info = add(text(ctx, "", 13f, color = Palette.MUTED), 8)
        showSize()
    }

    /** [list] with [v] in it, so the chosen value is always shown. */
    private fun near(list: List<Int>, v: Int) = (list + v).distinct().sorted()

    private fun extra(c: Col, o: Dub.Opt, signed: Boolean) = c.run {
        spinner(t("Перевести на", "Translate to"), Dub.TARGETS.map { it to Dub.langName(it) }, o.target) { l -> set { it.copy(target = l) } }
        spinner(t("Язык видео", "Language of the video"), Dub.SOURCES.map { it to Dub.langName(it) }, o.source) { l -> set { it.copy(source = l) } }
        spinner(t("Громкость перевода", "Volume of the translation"), near(listOf(100, 150, 200), o.gain).map { it to "$it%" }, o.gain) { v -> set { it.copy(gain = v) } }
        if (o.sound == Dub.SOUND_OVER) check(t("В паузах возвращать громкость оригинала", "Bring the original back in the pauses"), o.duck) { v -> set { it.copy(duck = v) } }
        button(t("Прокси: ", "Proxy: ") + o.proxy.ifEmpty { t("нет, напрямую", "none, direct") }, style = BtnStyle.TEXT) {
            a.prompt(t("Прокси vot-worker", "A vot-worker proxy"), t("Адрес, например vot.example.com. Пусто — напрямую к Яндексу. Владелец прокси увидит, какие видео вы переводите.",
                "Address, for example vot.example.com. Empty — straight to Yandex. The owner of the proxy will see which videos you translate."), o.proxy) { s ->
                if (s.isNotBlank() && Dub.host(s).isEmpty()) a.toast(t("Это не похоже на адрес", "This does not look like an address"))
                else set { it.copy(proxy = s) }
            }
        }
        if (signed) button(t("Выйти из Яндекса", "Sign out of Yandex"), style = BtnStyle.TEXT) {
            YaAccount.signOut()
            redraw()
        } else button(t("Вставить токен Яндекса", "Paste a Yandex token"), style = BtnStyle.TEXT) {
            a.prompt(t("Токен OAuth Яндекса", "Yandex OAuth token"), t("Если вход на странице не получается", "If the sign-in page does not work")) { s ->
                if (s.isNotBlank()) YaAccount.use(s)
                redraw()
            }
        }
        muted(t("Ссылка на видео, а для новых видео и его звук отправляются Яндексу. Это неофициальный доступ: он может перестать работать.",
            "The link of the video, and for new videos its sound, go to Yandex. The access is unofficial: it may stop working."))
    }

    fun showSize() {
        val o = DubJob.opt
        info?.text = (if (durMs > 0) t("Длина ", "Length ") + StudioCuts.stamp(durMs) + " · ≈ " + "%.0f".format(Dub.sizeMb(durMs, o)) + t(" МБ", " MB") + " · " else "") +
            if (o.video) t("сохранится в Фильмы/Lumen", "saved to Movies/Lumen") else t("сохранится в Музыка/Lumen", "saved to Music/Lumen")
    }
}

/** "Download with a translation" in the Share menu of YouTube: options in a sheet, the work goes on in the background. */
class DubShareActivity : LumenBase() {
    private var url = ""
    private var title = ""
    private var box: Col? = null
    private var titleView: TextView? = null
    private val form = DubForm(this) { fill() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        url = Regex("""https?://\S+""").findAll(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()).map { it.value }.firstOrNull { YtQuery.videoIdFromUrl(it) != null }.orEmpty()
        if (url.isEmpty()) {
            toast(t("Нет ссылки на видео YouTube", "No YouTube video link"))
            return finish()
        }
        title = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
        DubActivity.askNotifications(this)
        bottomSheet(t("Скачать с переводом", "Download with a translation"), onDismiss = { finish() }) { dismiss ->
            titleView = add(text(ctx, title.ifBlank { t("Загрузка…", "Loading…") }, 14f, bold = true), 4).apply { maxLines = 2 }
            box = Col(ctx, 0).also { add(it.root, 0) }
            fill()
            button(t("Скачать с переводом", "Download with a translation"), primary = true) {
                DubJob.start(applicationContext, url, title)
                toast(t("Перевожу в фоне — прогресс в уведомлении", "Translating in the background — progress is in the notification"))
                dismiss()
            }
            button(t("Открыть в Lumen…", "Open in Lumen…"), style = BtnStyle.TEXT) {
                DubActivity.open(this@DubShareActivity, url)
                dismiss()
            }
        }
        Lumen.async({
            val i = org.schabi.newpipe.extractor.stream.StreamInfo.getInfo(org.schabi.newpipe.extractor.ServiceList.YouTube, url)
            i.name.orEmpty() to i.duration * 1000L
        }, { e -> if (!isDestroyed) titleView?.text = t("Не удалось открыть видео: ", "Cannot open the video: ") + (e.message ?: e.javaClass.simpleName).take(160) }) { (n, d) ->
            if (isDestroyed) return@async
            title = n
            titleView?.text = n
            form.durMs = d
            form.showSize()
        }
    }

    override fun onResume() {
        super.onResume()
        // back from the sign-in
        fill()
    }

    private fun fill() {
        val c = box ?: return
        c.root.removeAllViews()
        form.build(c)
    }
}

/** The screen of translations: a link, the options, what is being made and the done files. */
class DubActivity : LumenBase() {
    companion object {
        fun open(ctx: Context, url: String = "") = ctx.startActivity(Intent(ctx, DubActivity::class.java).apply { if (url.isNotBlank()) putExtra("url", url) })

        fun askNotifications(a: LumenBase) {
            if (android.os.Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
                a.requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 3)
        }
    }

    private var link = ""
    private var edit: android.widget.EditText? = null
    private var done: List<Dub.Done> = emptyList()
    private val states = HashMap<String, TextView>()
    private val form = DubForm(this) { render() }

    private val watcher: () -> Unit = {
        if (!isDestroyed) {
            val now = DubJob.running()
            if (now.map { it.key }.toSet() != states.keys) load()
            else now.forEach { if (it.message.isNotBlank()) states[it.key]?.text = it.message }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        link = savedInstanceState?.getString("link") ?: intent.getStringExtra("url").orEmpty()
        BgTasks.watchers += watcher
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("url")?.takeIf { it.isNotBlank() }?.let {
            edit = null
            link = it
            render()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("link", typed())
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroy() {
        BgTasks.watchers -= watcher
        super.onDestroy()
    }

    private fun typed() = edit?.text?.toString() ?: link

    /** The list without the files deleted in the gallery. */
    private fun load() {
        render()
        Lumen.async({ DubJob.list().filter { DubJob.exists(applicationContext, it) } }) {
            if (isDestroyed || it == done) return@async
            done = it
            render()
        }
    }

    private fun render() {
        link = typed()
        val c = Col(this)
        c.muted(t("Видео с YouTube с русским, английским или казахским закадровым переводом Яндекса — файлом на телефон.",
            "A YouTube video with the Russian, English or Kazakh voice-over of Yandex — as a file on the phone."))
        edit = c.edit(t("Ссылка на видео YouTube", "Link of a YouTube video"), link)
        form.build(c)
        c.button(t("Скачать с переводом", "Download with a translation"), primary = true) { start() }
        states.clear()
        for (task in DubJob.running()) {
            c.muted(task.title)
            states[task.key] = c.working(task.message.ifBlank { t("Начинаю…", "Starting…") }).first
            c.button(t("■ Остановить", "■ Stop"), style = BtnStyle.TEXT) { BgTasks.stop(task) }
        }
        if (done.isNotEmpty()) c.card {
            h2(t("Готовые", "Done"))
            for (d in done) {
                p((if (d.video) "🎬 " else "🎵 ") + d.title.ifBlank { d.name }, 14f)
                muted(Dub.langName(d.target) + " · " + (if (d.live) t("живой голос", "live voice") else t("обычный голос", "plain voice")) + " · " + "%.1f".format(d.bytes / 1_048_576.0) + t(" МБ", " MB"))
                row(
                    btn(ctx, t("Открыть", "Open"), style = BtnStyle.TEXT) { go { DubJob.viewIntent(this@DubActivity, d) } },
                    btn(ctx, t("Поделиться", "Share"), style = BtnStyle.TEXT) { go { DubJob.shareIntent(this@DubActivity, d) } },
                    btn(ctx, t("Убрать", "Remove"), style = BtnStyle.TEXT) {
                        DubJob.forget(d)
                        load()
                        toast(t("Убрано из списка, файл остался в галерее", "Off the list, the file stays in the gallery"))
                    }
                )
            }
        }
        c.h2(t("Если Яндекс не подошёл", "If Yandex does not suit"))
        c.button(t("Дубляж через Gemini, до 10 минут", "Dubbing with Gemini, up to 10 minutes"), style = BtnStyle.TEXT) { RemakeActivity.open(this, url().orEmpty()) }
        page(t("Скачать с переводом", "Download with a translation"), c.root, keepScroll = true)
    }

    private fun url(): String? = MediaLink.playable(typed().trim())

    private fun start() {
        val u = url() ?: return toast(t("Вставьте ссылку на видео YouTube", "Paste a link of a YouTube video"))
        askNotifications(this)
        DubJob.start(this, u, "")
        edit = null
        link = ""
        render()
    }

    private fun go(f: () -> Intent) {
        runCatching { startActivity(f()) }.onFailure {
            L.w("dub", "open: ${it.message}")
            toast(t("Нет приложения для этого файла", "No app for this file"))
        }
    }
}

/** Sign in on the page of Yandex itself: Lumen sees only the code Yandex gives at the end, never the password. */
class YaLoginActivity : LumenBase() {
    companion object {
        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, YaLoginActivity::class.java))
    }

    private val attempt = YaAuth.attempt()
    private var web: WebView? = null
    private var ended = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val w = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            // Yandex offers a WebView fewer ways to sign in than a browser
            settings.userAgentString = settings.userAgentString.replace("; wv)", ")").replace(Regex("""Version/\S+ """), "")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url
                    if (YaAuth.isBack(u.toString())) return back(u.toString())
                    if (!request.isForMainFrame || u.scheme == "https" && YaAuth.isYandex(u.host.orEmpty())) return false
                    if (u.scheme == "https") openUrl(u.toString())
                    return true
                }

                // a redirect of the server does not always come to the method above
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    if (YaAuth.isBack(url)) back(url)
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    finish()
                    return true
                }
            }
        }
        web = w
        page(t("Вход в Яндекс", "Yandex sign-in"), w, scroll = false)
        w.loadUrl(YaAuth.pageUrl(attempt))
    }

    private fun back(url: String): Boolean {
        if (ended) return true
        ended = true
        web?.stopLoading()
        val code = YaAuth.code(attempt, url)
        if (code == null) {
            toast(t("Вход не выполнен", "Not signed in"))
            finish()
            return true
        }
        Lumen.async({ YaAccount.finish(attempt, code) }, { e ->
            L.w("dub", "sign-in: ${e.message}")
            toast(e.message ?: t("Вход не выполнен", "Not signed in"))
            finish()
        }) {
            toast(t("Вход выполнен, живые голоса включены", "Signed in, the live voices are on"))
            finish()
        }
        return true
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }
}
