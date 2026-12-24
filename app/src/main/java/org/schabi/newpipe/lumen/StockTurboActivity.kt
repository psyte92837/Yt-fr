/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * "⚡ StockTurbo": a text is cut into fragments, every fragment gets search words and a stock video or photo
 * ([StockTurbo], [StudioBroll.stock]); the files go to the phone or, with the text, to the Studio as a ready video.
 */
class StockTurboActivity : LumenBase() {
    companion object {
        private const val TASK = "stock:"

        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, StockTurboActivity::class.java))
    }

    private object Prefs {
        private val p get() = Lumen.prefs
        var text: String
            get() = p.getString("stock_text", "") ?: ""
            set(v) = p.edit().putString("stock_text", v).apply()
        var kind: String
            get() = p.getString("stock_kind", StockTurbo.VIDEO) ?: StockTurbo.VIDEO
            set(v) = p.edit().putString("stock_kind", v).apply()
        var portrait: Boolean
            get() = p.getBoolean("stock_portrait", true)
            set(v) = p.edit().putBoolean("stock_portrait", v).apply()
        /** Catalogs switched off by the user. */
        var off: Set<String>
            get() = p.getString("stock_off", "").orEmpty().split(',').filter { it.isNotEmpty() }.toSet()
            set(v) = p.edit().putString("stock_off", v.joinToString(",")).apply()
    }

    /** Files of the picked items; the scenes of the Studio play them from here. */
    private val lib by lazy { File(filesDir, "lumen/stock/files").apply { mkdirs() } }
    private val stateFile by lazy { File(filesDir, "lumen/stock/fragments.json").apply { parentFile?.mkdirs() } }
    private var frags: List<StockFrag> = emptyList()
    private var textEdit: EditText? = null
    private val queries = HashMap<Int, EditText>()
    private var status: Pair<TextView, ProgressBar>? = null
    private var busy = false

    private val watcher: () -> Unit = {
        val task = BgTasks.find(TASK)
        if (task == null && busy && alive()) {
            load()
            render()
        } else if (task != null && task.message.isNotBlank()) status?.let { (tv, bar) ->
            tv.text = task.message
            bar.showProgress(task.message)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BgTasks.watchers += watcher
        load()
        render()
    }

    override fun onDestroy() {
        BgTasks.watchers -= watcher
        super.onDestroy()
    }

    override fun onStop() {
        keep()
        super.onStop()
    }

    private fun load() {
        frags = if (stateFile.exists()) StockTurbo.fromJson(stateFile.readText()) else emptyList()
    }

    private fun save(list: List<StockFrag>) {
        frags = list
        runCatching { stateFile.writeText(StockTurbo.toJson(list)) }.onFailure { L.w("stock", "save: ${it.message}") }
    }

    /** What is typed on the screen goes to the disk. While a task runs its result is newer than the fields. */
    private fun keep() {
        textEdit?.let { Prefs.text = it.text.toString() }
        if (busy || queries.isEmpty()) return
        val now = frags.mapIndexed { i, f -> queries[i]?.let { f.copy(query = it.text.toString().trim()) } ?: f }
        if (now != frags) save(now)
    }

    private fun aspect() = if (Prefs.portrait) StudioAspect.PORTRAIT else StudioAspect.LANDSCAPE

    private fun sources(): Set<String> = listOfNotNull(
        StudioStock.PEXELS.takeIf { KeyVault.has(StudioStock.PEXELS_KEY) },
        StudioStock.PIXABAY.takeIf { KeyVault.has(StudioStock.PIXABAY_KEY) },
        StockTurbo.COMMONS_FREE
    ).filter { it !in Prefs.off }.toSet()

    private fun sourceName(s: String) = when (s) {
        StudioStock.PEXELS -> "Pexels"
        StudioStock.PIXABAY -> "Pixabay"
        StudioStock.OPENVERSE -> "Openverse"
        else -> "Wikimedia"
    }

    private fun alive() = !isFinishing && !isDestroyed

    // ---------- layout ----------

    private fun render() {
        keep()
        status = null
        textEdit = null
        queries.clear()
        val job = BgTasks.find(TASK)
        busy = job != null
        val c = Col(this)
        c.add(StudioActivity.tabs(this, StudioActivity.STOCK_TAB) { i -> if (i != StudioActivity.STOCK_TAB) StudioActivity.openTab(this, i) }, 0)
        c.muted(t("Стоковые видео и фото под ваш текст: Pexels, Pixabay, Wikimedia и Openverse. На сервисы уходят только слова поиска.",
            "Stock videos and photos for your text: Pexels, Pixabay, Wikimedia and Openverse. Only the search words are sent to the services."))
        textCard(c, job)
        if (frags.isNotEmpty()) {
            c.h2(t("2. Фрагменты", "2. Fragments") + " · " + frags.count { it.picked != null } + "/" + frags.size)
            frags.forEachIndexed { i, f -> fragCard(c, i, f) }
            resultCard(c)
        }
        cacheRow(c)
        page(t("⚡ СтокТурбо", "⚡ StockTurbo"), c.root, keepScroll = true)
    }

    private fun textCard(c: Col, job: BgTasks.Task?) = c.card {
        add(text(ctx, t("1. Текст", "1. Text"), Type.TITLE_M, bold = true), 0)
        textEdit = edit(t("Вставьте текст ролика, одну фразу или тему", "Paste the text of the video, one phrase or a subject"), Prefs.text, multiline = true)
        spinner(t("Искать", "Look for"), listOf(StockTurbo.VIDEO to t("🎞 Видео", "🎞 Videos"), StockTurbo.PHOTO to t("🖼 Фото", "🖼 Photos"),
            StockTurbo.ANY to t("🎞 Видео, а если нет — фото", "🎞 Videos, else photos")), Prefs.kind) { Prefs.kind = it }
        spinner(t("Кадр", "Frame"), listOf(true to "📱 9:16", false to "🖥 16:9"), Prefs.portrait) { Prefs.portrait = it }
        chips(listOf(StudioStock.PEXELS to StudioStock.PEXELS_KEY, StudioStock.PIXABAY to StudioStock.PIXABAY_KEY, StockTurbo.COMMONS_FREE to "").map { (s, key) ->
            val ready = key.isEmpty() || KeyVault.has(key)
            val name = if (s == StockTurbo.COMMONS_FREE) t("Без ключа", "No key") else sourceName(s)
            chip(ctx, if (ready) name else "🔑 $name", ready && s !in Prefs.off) {
                if (!ready) return@chip keys()
                Prefs.off = if (s in Prefs.off) Prefs.off - s else Prefs.off + s
                render()
            }
        })
        button(t("🔑 Ключи Pexels и Pixabay", "🔑 Pexels and Pixabay keys"), style = BtnStyle.TEXT) { keys() }
        if (job != null) {
            status = working(job.message.ifBlank { job.title })
            button(t("Отмена", "Cancel"), style = BtnStyle.TEXT) { BgTasks.stop(job) }
            return@card
        }
        button(t("⚡ Подобрать всё", "⚡ Find everything"), primary = true) { turbo() }
        row(
            btn(ctx, t("Только слова поиска", "Search words only"), style = BtnStyle.TONAL) { cutText() },
            btn(ctx, t("✍️ Текст по теме", "✍️ Text on the subject"), style = BtnStyle.TEXT) { writeText() }
        )
    }

    private fun fragCard(c: Col, i: Int, f: StockFrag) = c.card {
        add(text(ctx, "${i + 1}. ${f.say}"), 0)
        queries[i] = edit(t("Слова поиска, лучше по-английски", "Search words, better in English"), f.query) { if (!busy) choose(i) }
        f.picked?.let { p ->
            add(tile(p, 160) { openUrl(p.landing) }, 8)
            muted(StudioStock.credit(p) + if (f.file.isNotBlank()) t(" · скачано", " · downloaded") else "")
        }
        if (busy) return@card
        val find = btn(ctx, if (f.picked == null) t("🔍 Найти", "🔍 Find") else t("🔍 Другой", "🔍 Another"), style = BtnStyle.TONAL) { choose(i) }
        if (f.picked == null) add(find, 4)
        else row(find, btn(ctx, t("Убрать", "Remove"), style = BtnStyle.TEXT) {
            keep()
            set(i) { it.copy(picked = null, file = "") }
            render()
        })
    }

    private fun resultCard(c: Col) = c.card {
        add(text(ctx, t("3. Результат", "3. Result"), Type.TITLE_M, bold = true), 0)
        val n = frags.count { it.picked != null }
        if (n == 0) {
            muted(t("Выберите хотя бы один клип или фото.", "Pick at least one clip or photo."))
            return@card
        }
        if (busy) return@card
        button(t("🎬 Собрать ролик в Студии", "🎬 Make the video in the Studio"), primary = true) { download(false) }
        muted(t("Текст и файлы откроются в разделе ", "The text and the files open in ") + (if (Prefs.portrait) "Shorts" else t("«Видео»", "Video")) +
            t(": останется выбрать голос.", ": only the voice is left to choose."))
        button(t("📥 Скачать на телефон ($n)", "📥 Download to the phone ($n)"), style = BtnStyle.TONAL) { download(true) }
        button(t("📄 Список авторов", "📄 List of authors"), style = BtnStyle.TEXT) { showText(t("Авторы и источники", "Authors and sources"), StockTurbo.credits(frags)) }
    }

    private fun cacheRow(c: Col) {
        val size = lib.listFiles().orEmpty().sumOf { it.length() }
        if (size == 0L || busy) return
        c.button(t("🧹 Удалить скачанное", "🧹 Delete the downloads") + " (${size / 1_048_576 + 1} " + t("МБ", "MB") + ")", style = BtnStyle.TEXT) {
            confirm(t("Удалить скачанные файлы?", "Delete the downloaded files?"),
                t("Незаконченные ролики и черновики Студии с этими файлами останутся без картинки. Файлы, сохранённые в галерею, не тронутся.",
                    "Unfinished Studio videos and drafts that use these files lose their picture. Files saved to the gallery stay."), t("Удалить", "Delete"), danger = true) {
                keep()
                lib.listFiles()?.forEach { it.delete() }
                save(frags.map { it.copy(file = "") })
                render()
            }
        }
    }

    /** Thumbnail of [clip] with what it is under it. */
    private fun tile(clip: StockClip, height: Int, onClick: () -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val what = (if (clip.photo) "🖼 " else "🎞 " + (if (clip.durMs > 0) t("${clip.durMs / 1000} с ", "${clip.durMs / 1000} s ") else "")) + sourceName(clip.source)
        addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = roundBg(Palette.OUTLINE, 12f, context)
            clipToOutline = true
            if (clip.thumb.startsWith("https://")) Thumbs.load(this, clip.thumb)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(height)))
        // some catalogs give no thumbnail: the name tells what it is
        addView(text(context, if (clip.thumb.isBlank()) what + " · " + clip.title.take(40) else what, 12f, color = Palette.MUTED))
        contentDescription = "$what ${clip.title}"
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    // ---------- steps ----------

    private fun set(i: Int, change: (StockFrag) -> StockFrag) {
        if (i in frags.indices) save(frags.mapIndexed { k, f -> if (k == i) change(f) else f })
    }

    private fun <T> task(name: String, title: String, retry: () -> Unit, work: (BgTasks.Task) -> T, done: (T) -> Unit) {
        if (BgTasks.find(TASK) != null) return
        keep()
        BgTasks.run(this, TASK + name, title, BgTasks.reopen(this), work, { e -> if (alive()) { render(); if (e !is CancellationException) err(e, retry) } }, onDone = done)
        render()
    }

    private fun <T : Any> ask(key: String, vars: Map<String, String>, limit: Int, parse: (String) -> T?): T {
        val prov = AiTasks.requireProvider()
        return LlmJson.call(prov, prov.smartModel, "You prepare short videos. Answer with JSON only.", Prompts.fill(key, vars), key, "studio", limit, parse, fullRetries = 1).value
    }

    /** The text cut into fragments; words and files of the fragments that did not change stay. Null = no text. */
    private fun cut(): List<StockFrag>? {
        keep()
        val list = StockTurbo.fragments(Prefs.text)
        if (list.isEmpty()) {
            toast(t("Вставьте текст", "Paste a text"))
            return null
        }
        val old = frags.toMutableList()
        return list.map { f -> old.firstOrNull { it.say == f.say }?.also { old -= it } ?: f }
    }

    /** Search words for the fragments without them: AI in the order of the text, else the main words of the fragment. */
    private fun withTerms(list: List<StockFrag>, topic: String): List<StockFrag> {
        if (list.none { it.query.isBlank() }) return list
        val got = if (Provider.active() == null) null else try {
            ask("studio_stock_terms", mapOf("topic" to topic, "items" to StockTurbo.termLines(list)), 600 + list.size * 60) { StockTurbo.parseTerms(it, list.size) }
        } catch (e: LlmException) {
            L.w("stock", "terms: ${e.message}")
            null
        }
        return list.mapIndexed { i, f -> if (f.query.isNotBlank()) f else f.copy(query = got?.get(i) ?: StockTurbo.localQuery(f.say)) }
    }

    private fun topic() = Prefs.text.trim().take(300)

    private fun cutText() {
        val list = cut() ?: return
        val topic = topic()
        task("terms", t("Подбираю слова поиска…", "Choosing the search words…"), { cutText() }, { withTerms(list, topic) }) {
            save(it)
            if (alive()) render()
        }
    }

    private fun writeText() {
        keep()
        val topic = Prefs.text.trim()
        if (topic.isEmpty()) return toast(t("Напишите тему", "Write the subject"))
        if (topic.length > 300) return toast(t("Здесь уже текст, а нужна короткая тема", "This is a text already; a short subject is needed"))
        val lang = Studio.langName(EdgeTts.detectLang(topic) ?: Settings.lang)
        task("text", t("ИИ пишет текст…", "AI writes the text…"), { writeText() },
            { ask("studio_stock_text", mapOf("topic" to topic, "lang" to lang, "words" to "75"), 1500) { StockTurbo.parseText(it) } }) {
            Prefs.text = it
            textEdit = null // the field still holds the subject
            if (alive()) {
                render()
                snack(t("Проверьте факты в тексте перед публикацией", "Check the facts of the text before publishing"))
            }
        }
    }

    /** Everything found for [query] in the chosen catalogs; [why] collects the services that failed. */
    private fun search(query: String, plan: List<Pair<String, Boolean>>, asp: StudioAspect, page: Int, why: MutableMap<String, StockFail>): List<StockClip> {
        val lang = if (query.all { it.code < 128 }) "" else EdgeTts.detectLang(query).orEmpty()
        fun ask(part: List<Pair<String, Boolean>>, q: String, a: StudioAspect?) = Par.mapAll(part, 4) { _, (source, photo) ->
            try {
                StudioBroll.stock(StockQuery(source, photo, q, a, lang, page))
            } catch (e: StockException) {
                why[e.source] = e.why
                emptyList()
            }
        }.flatten()
        fun once(q: String, a: StudioAspect?) = StockTurbo.rounds(plan).firstNotNullOfOrNull { part -> ask(part, q, a).ifEmpty { null } }.orEmpty()
        // the exact words first, then any shape of the frame, then fewer words
        once(query, asp).let { if (it.isNotEmpty() || page > 1) return it }
        for (q in StudioStock.ladder(query)) once(q, null).let { if (it.isNotEmpty()) return it }
        return emptyList()
    }

    private fun whyText(why: Map<String, StockFail>) = why.entries.joinToString("\n") { (s, w) ->
        sourceName(s) + ": " + when (w) {
            StockFail.NO_KEY -> t("нет ключа", "no key")
            StockFail.BAD_KEY -> t("ключ не подошёл, проверьте его", "the key was refused, check it")
            StockFail.LIMIT -> if (StockTurbo.keyless(s)) t("поиск без ключа ограничен, лимит исчерпан. С ключами Pexels или Pixabay запросов намного больше", "searching without a key is limited and the limit is reached. Pexels or Pixabay keys allow far more")
            else t("лимит запросов исчерпан, попробуйте позже или добавьте ещё ключ", "the request limit is reached, try later or add another key")
            StockFail.BLOCKED -> t("сервис не пускает из этой сети", "the service blocks this network")
            StockFail.FAILED -> t("сервис не ответил", "the service did not answer")
        }
    }

    private fun turbo() {
        val list = cut() ?: return
        val on = StockTurbo.plan(Prefs.kind, sources())
        if (on.isEmpty()) return toast(t("Включите хотя бы один источник", "Switch on at least one source"))
        val asp = aspect()
        val topic = topic()
        val dir = lib
        val file = stateFile
        task("turbo", t("Подбираю видео и фото…", "Finding videos and photos…"), { turbo() }, { job ->
            job.message = t("Слова поиска…", "Search words…")
            val terms = withTerms(list, topic)
            // the words are kept even when the search is stopped
            file.writeText(StockTurbo.toJson(terms))
            val why = ConcurrentHashMap<String, StockFail>()
            val need = terms.indices.filter { terms[it].picked == null && terms[it].query.isNotBlank() }
            val n = AtomicInteger()
            val hits = Par.mapAll(need, 3) { _, i ->
                if (job.cancelled) throw CancellationException()
                search(terms[i].query, on, asp, 1, why).also { job.message = t("Поиск ${n.incrementAndGet()}/${need.size}", "Search ${n.get()}/${need.size}") }
            }
            n.set(0)
            val used = terms.mapNotNull { f -> f.picked?.let { StockTurbo.id(it) } }.toMutableSet()
            val got = Par.mapAll(need.indices.toList(), 3) { _, k ->
                val say = terms[need[k]].say
                var res: Pair<StockClip, File>? = null
                val tried = HashSet<String>()
                for (attempt in 0 until StockTurbo.TRIES) {
                    if (job.cancelled) throw CancellationException()
                    // two fragments never take the same clip, unless nothing else is left
                    val c = synchronized(used) {
                        StockTurbo.order(hits[k], asp, say, used).firstOrNull { StockTurbo.id(it) !in tried }?.also { used += StockTurbo.id(it) }
                    } ?: break
                    tried += StockTurbo.id(c)
                    res = StudioBroll.fetchStock(c, dir) { job.cancelled }?.let { c to it }
                    if (res != null) break
                }
                job.message = t("Скачивание ${n.incrementAndGet()}/${need.size}", "Downloading ${n.get()}/${need.size}")
                listOfNotNull(res)
            }
            val at = need.withIndex().associate { (k, i) -> i to got[k].firstOrNull() }
            terms.mapIndexed { i, f -> at[i]?.let { (c, out) -> f.copy(picked = c, file = out.absolutePath) } ?: f } to why.toMap()
        }) { (res, why) ->
            save(res)
            if (!alive()) return@task
            queries.clear() // the fields hold the old words
            render()
            val left = res.count { it.picked == null }
            if (why.isNotEmpty() && left > 0) showText(t("Найдено не всё", "Not everything was found"), whyText(why))
            else snack(t("Подобрано: ${res.size - left} из ${res.size}", "Found: ${res.size - left} of ${res.size}"))
        }
    }

    /** Results for fragment [i] in a grid; a tap picks one. */
    private fun choose(i: Int) {
        keep()
        val f = frags.getOrNull(i) ?: return
        val query = f.query.ifBlank { StockTurbo.localQuery(f.say) }
        if (query.isBlank()) return toast(t("Введите слова поиска", "Type the search words"))
        val on = StockTurbo.plan(Prefs.kind, sources())
        if (on.isEmpty()) return toast(t("Включите хотя бы один источник", "Switch on at least one source"))
        val asp = aspect()
        val used = frags.mapNotNull { x -> x.picked?.let { StockTurbo.id(it) } }.toSet()
        var open = true
        bottomSheet("🔍 $query", { open = false }) { dismiss ->
            val grid = add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL })
            val note = working(t("Ищу…", "Searching…"))
            val seen = HashSet<String>()
            var page = 1
            var more: android.view.View? = null
            fun next() {
                more?.isEnabled = false
                note.first.visibility = android.view.View.VISIBLE
                note.second.visibility = android.view.View.VISIBLE
                val why = ConcurrentHashMap<String, StockFail>()
                val p = page++
                Lumen.async({ search(query, on, asp, p, why) }, { e -> if (open) { dismiss(); err(e) } }) { found ->
                    if (!open || !alive()) return@async
                    note.second.visibility = android.view.View.GONE
                    val hits = StockTurbo.order(found, asp, f.say, used).filter { seen.add(StockTurbo.id(it)) }
                    note.first.text = listOf(if (hits.isEmpty()) t("Больше ничего не нашлось", "Nothing more was found") else "", whyText(why)).filter { it.isNotEmpty() }.joinToString("\n")
                    note.first.visibility = if (note.first.text.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
                    hits.chunked(2).forEach { pair ->
                        grid.addView(LinearLayout(ctx).apply {
                            pair.forEach { clip ->
                                addView(tile(clip, if (asp == StudioAspect.PORTRAIT) 200 else 100) {
                                    set(i) { it.copy(query = query, picked = clip, file = "") }
                                    queries.remove(i)
                                    dismiss()
                                    render()
                                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
                            }
                            if (pair.size == 1) addView(android.view.View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                        })
                    }
                    more?.isEnabled = hits.isNotEmpty()
                }
            }
            more = button(t("Ещё", "More"), style = BtnStyle.TONAL) { next() }
            next()
        }
    }

    /** Downloads the picked files that are not here yet, then puts them to the gallery or opens the Studio with them. */
    private fun download(toPhone: Boolean) {
        keep()
        if (!toPhone && (StudioJob.running || BgTasks.has("studio:"))) return toast(t("Студия занята, дождитесь окончания", "The Studio is busy, wait for it to finish"))
        val app = applicationContext
        val dir = lib
        val list = frags
        task("get", t("Скачиваю файлы…", "Downloading the files…"), { download(toPhone) }, { job ->
            val need = list.count { it.picked != null }
            val n = AtomicInteger()
            Par.mapAll(list, 3) { _, f ->
                if (job.cancelled) throw CancellationException()
                val c = f.picked ?: return@mapAll f
                val out = File(f.file).takeIf { f.file.isNotBlank() && it.exists() } ?: StudioBroll.fetchStock(c, dir) { job.cancelled }
                job.message = t("Скачивание ${n.incrementAndGet()}/$need", "Downloading ${n.get()}/$need")
                f.copy(file = out?.absolutePath.orEmpty())
            }.also { ready -> if (toPhone) ready.filter { it.file.isNotBlank() }.distinctBy { it.file }.forEach { toGallery(app, File(it.file)) } }
        }) { ready ->
            save(ready)
            val lost = ready.count { it.picked != null && it.file.isBlank() }
            if (!alive()) return@task
            render()
            if (ready.all { it.file.isBlank() }) return@task toast(t("Файлы не скачались, выберите другие", "The files did not download, pick others"))
            if (toPhone) return@task snack(t("Сохранено в галерею, папка Lumen", "Saved to the gallery, folder Lumen") + if (lost > 0) t(" · не скачалось: $lost", " · failed: $lost") else "")
            if (lost > 0) toast(t("Не скачалось: $lost. Студия подберёт замену", "Failed: $lost. The Studio will find a replacement"))
            val sc = StockTurbo.script("", ready)
            val plan = File(stateFile.parentFile, "plan.json").apply { writeText(Studio.toJson(sc)) }
            StudioActivity.openWith(this, (if (Prefs.portrait) StudioTask.SHORTS else StudioTask.VIDEO).id, Studio.toText(sc), "", plan)
        }
    }

    /** Movies/Lumen or Pictures/Lumen; before Android 10 the folder of the app. A file saved before is not doubled. */
    private fun toGallery(ctx: Context, f: File) {
        val video = StudioStock.isVideo(f.path)
        val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        if (Build.VERSION.SDK_INT < 29) {
            ctx.getExternalFilesDir(folder)?.let { f.copyTo(File(it, f.name), overwrite = true) }
            return
        }
        val table = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val name = "Lumen_" + f.name
        ctx.contentResolver.query(table, arrayOf(MediaStore.MediaColumns._ID), MediaStore.MediaColumns.DISPLAY_NAME + "=?", arrayOf(name), null)?.use { if (it.count > 0) return }
        val uri = ctx.contentResolver.insert(table, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, when (f.extension) { "jpg" -> "image/jpeg"; "webm" -> "video/webm"; else -> "video/mp4" })
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Lumen")
        }) ?: throw java.io.IOException(t("Галерея не приняла файл", "The gallery did not take the file"))
        ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
    }

    private fun keys() = stockKeySheet {
        keep()
        render()
    }
}

