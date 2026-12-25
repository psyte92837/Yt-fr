/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.AlertDialog
import android.app.TimePickerDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CancellationException

/** The "Themes" tab of [RemakeActivity]: the morning, the themes, the list of a theme with ticks, its settings. */
internal class RemakeTopicsUi(private val a: RemakeActivity) {
    /** The theme whose list is open, "" — all themes. */
    var open = ""
    private var filter = "new"
    private var shown = PAGE

    private companion object { const val PAGE = 40 }

    private fun redraw() { if (!a.isDestroyed) a.redraw() }
    private fun ended(e: Throwable?) {
        if (e != null && e !is CancellationException) a.toast((e.message ?: t("Не получилось", "Failed")).take(250))
        redraw()
    }

    fun main(c: Col) {
        val topic = RemakeTopics.get(open)
        if (topic != null) return list(c, topic)
        open = ""
        val all = RemakeTopics.list()
        c.muted(t("Каждое утро Lumen сам ищет новые видео по вашим темам и убирает те, что с надписями и что уже были. Вы отмечаете нужные — ролики делаются по очереди, каждый с настройками своей темы.",
            "Every morning Lumen finds new videos on your themes and drops those with texts on the picture and those shown before. You tick the ones you need — the videos are made in turn, each with the settings of its theme."))
        running(c)
        c.card {
            h2(t("🌅 Утро", "🌅 Morning"))
            check(t("Искать новые видео каждое утро", "Find new videos every morning"), RemakeTopics.morning) {
                RemakeTopics.morning = it
                RemakeTopics.schedule(a, again = true)
                if (it) a.askNotes()
            }
            val time = btn(ctx, clock(), style = BtnStyle.TONAL) {}
            time.setOnClickListener {
                TimePickerDialog(a, { _, h, m -> RemakeTopics.minute = h * 60 + m; time.text = clock(); RemakeTopics.schedule(a, again = true) }, RemakeTopics.minute / 60, RemakeTopics.minute % 60, true).show()
            }
            add(time, 4)
            muted(t("Поиск начинается примерно за полтора часа, а уведомление приходит к этому времени. Android может его сдвинуть, если телефон экономит заряд: тогда разрешите Lumen работать без ограничений батареи.",
                "The search starts about an hour and a half earlier, the notification comes by this time. Android may shift it when saving power: allow Lumen to run without battery limits then."))
            check(t("Продолжать очередь роликов, когда обновится лимит Gemini", "Go on with the line of videos when the Gemini limit is renewed"), RemakeBatch.autoResume) { RemakeBatch.autoResume = it }
        }
        val marks = RemakeUsed.marks()
        var ticked = 0
        for (x in all) {
            val s = RemakeTopics.found(x.id)
            val fresh = s.found.count { marks.of(it.id) == RMark.NEW }
            ticked += s.picked.size
            c.card {
                h2(x.name.ifBlank { x.request.take(40) } + if (s.viewedAt < s.at && s.found.isNotEmpty()) " 🔵" else "")
                muted(listOfNotNull(t("новых: $fresh", "new: $fresh"), (s.found.size - fresh).takeIf { it > 0 }?.let { t("использовано: $it", "used: $it") },
                    s.picked.size.takeIf { it > 0 }?.let { t("отмечено: $it", "ticked: $it") }, if (s.at > 0) day(s.at) else t("ещё не искали", "not searched yet"),
                    RemakeTopics.dropped(x.id).size.takeIf { it > 0 }?.let { t("отсеяно: $it", "dropped: $it") }, if (x.on) null else t("утром не искать", "not in the morning")).joinToString(" · "))
                row(
                    btn(ctx, t("Открыть список", "Open the list"), primary = s.found.isNotEmpty()) { show(x) },
                    btn(ctx, t("🔎 Найти", "🔎 Find"), style = BtnStyle.TONAL) { find(listOf(x)) },
                    btn(ctx, "⚙", style = BtnStyle.TEXT) { settings(x) }
                )
            }
        }
        c.row(
            btn(a, t("＋ Новая тема", "＋ New theme"), primary = all.isEmpty()) { create() },
            btn(a, t("🔎 Найти по всем", "🔎 Find for all"), style = BtnStyle.TONAL) { if (all.isEmpty()) a.toast(t("Сначала добавьте тему", "Add a theme first")) else find(all) }
        )
        if (all.isEmpty()) c.button(t("🚗 Пример: Автомобили", "🚗 Example: Cars"), style = BtnStyle.TONAL) {
            settings(blank(t("🚗 Автомобили", "🚗 Cars"), t("красивые кадры автомобилей: суперкары, классика, запуск двигателя, дрифт, салон", "beautiful car shots: supercars, classics, engine starts, drift, interiors")))
        }
        if (ticked > 0) c.button(t("🎬 Сделать отмеченные во всех темах ($ticked)", "🎬 Make the ticked in all themes ($ticked)"), primary = true) { make(all) }
        val seen = RemakeTopics.seenCount()
        if (seen > 0) c.button(t("📄 Список пропускаемых ($seen)", "📄 Videos to pass over ($seen)"), style = BtnStyle.TEXT) { seenSheet() }
        if (seen > 0) c.button(t("Забыть показанные видео ($seen)", "Forget the videos shown before ($seen)"), style = BtnStyle.TEXT) {
            AlertDialog.Builder(a).setTitle(t("Забыть показанные?", "Forget the shown ones?"))
                .setMessage(t("Список пропускаемых очистится, и поиск снова сможет предложить видео, которые вы уже видели или удалили. Озвученные раньше он всё равно не предложит.", "The list of videos to pass over is cleared, and the search may offer those you have already seen or deleted. Those voiced before are still not offered."))
                .setPositiveButton(t("Забыть", "Forget")) { _, _ -> RemakeTopics.forgetSeen(); redraw() }.setNegativeButton(t("Отмена", "Cancel"), null).show()
        }
    }

