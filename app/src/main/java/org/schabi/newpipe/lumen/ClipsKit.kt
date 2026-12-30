/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.net.Uri
import android.view.View
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * What the Cuts of the Studio take from "🎬 Clips": the same prompts, manner and models of the voice, proofreading
 * limit and the author's own ending. Lumen Studio (without YouTube and the Cuts) has a stub with the same names.
 */
object ClipsKit {
    private val ru get() = Settings.lang == "ru"

    /**
     * Text models of the Clips asked in turn, as in "🎬 Clips": the model chosen for the Clips (or the one of "Clips"),
     * the author's own order and Lumen's spare ones; not the fast or smart model of the settings.
     */
    fun textModels(): List<String> = RemakePrefs.models(CutsPrefs.model.ifBlank { RemakePrefs.opt.model }, false)

    /** The author's own order of voice models, shared with "Clips". */
    val voiceOrder: List<String> get() = RemakePrefs.voiceOrder

    /** Ready prompts and the order of voice models are here (Lumen Studio has neither). */
    const val FULL = true

    /** The author's own order of voice models. */
    fun voiceModels(a: LumenBase, back: () -> Unit) = a.bottomSheet(t("🥇 Порядок моделей голоса", "🥇 Order of voice models"), onDismiss = back) { a.modelOrder(this, voice = true) { } }

    fun templates(a: LumenBase, typed: () -> String, onPick: (String) -> Unit) = a.templates(typed, onPick)

    /** Manner of the voice and own wishes with ⭐, kept in the settings of the Studio; [redo] — the voice has to be made again. */
    fun voiceManner(a: LumenBase, c: Col, redo: () -> Unit) {
        val tone = StudioPrefs.tone.takeIf { id -> VoiceTone.ALL.any { it.id == id } && id != VoiceTone.DEFAULT }.orEmpty()
        a.manner(c, ROptions(tone = tone, wish = StudioPrefs.geminiWish), false) { o ->
            val t = o.tone.ifBlank { VoiceTone.DEFAULT }
            val changed = t != StudioPrefs.tone
            StudioPrefs.tone = t
            StudioPrefs.geminiWish = o.wish
            if (changed) redo()
        }
    }

    /** Sound and words of every scene of a chunk, cut out of it ([sync] — the words found in the sound, null — by the pauses). */
    fun cut(says: List<String>, c: GeminiVoice.Chunk, pcm: ShortArray, rate: Int, spoken: List<String>, sync: VoiceSync.Synced?): List<Pair<ShortArray, List<SWord>>> =
        (if (sync != null) Remake.cut(sync, rate) else Remake.cut(says, c, pcm, rate, spoken)).map { it.pcm to it.words }

    /** [call] in at most [sec] seconds (0 — as long as it takes); null when it is late or fails. */
    fun <T : Any> limited(sec: Int, call: () -> T): T? {
        val owner = BgTasks.current()
        val f = FutureTask { BgTasks.adopt(owner); call() }
        Thread(f, "lumen-limited").apply { isDaemon = true; start() }
        val end = if (sec <= 0) Long.MAX_VALUE else System.currentTimeMillis() + sec * 1000L
        while (true) {
            if (owner?.cancelled == true) { f.cancel(true); throw CancellationException() }
            try {
                return f.get(300, TimeUnit.MILLISECONDS)
            } catch (_: java.util.concurrent.TimeoutException) {
                if (System.currentTimeMillis() > end) { f.cancel(true); L.w("studio", "no answer in $sec s, going on without it"); return null }
            } catch (e: java.util.concurrent.ExecutionException) {
                val c = e.cause ?: e
                if (c is CancellationException) throw c
                L.w("studio", "going on without it: ${c.message}")
                return null
            }
        }
    }

    // ---------- the author's own ending ----------

    fun setClip(ctx: Context, uri: Uri, name: String) = RemakePrefs.setClip(ctx, uri, name)

    val endingName: String get() = if (RemakePrefs.hasClip && CutsPrefs.ending in Remake.CLIP_PLACES)
        (if (RemakePrefs.clipIsImage) "🖼 " else "🎬 ") + RemakePrefs.clipName.take(30) + " · " + Remake.clipName(CutsPrefs.ending) else ""

