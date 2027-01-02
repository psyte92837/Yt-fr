/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView

/** A job of "Translations": its conditions, and the videos gathered by them with the state of their translation. */
class TransJobActivity : LumenBase() {
    companion object {
        fun intent(ctx: Context, id: Long = 0): Intent = Intent(ctx, TransJobActivity::class.java).putExtra("id", id)

        /** A new job with the form already filled in. */
        fun intent(ctx: Context, j: TJob): Intent = intent(ctx).putExtra("job", j.json())

        val TALK = listOf(0L, 100L, 500L, 1_000L, 5_000L, 10_000L)
        val SUBS = listOf(0L, 1_000L, 10_000L, 100_000L, 1_000_000L)

        /** A choice of a round number or one's own; 0 — any. */
        fun amount(c: Col, title: String, l: List<Long>, now: Long, ask: (String, Long, Long, (Long) -> Unit) -> Unit, f: (Long) -> Unit) =
            c.spinner(title, (l + now).distinct().sorted().map { it to if (it == 0L) t("Любое число", "Any number") else Fmt.num(it) } + (-1L to t("Другое число…", "Another number…")), now) { n -> if (n >= 0) f(n) else ask(title, now, Long.MAX_VALUE, f) }

        /** Length and the most views: what the lists of channels tell at once. */
        fun lengths(c: Col, j: TJob, ask: (String, Long, Long, (Long) -> Unit) -> Unit, set: ((TJob) -> TJob) -> Unit) {
            fun one(title: String, now: Int, f: (Int) -> Unit) = c.spinner(title, (listOf(0, 15, 30, 60, 90, 180, 300, 600, 1200, 1800, 3600, 7200) + now).distinct().sorted().map { it to if (it == 0) t("Любая", "Any") else JobLogic.secs(it) } +
                (-1 to t("Другая, в минутах…", "Another, in minutes…")), now) { s -> if (s >= 0) f(s) else ask(title + t(", минут", ", minutes"), (now / 60).toLong(), 240) { f((it * 60).toInt()) } }
            one(t("Длительность от", "Length from"), j.minSec) { s -> set { it.copy(minSec = s) } }
            one(t("Длительность до", "Length to"), j.maxSec) { s -> set { it.copy(maxSec = s) } }
            amount(c, t("Просмотров не больше", "Views at most"), listOf(0L, 100_000L, 1_000_000L, 10_000_000L), j.maxViews, ask) { n -> set { it.copy(maxViews = n) } }
        }

        /** "готово 12 из 30 · в работе 2". */
        fun about(x: TransDb.Job): String = when {
            x.finding || TransJobs.finding(x.id) != null -> t("Ищу видео…", "Looking for videos…")
            x.total == 0 -> x.message.ifBlank { t("Ещё не запускалось", "Not started yet") }
            else -> listOfNotNull(t("готово ${x.done} из ${x.total}", "${x.done} of ${x.total} done"), x.running.takeIf { it > 0 }?.let { t("в работе $it", "$it in progress") },
                x.waiting.takeIf { it > 0 }?.let { t("в очереди $it", "$it in the queue") }, x.free.takeIf { it > 0 }?.let { t("ждут выбора $it", "$it to choose from") }, x.bad.takeIf { it > 0 }?.let { t("с ошибкой $it", "$it failed") }, x.stopped.takeIf { it > 0 }?.let { t("остановлено $it", "$it stopped") }).joinToString(" · ")
        }
    }

    private var id = 0L
    private var job: TransDb.Job? = null
    private var videos: List<TransDb.JobRow> = emptyList()
    private var j = TJob()
    private var editing = false
    private var more = false
    private var how = false
    /** Videos the person does not want. */
    private val off = HashSet<String>()
    private val fields = ArrayList<Pair<EditText, (TJob, String) -> TJob>>()
    private var status: TextView? = null
    private val form = DubForm(this, { j.opt }, { j = j.copy(opt = it) }) { render() }
    private var seen = emptySet<String>()
    /** Videos of others that go first. */
    private var ahead = 0
    /** Opened from the notification of a job with failures: they are shown at once. */
    private var errors = false

