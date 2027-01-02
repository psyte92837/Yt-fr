/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** A project of "Translations": its sources, their videos and the live search in the topics the authors marked. */
class TransProjectActivity : LumenBase() {
    companion object {
        private const val SEARCH = 0
        private const val VIDEOS = 1
        private const val SOURCES = 2
        private const val PICK = 72
        private const val FOUND_MAX = 500

        fun open(ctx: Context, id: Long) = ctx.startActivity(Intent(ctx, TransProjectActivity::class.java).putExtra("id", id))
    }

    private var id = 0L
    private var tab = SOURCES
    private var project: TransDb.Project? = null
    private var sources: List<TransDb.Source> = emptyList()
    private var videos: List<TransDb.Vid> = emptyList()
    private var hits: List<TransDb.Hit> = emptyList()
    private val pickedSources = HashSet<Long>()
    private val pickedVideos = HashSet<Long>()
    private val pickedTopics = LinkedHashMap<Long, TransDb.Hit>()
    private var query = ""
    private var topic = ""
    private var lang = ""
    private var ofSource = 0L
    private var ofPlist: TransDb.Plist? = null
    private var ofVideo: TransDb.Vid? = null
    private var list: RowList? = null
    private var bottom: LinearLayout? = null
    private var count: TextView? = null
    private var status: TextView? = null
    @Volatile private var asked = 0
    /** What was typed, in the languages of the topics, when only that found something. */
    @Volatile private var asWell = ""
    private var firstLoad = true
    private var wasRunning = false
    private val ask = Runnable { search() }

    private val watcher: () -> Unit = {
        if (!isDestroyed) {
            val task = TransScan.running(id)
            if ((task != null) != wasRunning) load() else if (task != null) status?.text = task.message
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getLongExtra("id", 0)
        savedInstanceState?.let { tab = it.getInt("tab"); query = it.getString("q").orEmpty(); firstLoad = false }
        BgTasks.watchers += watcher
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val now = intent.getLongExtra("id", id)
        if (now == id) return
        setIntent(intent)
        id = now
        pickedSources.clear(); pickedVideos.clear(); pickedTopics.clear()
        query = ""; topic = ""; lang = ""; ofSource = 0; ofPlist = null; ofVideo = null
        firstLoad = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
        outState.putString("q", query)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroy() {
        BgTasks.watchers -= watcher
        super.onDestroy()
    }

    private class Loaded(val p: TransDb.Project?, val s: List<TransDb.Source>, val v: List<TransDb.Vid>)

    private fun load() {
        val src = ofSource
        val pl = ofPlist?.id ?: 0
        Lumen.async({ Loaded(TransDb.project(id), TransDb.sources(id), TransDb.videos(id, src, pl)) }, { err(it) }) {
            if (isDestroyed) return@async
            project = it.p ?: return@async finish()
            sources = it.s
            videos = it.v
            if (firstLoad) tab = if (it.p.topics > 0) SEARCH else if (it.p.videos > 0) VIDEOS else SOURCES
            firstLoad = false
            render()
        }
    }

    private fun render() {
        val p = project ?: return
        wasRunning = TransScan.running(id) != null
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = Col(this, 16).apply { root.setPadding(dp(16), 0, dp(16), dp(4)) }
        status = null
        TransScan.running(id)?.let { task ->
            status = head.working(task.message.ifBlank { t("Начинаю…", "Starting…") }).first
            head.button(t("■ Остановить", "■ Stop"), style = BtnStyle.TEXT) { BgTasks.stop(task) }
        }
        val foot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(8)) }
        bottom = foot
        val l = when (tab) {
            SEARCH -> searchTab(head)
            VIDEOS -> videosTab(head)
            else -> sourcesTab(head)
        }
        list = l
        box.addView(head.root, LinearLayout.LayoutParams(-1, -2))
        box.addView(l.view, LinearLayout.LayoutParams(-1, 0, 1f))
        box.addView(foot, LinearLayout.LayoutParams(-1, -2))
        val tabs = tabBar(this, listOf(t("Темы", "Topics") + " " + p.topics, t("Видео", "Videos") + " " + p.videos, t("Источники", "Sources") + " " + p.sources), tab) {
            tab = it
            render()
        }
        page(p.title, box, header = tabs, scroll = false, actions = listOf("⋮" to { menu(p) }))
        when (tab) {
            SEARCH -> { showHits(); search() }
            VIDEOS -> showVideos()
            else -> showSources()
        }
    }

