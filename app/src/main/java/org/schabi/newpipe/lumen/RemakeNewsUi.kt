/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CancellationException

/** The "News" tab of [RemakeActivity]: the themes, the news of a theme with ticks, the choice of the footage, the settings. */
internal class RemakeNewsUi(private val a: RemakeActivity) {
    /** The theme whose news are open, "" — all themes. */
    var open = ""
    private var filter = "new"
    private var shown = PAGE

    private companion object { const val PAGE = 30 }

    private fun redraw() { if (!a.isDestroyed) a.redraw() }
    private fun ended(e: Throwable?) {
        if (e != null && e !is CancellationException) a.toast((e.message ?: t("Не получилось", "Failed")).take(250))
        redraw()
    }
    private fun day(at: Long) = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(at))
    private fun clock() = "🕗 " + String.format(Locale.US, "%02d:%02d", RemakeTopics.minute / 60, RemakeTopics.minute % 60)

    fun main(c: Col) {
        RemakeNews.get(open)?.let { return news(c, it) }
        open = ""
        val all = RemakeNews.list()
        c.muted(t("Lumen собирает свежие новости по вашим темам, а Gemini оставляет самые интересные. Вы отмечаете нужные: Lumen читает статью, находит видеоряд на YouTube и делает короткий ролик с озвучкой и субтитрами.",
            "Lumen gathers fresh news on your themes and Gemini leaves the most interesting. You tick the ones you need: Lumen reads the article, finds footage on YouTube and makes a short video with a voice and subtitles."))
        running(c)
        c.card {
            h2(t("🌅 Утренняя сводка", "🌅 Morning digest"))
            check(t("Собирать каждое утро", "Gather every morning"), RemakeTopics.morning) {
                RemakeTopics.morning = it
                RemakeTopics.schedule(a, again = true)
                if (it) a.askNotes()
            }
            val time = btn(ctx, clock(), style = BtnStyle.TONAL) {}
            time.setOnClickListener {
                TimePickerDialog(a, { _, h, m -> RemakeTopics.minute = h * 60 + m; time.text = clock(); RemakeTopics.schedule(a, again = true) }, RemakeTopics.minute / 60, RemakeTopics.minute % 60, true).show()
            }
            add(time, 4)
            muted(t("Выключатель и время общие с вкладкой «Темы». Отдельную тему можно убрать из утра в её ⚙.", "The switch and the time are shared with the Themes tab. A single theme can be left out in its ⚙."))
        }
        var ticked = 0
        for (x in all) {
            val s = RemakeNews.found(x.id)
            ticked += s.picked.size
            c.card {
                h2(x.name + if (s.viewedAt < s.at && s.items.isNotEmpty()) " 🔵" else "")
                muted(listOfNotNull(t("новых: ${s.items.count { it.state.isEmpty() }}", "new: ${s.items.count { it.state.isEmpty() }}"), s.picked.size.takeIf { it > 0 }?.let { t("отмечено: $it", "ticked: $it") },
                    s.items.count { it.state == "ready" }.takeIf { it > 0 }?.let { t("ждут выбора видеоряда: $it", "footage to choose: $it") }, s.items.count { it.state == "made" }.takeIf { it > 0 }?.let { t("в роликах: $it", "in videos: $it") },
                    if (s.at > 0) day(s.at) else t("ещё не искали", "not searched yet"), if (x.on) null else t("утром не искать", "not in the morning")).joinToString(" · "))
                row(
                    btn(ctx, t("Открыть список", "Open the list"), primary = s.items.isNotEmpty()) { open = x.id; filter = "new"; shown = PAGE; redraw() },
                    btn(ctx, t("🔎 Найти", "🔎 Find"), style = BtnStyle.TONAL) { find(listOf(x)) },
                    btn(ctx, "⚙", style = BtnStyle.TEXT) { settings(x) }
                )
            }
        }
        c.row(
            btn(a, t("＋ Новая тема", "＋ New theme"), primary = all.isEmpty()) { settings(blank()) },
            btn(a, t("🔎 Найти по всем", "🔎 Find for all"), style = BtnStyle.TONAL) { if (all.isEmpty()) a.toast(t("Сначала добавьте тему", "Add a theme first")) else find(all) }
        )
        if (all.isEmpty()) c.button(t("🚗 Пример: новости автомобилей", "🚗 Example: car news"), style = BtnStyle.TONAL) {
            settings(blank(t("🚗 Автоновости", "🚗 Car news"), t("необычные и новые автомобили: премьеры, электромобили, стартапы, рекорды, странные решения инженеров", "unusual and new cars: premieres, electric cars, startups, records, odd engineering")))
        }
        if (ticked > 0) c.button(t("🎬 Сделать отмеченные во всех темах ($ticked)", "🎬 Make the ticked in all themes ($ticked)"), primary = true) { make(all) }
        val seen = RemakeNews.seenCount()
        if (seen > 0) c.button(t("Забыть показанные новости ($seen)", "Forget the news shown before ($seen)"), style = BtnStyle.TEXT) {
            AlertDialog.Builder(a).setTitle(t("Забыть показанные?", "Forget the shown ones?")).setMessage(t("Поиск снова сможет предложить новости, которые вы уже видели.", "The search may offer the news you have seen again."))
                .setPositiveButton(t("Забыть", "Forget")) { _, _ -> RemakeNews.forgetSeen(); redraw() }.setNegativeButton(t("Отмена", "Cancel"), null).show()
        }
    }

    private fun running(c: Col) {
        for ((id, task) in listOf(RemakeNews.TASK to RemakeNews.task(), RemakeNews.MAKE to RemakeNews.making())) {
            if (task == null) continue
            c.card {
                val (tv, _) = working(task.message.ifBlank { t("Ищу…", "Searching…") })
                a.follow(id, tv)
                button(t("■ Остановить", "■ Stop"), style = BtnStyle.TEXT) { BgTasks.stop(task) }
            }
        }
    }

    private fun find(l: List<NTopic>) {
        if (RemakeNews.task() != null) return a.toast(t("Поиск уже идёт", "The search is already running"))
        RemakeNews.run(a, l) { ended(it) }
        redraw()
    }

    // ---------- the news of a theme ----------

    private fun news(c: Col, x: NTopic) {
        if (RemakeNews.found(x.id).let { it.viewedAt < it.at }) RemakeNews.change(x.id) { it.copy(viewedAt = System.currentTimeMillis()) }
        val s = RemakeNews.found(x.id)
        c.row(
            btn(a, t("← Новости", "← News"), style = BtnStyle.TEXT) { open = ""; redraw() },
            btn(a, t("🔎 Найти ещё", "🔎 Find more"), style = BtnStyle.TONAL) { find(listOf(x)) },
            btn(a, "⚙", style = BtnStyle.TEXT) { settings(x) }
        )
        running(c)
        c.h2(x.name)
        c.button(t("＋ Добавить новость по ссылке", "＋ Add a news by its link"), style = BtnStyle.TEXT) { byLink(x) }
        if (s.report.isNotEmpty()) c.muted(t("Источники: ", "Sources: ") + s.report.joinToString(" · ") { "${it.first}: ${it.second}" })
        if (s.items.isEmpty()) { c.muted(t("Пока пусто. Нажмите «🔎 Найти ещё».", "Empty so far. Tap \"🔎 Find more\".")); return }
        fun of(f: String) = s.items.filter { when (f) { "new" -> it.state.isEmpty() || it.state == "error"; "ready" -> it.state == "ready"; else -> it.state == "made" } }
        c.add(choiceChips(a, listOf("new" to t("Новые · ${of("new").size}", "New · ${of("new").size}"), "ready" to t("Выбрать видеоряд · ${of("ready").size}", "Choose footage · ${of("ready").size}"),
            "made" to t("В роликах · ${of("made").size}", "In videos · ${of("made").size}")), filter) { filter = it; shown = PAGE; redraw() }, 4)
        val part = of(filter)
        lateinit var go: android.widget.TextView
        fun label() { go.text = RemakeNews.found(x.id).picked.size.let { n -> if (n == 0) t("Отметьте новости", "Tick news") else t("🎬 Сделать ролики ($n)", "🎬 Make videos ($n)") } }
        fun pick(f: (Set<String>) -> Set<String>) = RemakeNews.change(x.id) { it.copy(picked = f(it.picked)) }
        if (filter == "new" && part.isNotEmpty()) {
            c.row(
                btn(a, t("Отметить все", "Tick all"), style = BtnStyle.TEXT) { pick { p -> p + part.map { it.id } }; redraw() },
                btn(a, t("Снять все", "Untick all"), style = BtnStyle.TEXT) { pick { emptySet() }; redraw() }
            )
            go = btn(a, "", primary = true) { make(listOf(x)) }
            label()
            c.add(go, 4)
        }
        for (i in part.take(shown)) c.card {
            head(this, i, if (filter == "new") i.id in s.picked else null) { v -> pick { p -> if (v) p + i.id else p - i.id }; label() }
            if (i.state == "error") p("⚠ " + i.error, 14f)
            if (i.state == "ready") {
                h2(t("Видеоряд", "Footage"))
                val marks = RemakeUsed.marks()
                for (f in i.clips) a.foundRow(this, f, f.id == i.clip, marks) { RemakeNews.choose(x.id, i.id, f.id); redraw() }
                button(t("🎬 Сделать ролик", "🎬 Make the video"), primary = true) {
                    a.askNotes()
                    RemakeNews.found(x.id).items.firstOrNull { it.id == i.id }?.let { RemakeNews.give(a, x, it) }
                    a.toMine()
                }
            }
            row(
                btn(ctx, t("Читать", "Read"), style = BtnStyle.TEXT) { read(i.url) },
                btn(ctx, t("🗑 Удалить", "🗑 Delete"), style = BtnStyle.TEXT) { RemakeNews.delete(x.id, setOf(i.id)); redraw() }
            )
            if (i.state == "made") row(
                btn(ctx, t("Открыть ролик", "Open the video"), style = BtnStyle.TONAL) {
                    val v = RemakeJob.list().firstOrNull { it.batch == i.batch }
                    if (v == null) a.toast(t("Этот ролик удалён", "This video was deleted")) else a.startActivity(RemakeActivity.intent(a, v.id))
                },
                btn(ctx, t("↻ Другой видеоряд", "↻ Other footage"), style = BtnStyle.TEXT) { RemakeNews.again(x.id, i.id); filter = "ready"; redraw() }
            )
        }
        if (part.isEmpty()) c.muted(t("Здесь ничего нет", "Nothing here"))
        if (part.size > shown) c.button(t("Показать ещё (${part.size - shown})", "Show more (${part.size - shown})"), style = BtnStyle.TONAL) { shown += PAGE; redraw() }
        if (part.isNotEmpty()) c.button(if (filter == "new") t("🗑 Удалить неотмеченные", "🗑 Delete the unticked") else t("🗑 Очистить этот список", "🗑 Clear this list"), style = BtnStyle.TEXT) {
            val picked = RemakeNews.found(x.id).picked
            val ids = part.map { it.id }.filter { filter != "new" || it !in picked }.toSet()
            AlertDialog.Builder(a).setTitle(t("Удалить новости: ${ids.size}?", "Delete ${ids.size} news?")).setMessage(t("Поиск их больше не предложит. Сделанные ролики останутся.", "The search will not offer them again. The videos already made stay."))
                .setPositiveButton(t("Удалить", "Delete")) { _, _ -> RemakeNews.delete(x.id, ids); redraw() }.setNegativeButton(t("Отмена", "Cancel"), null).show()
        }
    }

    private fun head(c: Col, i: NItem, on: Boolean?, set: (Boolean) -> Unit) = with(c) {
        add(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val box = on?.let { v -> CheckBox(ctx).apply { isChecked = v; contentDescription = i.name; setOnCheckedChangeListener { _, b -> set(b) } } }
            if (box != null) addView(box)
            if (i.image.isNotEmpty()) addView(ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFF202020.toInt())
                Thumbs.load(this, i.image)
            }, LinearLayout.LayoutParams(a.dp(84), a.dp(56)).apply { rightMargin = a.dp(10) })
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(ctx, i.name, 15f, bold = true))
                addView(text(ctx, listOfNotNull(i.source.ifBlank { null }, if (i.at > 0) day(i.at) else null, if (i.met > 1) t("встретилась ${i.met} раз", "met ${i.met} times") else null).joinToString(" · "), 12f, color = Palette.MUTED))
                if (box != null) setOnClickListener { box.isChecked = !box.isChecked }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }, 0)
        if (i.why.isNotEmpty()) p(i.why, 14f)
        if (i.tr.isNotEmpty() && i.title != i.tr && !i.title.startsWith("http")) muted(i.title)
    }

    private fun read(url: String) {
        try {
            a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            a.toast(t("Не нашлось приложения, чтобы открыть ссылку", "No app to open the link"))
        }
    }

    private fun byLink(x: NTopic) = a.bottomSheet(t("Новость по ссылке", "A news by its link"), onDismiss = { redraw() }) { dismiss ->
        muted(t("Вставьте ссылку на статью. Она появится в списке отмеченной.", "Paste a link to the article. It appears in the list, ticked."))
        val e = edit("https://…", "")
        button(t("Добавить", "Add"), primary = true) {
            val u = Regex("https?://\\S+").find(e.text.toString())?.value
            if (u == null) a.toast(t("Это не похоже на ссылку", "This does not look like a link")) else { RemakeNews.addLink(x.id, u); filter = "new"; dismiss() }
        }
    }

    private fun make(topics: List<NTopic>) {
        if (RemakeNews.making() != null) return a.toast(t("Видеоряд уже ищется, подождите", "The footage is already being found, wait"))
        val jobs = topics.map { x -> x to RemakeNews.found(x.id).let { s -> s.items.filter { it.id in s.picked }.map { it.id } } }.filter { it.second.isNotEmpty() }
        val n = jobs.sumOf { it.second.size }
        if (n == 0) return a.toast(t("Отметьте новости в списке", "Tick news in the list"))
        AlertDialog.Builder(a).setTitle(t("Сделать роликов: $n?", "Make $n videos?"))
            .setMessage(jobs.joinToString("\n") { (x, l) -> "${x.name}: ${l.size}" + if (x.auto) "" else t(" (видеоряд выберете сами)", " (you choose the footage)") } +
                t("\n\nНа каждый ролик уходит 4–5 запросов Gemini: факты, выбор видео, текст и озвучка. Когда дневной лимит кончится, готовые к работе ролики подождут в очереди.", "\n\nEvery video takes 4–5 Gemini requests: the facts, the choice of footage, the text and the voice. When the daily limit is spent, the prepared videos wait in the line."))
            .setPositiveButton(t("Сделать", "Make")) { _, _ ->
                a.askNotes()
                RemakeNews.make(a, jobs) { good, e -> if (e == null) a.toast(if (good == n) t("Видеоряд найден: $good", "Footage found: $good") else t("Видеоряд найден: $good из $n. Причины — в списке новостей", "Footage found: $good of $n. The reasons are in the list of news")); ended(e) }
                redraw()
            }.setNegativeButton(t("Отмена", "Cancel"), null).show()
    }

    // ---------- settings of a theme ----------

    private fun blank(name: String = "", request: String = "") = NTopic("n" + System.currentTimeMillis(), name, request, opt = RemakePrefs.opt.copy(mode = Remake.BY_TOPIC))

    private fun Col.toggles(all: List<Pair<String, String>>, start: List<String>, set: (List<String>) -> Unit) {
        val on = start.toMutableList()
        val box = Col(ctx, 0)
        fun fill() {
            box.root.removeAllViews()
            box.chips(all.map { (id, name) -> chip(ctx, name, id in on) { if (!on.remove(id)) on += id; set(on.toList()); fill() } }, collapseAfter = 99)
        }
        add(box.root, 0)
        fill()
    }

    private fun settings(start: NTopic) {
        var x = start
        var gone = false
        a.bottomSheet(t("⚙ Тема новостей", "⚙ Theme of news"), onDismiss = {
            val name = x.name.trim().ifBlank { x.request.trim().take(30) }
            // what the search has learnt meanwhile is kept
            if (!gone && name.isNotEmpty()) RemakeNews.put((RemakeNews.get(x.id) ?: x).let { cur -> x.copy(name = name, queries = cur.queries, queriesFor = cur.queriesFor, lastDay = cur.lastDay) })
            redraw()
        }) { dismiss ->
            edit(t("Название: Автоновости", "Name: Car news"), x.name).addTextChangedListener(a.changed { x = x.copy(name = it) })
            edit(t("О чём новости: электромобили, стартапы, необычные машины", "What the news are about: electric cars, startups, unusual cars"), x.request, multiline = true).addTextChangedListener(a.changed { x = x.copy(request = it) })
            check(t("Собирать каждое утро", "Gather every morning"), x.on) { x = x.copy(on = it) }
            val own = edit(t("Сколько новостей (от 1 до ${News.MAX_COUNT})", "How many news (1 to ${News.MAX_COUNT})"), x.count.toString(), number = true)
            own.addTextChangedListener(a.changed { s -> s.trim().toIntOrNull()?.let { x = x.copy(count = it.coerceIn(1, News.MAX_COUNT)) } })
            add(choiceChips(ctx, News.COUNTS.map { it to it.toString() }, x.count) { own.setText(it.toString()) }, 0)
            spinner(t("Не старше", "Not older than"), News.HOURS.map { h -> h to when (h) { 24 -> t("суток", "a day"); 48 -> t("2 дней", "2 days"); 72 -> t("3 дней", "3 days"); 168 -> t("недели", "a week"); else -> t("месяца", "a month") } }, x.hours) { x = x.copy(hours = it) }
            h2(t("Где искать", "Where to look"))
            toggles(News.SOURCES.map { it to News.sourceName(it) }, x.sources) { x = x.copy(sources = it) }
            muted(t("«Тренды Google» — о чём сейчас ищут в стране, Gemini оставит только вашу тему. Reddit и GDELT отвечают медленно и иногда отказывают. Сколько дал каждый источник, видно над списком новостей.",
                "Google Trends is what the country searches for now; Gemini leaves only your theme. Reddit and GDELT are slow and sometimes refuse. What every source gave is shown above the list of news."))
            edit(t("Свои сайты или RSS-ленты, по одному в строке", "Your own sites or RSS feeds, one per line"), x.feeds, multiline = true).addTextChangedListener(a.changed { x = x.copy(feeds = it) })
            edit(t("Сабреддиты: r/cars, r/electricvehicles", "Subreddits: r/cars, r/electricvehicles"), x.subs, multiline = true).addTextChangedListener(a.changed { x = x.copy(subs = it) })
            h2(t("Языки новостей", "Languages of the news"))
            toggles(VideoLang.all, x.langs) { x = x.copy(langs = it) }
            muted(t("Ничего не отмечено — любые: Gemini сам выберет до трёх языков, на которых о теме пишут больше. Заголовки в списке будут на языке приложения.", "Nothing is ticked — any: Gemini itself picks up to three languages that write most about the theme. The titles in the list are in the language of the app."))
            edit(t("Стоп-слова через запятую", "Stop words by commas"), x.stop, multiline = true).addTextChangedListener(a.changed { x = x.copy(stop = it) })
            h2(t("Видеоряд", "Footage"))
            spinner(t("Ориентация", "Orientation"), listOf("v" to t("📱 Лучше вертикальные", "📱 Vertical preferred"), "h" to t("🖥 Лучше горизонтальные", "🖥 Horizontal preferred"), "" to t("Любые", "Any")), x.shape) { x = x.copy(shape = it) }
            spinner(t("Длина ролика: не больше", "Length of the video: at most"), News.MAX_SECS.map { it to RemakeFind.lengthName(it) }, x.maxSec) { x = x.copy(maxSec = it) }
            muted(t("Ролик длится столько же, сколько найденное видео. Если короткого нет, Lumen возьмёт видео до 3 минут.", "The video lasts as long as the footage. When there is no short one, Lumen takes a video up to 3 minutes."))
            check(t("Лучше без надписей на видео", "Preferably without texts on the picture"), x.clean) { x = x.copy(clean = it) }
            check(t("Брать лучший видеоряд самому, без вопроса", "Take the best footage without asking"), x.auto) { x = x.copy(auto = it) }
            h2(t("Как рассказывать", "How to tell it"))
            val pr = edit(t("Свои пожелания: с юмором, для подростков… (необязательно)", "Your wishes: with humour, for teenagers… (optional)"), x.prompt, multiline = true)
            pr.addTextChangedListener(a.changed { x = x.copy(prompt = it) })
            button(t("📚 100 готовых промптов", "📚 100 ready prompts"), style = BtnStyle.TONAL) { a.templates { s -> pr.setText(s) } }
            edit(t("Текст в конце (необязательно)", "Text at the end (optional)"), x.opt.tail, multiline = true).addTextChangedListener(a.changed { s -> x = x.copy(opt = x.opt.copy(tail = s.trim())) })
            with(a) { options(x.opt, full = true, section = false) { o -> x = x.copy(opt = o.copy(tail = x.opt.tail, mode = Remake.BY_TOPIC)) } }
            button(t("Готово", "Done"), primary = true) { dismiss() }
            button(t("🗑 Удалить тему", "🗑 Delete the theme"), style = BtnStyle.TEXT) {
                AlertDialog.Builder(ctx).setTitle(t("Удалить тему?", "Delete the theme?")).setMessage(t("Сделанные ролики останутся.", "The videos already made stay."))
                    .setPositiveButton(t("Удалить", "Delete")) { _, _ -> gone = true; RemakeNews.remove(x.id); if (open == x.id) open = ""; dismiss() }.setNegativeButton(t("Отмена", "Cancel"), null).show()
            }
        }
    }
}
