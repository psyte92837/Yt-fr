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
class DubForm(
    private val a: LumenBase, private val get: () -> Dub.Opt = { DubJob.opt }, private val put: (Dub.Opt) -> Unit = { DubJob.opt = it },
    private val redraw: () -> Unit
) {
    var durMs = 0L
    /** How many pieces are to be translated (0 — a whole video). */
    var pieces = 0
    private var more = false
    private var info: TextView? = null

    private fun set(f: (Dub.Opt) -> Dub.Opt) {
        put(f(get()).clean())
        redraw()
    }

    fun build(c: Col) = c.run {
        val o = get()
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
        if (o.video) {
            check(t("Субтитры в кадре", "Subtitles in the picture"), o.burn) { v -> set { it.copy(burn = v) } }
            if (o.burn) {
                lookStrip(a, o.style) { l -> set { x -> lookOver(TLook("", x.style, x.subY), l).let { x.copy(style = it.style, subY = it.y) } } }
                muted(t("Картинка пережимается, это дольше. Субтитры можно добавить и потом, в галерее.", "The picture is encoded again, it takes longer. Subtitles can also be added later, in the gallery."))
            }
        }
        if (pieces > 1) check(t("Темы одного видео в один файл", "Topics of one video into one file"), o.join) { v -> set { it.copy(join = v) } }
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
        val o = get()
        info?.text = (if (durMs > 0) t("Длина ", "Length ") + StudioCuts.stamp(durMs) + " · ≈ " + "%.0f".format(Dub.sizeMb(durMs, o)) + t(" МБ", " MB") + " · " else "") +
            if (o.video) t("сохранится в Фильмы/Lumen", "saved to Movies/Lumen") else t("сохранится в Музыка/Lumen", "saved to Music/Lumen")
    }
}

private fun ownLooks() = TransLooks.from(Lumen.prefs.getString("trans_looks", "").orEmpty())
private fun lookName(l: TLook) = TextStyles.of(l.style)?.let { TextStyles.name(it, I18n.ru) }.orEmpty()

private fun lookCard(a: LumenBase, l: TLook, now: String, onPick: (TLook) -> Unit) =
    TplPicker.textCard(a, java.io.File(a.cacheDir, "looks").also { it.mkdirs() }, StudioEditStore.styleDir(a), TextStyles.of(l.style) ?: TextStyles.ALL.first(), l.name, lookName(l), l.style == now) { onPick(l) }

/** What [onPick] of [looks] gave, put over the look [was]: a style alone keeps the place and the size chosen before. */
fun lookOver(was: TLook, got: TLook): TLook = (if (got.y.isNaN()) was.copy(style = got.style) else got).clean()

/** Live samples of the own and the ready looks in a row that scrolls sideways, and the way to all styles of Clips. */
fun Col.lookStrip(a: LumenBase, now: String, onPick: (TLook) -> Unit) {
    val list = ownLooks() + TransLooks.builtIn()
    // the style used now is always among them, and first
    val all = if (list.any { it.style == now }) list.sortedByDescending { it.style == now } else listOfNotNull(TextStyles.of(now)?.let { TLook(TextStyles.name(it, I18n.ru), it.id, Float.NaN) }) + list
    val row = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
    for (l in all) row.addView(lookCard(a, l, now, onPick), android.widget.LinearLayout.LayoutParams(ctx.dp(164), -2).apply { marginEnd = ctx.dp(8) })
    add(android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }, 8)
    button(t("Все ${TextStyles.ALL.size} стилей из «Роликов»", "All ${TextStyles.ALL.size} styles of Clips"), style = BtnStyle.TONAL) { looks(a, now, onPick) }
}

/** Looks of subtitles with live samples: own templates, ready ones and every style of Clips. A style alone comes with no height (NaN), see [lookOver]. */
fun looks(a: LumenBase, now: String, onPick: (TLook) -> Unit) =
    TplPicker.texts(a, java.io.File(a.cacheDir, "looks").also { it.mkdirs() }, StudioEditStore.styleDir(a), now, t("Вид субтитров", "Look of the subtitles"), top = { dismiss ->
        fun cards(l: List<TLook>) = add(android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL }.also { box -> TplPicker.grid(ctx, box, l.map { lookCard(a, it, now) { x -> dismiss(); onPick(x) } }) }, 0)
        val own = ownLooks()
        if (own.isNotEmpty()) {
            h2(t("Мои шаблоны", "My templates"))
            cards(own)
            button(t("Удалить свой шаблон…", "Delete an own template…"), style = BtnStyle.TEXT) {
                dismiss()
                Dlg(a).setTitle(t("Какой удалить?", "Which one to delete?")).setItems(own.map { it.name }.toTypedArray()) { _, i ->
                    Lumen.prefs.edit().putString("trans_looks", TransLooks.json(own - own[i])).apply()
                    a.toast(t("Шаблон удалён", "The template is deleted"))
                }.show()
            }
        }
        h2(t("Для переводов", "For translations"))
        cards(TransLooks.builtIn())
        h2(t("Все стили из «Роликов»", "All styles of Clips"))
    }) { st -> onPick(TLook(TextStyles.name(st, I18n.ru), st.id, Float.NaN)) }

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
        val list = TransLink.of(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
        if (url.isEmpty() && list != null) return TransLink.sheet(this, list) { finish() }
        if (url.isEmpty()) {
            toast(t("Нет ссылки на видео, канал или плейлист YouTube", "No link of a YouTube video, channel or playlist"))
            return finish()
        }
        title = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
        TransActivity.askNotifications(this)
        bottomSheet(t("Скачать с переводом", "Download with a translation"), onDismiss = { finish() }) { dismiss ->
            titleView = add(text(ctx, title.ifBlank { t("Загрузка…", "Loading…") }, 14f, bold = true), 4).apply { maxLines = 2 }
            val was = muted("")
            val target = DubJob.opt.target
            Lumen.async({ YtQuery.videoIdFromUrl(url)?.let { TransDb.voicedAt(it, target) } ?: 0L }, { }) { at ->
                if (isDestroyed) return@async
                if (at > 0) was.text = t("✓ Это видео уже озвучено ", "✓ This video was voiced over on ") + Fmt.dateTime(at) else was.visibility = android.view.View.GONE
            }
            box = Col(ctx, 0).also { add(it.root, 0) }
            fill()
            button(t("Скачать с переводом", "Download with a translation"), primary = true) {
                DubJob.start(applicationContext, url, title)
                toast(t("Перевожу в фоне — прогресс в уведомлении", "Translating in the background — progress is in the notification"))
                dismiss()
            }
            button(t("Открыть в Lumen…", "Open in Lumen…"), style = BtnStyle.TEXT) {
                TransActivity.open(this@DubShareActivity, url)
                dismiss()
            }
            if (list != null) for ((s, f) in TransLink.actions(this@DubShareActivity, list)) button(s.substringAfter(' '), style = BtnStyle.TEXT) { f(); dismiss() }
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
