/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** The section "Translations": a new translation, projects with a search in topics, the gallery, the history and the journal. */
class TransActivity : LumenBase() {
    companion object {
        private const val SHOWN = 100
        const val MAKE = 0
        const val JOBS = 1
        const val PROJECTS = 2
        const val GALLERY = 3
        const val HISTORY = 4
        const val LOG = 5
        private const val PICK = 71

        fun intent(ctx: Context, tab: Int = MAKE, url: String = ""): Intent = Intent(ctx, TransActivity::class.java).putExtra("tab", tab).apply { if (url.isNotBlank()) putExtra("url", url) }
        fun open(ctx: Context, url: String = "") = ctx.startActivity(intent(ctx, MAKE, url).apply { if (ctx !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })

        fun askNotifications(a: LumenBase) {
            if (android.os.Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
                a.requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 3)
        }

        fun pickIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/html", "application/xhtml+xml", "application/json", "text/plain", "application/octet-stream"))

        /** Reads a picked file of sources. Worker thread. */
        fun read(ctx: Context, uri: android.net.Uri): TPack {
            val b = (ctx.contentResolver.openInputStream(uri) ?: error(t("Файл не открывается", "The file cannot be opened"))).use { inp ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(1 shl 16)
                while (out.size() <= TransFile.MAX_CHARS) { val n = inp.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                out.toByteArray()
            }
            return pack(String(b))
        }

        fun pack(s: String): TPack = TransFile.parse(s) ?: error(t("В файле не нашлось источников. Скопируйте промпт и попросите ИИ сделать файл по нему.", "No sources found in the file. Copy the prompt and ask an AI to make the file by it."))

        /** The request for an AI: what to look for is typed first. */
        fun promptSheet(a: LumenBase) = a.bottomSheet(t("Промпт для нового файла", "Prompt for a new file")) { dismiss ->
            muted(t("Отправьте промпт любому ИИ с поиском в интернете. Ответ сохраните как .html или просто скопируйте и загрузите сюда.",
                "Send the prompt to any AI that can search the web. Save the answer as .html or just copy it, and load it here."))
            val q = edit(t("Что найти: темы, языки, сколько", "What to find: topics, languages, how many"), multiline = true)
            button(t("Скопировать промпт", "Copy the prompt"), primary = true) {
                TransUi.copy(a, TransFile.prompt(q.text.toString().trim()))
                dismiss()
            }
            button(t("Отправить в приложение…", "Send to an app…"), style = BtnStyle.TEXT) {
                a.shareText(TransFile.PROTOCOL, TransFile.prompt(q.text.toString().trim()))
                dismiss()
            }
        }
    }

    private var tab = MAKE
    private var link = ""
    private var edit: android.widget.EditText? = null
    private var find = ""
    private var kind = 0
    private var onlyBad = false
    private var works: List<TransDb.Work> = emptyList()
    private var gone: Set<Long> = emptySet()
    private var projects: List<TransDb.Project> = emptyList()
    private var lines: List<TransDb.Line> = emptyList()
    private var jobs: List<TransDb.Job> = emptyList()
    private var show = 0L
    private var loaded = false
    private val states = HashMap<String, TextView>()
    private var known: Set<String> = emptySet()
    private var player: TransPlayer? = null
    private val form = DubForm(this) { render() }

    private val watcher: () -> Unit = {
        if (!isDestroyed) {
            val now = DubJob.running()
            // the lists are read again only when a translation begins or ends, not on every step
            if (now.map { it.key }.toSet() != known) load()
            now.forEach { if (it.message.isNotBlank()) states[it.key]?.text = it.message }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab") ?: intent.getIntExtra("tab", MAKE)
        link = savedInstanceState?.getString("link") ?: intent.getStringExtra("url").orEmpty()
        if (savedInstanceState == null) show = intent.getLongExtra("work", 0)
        BgTasks.watchers += watcher
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        keep()
        tab = intent.getIntExtra("tab", tab)
        intent.getStringExtra("url")?.takeIf { it.isNotBlank() }?.let { link = it }
        show = intent.getLongExtra("work", 0)
        load()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        keep()
        outState.putInt("tab", tab)
        outState.putString("link", link)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onPause() {
        player?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        BgTasks.watchers -= watcher
        player?.release()
        super.onDestroy()
    }

    /** What was typed survives the next build of the screen. */
    private fun keep() {
        val s = edit?.text?.toString() ?: return
        if (tab == MAKE) link = s else if (tab == GALLERY || tab == HISTORY) find = s
        edit = null
    }

    private fun load() {
        known = DubJob.running().map { it.key }.toSet()
        render()
        val bad = onlyBad
        Lumen.async({
            val w = TransDb.works()
            Loaded(w, w.filter { it.state == TransDb.W_DONE && !DubJob.exists(applicationContext, it) }.map { it.id }.toSet(), TransDb.projects(), TransDb.lines(bad), TransDb.jobs(), TransDb.voiced().size)
        }, { err(it) }) {
            if (isDestroyed) return@async
            loaded = true
            works = it.works
            gone = it.gone
            projects = it.projects
            lines = it.lines
            jobs = it.jobs
            voiced = it.voiced
            render()
            val w = works.firstOrNull { x -> x.id == show }
            show = 0
            if (w != null && w.id !in gone) preview(w)
        }
    }

    private var voiced = 0
    private class Loaded(val works: List<TransDb.Work>, val gone: Set<Long>, val projects: List<TransDb.Project>, val lines: List<TransDb.Line>, val jobs: List<TransDb.Job>, val voiced: Int)

    private fun render() {
        keep()
        states.clear()
        val c = Col(this)
        when (tab) {
            MAKE -> make(c)
            JOBS -> jobs(c)
            PROJECTS -> projects(c)
            GALLERY -> gallery(c)
            HISTORY -> history(c)
            else -> journal(c)
        }
        val tabs = tabBar(this, listOf(t("Перевод", "Translate"), t("Задания", "Jobs"), t("Проекты", "Projects"), t("Галерея", "Gallery"), t("История", "History"), t("Журнал", "Journal")), tab) {
            keep()
            tab = it
            load()
        }
        page(t("Переводы", "Translations"), c.root, header = tabs, keepScroll = true)
    }

    // ---------- new translation ----------

    private fun make(c: Col) {
        edit = c.edit(t("Ссылка на видео, канал или плейлист YouTube", "Link of a YouTube video, channel or playlist"), link)
        c.button(t("Скачать с переводом", "Download with a translation"), primary = true) { start() }
        running(c)
        form.build(c)
        c.h2(t("Если Яндекс не подошёл", "If Yandex does not suit"))
        c.button(t("Дубляж через Gemini, до 10 минут", "Dubbing with Gemini, up to 10 minutes"), style = BtnStyle.TEXT) { keep(); RemakeActivity.open(this, MediaLink.playable(link.trim()).orEmpty()) }
    }

    private fun running(c: Col) {
        for (task in DubJob.running()) {
            c.p(task.title, 14f)
            states[task.key] = c.working(task.message.ifBlank { t("Начинаю…", "Starting…") }).first
            c.button(t("■ Остановить", "■ Stop"), style = BtnStyle.TEXT) { BgTasks.stop(task) }
        }
        val waiting = works.count { it.state == TransDb.W_WAIT }
        if (waiting > 0) c.note("schedule", t("Ждут очереди: $waiting", "Waiting in the queue: $waiting"), t("Снять", "Clear")) {
            Lumen.async({ TransDb.clearQueue() }, { err(it) }) { load() }
        }
    }

    private fun start() {
        keep()
        val u = MediaLink.playable(link.trim()) ?: return TransLink.of(link)?.let { TransLink.sheet(this, it) } ?: toast(t("Вставьте ссылку на видео YouTube", "Paste a link of a YouTube video"))
        askNotifications(this)
        fun go() {
            DubJob.start(this, u, "")
            link = ""
            toast(t("Поставлено в очередь", "Added to the queue"))
            render()
        }
        val target = DubJob.opt.target
        Lumen.async({ YtQuery.videoIdFromUrl(u)?.let { TransDb.voicedAt(it, target) } ?: 0L }, { go() }) { at ->
            if (isDestroyed) return@async
            if (at == 0L) go() else confirm(t("Это видео уже озвучено", "This video is voiced over already"), t("Готово ", "Made on ") + Fmt.dateTime(at) + t(". Перевести ещё раз?", ". Translate it again?"), t("Перевести", "Translate")) { go() }
        }
    }

    // ---------- the base of the voiced ----------

    private fun voicedSheet() {
        var all: List<TransDb.Voiced> = emptyList()
        var s = ""
        bottomSheet(t("Уже озвученные", "Voiced over already"), onDismiss = { if (!isDestroyed) load() }) {
            muted(t("Lumen помнит эти ролики, даже если файл и запись в истории удалены, и пропускает их при поиске. Нажмите на ролик, чтобы открыть его или забыть.",
                "Lumen remembers these videos even when the file and the history entry are deleted, and skips them when searching. Tap a video to open or forget it."))
            button(t("Добавить ссылками", "Add by links"), style = BtnStyle.TONAL) {
                prompt(t("Уже озвученные ролики", "Videos voiced over already"), t("Ссылки на видео", "Links of videos"), "") { text ->
                    val l = LinkList.videoIds(text)
                    val target = DubJob.opt.target
                    if (l.isEmpty()) toast(t("Нет ссылок на видео YouTube", "No links of YouTube videos"))
                    else Lumen.async({ TransDb.addVoiced(l, target) to TransDb.voiced() }, { err(it) }) { (n, now) -> all = now; toast(t("Добавлено: $n", "Added: $n")); refreshVoiced?.invoke() }
                }
            }
            val box = Col(ctx, 0)
            val e = edit(t("Найти по названию или каналу", "Find by the title or the channel"))
            fun fill() {
                box.root.removeAllViews()
                val w = s.trim().lowercase()
                val l = all.filter { w.isEmpty() || w in (it.title + " " + it.channel + " " + it.vid).lowercase() }
                box.muted(t("Роликов: ${l.size}", "Videos: ${l.size}") + if (l.size > SHOWN) t(", показаны первые $SHOWN", ", the first $SHOWN are shown") else "")
                for (v in l.take(SHOWN)) box.item("check", v.title.ifBlank { v.vid }, listOf(v.channel, Dub.langName(v.lang), if (v.sec > 0) StudioCuts.stamp(v.sec * 1000) else "", Fmt.date(v.at)).filter { it.isNotBlank() }.joinToString(" · ")) {
                    bottomSheet(v.title.ifBlank { v.vid }) { close ->
                        item("play_arrow", t("Смотреть оригинал", "Watch the original"), trail = Trail.None) { close(); PlayerActivity.open(this@TransActivity, "https://www.youtube.com/watch?v=" + v.vid) }
                        item("delete", t("Забыть", "Forget"), t("Lumen снова сможет найти и озвучить этот ролик", "Lumen will be able to find and voice over this video again"), trail = Trail.None) {
                            close()
                            Lumen.async({ TransDb.forgetVoiced(v.vid, v.lang); TransDb.voiced() }, { err(it) }) { all = it; fill() }
                        }
                    }
                }
            }
            refreshVoiced = { fill() }
            e.addTextChangedListener(SimpleWatcher { s = it; fill() })
            add(box.root, 0)
            Lumen.async({ TransDb.voiced() }, { err(it) }) { all = it; fill() }
        }
    }
    private var refreshVoiced: (() -> Unit)? = null

    // ---------- jobs ----------

    private fun jobs(c: Col) {
        c.muted(t("Lumen сам соберёт ролики по вашим условиям, переведёт их в фоне и сложит в галерею. Например: 30 шортсов Joe Dispenza от 1 млн просмотров, с субтитрами.",
            "Lumen gathers videos by your conditions, translates them in the background and puts them in the gallery. For example: 30 Shorts of Joe Dispenza with over 1M views, with subtitles."))
        c.button(t("Новое задание", "New job"), primary = true) { startActivity(TransJobActivity.intent(this)) }
        c.button(t("Из канала или плейлиста", "From a channel or a playlist"), style = BtnStyle.TONAL) {
            prompt(t("Канал или плейлист", "A channel or a playlist"), t("Ссылка или @имя", "A link or @name"), TransLink.of(TransUi.pasted(this)).orEmpty()) { s ->
                TransLink.of(s)?.let { TransLink.sheet(this, it) } ?: toast(t("Это не ссылка на канал или плейлист", "Not a link of a channel or a playlist"))
            }
        }
        if (loaded && jobs.isEmpty()) c.empty(t("Заданий пока нет", "No jobs yet"), t("Создайте первое: что искать, сколько и с какими условиями", "Make the first one: what to look for, how many and with what conditions"))
        for (x in jobs) c.item(if (x.finding || x.waiting + x.running > 0) "autorenew" else if (x.bad > 0) "error" else "view_list", x.j.name, TransJobActivity.about(x) +
            when (x.j.repeat) { "h6" -> t("\nкаждые 6 часов", "\nevery 6 hours"); "day" -> t("\nкаждый день", "\nevery day"); "week" -> t("\nкаждую неделю", "\nevery week"); else -> "" }) { startActivity(TransJobActivity.intent(this, x.id)) }
    }

    // ---------- projects ----------

    private fun projects(c: Col) {
        c.muted(t("Загрузите список подкастов или каналов. Lumen найдёт их видео, соберёт таймкоды авторов и даст искать по темам.",
            "Load a list of podcasts or channels. Lumen finds their videos, collects the authors' timecodes and lets you search the topics."))
        c.button(t("Загрузить файл", "Load a file"), primary = true) { startActivityForResult(pickIntent(), PICK) }
        c.row(
            btn(this, t("Вставить из буфера", "Paste from the clipboard"), style = BtnStyle.TONAL) { fromClipboard() },
            btn(this, t("Промпт", "Prompt"), style = BtnStyle.TONAL) { promptSheet(this) }
        )
        if (loaded && projects.isEmpty()) c.empty(t("Проектов пока нет", "No projects yet"), t("Нет файла? Скопируйте промпт и попросите ИИ составить список.", "No file? Copy the prompt and ask an AI to make a list."))
        for (p in projects) c.item("folder", p.title, t("источников ${p.sources} · видео ${p.videos} · тем ${p.topics}", "sources ${p.sources} · videos ${p.videos} · topics ${p.topics}")) { TransProjectActivity.open(this, p.id) }
    }

    private fun fromClipboard() {
        val s = TransUi.pasted(this)
        if (s.isBlank()) return toast(t("Буфер пуст", "The clipboard is empty"))
        Lumen.async({ pack(s) }, { err(it) }) { offer(it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode == PICK && resultCode == RESULT_OK) Lumen.async({ read(applicationContext, uri) }, { err(it) }) { offer(it) }
    }

    /** What the file holds, before a project is made of it. */
    private fun offer(p: TPack) {
        if (isDestroyed) return
        bottomSheet(t("Новый проект", "New project")) { dismiss ->
            val name = edit(t("Название", "Name"), p.title.ifBlank { t("Источники ", "Sources ") + Fmt.dateTime(System.currentTimeMillis()) })
            p(t("Источников: ${p.items.size}, со ссылкой: ${p.items.count { it.url.isNotEmpty() }}", "Sources: ${p.items.size}, with a link: ${p.items.count { it.url.isNotEmpty() }}"))
            p.items.groupingBy { it.topic }.eachCount().filterKeys { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { m -> muted(m.entries.take(12).joinToString(" · ") { "${it.key} ${it.value}" }) }
            muted(p.items.take(5).joinToString(", ") { it.name } + if (p.items.size > 5) "…" else "")
            if (p.note.isNotBlank()) note("info", p.note)
            button(t("Создать проект", "Create the project"), primary = true) {
                val title = name.text.toString().trim().ifBlank { t("Без названия", "Untitled") }
                Lumen.async({ TransDb.addProject(title, p).also { TransDb.log(t("Новый проект: ", "New project: ") + "$title (${p.items.size})") } }, { err(it) }) { id -> TransProjectActivity.open(this@TransActivity, id) }
                dismiss()
            }
        }
    }

    // ---------- gallery and history ----------

    private fun found(l: List<TransDb.Work>): List<TransDb.Work> {
        val w = Timecodes.words(find)
        return if (w.isEmpty()) l else l.filter { x -> (x.head + " " + x.title).lowercase().let { s -> w.all { it in s } } }
    }

    private fun searchBox(c: Col) {
        edit = c.edit(t("Поиск по названию", "Search by name"), find) { render() }
    }

    private fun gallery(c: Col) {
        val done = works.filter { it.state == TransDb.W_DONE && it.id !in gone }
        if (done.isEmpty()) {
            if (loaded) c.empty(t("Готовых переводов пока нет", "No finished translations yet"), t("Они появятся здесь и в галерее телефона", "They will appear here and in the gallery of the phone"))
            return
        }
        searchBox(c)
        c.add(segBar(this, listOf(t("Все", "All"), t("Видео", "Video"), t("Звук", "Sound")), kind) { keep(); kind = it; render() }, 4)
        val list = found(done).filter { kind == 0 || (kind == 1) == it.video }
        if (list.isEmpty()) c.muted(t("Ничего не найдено", "Nothing found"))
        for (pair in list.take(200).chunked(2)) c.add(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            pair.forEachIndexed { i, w -> addView(cell(w), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(12) }) }
            if (pair.size == 1) addView(android.view.View(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(12) })
        }, 12)
    }

    private fun cell(w: TransDb.Work) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ripple(context, roundBg(0x00000000, 12f, context), Palette.ON_SURFACE)
        val img = android.widget.ImageView(context).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            background = roundBg(Palette.ACCENT_SOFT, 12f, context)
            clipToOutline = true
        }
        addView(img, LinearLayout.LayoutParams(-1, dp(92)))
        Thumbs.load(img, TransUi.thumb(w.vid))
        addView(text(context, (if (w.video) "" else "🎵 ") + w.head, 14f, bold = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(6), 0, 0) })
        addView(text(context, about(w), 12f, color = Palette.MUTED).apply { maxLines = 2 })
        setOnClickListener { preview(w) }
    }

    private fun about(w: TransDb.Work) = listOfNotNull(StudioCuts.stamp(w.durMs / 1000 * 1000).takeIf { w.durMs > 0 }, Dub.langName(w.opt.target),
        if (w.live) t("живой голос", "live voice") else t("обычный голос", "plain voice"), "%.0f".format(w.bytes / 1_048_576.0) + t(" МБ", " MB")).joinToString(" · ")

    private fun history(c: Col) {
        running(c)
        c.item("check", t("Уже озвученные", "Voiced over already") + if (voiced > 0) ": $voiced" else "", t("Их Lumen пропускает при поиске", "Lumen skips them when searching")) { voicedSheet() }
        if (works.isEmpty()) {
            if (loaded) c.empty(t("История пуста", "The history is empty"), t("Здесь будут все переводы, и удачные, и с ошибкой", "All translations will be here, both done and failed"))
            return
        }
        searchBox(c)
        for (w in found(works).take(200)) {
            val state = when {
                w.id in gone -> t("файл удалён из галереи", "the file was deleted from the gallery")
                w.state == TransDb.W_DONE -> about(w)
                w.state == TransDb.W_WAIT -> t("в очереди", "in the queue")
                w.state == TransDb.W_RUN -> t("в работе", "in progress")
                w.state == TransDb.W_STOPPED -> w.message.ifBlank { t("остановлено", "stopped") }
                else -> t("Ошибка: ", "Error: ") + w.message
            }
            val icon = when {
                w.id in gone -> "delete"
                w.state == TransDb.W_DONE -> "check"
                w.state == TransDb.W_ERROR -> "error"
                else -> "schedule"
            }
            c.item(icon, w.head, Fmt.dateTime(w.at) + "\n" + state) { if (w.state == TransDb.W_DONE && w.id !in gone) preview(w) else details(w) }
        }
    }

    /** A finished file: player and everything that can be done with it. */
    private fun preview(w: TransDb.Work) {
        player?.release()
        val pl = TransPlayer(this)
        player = pl
        bottomSheet(w.head, onDismiss = { pl.release(); if (player === pl) player = null }) { dismiss ->
            add(pl.view, 8)
            pl.open(TransUi.uri(w), start = true)
            muted(about(w) + if (w.title.isNotBlank() && w.title != w.head) "\n" + w.title else "")
            row(
                btn(ctx, t("Поделиться", "Share"), primary = true) { go { DubJob.shareIntent(this@TransActivity, w) } },
                btn(ctx, t("Открыть", "Open"), style = BtnStyle.TONAL) { pl.pause(); go { DubJob.viewIntent(this@TransActivity, w) } }
            )
            item("edit", t("Быстрый редактор", "Quick editor"), if (w.video) t("Субтитры и стиль, размытие, громкость оригинала и перевода, шаблоны", "Subtitles and style, blur, loudness of the original and of the translation, templates") else t("Громкость оригинала и перевода", "Loudness of the original and of the translation")) { dismiss(); TransEditActivity.open(this@TransActivity, w.id) }
            item("wand_stars", t("Придумать название и описание", "Write a title and a description"), t("Несколько вариантов, теги и хэштеги от Gemini", "Several variants, tags and hashtags by Gemini")) { dismiss(); TransPromoUi.open(this@TransActivity, w) }
            facts(this, w)
            more(this, w, dismiss)
        }
    }

    private fun details(w: TransDb.Work) = bottomSheet(w.head) { dismiss ->
        if (w.message.isNotBlank()) p(w.message)
        if (w.state == TransDb.W_ERROR) {
            fun report(f: (String) -> Unit) = Lumen.async({ TransReport.work(applicationContext, w) }, { err(it) }) { if (!isDestroyed) f(it) }
            row(
                btn(ctx, t("Копировать отчёт", "Copy the report"), style = BtnStyle.TONAL) { report { TransUi.copy(this@TransActivity, it) } },
                btn(ctx, t("Отправить", "Share"), style = BtnStyle.TONAL) { report { shareText("Lumen", it) } }
            )
        }
        muted(w.title.ifBlank { w.url })
        facts(this, w)
        more(this, w, dismiss)
    }

    private fun language(code: String) = java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.forLanguageTag(if (I18n.ru) "ru" else "en")).ifBlank { code }