/** Free keys of Pexels and Pixabay (the catalogs of Wikimedia need none): several per service, checked before they are saved; they stay on the phone. */
fun LumenBase.stockKeySheet(onChange: () -> Unit) {
    bottomSheet(t("🔑 Ключи Pexels и Pixabay", "🔑 Pexels and Pixabay keys"), {}) { dismiss ->
        muted(t("Без ключей ищем только в Wikimedia и Openverse, а там всего несколько поисков в день. Бесплатные ключи Pexels и Pixabay дают намного больше выбора. " +
            "Можно вставить несколько ключей через запятую: они чередуются. Ключи хранятся только на телефоне, зашифрованными.",
            "Without keys only Wikimedia and Openverse are searched, just a few searches a day. Free Pexels and Pixabay keys give far more choice. " +
                "Several keys can be pasted, separated by commas: they take turns. The keys stay on the phone, encrypted."))
        listOf(Triple("Pexels", StudioStock.PEXELS_KEY, StudioStock.PEXELS_KEY_URL), Triple("Pixabay", StudioStock.PIXABAY_KEY, StudioStock.PIXABAY_KEY_URL)).forEach { (name, id, url) ->
            val n = StockTurbo.keys(KeyVault.get(id)).size
            val field = edit(if (n > 0) t("$name: ключей $n (вставьте новые, чтобы заменить)", "$name: $n keys (paste new ones to replace)") else t("Ключ $name", "$name key"))
            val source = if (id == StudioStock.PEXELS_KEY) StudioStock.PEXELS else StudioStock.PIXABAY
            fun put(keys: List<String>) {
                KeyVault.put(id, keys.joinToString(","))
                dismiss()
                onChange()
            }
            row(
                btn(ctx, t("Получить ключ", "Get a key"), style = BtnStyle.TEXT) { openUrl(url) },
                btn(ctx, t("Проверить и сохранить", "Check and save"), style = BtnStyle.TONAL) {
                    val keys = StockTurbo.keys(field.text.toString())
                    if (keys.isEmpty()) return@btn toast(t("Вставьте ключ", "Paste a key"))
                    toast(t("Проверяю…", "Checking…"))
                    Lumen.async({ StudioBroll.checkKeys(source, keys) }, { err(it) }) { res ->
                        if (isFinishing || isDestroyed) return@async
                        // a spent or unreachable service says nothing bad about the key
                        val good = keys.filterIndexed { i, _ -> res[i] != StockFail.BAD_KEY }
                        toast(when {
                            good.isEmpty() -> t("$name не принял ключ", "$name refused the key")
                            res.any { it == StockFail.BAD_KEY } -> t("Сохранено ключей: ${good.size}, не подошло: ${keys.size - good.size}", "Keys saved: ${good.size}, refused: ${keys.size - good.size}")
                            res.all { it == null } -> t("Ключ $name работает и сохранён", "The $name key works and is saved")
                            else -> t("Сохранено, но проверить не удалось: $name не ответил", "Saved, but not checked: $name did not answer")
                        })
                        if (good.isNotEmpty()) put(good)
                    }
                }
            )
            if (n > 0) button(t("Удалить ключи $name", "Delete the $name keys"), style = BtnStyle.TEXT) { put(emptyList()) }
        }
    }
}
