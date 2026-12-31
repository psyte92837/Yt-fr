/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.schabi.newpipe.extractor.ServiceList
import java.util.concurrent.atomic.AtomicBoolean

private fun Context.copyLines(text: String, count: Int) {
    runCatching { getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Lumen", text)) }
    toast(t("Скопировано ссылок: $count", "Links copied: $count"))
}

/** "🎵 Shorts chart": top songs on Shorts by country, for a day or a week; a tap on a song opens the Shorts with it. */
class ShortsChartActivity : LumenBase() {
    companion object {
        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, ShortsChartActivity::class.java))
    }

    private var charts: List<ShortsChart.Chart> = emptyList()
    private var place = ShortsChart.GLOBAL
    private var weekly = false
    private var shown: ShortsCharts.Saved? = null
    private var busy = false
    private var error = ""
    /** Number of the latest request: an answer for a chart the user has left is not shown. */
    private var turn = 0
    private lateinit var mini: SongPlayer

    override fun onStop() {
        mini.pause()
        super.onStop()
    }

    override fun onDestroy() {
        mini.close()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mini = SongPlayer(this)
        charts = ShortsCharts.list()
        weekly = Lumen.prefs.getBoolean("charts_weekly", false)
        val was = Lumen.prefs.getString("charts_place", "").orEmpty()
        place = charts.firstOrNull { it.place == was }?.place
            ?: ShortsChart.home(charts, runCatching { ServiceList.YouTube.contentCountry.countryCode }.getOrDefault(""))
        show()
        if (ShortsCharts.listIsOld()) updateList(quiet = true)
    }

    private fun label(p: String) = ShortsChart.label(p, t("ru", "en"), t("🌍 Весь мир", "🌍 Whole world"))
    private fun head() = t("Топ треков в Shorts", "Top songs on Shorts") + " · " + label(place) + " · " + (if (weekly) t("за неделю", "weekly") else t("за день", "daily"))

    /** The saved copy at once, a fresh one from YouTube when it is old or [force]. */
    private fun show(force: Boolean = false) {
        val my = ++turn
        shown = ShortsCharts.saved(place, weekly)
        error = ""
        busy = force || shown.let { it == null || System.currentTimeMillis() - it.at > ShortsCharts.FRESH_MS }
        render()
        if (!busy) return
        val p = place
        val w = weekly
        Lumen.async({ ShortsCharts.load(p, w) }, {
            if (my == turn) {
                busy = false
                L.e("charts", "${javaClass.simpleName}: ${it.message}", it)
                error = ShortsCharts.message(it)
                render()
            }
        }) {
            if (my == turn) {
                busy = false
                shown = it
                render()
            }
        }
    }

    private fun updateList(quiet: Boolean) {
        Lumen.async({ ShortsCharts.refreshList() }, { if (!quiet) err(it) }) {
            charts = it
            render()
            if (!quiet) toast(t("Чартов: ${it.size}", "Charts: ${it.size}"))
        }
    }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val c = Col(this)
        c.add(segBar(this, listOf(t("За день", "Daily"), t("За неделю", "Weekly")), if (weekly) 1 else 0) {
            weekly = it == 1
            Lumen.prefs.edit().putBoolean("charts_weekly", weekly).apply()
            show()
        }, 0)
        c.spinner(t("Страна", "Country"), ShortsChart.places(charts) { label(it) }.map { it to label(it) }, place) {
            place = it
            Lumen.prefs.edit().putString("charts_place", it).apply()
            show()
        }
        val s = shown
        if (busy) c.working(t("Загружаю чарт…", "Loading the chart…"))
        if (error.isNotEmpty()) c.card {
            p(error, color = Palette.BAD)
            if (s != null) muted(t("Ниже — последний загруженный чарт.", "Below is the last loaded chart."))
            button(t("↻ Повторить", "↻ Retry"), style = BtnStyle.TONAL) { show(force = true) }
        }
        if (s != null) {
            c.muted(t("Загружен ", "Loaded ") + Fmt.dateTime(s.at) + t(" · ▶ — послушать, нажмите на трек — шортсы с ним", " · tap a song to find Shorts with it"))
            s.tracks.forEachIndexed { i, x ->
                c.add(videoListRow(this, ThumbUrl.mini(x.id, ""), "${i + 1}. ${x.title}", x.artist, if (x.durSec > 0) Fmt.duration(x.durSec) else "", url = x.url) {
                    ShortsSoundActivity.open(this, x)
                }.playable(x.title) { mini.open(x.url, x.title, picture = false) }, 8)
            }
        }
        page(t("🎵 Чарт Shorts", "🎵 Shorts chart"), c.root, actions = listOf("⋮" to { menu() }), footer = mini.view, keepScroll = true)
    }

    private fun menu() = bottomSheet(head()) { dismiss ->
        val s = shown
        val url = ShortsChart.find(charts, place, weekly)?.url
        fun item(label: String, act: () -> Unit) = button(label, style = BtnStyle.TEXT) { dismiss(); act() }
        item(t("↻ Обновить чарт", "↻ Refresh the chart")) { show(force = true) }
        if (s != null) {
            item(t("⧉ Копировать треки со ссылками", "⧉ Copy the songs with links")) { copyLines(ShortsChart.text(head(), s.tracks), s.tracks.size) }
            item(t("↗ Поделиться чартом", "↗ Share the chart")) { shareText(head(), ShortsChart.text(head(), s.tracks)) }
        }
        if (url != null) item(t("▶ Открыть плейлист на YouTube", "▶ Open the playlist on YouTube")) { openUrl(url) }
        item(t("🌍 Обновить список стран", "🌍 Update the list of countries")) { updateList(quiet = false) }
    }
}