    /** About the finished file itself. */
    private fun fileFacts(w: TransDb.Work): List<TFact> = if (w.state != TransDb.W_DONE) emptyList() else listOfNotNull(
        TFact("description", t("Имя файла", "File name"), w.name),
        TFact("folder", t("Папка", "Folder"), if (w.video) "Movies/Lumen" else "Music/Lumen"),
        TFact("timer", t("Длительность файла", "Length of the file"), StudioCuts.stamp(w.durMs / 1000 * 1000)).takeIf { w.durMs > 0 },
        TFact("save", t("Размер", "Size"), "%.1f".format(w.bytes / 1_048_576.0) + t(" МБ", " MB")),
        TFact("translate", t("Перевод", "Translation"), Dub.langName(w.opt.target) + ", " + if (w.live) t("живой голос Яндекса", "live voice of Yandex") else t("обычный голос Яндекса", "plain voice of Yandex")),
        TFact("schedule", t("Готов", "Made"), Fmt.dateTime(w.at))
    ) + w.cuts.map { c -> TFact("content_cut", t("Кусок ", "Piece ") + StudioCuts.stamp(c.fromMs) + " – " + StudioCuts.stamp(c.toMs), c.title, TransFacts.link(w.vid, c.fromMs), TransFacts.link(w.vid, c.fromMs)) }

