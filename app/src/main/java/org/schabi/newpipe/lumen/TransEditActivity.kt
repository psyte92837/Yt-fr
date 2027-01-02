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
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

/**
 * The quick editor of subtitles of a translated video: lines with their times, the look with templates, a live preview
 * over the picture; the result is a new file in the gallery. The original file is not changed.
 */
class TransEditActivity : LumenBase() {
    companion object {
        private const val STEP = 200L
        private const val UNDO = 50

        fun open(ctx: Context, work: Long) = ctx.startActivity(Intent(ctx, TransEditActivity::class.java).putExtra("id", work))
    }

    private var work: TransDb.Work? = null
    private var subs: List<TSub> = emptyList()
    private val undo = ArrayDeque<List<TSub>>()
    private var look = TLook("", "pod_clean", 0.85f)
    private var player: TransPlayer? = null
    private var list: RowList? = null
    private var project: EProject? = null
    private var blocks: List<EBlock> = emptyList()
    private var painter: StudioEditPainter? = null
    private var painterSize = 0 to 0
    private var styleBtn: TextView? = null
    private var current = -1
    private var dirty = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = Col(this)
        c.working(t("Открываю видео…", "Opening the video…"))
        page(t("Субтитры", "Subtitles"), c.root)
        val id = intent.getLongExtra("id", 0)
        Lumen.async({
            val w = TransDb.work(id) ?: error(t("Этого перевода уже нет", "This translation is gone"))
            val (vw, vh, ms) = size(w)
            w to EProject("quick", "", vw, vh, ms)
        }, { err(it) }) { (w, p) ->
            if (isDestroyed) return@async
            work = w
            project = p
            subs = TransSubs.from(w.subs)
            look = TLook("", w.opt.style, w.opt.subY).clean()
            build()
        }
    }

    private fun size(w: TransDb.Work): Triple<Int, Int, Long> {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(this, TransUi.uri(w))
            fun n(k: Int) = r.extractMetadata(k)?.toLongOrNull() ?: 0L
            val vw = n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            val vh = n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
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
        Lumen.async({ TransDb.setSubs(w.id, s) }, { L.w("trans", "subs: ${it.message}") }) { }
    }

    // ---------- screen ----------

    private fun build() {
        val w = work ?: return
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val pl = TransPlayer(this, if (resources.displayMetrics.heightPixels > resources.displayMetrics.widthPixels) 230 else 140)
        player = pl
        pl.open(TransUi.uri(w))
        pl.draw { canvas, cw, ch, ms -> paint(canvas, cw, ch, ms) }
        pl.onTick = ::follow
        box.addView(pl.view, LinearLayout.LayoutParams(-1, -2))
        val tools = Col(this).apply { root.setPadding(dp(16), 0, dp(16), 0) }
        styleBtn = chip(this, styleName(), true) { pickLook() }
        tools.add(chipScroller(this, listOf(
            styleBtn!!,
            chip(this, t("Выше", "Higher")) { move(-0.04f) }, chip(this, t("Ниже", "Lower")) { move(0.04f) },
            chip(this, t("Раньше", "Earlier")) { change(TransSubs.shift(subs, -STEP)) }, chip(this, t("Позже", "Later")) { change(TransSubs.shift(subs, STEP)) },
            chip(this, t("Отменить", "Undo")) { undo.removeLastOrNull()?.let { subs = it; changed() } ?: toast(t("Отменять нечего", "Nothing to undo")) }
        )), 4)
        box.addView(tools.root, LinearLayout.LayoutParams(-1, -2))
        if (subs.isEmpty()) {
            val c = Col(this)
            c.empty(t("Субтитров пока нет", "No subtitles yet"), t("Яндекс делает их из перевода. Это может занять несколько минут.", "Yandex makes them from the translation. It can take several minutes."),
                t("Загрузить субтитры", "Load the subtitles")) { fetch() }
            box.addView(c.root, LinearLayout.LayoutParams(-1, 0, 1f))
            list = null
        } else {
            val l = RowList(this) { i -> line(i.toInt()) }
            list = l
            box.addView(l.view, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val footer = LinearLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(btn(context, t("Сделать видео с субтитрами", "Make the video with subtitles"), primary = true) { export() }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        page(t("Субтитры", "Subtitles"), box, scroll = false, footer = footer, actions = listOf("⋮" to { menu() }))
        changed(first = true)
    }

    private fun styleName() = t("Вид: ", "Look: ") + TextStyles.of(look.style)?.let { if (I18n.ru) it.name else it.nameEn }.orEmpty()

    private fun paint(c: android.graphics.Canvas, w: Int, h: Int, ms: Long) {
        if (painter == null || painterSize != w to h) {
            painter?.close()
            val dir = File(cacheDir, "looks").also { it.mkdirs() }
            painter = StudioEditPainter(w, h, dir, TransSubs.words(subs), StudioPrefs.accent, StudioEditStore.styleDir(this))
            painterSize = w to h
        }
        painter?.draw(c, blocks.filter { ms >= it.startMs && ms < it.startMs + it.durMs }, ms)
    }

    private fun change(l: List<TSub>) {
        undo.addLast(subs)
        if (undo.size > UNDO) undo.removeFirst()
        subs = l
        dirty = true
        changed()
    }

    private fun changed(first: Boolean = false) {
        if (!first) dirty = true
        rows()
        makeBlocks()
    }

    private var made = 0

    /** Captions of hours of speech take a moment: away from the screen. */
    private fun makeBlocks() {
        val p = project ?: return
        val n = ++made
        val (s, l) = subs to look
        Lumen.async({ TransBurn.blocks(p, s, l.style, l.y) }, { err(it) }) {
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

    /** Marks the line being said. */
    private fun follow(ms: Long) {
        var i = subs.binarySearchBy(ms) { it.fromMs }
        if (i < 0) i = -i - 2
        if (i < 0 || ms >= subs[i].toMs) return
        if (i == current) return
        current = i
        rows()
        list?.scrollTo(i)
    }

    private fun move(d: Float) {
        look = look.copy(y = look.y + d).clean()
        makeBlocks()
    }

    private fun pickLook() = looks(this, look.style) {
        look = it.clean()
        styleBtn?.text = styleName()
        makeBlocks()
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
        val items = listOf<Pair<String, () -> Unit>>(
            t("⭐ Сохранить вид как шаблон", "⭐ Save the look as a template") to { saveLook() },
            t("🔍 Заменить слово везде", "🔍 Replace a word everywhere") to { replace() },
            t("📤 Отправить субтитры (SRT)", "📤 Share the subtitles (SRT)") to { srt() },
            t("🔄 Загрузить субтитры Яндекса заново", "🔄 Load the subtitles of Yandex again") to {
                if (subs.isEmpty()) fetch() else confirm(t("Загрузить заново?", "Load again?"), t("Ваши правки текста заменятся", "Your edits of the text will be replaced"), t("Загрузить", "Load")) { fetch() }
            },
            t("✏️ Открыть в полном редакторе", "✏️ Open in the full editor") to { full() }
        )
        Dlg(this).setTitle(t("Субтитры", "Subtitles")).setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun saveLook() = prompt(t("Название шаблона", "Name of the template"), t("Например: мой канал", "For example: my channel")) { s ->
        val l = look.copy(name = s).clean()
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
            subs = it
            player?.release()
            build()
        }
        toast(t("Загружаю, ход виден в уведомлении", "Loading, the progress is in the notification"))
    }

    private fun full() {
        val w = work ?: return
        val (s, l) = subs to look
        BgTasks.run(applicationContext, "transfull:${w.id}", t("Открываю в редакторе", "Opening in the editor"), BgTasks.reopen(this), {
            val p = StudioEditStore.create(applicationContext, TransUi.uri(w))
            File(StudioEditStore.dir(applicationContext, p.id), StudioEditStore.WORDS).writeText(StudioMix.wordsJson(TransSubs.words(s)))
            StudioEditStore.save(applicationContext, p.copy(blocks = TransBurn.blocks(p, s, l.style, l.y)))
            p.id
        }, { err(it) }) { StudioEditorActivity.openProject(this, it) }
        toast(t("Копирую видео в редактор…", "Copying the video to the editor…"))
    }

    private fun export() {
        val w = work ?: return
        if (subs.isEmpty()) return toast(t("Сначала загрузите субтитры", "Load the subtitles first"))
        keep()
        val app = applicationContext
        val (s, l) = subs to look
        val key = "transburn:${w.id}"
        if (BgTasks.has(key)) return toast(t("Это видео уже собирается", "This video is being made already"))
        TransActivity.askNotifications(this)
        val name = t("Видео с субтитрами: ", "Video with subtitles: ") + w.head.take(40)
        BgTasks.run(app, key, name, TransActivity.intent(app, TransActivity.GALLERY), { task ->
            val dir = File(File(app.externalCacheDir ?: app.cacheDir, "dub"), "burn_${w.id}_${System.currentTimeMillis()}").also { it.mkdirs() }
            try {
                BgTasks.progress(key, t("Открываю видео…", "Opening the video…"))
                val src = File(dir, "src.mp4")
                (app.contentResolver.openInputStream(TransUi.uri(w)) ?: error(t("Видео не открывается", "The video cannot be opened"))).use { i -> src.outputStream().use { i.copyTo(it, 1 shl 16) } }
                val out = File(dir, w.name.removeSuffix(".mp4") + "_sub.mp4")
                TransBurn.file(app, src, s, l.style, l.y, out, { task.cancelled }) { p -> task.beat(); BgTasks.progress(key, t("Рисую субтитры", "Drawing the subtitles") + " · $p") }
                BgTasks.checkpoint()
                TransDb.addDone(w, DubJob.save(app, out, true), out.name, out.length(), TransSubs.json(s))
                TransDb.log(t("Готово: ", "Done: ") + out.name, w.id)
            } catch (e: Throwable) {
                if (e !is java.util.concurrent.CancellationException) TransDb.log("$name: ${e.message}", w.id, bad = true)
                throw e
            } finally {
                dir.deleteRecursively()
            }
        }, { err(it) }) { if (!isDestroyed) snack(t("Видео с субтитрами готово", "The video with subtitles is ready"), t("Галерея", "Gallery")) { startActivity(TransActivity.intent(this, TransActivity.GALLERY)) } }
        toast(t("Собираю в фоне, ход виден в уведомлении", "Made in the background, the progress is in the notification"))
    }
}