    /** Glues the author's clip into a built video; tells where it went and how long it is. null — nothing to glue. */
    fun ending(ctx: Context): ((File, (String) -> Unit) -> Pair<Long, Long>)? {
        val place = CutsPrefs.ending
        if (!RemakePrefs.hasClip || place !in Remake.CLIP_PLACES) return null
        val o = RemakePrefs.opt
        return { f, say ->
            say(t("Вклеиваю вашу концовку…", "Gluing in your clip…"))
            val p0 = StudioEditStore.create(ctx, f, emptyList())
            val out = File(f.parentFile, f.nameWithoutExtension + "_glued.mp4")
            try {
                val d = StudioEditStore.dir(ctx, p0.id)
                val clip = File(d, Remake.CLIP_FILE)
                RemakePrefs.clipFile.copyTo(clip, overwrite = true)
                val len = StudioEditRender.probe(clip).durMs
                val p = Remake.withClip(p0, emptyList(), len, place, CutsPrefs.endingAt, o.clipTrans, o.clipTransMs)
                StudioEditRender.render(p, d, emptyList(), StudioPrefs.accent, StudioEditStore.styleDir(ctx), out, maxOf(p.w, p.h), { StudioJob.cancel }) {
                    say(t("Вклеиваю концовку: ", "Gluing the clip: ") + it)
                }
                out.copyTo(f, overwrite = true)
                val at = when (place) { "start" -> 0L; "at" -> CutsPrefs.endingAt.coerceIn(0, p0.durMs); else -> p0.durMs }
                at to len
            } finally {
                out.delete()
                StudioEditStore.delete(ctx, p0.id)
            }
        }
    }

    // ---------- ⚙ ----------