    /** The card "About the video": a tap on a line copies it, the arrow opens the link. */
    private fun facts(c: Col, w: TransDb.Work) {
        var open = false
        val box = Col(this, 0)
        var meta: TMeta? = null
        var problem = ""
        var busy = false
        lateinit var show: () -> Unit
        fun ask(fresh: Boolean) {
            if (busy) return
            busy = true
            problem = ""
            show()
            Lumen.async({ (if (fresh) null else TransDb.meta(w.vid)) ?: DubJob.meta(w) }, {
                busy = false
                problem = NetWait.reason(it)
                if (!isDestroyed) show()
            }) {
                busy = false
                meta = it
                if (!isDestroyed) show()
            }
        }
        fun lines(l: List<TFact>) {
            for (f in l) box.item(f.symbol, f.name, f.show, trail = if (f.open.isEmpty()) Trail.None else Trail.Action("open_in_new", t("Открыть: ", "Open: ") + f.name) { web(f.open) }) { TransUi.copy(this, f.copy) }
        }
        show = {
            box.clear()
            box.section(t("О ролике", "About the video"), meta?.let { m ->
                listOfNotNull(m.channel.ifBlank { null }, if (m.views >= 0) Fmt.num(m.views) + t(" просмотров", " views") else null, if (m.likes >= 0) Fmt.num(m.likes) + t(" лайков", " likes") else null).joinToString(" · ")
            } ?: if (busy) t("Загружаю данные с YouTube…", "Loading the data from YouTube…") else t("Источник, канал, просмотры, лайки, файл", "Source, channel, views, likes, file"), open, { open = it; show(); if (it && meta == null && w.vid.isNotEmpty()) ask(false) }) {
                val m = meta
                val src = if (m == null) listOf(TFact("link", t("Ссылка", "Link"), w.url, open = w.url)) else TransFacts.source(m, w.vid, ::language, Fmt::num)
                val all = src + fileFacts(w)
                muted(t("Нажмите на строку, чтобы скопировать. Стрелка открывает ссылку.", "Tap a line to copy it. The arrow opens the link."))
                box.row(
                    btn(ctx, t("Копировать всё", "Copy all"), style = BtnStyle.TONAL) { TransUi.copy(this@TransActivity, TransFacts.text(all)) },
                    btn(ctx, t("Отправить ссылку", "Share the link"), style = BtnStyle.TONAL) { shareText(w.head, w.url) }
                )
                if (busy) muted(t("Загружаю данные с YouTube…", "Loading the data from YouTube…"))
                if (problem.isNotEmpty()) {
                    muted(t("YouTube не ответил: ", "YouTube did not answer: ") + problem)
                    box.button(t("Повторить", "Retry"), style = BtnStyle.TEXT) { ask(true) }
                }
                lines(src)
                if (m != null) {
                    if (m.about.isNotBlank()) {
                        val about = TransFile.plain(m.about).trim()
                        box.item("article", t("Описание", "Description"), about.replace('\n', ' ').take(120), trail = Trail.Action("content_copy", t("Копировать описание", "Copy the description")) { TransUi.copy(this@TransActivity, about) }) { showText(t("Описание", "Description"), about) }
                        val marks = Timecodes.parse(m.about, m.durMs)
                        if (marks.isNotEmpty()) marks.joinToString("\n") { StudioCuts.stamp(it.fromMs) + " " + it.title }.let { s ->
                            box.item("view_list", t("Таймкоды автора", "Timecodes of the author"), t("Тем: ", "Topics: ") + marks.size, trail = Trail.Action("content_copy", t("Копировать таймкоды", "Copy the timecodes")) { TransUi.copy(this@TransActivity, s) }) { showText(t("Таймкоды автора", "Timecodes of the author"), s) }
                        }
                    }
                    box.item("image", t("Обложка", "Cover"), t("Копировать ссылку на картинку", "Copy the link of the picture"), trail = Trail.Action("open_in_new", t("Открыть обложку", "Open the cover")) { web("https://i.ytimg.com/vi/${w.vid}/hqdefault.jpg") }) { TransUi.copy(this@TransActivity, "https://i.ytimg.com/vi/${w.vid}/hqdefault.jpg") }
                }
                box.h2(t("Файл", "File"))
                lines(fileFacts(w))
                if (m != null && !busy) {
                    muted(t("Просмотры и лайки на ", "Views and likes as of ") + Fmt.dateTime(m.at))
                    box.button(t("Обновить", "Refresh"), style = BtnStyle.TEXT) { ask(true) }
                }
            }
        }
        c.add(box.root, 0)
        show()
        if (w.vid.isNotEmpty()) ask(false)
    }