    private fun clock() = "🕗 " + String.format(Locale.US, "%02d:%02d", RemakeTopics.minute / 60, RemakeTopics.minute % 60)
    private fun day(at: Long) = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(at))

    private fun running(c: Col) {
        val task = RemakeTopics.task() ?: return
        c.card {
            val (tv, _) = working(task.message.ifBlank { t("Ищу…", "Searching…") })
            a.follow(RemakeTopics.TASK, tv)
            button(t("■ Остановить", "■ Stop"), style = BtnStyle.TEXT) { BgTasks.stop(task) }
        }
    }

    private fun show(x: RTopic) {
        open = x.id
        filter = "new"
        shown = PAGE
        redraw()
    }

    private fun find(l: List<RTopic>) {
        if (RemakeTopics.task() != null) return a.toast(t("Поиск уже идёт", "The search is already running"))
        RemakeTopics.run(a, l) { ended(it) }
        redraw()
    }

    // ---------- the list of a theme ----------

    private fun list(c: Col, x: RTopic) {
        var s = RemakeTopics.found(x.id)
        if (s.viewedAt < s.at) { s = s.copy(viewedAt = System.currentTimeMillis()); RemakeTopics.setFound(x.id, s) }
        val marks = RemakeUsed.marks()
        c.row(
            btn(a, t("← Темы", "← Themes"), style = BtnStyle.TEXT) { open = ""; redraw() },
            btn(a, t("🔎 Найти ещё", "🔎 Find more"), style = BtnStyle.TONAL) { find(listOf(x)) },
            btn(a, "⚙", style = BtnStyle.TEXT) { settings(x) }
        )
        running(c)
        c.h2(x.name)
        val out = RemakeTopics.dropped(x.id)
        if (s.found.isEmpty() && out.isEmpty()) { c.muted(t("Пока пусто. Нажмите «🔎 Найти ещё».", "Empty so far. Tap \"🔎 Find more\".")); return }
        val used = s.found.count { marks.of(it.id) != RMark.NEW }
        c.add(choiceChips(a, listOf("new" to t("Новые · ${s.found.size - used}", "New · ${s.found.size - used}"), "used" to t("Использованные · $used", "Used · $used"), "out" to t("Отсеянные · ${out.size}", "Dropped · ${out.size}"), "all" to t("Все", "All")), filter) {
            filter = it; shown = PAGE; redraw()
        }, 4)
        if (filter == "out") return droppedList(c, x, out, marks)
        val part = s.found.filter { f -> filter == "all" || (marks.of(f.id) == RMark.NEW) == (filter == "new") }
        lateinit var go: android.widget.TextView
        fun label() { go.text = RemakeTopics.found(x.id).picked.size.let { n -> if (n == 0) t("Отметьте видео", "Tick videos") else t("🎬 Сделать отмеченные ($n)", "🎬 Make the ticked ($n)") } }
        fun pick(f: (Set<String>) -> Set<String>) = RemakeTopics.found(x.id).let { RemakeTopics.setFound(x.id, it.copy(picked = f(it.picked))) }
        c.row(
            btn(a, t("Отметить новые", "Tick the new"), style = BtnStyle.TEXT) { pick { p -> p + s.found.map { it.id }.filter { marks.of(it) == RMark.NEW } }; redraw() },
            btn(a, t("Снять все", "Untick all"), style = BtnStyle.TEXT) { pick { emptySet() }; redraw() }
        )
        go = btn(a, "", primary = true) { make(listOf(x)) }
        label()
        c.add(go, 4)
        if (part.isNotEmpty()) c.button(t("🗑 Удалить неотмеченные", "🗑 Delete the unticked"), style = BtnStyle.TEXT) {
            val picked = RemakeTopics.found(x.id).picked
            deleteAll(x, part.map { it.id }.filter { it !in picked })
        }
        for (f in part.take(shown)) c.card {
            a.foundRow(this, f, f.id in s.picked, marks) { v -> pick { p -> if (v) p + f.id else p - f.id }; label() }
            button(t("🗑 Удалить", "🗑 Delete"), style = BtnStyle.TEXT) { deleteOne(x, f) }
        }
        if (part.isEmpty()) c.muted(t("Здесь ничего нет", "Nothing here"))
        if (part.size > shown) c.button(t("Показать ещё (${part.size - shown})", "Show more (${part.size - shown})"), style = BtnStyle.TONAL) { shown += PAGE; redraw() }
    }

    /** History of the videos dropped for their texts; a ticked one goes back to the list of the theme. */
    private fun droppedList(c: Col, x: RTopic, out: List<RFound>, marks: RemakeUsed.Marks) {
        c.muted(t("Здесь видео, которые не прошли фильтры темы: надписи, ориентация, язык, или их не удалось проверить. В утренний список они не попадают. Нажмите на картинку, чтобы посмотреть, а если видео подходит, отметьте его: оно перейдёт в список темы.",
            "Videos that did not pass the filters of the theme (texts, orientation, language) or could not be checked. They are not in the morning list. Tap a picture to look; if the video is fine, tick it: it goes to the list of the theme."))
        if (out.isNotEmpty()) c.button(t("🗑 Удалить все отсеянные", "🗑 Delete all the dropped"), style = BtnStyle.TEXT) { deleteAll(x, out.map { it.id }) }
        for (f in out.take(shown)) c.card {
            button(t("🗑 Удалить", "🗑 Delete"), style = BtnStyle.TEXT) { deleteOne(x, f) }
            a.foundRow(this, f, false, marks) { v ->
                if (v) { RemakeTopics.restore(x.id, f.id); a.toast(t("Добавлено в список темы и отмечено", "Added to the list of the theme and ticked")); redraw() }
            }
        }
        if (out.isEmpty()) c.muted(t("Здесь ничего нет", "Nothing here"))
        if (out.size > shown) c.button(t("Показать ещё (${out.size - shown})", "Show more (${out.size - shown})"), style = BtnStyle.TONAL) { shown += PAGE; redraw() }
    }

    private fun deleteOne(x: RTopic, f: RFound) {
        RemakeTopics.delete(x.id, setOf(f.id))
        a.toast(t("Удалено. Поиск его больше не предложит", "Deleted. The search will not offer it again"))
        redraw()
    }

    private fun deleteAll(x: RTopic, ids: List<String>) {
        if (ids.isEmpty()) return a.toast(t("Удалять нечего", "Nothing to delete"))
        AlertDialog.Builder(a).setTitle(t("Удалить видео: ${ids.size}?", "Delete ${ids.size} videos?"))
            .setMessage(t("Они исчезнут из списка. Названия и ссылки останутся текстом, чтобы поиск их пропускал. Сделанные ролики не удаляются.",
                "They leave the list. Their names and links stay as text, so the search passes them over. The videos you made are not deleted."))
            .setPositiveButton(t("Удалить", "Delete")) { _, _ -> RemakeTopics.delete(x.id, ids.toSet()); shown = PAGE; redraw() }.setNegativeButton(t("Отмена", "Cancel"), null).show()
    }

    /** Names and links of the videos the search passes over: to find one, to let it be offered again, to send them all as a file. */
    private fun seenSheet() = a.bottomSheet(t("📄 Список пропускаемых", "📄 Videos to pass over"), onDismiss = { redraw() }) { _ ->
        muted(t("Поиск не предлагает эти видео. Хранятся только название и ссылка, до ${TopicLogic.KEEP_SEEN} штук.", "The search does not offer these. Only the name and the link are kept, up to ${TopicLogic.KEEP_SEEN}."))
        button(t("Отправить списком (файл .txt)", "Send as a list (.txt file)"), style = BtnStyle.TONAL) { shareSeen() }
        val q = edit(t("Найти по названию или ссылке", "Find by the name or link"), "")
        val box = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL }
        fun fill() {
            box.removeAllViews()
            val s = q.text.toString().trim().lowercase()
            val l = RemakeTopics.seenList().filter { s.isEmpty() || s in it.title.lowercase() || s in it.link.lowercase() }
            val c = Col(ctx, 0)
            for (v in l.take(PAGE)) c.card {
                p(v.title.ifBlank { v.id }, 14f)
                muted(v.link)
                row(
                    btn(ctx, t("▶ Смотреть", "▶ Watch"), style = BtnStyle.TEXT) { PlayerActivity.open(a, v.link) },
                    btn(ctx, t("Больше не пропускать", "Offer again"), style = BtnStyle.TEXT) { RemakeTopics.forget(v.id); fill() }
                )
            }
            if (l.size > PAGE) c.muted(t("Показаны последние $PAGE из ${l.size}. Остальные найдёт поиск.", "The latest $PAGE of ${l.size} are shown. Find the others by the name."))
            if (l.isEmpty()) c.muted(t("Ничего не найдено", "Nothing found"))
            box.addView(c.root)
        }
        q.addTextChangedListener(a.changed { fill() })
        add(box, 4)
        fill()
    }

    private fun shareSeen() = Lumen.async({
        val dir = java.io.File(a.externalCacheDir ?: a.cacheDir, "reports").apply { mkdirs() }
        java.io.File(dir, "lumen-videos.txt").apply { writeText(RemakeTopics.seenList().joinToString("\n") { it.title.ifBlank { it.id } + "\t" + it.link }) }
    }, a::err) { f ->
        val uri = androidx.core.content.FileProvider.getUriForFile(a, "${a.packageName}.provider", f)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        a.startActivity(android.content.Intent.createChooser(send, t("Отправить список", "Send the list")))
    }

    /** Puts the ticked videos of [topics] into one line, each with the prompt and choices of its theme. */
    private fun make(topics: List<RTopic>) {
        val marks = RemakeUsed.marks()
        val jobs = topics.map { x -> x to RemakeTopics.found(x.id).let { s -> s.found.filter { it.id in s.picked && marks.of(it.id) != RMark.WORK } } }.filter { it.second.isNotEmpty() }
        val n = jobs.sumOf { it.second.size }
        if (n == 0) return a.toast(t("Отметьте видео в списке", "Tick videos in the list"))
        val again = jobs.sumOf { (_, l) -> l.count { marks.of(it.id) == RMark.USED } }
        val empty = jobs.firstOrNull { it.first.opt.mode == Remake.BY_TOPIC && it.first.prompt.isBlank() }
        if (empty != null) return a.toast(t("В теме «${empty.first.name}» напишите в ⚙, о чём рассказать", "In \"${empty.first.name}\" write in ⚙ what to tell about"))
        AlertDialog.Builder(a).setTitle(t("Сделать роликов: $n?", "Make $n videos?"))
            .setMessage(jobs.joinToString("\n") { (x, l) -> "${x.name}: ${l.size}" } + (if (again > 0) t("\n\nИз них уже использованы раньше: $again.", "\n\nUsed before: $again of them.") else "") +
                t("\n\nРолики делаются по одному, на каждый 2–3 запроса Gemini. Когда дневной лимит кончится, очередь подождёт", "\n\nThe videos are made one by one, 2–3 Gemini requests each. When the daily limit is spent the line waits") +
                (if (RemakeBatch.autoResume) t(" его обновления и продолжит сама.", " for it to be renewed and goes on by itself.") else t(", пока вы её не продолжите.", " until you continue it.")))
            .setPositiveButton(t("Сделать", "Make")) { _, _ ->
                a.askNotes()
                for ((x, l) in jobs) {
                    // proofreading and the author's clip are switched for the whole section
                    val now = RemakePrefs.opt
                    val o = x.opt.copy(clip = if (RemakePrefs.hasClip) x.opt.clip else "", proof = now.proof, proofSec = now.proofSec, voiceModel = now.voiceModel, model = now.model)
                    val text = x.prompt.replace(Regex("\\s*\\[[^\\[\\]]{2,60}]"), "").trim().ifBlank { if (x.opt.mode == Remake.BY_DUB) Remake.PLAIN_DUB else Remake.PLAIN }
                    RemakeBatch.add(a, l, text, o)
                    RemakeTopics.found(x.id).let { s -> RemakeTopics.setFound(x.id, s.copy(picked = s.picked - l.map { it.id }.toSet())) }
                }
                a.toMine()
            }.setNegativeButton(t("Отмена", "Cancel"), null).show()
    }

    // ---------- settings of a theme ----------

    private fun blank(name: String = "", request: String = "") = RTopic("t" + System.currentTimeMillis(), name, request, maxSec = TopicLogic.SHORTS_SEC, opt = RemakePrefs.opt.let { if (it.mode == Remake.BY_TEXT) it.copy(mode = Remake.BY_VIDEO) else it })
    private fun create() = settings(blank())

    /** All languages, only the ticked ones, or all but the ticked. */
    private fun Col.languages(start: RTopic, set: ((RTopic) -> RTopic) -> Unit) {
        var mode = start.langMode
        val on = start.langs.toMutableSet()
        val box = Col(ctx, 0)
        fun fill() {
            box.root.removeAllViews()
            if (mode == VideoLang.ANY) return
            box.chips(VideoLang.all.map { (code, name) ->
                chip(ctx, name, code in on) {
                    if (!on.add(code)) on.remove(code)
                    set { it.copy(langs = on.toList()) }
                    fill()
                }
            }, collapseAfter = 99)
            box.muted((if (on.isEmpty()) t("Ничего не отмечено: фильтр не действует. ", "Nothing is ticked: the filter is off. ") else "") +
                t("Язык Lumen узнаёт по названию, а у подошедших ещё и по речи (автосубтитры YouTube). Если речи нет, решает название.", "Lumen tells the language by the title, and for the fitting ones by the speech too (YouTube's automatic subtitles). Without speech the title decides."))
        }
        spinner(t("Язык видео", "Language of the videos"), listOf(VideoLang.ANY to t("Все подряд", "Any"), VideoLang.ONLY to t("Только отмеченные", "Only the ticked"), VideoLang.NOT to t("Кроме отмеченных", "All but the ticked")), mode) { m ->
            mode = m
            if (m == VideoLang.ONLY && on.isEmpty()) on += "en"
            set { it.copy(langMode = m, langs = on.toList()) }
            fill()
        }
        add(box.root, 0)
        fill()
    }

    private fun Col.graph(start: RTopic, set: ((RTopic) -> RTopic) -> Unit) {
        val box = Col(ctx, 0)
        check(t("🕸 Искать и в рекомендациях YouTube", "🕸 Look through YouTube's recommendations too"), start.graph) { v -> set { it.copy(graph = v) }; box.root.visibility = if (v) android.view.View.VISIBLE else android.view.View.GONE }
        box.spinner(t("Глубина обхода", "Depth of the walk"), TopicLogic.DEPTHS.map { it to it.toString() }, start.depth) { d -> set { it.copy(depth = d) } }
        box.spinner(t("Сколько страниц открыть, не больше", "Pages to open, at most"), RecWalk.PAGES.map { it to it.toString() }, start.pages) { n -> set { it.copy(pages = n) } }
        box.muted(t("От найденных видео Lumen идёт к тем, что YouTube показывает рядом, от них дальше, и так до выбранной глубины. Фильтры те же, а Gemini одним запросом убирает то, что не по теме. Больше страниц — дольше поиск.",
            "From the found videos Lumen goes to those YouTube shows next to them, and on, down to the chosen depth. The filters are the same, and Gemini drops what is off the theme with one request. More pages take longer."))
        box.root.visibility = if (start.graph) android.view.View.VISIBLE else android.view.View.GONE
        add(box.root, 0)
    }

    private fun settings(start: RTopic) {
        var x = start
        var gone = false
        a.bottomSheet(t("⚙ Тема", "⚙ Theme"), onDismiss = {
            val name = x.name.trim().ifBlank { x.request.trim().take(30) }
            // what the search has learnt meanwhile is kept
            if (!gone && name.isNotEmpty()) RemakeTopics.put((RemakeTopics.get(x.id) ?: x).let { cur -> x.copy(name = name, queries = cur.queries, queriesAt = cur.queriesAt, queriesFor = cur.queriesFor, lastDay = cur.lastDay) })
            redraw()
        }) { dismiss ->
            edit(t("Название: Автомобили", "Name: Cars"), x.name).addTextChangedListener(a.changed { x = x.copy(name = it) })
            edit(t("Что искать: красивые кадры автомобилей, запуск двигателя, дрифт", "What to find: beautiful car shots, engine starts, drift"), x.request, multiline = true)
                .addTextChangedListener(a.changed { x = x.copy(request = it) })
            muted(t("Gemini раз в три дня придумывает по этому описанию новые запросы для YouTube, чтобы видео не повторялись.", "Every three days Gemini thinks up new YouTube queries from this, so the videos do not repeat."))
            check(t("Искать каждое утро", "Find every morning"), x.on) { x = x.copy(on = it) }
            val own = edit(t("Сколько видео (от 1 до ${TopicLogic.MAX_COUNT})", "How many videos (1 to ${TopicLogic.MAX_COUNT})"), x.count.toString(), number = true)
            own.addTextChangedListener(a.changed { s -> s.trim().toIntOrNull()?.let { x = x.copy(count = it.coerceIn(1, TopicLogic.MAX_COUNT)) } })
            add(choiceChips(ctx, TopicLogic.COUNTS.map { it to it.toString() }, x.count) { own.setText(it.toString()) }, 0)
            spinner(t("Ориентация", "Orientation"), listOf("v" to t("📱 Вертикальные", "📱 Vertical"), "h" to t("🖥 Горизонтальные", "🖥 Horizontal"), "" to t("Любые", "Any")), x.shape) { x = x.copy(shape = it) }
            spinner(t("Длина: не больше", "Length: at most"), TopicLogic.MAX_SECS.map { it to RemakeFind.lengthName(it) }, x.maxSec) { x = x.copy(maxSec = it) }
            spinner(t("Длина: не меньше", "Length: at least"), TopicLogic.MIN_SECS.map { s -> s to if (s == 0) t("любая", "any") else if (s < 60) t("от $s с", "from $s s") else t("от ${s / 60} мин", "from ${s / 60} min") }, x.minSec) { x = x.copy(minSec = it) }
            muted(t("Шортсы на YouTube бывают до 3 минут. Если «не меньше» больше, чем «не больше», оно не действует.", "Shorts on YouTube may last up to 3 minutes. \"At least\" longer than \"at most\" is ignored."))
            languages(x) { f -> x = f(x) }
            spinner(t("Свежесть", "Freshness"), TopicLogic.PERIODS.map { it to when (it) {
                "today" -> t("за день", "a day"); "week" -> t("за неделю", "a week"); "month" -> t("за месяц", "a month"); "year" -> t("за год", "a year"); else -> t("любая", "any")
            } }, x.period) { x = x.copy(period = it) }
            spinner(t("Надписи на видео", "Texts on the picture"), listOf(0 to t("Совсем без надписей", "None at all"), 1 to t("Мелкие можно (ник, логотип)", "Small ones are fine (a nick, a logo)"), 2 to t("Не проверять", "Do not check")), x.strict) { x = x.copy(strict = it) }
            muted(t("Надписи ищет сам телефон, без Gemini и без лимитов: по три кадра каждого видео, на любом языке. Короткая надпись между кадрами может проскочить, а крупные буквы в самой съёмке (вывеска, приборы) могут посчитаться надписью.",
                "The phone itself looks for texts, without Gemini and its limits: three frames of every video, any language. A short text between the frames may slip through, and large letters in the scene itself (a sign, a dashboard) may count as a text."))
            graph(x) { f -> x = f(x) }
            edit(t("Любимые каналы: ссылка или @имя, по одному в строке", "Favourite channels: a link or @name, one per line"), x.channels, multiline = true).addTextChangedListener(a.changed { x = x.copy(channels = it) })
            edit(t("Стоп-слова через запятую: реакция, сборник", "Stop words by commas: reaction, compilation"), x.stop, multiline = true).addTextChangedListener(a.changed { x = x.copy(stop = it) })
            h2(t("Как делать ролики этой темы", "How the videos of this theme are made"))
            add(segBar(ctx, listOf(t("🎞 По смыслу", "🎞 By the video"), t("🗣 Перевод", "🗣 Translation"), t("✍ Свой", "✍ My content")), when (x.opt.mode) { Remake.BY_TOPIC -> 2; Remake.BY_DUB -> 1; else -> 0 }) {
                x = x.copy(opt = x.opt.copy(mode = when (it) { 0 -> Remake.BY_VIDEO; 1 -> Remake.BY_DUB; else -> Remake.BY_TOPIC }))
            }, 4)
            val pr = edit(t("Промпт: о чём и как говорить (необязательно)", "Prompt: what to say and how (optional)"), x.prompt, multiline = true)
            pr.addTextChangedListener(a.changed { x = x.copy(prompt = it) })
            button(t("📚 100 готовых промптов", "📚 100 ready prompts"), style = BtnStyle.TONAL) { a.templates { s -> pr.setText(s) } }
            edit(t("Текст в конце (необязательно)", "Text at the end (optional)"), x.opt.tail, multiline = true).addTextChangedListener(a.changed { s -> x = x.copy(opt = x.opt.copy(tail = s.trim())) })
            with(a) { options(x.opt, full = true, section = false) { o -> x = x.copy(opt = o.copy(tail = x.opt.tail, mode = x.opt.mode)) } }
            button(t("Готово", "Done"), primary = true) { dismiss() }
            button(t("🗑 Удалить тему", "🗑 Delete the theme"), style = BtnStyle.TEXT) {
                AlertDialog.Builder(ctx).setTitle(t("Удалить тему?", "Delete the theme?")).setMessage(t("Сделанные ролики останутся.", "The videos already made stay."))
                    .setPositiveButton(t("Удалить", "Delete")) { _, _ -> gone = true; RemakeTopics.remove(x.id); if (open == x.id) open = ""; dismiss() }.setNegativeButton(t("Отмена", "Cancel"), null).show()
            }
        }
    }
}
