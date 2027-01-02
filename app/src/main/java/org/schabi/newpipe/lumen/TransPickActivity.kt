/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** What can be translated by a link of a channel or a playlist. */
object TransLink {
    /** The channel or the playlist in [text], null — something else. */
    fun of(text: String): String? {
        val s = text.trim()
        if (Regex("""@[\p{L}\p{N}._-]{3,}""").matches(s)) return "https://www.youtube.com/$s"
        PlaylistText.playlistOf(s)?.let { return it }
        return YtLink.classify(s).takeIf { it.type == "channel" }?.url
    }

    fun actions(ctx: Context, url: String): List<Pair<String, () -> Unit>> {
        fun job(j: TJob) = ctx.startActivity(TransJobActivity.intent(ctx, j.copy(channels = url, opt = DubJob.opt.copy(video = true, burn = true))))
        val pick = { ctx.startActivity(TransPickActivity.intent(ctx, url)) }
        return if (ListFeed.isPlaylist(url)) listOf(
            t("🗣 Отобрать ролики плейлиста и перевести", "🗣 Choose videos of the playlist and translate") to pick,
            t("🗣 Перевести весь плейлист…", "🗣 Translate the whole playlist…") to { job(TJob(kind = JobLogic.ANY, count = JobLogic.MAX_COUNT, sort = "match")) }
        ) else listOf(
            t("🗣 Отобрать ролики канала и перевести", "🗣 Choose videos of the channel and translate") to pick,
            t("🗣 Перевести 100 популярных шортсов канала…", "🗣 Translate 100 popular Shorts of the channel…") to { job(TJob(count = 100)) },
            t("🗣 Перевести ролики канала по условиям…", "🗣 Translate videos of the channel by conditions…") to { job(TJob(kind = JobLogic.ANY)) }
        )
    }

    fun sheet(a: LumenBase, url: String, onDismiss: () -> Unit = {}) = a.bottomSheet(if (ListFeed.isPlaylist(url)) t("Перевести плейлист", "Translate a playlist") else t("Перевести канал", "Translate a channel"), onDismiss) { dismiss ->
        for ((s, f) in actions(a, url)) item(null, s.substringAfter(' ')) { f(); dismiss() }
    }
}

/** The videos of a channel or a playlist: the person ticks some, and they become a job. */
class TransPickActivity : LumenBase() {
    companion object {
        /** Read at once when the screen opens, and by "more". */
        private const val FIRST = 100
        private const val MORE = 200
        private const val MOST = 5_000
        private const val COUNTED = 300

        fun intent(ctx: Context, url: String): Intent = Intent(ctx, TransPickActivity::class.java).putExtra("url", url)
    }

    private var url = ""
    private var feed = ListFeed("", true, true)
    private var shorts = true
    private var top = true
    private var find = ""
    /** Limits of what is shown and ticked. */
    private var lim = TJob(kind = JobLogic.ANY)
    private val items = LinkedHashMap<String, Video>()
    /** Kept while the person looks at another list of the same channel, in the order of choosing. */
    private val picked = LinkedHashMap<String, Video>()
    private val numbers = HashMap<String, Long>()
    private val vids = ArrayList<String>()
    /** Comments of the videos, read when they are needed. */
    private val talk = HashMap<String, Long>()
    /** 0 — the order of the list, 1 — by comments, 2 — by comments for the views. */
    private var hot = 0
    private var counting = ""
    private var known = emptySet<String>()
    private var busy = false
    /** Lists asked for before the present one are not shown. */
    private var turn = 0
    private var failed = ""
    private var list: RowList? = null
    private var info: TextView? = null
    private var bottom: LinearLayout? = null
    private val search = Runnable { fill(); inEnglish() }
    /** What is being looked for, in English: taken when the titles have nothing of the typed. */
    private var english = ""
    private var opt = DubJob.opt.copy(video = true, burn = true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        url = intent.getStringExtra("url").orEmpty()
        if (url.isEmpty()) return finish()
        restart()
    }

    override fun onDestroy() {
        turn++
        super.onDestroy()
    }

    private fun restart() {
        turn++
        busy = false
        failed = ""
        counting = ""
        items.clear()
        feed = ListFeed(url, shorts, top)
        render()
        load(FIRST)
    }

    private fun words() = TopicLogic.words(english.ifEmpty { find }.replace(' ', ','))
    private fun fits(v: Video, words: List<String>, j: TJob) = v.title.lowercase().let { s -> words.all { it in s } } &&
        JobLogic.why(j, JobVideo(v.id, v.title, v.channel, v.views, v.duration, v.uploadMs, v.isShort, comments = talk[v.id] ?: -1), "", System.currentTimeMillis()).isEmpty()
    private fun inEnglish() {
        val s = find.trim()
        english = ""
        if (s.length < 3 || s.all { it.code < 128 } || shown().isNotEmpty()) return
        Lumen.async({ QueryLang.to(s, "en") }, { }) { if (!isDestroyed && find.trim() == s && !it.equals(s, true)) { english = it; fill() } }
    }