    private fun web(url: String) {
        player?.pause()
        go { Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)) }
    }

    private fun more(c: Col, w: TransDb.Work, dismiss: () -> Unit) {
        val busy = w.state == TransDb.W_RUN || w.state == TransDb.W_WAIT
        if (!busy) c.item("refresh", if (w.state == TransDb.W_DONE) t("Перевести заново", "Translate again") else t("Повторить", "Retry"), t("С теми же настройками", "With the same settings"), trail = Trail.None) {
            dismiss()
            if (w.state == TransDb.W_DONE) Lumen.async({ TransDb.addBatch(w.url, w.title, listOf(w.cuts), w.opt) }, { err(it) }) { DubJob.pump(applicationContext); load() }
            else { DubJob.again(this, w); load() }
        }
        c.item("open_in_new", t("Видео на YouTube", "The video on YouTube"), trail = Trail.None) { dismiss(); PlayerActivity.open(this, w.url) }
        c.item("receipt_long", t("Журнал этого перевода", "Journal of this translation"), trail = Trail.None) {
            dismiss()
            Lumen.async({ TransDb.lines(work = w.batch.takeIf { it > 0 } ?: w.id) }, { err(it) }) { showText(w.head, lineText(it).ifBlank { t("Записей нет", "No records") }) }
        }
        if (!busy) c.item("delete", t("Убрать из истории", "Remove from the history"), t("Файл в галерее телефона останется", "The file stays in the gallery of the phone"), trail = Trail.None, danger = true) {
            dismiss()
            Lumen.async({ TransDb.work(w.id).also { TransDb.deleteWork(w.id) } }, { err(it) }) { full ->
                undoable(t("Убрано из истории", "Removed from the history"), { load() }, { full?.let { f -> Lumen.async({ TransDb.restoreWork(f) }, { err(it) }) { load() } } })
            }
        }
    }

    private fun go(f: () -> Intent) {
        runCatching { startActivity(f()) }.onFailure {
            L.w("trans", "open: ${it.message}")
            toast(t("Нет приложения для этого файла", "No app for this file"))
        }
    }

    // ---------- journal ----------

    private fun lineText(l: List<TransDb.Line>) = TransReport.header(this) + "\n\n" + TransReport.steps(l)

    private fun journal(c: Col) {
        c.add(segBar(this, listOf(t("Все записи", "All records"), t("Только ошибки", "Errors only")), if (onlyBad) 1 else 0) { onlyBad = it == 1; load() }, 4)
        if (lines.isEmpty()) {
            if (loaded) c.empty(t("Записей нет", "No records"), t("Здесь видно каждый шаг переводов и поиска видео", "Every step of translations and of the search for videos is seen here"))
            return
        }
        c.row(
            btn(this, t("Копировать", "Copy"), style = BtnStyle.TONAL) { TransUi.copy(this, lineText(lines)) },
            btn(this, t("Отправить", "Share"), style = BtnStyle.TONAL) { shareText("Lumen", lineText(lines)) },
            btn(this, t("Очистить", "Clear"), style = BtnStyle.TEXT) {
                confirm(t("Очистить журнал?", "Clear the journal?"), t("История и файлы останутся", "The history and the files stay"), t("Очистить", "Clear"), danger = true) { Lumen.async({ TransDb.clearLog() }, { err(it) }) { load() } }
            }
        )
        for (l in lines) c.p(Fmt.dateTime(l.at) + "  " + l.text, 13f, if (l.bad) Palette.BAD else null)
    }
}