    /** Settings of the Cuts in the look of those of "Clips"; [pick] opens the choice of the ending, [back] redraws the screen. */
    fun settings(a: LumenBase, pick: () -> Unit, back: () -> Unit) = a.bottomSheet(t("⚙ Настройки: клипы", "⚙ Settings: cuts"), onDismiss = back) { dismiss ->
        muted(t("Порядок моделей, концовка и её переход — общие с разделом «Ролики». Остальное — только для клипов.", "The order of models, the ending and its transition are shared with \"Clips\". The rest is only for the cuts."))
        val byOne = Col(ctx, 0)
        val cur = CutsPrefs.model.ifBlank { RemakePrefs.opt.model }
        byOne.spinner(t("Модель Gemini клипов: текст, голоса героев, подбор кадров (дальше — ваш порядок и запасные, как в «Роликах»)", "Gemini model of the clips: the text, the voices of the heroes, the footage (then your order and the spare ones, as in \"Clips\")"),
            Remake.MODELS.map { it.first to if (ru) it.second else it.third }.let { l -> if (l.any { it.first == cur }) l else l + (cur to cur) }, cur) { CutsPrefs.model = it }
        add(byOne.root, 0)
        a.modelOrder(this) { byOne.root.visibility = if (it) View.GONE else View.VISIBLE }

        h2(t("🎯 Подбор видеоряда", "🎯 Footage by the meaning"))
        spinner(t("Насколько строго подбирать", "How strict to be"), listOf(30 to t("Мягко: подойдёт и общая тема", "Loose: the general topic is enough"),
            50 to t("Обычно", "Normal"), 70 to t("Строго: в кадре именно то, о чём речь", "Strict: exactly what is said is in the picture")), CutsPrefs.fit) { CutsPrefs.fit = it }
        check(t("Не брать кадры с крупным текстом и титрами", "Skip shots with big text and titles"), CutsPrefs.noText) { CutsPrefs.noText = it }

        h2(t("✍ Вычитка", "✍ Proofreading"))
        val proofCol = Col(ctx, 0)
        add(segBar(ctx, listOf(t("Включена", "On"), t("Выключена совсем", "Off completely")), if (CutsPrefs.proof) 0 else 1) {
            CutsPrefs.proof = it == 0
            proofCol.root.visibility = if (CutsPrefs.proof) View.VISIBLE else View.GONE
        }, 4)
        muted(t("Второй запрос к ИИ после написания текста. Ваш готовый текст не трогает.", "A second request to the AI after the text is written. Your ready text is not touched."))
        add(proofCol.root, 0)
        proofCol.root.visibility = if (CutsPrefs.proof) View.VISIBLE else View.GONE
        proofCol.spinner(t("Вычитка: ждать не дольше", "Proofreading: wait no longer than"), Remake.PROOF_LIMITS.map { sec ->
            sec to if (sec == 0) t("без ограничения", "no limit") else t("$sec с", "$sec s") }, CutsPrefs.proofSec) { CutsPrefs.proofSec = it }

        a.modelOrder(this, voice = true) { }

        h2(t("🎞 Мой ролик: концовка или заставка", "🎞 My clip: outro or intro"))
        if (RemakePrefs.hasClip) {
            p((if (RemakePrefs.clipIsImage) "🖼 " else "🎬 ") + RemakePrefs.clipName + " · " + StudioEdit.clock(RemakePrefs.clipMs), 14f)
            val at = edit(t("В какой момент: 0:15 или 15", "At what moment: 0:15 or 15"), if (CutsPrefs.endingAt > 0) StudioCuts.stamp(CutsPrefs.endingAt) else "")
            at.addTextChangedListener(typing { s -> StudioCuts.parseTime(s)?.let { CutsPrefs.endingAt = it } })
            at.visibility = if (CutsPrefs.ending == "at") View.VISIBLE else View.GONE
            spinner(t("Куда вклеивать", "Where to glue it in"), listOf("end" to t("В конец", "At the end"), "start" to t("В начало", "At the start"), "at" to t("В момент…", "At a moment…"),
                "" to t("Не вставлять", "Do not insert")), CutsPrefs.ending) { CutsPrefs.ending = it; at.visibility = if (it == "at") View.VISIBLE else View.GONE }
            val tr = btn(ctx, transLabel(RemakePrefs.opt.clipTrans), style = BtnStyle.OUTLINED) {}
            add(text(ctx, t("Переход", "Transition"), 14f, bold = true), 12)
            add(tr, 4)
            tr.setOnClickListener { a.transSheet(RemakePrefs.opt.clipTrans) { id -> RemakePrefs.opt = RemakePrefs.opt.copy(clipTrans = id); tr.text = transLabel(id) } }
            spinner(t("Длительность перехода", "Length of the transition"), EditColor.TRANS_MS.map { it to StudioEdit.secs(it) + t(" с", " s") },
                EditColor.TRANS_MS.firstOrNull { it == RemakePrefs.opt.clipTransMs } ?: EditColor.DEFAULT_TRANS_MS) { RemakePrefs.opt = RemakePrefs.opt.copy(clipTransMs = it) }
            button(t("Заменить…", "Replace…"), style = BtnStyle.TONAL) { dismiss(); pick() }
        } else {
            muted(t("Ваше видео или картинка (логотип, QR-код) само вклеится в готовый ролик с выбранным переходом.", "Your video or picture (a logo, a QR code) is glued into the finished video with the chosen transition."))
            button(t("＋ Выбрать видео или картинку…", "＋ Pick a video or picture…"), style = BtnStyle.TONAL) { dismiss(); pick() }
        }

        a.promptEditor(this, t("Промпт поиска видео", "The prompt of the search"), StudioFootage.QUERIES, t("{phrases} — фразы озвучки, {wish} — ваше пожелание к видеоряду.", "{phrases} — the phrases of the voice-over, {wish} — your wish for the footage."))
        a.promptEditor(this, t("Промпт таймингов: какие секунды подходят", "The prompt of the timings"), StudioFootage.WATCH,
            t("Gemini смотрит каждое видео с этим заданием. {phrases} — фразы, {shots} — сколько планов на фразу, {lang} — язык, {wish} — пожелание.", "Gemini watches every video with this task. {phrases}, {shots} per phrase, {lang}, {wish}."))
        a.promptEditor(this, t("Промпт текста: короткий ролик", "The prompt of the text: a short video"), "studio_script", t("{topic} — ваш запрос, {seconds} и {words} — длина, {lang} — язык.", "{topic} — your request, {seconds} and {words} — the length, {lang}."))
        a.promptEditor(this, t("Промпт текста: длинный ролик", "The prompt of the text: a long video"), "studio_script_video", t("Для кадра 16:9 и 1:1. Поля те же.", "For 16:9 and 1:1. The same fields."))
    }
}
