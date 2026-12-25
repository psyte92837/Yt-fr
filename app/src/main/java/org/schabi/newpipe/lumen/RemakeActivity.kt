/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "🎬 Create a video from this one": a link, a prompt (own or one of [RemakeTemplates]) and the choices → [RemakeJob]
 * makes the video in the background. Below — the history: every video with its plan, the prompt that was sent, a quick
 * editor (blurred areas, sound of the original, subtitles, the author's clip) and "again". Settings of the feature: ⚙.
 */
class RemakeActivity : LumenBase() {
    companion object {
        private const val REQ_CLIP = 7461
        private const val MANNER = "Как подать:"
        /** The link of [start] for a batch: the ticked videos go instead. */
        private const val BATCH = "batch"
        private const val TAB_MINE = 2
        const val TAB_TOPICS = 3
        const val TAB_NEWS = 4
        /** The tabs as they stand in the bar. */
        private val TABS = listOf(0, 1, TAB_TOPICS, TAB_NEWS, TAB_MINE)

        fun intent(ctx: Context, item: String = ""): Intent = Intent(ctx, RemakeActivity::class.java).apply { if (item.isNotEmpty()) putExtra("item", item) }

        fun open(ctx: Context, url: String = "") = ctx.startActivity(newIntent(ctx, url))
        fun newIntent(ctx: Context, url: String): Intent = intent(ctx).apply { if (url.isNotBlank()) putExtra("url", url) }
    }

    private var url = ""
    private var opt = ROptions()
    /** Text of every variant ([ROptions.mode]). */
    private val drafts = HashMap<String, String>()
    private var prompt: String
        get() = drafts.getOrPut(opt.mode) { RemakePrefs.draft(opt.mode) }
        set(v) { drafts[opt.mode] = v }

    /** The video of the history being looked at, "" = the main screen. */
    private var shown = ""
    private val topics by lazy { RemakeTopicsUi(this) }
    private val news by lazy { RemakeNewsUi(this) }

    /** Tab of the section: 0 — a new video, 1 — a batch, 2 — the ones made before, 3 — themes. */
    private var tab = 0
    /** The batch tab: the prompt for Gemini and a link to a similar video. */
    private var batchReq: String
        get() = Lumen.prefs.getString("remake_batch_req", "") ?: ""
        set(v) = Lumen.prefs.edit().putString("remake_batch_req", v).apply()
    private var batchSrc: String
        get() = Lumen.prefs.getString("remake_batch_src", "") ?: ""
        set(v) = Lumen.prefs.edit().putString("remake_batch_src", v).apply()
    private var batchEdit: EditText? = null
    private var batchCount: Int
        get() = Lumen.prefs.getInt("remake_batch_count", RemakeFind.COUNT)
        set(v) = Lumen.prefs.edit().putInt("remake_batch_count", v).apply()
    private var batchMax: Int
        get() = Lumen.prefs.getInt("remake_batch_max", RemakeFind.MAX_SEC)
        set(v) = Lumen.prefs.edit().putInt("remake_batch_max", v).apply()
    /** The button that makes the ticked videos: its text follows the ticks. */
    private var makeBtn: TextView? = null
    /** The "skip the proofreading" button is on the screen. */
    private var proofShown = false
    /** Areas being edited (quick editor), null = closed. */
    private var areas: MutableList<RArea>? = null
    private var picked = -1
    private var edited = ROptions()
    private var atMs = 0L
    private var frameJob = 0
    private var status: Pair<String, TextView>? = null
    private var hadTasks = 0
    private var promptEdit: EditText? = null
    private var clipDone: (() -> Unit)? = null

    private val ru get() = Settings.lang == "ru"

    private val watcher: () -> Unit = {
        if (!isDestroyed) {
            val n = BgTasks.running().count { it.key.startsWith(RemakeJob.PREFIX) }
            status?.let { (id, tv) -> RemakeJob.task(id)?.message?.takeIf { it.isNotBlank() }?.let { tv.text = it } }
            // a video is ready or failed, or its proofreading started or ended: show it (not while something is being edited or typed)
            val pf = shown.isNotEmpty() && RemakeJob.proofing(shown)
            if (n != hadTasks || pf != proofShown) {
                hadTasks = n
                proofShown = pf
                if (areas == null && openSheetsNone()) keepTyped { render() }
            }
        }
    }

    private fun openSheetsNone() = canSnack()

    private fun keepTyped(f: () -> Unit) {
        promptEdit?.let { prompt = it.text.toString() }
        batchEdit?.let { batchReq = it.text.toString() }
        f()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        url = savedInstanceState?.getString("url").orEmpty()
        tab = savedInstanceState?.getInt("tab") ?: 0
        opt = RemakePrefs.opt
        hadTasks = BgTasks.running().count { it.key.startsWith(RemakeJob.PREFIX) }
        BgTasks.watchers += watcher
        take(intent)
        render()
    }

    override fun onResume() {
        super.onResume()
        RemakeTopics.schedule(this)
        // the line goes on after a restart of the app
        RemakeBatch.kick(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("url", url)
        outState.putInt("tab", tab)
    }

    override fun onPause() {
        promptEdit?.let { prompt = it.text.toString() }
        drafts.forEach { (m, s) -> RemakePrefs.setDraft(m, s) }
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        promptEdit?.let { prompt = it.text.toString() }
        take(intent)
        render()
    }

    private fun take(i: Intent) {
        i.getStringExtra("url")?.let { YtLink.extractUrl(it) ?: it }?.takeIf { it.isNotBlank() }?.let { url = it; shown = ""; areas = null; tab = 0 }
        i.getIntExtra("tab", -1).takeIf { it in TABS }?.let { tab = it; shown = ""; areas = null }
        i.getStringExtra("item")?.let { shown = it; areas = null }
    }

    override fun onDestroy() {
        BgTasks.watchers -= watcher
        player?.release()
        player = null
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            areas != null -> { areas = null; render() }
            shown.isNotEmpty() -> { shown = ""; render() }
            tab == TAB_TOPICS && topics.open.isNotEmpty() -> { topics.open = ""; render() }
            tab == TAB_NEWS && news.open.isNotEmpty() -> { news.open = ""; render() }
            else -> {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
        }
    }

    private fun render() {
        status = null
        promptEdit = null
        batchEdit = null
        makeBtn = null
        val i = if (shown.isEmpty()) null else RemakeJob.get(shown)
        when {
            i != null && areas != null -> editor(i)
            i != null -> details(i)
            else -> { shown = ""; areas = null; main() }
        }
    }

    // ---------- main screen ----------

    private fun main() {
        val c = Col(this)
        val made = RemakeJob.list().size
        c.add(segBar(this, listOf(t("＋ Ролик", "＋ Video"), t("Пачка", "Batch"), t("Темы", "Themes"), t("Новости", "News"), t("Мои", "Mine") + if (made > 0) " · $made" else ""), TABS.indexOf(tab)) { keepTyped { tab = TABS[it]; render() } }, 0)
        when (tab) {
            TAB_TOPICS -> topics.main(c)
            TAB_NEWS -> news.main(c)
            2 -> { queueCard(c); history(c) }
            1 -> batch(c)
            else -> form(c)
        }
        page(t("🎬 Ролики", "🎬 Clips"), c.root, actions = listOf("🐞" to { RemakeLog.share(this, null) }, "⚙" to { settings() }), keepScroll = true)
    }

    // ---------- for the themes tab ----------

    internal fun redraw() = keepTyped { render() }
    internal fun follow(id: String, tv: TextView) { status = id to tv }
    internal fun toMine() { tab = TAB_MINE; redraw() }
    internal fun askNotes() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            runCatching { requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1) }
    }

    /** The form of a video; [batch] — the same for every ticked video of a batch, without a link. */
    private fun form(c: Col, batch: Boolean = false) {
        if (!batch) c.muted(t("Gemini смотрит ролик по ссылке и пишет реплики по смыслу каждого кадра с таймкодами. Lumen озвучивает их, ставит субтитры и собирает новый ролик.",
            "Gemini watches the video by its link and writes lines by the meaning of every shot with timecodes. Lumen voices them, puts the subtitles and builds a new video."))
        c.card {
            if (batch) {
                h2(t("3. Что озвучить — одно для всех", "3. What to say — the same for all"))
                muted(t("Промпт, язык и настройки общие, а реплики и озвучка у каждого ролика свои: Gemini смотрит каждое видео отдельно.",
                    "The prompt, language and choices are shared; every video gets its own lines and voice: Gemini watches each one."))
            } else {
                h2(t("1. Видео", "1. Video"))
                val u = edit(t("Ссылка на видео YouTube", "YouTube video link"), url)
                u.addTextChangedListener(changed { url = it.trim() })
                YtQuery.videoIdFromUrl(url)?.let { id -> RemakeUsed.marks().let { m -> if (m.of(id) == RMark.USED) muted("✅ " + t("Это видео вы уже озвучивали", "You have already voiced this video") + usedDay(m.at(id))) } }
                h2(t("2. Что озвучить", "2. What to say"))
            }
            fun mode(m: String) = keepTyped { opt = opt.copy(mode = m); RemakePrefs.opt = opt; render() }
            val own = opt.mode != Remake.BY_VIDEO
            add(segBar(ctx, listOf(t("🎞 По смыслу видео", "🎞 By the video"), t("✍ Свой контент", "✍ My content")), if (own) 1 else 0) { mode(if (it == 0) Remake.BY_VIDEO else Remake.BY_TEXT) }, 4)
            if (own) add(segBar(ctx, listOf(t("Готовый текст", "Ready text"), t("По промпту", "By a prompt")), if (opt.mode == Remake.BY_TEXT) 0 else 1) { mode(if (it == 0) Remake.BY_TEXT else Remake.BY_TOPIC) }, 8)
            muted(when (opt.mode) {
                Remake.BY_TEXT -> t("Ваш текст прозвучит слово в слово: Gemini только разложит фразы по подходящим кадрам. Если выбрать другой язык, текст будет переведён.",
                    "Your text is said word for word: Gemini only lays the phrases over fitting shots. Choose another language and it is translated.")
                Remake.BY_TOPIC -> t("Напишите, о чём рассказать. Gemini напишет текст на вашу тему, а видео станет картинкой под него.",
                    "Write what to tell about. Gemini writes the text on your topic, and the video becomes the picture under it.")
                else -> t("Текст рождается из самого видео. Промпт задаёт жанр и тон, его можно не писать.", "The text comes from the video itself. The prompt sets the genre and tone and may be left empty.")
            })
            val e = edit(when (opt.mode) {
                Remake.BY_TEXT -> t("Вставьте свой текст", "Paste your text")
                Remake.BY_TOPIC -> t("Например: расскажи про мои курсы английского для взрослых: занятия вечером, первый урок бесплатно, запись в Telegram", "For example: tell about my evening English courses for adults, the first lesson is free, sign up in Telegram")
                else -> t("Например: озвучить с субтитрами по смыслу на татарском для рекламного ролика по теме", "For example: voice with subtitles by meaning, as an ad on the topic")
            }, prompt, multiline = true)
            e.minLines = if (opt.mode == Remake.BY_TEXT) 6 else 3
            promptEdit = e
            if (opt.mode == Remake.BY_TEXT) {
                val len = add(text(ctx, "", 13f, color = Palette.MUTED), 4)
                fun count(s: String) { len.text = if (s.isBlank()) "" else t("≈ ${StudioEdit.clock(Remake.speechMs(s))} речи · ${s.trim().length} знаков", "≈ ${StudioEdit.clock(Remake.speechMs(s))} of speech · ${s.trim().length} characters") }
                count(prompt)
                e.addTextChangedListener(changed { prompt = it; count(it) })
                check(t("Сократить, если не помещается в видео", "Shorten when it does not fit the video"), opt.fit) { opt = opt.copy(fit = it); RemakePrefs.opt = opt }
            } else {
                e.addTextChangedListener(changed { prompt = it })
                button(if (own) t("📚 Добавить подачу из 100 промптов", "📚 Add a manner from 100 prompts") else t("📚 100 готовых промптов", "📚 100 ready prompts"), style = BtnStyle.TONAL) { templates() }
                h2(t("Текст в конце", "Text at the end"))
                muted(t("Прозвучит последним, после текста Gemini, слово в слово — вместе с ним уйдёт на озвучку и в субтитры. Например: «Подписывайтесь на канал!» или «Ссылка на товар в описании». Пусто — без концовки.",
                    "Said last, after Gemini's text, word for word — voiced and subtitled with it. E.g. \"Subscribe to the channel!\" or \"The link to the product is in the description\". Empty — no ending."))
                val tl = edit(t("Призыв в конце (необязательно)", "Call at the end (optional)"), opt.tail, multiline = true)
                tl.addTextChangedListener(changed { s -> opt = opt.copy(tail = s.trim()); RemakePrefs.opt = opt })
                val sugg = listOf(t("Подписывайтесь на канал!", "Subscribe to the channel!"), t("Ставьте лайк и подписывайтесь!", "Like and subscribe!"),
                    t("Ссылка на товар — в описании.", "The link to the product is in the description."), t("Пишите в комментариях, что думаете!", "Tell us what you think in the comments!"))
                add(choiceChips(ctx, sugg.map { it to it }, "") { s -> tl.setText(s) }, 4)
            }
        }
        c.card {
            h2(if (batch) t("4. Как", "4. How") else t("3. Как", "3. How"))
            options(opt, full = true) { opt = it.copy(tail = opt.tail); RemakePrefs.opt = opt }
        }
        if (batch) makeBtn = c.button(makeLabel(), primary = true) { start(true) } as? TextView
        else c.button(t("🎬 Создать ролик", "🎬 Create the video"), primary = true) { start() }
    }

    internal fun changed(f: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = f(s?.toString().orEmpty())
    }

    private fun langs() = Remake.LANGS.map { it.first to if (ru) it.second else it.third }

    /** The choices of a video; [full] — those that need a new analysis or voice too. */
    internal fun Col.options(start: ROptions, full: Boolean, section: Boolean = true, onChange: (ROptions) -> Unit) {
        var o = start
        fun set(n: ROptions) { o = n; onChange(n) }
        if (full) {
            spinner(t("Язык озвучки и субтитров", "Language of the voice and subtitles"), langs(), o.lang) { set(o.copy(lang = it)) }
            spinner(t("Качество", "Quality"), Bite.QUALITIES.map { it to Bite.videoLabel(it) }, o.quality) { set(o.copy(quality = it)) }
        }
        check(t("🎙 Озвучка", "🎙 Voice-over"), o.voice) { set(o.copy(voice = it)) }
        if (full) spinner(t("Голос", "Voice"), GeminiVoice.VOICES.map { it.name to voiceLabel(it) }, o.voiceName) { set(o.copy(voiceName = it)) }
        if (full) manner(o, true) { set(o.copy(tone = it.tone, wish = it.wish)) }
        if (full && section) check(t("✍ Вычитка текста вторым запросом", "✍ Proofread the text with a second request"), o.proof) { set(o.copy(proof = it)) }
        if (o.voice || full) spinner(t("Ускорять озвучку, чтобы фраза уложилась в свой кадр", "Speed the voice up so a line fits its shot"), tempoChoices(), o.maxTempo.toString()) {
            set(o.copy(maxTempo = it.toDoubleOrNull() ?: Remake.TEMPO))
        }
        val lvl = add(text(ctx, "", 14f, bold = true), 12)
        fun show(v: Int) { lvl.text = t("Звук и музыка оригинала: ", "Original sound and music: ") + if (v == 0) t("выключены", "off") else "$v%" }
        show(o.original)
        add(bar(100, o.original, lvl.text.toString()) { v, up -> show(v); if (up) set(o.copy(original = v)) }, 4)
        spinner(t("Субтитры", "Subtitles"), listOf("voice" to t("На языке озвучки", "In the voice language"), "tr" to if (ru) "Перевод на русский" else "English translation", "" to t("Без субтитров", "None")), o.subs) { set(o.copy(subs = it)) }
        val styleBtn = btn(ctx, styleLabel(o.style), style = BtnStyle.OUTLINED) {}
        styleBtn.setOnClickListener {
            TplPicker.texts(this@RemakeActivity, cacheDir, StudioEditStore.styleDir(this@RemakeActivity), o.style) { s -> set(o.copy(style = s.id)); styleBtn.text = styleLabel(s.id) }
        }
        add(styleBtn, 8)
        spinner(t("Место субтитров", "Place of the subtitles"), listOf(0.2f to t("Сверху", "Top"), 0.5f to t("По центру", "Middle"), 0.76f to t("Снизу", "Bottom"), 0.88f to t("У края", "Edge")),
            listOf(0.2f, 0.5f, 0.76f, 0.88f).minByOrNull { kotlin.math.abs(it - o.subY) }!!) { set(o.copy(subY = it)) }
        if (RemakePrefs.hasClip) {
            val time = EditText(ctx)
            spinner(t("Мой ролик «", "My clip \"") + RemakePrefs.clipName.take(24) + "»", places() + ("" to t("Не вставлять", "Do not insert")), o.clip) {
                set(o.copy(clip = it))
                time.visibility = if (it == "at") View.VISIBLE else View.GONE
            }
            time.hint = t("В какой момент: 0:15 или 15", "At what moment: 0:15 or 15")
            time.setTextColor(Palette.ON_SURFACE)
            time.setHintTextColor(Palette.MUTED)
            if (o.clipAtMs > 0) time.setText(StudioCuts.stamp(o.clipAtMs))
            time.addTextChangedListener(changed { s -> StudioCuts.parseTime(s)?.let { set(o.copy(clipAtMs = it)) } })
            time.visibility = if (o.clip == "at") View.VISIBLE else View.GONE
            add(time, 4)
        }
    }

    /** Manner of the voice: a ready one, Gemini's choice ([auto]) and the author's own words, which can be kept in ⭐. */
    private fun Col.manner(start: ROptions, auto: Boolean, onChange: (ROptions) -> Unit) {
        var o = start
        fun set(n: ROptions) { o = n; onChange(n) }
        spinner(t("Манера голоса", "Manner of the voice"), listOf("" to t("Без пожеланий (как читает голос)", "None (as the voice reads)")) +
            (if (auto) listOf(Remake.TONE_AUTO to t("✨ Авто: Gemini подберёт под текст", "✨ Auto: Gemini picks it for the text")) else emptyList()) +
            VoiceTone.ALL.map { it.id to VoiceTone.label(it, ru) }, if (!auto && o.tone == Remake.TONE_AUTO) "" else o.tone) { set(o.copy(tone = it)) }
        val w = edit(t("Свои пожелания: паузу перед ценой, в конце с улыбкой", "Your own wishes: a pause before the price, a smile at the end"), o.wish, multiline = true)
        w.addTextChangedListener(changed { s -> set(o.copy(wish = s.trim())) })
        row(
            btn(ctx, t("⭐ Мои", "⭐ Mine"), style = BtnStyle.TEXT) {
                val l = myWishes
                if (l.isEmpty()) toast(t("Пока пусто: напишите пожелание и нажмите «Сохранить»", "Empty so far: write a wish and tap Save"))
                else android.app.AlertDialog.Builder(ctx).setTitle(t("⭐ Мои пожелания", "⭐ My wishes")).setItems(l.toTypedArray()) { _, k -> w.setText(l[k]) }.setNegativeButton(t("Отмена", "Cancel"), null).show()
            },
            btn(ctx, t("＋ Сохранить", "＋ Save"), style = BtnStyle.TEXT) {
                val s = w.text.toString().trim()
                if (s.isEmpty()) toast(t("Напишите пожелание", "Write a wish")) else { myWishes = (listOf(s) + myWishes).distinct().take(50); toast(t("Сохранено в «⭐ Мои»", "Saved to ⭐ Mine")) }
            },
            btn(ctx, t("🗑 Из «Мои»", "🗑 From Mine"), style = BtnStyle.TEXT) {
                val s = w.text.toString().trim()
                if (s in myWishes) { myWishes = myWishes - s; toast(t("Убрано", "Removed")) } else toast(t("Такого пожелания в «Мои» нет", "There is no such wish in Mine"))
            }
        )
        muted(t("Пожелания выполняют сильная 3.8 Flash и запасная 3.1 Flash. Слабая 3.8 Flash Lite зачитывает их вслух, поэтому ей они не отправляются. Точную скорость словами не задать.",
            "The strong 3.8 Flash and the spare 3.1 Flash follow the wishes. The weak 3.8 Flash Lite reads them aloud, so it does not get them. Words cannot set the exact speed."))
    }

    private var myWishes: List<String>
        get() = runCatching { org.json.JSONArray(Lumen.prefs.getString("remake_my_wishes", "[]")).let { a -> (0 until a.length()).map { a.optString(it) } } }.getOrDefault(emptyList())
        set(v) = Lumen.prefs.edit().putString("remake_my_wishes", org.json.JSONArray(v).toString()).apply()

    private fun places() = listOf("end" to t("В конец", "At the end"), "start" to t("В начало", "At the start"), "at" to t("В момент…", "At a moment…"))
    private fun voiceLabel(v: GeminiVoice.Voice) = v.name + " · " + (if (v.female) t("жен.", "f.") else t("муж.", "m.")) + " · " + if (ru) v.ru else v.en
    private fun styleLabel(id: String) = t("🎨 Стиль субтитров: ", "🎨 Subtitle style: ") + (TextStyles.of(id)?.let { TextStyles.name(it, ru) } ?: "—")

    private fun bar(top: Int, value: Int, label: String, onMove: (Int, Boolean) -> Unit) = SeekBar(this).apply {
        max = top
        progress = value.coerceIn(0, top)
        contentDescription = label
        minimumHeight = dp(48)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) onMove(p, false) }
            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = onMove(s.progress, true)
        })
    }

    private fun start(batch: Boolean = false) {
        val text = promptEdit?.text?.toString()?.trim().orEmpty()
        prompt = text
        val link0 = YtLink.extractUrl(url) ?: url
        if (!batch && YtQuery.videoIdFromUrl(link0) == null) return toast(t("Вставьте ссылку на видео YouTube", "Paste a YouTube video link"))
        val link = if (batch) BATCH else link0
        if (text.none { it.isLetterOrDigit() }) return when (opt.mode) {
            Remake.BY_TEXT -> toast(t("Вставьте свой текст", "Paste your text"))
            Remake.BY_TOPIC -> toast(t("Напишите, о чём рассказать", "Write what to tell about"))
            else -> launch(link, Remake.PLAIN)
        }
        // brackets of a ready text are the author's own
        val blanks = if (opt.mode == Remake.BY_TEXT) emptyList() else RemakeTemplates.blanks(text)
        if (blanks.isNotEmpty()) {
            android.app.AlertDialog.Builder(this).setTitle(t("Заполнить поля?", "Fill in the fields?"))
                .setMessage(t("В промпте остались места в скобках: ", "The prompt still has places in brackets: ") + blanks.joinToString(", ") + t(". Без них Gemini напишет в общих словах.", ". Without them Gemini will stay general."))
                .setPositiveButton(t("Заполню", "I'll fill them"), null)
                .setNegativeButton(t("Создать так", "Create as is")) { _, _ ->
                    launch(link, text.replace(Regex("\\s*\\[[^\\[\\]]{2,60}]"), "").replace(Regex("\\s+([.,:;])"), "$1").trim())
                }.show()
            return
        }
        launch(link, text)
    }

    private fun launch(link: String, text: String) {
        if (link == BATCH) return launchBatch(text)
        RemakePrefs.setDraft(opt.mode, prompt)
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            runCatching { requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1) }
        }
        tab = 2 // Back from the new video leads to the list
        shown = RemakeJob.create(this, link, text, opt, ::ended).id
        render()
    }

    private fun ended(i: RItem?, e: Throwable?) {
        if (isDestroyed) return
        if (areas == null && openSheetsNone()) keepTyped { render() }
        if (i != null) toast(t("Ролик готов", "The video is ready"))
        else if (e != null && e !is java.util.concurrent.CancellationException) toast((e.message ?: e.javaClass.simpleName).take(200))
    }

    // ---------- templates ----------

    /** [onPick] gets the text instead of the field of the form. */
    internal fun templates(onPick: ((String) -> Unit)? = null) = bottomSheet(t("📚 Готовые промпты", "📚 Ready prompts")) { dismiss ->
        muted(t("Нажмите — текст попадёт в поле, там его можно поправить. Язык выбирается отдельно. [В скобках] — то, что нужно вписать.",
            "Tap — the text goes to the field, where you can change it. The language is chosen apart. [Brackets] — what you have to fill in."))
        var mine = myTemplates
        val groups = listOf(RemakeTemplates.MINE_GROUP) + RemakeTemplates.GROUPS
        var group = Lumen.prefs.getString("remake_tpl_group", null)?.takeIf { g -> groups.any { it.id == g } }
            ?: if (mine.isNotEmpty()) RemakeTemplates.MINE else RemakeTemplates.GROUPS.first().id
        if (onPick == null) button(t("＋ Сохранить текущий промпт в «Мои»", "＋ Save the current prompt to Mine"), style = BtnStyle.TONAL) {
            val cur = promptEdit?.text?.toString()?.trim().orEmpty()
            if (cur.none { it.isLetterOrDigit() }) return@button toast(t("Сначала напишите промпт в поле", "Write a prompt in the field first"))
            val name = EditText(ctx).apply { hint = t("Название шаблона", "Template name"); setText(cur.lineSequence().first().take(40)) }
            android.app.AlertDialog.Builder(ctx).setTitle(t("Сохранить шаблон", "Save the template")).setView(name)
                .setPositiveButton(t("Сохранить", "Save")) { _, _ ->
                    myTemplates = RemakeTemplates.addMine(myTemplates, name.text.toString(), cur, "m" + System.currentTimeMillis())
                    Lumen.prefs.edit().putString("remake_tpl_group", RemakeTemplates.MINE).apply()
                    toast(t("Сохранено в «⭐ Мои»", "Saved to ⭐ Mine"))
                    dismiss()
                }.setNegativeButton(t("Отмена", "Cancel"), null).show()
        }
        val q = edit(t("🔍 Поиск: реклама, шутка, новости…", "🔍 Search: ad, joke, news…"))
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            box.removeAllViews()
            val query = q.text.toString().trim()
            val list = if (query.isNotEmpty()) RemakeTemplates.search(query, mine) else if (group == RemakeTemplates.MINE) mine else RemakeTemplates.inGroup(group)
            if (query.isEmpty() && group == RemakeTemplates.MINE && mine.isEmpty())
                box.addView(text(ctx, t("Пока пусто. Напишите промпт в поле и нажмите «＋ Сохранить текущий промпт».", "Empty so far. Write a prompt in the field and tap \"＋ Save the current prompt\"."), 13f, color = Palette.MUTED))
            for (tpl in list) box.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = roundBg(Palette.ACCENT_SOFT, 12f, ctx)
                addView(text(ctx, tpl.emoji + " " + if (ru) tpl.ru else tpl.en, 15f, bold = true))
                addView(text(ctx, tpl.prompt, 13f, color = Palette.MUTED).apply { maxLines = 3 })
                if (tpl.group == RemakeTemplates.MINE) addView(btn(ctx, t("🗑 Удалить шаблон", "🗑 Delete the template"), style = BtnStyle.TEXT) {
                    myTemplates = myTemplates.filter { it.id != tpl.id }
                    mine = myTemplates
                    fill()
                })
                isClickable = true
                setOnClickListener {
                    Lumen.prefs.edit().putString("remake_tpl_group", tpl.group).apply()
                    if (onPick != null) { onPick(tpl.prompt); dismiss(); return@setOnClickListener }
                    // own topic: the template only tells how to say it
                    val typed = promptEdit?.text?.toString()?.trim().orEmpty().substringBefore(MANNER).trim()
                    prompt = if (opt.mode == Remake.BY_TOPIC && typed.isNotEmpty()) typed + "\n\n" + MANNER + " " + tpl.prompt else tpl.prompt
                    promptEdit?.setText(prompt)
                    dismiss()
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            if (list.isEmpty()) box.addView(text(ctx, t("Ничего не нашлось", "Nothing found"), 13f, color = Palette.MUTED))
        }
        add(choiceChips(ctx, groups.map { it.id to if (ru) it.ru else it.en }, group) { group = it; Lumen.prefs.edit().putString("remake_tpl_group", it).apply(); q.setText(""); fill() }, 4)
        q.addTextChangedListener(changed { fill() })
        add(box, 4)
        fill()
    }

    private fun transLabel(id: String) = "⇆ " + EditColor.transName(id)

    /** The 50 transitions by groups; a tap picks one. */
    private fun transSheet(current: String, onPick: (String) -> Unit) = bottomSheet(t("⇆ Переход", "⇆ Transition")) { dismiss ->
        muted(t("Так ролик переходит в вашу концовку (и обратно, если она вставлена в середину или в начало).",
            "How the video goes into your clip (and back, when it is put at the start or in the middle)."))
        add(choiceChips(ctx, listOf("" to t("Без перехода (склейка)", "None (a cut)")), current) { onPick(it); dismiss() }, 8)
        for (g in EditTrans.GROUPS) {
            add(text(ctx, if (ru) g.ru else g.en, 14f, bold = true), 12)
            add(choiceChips(ctx, EditTrans.inGroup(g.id).map { it.id to if (ru) it.ru else it.en }, current) { onPick(it); dismiss() }, 4)
        }
    }

    private fun tempoChoices() = Remake.TEMPOS.map { k ->
        k.toString() to when (k) {
            1.0 -> t("Не ускорять никогда (обычная скорость)", "Never (normal speed)")
            Remake.TEMPO -> t("Чуть-чуть, до 1.1× (по умолчанию)", "A little, up to 1.1× (default)")
            1.25 -> t("До 1.25×", "Up to 1.25×")
            else -> t("Сколько нужно, до 2× (как в прошлых сборках)", "As much as needed, up to 2× (as in earlier builds)")
        }
    }

    /** The author's own templates ("⭐ Mine"). */
    private var myTemplates: List<RTemplate>
        get() = RemakeTemplates.mineFrom(Lumen.prefs.getString("remake_my_templates", "[]"))
        set(v) = Lumen.prefs.edit().putString("remake_my_templates", RemakeTemplates.mineJson(v)).apply()

    // ---------- settings of the feature ----------

    private fun settings(): Unit = bottomSheet(t("⚙ Настройки: ролик на основе видео", "⚙ Settings: video from a video"), onDismiss = { keepTyped { render() } }) { dismiss ->
        muted(t("Только для этого раздела: общие настройки ИИ и Студии не меняются.", "Only for this section: the general AI and Studio settings stay as they are."))
        val byOne = Col(ctx, 0)
        byOne.spinner(t("Кто смотрит видео и пишет текст", "Who watches the video and writes the text"), modelChoices(), opt.model) { opt = opt.copy(model = it); RemakePrefs.opt = opt }
        val own = byOne.edit(t("Или своя модель Gemini (id)", "Or your own Gemini model (id)"), if (Remake.MODELS.any { it.first == opt.model }) "" else opt.model)
        own.addTextChangedListener(changed { s -> val m = s.trim(); if (m.startsWith("gemini-")) { opt = opt.copy(model = m); RemakePrefs.opt = opt } })
        byOne.muted(t("По умолчанию 3.5 Flash: на проверке точнее всех попала в склейки и связно написала по-татарски. Если модель перегружена, ответит запасная.",
            "3.5 Flash by default: in our check it hit the cuts best and wrote coherent Tatar. When it is overloaded a spare model answers."))
        add(byOne.root, 0)
        modelOrder { byOne.root.visibility = if (it) View.GONE else View.VISIBLE }
        h2(t("🎯 Синхрон с картинкой", "🎯 Sync with the picture"))
        check(t("Привязывать реплики к кадрам (точнее совпадают с видео)", "Put the lines on their shots (closer to the picture)"), opt.byShot) { opt = opt.copy(byShot = it); RemakePrefs.opt = opt }
        check(t("…и в «Своём контенте» (по промпту и готовый текст)", "…in \"own content\" too (by prompt and ready text)"), opt.byShotOwn) { opt = opt.copy(byShotOwn = it); RemakePrefs.opt = opt }
        muted(t("Обычно выключено: в своём контенте текст не про видео, и привязка к коротким кадрам заставляет ускорять голос.",
            "Off by default: own content is not about the video, and short shots would make the voice faster."))
        spinner(t("Ускорять озвучку, чтобы фраза уложилась в свой кадр", "Speed the voice up so a line fits its shot"), tempoChoices(), opt.maxTempo.toString()) {
            opt = opt.copy(maxTempo = it.toDoubleOrNull() ?: Remake.TEMPO); RemakePrefs.opt = opt
        }
        muted(t("«Не ускорять никогда» — голос всегда обычной скорости: если фраза не успевает, следующая сдвигается позже. Это же можно менять в «⬛ Быстрый редактор» у готового ролика — без нового запроса к Gemini.",
            "\"Never\" — the voice keeps its normal speed: a line that does not fit pushes the next one later. Also in \"⬛ Quick editor\" of a made video — no new request to Gemini."))
        muted(t("Gemini называет кадр каждой реплики, а Lumen ставит её на начало этого кадра — вместо секунд, которые модель часто ставит наугад. Выключите, чтобы брать время из ответа Gemini как есть.",
            "Gemini names the shot of every line and Lumen puts it on the start of that shot — instead of the seconds a model often guesses. Turn off to take Gemini's times as they are."))
        check(t("🎯 Субтитры точно по голосу: телефон находит в озвучке каждое слово (без интернета)",
            "🎯 Subtitles exactly by the voice: the phone finds every word in it (offline)"), RemakePrefs.voiceSync) { RemakePrefs.voiceSync = it }
        h2(t("✍ Вычитка", "✍ Proofreading"))
        val proofCol = Col(ctx, 0)
        val proofBox = proofCol.root
        add(segBar(ctx, listOf(t("Включена", "On"), t("Выключена совсем", "Off completely")), if (opt.proof) 0 else 1) {
            opt = opt.copy(proof = it == 0); RemakePrefs.opt = opt
            proofBox.visibility = if (opt.proof) View.VISIBLE else View.GONE
        }, 4)
        muted(t("Выключена — второго запроса к Gemini нет ни у одного ролика, даже у начатых и у пачки: текст сразу идёт на озвучку. Экономит лимит Gemini и 10–90 с на ролик.",
            "Off — no second request to Gemini for any video, even started ones and batches: the text goes straight to the voice. Saves Gemini quota and 10–90 s per video."))
        add(proofBox, 0)
        proofBox.visibility = if (opt.proof) View.VISIBLE else View.GONE
        proofCol.spinner(t("Вычитка: ждать не дольше", "Proofreading: wait no longer than"), Remake.PROOF_LIMITS.map { sec ->
            sec.toString() to if (sec == 0) t("без ограничения", "no limit") else if (sec < 60) t("$sec с", "$sec s") else t("${sec / 60} мин", "${sec / 60} min") + if (sec % 60 != 0) t(" ${sec % 60} с", " ${sec % 60} s") else ""
        }, opt.proofSec.toString()) { opt = opt.copy(proofSec = it.toIntOrNull() ?: Remake.PROOF_SEC); RemakePrefs.opt = opt }
        proofCol.muted(t("Если Gemini не ответил за это время, ролик идёт дальше с черновиком.", "If Gemini has not answered by then, the video goes on with the draft."))
        val byVoice = Col(ctx, 0)
        add(byVoice.root, 0)
        modelOrder(voice = true) { byVoice.root.visibility = if (it) View.GONE else View.VISIBLE }
        byVoice.spinner(t("Модель голоса", "Voice model"), GeminiVoice.MODELS.map { it.first to if (ru) it.second else it.third }, opt.voiceModel) { opt = opt.copy(voiceModel = it); RemakePrefs.opt = opt }
        h2(t("🎙 Манера голоса по умолчанию", "🎙 Default manner of the voice"))
        manner(opt, true) { opt = opt.copy(tone = it.tone, wish = it.wish); RemakePrefs.opt = opt }
        h2(t("🎞 Мой ролик: концовка или заставка", "🎞 My clip: outro or intro"))
        if (RemakePrefs.hasClip) {
            p((if (RemakePrefs.clipIsImage) "🖼 " else "🎬 ") + RemakePrefs.clipName.ifBlank { if (RemakePrefs.clipIsImage) t("Картинка", "Picture") else t("Видео", "Video") } +
                " · " + StudioEdit.clock(RemakePrefs.clipMs), 14f)
            spinner(t("Куда вклеивать", "Where to glue it in"), places() + ("" to t("Не вставлять", "Do not insert")), opt.clip) { opt = opt.copy(clip = it); RemakePrefs.opt = opt }
            muted(t("Время для «В момент…» задаётся на экране создания.", "The time for \"At a moment…\" is set on the main screen."))
            if (RemakePrefs.clipIsImage) spinner(t("Сколько показывать картинку", "How long the picture is shown"),
                RemakePrefs.IMAGE_SECS.map { it.toString() to t("$it с", "$it s") }, RemakePrefs.imageSec.toString()) { v ->
                val sec = v.toIntOrNull() ?: return@spinner
                if (sec == RemakePrefs.imageSec) return@spinner
                toast(t("Пересобираю картинку…", "Making the picture again…"))
                Lumen.async({ RemakePrefs.makeImage(sec) }, { err(it) }) { toast(t("Готово: ", "Done: ") + t("$sec с", "$sec s")) }
            }
            val trBtn = btn(ctx, transLabel(opt.clipTrans), style = BtnStyle.OUTLINED) {}
            add(text(ctx, t("Переход к ролику и обратно", "Transition into the clip and back"), 14f, bold = true), 12)
            add(trBtn, 4)
            trBtn.setOnClickListener { transSheet(opt.clipTrans) { id -> opt = opt.copy(clipTrans = id); RemakePrefs.opt = opt; trBtn.text = transLabel(id) } }
            spinner(t("Длительность перехода", "Length of the transition"), EditColor.TRANS_MS.map { it.toString() to StudioEdit.secs(it) + t(" с", " s") },
                (EditColor.TRANS_MS.firstOrNull { it == opt.clipTransMs } ?: EditColor.DEFAULT_TRANS_MS).toString()) {
                opt = opt.copy(clipTransMs = it.toLongOrNull() ?: EditColor.DEFAULT_TRANS_MS); RemakePrefs.opt = opt
            }
            row(
                btn(ctx, t("Заменить…", "Replace…"), style = BtnStyle.TONAL) { pickClip(dismiss) },
                btn(ctx, t("🗑 Убрать", "🗑 Remove"), style = BtnStyle.TEXT) { RemakePrefs.removeClip(); opt = RemakePrefs.opt; dismiss() }
            )
        } else {
            muted(t("Выберите своё видео или картинку (логотип, QR-код, заставку) — оно будет само вклеиваться в каждый ролик с выбранным переходом. Не выбрано — ролик собирается без склейки.",
                "Pick your own video or picture (a logo, a QR code, a title card) — it is glued into every video with the chosen transition. Nothing picked — no gluing."))
            button(t("＋ Выбрать видео или картинку…", "＋ Pick a video or picture…"), style = BtnStyle.TONAL) { pickClip(dismiss) }
        }
        h2(t("📦 Пачка", "📦 Batch"))
        spinner(t("Кто ищет видео для пачки", "Who finds videos for a batch"), listOf("" to t("Та же модель, что пишет текст", "The model that writes the text")) + modelChoices().filter { it.first != opt.model } +
            listOf("gemini-4-hydrogen", "gemini-4-helium", "gemini-helium", "gemini-3.1-flash-lite").filter { m -> m != opt.model && Remake.MODELS.none { it.first == m } }.map { it to it }, RemakeBatch.model) { RemakeBatch.model = it }
        promptEditor(t("Промпт поиска", "The search prompt"), "remake_find",
            t("Ваш промпт встаёт в {request}, ссылка на похожее видео — в {source} (в самом начале), число — в {count}, длина — в {length}.",
                "Your prompt goes to {request}, the link of a similar video to {source} (at the very start), the number to {count}, the length to {length}."))
        promptEditor(t("Промпт выбора лучших", "The prompt that picks the best"), "remake_pick",
            t("Когда ссылок Gemini мало, Lumen ищет на YouTube сам, а Gemini выбирает лучшие из найденного: {list} — список, {count} — сколько выбрать.",
                "When Gemini's links are few, Lumen searches YouTube itself and Gemini picks the best of the found: {list} — the list, {count} — how many."))
        promptEditor(t("🌅 Темы: промпт запросов", "🌅 Themes: the prompt of the queries"), "remake_topic",
            t("{request} — что искать, {old} — запросы, которые уже были, {length} — длина.", "{request} — what to find, {old} — the queries used before, {length} — the length."))
        promptEditor(t("📰 Новости: промпт запросов", "📰 News: the prompt of the queries"), "remake_news_query", t("{request} — тема, {langs} — языки.", "{request} — the theme, {langs} — the languages."))
        promptEditor(t("📰 Новости: промпт отбора", "📰 News: the prompt that picks"), "remake_news_pick",
            t("{request} — тема, {list} — найденные новости, {count} — сколько выбрать, {ui} — язык приложения.", "{request} — the theme, {list} — the news found, {count} — how many, {ui} — the language of the app."))
        promptEditor(t("📰 Новости: промпт фактов из статьи", "📰 News: the prompt of the facts"), "remake_news_facts", t("{title}, {source}, {text} — статья.", "{title}, {source}, {text} — the article."))
        promptEditor(t("📰 Новости: промпт выбора видеоряда", "📰 News: the prompt that picks the footage"), "remake_news_clip", t("{request} — что должно быть в кадре, {list} — видео, {count} — сколько.", "{request} — what must be in the picture, {list} — the videos, {count} — how many."))
        promptEditor(t("📰 Новости: как рассказывать", "📰 News: how to tell it"), "remake_news_say", t("{title}, {source}, {facts} — новость, {wish} — ваш промпт из темы.", "{title}, {source}, {facts} — the news, {wish} — your prompt of the theme."))
        val key = Remake.promptKey(opt.mode)
        h2(t("Промпт · ", "Prompt · ") + Remake.modeName(opt.mode))
        muted(t("Задание для Gemini целиком. Поля в фигурных скобках Lumen заполнит сам. Пусто — как было. У каждого варианта свой промпт.", "The whole task for Gemini. Lumen fills the fields in braces. Empty — the default. Every variant has its own prompt."))
        val pr = edit("", Prompts.get(key), multiline = true)
        pr.maxLines = 8
        row(
            btn(ctx, t("Сохранить промпт", "Save the prompt"), style = BtnStyle.TONAL) {
                val s = pr.text.toString()
                if (s.isNotBlank() && "{request}" !in s) toast(t("Нужно поле {request} — туда встаёт ваш запрос", "{request} is needed — your request goes there"))
                else { Prompts.set(key, if (s.trim() == Prompts.defaults[key]?.trim()) "" else s); toast(t("Сохранено", "Saved")) }
            },
            btn(ctx, t("Вернуть исходный", "Restore the default"), style = BtnStyle.TEXT) { Prompts.set(key, ""); pr.setText(Prompts.get(key)) }
        )
    }

    /** The author's own order of models, of text or of the [voice]; [has] is told whether there is one. */
    private fun Col.modelOrder(voice: Boolean = false, has: (Boolean) -> Unit) {
        fun put(l: List<String>) { if (voice) RemakePrefs.voiceOrder = l else RemakePrefs.order = l }
        val box = Col(ctx, 0)
        fun fill() {
            val l = if (voice) RemakePrefs.voiceOrder else RemakePrefs.order
            has(l.isNotEmpty())
            if (!voice) l.firstOrNull()?.let { m -> if (opt.model != m) { opt = opt.copy(model = m); RemakePrefs.opt = opt } }
            box.root.removeAllViews()
            box.h2(if (voice) t("🥇 Свой порядок моделей голоса", "🥇 Your own order of voice models") else t("🥇 Свой порядок моделей", "🥇 Your own order of models"))
            box.muted(if (voice) (if (l.isEmpty()) t("Не задан: действует «Модель голоса» выше. ", "Not set: \"Voice model\" above works. ") else "") +
                t("Озвучивать будут только отмеченные модели, каждая сначала на всех ваших ключах. Кончатся все — ролик остановится на озвучке, и его можно продолжить, когда лимит обновится. Flash Lite не слушается «Манеры голоса».",
                    "Only the ticked models read, each with all your keys first. When all are out, the video stops at the voice and can go on once the limit is renewed. Flash Lite does not follow the manner of the voice.")
            else if (l.isEmpty()) t("Не задан: первой отвечает модель выше, потом запасные Lumen. Отметьте модели по порядку, и при лимите Lumen пойдёт по вашему списку.",
                "Not set: the model above answers first, then the spare ones of Lumen. Tick models in order, and at a limit Lumen goes by your list.")
            else t("Модель пробуется на всех ваших ключах, и только потом Lumen берёт следующую. Действует на реплики, вычитку и поиск видео.",
                "A model is tried with all your keys, only then Lumen takes the next one. It works for lines, proofreading and finding videos."))
            for ((k, m) in l.withIndex()) {
                box.p("${k + 1}. " + m.removePrefix("gemini-") + GeminiPool.spentKeys(m).let { s -> if (s.isEmpty()) "" else "\n⏳ " + s.joinToString("; ") }, 15f)
                box.row(
                    btn(ctx, t("↑ Выше", "↑ Up"), style = BtnStyle.TEXT) { if (k > 0) { put(l.toMutableList().apply { add(k - 1, removeAt(k)) }); fill() } },
                    btn(ctx, t("↓ Ниже", "↓ Down"), style = BtnStyle.TEXT) { if (k < l.lastIndex) { put(l.toMutableList().apply { add(k + 1, removeAt(k)) }); fill() } },
                    btn(ctx, t("✕ Убрать", "✕ Remove"), style = BtnStyle.TEXT) { put(l - m); fill() }
                )
            }
            if (l.isNotEmpty() && !voice) box.check(t("Если все заняты, спросить запасные Lumen", "When all are out, ask the spare ones of Lumen"), RemakePrefs.spare) { RemakePrefs.spare = it }
            box.button(t("＋ Загрузить список моделей и отметить", "＋ Load the list of models and tick"), style = BtnStyle.TONAL) {
                toast(t("Загружаю список…", "Loading the list…"))
                Lumen.async({ Llm.listModels(Provider.GEMINI).let { if (voice) GeminiVoice.voiceModels(it) else Remake.textModels(it) } }, ::err) { all -> pickModels(all, voice) { fill() } }
            }
            if (l.isNotEmpty()) box.button(t("Вернуть порядок Lumen", "Back to the order of Lumen"), style = BtnStyle.TEXT) { put(emptyList()); fill() }
        }
        add(box.root, 0)
        fill()
    }

    /** Models of the key: a tap gives the next number, a tap again takes it away. */
    private fun pickModels(all: List<String>, voice: Boolean, done: () -> Unit) {
        if (all.isEmpty()) return toast(t("Список пуст", "The list is empty"))
        bottomSheet(t("Модели по приоритету", "Models by priority"), onDismiss = done) { dismiss ->
            muted(if (voice) t("Нажимайте в том порядке, в каком им озвучивать: первая — главная. Если модель откажет, Lumen возьмёт следующую.", "Tap in the order they are to read: the first is the main one. When a model refuses, Lumen takes the next one.")
            else t("Нажимайте в том порядке, в каком их спрашивать: первая — главная. Не каждая модель умеет смотреть видео и работает на бесплатном ключе: если откажет, Lumen возьмёт следующую.",
                "Tap in the order they are to be asked: the first is the main one. Not every model can watch videos or works with a free key: when it refuses, Lumen takes the next one."))
            val box = Col(ctx, 0)
            fun fill() {
                val on = if (voice) RemakePrefs.voiceOrder else RemakePrefs.order
                box.root.removeAllViews()
                box.chips((on.filter { it !in all } + all).map { m ->
                    val k = on.indexOf(m)
                    chip(ctx, (if (k >= 0) "${k + 1}. " else "") + m.removePrefix("gemini-"), k >= 0) { (if (k >= 0) on - m else on + m).let { if (voice) RemakePrefs.voiceOrder = it else RemakePrefs.order = it }; fill() }
                }, collapseAfter = 99)
            }
            add(box.root, 4)
            fill()
            button(t("Готово", "Done"), primary = true) { dismiss() }
        }
    }

    private fun modelChoices() = Remake.MODELS.map { it.first to if (ru) it.second else it.third }.let { l -> if (l.any { it.first == opt.model }) l else l + (opt.model to opt.model) }

    private fun pickClip(done: () -> Unit) {
        clipDone = done
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "image/*")), REQ_CLIP)
        } catch (e: Exception) {
            err(e)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_CLIP || resultCode != RESULT_OK || uri == null) return
        val done = clipDone
        clipDone = null
        toast(t("Копирую…", "Copying…"))
        Lumen.async({
            val name = runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { q -> if (q.moveToFirst()) q.getString(0) else null }
            }.getOrNull().orEmpty()
            RemakePrefs.setClip(applicationContext, uri, name)
        }, { err(it) }) {
            opt = RemakePrefs.opt
            if (isDestroyed) return@async
            done?.invoke()
            keepTyped { render() }
            toast(t("Готово: ролик будет вклеиваться ", "Done: the clip will be glued in ") + Remake.clipName(opt.clip))
        }
    }

    // ---------- history ----------

    // ---------- batch ----------

    private fun picked(): List<RFound> = RemakeBatch.search.let { s -> s.found.filter { it.id in s.picked } }

    private fun makeLabel(): String = picked().size.let { n -> if (n == 0) t("Отметьте видео выше", "Tick videos above") else t("🎬 Сделать отмеченные ($n)", "🎬 Make the ticked ($n)") }

    private fun batch(c: Col) {
        val s = RemakeBatch.search
        val task = RemakeBatch.findTask()
        c.muted(t("Gemini по вашему промпту присылает ссылки на видео, Lumen проверяет каждую на YouTube. Вы смотрите и отмечаете нужные, а ролики делаются по очереди, как один, с общими промптом и настройками.",
            "Gemini sends video links by your prompt, Lumen checks every one on YouTube. You look and tick, and the videos are made one after another like a single one, with a shared prompt and choices."))
        c.card {
            h2(t("1. Что найти", "1. What to find"))
            val src = edit(t("Ссылка на похожее видео (необязательно)", "Link to a similar video (optional)"), batchSrc)
            src.addTextChangedListener(changed { batchSrc = it.trim() })
            val e = edit(t("Промпт для Gemini, например: Найди шортсы про автомобили", "Prompt for Gemini, e.g.: Find shorts about cars"), batchReq, multiline = true)
            e.minLines = 2
            batchEdit = e
            e.addTextChangedListener(changed { batchReq = it })
            spinner(t("Сколько ссылок", "How many links"), RemakeFind.COUNTS.map { it.toString() to it.toString() }, batchCount.toString()) { batchCount = it.toIntOrNull() ?: RemakeFind.COUNT }
            spinner(t("Длина видео", "Video length"), RemakeFind.LENGTHS.map { sec -> sec.toString() to RemakeFind.lengthName(sec) + if (sec == 180) t(" (все шортсы)", " (all Shorts)") else "" },
                batchMax.toString()) { batchMax = it.toIntOrNull() ?: RemakeFind.MAX_SEC }
            if (task != null) {
                val (tv, _) = working(task.message.ifBlank { t("Ищу…", "Searching…") })
                status = RemakeBatch.FIND to tv
                button(t("■ Остановить", "■ Stop"), style = BtnStyle.TEXT) { BgTasks.stop(task) }
            } else button(t("🔎 Найти", "🔎 Find"), primary = true) {
                val req = e.text.toString().trim()
                batchReq = req
                val link = batchSrc.let { YtLink.extractUrl(it) ?: it }.trim()
                if (link.isNotEmpty() && YtQuery.videoIdFromUrl(link) == null) return@button toast(t("Это не ссылка на видео YouTube", "This is not a YouTube video link"))
                if (req.none { it.isLetterOrDigit() } && link.isEmpty()) return@button toast(t("Напишите промпт или вставьте ссылку на похожее видео", "Write a prompt or paste a link to a similar video"))
                RemakeBatch.find(this@RemakeActivity, req, link, batchCount, batchMax) { err ->
                    if (isDestroyed) return@find
                    if (err != null && err !is java.util.concurrent.CancellationException) toast(err.message ?: t("Не получилось", "Failed"))
                    keepTyped { render() }
                }
                keepTyped { render() }
            }
        }
        if (s.found.isEmpty() || task != null) return
        val marks = RemakeUsed.marks()
        c.card {
            h2(t("2. Найдено ${s.found.size} · отмечено ${s.picked.size}", "2. Found ${s.found.size} · ticked ${s.picked.size}"))
            val fromGemini = s.found.count { it.gemini }
            muted((if (s.links == 0) t("Gemini не прислал ни одной ссылки.", "Gemini sent no links.")
                else t("Gemini прислал ссылок: ${s.links}, открылись на YouTube: ${s.links - s.fake}", "Gemini sent links: ${s.links}, open on YouTube: ${s.links - s.fake}") +
                    (if (s.fake > 0) t(", не существуют: ${s.fake}", ", do not exist: ${s.fake}") else "") + ".") +
                (if (s.found.size > fromGemini) t(" Ещё ${s.found.size - fromGemini} Lumen нашёл поиском на YouTube по запросам Gemini.", " ${s.found.size - fromGemini} more Lumen found by searching YouTube with Gemini's queries.") else ""))
            row(
                btn(ctx, t("Отметить новые", "Tick the new"), style = BtnStyle.TEXT) { RemakeBatch.search = s.copy(picked = s.found.map { it.id }.filter { marks.of(it) == RMark.NEW }.toSet()); keepTyped { render() } },
                btn(ctx, t("Снять все", "Untick all"), style = BtnStyle.TEXT) { RemakeBatch.search = s.copy(picked = emptySet()); keepTyped { render() } },
                btn(ctx, t("Ответ Gemini", "Gemini's answer"), style = BtnStyle.TEXT) { answer(s) }
            )
        }
        for (f in s.found) c.card {
            foundRow(this, f, f.id in s.picked, marks) { v ->
                val cur = RemakeBatch.search
                RemakeBatch.search = cur.copy(picked = if (v) cur.picked + f.id else cur.picked - f.id)
                makeBtn?.text = makeLabel()
            }
        }
        if (s.found.isNotEmpty()) form(c, batch = true)
    }

    private fun usedDay(at: Long) = if (at > 0) " " + SimpleDateFormat("dd.MM", Locale.getDefault()).format(Date(at)) else ""

    /** What became of the video, in words; "" — nothing yet. */
    private fun markLabel(id: String, marks: RemakeUsed.Marks): String = when (marks.of(id)) {
        RMark.USED -> "✅ " + t("Уже использовано", "Already used") + usedDay(marks.at(id))
        RMark.WORK -> "⏳ " + t("В работе", "In work")
        RMark.FAILED -> "⚠ " + t("Начато, но не доделано", "Started but not finished")
        RMark.NEW -> ""
    }

    /** A found video with its tick; those used before are dimmed and say so. */
    internal fun foundRow(c: Col, f: RFound, on: Boolean, marks: RemakeUsed.Marks, set: (Boolean) -> Unit) = with(c) {
        val box = android.widget.CheckBox(ctx).apply { isChecked = on; contentDescription = f.title }
        val mark = markLabel(f.id, marks)
        box.setOnCheckedChangeListener { _, v -> set(v) }
        add(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(box)
            addView(ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFF202020.toInt())
                Thumbs.load(this, "https://i.ytimg.com/vi/${f.id}/mqdefault.jpg")
                if (mark.isNotEmpty()) alpha = 0.45f
                setOnClickListener { preview(f, box.isChecked, marks) { v -> box.isChecked = v } }
            }, LinearLayout.LayoutParams(dp(96), dp(54)).apply { rightMargin = dp(10) })
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(ctx, f.title.ifBlank { f.id }, 14f, bold = true).apply { maxLines = 2 })
                if (mark.isNotEmpty()) addView(text(ctx, mark, 13f, bold = true, color = Palette.ACCENT))
                addView(text(ctx, listOfNotNull(f.channel.ifBlank { null }, if (f.durMs > 0) StudioEdit.clock(f.durMs) else null, if (f.views > 0) "👁 " + Fmt.num(f.views) else null,
                    if (f.depth > 0) t("🕸 рекомендации, глубина ${f.depth}", "🕸 recommendations, depth ${f.depth}") else if (f.gemini) t("🔗 от Gemini", "🔗 from Gemini") else t("🔎 поиск", "🔎 search"), textLabel(f)).joinToString(" · "), 12f, color = Palette.MUTED).apply { maxLines = 2 })
                setOnClickListener { preview(f, box.isChecked, marks) { v -> box.isChecked = v } }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }, 0)
    }

    /** Quick look at a found video: a big picture, its data, to watch it in the player, to tick it. */
    private fun textLabel(f: RFound): String? = when {
        f.why == "shape" -> when (f.shape) { Shape.TALL -> t("вертикальное", "vertical"); Shape.WIDE -> t("горизонтальное", "horizontal"); else -> t("ориентация не определена", "orientation unknown") }
        f.why == "length" -> t("не та длина", "another length")
        f.why == "old" -> t("старше выбранного срока", "older than chosen")
        f.why.isNotEmpty() -> t("язык речи: ", "speech: ") + (VideoLang.all.firstOrNull { it.first == f.why }?.second ?: f.why)
        else -> textFound(f)
    }

    private fun textFound(f: RFound): String? = when (f.text) {
        0 -> t("без надписей", "no texts")
        1 -> t("мелкая надпись", "a small text")
        2 -> t("с надписями", "with texts")
        else -> if (f.gemini || tab != TAB_TOPICS) null else t("надписи не проверены", "texts not checked")
    }

    private fun preview(f: RFound, on: Boolean, marks: RemakeUsed.Marks, tick: (Boolean) -> Unit) = bottomSheet(f.title.ifBlank { f.id }.take(80)) { dismiss ->
        add(ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF202020.toInt())
            Thumbs.load(this, "https://i.ytimg.com/vi/${f.id}/hqdefault.jpg")
        }, 0).layoutParams.height = dp(200)
        muted(listOfNotNull(f.channel.ifBlank { null }, StudioEdit.clock(f.durMs), if (f.views > 0) t("${Fmt.num(f.views)} просмотров", "${Fmt.num(f.views)} views") else null,
            f.upload.ifBlank { null }).joinToString(" · ") + "\n" + f.url + "\n" + if (f.gemini) t("Ссылку прислал Gemini, она открывается на YouTube", "Gemini sent the link, it opens on YouTube") else t("Найдено поиском Lumen по запросам Gemini", "Found by Lumen's search with Gemini's queries"))
        button(t("▶ Смотреть", "▶ Watch"), style = BtnStyle.TONAL) { PlayerActivity.open(this@RemakeActivity, f.url) }
        val mark = markLabel(f.id, marks)
        if (mark.isNotEmpty()) p(mark, 14f)
        marks.item(f.id)?.let { i -> button(t("🎬 Открыть мой ролик", "🎬 Open my video"), style = BtnStyle.TONAL) { dismiss(); keepTyped { shown = i.id; render() } } }
        val was = marks.of(f.id) == RMark.USED
        if (marks.item(f.id)?.done != true) button(if (was) t("Снять отметку «использовано»", "Remove the \"used\" mark") else t("Пометить как использованное", "Mark as used"), style = BtnStyle.TEXT) {
            RemakeUsed.set(f.id, !was)
            if (!was) tick(false)
            dismiss()
            keepTyped { render() }
        }
        button(if (on) t("Убрать из пачки", "Take out of the batch") else t("✓ Взять в пачку", "✓ Take into the batch"), primary = !on) { tick(!on); dismiss() }
    }

    private fun answer(s: RSearch) = bottomSheet(t("Ответ Gemini", "Gemini's answer")) { _ ->
        muted(t("Как есть, для проверки. Запросы поиска: ", "As is, to check. Search queries: ") + s.queries.joinToString(" · ").ifBlank { "—" })
        add(text(ctx, s.answer.ifBlank { t("Пусто", "Empty") }, 13f).apply { setTextIsSelectable(true) }, 8)
    }

    private fun launchBatch(text: String) {
        val list = picked()
        if (list.isEmpty()) return toast(t("Отметьте видео в списке", "Tick videos in the list"))
        android.app.AlertDialog.Builder(this).setTitle(t("Сделать ${list.size} роликов?", "Make ${list.size} videos?"))
            .setMessage(t("Ролики делаются по очереди, по одному. На каждый уходит 2–3 запроса Gemini. Бесплатный ключ даёт около 20 запросов в сутки на модель: когда лимит кончится, очередь встанет на паузу, её можно продолжить позже во вкладке «Мои».",
                "The videos are made one by one. Each takes 2–3 Gemini requests. A free key gives about 20 requests a day per model: when the limit is spent the line pauses; continue it later on the Mine tab."))
            .setPositiveButton(t("Сделать", "Make")) { _, _ ->
                RemakePrefs.setDraft(opt.mode, prompt)
                if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    runCatching { requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1) }
                RemakeBatch.add(this, list, text, opt)
                RemakeBatch.search = RemakeBatch.search.copy(picked = emptySet())
                tab = TAB_MINE
                keepTyped { render() }
            }.setNegativeButton(t("Отмена", "Cancel"), null).show()
    }

    private fun queueCard(c: Col) {
        val items = RemakeJob.list().associateBy { it.id }
        val left = RemakeBatch.queue.filter { items[it]?.done == false }
        if (left.isEmpty()) return
        c.card {
            h2(t("📦 Очередь пачки: осталось ${left.size}", "📦 Batch line: ${left.size} left"))
            val why = RemakeBatch.paused
            if (why.isNotEmpty()) {
                muted("⏸ " + why + if (RemakeBatch.resumeAt > 0) t("\nПродолжит сама ", "\nGoes on by itself on ") + SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(RemakeBatch.resumeAt)) else "")
                row(
                    btn(ctx, t("▶ Продолжить", "▶ Continue"), primary = true) { RemakeBatch.resume(this@RemakeActivity); keepTyped { render() } },
                    btn(ctx, t("✕ Убрать очередь", "✕ Drop the line"), style = BtnStyle.TEXT) { RemakeBatch.clear(); keepTyped { render() } }
                )
            } else {
                muted(t("Ролики делаются по одному. Экран можно закрыть: каждый готовый придёт уведомлением.", "The videos are made one by one. You can close the screen: each ready one comes as a notification."))
                row(
                    btn(ctx, t("⏸ Пауза после текущего", "⏸ Pause after the current one"), style = BtnStyle.TONAL) { RemakeBatch.pauseLine(); keepTyped { render() } },
                    btn(ctx, t("✕ Убрать очередь", "✕ Drop the line"), style = BtnStyle.TEXT) { RemakeBatch.clear(); keepTyped { render() } }
                )
            }
        }
    }

    private fun Col.promptEditor(title: String, key: String, hint: String) {
        h2(title)
        muted(hint)
        val pr = edit("", Prompts.get(key), multiline = true)
        pr.maxLines = 8
        row(
            btn(ctx, t("Сохранить", "Save"), style = BtnStyle.TONAL) {
                val v = pr.text.toString()
                Prompts.set(key, if (v.trim() == Prompts.defaults[key]?.trim()) "" else v)
                toast(t("Сохранено", "Saved"))
            },
            btn(ctx, t("Вернуть исходный", "Restore the default"), style = BtnStyle.TEXT) { Prompts.set(key, ""); pr.setText(Prompts.get(key)) }
        )
    }

    private fun stateLabel(i: RItem): String = when {
        RemakeJob.task(i.id) != null -> "⏳ " + (RemakeJob.task(i.id)?.message?.ifBlank { null } ?: t("Делаю…", "Working…"))
        i.done -> "✓ " + t("готово", "ready")
        i.id in RemakeBatch.queue -> "📦 " + t("в очереди пачки", "waiting in the batch line")
        i.error.isNotEmpty() -> "✗ " + i.error.take(120)
        else -> "⏸ " + t("прервано — можно продолжить", "interrupted — can be continued")
    }

    private fun history(c: Col) {
        val l = RemakeJob.list()
        if (l.isEmpty()) {
            c.empty(t("Пока нет роликов", "No videos yet"), t("Здесь появятся готовые ролики со своим промптом, репликами и данными.", "Finished videos appear here with their prompt, lines and details."),
                t("Создать ролик", "Create a video")) { tab = 0; render() }
            return
        }
        val day = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        for (i in l) c.card {
            val tv = text(ctx, stateLabel(i), 13f, color = Palette.MUTED)
            add(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0xFF202020.toInt())
                    YtQuery.videoIdFromUrl(i.url)?.let { Thumbs.load(this, "https://i.ytimg.com/vi/$it/mqdefault.jpg") }
                }, LinearLayout.LayoutParams(dp(96), dp(54)).apply { rightMargin = dp(10) })
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(ctx, i.name, 15f, bold = true).apply { maxLines = 2 })
                    addView(tv)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }, 0)
            muted(day.format(Date(i.at)) + (i.plan?.lang?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "") + (if (i.w > 0) " · ${i.w}×${i.h}" else "") + (if (i.opt.mode == Remake.BY_VIDEO) "" else " · " + Remake.modeName(i.opt.mode)) + (if (i.batch.isEmpty()) "" else " · 📦") + "\n" + i.prompt.take(160))
            root.isClickable = true
            root.setOnClickListener { keepTyped { shown = i.id; render() } }
        }
    }

    private fun details(i: RItem) {
        val c = Col(this)
        val task = RemakeJob.task(i.id)
        c.card {
            p(i.name, 18f)
            if (i.srcTitle.isNotBlank()) muted(i.srcTitle + if (i.channel.isNotBlank()) " · " + i.channel else "")
            if (task != null) {
                val (tv, _) = working(task.message.ifBlank { t("Делаю…", "Working…") })
                status = i.id to tv
                muted(t("Экран можно закрыть: прогресс и готовый ролик придут уведомлением.", "You can close the screen: progress and the video come as a notification."))
                proofShown = RemakeJob.proofing(i.id)
                if (proofShown) {
                    muted(if (i.opt.proofSec > 0) t("Вычитка необязательна: если Gemini долго не отвечает, через ${i.opt.proofSec} с ролик пойдёт дальше с черновиком.",
                        "Proofreading is optional: if Gemini keeps silent, the video goes on with the draft after ${i.opt.proofSec} s.")
                    else t("Вычитка необязательна: ждём без ограничения, пропустить можно кнопкой.", "Proofreading is optional: no time limit, skip it with the button."))
                    button(t("⏭ Пропустить вычитку", "⏭ Skip the proofreading"), style = BtnStyle.TONAL) { RemakeJob.skipProof(i.id); toast(t("Иду дальше без вычитки", "Going on without proofreading")) }
                }
                button(t("■ Остановить", "■ Stop"), style = BtnStyle.TEXT) { BgTasks.stop(task) }
            } else if (!i.done) {
                muted(stateLabel(i))
                if (i.error.isNotBlank()) button(t("🐞 Отправить журнал разработчику", "🐞 Send the log to the developer"), style = BtnStyle.TONAL) { RemakeLog.share(this@RemakeActivity, i) }
                button(t("▶ Продолжить", "▶ Continue"), primary = true) { RemakeJob.go(this@RemakeActivity, i.id, ::ended); render() }
                if (i.plan == null && i.opt.mode == Remake.BY_TEXT && !i.opt.fit && i.durMs > 0 && Remake.tooLong(i.prompt, i.durMs))
                    button(t("✂ Сократить текст и продолжить", "✂ Shorten the text and continue"), style = BtnStyle.TONAL) { RemakeJob.put(i.copy(opt = i.opt.copy(fit = true))); RemakeJob.go(this@RemakeActivity, i.id, ::ended); render() }
                if (i.plan != null && i.opt.voice && i.plan.lines.none { it.lenMs > 0 })
                    button(t("Собрать без озвучки", "Build without the voice"), style = BtnStyle.TEXT) { RemakeJob.rebuild(this@RemakeActivity, i.id, i.opt.copy(voice = false), i.areas, ::ended); render() }
            }
            val f = RemakeJob.output(i)
            if (f != null) {
                button(t("▶ Смотреть", "▶ Watch"), primary = task == null) { view(f) }
                row(
                    btn(ctx, t("↗ Поделиться", "↗ Share"), style = BtnStyle.TONAL) { ReportKit.share(this@RemakeActivity, f, false, i.name, "video/mp4") },
                    btn(ctx, t("⧉ Описание", "⧉ Description"), style = BtnStyle.TEXT) { copy(i.name + "\n\n" + i.plan?.summary.orEmpty()) }
                )
                if (i.saved.isNotEmpty()) muted(t("В галерее: ", "In the gallery: ") + i.saved)
            }
        }
        c.row(
            btn(this, t("🐞 Журнал", "🐞 Log"), style = BtnStyle.TEXT) { RemakeLog.share(this, i) },
            btn(this, t("⧉ Копировать журнал", "⧉ Copy the log"), style = BtnStyle.TEXT) { RemakeLog.copy(this, i) }
        )
        Remake.madeBy(i).takeIf { it.isNotEmpty() }?.let { l ->
            c.card {
                h2(t("Чем сделано", "What made it"))
                l.forEach { (k, v) -> p("$k: $v", 14f) }
                muted(t("Имена ключам: Настройки → ИИ → Google Gemini → «Ещё ключи Gemini».", "Names of the keys: Settings → AI → Google Gemini → \"More Gemini keys\"."))
            }
        }
        // a spare voice model read the video: say so and offer the strong one
        if (i.usedModel.isNotEmpty() && LlmTier.weaker(i.usedModel, i.opt.model)) c.muted("⚠ " + t("Текст написала слабая модель ", "The text was written by a weak model: ") + i.usedModel.removePrefix("gemini-") +
            t(" вместо ", " instead of ") + i.opt.model.removePrefix("gemini-") + t(". Проверьте реплики.", ". Check the lines."))
        if (i.opt.voice && i.voiceUsed.isNotEmpty() && i.voiceUsed != RemakePrefs.voiceBest) c.card {
            h2("⚠ " + t("Озвучено запасной моделью: ", "Voiced by a spare model: ") + GeminiVoice.shortName(i.voiceUsed))
            if (i.wishOff) muted(t("Ваши пожелания к голосу она не выполняет, поэтому они не применены.", "It does not follow your wishes for the voice, so they are not applied."))
            val until = GeminiPool.spentUntil(RemakePrefs.voiceBest)
            if (until > 0) muted(t("Сильная 3.8 Flash на лимите до ", "The strong 3.8 Flash is at its limit until ") + SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(until)))
            if (task == null && i.project.isNotEmpty() && i.plan != null) button(t("🎙 Переозвучить сильной моделью", "🎙 Voice again with the strong model"), style = BtnStyle.TONAL) {
                RemakeJob.revoice(this@RemakeActivity, i.id, i.opt, i.plan.lines.map { it.text }, ::ended)
                render()
            }
        }
        if (task == null && i.project.isNotEmpty()) c.card {
            h2(t("Поправить", "Adjust"))
            button(t("⬛ Быстрый редактор: блюр, звук, субтитры", "⬛ Quick editor: blur, sound, subtitles"), style = BtnStyle.TONAL) {
                areas = i.areas.toMutableList()
                picked = if (i.areas.isEmpty()) -1 else 0
                edited = i.opt
                atMs = 0
                render()
            }
            button(t("✏ Реплики и голос", "✏ Lines and voice"), style = BtnStyle.TONAL) { lines(i) }
            button(t("🎞 Открыть в полном редакторе", "🎞 Open in the full editor"), style = BtnStyle.TEXT) { StudioEditorActivity.openProject(this@RemakeActivity, i.project) }
        }
        c.row(
            btn(this, t("↻ Ещё раз с этим видео", "↻ Again with this video"), style = BtnStyle.OUTLINED) {
                url = i.url
                // the settings of the section (proofreading, shots) stay as they are now, not as they were then
                val now = RemakePrefs.opt
                opt = i.opt.copy(clip = if (RemakePrefs.hasClip) i.opt.clip else "", proof = now.proof, proofSec = now.proofSec, byShot = now.byShot, byShotOwn = now.byShotOwn, maxTempo = now.maxTempo, shiftMs = 0)
                RemakePrefs.opt = opt
                prompt = i.prompt
                shown = ""
                tab = 0
                render()
            },
            btn(this, t("🗑 Удалить", "🗑 Delete"), style = BtnStyle.TEXT) {
                android.app.AlertDialog.Builder(this).setTitle(t("Удалить из истории?", "Delete from the history?"))
                    .setMessage(t("Удалятся проект и копия внутри Lumen. Файл в галерее останется.", "The project and the copy inside Lumen are deleted. The file in the gallery stays."))
                    .setPositiveButton(t("Удалить", "Delete")) { _, _ -> RemakeJob.remove(applicationContext, i.id); shown = ""; render() }
                    .setNegativeButton(t("Отмена", "Cancel"), null).show()
            }
        )
        c.card {
            h2(t("Метаданные и промпт", "Metadata and prompt"))
            val s = Remake.describe(i)
            button(t("⧉ Скопировать всё", "⧉ Copy everything"), style = BtnStyle.TEXT) { copy(s) }
            add(text(ctx, s, 13f).apply { setTextIsSelectable(true) }, 4)
        }
        page(t("🎬 Ролик", "🎬 Video"), c.root, keepScroll = true)
    }

    private fun copy(s: String) {
        getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("Lumen", s))
        toast(t("Скопировано", "Copied"))
    }

    private fun view(f: File) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(StudioJob.uriOf(this, f), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            ReportKit.share(this, f, false, f.name, "video/mp4")
        }
    }

    /** Texts of the lines and the voice: voiced again without a new look at the video. */
    private fun lines(i: RItem) = bottomSheet(t("✏ Реплики и голос", "✏ Lines and voice")) { dismiss ->
        muted(t("Поправьте текст и озвучьте заново. Пустая реплика убирается. Видео Gemini второй раз не смотрит.", "Correct the text and voice it again. An empty line is removed. Gemini does not watch the video again."))
        var o = i.opt.copy(voice = true)
        spinner(t("Голос", "Voice"), GeminiVoice.VOICES.map { it.name to voiceLabel(it) }, o.voiceName) { o = o.copy(voiceName = it) }
        manner(o, i.plan?.manner.orEmpty().isNotEmpty()) { o = o.copy(tone = it.tone, wish = it.wish) }
        val first = { i.plan?.lines?.firstOrNull()?.text.orEmpty() }
        button(t("▶ Послушать первую реплику", "▶ Listen to the first line"), style = BtnStyle.TONAL) { listen(i, o, first()) }
        muted(t("Проба тратит один запрос озвучки.", "A try takes one voice request."))
        val fields = i.plan?.lines.orEmpty().map { l ->
            add(text(ctx, StudioEdit.clock(l.fromMs) + "–" + StudioEdit.clock(l.toMs) + if (l.tr.isBlank()) "" else " · " + l.tr, 12f, color = Palette.MUTED), 10)
            edit("", l.text, multiline = true)
        }
        button(t("🎙 Озвучить и собрать", "🎙 Voice and build"), primary = true) {
            val texts = fields.map { it.text.toString() }
            if (texts.all { it.isBlank() }) return@button toast(t("Все реплики пустые", "All lines are empty"))
            dismiss()
            RemakeJob.revoice(this@RemakeActivity, i.id, o, texts, ::ended)
            render()
        }
    }

    private var player: android.media.MediaPlayer? = null

    /** The first line in the chosen voice and manner, before the whole video is voiced again. */
    private fun listen(i: RItem, o: ROptions, line: String) {
        if (line.isBlank()) return
        val lang = o.lang.ifBlank { i.plan?.lang.orEmpty() }
        val style = Remake.voiceStyle(o, i.plan?.manner.orEmpty(), lang)
        toast(t("Gemini озвучивает реплику…", "Gemini is voicing the line…"))
        val f = File(cacheDir, "remake_try.wav")
        Lumen.async({
            val (pcm, rate) = GeminiVoice.audio(Llm.speech(Remake.spoken(line, lang), o.voiceName, o.voiceModel, style, "remake_voice_try", careful = true, order = RemakePrefs.voiceOrder))
            val b = java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.asShortBuffer().put(pcm)
            f.outputStream().use { it.write(Studio.wavHeader(pcm.size * 2, rate)); it.write(b.array()) }
            Llm.speechUsed
        }, ::err) { m ->
            if (isDestroyed) return@async
            if (m != RemakePrefs.voiceBest) toast("⚠ " + t("Озвучила запасная модель ", "A spare model read it: ") + GeminiVoice.shortName(m) + if (style.isNotEmpty() && !GeminiVoice.obeys(m)) t(", без пожеланий", ", without the wishes") else "")
            player?.release()
            player = android.media.MediaPlayer().apply {
                setDataSource(f.absolutePath)
                setOnPreparedListener { it.start() }
                prepareAsync()
            }
        }
    }

    // ---------- quick editor ----------

    private fun editor(i: RItem) {
        val list = areas ?: return
        val dur = i.durMs.coerceAtLeast(1000)
        val c = Col(this)
        c.muted(t("Проведите пальцем по кадру — эта область будет размыта. Тяните область, чтобы сдвинуть, за угол — чтобы изменить размер.",
            "Draw on the frame — that area will be blurred. Drag an area to move it, its corner to resize."))
        val v = AreaView(this)
        val below = Col(this, 0)
        fun controls() {
            below.clear()
            val a = list.getOrNull(picked)
            if (list.isNotEmpty()) below.chips(list.indices.map { n -> chip(this, t("Область ", "Area ") + (n + 1), n == picked) { picked = n; v.picked = n; v.invalidate(); controls() } })
            if (a == null) return
            val time = text(this, "", 13f, color = Palette.MUTED)
            fun showTime(x: Long, y: Long) { time.text = t("Размыта с ", "Blurred from ") + StudioEdit.clock(x) + t(" до ", " to ") + StudioEdit.clock(y) }
            showTime(a.fromMs, a.toMs)
            below.add(time, 8)
            below.add(BiteRangeBar(this) { x, y, _, _ ->
                list.getOrNull(picked)?.let { list[picked] = it.copy(fromMs = x, toMs = y) }
                showTime(x, y)
            }.apply { durMs = dur; set(a.fromMs, a.toMs) }, 0)
            below.add(text(this, t("Сила размытия", "Blur strength"), 13f, bold = true), 8)
            below.add(bar(100, (a.k * 100).toInt(), t("Сила размытия", "Blur strength")) { x, _ ->
                list.getOrNull(picked)?.let { list[picked] = it.copy(k = (x / 100f).coerceAtLeast(0.1f)) }
                v.invalidate()
            }, 0)
            below.button(t("🗑 Убрать область", "🗑 Remove the area"), style = BtnStyle.TEXT) {
                if (picked in list.indices) list.removeAt(picked)
                picked = list.lastIndex
                v.picked = picked
                v.invalidate()
                controls()
            }
        }
        v.list = list
        v.picked = picked
        v.durMs = dur
        v.onPick = { picked = it; controls() }
        c.add(v, 8)
        val pos = text(this, StudioEdit.clock(atMs), 13f, color = Palette.MUTED)
        c.add(pos, 4)
        val base = File(StudioEditStore.dir(this, i.project), StudioEditStore.BASE)
        fun frame() {
            val n = ++frameJob
            val at = atMs
            Lumen.async({ grab(base, at) }, {}) { b -> if (n == frameJob && !isDestroyed && b != null) v.frame = b }
        }
        c.add(bar((dur / 100).toInt(), (atMs / 100).toInt(), t("Момент видео", "Moment of the video")) { x, up ->
            atMs = x * 100L
            pos.text = StudioEdit.clock(atMs)
            if (up) frame()
        }, 0)
        c.add(below.root, 0)
        controls()
        c.card {
            h2(t("Звук и субтитры", "Sound and subtitles"))
            options(edited, full = false) { edited = it.copy(shiftMs = edited.shiftMs) }
            val sh = add(text(ctx, "", 14f, bold = true), 12)
            fun showShift(ms: Long) {
                sh.text = t("Сдвиг голоса и субтитров: ", "Shift of the voice and subtitles: ") + when {
                    ms == 0L -> t("нет", "none")
                    ms < 0 -> t("раньше на ", "earlier by ") + String.format(Locale.US, "%.1f", -ms / 1000.0) + t(" с", " s")
                    else -> t("позже на ", "later by ") + String.format(Locale.US, "%.1f", ms / 1000.0) + t(" с", " s")
                }
            }
            showShift(edited.shiftMs)
            val steps = (Remake.SHIFT_MAX / 100).toInt()
            add(bar(steps * 2, (edited.shiftMs / 100).toInt() + steps, sh.text.toString()) { v, up ->
                val ms = (v - steps) * 100L
                showShift(ms)
                if (up) edited = edited.copy(shiftMs = ms)
            }, 4)
            muted(t("Если голос и субтитры отстают от картинки — двигайте влево. Gemini заново не спрашивается.", "If the voice and subtitles lag behind the picture — move left. Gemini is not asked again."))
        }
        c.button(t("🎬 Собрать заново", "🎬 Build again"), primary = true) {
            val done = list.map { Remake.cleanArea(it, dur) }
            areas = null
            RemakeJob.rebuild(this, i.id, edited, done, ::ended)
            render()
        }
        c.muted(t("Gemini не запрашивается: меняется только монтаж. Субтитры, поправленные вручную в полном редакторе, будут расставлены заново.",
            "No request to Gemini: only the editing changes. Subtitles corrected by hand in the full editor are laid out again."))
        page(t("⬛ Быстрый редактор", "⬛ Quick editor"), c.root)
        frame()
    }

    private fun grab(f: File, ms: Long): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.absolutePath)
            r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { b ->
                val k = 960f / maxOf(b.width, b.height)
                if (k >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
            }
        } catch (e: Exception) {
            L.w(RemakeLog.TAG, "frame: ${e.message}")
            null
        } finally {
            runCatching { r.release() }
        }
    }

    /** A frame of the video with the blurred areas: a drag on an empty place draws a new one. */
    @SuppressLint("ViewConstructor")
    private class AreaView(ctx: Context) : View(ctx) {
        var list: MutableList<RArea> = mutableListOf()
        var picked = -1
        var durMs = 0L
        var onPick: (Int) -> Unit = {}
        var frame: Bitmap? = null
            set(v) {
                field = v
                small.clear()
                requestLayout()
                invalidate()
            }
        private val small = HashMap<Int, Bitmap>()
        private val img = Paint(Paint.FILTER_BITMAP_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dp(2).toFloat() }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        /** 1 = draws, 2 = moves, 3 = resizes. */
        private var mode = 0
        private var x0 = 0f
        private var y0 = 0f
        private var was: RArea? = null

        init { contentDescription = t("Кадр: проведите, чтобы размыть область", "Frame: draw to blur an area") }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val b = frame
            val top = (resources.displayMetrics.heightPixels * 0.55f).toInt()
            setMeasuredDimension(w, if (b == null) context.dp(220) else minOf(top, w * b.height / b.width))
        }

        private fun place(): RectF {
            val b = frame ?: return r.apply { set(0f, 0f, width.toFloat(), height.toFloat()) }
            val k = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
            val w = b.width * k
            val h = b.height * k
            return r.apply { set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2) }
        }

        override fun onDraw(c: Canvas) {
            val p = place()
            val b = frame
            if (b == null) {
                dot.color = 0xFF202020.toInt()
                c.drawRect(p, dot)
                return
            }
            c.drawBitmap(b, null, p, img)
            list.forEachIndexed { n, a ->
                val box = RectF(p.left + a.l * p.width(), p.top + a.t * p.height(), p.left + a.r * p.width(), p.top + a.b * p.height())
                val w = StudioEdit.blurWidth(a.k)
                val s = small.getOrPut(w) { Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(b, w * 2, maxOf(2, w * 2 * b.height / b.width), true), w, maxOf(2, w * b.height / b.width), true) }
                c.save()
                c.clipRect(box)
                c.drawBitmap(s, null, p, img)
                c.restore()
                line.color = if (n == picked) Palette.ACCENT else 0xCCFFFFFF.toInt()
                c.drawRect(box, line)
                if (n == picked) {
                    dot.color = Palette.ACCENT
                    c.drawCircle(box.right, box.bottom, context.dp(9).toFloat(), dot)
                }
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (frame == null) return false
            val p = place()
            val x = ((e.x - p.left) / p.width()).coerceIn(0f, 1f)
            val y = ((e.y - p.top) / p.height()).coerceIn(0f, 1f)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    x0 = x
                    y0 = y
                    val near = context.dp(28)
                    val sel = list.getOrNull(picked)
                    val corner = sel != null && kotlin.math.hypot((sel.r - x) * p.width(), (sel.b - y) * p.height()) < near
                    val hit = list.indices.lastOrNull { n -> list[n].let { x in it.l..it.r && y in it.t..it.b } }
                    when {
                        corner -> mode = 3
                        hit != null -> { mode = 2; picked = hit }
                        else -> { mode = 1; picked = -1 }
                    }
                    was = list.getOrNull(picked)
                }
                MotionEvent.ACTION_MOVE -> {
                    val a = was
                    if (mode == 1 && a == null) {
                        if (kotlin.math.abs(x - x0) > 0.02f || kotlin.math.abs(y - y0) > 0.02f) {
                            list.add(RArea(x0, y0, x0, y0, 0, durMs))
                            picked = list.lastIndex
                            was = list[picked]
                        }
                    }
                    if (picked in list.indices && was != null) list[picked] = when (mode) {
                        1 -> list[picked].copy(l = minOf(x0, x), t = minOf(y0, y), r = maxOf(x0, x), b = maxOf(y0, y))
                        3 -> list[picked].copy(r = maxOf(x, was!!.l + Remake.MIN_AREA), b = maxOf(y, was!!.t + Remake.MIN_AREA))
                        else -> {
                            val o = was!!
                            val dx = (x - x0).coerceIn(-o.l, 1f - o.r)
                            val dy = (y - y0).coerceIn(-o.t, 1f - o.b)
                            list[picked].copy(l = o.l + dx, t = o.t + dy, r = o.r + dx, b = o.b + dy)
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (picked in list.indices) list[picked] = Remake.cleanArea(list[picked], durMs)
                    mode = 0
                    was = null
                    onPick(picked)
                }
            }
            invalidate()
            return true
        }
    }
}

/** Share target "Create a video from this one": straight to the form of the section with the shared link. */
class RemakeShareActivity : LumenBase() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.dataString ?: ""
        L.i("remake", "shared: ${text.take(200)}")
        if (!Settings.wizardDone) Settings.wizardDone = true
        Nav.show(this, RemakeActivity.newIntent(this, text))
        finish()
    }
}
