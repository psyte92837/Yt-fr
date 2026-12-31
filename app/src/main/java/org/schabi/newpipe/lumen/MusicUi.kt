/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.upstream.DefaultDataSource
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource
import java.io.File

/** Plays one piece of music at a time to try it; only the last tap is heard. */
class MusicTry(private val ctx: Context) {
    private var player: ExoPlayer? = null
    private var no = 0
    /** What is heard or being loaded; "" — nothing. */
    var key = ""
        private set
    var onChange: () -> Unit = {}

    fun stop() {
        no++
        player?.release()
        player = null
        if (key.isNotEmpty()) {
            key = ""
            onChange()
        }
    }

    /** Plays [source] (a path or a link and the moment to begin from, worker thread) under the name [k]; a second tap stops it. */
    fun toggle(k: String, fail: (Throwable) -> Unit, source: () -> Pair<String, Long>) {
        val same = key == k
        stop()
        if (same) return
        val my = no
        key = k
        onChange()
        Lumen.async(source, { if (my == no) { stop(); fail(it) } }) { (s, from) ->
            if (my != no) return@async
            val web = s.startsWith("http")
            // links of YouTube need the source that knows its rules
            val data = if (web && s.contains("googlevideo.com")) StudioCutsLoad.dataSource()
                else DefaultDataSource.Factory(ctx, DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true))
            player = ExoPlayer.Builder(ctx).build().apply {
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED && my == no) Lumen.ui { if (my == no) stop() } }
                    override fun onPlayerError(error: PlaybackException) { if (my == no) Lumen.ui { if (my == no) { stop(); fail(error) } } }
                })
                setMediaSource(ProgressiveMediaSource.Factory(data).createMediaSource(MediaItem.fromUri(if (web) Uri.parse(s) else Uri.fromFile(File(s)))))
                if (from > 0) seekTo(from)
                prepare()
                playWhenReady = true
            }
        }
    }

    /** The music [id] of the phone: a tune or a track. */
    fun toggle(id: String, fail: (Throwable) -> Unit) = toggle(id, fail) {
        val m = if (id == RetellMusic.AUTO) RetellMusic.ALL.first() else RetellMusic.of(id)
        if (m == null) MusicLib.track(id)?.let { MusicLib.file(it).path to it.start } ?: error(t("Этого трека больше нет", "This track is gone"))
        else File(ctx.cacheDir, "music_try_" + System.nanoTime() + ".wav").also { f ->
            ctx.cacheDir.listFiles { x -> x.name.startsWith("music_try_") }?.forEach { it.delete() }
            MusicMix.wav(f, RetellMusic.render(m, 20_000), RetellMusic.RATE)
        }.path to 0L
    }
}

private fun LumenBase.sound(): MusicTry = musicTry ?: MusicTry(applicationContext).also { musicTry = it }

/**
 * Music of a video: what plays, its loudness, a try and a button to take it away. [auto] — how "auto" is called, "" — not offered.
 * [custom] — a file chosen before the library was there: its id, name and file.
 */