    private fun menu(p: TransDb.Project) {
        val items = listOf<Pair<String, () -> Unit>>(
            t("ℹ О разрешении на перевод", "ℹ About the permission") to { showText(p.title, p.note.ifBlank { t("В файле об этом ничего не сказано. Перед публикацией перевода спросите автора.", "The file says nothing about it. Ask the author before publishing a translation.") }) },
            t("📂 Добавить источники из файла", "📂 Add sources from a file") to { startActivityForResult(TransActivity.pickIntent(), PICK) },
            t("📋 Добавить источники из буфера", "📋 Add sources from the clipboard") to { addText(TransUi.pasted(this)) },
            t("🔗 Добавить ссылку", "🔗 Add a link") to { prompt(t("Канал, плейлист или видео", "A channel, a playlist or a video"), "https://www.youtube.com/@…") { addText(it) } },
            t("⎘ Скопировать промпт для нового файла", "⎘ Copy the prompt for a new file") to { TransActivity.promptSheet(this) },
            t("📤 Отправить файл проекта", "📤 Share the project file") to { export(p) },
            t("✏️ Переименовать", "✏️ Rename") to { prompt(t("Название проекта", "Name of the project"), "", p.title) { s -> if (s.isNotBlank()) Lumen.async({ TransDb.rename(id, s.trim()) }, { err(it) }) { load() } } },
            t("🗑 Удалить проект", "🗑 Delete the project") to {
                confirm(t("Удалить проект?", "Delete the project?"), t("Источники, видео и темы проекта удалятся. Готовые переводы останутся.", "The sources, videos and topics of the project go. Finished translations stay."), t("Удалить", "Delete"), danger = true) {
                    TransScan.running(id)?.let { BgTasks.stop(it) }
                    Lumen.async({ TransDb.deleteProject(id) }, { err(it) }) { finish() }
                }
            }
        )
        Dlg(this).setTitle(p.title).setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun addText(s: String) {
        if (s.isBlank()) return toast(t("Буфер пуст", "The clipboard is empty"))
        Lumen.async({ TransDb.addSources(id, TransActivity.pack(s).items) }, { err(it) }) { added(it) }
    }

    private fun added(n: Int) {
        toast(t("Добавлено источников: ", "Sources added: ") + n)
        load()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode == PICK && resultCode == RESULT_OK) Lumen.async({ TransDb.addSources(id, TransActivity.read(applicationContext, uri).items) }, { err(it) }) { added(it) }
    }

    private fun export(p: TransDb.Project) = Lumen.async({
        ReportKit.shareFile(this, ReportKit.safeName(p.title) + ".html").also { it.writeText(TransFile.html(TransDb.pack(id))) }
    }, { err(it) }) { ReportKit.share(this, it, false, p.title, "text/html") }

