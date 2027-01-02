/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.io.File

/**
 * The quick editor of a finished translation: text and time of the subtitles, their look, blurred areas, loudness of the
 * original and of the translation, templates of all that — with a live preview. The result is a new file in the gallery, the
 * old one is not changed.
 */
class TransEditActivity : LumenBase() {
    companion object {
        private const val STEP = 200L
        private const val UNDO = 50
        private const val SUBS = 0
        private const val LOOK = 1
        private const val BLUR = 2
        private const val SOUND = 3
        private const val TEMPLATES = 4

        fun open(ctx: Context, work: Long) = ctx.startActivity(Intent(ctx, TransEditActivity::class.java).putExtra("id", work))
    }

    /** What is on the phone for the preview: the picture ([clean] — nothing is drawn into it) and the separate sounds. */
    private class Ready(val work: TransDb.Work, val uri: android.net.Uri, val clean: Boolean, val pair: File?, val project: EProject,
                        /** The file whose sound is heard when that of the picture is not translated. */
                        val sound: android.net.Uri?)

    private var work: TransDb.Work? = null
    private var ready: Ready? = null
    private var subs: List<TSub> = emptyList()
    private var edit = TEdit()
    private val undo = ArrayDeque<Pair<List<TSub>, TEdit>>()
    private var player: TransPlayer? = null
    private var list: RowList? = null
    private var panel: FrameLayout? = null
    private var tab = SUBS
    private var blocks: List<EBlock> = emptyList()
    private var painter: StudioEditPainter? = null
    private var painterSize = 0 to 0
    private var current = -1
    private var dirty = false
    private var picked = -1
    private var areaView: AreaView? = null
    private var areaAt = -1L
    private var areaShot = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab") ?: SUBS
        load(first = true)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("tab", tab)
    }

    /** Reads what is on the phone; not [first] — after the sounds or the picture were loaded, the changes stay. */
    private fun load(first: Boolean) {
        if (first) {
            val c = Col(this)
            c.working(t("Открываю видео…", "Opening the video…"))
            page(t("Быстрый редактор", "Quick editor"), c.root)
        }
        val id = intent.getLongExtra("id", 0)
        Lumen.async({
            val w = TransDb.work(id) ?: error(t("Этого перевода уже нет", "This translation is gone"))
            val pic = if (w.video) TransEditJob.picture(applicationContext, w) else null
            val uri = pic?.uri ?: TransUi.uri(w)
            val (vw, vh, ms) = size(w, uri)
            Ready(w, uri, pic != null, TransStems.pair(applicationContext, w.edit.base), EProject("quick", "", vw, vh, ms), if (pic != null && pic.sound == null) TransUi.uri(w) else null)
        }, { err(it) }) { r ->
            if (isDestroyed) return@async
            ready = r
            work = r.work
            if (first) {
                subs = TransSubs.from(r.work.subs)
                edit = (TEdit.from(r.work.draft) ?: r.work.edit).clean(r.project.durMs)
                if (!r.work.video) tab = SOUND
            }
            build()
        }
    }

    private fun size(w: TransDb.Work, uri: android.net.Uri): Triple<Int, Int, Long> {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(this, uri)
            fun n(k: Int) = r.extractMetadata(k)?.toLongOrNull() ?: 0L
            val vw = n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            val vh = n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            if (!w.video) return Triple(0, 0, n(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION))
            if (vw <= 0 || vh <= 0) error(t("Видео не открывается", "The video cannot be opened"))
            return Triple(vw, vh, n(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION))
        } finally {
            r.release()
        }
    }

    override fun onPause() {
        player?.pause()
        keep()
        super.onPause()
    }

    override fun onDestroy() {
        player?.release()
        painter?.close()
        super.onDestroy()
    }

    private fun keep() {
        val w = work ?: return
        if (!dirty) return
        dirty = false
        val s = TransSubs.json(subs)
        val d = edit.json().toString()
        Lumen.async({ TransDb.setDraft(w.id, s, d) }, { L.w("trans", "draft: ${it.message}") }) { }
    }

    // ---------- screen ----------

    private fun build() {
        val r = ready ?: return
        val w = r.work
        val at = player?.positionMs ?: 0L
        player?.release()
        painter?.close()
        painter = null
        areaView = null
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tall = resources.displayMetrics.heightPixels > resources.displayMetrics.widthPixels
        val pl = TransPlayer(this, if (!w.video) 72 else if (tall) 230 else 140)
        player = pl
        pl.volumes(edit)
        pl.open(r.uri, pair = r.pair, picture = w.video, atMs = at, other = r.sound)
        if (w.video) pl.draw { canvas, cw, ch, ms -> paint(canvas, cw, ch, ms) }
        pl.onTick = ::follow
        box.addView(pl.view, LinearLayout.LayoutParams(-1, -2))
        if (w.video) box.addView(tabBar(this, listOf(t("Субтитры", "Subtitles"), t("Стиль", "Style"), t("Размытие", "Blur"), t("Громкость", "Loudness"), t("Шаблоны", "Templates")), tab) { tab = it; fill() },
            LinearLayout.LayoutParams(-1, -2))
        val p = FrameLayout(this)
        panel = p
        box.addView(p, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = LinearLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(btn(context, t("Отменить", "Undo"), style = BtnStyle.TEXT) { undone() }, LinearLayout.LayoutParams(-2, -2))
            addView(btn(context, if (w.video) t("Сохранить новое видео", "Save a new video") else t("Сохранить новый файл", "Save a new file"), primary = true) { export() }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        page(t("Быстрый редактор", "Quick editor"), box, scroll = false, footer = footer, actions = listOf("⋮" to { menu() }))
        fill()
        makeBlocks()
    }

    /** The panel of the tab chosen now. */
    private fun fill() {
        val p = panel ?: return
        val w = work ?: return
        p.removeAllViews()
        list = null
        areaView = null
        if (w.video) player?.layer(null)
        fun sheet(f: Col.() -> Unit) = p.addView(ScrollView(this).apply { addView(Col(context).also(f).root) }, FrameLayout.LayoutParams(-1, -1))
        when (tab) {
            SUBS -> subsTab(p)
            LOOK -> sheet { lookTab(this) }
            BLUR -> sheet { blurTab(this) }
            SOUND -> sheet { soundTab(this) }
            else -> sheet { templatesTab(this) }
        }
        player?.redraw()
    }

    /** Shown when the picture on the phone already has something drawn in. */
    private fun Col.drawnNote() {
        if (ready?.clean != false) return
        muted(t("В этом видео субтитры или размытие уже нарисованы. Чтобы видеть новые, загрузите чистую картинку. Без этого Lumen загрузит её сам при сохранении.",
            "Subtitles or blur are already drawn into this video. To see the new ones, load the clean picture. Otherwise Lumen loads it itself when saving."))
        button(t("Загрузить чистую картинку", "Load the clean picture"), style = BtnStyle.TONAL) { prepare() }
    }

    private fun Col.slider(name: String, value: Int, max: Int, onEnd: () -> Unit = {}, onMove: (Int) -> Unit) {
        val label = add(text(ctx, "$name: $value%", 14f, bold = true), 12)
        add(SeekBar(ctx).apply {
            this.max = max
            progress = value
            contentDescription = name
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, x: Int, fromUser: Boolean) {
                    label.text = "$name: $x%"
                    if (fromUser) onMove(x)
                }
                override fun onStartTrackingTouch(s: SeekBar) { remember() }
                override fun onStopTrackingTouch(s: SeekBar) = onEnd()
            })
        }, 0)
    }

    private fun subsTab(p: FrameLayout) {
        if (subs.isEmpty()) {
            val c = Col(this)
            c.empty(t("Субтитров пока нет", "No subtitles yet"), t("Яндекс делает их из перевода. Это может занять несколько минут.", "Yandex makes them from the translation. It can take several minutes."),
                t("Загрузить субтитры", "Load the subtitles")) { fetch() }
            p.addView(c.root, FrameLayout.LayoutParams(-1, -2))
            return
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tools = Col(this).apply { root.setPadding(dp(16), 0, dp(16), 0) }
        tools.add(chipScroller(this, listOf(
            chip(this, if (edit.subs) t("Показаны в видео", "Shown in the video") else t("Скрыты в видео", "Hidden in the video"), edit.subs) { set(edit.copy(subs = !edit.subs)); fill() },
            chip(this, t("Раньше", "Earlier")) { change(TransSubs.shift(subs, -STEP)) }, chip(this, t("Позже", "Later")) { change(TransSubs.shift(subs, STEP)) },
            chip(this, t("Заменить слово", "Replace a word")) { replace() }
        )), 4)
        box.addView(tools.root, LinearLayout.LayoutParams(-1, -2))
        val l = RowList(this) { i -> line(i.toInt()) }
        list = l
        box.addView(l.view, LinearLayout.LayoutParams(-1, 0, 1f))
        p.addView(box, FrameLayout.LayoutParams(-1, -1))
        rows()
    }

    private fun lookTab(c: Col) = with(c) {
        drawnNote()
        check(t("Субтитры в видео", "Subtitles in the video"), edit.subs) { set(edit.copy(subs = it)) }
        if (subs.isEmpty()) button(t("Загрузить субтитры", "Load the subtitles"), style = BtnStyle.TONAL) { fetch() }
        lookStrip(this@TransEditActivity, edit.look.style) { set(edit.copy(subs = true, look = lookOver(edit.look, it))); fill() }
        slider(t("Размер", "Size"), (edit.look.size * 100).toInt(), 180, ::makeBlocks) { live(edit.copy(look = edit.look.copy(size = it / 100f).clean())) }
        slider(t("Высота: 0 — верх, 92 — низ", "Height: 0 — top, 92 — bottom"), (edit.look.y * 100).toInt(), 92, ::makeBlocks) { live(edit.copy(look = edit.look.copy(y = it / 100f).clean())) }
        button(t("⭐ Сохранить вид как шаблон", "⭐ Save the look as a template"), style = BtnStyle.TEXT) { saveLook() }
    }

    private fun soundTab(c: Col) = with(c) {
        slider(t("Оригинал", "Original"), edit.under, TEdit.MAX_UNDER) { live(edit.copy(under = it)) }
        slider(t("Перевод", "Translation"), edit.gain, TEdit.MAX_GAIN) { live(edit.copy(gain = it)) }
        check(t("В паузах перевода возвращать громкость оригинала", "Bring the original back in the pauses of the translation"), edit.duck) { set(edit.copy(duck = it)) }
        chips(listOf(Triple(t("Закадровый", "Voice-over"), 20, 150), Triple(t("Поровну", "Equal"), 100, 100), Triple(t("Только перевод", "Translation only"), 0, 150), Triple(t("Только оригинал", "Original only"), 100, 0)).map { (n, a, b) ->
            chip(ctx, n, edit.under == a && edit.gain == b) { set(edit.copy(under = a, gain = b)); fill() }
        })
        if (ready?.pair == null) {
            muted(t("Чтобы слышать изменения сразу, нужны отдельные дорожки оригинала и перевода. Без них Lumen загрузит их сам при сохранении.",
                "To hear the changes at once, the separate sounds of the original and of the translation are needed. Otherwise Lumen loads them itself when saving."))
            button(t("Загрузить дорожки", "Load the sounds"), style = BtnStyle.TONAL) { prepare() }
        } else muted(t("Включите видео: изменения слышны сразу. Если менять только громкость, картинка не пережимается.", "Play the video: the changes are heard at once. When only the loudness changes, the picture is not encoded again."))
    }

    private fun blurTab(c: Col) {
        val r = ready ?: return
        val dur = r.project.durMs
        c.drawnNote()
        c.muted(t("Проведите пальцем по видео — эта область будет размыта. Тяните область, чтобы сдвинуть, за угол — чтобы изменить размер.",
            "Draw on the video: that area is blurred. Drag an area to move it, its corner to resize."))
        c.chips(TransTemplates.places().map { (n, a) -> chip(this, "+ $n") { if (full()) return@chip; set(edit.copy(areas = edit.areas + BlurAreas.clean(a, dur))); picked = edit.areas.lastIndex; fill() } })
        if (picked !in edit.areas.indices) picked = edit.areas.lastIndex
        val below = Col(this, 0)
        val v = AreaView(this)
        fun controls() {
            below.clear()
            if (edit.areas.isNotEmpty()) below.chips(edit.areas.indices.map { n -> chip(this, t("Область ", "Area ") + (n + 1), n == picked) { picked = n; v.picked = n; v.invalidate(); controls() } })
            val a = edit.areas.getOrNull(picked) ?: return
            fun put(f: (RArea) -> RArea) {
                live(edit.copy(areas = edit.areas.mapIndexed { n, x -> if (n == picked) f(x) else x }))
                v.list = edit.areas.toMutableList()
                v.invalidate()
            }
            val time = below.add(text(this, "", 13f, color = Palette.MUTED), 8)
            fun show(x: Long, y: Long) { time.text = t("Размыта с ", "Blurred from ") + StudioEdit.clock(x) + t(" до ", " to ") + StudioEdit.clock(y) }
            show(a.fromMs, a.toMs)
            var begun = false
            below.add(BiteRangeBar(this) { x, y, _, end ->
                if (!begun) { remember(); begun = true }
                put { BlurAreas.clean(it.copy(fromMs = x, toMs = y), dur) }
                show(x, y)
                if (end) { begun = false; makeBlocks() }
            }.apply { durMs = dur; set(a.fromMs, a.toMs) }, 0)
            below.slider(t("Сила размытия", "Blur strength"), (a.k * 100).toInt(), 100, ::makeBlocks) { x -> put { it.copy(k = (x / 100f).coerceAtLeast(0.1f)) } }
            below.button(t("Убрать область", "Remove the area"), style = BtnStyle.TEXT) {
                set(edit.copy(areas = edit.areas.filterIndexed { n, _ -> n != picked }))
                picked = edit.areas.lastIndex
                fill()
            }
        }
        v.list = edit.areas.toMutableList()
        v.picked = picked
        v.durMs = dur
        v.onPick = { n ->
            if (v.list.size > TEdit.MAX_AREAS) { v.list.removeAt(v.list.lastIndex); full() }
            picked = n.coerceAtMost(v.list.lastIndex)
            v.picked = picked
            if (v.list != edit.areas) set(edit.copy(areas = v.list.toList()))
            controls()
        }
        areaView = v
        areaAt = -1
        player?.layer(v)
        c.add(below.root, 8)
        controls()
    }

    private fun full(): Boolean = (edit.areas.size >= TEdit.MAX_AREAS).also { if (it) toast(t("Областей может быть не больше ${TEdit.MAX_AREAS}", "No more than ${TEdit.MAX_AREAS} areas")) }

    private fun ownTemplates() = TransTemplates.from(Lumen.prefs.getString("trans_templates", "").orEmpty())
    private fun keepTemplates(l: List<TTemplate>) = Lumen.prefs.edit().putString("trans_templates", TransTemplates.json(l)).apply()

    private fun templatesTab(c: Col) = with(c) {
        muted(t("Шаблон меняет сразу всё: вид субтитров, размытие и громкости.", "A template changes everything at once: the look of the subtitles, the blur and the loudness."))
        fun put(x: TTemplate) {
            set(TransTemplates.put(x, edit, ready?.project?.durMs ?: 0))
            fill()
            toast(if (edit.subs && subs.isEmpty()) t("Применено. Субтитры загрузите на первой вкладке", "Applied. Load the subtitles on the first tab") else t("Шаблон применён", "The template is applied"))
        }
        fun about(e: TEdit) = listOfNotNull(
            if (e.subs) TextStyles.of(e.look.style)?.let { if (I18n.ru) it.name else it.nameEn } else t("без субтитров", "no subtitles"),
            if (e.areas.isEmpty()) null else t("размытие: ", "blur: ") + e.areas.size, t("оригинал ${e.under}%, перевод ${e.gain}%", "original ${e.under}%, translation ${e.gain}%")).joinToString(" · ")
        button(t("⭐ Сохранить всё как шаблон", "⭐ Save everything as a template"), style = BtnStyle.TONAL) {
            prompt(t("Название шаблона", "Name of the template"), t("Например: мой канал", "For example: my channel")) { s ->
                val x = TransTemplates.make(s, edit, ready?.project?.durMs ?: 0)
                if (x.name.isEmpty()) return@prompt
                keepTemplates(ownTemplates().filter { it.name != x.name } + x)
                fill()
            }
        }
        // with subtitles — a live sample, without them there is nothing to show
        fun group(l: List<TTemplate>) {
            val (shown, plain) = l.partition { it.edit.subs }
            val dir = File(cacheDir, "looks").also { it.mkdirs() }
            if (shown.isNotEmpty()) add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }.also { box ->
                TplPicker.grid(ctx, box, shown.map { x -> TplPicker.textCard(ctx, dir, StudioEditStore.styleDir(ctx), TextStyles.of(x.edit.look.style) ?: TextStyles.ALL.first(), x.name, about(x.edit), false) { put(x) } })
            }, 0)
            for (x in plain) item("graphic_eq", x.name, about(x.edit), trail = Trail.None) { put(x) }
        }
        val own = ownTemplates()
        if (own.isNotEmpty()) {
            h2(t("Мои шаблоны", "My templates"))
            group(own)
            button(t("Удалить свой шаблон…", "Delete an own template…"), style = BtnStyle.TEXT) {
                Dlg(this@TransEditActivity).setTitle(t("Какой удалить?", "Which one to delete?")).setItems(own.map { it.name }.toTypedArray()) { _, i -> keepTemplates(own - own[i]); fill() }.show()
            }
        }
        h2(t("Готовые", "Ready ones"))
        group(TransTemplates.builtIn())
    }

    // ---------- preview ----------

    private fun paint(c: android.graphics.Canvas, w: Int, h: Int, ms: Long) {
        // nothing new over what is already drawn in
        if (ready?.clean != true) return
        if (painter == null || painterSize != w to h) {
            painter?.close()
            val dir = File(cacheDir, "looks").also { it.mkdirs() }
            painter = StudioEditPainter(w, h, dir, TransSubs.words(subs), StudioPrefs.accent, StudioEditStore.styleDir(this))
            painterSize = w to h
        }
        // on the tab of the blur the areas are shown by their own view
        val shown = blocks.filter { ms >= it.startMs && ms < it.endMs && !(tab == BLUR && StudioEdit.isArea(it)) }
        painter?.draw(c, shown, ms, if (shown.any { it.blur > 0f }) player?.still() else null)
    }

    private fun remember() {
        undo.addLast(subs to edit)
        if (undo.size > UNDO) undo.removeFirst()
    }

    /** A change that ends later (a slider being moved): no undo step, no new blocks. */
    private fun live(e: TEdit) {
        edit = e
        dirty = true
        player?.volumes(e)
    }

    private fun set(e: TEdit) {
        remember()
        live(e)
        makeBlocks()
    }

    private fun change(l: List<TSub>) {
        remember()
        subs = l
        dirty = true
        if (l.isEmpty()) fill() else rows()
        makeBlocks()
    }

    private fun undone() {
        val (s, e) = undo.removeLastOrNull() ?: return toast(t("Отменять нечего", "Nothing to undo"))
        subs = s
        live(e)
        fill()
        makeBlocks()
    }

    private var made = 0

    /** Captions of hours of speech take a moment: away from the screen. */
    private fun makeBlocks() {
        val p = ready?.project ?: return
        if (work?.video != true) return
        val n = ++made
        val (s, e) = subs to edit
        Lumen.async({ TransBurn.blocks(p, s, e) }, { err(it) }) {
            if (isDestroyed || n != made) return@async
            painter?.close()
            painter = null
            blocks = it
            player?.redraw()
        }
    }

    private fun rows() {
        list?.show(subs.mapIndexed { i, s ->
            val text: CharSequence = if (i != current) s.text else android.text.SpannableString(s.text).apply { setSpan(android.text.style.ForegroundColorSpan(Palette.ACCENT), 0, length, 0) }
            RowItem(i.toLong(), text, StudioCuts.stamp(s.fromMs) + " – " + StudioCuts.stamp(s.toMs))
        })
    }

    /** Marks the line being said and gives the tab of the blur the picture shown now. */
    private fun follow(ms: Long) {
        val now = android.os.SystemClock.elapsedRealtime()
        // a little later the same place is taken again: after a jump the picture comes with a delay
        areaView?.let { v -> if ((ms != areaAt || v.frame == null || now - areaShot > 1000) && now - areaShot > 200) player?.shot()?.let { areaAt = ms; areaShot = now; v.frame = it } }
        if (list == null) return
        var i = subs.binarySearchBy(ms) { it.fromMs }
        if (i < 0) i = -i - 2
        if (i < 0 || i == current || ms >= subs[i].toMs) return
        current = i
        rows()
        list?.scrollTo(i)
    }

    // ---------- one line ----------

    private fun line(i: Int) {
        val s = subs.getOrNull(i) ?: return
        player?.pause()
        player?.seek(s.fromMs + 10)
        var from = s.fromMs
        var to = s.toMs
        bottomSheet(t("Фраза ${i + 1}", "Line ${i + 1}")) { dismiss ->
            val e: EditText = edit(t("Текст", "Text"), s.text, multiline = true)
            lateinit var show: () -> Unit
            fun stepper(name: String, get: () -> Long, set: (Long) -> Unit): TextView {
                val v = text(ctx, "", 15f, bold = true).apply { gravity = android.view.Gravity.CENTER }
                add(LinearLayout(ctx).apply {
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    addView(text(ctx, name, 14f), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(btn(ctx, "−", style = BtnStyle.TONAL) { set(get() - STEP); show() }.apply { contentDescription = name + t(": раньше", ": earlier") })
                    addView(v, LinearLayout.LayoutParams(dp(92), -2))
                    addView(btn(ctx, "+", style = BtnStyle.TONAL) { set(get() + STEP); show() }.apply { contentDescription = name + t(": позже", ": later") })
                }, 8)
                return v
            }
            val a = stepper(t("Начало", "Start"), { from }) { from = it.coerceIn(0, to - STEP) }
            val b = stepper(t("Конец", "End"), { to }) { to = it.coerceAtLeast(from + STEP) }
            show = { a.text = StudioCuts.stamp(from); b.text = StudioCuts.stamp(to) }
            show()
            button(t("Сохранить", "Save"), primary = true) {
                val text = e.text.toString().replace(Regex("""\s+"""), " ").trim()
                dismiss()
                change((if (text.isEmpty()) subs.filterIndexed { k, _ -> k != i } else subs.mapIndexed { k, x -> if (k == i) TSub(from, to, text) else x }).sortedBy { it.fromMs })
            }
            row(
                btn(ctx, t("Слушать", "Listen"), style = BtnStyle.TEXT) { dismiss(); player?.seek(s.fromMs); player?.play() },
                btn(ctx, t("Разделить", "Split"), style = BtnStyle.TEXT) { dismiss(); change(TransSubs.split(subs, i)) },
                btn(ctx, t("Со следующей", "Join next"), style = BtnStyle.TEXT) { dismiss(); change(TransSubs.merge(subs, i)) },
                btn(ctx, t("Удалить", "Delete"), style = BtnStyle.TEXT) { dismiss(); change(subs.filterIndexed { k, _ -> k != i }) }
            )
        }
    }

    // ---------- menu ----------

    private fun menu() {
        val items = listOfNotNull<Pair<String, () -> Unit>>(
            t("↩️ Вернуть всё как в файле", "↩️ Back to what is in the file") to { work?.let { set(it.edit.clean(ready?.project?.durMs ?: 0)); fill() } },
            (t("📤 Отправить субтитры (SRT)", "📤 Share the subtitles (SRT)") to { srt() }).takeIf { work?.video == true },
            (t("🔄 Загрузить субтитры Яндекса заново", "🔄 Load the subtitles of Yandex again") to {
                if (subs.isEmpty()) fetch() else confirm(t("Загрузить заново?", "Load again?"), t("Ваши правки текста заменятся", "Your edits of the text will be replaced"), t("Загрузить", "Load")) { fetch() }
            }).takeIf { work?.video == true },
            (t("✏️ Открыть в полном редакторе", "✏️ Open in the full editor") to { studio() }).takeIf { work?.video == true },
            t("🧹 Освободить место", "🧹 Free up space") to { clean() }
        )
        Dlg(this).setTitle(t("Быстрый редактор", "Quick editor")).setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun clean() {
        val app = applicationContext
        Lumen.async({ TransStems.total(app) }, { err(it) }) { n ->
            if (n == 0L) return@async toast(t("Занятого места нет", "Nothing is taken"))
            confirm(t("Удалить дорожки редактора?", "Delete the sounds of the editor?"), t("Освободится ${n shr 20} МБ. Готовые видео останутся, а дорожки Lumen загрузит снова, когда понадобятся.",
                "Frees ${n shr 20} MB. The finished videos stay, and Lumen loads the sounds again when they are needed."), t("Удалить", "Delete"), danger = true) {
                if (BgTasks.running().any { it.key.startsWith("transedit:") || it.key.startsWith("transstems:") || it.key.startsWith(DubJob.PREFIX) }) return@confirm toast(t("Дождитесь конца работы в фоне", "Wait until the background work ends"))
                Lumen.async({ TransStems.clear(app) }, { err(it) }) { load(first = false) }
            }
        }
    }

    private fun saveLook() = prompt(t("Название шаблона", "Name of the template"), t("Например: мой канал", "For example: my channel")) { s ->
        val l = edit.look.copy(name = s).clean()
        if (l.name.isEmpty()) return@prompt
        val own = TransLooks.from(Lumen.prefs.getString("trans_looks", "").orEmpty()).filter { it.name != l.name }
        Lumen.prefs.edit().putString("trans_looks", TransLooks.json(own + l)).apply()
        toast(t("Шаблон сохранён", "The template is saved"))
    }

    private fun replace() = bottomSheet(t("Заменить везде", "Replace everywhere")) { dismiss ->
        val a = edit(t("Что", "What"))
        val b = edit(t("На что", "With what"))
        button(t("Заменить", "Replace"), primary = true) {
            val what = a.text.toString().trim()
            if (what.isEmpty()) return@button
            val n = subs.count { it.text.contains(what, ignoreCase = true) }
            dismiss()
            if (n > 0) change(subs.map { it.copy(text = it.text.replace(what, b.text.toString().trim(), ignoreCase = true).trim()) }.filter { it.text.isNotEmpty() })
            toast(t("Изменено фраз: $n", "Lines changed: $n"))
        }
    }

    private fun srt() {
        if (subs.isEmpty()) return toast(t("Субтитров пока нет", "No subtitles yet"))
        val s = TransSubs.srt(subs)
        val name = ReportKit.safeName(work?.head.orEmpty())
        Lumen.async({ ReportKit.shareFile(this, "$name.srt").also { it.writeText(s) } }, { err(it) }) { ReportKit.share(this, it, false, name, "application/x-subrip") }
    }

    private fun fetch() {
        val w = work ?: return
        BgTasks.run(applicationContext, "transsubs:${w.id}", t("Субтитры: ", "Subtitles: ") + w.head.take(40), BgTasks.reopen(this), { task ->
            DubJob.subs(w, { task.cancelled }) { s -> task.beat(); BgTasks.progress("transsubs:${w.id}", s) }.also { if (it.isNotEmpty()) TransDb.setSubs(w.id, TransSubs.json(it)) }
        }, { err(it) }) {
            if (isDestroyed) return@run
            if (it.isEmpty()) return@run toast(t("У Яндекса нет субтитров для этого видео", "Yandex has no subtitles for this video"))
            remember()
            subs = it
            live(edit.copy(subs = true))
            fill()
            makeBlocks()
        }
        toast(t("Загружаю, ход виден в уведомлении", "Loading, the progress is in the notification"))
    }

    /** Loads the separate sounds and the clean picture for the preview. */
    private fun prepare() {
        val w = work ?: return
        val app = applicationContext
        val key = "transstems:${w.edit.base}"
        if (BgTasks.has(key)) return toast(t("Уже загружаю", "Loading already"))
        TransActivity.askNotifications(this)
        BgTasks.run(app, key, t("Дорожки: ", "Sounds: ") + w.head.take(40), BgTasks.reopen(this), { task ->
            TransEditJob.prepare(app, w, { task.cancelled }) { s -> task.beat(); BgTasks.progress(key, s) }
        }, { err(it) }) { if (!isDestroyed) load(first = false) }
        toast(t("Загружаю, ход виден в уведомлении", "Loading, the progress is in the notification"))
    }

    private fun studio() {
        val r = ready ?: return
        val (s, e) = subs to edit
        BgTasks.run(applicationContext, "transfull:${r.work.id}", t("Открываю в редакторе", "Opening in the editor"), BgTasks.reopen(this), {
            val p = StudioEditStore.create(applicationContext, r.uri)
            File(StudioEditStore.dir(applicationContext, p.id), StudioEditStore.WORDS).writeText(StudioMix.wordsJson(TransSubs.words(s)))
            StudioEditStore.save(applicationContext, if (r.clean) p.copy(blocks = TransBurn.blocks(p, s, e)) else p)
            p.id
        }, { err(it) }) { StudioEditorActivity.openProject(this, it) }
        toast(t("Копирую видео в редактор…", "Copying the video to the editor…"))
    }

    private fun export() {
        val w = work ?: return
        val (s, e) = subs to edit
        if (e.subs && s.isEmpty() && w.video) return toast(t("Сначала загрузите субтитры или выключите их на вкладке «Стиль»", "Load the subtitles first or switch them off on the tab \"Style\""))
        if (e.under == 0 && e.gain == 0) return toast(t("Обе громкости на нуле", "Both volumes are zero"))
        val app = applicationContext
        val key = "transedit:${w.id}"
        if (BgTasks.has(key)) return toast(t("Этот файл уже собирается", "This file is being made already"))
        if (BgTasks.has("transstems:${w.edit.base}")) return toast(t("Дождитесь загрузки дорожек", "Wait until the sounds are loaded"))
        dirty = true
        keep()
        TransActivity.askNotifications(this)
        val name = t("Редактор: ", "Editor: ") + w.head.take(40)
        BgTasks.run(app, key, name, TransActivity.intent(app, TransActivity.GALLERY), { task ->
            try {
                TransEditJob.make(app, w, e, s, { task.cancelled }) { p -> task.beat(); BgTasks.progress(key, p) }
            } catch (x: Throwable) {
                if (x !is java.util.concurrent.CancellationException) TransDb.log("$name: ${x.message}", w.id, bad = true)
                throw x
            }
        }, { x ->
            if (x !is java.util.concurrent.CancellationException) DubJob.failed(app, name, x)
            if (!isDestroyed) err(x)
        }) { made -> DubJob.done(app, listOf(made), emptyList()); if (!isDestroyed) snack(t("Новый файл готов", "The new file is ready"), t("Галерея", "Gallery")) { startActivity(TransActivity.intent(this, TransActivity.GALLERY)) } }.ownReport = true
        toast(t("Собираю в фоне, ход виден в уведомлении", "Made in the background, the progress is in the notification"))
    }
}