    private fun shown(): List<Video> = words().let { w -> items.values.filter { fits(it, w, lim) } }.let { l -> if (hot == 0) l else l.sortedByDescending { v -> (talk[v.id] ?: -1).let { if (hot == 1) it.toDouble() else TalkCount.rate(it, v.views) } } }
    private fun number(vid: String) = numbers.getOrPut(vid) { vids += vid; vids.size.toLong() }

    private fun render() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = Col(this, 16).apply { root.setPadding(dp(16), 0, dp(16), dp(4)) }
        if (!feed.playlist) {
            head.add(segBar(this, listOf(t("Шортсы", "Shorts"), t("Видео", "Videos")), if (shorts) 0 else 1) { shorts = it == 0; restart() }, 4)
            head.add(segBar(this, listOf(t("Популярные", "Popular"), t("Новые", "New")), if (top) 0 else 1) { top = it == 0; restart() }, 6)
        }
        val e = head.edit(t("Найти в названиях", "Find in the titles"), find)
        e.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) {
                find = s.toString()
                e.removeCallbacks(search)
                e.postDelayed(search, 150)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) = Unit
        })
        head.chips(listOf(
            chip(this, t("✓ Первые…", "✓ The first…")) { firstSheet() },
            chip(this, t("✓ Все показанные", "✓ All shown")) { shown().forEach { picked[it.id] = it }; fill() },
            chip(this, when (hot) { 1 -> t("💬 Обсуждаемые", "💬 Discussed"); 2 -> t("💬 На просмотры", "💬 For views"); else -> t("💬 Обсуждаемые", "💬 Discussed") }, hot > 0) { talkSheet() },
            limited().let { l -> chip(this, t("Ограничения", "Limits") + (if (l.isEmpty()) "" else ": " + l.joinToString(" · ")).take(70), l.isNotEmpty()) { limitsSheet() } }
        ))
        info = head.add(text(this, "", 13f, color = Palette.MUTED), 6)
        val l = RowList(this, { n, on -> tick(n, on) }) { n -> PlayerActivity.open(this, "https://www.youtube.com/watch?v=" + vids[n.toInt() - 1]) }
        list = l
        val foot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(8)) }
        bottom = foot
        box.addView(head.root, LinearLayout.LayoutParams(-1, -2))
        box.addView(l.view, LinearLayout.LayoutParams(-1, 0, 1f))
        box.addView(foot, LinearLayout.LayoutParams(-1, -2))
        page(feed.title.ifBlank { t("Что перевести", "What to translate") }, box, scroll = false)
        fill()
    }

    private fun tick(n: Long, on: Boolean) {
        val vid = vids[n.toInt() - 1]
        if (on) items[vid]?.let { picked[vid] = it } else picked -= vid
        foot()
    }

    private fun fill() {
        if (isDestroyed) return
        list?.show(shown().map { v ->
            val sub = listOfNotNull(if (v.views >= 0) "👁 " + Fmt.num(v.views) else null, talk[v.id]?.let { "💬 " + Fmt.num(it) }, if (v.duration > 0) StudioCuts.stamp(v.duration * 1000) else null, if (v.uploadMs > 0) Fmt.date(v.uploadMs) else null,
                if (v.id in known) t("✓ уже озвучено", "✓ already voiced over") else null).joinToString(" · ")
            RowItem(number(v.id), v.title.ifBlank { v.id }, sub, TransUi.thumb(v.id), v.id in picked)
        })
        foot()
    }

    private fun foot() {
        val n = shown().size
        info?.text = when {
            counting.isNotEmpty() -> counting
            busy -> t("Загружаю список: ${items.size}…", "Loading the list: ${items.size}…")
            failed.isNotEmpty() -> failed
            items.isEmpty() -> t("Здесь ничего нет", "Nothing here")
            else -> t("Показано: $n", "Shown: $n") + (if (feed.ended) "" else t(", это не всё", ", there are more")) + t(". Нажмите на ролик, чтобы посмотреть его.", ". Tap a video to watch it.")
        }
        val b = bottom ?: return
        b.removeAllViews()
        if (!busy && !feed.ended) b.addView(btn(this, t("Загрузить ещё", "Load more"), style = BtnStyle.TEXT) { load(items.size + MORE) }, LinearLayout.LayoutParams(-1, -2))
        if (picked.isEmpty()) return
        b.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(context, t("Выбрано: ${picked.size}", "Chosen: ${picked.size}") + picked.values.sumOf { maxOf(0, it.duration) }.let { if (it > 0) " · " + StudioCuts.stamp(it * 1000) else "" }, 14f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(btn(context, t("Снять выбор", "Clear"), style = BtnStyle.TEXT) { picked.clear(); fill() })
        })
        b.addView(btn(this, t("Перевести выбранные", "Translate the chosen"), style = BtnStyle.FILLED) { translate() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    /** Reads on until there are [want] videos, or [first] of those shown that are not translated yet; then ticks these. */
    private fun load(want: Int, first: Int = 0) {
        if (busy) return
        busy = true
        failed = ""
        foot()
        val mine = turn
        val f = feed
        val target = opt.target
        val (w, j) = words() to lim
        val have = items.values.toList()
        Lumen.async({
            val done = TransDb.knownVids(target)
            val got = ArrayList(have)
            var bad = ""
            fun enough() = if (first > 0) got.count { fits(it, w, j) && it.id !in done } >= first else got.size >= want
            try {
                while (!enough() && !f.ended && got.size < MOST && mine == turn) {
                    val l = NetWait.run({ mine != turn }, {}) { f.next() }
                    got += l
                    val n = got.size
                    Lumen.ui { if (!isDestroyed && mine == turn) info?.text = t("Загружаю список: $n…", "Loading the list: $n…") }
                    // further on there are only less popular ones
                    if (f.popular && l.isNotEmpty() && l.all { it.views in 0 until j.minViews }) break
                }
            } catch (e: Exception) {
                bad = NetWait.message(e)
            }
            Triple(done, got, bad)
        }, { e -> if (!isDestroyed && mine == turn) { busy = false; failed = e.message.orEmpty(); fill() } }) { (done, got, bad) ->
            if (isDestroyed || mine != turn) return@async
            busy = false
            failed = bad
            known = done
            got.forEach { items[it.id] = it }
            if (first > 0) {
                val l = got.filter { fits(it, w, j) && it.id !in done }.take(first)
                l.forEach { picked[it.id] = it }
                toast(t("Отмечено: ${l.size}", "Ticked: ${l.size}"))
            }
            count()
            if (f.title.isNotBlank()) title(f.title)
            fill()
        }
    }

    private var named = ""
    private fun title(s: String) {
        if (named == s) return
        named = s
        render()
    }

    /** Asks for the comments of what is shown, when they are needed and not known yet. */
    private fun count() {
        if (counting.isNotEmpty() || busy || hot == 0 && lim.minTalk == 0L) return
        val l = shown().map { it.id }.filter { it !in talk }.take(COUNTED)
        if (l.isEmpty()) return
        val mine = turn
        fun say(n: Int) { counting = t("Считаю комментарии: $n из ${l.size}…", "Counting the comments: $n of ${l.size}…"); foot() }
        say(0)
        Lumen.async({
            val got = HashMap<String, Long>()
            for ((i, part) in l.chunked(16).withIndex()) {
                if (mine != turn) break
                part.zip(Par.map(part, Par.readers) { _, v -> TalkCount.get(v) }).forEach { (v, n) -> if (n != null) got[v] = n }
                // YouTube does not answer at all: no use in asking for the others
                if (got.isEmpty()) break
                Lumen.ui { if (!isDestroyed && mine == turn) say((i + 1) * 16) }
            }
            got
        }, { e -> if (!isDestroyed && mine == turn) { counting = ""; failed = NetWait.message(e); fill() } }) { got ->
            talk += got
            if (isDestroyed || mine != turn) return@async
            counting = ""
            if (got.isEmpty()) failed = t("Не удалось узнать число комментариев. Попробуйте позже.", "Cannot get the number of comments. Try later.")
            fill()
        }
    }

    private fun talkSheet() = bottomSheet(t("Порядок списка", "Order of the list")) { dismiss ->
        muted(t("Lumen посчитает комментарии у показанных роликов, до $COUNTED за раз. Чтобы сравнить больше, нажмите «Загрузить ещё».", "Lumen counts the comments of the videos shown, up to $COUNTED at a time. To compare more, tap \"Load more\"."))
        for ((n, s) in listOf(0 to t("Как на YouTube", "As on YouTube"), 1 to t("Самые обсуждаемые", "The most discussed"), 2 to t("Больше комментариев на просмотры", "More comments for the views"))) item(null, s) { dismiss(); hot = n; render(); count() }
    }

    /** In the order by comments only those already counted can be the first. */
    private fun tickFirst(n: Int) {
        if (hot == 0) return load(0, n)
        if (busy || counting.isNotEmpty()) return toast(t("Подождите, список ещё загружается", "Wait, the list is still loading"))
        val l = shown().filter { it.id !in known && it.id in talk }.take(n)
        l.forEach { picked[it.id] = it }
        toast(t("Отмечено: ${l.size}", "Ticked: ${l.size}"))
        fill()
    }

    private fun firstSheet() = bottomSheet(t("Отметить первые", "Tick the first")) { dismiss ->
        muted(t("По порядку списка, без уже переведённых. Недостающие Lumen догрузит сам.", "In the order of the list, without those already translated. Lumen loads the missing ones itself."))
        for (n in listOf(10, 30, 50, 100, 200)) item(null, "$n") { dismiss(); tickFirst(n) }
        item(null, t("Другое число…", "Another number…")) {
            dismiss()
            prompt(t("Сколько отметить", "How many to tick"), t("Только число", "A number only"), "") { s ->
                val n = s.filter { it.isDigit() }.toIntOrNull() ?: 0
                if (n > 0) tickFirst(minOf(n, MOST)) else toast(t("Это не число", "This is not a number"))
            }
        }
    }

    private fun limited() = listOfNotNull(if (lim.minViews > 0) t("просмотров от ", "views from ") + Fmt.num(lim.minViews) else null) + JobLogic.limits(lim)

    private fun ask(title: String, now: Long, max: Long, f: (Long) -> Unit) = prompt(title, t("Только число", "A number only"), now.toString()) { s ->
        s.filter { it.isDigit() }.toLongOrNull()?.let { f(it.coerceIn(0, max)) } ?: toast(t("Это не число", "This is not a number"))
    }

    private fun limitsSheet() {
        var stop: android.widget.EditText? = null
        fun words() { stop?.let { lim = lim.copy(stop = it.text.toString().trim()) } }
        bottomSheet(t("Ограничения", "Limits"), { words(); if (!isDestroyed) { render(); count() } }) { dismiss ->
            val box = Col(ctx, 0)
            fun build() {
                words()
                box.root.removeAllViews()
                TransJobActivity.amount(box, t("Просмотров не меньше", "At least views"), listOf(0L, 10_000L, 100_000L, 1_000_000L, 10_000_000L), lim.minViews, ::ask) { n -> lim = lim.copy(minViews = n); build() }
                TransJobActivity.amount(box, t("Комментариев не меньше", "At least comments"), TransJobActivity.TALK, lim.minTalk, ::ask) { n -> lim = lim.copy(minTalk = n); build() }
                TransJobActivity.lengths(box, lim, ::ask) { f -> lim = f(lim); build() }
                stop = box.edit(t("Не брать со словами (через запятую)", "Skip those with the words (by commas)"), lim.stop)
            }
            build()
            add(box.root, 0)
            button(t("Готово", "Done"), primary = true) { dismiss() }
        }
    }

    private fun translate() {
        val l = picked.values.toList()
        val name = feed.title.ifBlank { named }
        TransActivity.askNotifications(this)
        bottomSheet(t("Перевести выбранные: ${l.size}", "Translate the chosen: ${l.size}")) { dismiss ->
            p(l.take(5).joinToString("\n") { "• " + it.title } + if (l.size > 5) "\n…" else "", 14f)
            val box = Col(ctx, 0)
            lateinit var form: DubForm
            form = DubForm(this@TransPickActivity, { opt }, { opt = it }) { box.root.removeAllViews(); form.build(box) }
            form.build(box)
            add(box.root, 0)
            button(t("Поставить в очередь", "Add to the queue"), primary = true) {
                dismiss()
                val kind = if (l.all { it.isShort }) JobLogic.SHORTS else if (l.none { it.isShort } && !feed.playlist) JobLogic.VIDEO else JobLogic.ANY
                val j = TJob(title = name.take(80), channels = url, kind = kind, sort = when { hot == 1 -> JobLogic.TALK; hot == 2 -> JobLogic.HOT; feed.playlist -> "match"; else -> "views" }, opt = opt,
                    minViews = lim.minViews, minTalk = lim.minTalk, maxViews = lim.maxViews, minSec = lim.minSec, maxSec = lim.maxSec, stop = lim.stop)
                Lumen.async({
                    val id = TransDb.saveJob(0, j)
                    TransDb.addJobVideos(id, l.map { JobVideo(it.id, it.title, it.channel, it.views, it.duration, it.uploadMs, it.isShort, comments = talk[it.id] ?: -1) }, j)
                    TransDb.jobState(id, false, t("Отобрано вручную: ${l.size}", "Chosen by hand: ${l.size}"), 0, System.currentTimeMillis())
                    TransDb.log(t("Задание: ", "Job: ") + j.name + t(" · отобрано вручную: ${l.size}", " · chosen by hand: ${l.size}"))
                    id
                }, { err(it) }) { id ->
                    DubJob.pump(applicationContext)
                    TransJobs.wake(applicationContext)
                    if (isDestroyed) return@async
                    startActivity(TransJobActivity.intent(this@TransPickActivity, id))
                    finish()
                }
            }
        }
    }
}