    /** The bottom line: how much is chosen and what to do with it. */
    private fun foot(n: Int, clear: () -> Unit, vararg acts: Pair<String, () -> Unit>) {
        val b = bottom ?: return
        b.removeAllViews()
        if (n == 0) return
        b.addView(LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            count = text(context, t("Выбрано: $n", "Chosen: $n"), 14f, bold = true)
            addView(count, LinearLayout.LayoutParams(0, -2, 1f))
            addView(btn(context, t("Снять выбор", "Clear"), style = BtnStyle.TEXT) { clear() })
        })
        acts.forEachIndexed { i, (s, f) -> b.addView(btn(this, s, style = if (i == 0) BtnStyle.FILLED else BtnStyle.TONAL) { f() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }) }
    }

    private fun filters(c: Col, langs: Boolean, changed: () -> Unit) {
        val all = sources.map { it.topic }.filter { it.isNotEmpty() }.distinct()
        if (all.size > 1) c.add(chipScroller(this, (listOf("" to t("Все темы", "All topics")) + all.map { it to it }).map { (v, s) -> chip(this, s, v == topic) { topic = v; changed() } }), 6)
        val ls = sources.map { it.lang }.filter { it.isNotEmpty() }.distinct()
        if (langs && ls.size > 1) c.add(chipScroller(this, (listOf("" to t("Все языки", "All languages")) + ls.map { it to Dub.langName(it) }).map { (v, s) -> chip(this, s, v == lang) { lang = v; changed() } }), 6)
    }

    // ---------- topics ----------

    private fun searchTab(c: Col): RowList {
        val e: EditText = c.edit(t("Поиск по темам авторов", "Search in the authors' topics"), query)
        e.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable) {
                query = s.toString()
                e.removeCallbacks(ask)
                e.postDelayed(ask, 120)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) = Unit
        })
        ofVideo?.let { v -> c.add(chip(this, "✕ " + v.title.take(60), true) { ofVideo = null; render() }, 6) }
        filters(c, true) { render() }
        info = c.add(text(this, "", 13f, color = Palette.MUTED), 6)
        return RowList(this, { h, on -> hits.firstOrNull { it.id == h }?.let { if (on) pickedTopics[h] = it else pickedTopics.remove(h) }; topicFoot() }) { h -> hits.firstOrNull { it.id == h }?.let { hitSheet(it) } }
    }

    private var info: TextView? = null

    private fun search() {
        if (tab != SEARCH) return
        val n = ++asked
        val (q, tp, lg) = Triple(query, topic, lang)
        val v = ofVideo?.id ?: 0
        val langs = if (lg.isNotEmpty()) listOf(lg) else sources.map { it.lang }.filter { it.isNotEmpty() }.distinct().take(5).ifEmpty { listOf("en") }
        Lumen.async({
            asWell = ""
            TransDb.search(id, q, tp, lg, v, FOUND_MAX).ifEmpty {
                // the topics are in the authors' languages, the person may type in another one
                if (q.trim().length < 3) return@ifEmpty emptyList()
                // one still typing does not need every beginning of a word translated
                Thread.sleep(500)
                if (n != asked) return@ifEmpty emptyList()
                val l = langs.map { it to QueryLang.to(q.trim(), it) }.filter { !it.second.equals(q.trim(), true) }
                l.flatMap { (_, s) -> TransDb.search(id, s, tp, lg, v, FOUND_MAX) }.distinctBy { it.id }.take(FOUND_MAX).also { if (it.isNotEmpty()) asWell = l.joinToString(" ") { x -> x.second } }
            }
        }, { err(it) }) {
            // an answer to what was typed before is not shown over a newer one
            if (isDestroyed || n != asked || tab != SEARCH) return@async
            hits = it
            showHits()
        }
    }

    private fun showHits() {
        val words = Timecodes.words("$query $asWell")
        list?.show(hits.map { h ->
            RowItem(h.id, TransUi.marked(h.title, words), StudioCuts.stamp(h.fromMs) + " · " + StudioCuts.stamp(h.toMs - h.fromMs) + t(" длина", " long") + (if (h.auto) t(" · главы YouTube", " · chapters of YouTube") else "") + "\n" + h.videoTitle,
                TransUi.thumb(h.vid), h.id in pickedTopics)
        })
        info?.text = when {
            hits.size >= FOUND_MAX -> t("Показаны первые $FOUND_MAX, уточните запрос", "The first $FOUND_MAX are shown, narrow the search")
            hits.isNotEmpty() -> t("Найдено: ${hits.size}", "Found: ${hits.size}") + if (asWell.isEmpty()) "" else t(" · по переводу: ", " · by the translation: ") + asWell
            (project?.topics ?: 0) == 0 -> t("Тем пока нет. Выберите источники или видео и соберите темы.", "No topics yet. Choose sources or videos and collect the topics.")
            query.isNotBlank() -> t("Ничего не найдено. Lumen искал и по вашему тексту, и по его переводу на язык автора.", "Nothing found, neither by your text nor by its translation into the author's language.")
            else -> ""
        }
        topicFoot()
    }

    private fun topicFoot() = foot(pickedTopics.size, { pickedTopics.clear(); showHits() },
        t("Вырезать и перевести", "Cut and translate") to { translate(pickedTopics.values.toList()) })

    private fun hitSheet(h: TransDb.Hit) = bottomSheet(h.title) { dismiss ->
        muted(h.videoTitle + "\n" + h.channel + " · " + StudioCuts.stamp(h.fromMs) + " – " + StudioCuts.stamp(h.toMs))
        item("content_cut", t("Вырезать и перевести", "Cut and translate"), trail = Trail.None) { dismiss(); translate(listOf(h)) }
        item("play_arrow", t("Смотреть в оригинале", "Watch the original"), t("С начала темы", "From the start of the topic"), trail = Trail.None) { dismiss(); PlayerActivity.open(this@TransProjectActivity, h.url, atMs = h.fromMs) }
        item("view_list", t("Все темы этого видео", "All topics of this video"), trail = Trail.None) { dismiss(); videoTopics(h.video) }
        item("translate", t("Перевести видео целиком", "Translate the whole video"), trail = Trail.None) { dismiss(); whole(listOf(h.url to h.videoTitle)) }
    }

    private fun videoTopics(v: Long) = Lumen.async({ TransDb.videos(id).firstOrNull { it.id == v } }, { err(it) }) {
        ofVideo = it ?: return@async
        query = ""
        topic = ""
        lang = ""
        tab = SEARCH
        render()
    }

    /** Options of the translation of the chosen topics, then a job for every video. */
    private fun translate(l: List<TransDb.Hit>) {
        val by = l.groupBy { it.url }
        sheet(l.sumOf { it.toMs - it.fromMs }, by.values.maxOf { it.size },
            t("Тем: ${l.size}, видео: ${by.size}", "Topics: ${l.size}, videos: ${by.size}") + "\n" + l.take(6).joinToString("\n") { "• " + it.title } + if (l.size > 6) "\n…" else "",
            t("Яндекс переводит видео целиком, а скачиваются только выбранные темы. Кусок начинается на 1–5 секунд раньше: с ближайшего ключевого кадра.",
                "Yandex translates the whole video, only the chosen topics are downloaded. A piece begins 1–5 seconds earlier: at the nearest key frame.")) {
            by.forEach { (url, hs) -> DubJob.start(this, url, hs[0].videoTitle, hs.sortedBy { it.fromMs }.map { TCut(it.fromMs, it.toMs, it.title) }) }
            pickedTopics.clear()
            showHits()
        }
    }

    private fun whole(l: List<Pair<String, String>>, durMs: Long = 0) = sheet(durMs, 0, t("Видео: ${l.size}", "Videos: ${l.size}") + "\n" + l.take(6).joinToString("\n") { "• " + it.second }, "") {
        l.forEach { (url, title) -> DubJob.start(this, url, title) }
        pickedVideos.clear()
        if (tab == VIDEOS) showVideos()
    }

    private fun sheet(durMs: Long, pieces: Int, what: String, hint: String, go: () -> Unit) {
        TransActivity.askNotifications(this)
        bottomSheet(t("Вырезать и перевести", "Cut and translate").takeIf { pieces > 0 } ?: t("Скачать с переводом", "Download with a translation")) { dismiss ->
            p(what, 14f)
            if (hint.isNotEmpty()) muted(hint)
            val box = Col(ctx, 0)
            lateinit var form: DubForm
            form = DubForm(this@TransProjectActivity) { box.root.removeAllViews(); form.build(box) }
            form.durMs = durMs
            form.pieces = pieces
            form.build(box)
            add(box.root, 0)
            button(t("Поставить в очередь", "Add to the queue"), primary = true) {
                dismiss()
                go()
                snack(t("Перевожу в фоне", "Translating in the background"), t("Открыть", "Open")) { startActivity(TransActivity.intent(this@TransProjectActivity, TransActivity.HISTORY)) }
            }
        }
    }

    // ---------- videos ----------

    private fun shownVideos(): List<TransDb.Vid> {
        val ids = if (topic.isEmpty()) null else sources.filter { it.topic == topic }.map { it.id }.toSet()
        return videos.filter { ids == null || it.source in ids }
    }

    private fun videosTab(c: Col): RowList {
        val src = sources.firstOrNull { it.id == ofSource }
        if (src != null || ofPlist != null) c.add(chip(this, "✕ " + (ofPlist?.title ?: src?.name.orEmpty()).take(60), true) { ofSource = 0; ofPlist = null; load() }, 6)
        else filters(c, false) { render() }
        val shown = shownVideos()
        if (shown.isEmpty()) c.muted(t("Видео пока нет. Выберите источники и нажмите «Найти видео».", "No videos yet. Choose sources and tap \"Find videos\"."))
        else c.row(
            btn(this, t("Выбрать все", "Choose all"), style = BtnStyle.TEXT) { pickedVideos += shown.map { it.id }; showVideos() },
            btn(this, t("Без собранных тем", "Without topics read"), style = BtnStyle.TEXT) { pickedVideos.clear(); pickedVideos += shown.filter { it.state == TransDb.V_NEW || it.state == TransDb.V_ERROR }.map { it.id }; showVideos() }
        )
        return RowList(this, { v, on -> if (on) pickedVideos += v else pickedVideos -= v; videoFoot() }) { v -> videos.firstOrNull { it.id == v }?.let { videoSheet(it) } }
    }

    private fun showVideos() {
        list?.show(shownVideos().map { v ->
            val state = when (v.state) {
                TransDb.V_TOPICS -> t("тем: ${v.topics}", "topics: ${v.topics}")
                TransDb.V_EMPTY -> t("без таймкодов", "no timecodes")
                TransDb.V_ERROR -> t("не открылось", "could not be opened")
                else -> t("темы не собраны", "topics not read")
            }
            RowItem(v.id, v.title, v.channel + "\n" + (if (v.durMs > 0) StudioCuts.stamp(v.durMs) + " · " else "") + state, TransUi.thumb(v.vid), v.id in pickedVideos)
        })
        videoFoot()
    }

    private fun chosenVideos() = videos.filter { it.id in pickedVideos }

    private fun videoFoot() {
        val l = chosenVideos()
        foot(l.size, { pickedVideos.clear(); showVideos() },
            t("Собрать темы", "Read the topics") to { scan { TransScan.topics(this, id, l) }; pickedVideos.clear() },
            t("Перевести целиком", "Translate whole") to { whole(l.map { it.url to it.title }, l.sumOf { it.durMs }) })
    }

    private fun scan(f: () -> Unit) {
        if (TransScan.running(id) != null) return toast(t("Дождитесь конца поиска или остановите его", "Wait for the search to end or stop it"))
        TransActivity.askNotifications(this)
        f()
        render()
    }

    private fun videoSheet(v: TransDb.Vid) = bottomSheet(v.title) { dismiss ->
        if (v.topics > 0) item("view_list", t("Темы: ${v.topics}", "Topics: ${v.topics}"), t("Выбрать и перевести", "Choose and translate"), trail = Trail.None) { dismiss(); videoTopics(v.id) }
        item("play_arrow", t("Смотреть в оригинале", "Watch the original"), trail = Trail.None) { dismiss(); PlayerActivity.open(this@TransProjectActivity, v.url) }
        item("translate", t("Перевести целиком", "Translate the whole video"), trail = Trail.None) { dismiss(); whole(listOf(v.url to v.title), v.durMs) }
        item("refresh", t("Собрать темы заново", "Read the topics again"), trail = Trail.None) { dismiss(); scan { TransScan.topics(this@TransProjectActivity, id, listOf(v)) } }
        item("delete", t("Убрать из проекта", "Remove from the project"), trail = Trail.None, danger = true) { dismiss(); pickedVideos -= v.id; Lumen.async({ TransDb.deleteVideos(listOf(v.id)) }, { err(it) }) { load() } }
    }

    // ---------- sources ----------

    private fun shownSources() = sources.filter { topic.isEmpty() || it.topic == topic }.filter { lang.isEmpty() || it.lang == lang }

    private fun sourcesTab(c: Col): RowList {
        filters(c, true) { render() }
        c.row(
            btn(this, t("Выбрать все", "Choose all"), style = BtnStyle.TEXT) { pickedSources += shownSources().map { it.id }; showSources() },
            btn(this, t("Без видео", "Without videos"), style = BtnStyle.TEXT) { pickedSources.clear(); pickedSources += shownSources().filter { it.videos == 0 }.map { it.id }; showSources() }
        )
        return RowList(this, { s, on -> if (on) pickedSources += s else pickedSources -= s; sourceFoot() }) { s -> sources.firstOrNull { it.id == s }?.let { sourceSheet(it) } }
    }

    private fun showSources() {
        list?.show(shownSources().map { s ->
            val state = when {
                s.state == TransDb.S_UNSURE -> t("⚠ похожий канал «${s.found}», проверьте", "⚠ a similar channel \"${s.found}\", check it") + if (s.videos > 0) t(" · видео ${s.videos}", " · videos ${s.videos}") else ""
                s.videos > 0 -> t("видео ${s.videos} · тем ${s.topics}", "videos ${s.videos} · topics ${s.topics}")
                s.state == TransDb.S_NONE -> t("канал не найден, дайте ссылку", "no channel found, give a link")
                s.state == TransDb.S_ERROR -> t("ошибка поиска, повторите", "the search failed, try again")
                s.url.isEmpty() -> t("канал ещё не искали", "the channel was not looked for yet")
                else -> t("есть ссылка", "has a link")
            }
            RowItem(s.id, s.name, listOf(s.topic, if (s.lang.isEmpty()) "" else Dub.langName(s.lang)).filter { it.isNotEmpty() }.joinToString(" · ") + "\n" + state, checked = s.id in pickedSources)
        })
        sourceFoot()
    }

    private fun sourceFoot() {
        val l = sources.filter { it.id in pickedSources }
        foot(l.size, { pickedSources.clear(); showSources() }, t("Найти видео", "Find videos") to { findSheet(l) })
    }

    private fun findSheet(l: List<TransDb.Source>) {
        var limit = Lumen.prefs.getInt("trans_limit", 30)
        var topics = true
        bottomSheet(t("Найти видео", "Find videos")) { dismiss ->
            p(t("Источников: ${l.size}", "Sources: ${l.size}"))
            spinner(t("Последних видео с каждого", "Newest videos of each"), listOf(10, 30, 50, 100, 300, 1000, 5000).map { it to if (it == 5000) t("Все", "All") else "$it" }, limit) { limit = it }
            check(t("Сразу собрать темы из описаний", "Read the topics from the descriptions at once"), topics) { topics = it }
            muted(t("Темы читаются из каждого видео отдельно: сотня видео — несколько минут, тысячи — часы. Можно остановить и продолжить потом.",
                "The topics are read from every video: a hundred takes minutes, thousands take hours. It can be stopped and continued later."))
            button(t("Начать", "Start"), primary = true) {
                Lumen.prefs.edit().putInt("trans_limit", limit).apply()
                dismiss()
                scan { TransScan.videos(this@TransProjectActivity, id, l, limit, topics); pickedSources.clear() }
            }
        }
    }

    private fun sourceSheet(s: TransDb.Source) = Lumen.async({ TransDb.plists(s.id) }, { err(it) }) { lists ->
        if (isDestroyed) return@async
        bottomSheet(s.name) { dismiss ->
            if (s.state == TransDb.S_UNSURE) {
                note("info", t("Найден канал «${s.found}». Это он?", "Found the channel \"${s.found}\". Is it the one?"))
                button(t("Да, это он", "Yes, it is"), style = BtnStyle.TONAL) { dismiss(); Lumen.async({ TransDb.setSource(s.id, s.url, TransDb.S_FOUND, s.found) }, { err(it) }) { load() } }
            }
            if (s.note.isNotBlank()) muted(s.note)
            if (s.videos > 0) item("view_list", t("Видео: ${s.videos}", "Videos: ${s.videos}"), trail = Trail.None) { dismiss(); ofSource = s.id; ofPlist = null; tab = VIDEOS; load() }
            item("search", if (s.videos > 0) t("Найти новые видео", "Find new videos") else t("Найти видео", "Find videos"), trail = Trail.None) { dismiss(); findSheet(listOf(s)) }
            if (lists.isNotEmpty()) item("folder", t("Плейлисты: ${lists.size}", "Playlists: ${lists.size}"), trail = Trail.None) { dismiss(); plistSheet(s, lists) }
            item("link", if (s.url.isEmpty()) t("Дать ссылку", "Give a link") else t("Сменить ссылку", "Change the link"), s.url, trail = Trail.None) {
                dismiss()
                prompt(t("Ссылка на канал или плейлист", "Link of a channel or a playlist"), "https://www.youtube.com/@…", s.url) { v ->
                    val k = YtLink.classify(v)
                    if (k.type == "unknown") toast(t("Это не ссылка YouTube", "This is not a YouTube link"))
                    else Lumen.async({ TransDb.relink(s.id, k.url) }, { err(it) }) { load() }
                }
            }
            if (s.url.isNotEmpty()) item("open_in_new", t("Открыть на YouTube", "Open on YouTube"), trail = Trail.None) { dismiss(); openUrl(s.url) }
            item("delete", t("Убрать из проекта", "Remove from the project"), t("Вместе с видео и темами", "With its videos and topics"), trail = Trail.None, danger = true) {
                dismiss()
                pickedSources -= s.id
                Lumen.async({ TransDb.deleteSources(listOf(s.id)) }, { err(it) }) { load() }
            }
        }
    }

    private fun plistSheet(s: TransDb.Source, lists: List<TransDb.Plist>) {
        val picked = HashSet<Long>()
        bottomSheet(t("Плейлисты", "Playlists") + ": " + s.name) { dismiss ->
            button(t("Собрать темы выбранных", "Read the topics of the chosen"), primary = true) {
                val l = lists.filter { it.id in picked }
                if (l.isEmpty()) return@button toast(t("Выберите плейлисты", "Choose playlists"))
                dismiss()
                scan { TransScan.plists(this@TransProjectActivity, id, l, 5000) }
            }
            for (p in lists.take(200)) {
                check(p.title + " · " + (if (p.loaded > 0) t("загружено ${p.loaded}", "loaded ${p.loaded}") else t("видео ${p.count}", "videos ${p.count}")), false) { on -> if (on) picked += p.id else picked -= p.id }
                if (p.loaded > 0) button(t("Показать видео", "Show the videos"), style = BtnStyle.TEXT) { dismiss(); ofPlist = p; ofSource = 0; tab = VIDEOS; load() }
            }
        }
    }
}