internal fun LumenBase.musicOptions(c: Col, id0: String, vol0: Int, auto: String = "", custom: Triple<String, String, File>? = null, onChange: (String, Int) -> Unit) {
    val box = c.add(Col(this, 0).root.also { it.tag = "music" }, 0)
    var id = if (id0 == RetellMusic.AUTO && auto.isEmpty()) "" else id0
    var vol = vol0.coerceIn(0, 100)
    /** The name of what has just been taken away: it can still be copied. */
    var gone = ""
    fun draw() {
        box.removeAllViews()
        val b = Col(this, 0)
        box.addView(b.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val name = if (id == RetellMusic.AUTO) auto else if (custom != null && id == custom.first) "🎵 " + custom.second else MusicLib.name(id)
        fun pick() = musicPicker(id, auto) { id = it; if (vol == 0 && it.isNotEmpty()) vol = MusicMix.VOLUME; onChange(id, vol); draw() }
        b.button(if (id.isEmpty()) t("🎵 Добавить музыку", "🎵 Add music") else t("🎵 Музыка: ", "🎵 Music: ") + name.removePrefix("🎵 "), style = BtnStyle.OUTLINED) { pick() }
        if (id.isEmpty()) {
            if (gone.isNotEmpty()) b.button(t("⧉ Скопировать название: ", "⧉ Copy the name: ") + gone, style = BtnStyle.TEXT) { copyMusicText(gone) }
            return
        }
        val plain = if (id == RetellMusic.AUTO) "" else name.removePrefix("🎵 ")
        val lvl = b.add(text(this, "", 14f, bold = true), 8)
        fun show() { lvl.text = t("Громкость музыки: ", "Loudness of the music: ") + if (vol == 0) t("выключена", "off") else "$vol%" }
        show()
        b.add(SeekBar(this).apply {
            max = 100
            progress = vol
            contentDescription = lvl.text
            minimumHeight = dp(48)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) { vol = p; show() } }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) { vol = s.progress; show(); onChange(id, vol) }
            })
        }, 0)
        b.muted(t("Под длину ролика подгоняется сама: длинная обрежется и плавно затихнет в конце, короткая повторится.",
            "Fitted to the length of the video by itself: a long one is cut and dies away at the end, a short one goes round."))
        lateinit var play: Button
        play = btn(this, t("▶ Послушать", "▶ Listen"), style = BtnStyle.TEXT) {
            val s = sound()
            s.onChange = { play.text = if (s.key == id) t("■ Стоп", "■ Stop") else t("▶ Послушать", "▶ Listen") }
            if (custom != null && id == custom.first) s.toggle(id, ::err) { custom.third.path to 0L } else s.toggle(id, ::err)
        }
        b.row(play, btn(this, t("🗑 Убрать", "🗑 Remove"), style = BtnStyle.TEXT) { musicTry?.stop(); gone = plain; id = ""; onChange(id, vol); draw() })
        if (plain.isNotEmpty()) b.button(t("⧉ Скопировать название", "⧉ Copy the name"), style = BtnStyle.TEXT) { copyMusicText(plain) }
        val x = MusicLib.track(id)
        if (x != null && x.credit.isNotBlank()) {
            b.muted(t("Лицензия требует подпись в описании ролика:", "The licence asks for a credit in the video description:"))
            b.add(text(this, x.credit, 13f).apply { setTextIsSelectable(true) }, 2)
            b.button(t("⧉ Скопировать подпись", "⧉ Copy the credit"), style = BtnStyle.TEXT) { copyMusicCredit(x.credit) }
        }
        if (x?.web == true) b.muted(rights())
    }
    draw()
}

private fun rights() = t("⚠ Чужая песня: YouTube может заглушить ролик или отдать доход правообладателю. Без риска — мелодии Lumen и бесплатные каталоги.",
    "⚠ Somebody's song: YouTube may mute the video or give its income to the owner. Lumen tunes and the free catalogs have no such risk.")

private fun Context.copyMusicText(s: String) {
    getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("music", s))
    toast(t("Название скопировано", "The name is copied"))
}

private fun Context.copyMusicCredit(s: String) {
    getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("credit", s))
    toast(t("Подпись скопирована", "Credit copied"))
}

/**
 * The common choice of music: tunes of Lumen, the author's own library, free catalogs and, in Lumen, songs of YouTube with the
 * Shorts chart. [onPick] gets an id for [MusicLib] / [RetellMusic] or "" — none.
 */