/** Shorts that use the sound of one song. */
class ShortsSoundActivity : LumenBase() {
    companion object {
        fun open(ctx: Context, x: ShortsChart.Track) = ctx.startActivity(Intent(ctx, ShortsSoundActivity::class.java)
            .putExtra("id", x.id).putExtra("title", x.title).putExtra("artist", x.artist))
    }

    private lateinit var track: ShortsChart.Track
    private var sound: ShortsCharts.Sound? = null
    /** Shorts found by the song's name, when its sound page is empty. */
    private var named: List<ShortsCards.Card>? = null
    private var busy = ""
    private var error = ""
    private lateinit var mini: SongPlayer

    override fun onStop() {
        mini.pause()
        super.onStop()
    }

    override fun onDestroy() {
        mini.close()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        track = ShortsChart.Track(intent.getStringExtra("id").orEmpty(), intent.getStringExtra("title").orEmpty(), intent.getStringExtra("artist").orEmpty(), -1)
        mini = SongPlayer(this)
        if (track.id.length != 11) return finish()
        // ready to be listened to at once
        mini.open(track.url, "🎵 " + track.title, picture = false, start = false)
        load()
    }

    private fun <T> work(label: String, f: () -> T, onDone: (T) -> Unit) {
        if (busy.isNotEmpty()) return
        busy = label
        error = ""
        render()
        Lumen.async(f, {
            busy = ""
            L.e("charts", "Shorts of ${track.id}: ${it.message}", it)
            error = ShortsCharts.message(it)
            render()
        }) {
            busy = ""
            onDone(it)
            render()
        }
    }

    private fun load() = work(t("Ищу шортсы с этим треком…", "Looking for Shorts with this song…"), { ShortsCharts.sound(track.id) }) { sound = it }

    private fun more(s: ShortsCharts.Sound) = work(t("Загружаю ещё…", "Loading more…"), { ShortsCharts.more(s) }) { sound = it }