    private fun active() = BgTasks.running().map { it.key }.filter { it.startsWith(DubJob.PREFIX) || it == "transjob:$id" }.toSet()
    private val watcher: () -> Unit = {
        if (!isDestroyed && !editing) {
            if (active() != seen || (job?.running ?: 0) > 0 && DubJob.running().isEmpty()) load() else TransJobs.finding(id)?.let { status?.text = it.message }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = savedInstanceState?.getLong("id") ?: intent.getLongExtra("id", 0)
        editing = savedInstanceState?.getBoolean("editing") ?: (id == 0L)
        j = savedInstanceState?.getString("job")?.let { TJob.from(it) } ?: fresh(intent)
        BgTasks.watchers += watcher
        // a link opens the form filled in: the limits are seen before the start
        more = intent.hasExtra("job")
        errors = savedInstanceState == null && intent.getBooleanExtra("errors", false)
        render()
    }

    private fun fresh(i: Intent) = i.getStringExtra("job")?.let { TJob.from(it) } ?: TJob(lang = if (DubJob.opt.target == "en") "" else "en", opt = DubJob.opt.copy(video = true, burn = true), ai = Llm.geminiKey() != null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        errors = intent.getBooleanExtra("errors", false)
        id = intent.getLongExtra("id", 0)
        editing = id == 0L
        off.clear()
        fields.clear()
        if (id == 0L) { j = fresh(intent); more = intent.hasExtra("job"); render() } else load()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        keep()
        outState.putLong("id", id)
        outState.putBoolean("editing", editing)
        outState.putString("job", j.json())
    }

    override fun onResume() {
        super.onResume()
        if (!editing) load()
    }

    override fun onDestroy() {
        BgTasks.watchers -= watcher
        super.onDestroy()
    }

    private fun load() {
        seen = active()
        val now = id
        Lumen.async({ Triple(TransDb.job(now), TransDb.jobRows(now), TransDb.ahead(now)) }, { err(it) }) { (x, l, before) ->
            if (isDestroyed || now != id) return@async
            if (x == null) return@async finish()
            job = x
            videos = l
            ahead = before
            if (!editing) { j = x.j; render() }
            if (errors) { errors = false; if (x.bad > 0) errorsSheet() }
        }
    }

    private fun keep() {
        for ((e, f) in fields) j = f(j, e.text.toString().trim())
        fields.clear()
    }

    private fun set(f: (TJob) -> TJob) {
        keep()
        j = f(j)
        render()
    }

    private fun render() {
        keep()
        status = null
        val c = Col(this)
        if (editing) edit(c) else show(c)
        page(if (editing) (if (id == 0L) t("Новое задание", "New job") else t("Настройки задания", "Settings of the job")) else j.name, c.root, keepScroll = true)
    }

    // ---------- the form ----------

    private fun Col.field(hint: String, value: String, multiline: Boolean = false, f: (TJob, String) -> TJob) { fields += edit(hint, value, multiline = multiline) to f }

    private fun edit(c: Col) = c.run {
        h2(t("Что собрать", "What to gather"))
        field(t("Кто или что: Джо Диспенза, медитация…", "Who or what: Joe Dispenza, meditation…"), j.query) { x, s -> x.copy(query = s) }
        spinner(t("На каком языке искать", "Language to search in"), listOf("" to t("Любой, кроме языка перевода", "Any but the one translated to")) + Dub.SOURCES.filter { it != Dub.AUTO }.map { it to Dub.langName(it) }, j.lang) { s -> set { it.copy(lang = s) } }
        spinner(t("Страна YouTube", "Country of YouTube"), Regions.places.map { (k, v) -> k to if (k.isEmpty()) (if (j.lang.isEmpty()) t("Как в приложении", "As in the app") else t("По языку", "By the language") + QueryLang.country(j.lang).let { if (it.isEmpty() || Regions.countryName(it) == it) "" else ": " + Regions.countryName(it) }) else v }, j.country) { s -> set { it.copy(country = s) } }
        if (j.lang.isNotEmpty()) muted(t("Пишите на любом языке: Lumen переведёт запрос и слова-условия и возьмёт только ролики на выбранном языке.", "Write in any language: Lumen translates the query and the words of the conditions and takes only videos in the chosen language."))
        if (Llm.geminiKey() != null || Provider.active() != null) check(t("ИИ составит несколько запросов", "AI makes several queries"), j.ai) { v -> j = j.copy(ai = v) }
        field(t("Каналы и плейлисты, если нужны: ссылка, @имя или название, по одному в строке", "Channels and playlists, if needed: a link, @name or name, one per line"), j.channels, true) { x, s -> x.copy(channels = s) }
        button(t("Отобрать из списка вручную", "Choose from the list by hand"), style = BtnStyle.TEXT) {
            keep()
            render()
            j.channels.lines().firstNotNullOfOrNull { TransLink.of(it) }?.let { startActivity(TransPickActivity.intent(this@TransJobActivity, it)) } ?: toast(t("Сначала вставьте ссылку на канал или плейлист", "Paste a link of a channel or a playlist first"))
        }
        val kinds = listOf(JobLogic.SHORTS to t("Шортсы", "Shorts"), JobLogic.VIDEO to t("Видео", "Videos"), JobLogic.ANY to t("Всё", "All"))
        add(segBar(ctx, kinds.map { it.second }, kinds.indexOfFirst { it.first == j.kind }.coerceAtLeast(0)) { i -> set { it.copy(kind = kinds[i].first) } }, 8)
        spinner(t("Сколько роликов", "How many videos"), near(listOf(10, 30, 50, 100, 200, JobLogic.MAX_COUNT), j.count).map { it to "$it" } + (0 to t("Другое число…", "Another number…")), j.count) { n ->
            if (n > 0) set { it.copy(count = n) } else number(t("Сколько роликов", "How many videos"), j.count.toLong(), JobLogic.MAX_COUNT.toLong()) { v -> set { it.copy(count = maxOf(1, v.toInt())) } }
        }
        spinner(t("Просмотров не меньше", "At least views"), (listOf(0L, 10_000L, 100_000L, 500_000L, 1_000_000L, 5_000_000L, 10_000_000L) + j.minViews).distinct().sorted().map { it to if (it == 0L) t("Любое число", "Any number") else Fmt.num(it) } +
            (-1L to t("Другое число…", "Another number…")), j.minViews) { n ->
            if (n >= 0) set { it.copy(minViews = n) } else number(t("Просмотров не меньше", "At least views"), j.minViews, Long.MAX_VALUE) { v -> set { it.copy(minViews = v) } }
        }
        amount(this, t("Комментариев не меньше", "At least comments"), TALK, j.minTalk, ::number) { n -> set { it.copy(minTalk = n) } }
        spinner(t("Когда вышли", "Published"), listOf("any" to if (j.sort == JobLogic.RISE) t("За месяц (для растущих)", "In a month (for growing ones)") else t("За всё время", "Any time"), "week" to t("За неделю", "In a week"), "month" to t("За месяц", "In a month"), "m3" to t("За 3 месяца", "In 3 months"),
            "m6" to t("За полгода", "In half a year"), "year" to t("За год", "In a year"), "custom" to t("Свои даты", "Own dates")), j.period) { p -> set { it.copy(period = p) } }
        if (j.period == "custom") row(
            btn(ctx, t("С: ", "From: ") + j.from.ifBlank { t("начала", "the start") }, style = BtnStyle.TONAL) { day(j.from) { s -> set { it.copy(from = s) } } },
            btn(ctx, t("По: ", "To: ") + j.to.ifBlank { t("сегодня", "today") }, style = BtnStyle.TONAL) { day(j.to) { s -> set { it.copy(to = s) } } }
        )
        spinner(t("Сначала брать", "Take first"), listOf("views" to t("Самые просматриваемые", "The most viewed"), JobLogic.TALK to t("Самые обсуждаемые", "The most discussed"), JobLogic.HOT to t("Больше комментариев на просмотры", "More comments for the views"), "date" to t("Самые новые", "The newest"), JobLogic.RISE to t("Растущие сейчас", "Growing now"), "match" to t("По порядку списка", "In the order of the list")), j.sort) { s -> set { it.copy(sort = s, minSpeed = if (s == JobLogic.RISE && it.minSpeed == 0L) 10_000 else it.minSpeed) } }
        if (j.sort == JobLogic.TALK) muted(t("Lumen возьмёт с запасом самые просматриваемые ролики и оставит те, где больше всего комментариев.", "Lumen takes the most viewed videos with a reserve and keeps those with the most comments."))
        if (j.sort == JobLogic.HOT) muted(t("Ролики, которые чаще других заставляют писать: комментарии считаются на 1000 просмотров, поэтому сюда попадают и небольшие.", "Videos that make people write more often: comments are counted for 1000 views, so smaller ones get here too."))
        if (j.sort == JobLogic.RISE) {
            muted(t("Lumen сравнит, сколько просмотров в день набирают свежие ролики и вышли ли они за пределы подписчиков канала. При повторных запусках он видит настоящий прирост с прошлого раза, поэтому поставьте повтор.",
                "Lumen compares how many views a day fresh videos gain and whether they went beyond the subscribers of the channel. Repeated runs see the real gain since the last time, so turn the repeat on."))
            spinner(t("Прирост в день не меньше", "Gain a day at least"), (listOf(0L, 10_000L, 50_000L, 100_000L, 300_000L, 1_000_000L) + j.minSpeed).distinct().sorted().map { it to if (it == 0L) t("Любой", "Any") else Fmt.num(it) }, j.minSpeed) { n -> set { it.copy(minSpeed = n) } }
        }
        section(t("Ограничения", "Limits"), JobLogic.limits(j).joinToString(" · ").ifEmpty { t("Длительность, просмотры, подписчики, язык, слова, общий объём", "Length, views, subscribers, language, words, total") }, more, { more = it; render() }) {
            lengths(this, j, ::number) { f -> set(f) }
            c.field(t("В названии или канале есть (через запятую)", "The title or channel has (by commas)"), j.must) { x, s -> x.copy(must = s) }
            c.field(t("Не брать со словами (через запятую)", "Skip those with the words (by commas)"), j.stop) { x, s -> x.copy(stop = s) }
            spinner(t("С одного канала не больше", "At most of one channel"), listOf(0, 1, 3, 5, 10).map { it to if (it == 0) t("Сколько угодно", "As many as there are") else "$it" }, j.perChannel) { n -> set { it.copy(perChannel = n) } }
            amount(this, t("Подписчиков у канала от", "Subscribers of the channel from"), SUBS, j.minSubs, ::number) { n -> set { it.copy(minSubs = n) } }
            amount(this, t("Подписчиков у канала до", "Subscribers of the channel up to"), SUBS, j.maxSubs, ::number) { n -> set { it.copy(maxSubs = n) } }
            spinner(t("Всего за один запуск не больше", "At most in one run together"), (listOf(0, 30, 60, 120, 180, 300, 600) + j.totalMin).distinct().sorted().map { it to if (it == 0) t("Сколько угодно", "No limit") else JobLogic.secs(it * 60) } +
                (-1 to t("Другое, в минутах…", "Another, in minutes…")), j.totalMin) { n -> if (n >= 0) set { it.copy(totalMin = n) } else number(t("Всего минут", "Minutes together"), j.totalMin.toLong(), 6_000) { v -> set { it.copy(totalMin = v.toInt()) } } }
            check(t("Без повторных загрузок одного ролика", "No repeated uploads of one video"), j.noCopies) { v -> j = j.copy(noCopies = v) }
            check(t("Пропускать уже озвученные раньше", "Skip those voiced over before"), j.skipKnown) { v -> j = j.copy(skipKnown = v) }
        }
        val o = j.opt
        section(t("Как переводить", "How to translate"), listOfNotNull(Dub.langName(o.target), if (o.voice == Dub.VOICE_LIVE) t("живой голос", "live voice") else t("обычный голос", "plain voice"), if (o.video) "${o.quality}p" else t("только звук", "sound only"),
            if (o.video && o.burn) t("с субтитрами", "with subtitles") else null).joinToString(" · "), how, { how = it; render() }) { form.build(this) }
        h2(t("Запуск", "Start"))
        check(t("Сразу переводить всё найденное", "Translate everything found at once"), j.auto) { v -> j = j.copy(auto = v) }
        muted(t("Без этого Lumen покажет список, и вы выберете сами.", "Without it Lumen shows the list and you choose."))
        spinner(t("Повторять", "Repeat"), listOf("" to t("Один раз", "Once"), "h6" to t("Каждые 6 часов, только новые", "Every 6 hours, new ones only"), "day" to t("Каждый день, только новые", "Every day, new ones only"), "week" to t("Каждую неделю, только новые", "Every week, new ones only")), j.repeat) { s -> set { it.copy(repeat = s) } }
        field(t("Название задания, если нужно", "Name of the job, if needed"), j.title) { x, s -> x.copy(title = s) }
        button(t("Запустить", "Start"), primary = true) { save(true) }
        if (id != 0L) button(t("Сохранить без запуска", "Save without starting"), style = BtnStyle.TEXT) { save(false) }
    }

    private fun near(l: List<Int>, v: Int) = (l + v).distinct().sorted()

    private fun number(title: String, now: Long, max: Long, f: (Long) -> Unit) = prompt(title, t("Только число", "A number only"), now.toString()) { s ->
        val n = s.filter { it.isDigit() }.toLongOrNull()
        if (n == null) { toast(t("Это не число", "This is not a number")); render() } else f(n.coerceIn(0, max))
    }

    private fun day(now: String, f: (String) -> Unit) {
        val c = java.util.Calendar.getInstance().apply { Fmt.parseIsoDay(now).takeIf { it > 0 }?.let { timeInMillis = it } }
        DatePickerDialog(this, { _, y, m, d -> f(String.format(java.util.Locale.US, "%04d-%02d-%02d", y, m + 1, d)) }, c[java.util.Calendar.YEAR], c[java.util.Calendar.MONTH], c[java.util.Calendar.DAY_OF_MONTH]).show()
    }

    private fun save(start: Boolean) {
        keep()
        render()
        if (j.query.isBlank() && j.channels.isBlank()) return toast(t("Напишите, что искать, или укажите канал или плейлист", "Write what to look for or give a channel or a playlist"))
        if (j.period == "custom" && j.from.isNotBlank() && j.to.isNotBlank() && j.from > j.to) return toast(t("Дата «С» позже даты «По»", "The first date is after the last one"))
        if (j.maxSec in 1 until j.minSec) return toast(t("Длина «от» больше длины «до»", "The shortest length is over the longest"))
        if (j.lang.isNotEmpty() && j.lang == j.opt.target) return toast(t("Язык поиска совпадает с языком перевода", "The language to search in is the one to translate to"))
        if (j.maxViews in 1 until j.minViews) return toast(t("Просмотров «не больше» меньше, чем «не меньше»", "The most views are fewer than the least"))
        if (j.maxSubs in 1 until j.minSubs) return toast(t("Подписчиков «от» больше, чем «до»", "The least subscribers are over the most"))
        if (start) TransActivity.askNotifications(this)
        val was = id
        val x = j
        Lumen.async({ TransDb.saveJob(was, x) }, { err(it) }) { n ->
            id = n
            editing = false
            if (start) TransJobs.find(applicationContext, n) else TransJobs.wake(applicationContext)
            if (!isDestroyed) load()
        }
    }

    // ---------- the job ----------

    private fun show(c: Col) = c.run {
        val x = job ?: return@run
        val task = TransJobs.finding(id)
        if (task != null) {
            status = working(task.message.ifBlank { t("Ищу видео…", "Looking for videos…") }).first
        } else {
            p(about(x))
            if (x.waiting + x.running > 0) BgTasks.left?.let { muted(t("Вся очередь: ", "The whole queue: ") + it.first.replaceFirstChar { c -> c.lowercase() }) }
            if (x.waiting > 0 && x.running == 0 && ahead > 0) muted(t("Ждёт очереди: сначала переведутся другие ролики, их $ahead. Чтобы не ждать, остановите прежнее задание.",
                "Waiting: $ahead other videos go first. To skip them, stop the earlier job."))
            if (x.total > 0 && x.message.isNotBlank()) muted(x.message)
            JobLogic.nextAt(x.j, x.last).takeIf { it > 0 }?.let { muted(t("Следующий запуск: около ", "Next start: about ") + Fmt.dateTime(maxOf(it, System.currentTimeMillis()))) }
            if (x.j.query.isNotBlank() && x.j.queries.isNotEmpty()) muted(t("Искал: ", "Searched for: ") + x.j.queries.joinToString("; "))
            JobLogic.limits(x.j).takeIf { it.isNotEmpty() }?.let { muted(t("Ограничения: ", "Limits: ") + it.joinToString(" · ")) }
        }
        val busy = task != null || x.waiting + x.running > 0
        if (busy) button(t("■ Остановить", "■ Stop"), style = BtnStyle.TONAL) { TransJobs.stop(id) { if (!isDestroyed) load() } }
        val free = videos.filter { it.work == 0L }
        val chosen = free.filter { it.v.vid !in off }
        if (free.isNotEmpty()) button(t("Перевести выбранные: ${chosen.size}", "Translate the chosen: ${chosen.size}"), primary = true) {
            if (chosen.isEmpty()) toast(t("Отметьте хотя бы одно видео", "Tick at least one video")) else {
                TransActivity.askNotifications(this@TransJobActivity)
                val now = id
                val (yes, no) = free.partition { it.v.vid !in off }.let { (a, b) -> a.map { it.v.vid } to b.map { it.v.vid } }
                Lumen.async({ TransDb.startJobVideos(now, yes, no) }, { err(it) }) { off.clear(); DubJob.pump(applicationContext); TransJobs.wake(applicationContext); load() }
            }
        }
        if (task == null) row(
            btn(ctx, if (x.last > 0) t("Найти ещё", "Find more") else t("Запустить", "Start"), primary = x.last == 0L) {
                TransActivity.askNotifications(this@TransJobActivity)
                TransJobs.find(applicationContext, id)
                load()
            },
            btn(ctx, t("Настройки", "Settings"), style = BtnStyle.TONAL) { editing = true; render() }
        )
        fun again(name: String, state: Int) = button(name, style = BtnStyle.TONAL) {
            val now = id
            Lumen.async({ TransDb.retryJob(now, state) }, { err(it) }) { DubJob.pump(applicationContext); TransJobs.wake(applicationContext); load() }
        }
        if (x.stopped > 0) again(t("Продолжить остановленные: ${x.stopped}", "Go on with the stopped: ${x.stopped}"), TransDb.W_STOPPED)
        if (x.bad > 0) item("error", t("Ошибки и отчёт: ${x.bad}", "Errors and report: ${x.bad}"), t("Почему не вышло и текст, который можно отправить", "What went wrong and a text to send")) { errorsSheet() }
        if (x.bad > 0) again(t("Повторить с ошибкой: ${x.bad}", "Retry the failed: ${x.bad}"), TransDb.W_ERROR)
        if (free.isNotEmpty()) muted(t("Нажмите на видео, чтобы убрать или вернуть его.", "Tap a video to take it off or put it back."))
        // the failed ones are not looked for in the middle of the list
        for (r in videos.sortedBy { if (it.state == TransDb.W_ERROR) 0 else 1 }.take(300)) line(this, r)
        button(t("Удалить задание", "Delete the job"), style = BtnStyle.TEXT) {
            confirm(t("Удалить задание?", "Delete the job?"), t("Готовые ролики останутся в галерее, незаконченные переводы остановятся.", "Finished videos stay in the gallery, unfinished translations stop."), t("Удалить", "Delete"), danger = true) {
                val now = id
                TransJobs.stop(now) { Lumen.async({ TransDb.deleteJob(now) }, { err(it) }) { TransJobs.wake(applicationContext); finish() } }
            }
        }
    }

    private fun errorsSheet() {
        val now = id
        val bad = videos.filter { it.state == TransDb.W_ERROR }
        bottomSheet(t("Ошибки: ${bad.size}", "Errors: ${bad.size}")) { dismiss ->
            fun report(f: (String) -> Unit) = Lumen.async({ TransReport.job(applicationContext, now) }, { err(it) }) { if (!isDestroyed) f(it) }
            row(
                btn(ctx, t("Копировать отчёт", "Copy the report"), primary = true) { report { TransUi.copy(this@TransJobActivity, it) } },
                btn(ctx, t("Отправить", "Share"), style = BtnStyle.TONAL) { report { shareText("Lumen", it) } }
            )
            muted(t("В отчёте: версия Lumen, модель телефона, настройки задания, ссылки на эти видео и последние шаги каждого. Ключей и паролей в нём нет.",
                "The report has the version of Lumen, the model of the phone, the settings of the job, links of these videos and the last steps of each. No keys or passwords."))
            button(t("Повторить эти видео", "Retry these videos"), style = BtnStyle.TONAL) {
                dismiss()
                Lumen.async({ TransDb.retryJob(now, TransDb.W_ERROR) }, { err(it) }) { DubJob.pump(applicationContext); TransJobs.wake(applicationContext); load() }
            }
            for (r in bad) item("error", r.v.title.ifBlank { r.v.vid }, r.message, trail = Trail.Action("open_in_new", t("Открыть оригинал", "Open the original")) { PlayerActivity.open(this@TransJobActivity, "https://www.youtube.com/watch?v=${r.v.vid}") })
        }
    }

    private fun line(c: Col, r: TransDb.JobRow) {
        val v = r.v
        val pick = r.work == 0L
        val on = v.vid !in off
        val state = when {
            pick -> if (on) t("✓ переводить", "✓ translate") else t("не переводить", "do not translate")
            r.state == TransDb.W_DONE -> t("✓ готово", "✓ done")
            r.state == TransDb.W_WAIT -> t("в очереди", "in the queue")
            r.state == TransDb.W_RUN -> t("переводится", "being translated")
            r.state == TransDb.W_STOPPED -> t("остановлено", "stopped")
            r.state == TransDb.W_ERROR -> t("Ошибка: ", "Error: ") + r.message
            else -> t("удалено из истории", "deleted from the history")
        }
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = roundBg(Palette.ACCENT_SOFT, 10f, context)
            clipToOutline = true
            layoutParams = android.widget.LinearLayout.LayoutParams(dp(84), dp(50)).apply { marginEnd = dp(12) }
            if (pick && !on) alpha = 0.35f
        }
        Thumbs.load(img, TransUi.thumb(v.vid))
        val sub = listOfNotNull(v.channel.ifBlank { null }, if (v.views >= 0) "👁 " + Fmt.num(v.views) else null, if (v.comments >= 0) "💬 " + Fmt.num(v.comments) else null, if (v.speed > 0) "📈 +" + Fmt.num(v.speed) + t(" в день", " a day") else null, if (v.sec > 0) StudioCuts.stamp(v.sec * 1000) else null, if (v.upMs > 0) Fmt.date(v.upMs) else null).joinToString(" · ")
        c.item(null, v.title.ifBlank { v.vid }, "$sub\n$state", trail = Trail.Action("open_in_new", t("Открыть оригинал", "Open the original")) { PlayerActivity.open(this, "https://www.youtube.com/watch?v=${v.vid}") }, lead = img) {
            when {
                pick -> { if (on) off += v.vid else off -= v.vid; render() }
                r.state == TransDb.W_DONE -> startActivity(TransActivity.intent(this, TransActivity.GALLERY).putExtra("work", r.work))
                r.state == TransDb.W_ERROR -> errorsSheet()
            }
        }
    }
}