internal fun LumenBase.musicPicker(selected: String, auto: String = "", onPick: (String) -> Unit) {
    val snd = sound()
    val plays = HashMap<String, Button>()
    var open = true
    var hits: List<MusicHit> = emptyList()
    var songs: List<MusicWeb.Song> = emptyList()
    var asked = ""
    var loading = false
    var tab = when {
        RetellMusic.of(selected) != null -> "tunes"
        MusicLib.track(selected) != null -> "mine"
        else -> Lumen.prefs.getString("music_tab", null) ?: "tunes"
    }
    if (tab == "web" && !MusicWeb.FULL) tab = "tunes"
    bottomSheet(t("🎵 Выбор музыки", "🎵 Choose the music"), { open = false; snd.stop() }) { dismiss ->
        fun pick(id: String) { dismiss(); onPick(id) }
        fun paint() = plays.forEach { (k, b) -> b.text = if (snd.key == k) "■" else "▶" }
        snd.onChange = ::paint
        fun failed(e: Throwable) {
            L.e("music", "try: ${e.message}", e)
            if (open) toast(t("Не удалось проиграть: ", "Cannot play: ") + (e.message ?: e.javaClass.simpleName).take(120))
        }

        if (auto.isNotEmpty()) button(auto, primary = selected == RetellMusic.AUTO) { pick(RetellMusic.AUTO) }
        if (selected.isNotEmpty()) button(t("Без музыки", "None"), style = BtnStyle.TEXT) { pick(RetellMusic.NONE) }
        val tabs = listOf("tunes" to t("🎹 Мелодии Lumen", "🎹 Lumen tunes"), "mine" to t("📎 Моя музыка", "📎 My music"), "free" to t("🔎 Бесплатная", "🔎 Free")) +
            if (MusicWeb.FULL) listOf("web" to t("▶ YouTube и чарт Shorts", "▶ YouTube and Shorts chart")) else emptyList()
        val body = Col(ctx, 0)
        lateinit var fill: () -> Unit
        add(choiceChips(ctx, tabs, tab) { tab = it; Lumen.prefs.edit().putString("music_tab", it).apply(); snd.stop(); fill() }, 4)
        add(body.root, 4)

        /** A piece of music: a tap on it takes it, ▶ plays it. */
        fun Col.piece(key: String, title: String, sub: String, chosen: Boolean, more: View?, play: (String) -> Unit, take: () -> Unit) = add(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(4), dp(8))
            background = roundBg(if (chosen) Palette.ACCENT_SOFT else Palette.CARD, 12f, ctx, if (chosen) Palette.ACCENT else 0)
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(ctx, title, 15f, bold = true).apply { maxLines = 2 })
                if (sub.isNotBlank()) addView(text(ctx, sub, 13f, color = Palette.MUTED))
                setOnClickListener { take() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(btn(ctx, if (snd.key == key) "■" else "▶", style = BtnStyle.TEXT) { play(key) }.also { plays[key] = it; it.contentDescription = t("Послушать: ", "Listen: ") + title })
            more?.let { addView(it) }
        }, 8)

        /** Loads a track into the library with a status line in the sheet, then takes it. */
        fun fetch(title: String, get: ((String) -> Unit) -> MusicLib.Track) {
            if (loading) return toast(t("Уже качаю другой трек", "Another track is being downloaded"))
            loading = true
            snd.stop()
            fill()
            BgTasks.run(this@musicPicker, "music:load", t("Музыка: ", "Music: ") + title.take(60), BgTasks.reopen(this@musicPicker), { task ->
                get { s -> BgTasks.progress(task.key, s) }
            }, { e -> loading = false; if (open) { fill(); err(e) } }) { x ->
                loading = false
                if (!open || isDestroyed) toast(t("Трек сохранён в «Моей музыке»", "The track is saved in \"My music\"")) else pick(x.id)
            }
        }

        fun Col.tunes() {
            muted(t("Lumen сочиняет их сам на телефоне: они ничьи, жалоб на авторские права не будет. ▶ — послушать, нажатие на название — выбрать.",
                "Lumen composes them on the phone: nobody owns them. ▶ plays a tune, a tap on its name takes it."))
            val groups = RetellTunes.GROUPS
            var group = RetellMusic.of(selected)?.group ?: Lumen.prefs.getString("retell_tune_group", null)?.takeIf { g -> groups.any { it.id == g } } ?: groups.first().id
            val q = edit(t("🔍 Поиск: пианино, спорт, дождь…", "🔍 Search: piano, sport, rain…"))
            val list = Col(ctx, 0)
            fun show() {
                list.clear()
                plays.clear()
                val query = q.text.toString().trim()
                val found = if (query.isNotEmpty()) RetellTunes.search(query) else RetellTunes.inGroup(group)
                for (m in found) list.piece(m.id, m.emoji + " " + t(m.ru, m.en), RetellTunes.sound(m, I18n.ru) + " · " + t("${m.bpm} уд/мин", "${m.bpm} bpm"), m.id == selected, null, { snd.toggle(it, ::failed) }) {
                    Lumen.prefs.edit().putString("retell_tune_group", m.group).apply()
                    pick(m.id)
                }
                if (found.isEmpty()) list.muted(t("Ничего не нашлось", "Nothing found"))
            }
            add(choiceChips(ctx, groups.map { it.id to t(it.ru, it.en) }, group) { group = it; q.setText(""); show() }, 4)
            q.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) = show()
            })
            add(list.root, 0)
            show()
        }

        fun more(x: MusicLib.Track) = bottomSheet(x.name) { close ->
            button(t("⏱ Играть с момента: ", "⏱ Play from: ") + StudioEdit.clock(x.start), style = BtnStyle.TONAL) {
                close()
                prompt(t("С какого момента трека", "Track from"), t("Секунды или 0:12.5", "Seconds or 0:12.5"), StudioEdit.clock(x.start)) { v ->
                    val ms = StudioEdit.parseTime(v) ?: return@prompt toast(t("Не понял время", "Not a time"))
                    if (ms > x.ms - 1000) return@prompt toast(t("Трек короче", "The track is shorter"))
                    MusicLib.edit(x.id) { it.copy(fromMs = ms) }
                    snd.stop()
                    if (open) fill()
                }
            }
            muted(t("Например, сразу с припева. Действует во всех разделах; готовые ролики меняются после новой сборки.", "E.g. from the chorus. Works in all sections; ready videos change after they are built again."))
            button(t("⧉ Скопировать название", "⧉ Copy the name"), style = BtnStyle.TEXT) { copyMusicText(x.name) }
            button(t("✎ Название", "✎ Name"), style = BtnStyle.TEXT) {
                close()
                prompt(t("Название", "Name"), "", x.name) { n -> if (n.isNotBlank()) MusicLib.edit(x.id) { it.copy(name = n.trim().take(80)) }; if (open) fill() }
            }
            if (x.credit.isNotBlank()) button(t("⧉ Скопировать подпись", "⧉ Copy the credit"), style = BtnStyle.TEXT) { copyMusicCredit(x.credit) }
            button(t("🗑 Удалить", "🗑 Delete"), style = BtnStyle.TEXT) {
                close()
                confirm(t("Удалить трек?", "Delete the track?"), x.name, t("Удалить", "Delete"), danger = true) { snd.stop(); MusicLib.remove(x.id); if (open) fill() }
            }
        }

        fun Col.mine() {
            button(t("📎 Добавить файл с телефона", "📎 Add a file from the phone"), style = BtnStyle.TONAL) {
                snd.stop()
                pickSound { if (open) fill() }
            }
            val all = MusicLib.all()
            if (all.isEmpty()) muted(t("Здесь будут ваши файлы и всё, что вы взяли из каталогов" + if (MusicWeb.FULL) " и с YouTube." else ".", "Your files and the tracks you took will be here."))
            else muted(t("▶ — послушать, нажатие на название — выбрать, ⋮ — начало трека и удаление.", "▶ plays, a tap on the name takes it, ⋮ — the start of the track and deleting."))
            for (x in all) piece(x.id, x.name, Studio.clock(x.ms) + (if (x.start > 0) t(" · с ", " · from ") + StudioEdit.clock(x.start) else "") + if (x.web) " · YouTube" else "",
                x.id == selected, iconBtn(ctx, "⋮") { more(x) }.apply { contentDescription = t("Ещё", "More") }, { snd.toggle(it, ::failed) }) { pick(x.id) }
        }

        fun Col.free() {
            val sound = StudioPrefs.musicSource == StudioMusic.SRC_FREESOUND
            muted(t("Официальные каталоги с лицензиями Creative Commons. На сервер уходят только слова поиска.", "Official catalogs with Creative Commons licences. Only the search words are sent."))
            add(segBar(ctx, listOf(t("Openverse · без ключа", "Openverse · no key"), t("Freesound · ключ", "Freesound · key")), if (sound) 1 else 0) {
                StudioPrefs.musicSource = if (it == 1) StudioMusic.SRC_FREESOUND else StudioMusic.SRC_OPENVERSE
                hits = emptyList()
                snd.stop()
                fill()
            }, 8)
            if (sound && !KeyVault.has(StudioMusic.FREESOUND_KEY)) {
                muted(t("Бесплатный ключ: зарегистрируйтесь на freesound.org и создайте ключ API. Он хранится только на телефоне.",
                    "Free key: sign up at freesound.org and create an API key. It stays on the phone."))
                val key = edit(t("Ключ Freesound", "Freesound key"))
                row(
                    btn(ctx, t("Получить ключ", "Get a key"), style = BtnStyle.TEXT) { openUrl(StudioMusic.FREESOUND_KEY_URL) },
                    btn(ctx, t("Сохранить", "Save"), style = BtnStyle.TONAL) {
                        val k = key.text.toString().trim()
                        if (k.length >= 10) {
                            KeyVault.put(StudioMusic.FREESOUND_KEY, k)
                            fill()
                        }
                    }
                )
                return
            }
            check(t("Только с правом на монетизацию (CC0, CC BY, CC BY-SA)", "Only usable in monetised videos (CC0, CC BY, CC BY-SA)"), StudioPrefs.musicCommercial) { StudioPrefs.musicCommercial = it }
            val query = edit(t("Настроение или слова, напр. calm piano", "Mood or words, e.g. calm piano"))
            val status = text(ctx, "", 13f, color = Palette.MUTED)
            val list = Col(ctx, 0)
            fun show() {
                list.clear()
                plays.clear()
                for (h in hits) list.piece(h.id, h.title, listOf(h.creator, Studio.clock(h.durationMs), StudioMusicCatalog.licenseLabel(h), h.source.substringAfter('/')).filter { it.isNotBlank() && it != "0:00" }.joinToString(" · ") +
                    if (!StudioMusicCatalog.commercialOk(h)) t(" · ⚠ без монетизации", " · ⚠ non-commercial") else "", false, null, { snd.toggle(it, ::failed) { h.url to 0L } }) {
                    fetch(h.title) { say ->
                        val f = MusicLib.temp()
                        try {
                            StudioMusic.download(h, f, { BgTasks.checkpoint(); false }) { say(t("Загрузка $it/100", "Downloading $it/100")) }
                            MusicLib.add(f, h.title + if (h.creator.isNotBlank()) " — " + h.creator else "", if (StudioMusicCatalog.needsCredit(h)) StudioMusicCatalog.credit(h) else "")
                        } finally {
                            f.delete()
                            File(f.path + ".part").delete()
                        }
                    }
                }
            }
            fun search(q: String) {
                if (q.isBlank()) return
                snd.stop()
                status.text = t("Поиск…", "Searching…")
                Lumen.async({ StudioMusic.search(StudioPrefs.musicSource, q, StudioPrefs.musicCommercial) }, { e -> L.e("music", "catalog: ${e.message}", e); status.text = (e.message ?: e.javaClass.simpleName).take(200) }) { l ->
                    hits = l
                    status.text = if (l.isEmpty()) t("Ничего не нашлось. Попробуйте другие слова (лучше по-английски).", "Nothing found. Try other words.") else t("Найдено: ${l.size}", "Found: ${l.size}")
                    if (open && tab == "free") show()
                }
            }
            chips(StudioMusicCatalog.MOODS.map { (label, q) -> chip(ctx, if (!I18n.ru) q else label) { query.setText(q); search(q) } })
            button(t("🔎 Искать", "🔎 Search"), primary = true) { search(query.text.toString()) }
            add(status, 4)
            add(list.root, 0)
            show()
        }

        fun Col.web() {
            muted(rights())
            val q = edit(t("Ссылка на YouTube или название песни", "YouTube link or the name of a song"))
            q.setText(asked)
            val status = text(ctx, "", 13f, color = Palette.MUTED)
            val list = Col(ctx, 0)
            fun show() {
                list.clear()
                plays.clear()
                songs.forEach { s ->
                    list.piece(s.url, s.title, listOf(s.artist, if (s.sec > 0) Studio.clock(s.sec * 1000) else "").filter { it.isNotBlank() }.joinToString(" · "), false, null,
                        { snd.toggle(it, ::failed) { MusicWeb.stream(s.url) to 0L } }) { fetch(s.title) { say -> MusicWeb.load(s, say) } }
                }
            }
            fun load(work: () -> Pair<String, List<MusicWeb.Song>>) {
                snd.stop()
                status.text = t("Загрузка…", "Loading…")
                Lumen.async(work, { e -> L.e("music", "youtube: ${e.message}", e); status.text = MusicWeb.message(e).take(200) }) { (head, l) ->
                    songs = l
                    status.text = if (l.isEmpty()) t("Ничего не нашлось", "Nothing found") else head
                    if (open && tab == "web") show()
                }
            }
            row(
                btn(ctx, t("🔎 Найти", "🔎 Find"), style = BtnStyle.FILLED) { q.text.toString().trim().let { s -> asked = s; if (s.isNotEmpty()) load { "" to MusicWeb.find(s) } } },
                btn(ctx, t("🎵 Чарт Shorts", "🎵 Shorts chart"), style = BtnStyle.TONAL) { load { MusicWeb.chart() } }
            )
            muted(t("Нажмите на песню — она скачается в «Мою музыку» и встанет в ролик. Чарт — той страны и того срока, что выбраны на экране «Чарт Shorts».",
                "Tap a song: it is downloaded into \"My music\" and put into the video. The chart is of the country and period chosen on the \"Shorts chart\" screen."))
            add(status, 4)
            add(list.root, 0)
            show()
        }

        fill = {
            body.clear()
            plays.clear()
            if (loading) {
                body.working(t("Качаю трек…", "Downloading the track…"))
                body.button(t("Отмена", "Cancel"), style = BtnStyle.TEXT) { BgTasks.find("music:load")?.let { BgTasks.stop(it) } }
            } else when (tab) {
                "mine" -> body.mine()
                "free" -> body.free()
                "web" -> body.web()
                else -> body.tunes()
            }
        }
        fill()
    }
}