    private fun byName() = work(t("Ищу по названию…", "Searching by name…"), {
        ShortsSearch.search(listOf(ShortsChart.searchName(track)), SearchFilters(limit = 40), AtomicBoolean(false), { true }) { _, _ -> }
            .map { ShortsCards.Card(it.id, it.title, it.views) }
    }) { named = it }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val s = sound
        val list = s?.cards.orEmpty().ifEmpty { named.orEmpty() }
        val c = Col(this)
        c.card {
            add(text(ctx, track.title, Type.TITLE_M, bold = true), 0)
            if (track.artist.isNotBlank()) muted(track.artist)
            if (s != null && s.uses > 0) muted(t("Всего шортсов с этим звуком: ", "Shorts with this sound in total: ") + Fmt.num(s.uses))
            row(
                btn(ctx, t("▶ Слушать", "▶ Listen"), style = BtnStyle.FILLED) { mini.open(track.url, "🎵 " + track.title, picture = false) },
                btn(ctx, t("🎵 Взять в ролики", "🎵 Take for videos"), style = BtnStyle.TONAL) { take() },
                btn(ctx, t("⧉ Название", "⧉ Name"), style = BtnStyle.TEXT) {
                    getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("music", listOf(track.title, track.artist).filter { it.isNotBlank() }.joinToString(" — ")))
                    toast(t("Название скопировано", "The name is copied"))
                },
                btn(ctx, t("↗ Трек на YouTube", "↗ The song on YouTube"), style = BtnStyle.TEXT) { openVideo(track.url) }
            )
            if (list.isNotEmpty()) row(
                btn(ctx, t("⧉ Копировать ссылки", "⧉ Copy links"), style = BtnStyle.FILLED) { copyLines(links(list), list.size) },
                btn(ctx, t("↗ Поделиться", "↗ Share"), style = BtnStyle.TONAL) { shareText(track.title, links(list)) }
            )
        }
        if (busy.isNotEmpty() && list.isEmpty()) c.working(busy)
        if (error.isNotEmpty() && s == null) c.card {
            p(error, color = Palette.BAD)
            button(t("↻ Повторить", "↻ Retry"), style = BtnStyle.TONAL) { load() }
        }
        if (s != null && s.cards.isEmpty() && busy.isEmpty()) c.card {
            if (named == null) {
                p(t("YouTube не показывает шортсы с этим звуком. Так бывает у некоторых официальных клипов.", "YouTube shows no Shorts with this sound. It happens with some official videos."))
                button(t("🔎 Искать шортсы по названию", "🔎 Search Shorts by name"), style = BtnStyle.TONAL) { byName() }
            } else if (list.isEmpty()) p(t("По названию тоже ничего не нашлось.", "Nothing was found by name either."))
            else muted(t("Найдено по названию: в самих шортсах может звучать другой трек.", "Found by name: these Shorts may use another song."))
        }
        list.forEachIndexed { i, v ->
            val url = "https://www.youtube.com/shorts/${v.id}"
            c.add(videoListRow(this, ThumbUrl.mini(v.id, ""), "${i + 1}. " + v.title.ifBlank { t("Без названия", "Untitled") }, "",
                if (v.views >= 0) t("Просмотры: ", "Views: ") + Fmt.num(v.views) else "", url = url) { chooseLinkAction(url) }
                .playable(v.title) { mini.open(url, v.title.ifBlank { track.title }, picture = true) }, 8)
        }
        if (list.isNotEmpty()) {
            if (busy.isNotEmpty()) c.working(busy)
            if (error.isNotEmpty()) c.p(error, color = Palette.BAD)
            if (s?.next != null && busy.isEmpty()) c.button(t("Показать ещё", "Show more"), style = BtnStyle.TONAL) { more(s) }
        }
        page(t("Шортсы с треком", "Shorts with the song"), c.root, footer = mini.view, keepScroll = true)
    }

    /** The song into "My music": it can then be chosen in any section. */
    private fun take() {
        if (BgTasks.has("music:load")) return toast(t("Уже качаю", "Already downloading"))
        toast(t("Качаю трек…", "Downloading the song…"))
        val s = MusicWeb.Song(track.url, track.title, track.artist, -1)
        BgTasks.run(this, "music:load", t("Музыка: ", "Music: ") + track.title.take(60), BgTasks.reopen(this), { task -> MusicWeb.load(s) { BgTasks.progress(task.key, it) } }, { err(it) }) {
            toast(t("Готово: «🎵 Музыка» → «Моя музыка» в любом разделе", "Done: \"🎵 Music\" → \"My music\" in any section"))
        }
    }

    private fun links(l: List<ShortsCards.Card>) = l.joinToString("\n") { "https://www.youtube.com/shorts/${it.id}" }
}

/** ▶ at the right of a row: plays it in the small player of the screen. */
private fun android.widget.LinearLayout.playable(name: String, play: () -> Unit) = apply {
    addView(iconBtn(context, "▶", Palette.ACCENT) { play() }.apply { contentDescription = t("Слушать: ", "Play: ") + name },
        maxOf(0, childCount - 1), android.widget.LinearLayout.LayoutParams(context.dp(44), context.dp(48)))
}
