/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.CancellationException

/**
 * Studio section "🧩 HTML5": a series of videos made of HTML5 pages with a voice-over. The author loads a template page
 * made in Gemini or another AI once; for every next video Gemini continues it with the same heroes and a new text. The
 * voice is the author's own (teleprompter) or Gemini's; [HtmlHost] draws the page frame by frame into an MP4.
 */
class HtmlActivity : LumenBase() {
    companion object {
        private const val EXTRA_PID = "pid"
        private const val REQ_HTML = 7440
        private const val REQ_MIC = 7441
        private const val REQ_AUDIO = 7442
        private const val FPS = 30
        /** Silence after the last word. */
        private const val TAIL_MS = 400L
        private const val TASK = "html_"

        fun open(ctx: Context, pid: String? = null) = ctx.startActivity(Intent(ctx, HtmlActivity::class.java).putExtra(EXTRA_PID, pid))
    }

    private val store by lazy { HtmlStore(File(filesDir, "lumen/studio/html5")) }
    private val host by lazy { HtmlHost(this) }
    private var pid: String? = null
    private var eid = ""
    private val project: HtmlProject? get() = pid?.let { store.get(it) }

    /** "", "preview" or "render": the page is being drawn on this screen. */
    private var busy = ""
    @Volatile private var cancel = false
    private var taskSeen = false
    private var status: TextView? = null
    private var stageBox: FrameLayout? = null
    private var previews: List<Bitmap> = emptyList()
    private var lastError = ""
    private var note = ""

    private var textBox: EditText? = null
    private var topicBox: EditText? = null
    private var wishBox: EditText? = null
    private var topic = ""
    private var wish = ""
    private var nextOpen = false

    private var found: String? = null
    private var copied: String? = null
    private var recorder: StudioRecorder? = null
    private var player: MediaPlayer? = null

    private var full: Boolean
        get() = Lumen.prefs.getBoolean("html5_full", true)
        set(v) = Lumen.prefs.edit().putBoolean("html5_full", v).apply()
    private var seconds: Int
        get() = Lumen.prefs.getInt("html5_seconds", 30)
        set(v) = Lumen.prefs.edit().putInt("html5_seconds", v).apply()

    private val watcher: () -> Unit = {
        val task = pid?.let { BgTasks.find(TASK + it) }
        if (busy.isEmpty() && !isDestroyed) {
            if ((task != null) != taskSeen) render() else if (task != null) status?.text = task.message.ifBlank { task.title }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pid = savedInstanceState?.getString("html_pid") ?: intent.getStringExtra(EXTRA_PID)
        eid = savedInstanceState?.getString("html_eid").orEmpty()
        BgTasks.watchers += watcher
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("html_pid", pid)
        outState.putString("html_eid", eid)
    }

    override fun onPause() {
        saveInputs()
        super.onPause()
    }

    override fun onDestroy() {
        BgTasks.watchers -= watcher
        cancel = true
        recorder?.stop()
        recorder = null
        stopPlayer()
        host.destroy()
        super.onDestroy()
    }

    override fun navigateUp() {
        if (busy.isNotEmpty()) {
            cancel = true
            return
        }
        if (pid == null) return finish()
        saveInputs()
        stopPlayer()
        pid = null
        eid = ""
        forget()
        render()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = navigateUp()

    private fun forget() {
        previews = emptyList()
        lastError = ""
        note = ""
        topic = ""
        wish = ""
        nextOpen = false
        found = null
    }

    private fun now() = System.currentTimeMillis()

    private fun saveInputs() {
        topicBox?.let { topic = it.text.toString() }
        wishBox?.let { wish = it.text.toString() }
        val p = pid ?: return
        val s = textBox?.text?.toString() ?: return
        if (eid.isNotEmpty() && store.get(p)?.episodes?.firstOrNull { it.id == eid }?.text != s) store.editEpisode(p, eid, now()) { it.copy(text = s) }
    }

    private fun render() {
        if (busy.isNotEmpty()) return
        saveInputs()
        textBox = null
        topicBox = null
        wishBox = null
        status = null
        val p = project
        if (p == null) {
            pid = null
            projects()
        } else show(p)
    }

    // ---------- projects ----------

    private fun projects() {
        taskSeen = false
        val c = Col(this)
        c.muted(t("Ролики из HTML5-анимаций с озвучкой. Проект — это серия с одними героями: загрузите шаблон из Gemini или другого ИИ один раз, а новые выпуски Gemini сделает по нему.",
            "Videos of HTML5 animations with a voice-over. A project is a series with the same heroes: load a template from Gemini or another AI once, and Gemini makes the next videos by it."))
        c.button(t("➕ Новый проект", "➕ New project"), primary = true) { newProject() }
        val all = store.list()
        if (all.isEmpty()) c.empty(t("Проектов пока нет", "No projects yet"), t("Создайте первый — внутри будет короткая инструкция, как получить шаблон.", "Create the first one — it explains how to get a template."))
        all.forEach { p ->
            c.card {
                add(text(ctx, p.name, Type.TITLE_M, bold = true), 0)
                muted(p.aspect.label + " · " + (if (p.episodes.isEmpty()) t("шаблон не загружен", "no template yet") else t("роликов: ", "videos: ") + p.episodes.size) + " · " + Fmt.dateTime(p.updated))
                row(
                    btn(ctx, t("Открыть", "Open"), style = BtnStyle.TONAL) { enter(p.id) },
                    btn(ctx, t("Имя", "Name"), style = BtnStyle.TEXT) {
                        prompt(t("Название проекта", "Project name"), "", p.name) { n -> if (n.isNotBlank()) store.edit(p.id, now()) { it.copy(name = n.trim()) }; render() }
                    },
                    btn(ctx, t("Копия", "Copy"), style = BtnStyle.TEXT) {
                        Lumen.async({ store.duplicate(p.id, p.name + t(" (копия)", " (copy)"), now()) }, { err(it) }) { if (!isDestroyed) render() }
                    },
                    btn(ctx, "🗑", style = BtnStyle.TEXT) {
                        confirm(t("Удалить проект «${p.name}»?", "Delete the project \"${p.name}\"?"),
                            t("Удалятся шаблон, ролики и озвучка внутри проекта. Видео в галерее останутся.", "The template, videos and voice-overs of the project will be deleted. Videos in the gallery stay."),
                            t("Удалить", "Delete"), danger = true) {
                            store.delete(p.id)
                            render()
                        }
                    }.apply { contentDescription = t("Удалить", "Delete") }
                )
            }
        }
        page(t("🧩 HTML5-ролики", "🧩 HTML5 videos"), c.root, keepScroll = true)
    }

    private fun enter(id: String) {
        forget()
        pid = id
        eid = store.get(id)?.episodes?.lastOrNull()?.id.orEmpty()
        render()
    }

    private fun newProject() {
        var aspect = StudioAspect.PORTRAIT
        bottomSheet(t("Новый проект", "New project")) { dismiss ->
            val name = edit(t("Название серии", "Name of the series"))
            add(text(ctx, t("Кадр", "Frame"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
            add(choiceChips(ctx, StudioAspect.entries.map { it to it.label }, aspect) { aspect = it }, 4)
            button(t("Создать", "Create"), primary = true) {
                dismiss()
                enter(store.create(name.text.toString().ifBlank { t("Моя серия", "My series") }, aspect, now()).id)
            }
        }
    }

    // ---------- a project ----------

    private fun show(p: HtmlProject) {
        val e = p.episodes.firstOrNull { it.id == eid } ?: p.episodes.lastOrNull()
        eid = e?.id.orEmpty()
        val task = BgTasks.find(TASK + p.id)
        taskSeen = task != null
        val c = Col(this)
        if (task != null) c.card {
            status = add(text(ctx, task.message.ifBlank { task.title }, 15f, bold = true), 0)
            add(busyBar(ctx), 8)
            muted(t("Можно свернуть приложение: результат появится в проекте.", "You may leave the app: the result will appear in the project."))
            button(t("Остановить", "Stop"), style = BtnStyle.OUTLINED) { BgTasks.stop(task) }
        }
        val idle = task == null
        if (lastError.isNotBlank()) c.add(text(this, "✗ $lastError", 14f, color = Palette.BAD), 8)
        if (note.isNotBlank()) c.p(note, 14f)
        if (idle) clipCard(c, p, e)
        if (e == null) template(c, p, idle) else {
            if (p.episodes.size > 1) c.chips(p.episodes.map { x ->
                chip(this, (if (x.saved.isNotBlank()) "✅ " else "") + x.name, x.id == e.id) {
                    saveInputs()
                    // the boxes belong to the episode shown before
                    textBox = null
                    eid = x.id
                    previews = emptyList()
                    lastError = ""
                    note = ""
                    stopPlayer()
                    render()
                }
            })
            episode(c, p, e, idle)
            next(c, p, idle)
        }
        page(p.name, c.root, keepScroll = true)
    }

    /** An empty project: the template to load and how to get it. */
    private fun template(c: Col, p: HtmlProject, idle: Boolean) {
        c.card {
            add(text(ctx, t("1. Загрузите HTML5-шаблон", "1. Load the HTML5 template"), Type.TITLE_M, bold = true), 0)
            muted(t("Файл .html с анимацией, который сделал Gemini, ChatGPT, Claude или другой ИИ. Его герои и стиль станут основой серии.",
                "An .html file with an animation made by Gemini, ChatGPT, Claude or another AI. Its heroes and style become the base of the series."))
            if (idle) row(
                btn(ctx, t("📂 Загрузить файл", "📂 Load a file"), primary = true) { pick(REQ_HTML, "*/*") },
                btn(ctx, t("📥 Вставить код", "📥 Paste the code"), style = BtnStyle.TONAL) { paste(null) }
            )
        }
        c.card {
            add(text(ctx, t("Нет шаблона? Сделайте его в Gemini за пару минут", "No template? Make one in Gemini in a couple of minutes"), Type.TITLE_M, bold = true), 0)
            p(t("① Напишите ниже, о чём серия и какие герои (можно оставить пустым).\n② «⧉ Скопировать запрос» и вставьте его в Gemini. Лучше включить модель Pro.\n③ Посмотрите результат, попросите поправить героев, если нужно.\n④ Скачайте файл .html и загрузите его здесь. Или скопируйте весь код и вернитесь — Lumen увидит его в буфере.",
                "① Write below what the series is about and who the heroes are (may stay empty).\n② Tap \"⧉ Copy the request\" and paste it into Gemini. The Pro model is better.\n③ Look at the result and ask to change the heroes if needed.\n④ Download the .html file and load it here. Or copy the whole code and come back — Lumen sees it in the clipboard."), 15f)
            topicBox = edit(t("О чём серия, какие герои и стиль", "What the series is about, heroes and style"), topic, multiline = true)
            button(t("⧉ Скопировать запрос", "⧉ Copy the request"), style = BtnStyle.TONAL) {
                saveInputs()
                copyRequest(HtmlShow.newBrief(topic, "", seconds, langName(topic), p.aspect))
            }
            chats()
            muted(t("Готовая анимация без нашего запроса тоже подойдёт: рамку телефона и кнопки Lumen уберёт сам.", "A ready animation made without our request works too: Lumen removes the phone frame and the buttons."))
        }
    }

    private fun Col.chats() = row(
        btn(ctx, "Gemini", style = BtnStyle.OUTLINED) { openUrl("https://gemini.google.com/app") },
        btn(ctx, "ChatGPT", style = BtnStyle.OUTLINED) { openUrl("https://chatgpt.com/") },
        btn(ctx, "Claude", style = BtnStyle.OUTLINED) { openUrl("https://claude.ai/new") }
    )

    private fun info(p: HtmlProject, e: HtmlEpisode): HtmlShow.Info = HtmlShow.info(store.html(p.id, e.id)).let { if (e.pageMs > 0) it.copy(durationMs = e.pageMs) else it }

    private fun episode(c: Col, p: HtmlProject, e: HtmlEpisode, idle: Boolean) {
        val html = store.html(p.id, e.id)
        val i = info(p, e)
        // 1. the animation
        c.card {
            add(text(ctx, (if (p.template?.id == e.id) "⭐ " else "") + e.name, Type.TITLE_M, bold = true), 0)
            muted(t("Анимация ", "Animation ") + Studio.clock(i.durationMs) + (if (i.scenes.isNotEmpty()) t(" · сцен: ", " · scenes: ") + i.scenes.size else "") +
                (if (i.heroes.isNotEmpty()) " · " + i.heroes.joinToString(", ") else "") + (if (p.template?.id == e.id) t(" · шаблон серии", " · template of the series") else ""))
            HtmlShow.problems(html).forEach { muted("⚠ $it") }
            if (previews.isNotEmpty()) add(thumbs(previews), 8)
            if (idle) {
                row(
                    btn(ctx, t("👁 Кадры", "👁 Frames"), style = BtnStyle.TONAL) { preview() },
                    btn(ctx, t("🛠 Исправить", "🛠 Fix"), style = BtnStyle.TEXT) { fixSheet(p, e) },
                    btn(ctx, t("⋯ Ещё", "⋯ More"), style = BtnStyle.TEXT) { more(p, e, i) }
                )
                if (!i.known) {
                    muted(t("В этом файле нет текста диктора и разметки сцен. Напишите текст ниже сами — анимация растянется под голос. Или пусть Gemini подготовит файл: добавит текст и привяжет сцены к словам, не меняя картинку.",
                        "This file has no voice-over text and no scene marks. Write the text below yourself — the animation is stretched to the voice. Or let Gemini prepare the file: it adds a text and ties the scenes to the words without changing the picture."))
                    button(t("✨ Подготовить под озвучку", "✨ Prepare for the voice-over"), style = BtnStyle.TONAL) {
                        fix(p, e, "Приведи страницу к протоколу lumen.html: добавь паспорт со сценами и текстом диктора к тому, что происходит в кадре, и сделай тайминг от window.LUMEN. Внешний вид, героев и движения не меняй.")
                    }
                }
            }
        }
        // 2. the voice
        c.card {
            add(text(ctx, t("🎙 Озвучка", "🎙 Voice-over"), Type.TITLE_M, bold = true), 0)
            textBox = edit(t("Текст диктора: абзац на сцену", "Voice-over text: a paragraph per scene"), e.text, multiline = true)
            val says = HtmlShow.paragraphs(e.text)
            if (says.isNotEmpty()) muted(t("≈${Studio.clock(HtmlShow.speechMs(e.text))} речи", "≈${Studio.clock(HtmlShow.speechMs(e.text))} of speech") +
                (if (i.scenes.isNotEmpty() && says.size != i.scenes.size) t(" · абзацев ${says.size}, а сцен ${i.scenes.size}: сцены не совпадут со словами", " · ${says.size} paragraphs for ${i.scenes.size} scenes: the scenes will not match the words") else ""))
            if (idle) button(t("✍ Текст от ИИ: промпты и шаблоны", "✍ Text by the AI: prompts and templates"), style = BtnStyle.TEXT) { textSheet(p, e) }
            if (hasVoice(p, e)) {
                muted("✓ " + voiceName(e) + " · " + Studio.clock(e.voiceMs) + if (e.voiced.trim() != e.text.trim()) t(" · текст изменён — озвучьте заново", " · the text has changed — voice it again") else "")
                button(if (player != null) t("⏹ Стоп", "⏹ Stop") else t("▶ Послушать", "▶ Listen"), style = BtnStyle.TEXT) { listen(store.voiceFile(p.id, e.id)) }
            }
            muted("Gemini: " + (if (p.cast.on) t("🎭 голоса по ролям", "🎭 voices by roles") else MyVoices.nameOf(StudioPrefs.geminiVoice)) + " · " + VoiceTone.label(VoiceTone.of(StudioPrefs.tone), Settings.lang == "ru"))
            if (idle) {
                row(
                    btn(ctx, t("⏺ Записать с суфлёром", "⏺ Record with the teleprompter"), style = BtnStyle.TONAL) { startRecord() },
                    btn(ctx, t("✨ Озвучить в Gemini", "✨ Voice with Gemini"), style = BtnStyle.TONAL) { voiceGemini(p, e.id) }
                )
                row(
                    btn(ctx, t("⚙ Как озвучить", "⚙ How to voice"), style = BtnStyle.TEXT) { voiceSheet(p, e.id) },
                    btn(ctx, t("📂 Из файла", "📂 From a file"), style = BtnStyle.TEXT) {
                        if (needText(e.id) != null) pick(REQ_AUDIO, "audio/*")
                    }
                )
            }
        }
        // 3. the video
        c.card {
            add(text(ctx, t("🎬 Видео", "🎬 Video"), Type.TITLE_M, bold = true), 0)
            val voice = hasVoice(p, e)
            val pl = plan(p, e, i)
            muted(when {
                !voice -> t("Озвучки ещё нет: соберётся ролик без звука.", "No voice-over yet: the video will have no sound.")
                pl.live -> t("Сцены идут точно под голос.", "The scenes follow the voice exactly.")
                else -> {
                    val (a, b) = pl.clock.speeds()
                    if (e.fit == HtmlShow.Fit.AUTO || e.fit == HtmlShow.Fit.STRETCH) t("Анимация подгоняется под голос, скорость ", "The animation is fitted to the voice, speed ") + "×%.1f".format(a) + (if (b - a > 0.15) "–%.1f".format(b) else "") +
                        (if (a < 0.6) t(" — будет заметно замедленно: попросите Gemini подготовить файл под озвучку", " — visibly slow: ask Gemini to prepare the file for the voice-over") else "")
                    else t("Анимация идёт со своей скоростью.", "The animation keeps its own speed.")
                }
            })
            if (idle) {
                if (voice && !pl.live) spinner(t("Анимация и голос", "Animation and voice"), listOf(
                    HtmlShow.Fit.AUTO to t("Подогнать под голос", "Fit to the voice"), HtmlShow.Fit.LOOP to t("Повторять по кругу", "Repeat in a loop"),
                    HtmlShow.Fit.HOLD to t("Один раз, потом последний кадр", "Once, then the last frame")), e.fit) { f ->
                    if (f != e.fit) {
                        saveInputs()
                        store.editEpisode(p.id, e.id, now()) { it.copy(fit = f) }
                        render()
                    }
                }
                check(t("Полное качество 1080p (без него 720p — быстрее)", "Full quality 1080p (720p without it — faster)"), full) { full = it }
                button(t("🎬 Собрать видео", "🎬 Build the video"), primary = true) { build() }
            }
            val f = store.videoFile(p.id, e.id)
            if (e.saved.isNotBlank() && f.exists()) {
                p("✅ " + e.saved, 14f)
                row(
                    btn(ctx, t("▶ Открыть", "▶ Open"), style = BtnStyle.TONAL) { openVideoFile(f) },
                    btn(ctx, t("Поделиться", "Share"), style = BtnStyle.TONAL) { ReportKit.share(this@HtmlActivity, f, false, e.name + ".mp4", "video/mp4") },
                    btn(ctx, t("✏️ В редактор", "✏️ To the editor"), style = BtnStyle.TEXT) { StudioEditorActivity.open(ctx, f, e.words) }
                )
                muted(t("Музыку, субтитры и звуки добавьте в редакторе.", "Add music, subtitles and sounds in the editor."))
            }
        }
    }

    /** The next video of the series: Gemini continues the template. */
    private fun next(c: Col, p: HtmlProject, idle: Boolean) {
        val tpl = p.template ?: return
        c.section(t("➕ Новый ролик с этими героями", "➕ New video with these heroes"), "", nextOpen, {
            saveInputs()
            nextOpen = it
            render()
        }) {
            muted(t("Gemini возьмёт шаблон «${tpl.name}»: те же герои, стиль и движения, но новая тема, сцены и текст диктора.",
                "Gemini takes the template \"${tpl.name}\": the same heroes, style and moves with a new topic, scenes and voice-over text."))
            topicBox = edit(t("Тема нового ролика", "Topic of the new video"), topic, multiline = true)
            wishBox = edit(t("Пожелания: что делают герои, тон (по желанию)", "Wishes: what the heroes do, the tone (optional)"), wish, multiline = true)
            if (ClipsKit.FULL) button(t("📚 Готовые промпты и мои", "📚 Ready prompts and mine"), style = BtnStyle.TEXT) {
                ClipsKit.templates(this@HtmlActivity, { wishBox?.text?.toString().orEmpty() }) { wishBox?.setText(it) }
            }
            spinner(t("Длина", "Length"), listOf(15, 20, 30, 45, 60, 90).map { it to t("$it с", "$it s") }, seconds) { seconds = it }
            if (idle) {
                button(t("✨ Продолжить шаблон в Gemini", "✨ Continue the template with Gemini"), primary = true) { continueTemplate(p) }
                button(t("⧉ Сделать в чате (Gemini, ChatGPT, Claude)", "⧉ Do it in a chat (Gemini, ChatGPT, Claude)"), style = BtnStyle.TEXT) { chatSheet(p, tpl) }
                row(
                    btn(ctx, t("📂 Загрузить файл", "📂 Load a file"), style = BtnStyle.TEXT) { pick(REQ_HTML, "*/*") },
                    btn(ctx, t("📥 Вставить код", "📥 Paste the code"), style = BtnStyle.TEXT) { paste(null) }
                )
            }
        }
    }

    private fun chatSheet(p: HtmlProject, tpl: HtmlEpisode) {
        saveInputs()
        bottomSheet(t("Запрос для чата", "Request for a chat")) { dismiss ->
            muted(t("Вставьте запрос в чат, скопируйте ответ и вернитесь — Lumen увидит код в буфере. Или скачайте файл и загрузите его.",
                "Paste the request into the chat, copy the answer and come back — Lumen sees the code in the clipboard. Or download the file and load it."))
            button(t("⧉ Для чата, где сделан шаблон (коротко)", "⧉ For the chat that made the template (short)"), style = BtnStyle.TONAL) {
                dismiss()
                copyRequest(HtmlShow.nextBrief(null, topic, wish, seconds, langName(topic), p.aspect))
            }
            button(t("⧉ Для нового чата (с кодом шаблона)", "⧉ For a new chat (with the template code)"), style = BtnStyle.TONAL) {
                dismiss()
                copyRequest(HtmlShow.nextBrief(store.html(p.id, tpl.id), topic, wish, seconds, langName(topic), p.aspect))
            }
            chats()
        }
    }

    private fun more(p: HtmlProject, e: HtmlEpisode, i: HtmlShow.Info) = bottomSheet(e.name) { dismiss ->
        fun act(s: String, f: () -> Unit) = button(s, style = BtnStyle.TEXT) {
            dismiss()
            saveInputs()
            f()
        }
        if (p.template?.id != e.id) act(t("⭐ Сделать шаблоном серии", "⭐ Make it the template of the series")) {
            store.edit(p.id, now()) { it.copy(templateId = e.id) }
            render()
        }
        act(t("✎ Название ролика", "✎ Name of the video")) {
            prompt(t("Название ролика", "Name of the video"), "", e.name) { n -> if (n.isNotBlank()) store.editEpisode(p.id, e.id, now()) { it.copy(name = n.trim()) }; render() }
        }
        act(t("⧉ Та же анимация, другая озвучка", "⧉ The same animation, another voice-over")) {
            store.add(p.id, store.html(p.id, e.id), e.topic, now(), e.name + " · 2")?.let { eid = it.id }
            textBox = null
            render()
        }
        if (!i.live) act(t("⏱ Длина анимации: ", "⏱ Length of the animation: ") + Studio.clock(i.durationMs)) {
            prompt(t("Длина анимации, секунд", "Length of the animation, seconds"), t("0 — определить по коду", "0 — by its code"), (i.durationMs / 1000.0).toString()) { s ->
                val v = s.trim().replace(',', '.').toDoubleOrNull() ?: return@prompt toast(t("Нужно число", "A number is needed"))
                store.editEpisode(p.id, e.id, now()) { it.copy(pageMs = (v.coerceIn(0.0, 600.0) * 1000).toLong()) }
                render()
            }
        }
        act(t("⧉ Скопировать код HTML", "⧉ Copy the HTML code")) {
            copy(store.html(p.id, e.id))
            toast(t("Код скопирован", "Code copied"))
        }
        act(t("↗ Поделиться файлом HTML", "↗ Share the HTML file")) { ReportKit.share(this@HtmlActivity, store.htmlFile(p.id, e.id), false, e.name + ".html", "text/html") }
        act(t("🗑 Удалить ролик", "🗑 Delete the video")) {
            confirm(t("Удалить «${e.name}»?", "Delete \"${e.name}\"?"), if (p.template?.id == e.id && p.episodes.size > 1) t("Это шаблон серии: им станет первый из оставшихся роликов.", "It is the template of the series: the first of the other videos becomes it.") else "",
                t("Удалить", "Delete"), danger = true) {
                stopPlayer()
                textBox = null
                store.removeEpisode(p.id, e.id, now())
                previews = emptyList()
                eid = ""
                render()
            }
        }
    }

    // ---------- pages in: file, clipboard, AI ----------

    private fun pick(req: Int, mime: String) {
        saveInputs()
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime), req)
        } catch (e: Exception) {
            err(e)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val p = pid ?: return
        when (requestCode) {
            REQ_HTML -> Lumen.async({
                contentResolver.openInputStream(uri)!!.use { s ->
                    // a wrong pick (a video, an archive) is not read to the end
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = s.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > HtmlShow.MAX_HTML * 4) error(t("Файл слишком большой для HTML-анимации", "The file is too large for an HTML animation"))
                    }
                    HtmlShow.extract(String(out.toByteArray(), Charsets.UTF_8).removePrefix("\uFEFF"))
                }.also { if (it.isBlank()) error(t("В файле нет HTML-страницы. Выберите файл .html, который сделал ИИ.", "There is no HTML page in the file. Pick the .html file made by the AI.")) }
            }, { err(it) }) { take(p, it) }
            REQ_AUDIO -> {
                val id = eid
                val says = needText(id) ?: return
                voiceTask(p, id, "file", t("Озвучка из файла", "Voice-over from a file")) {
                    val pcm = StudioAudio.decode(applicationContext, uri)
                    HtmlVoice.recorded(says, pcm.data, pcm.rate, emptyList())
                }
            }
        }
    }

    /** A new video of the project [p] with this page. */
    private fun take(p: String, html: String) {
        saveInputs()
        val e = store.add(p, html, topic.trim(), now()) ?: return
        if (isDestroyed || pid != p) return
        textBox = null
        topicBox = null
        wishBox = null
        forget()
        eid = e.id
        found = null
        render()
        if (!HtmlShow.isCut(html)) preview()
    }

    private fun clip(): String? = try {
        getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
    } catch (e: Exception) {
        null
    }

    private fun copy(s: String) {
        copied = s
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("lumen", s))
    }

    private fun copyRequest(user: String) = try {
        copy(RelayText.request("studio_html", HtmlShow.SYSTEM, user, false, null, false, ""))
        toast(t("Запрос скопирован — вставьте его в чат", "Request copied — paste it into the chat"))
    } catch (e: Exception) {
        err(e)
    }

    private fun paste(given: String?) {
        val s = given ?: clip()
        val p = pid ?: return
        if (!HtmlShow.looksLikePage(s)) return toast(t("В буфере нет кода HTML-страницы", "There is no HTML page code in the clipboard"))
        copied = s
        found = null
        take(p, HtmlShow.extract(s!!))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android lets an app read the clipboard only while it has focus
        val p = pid ?: return
        if (!hasFocus || busy.isNotEmpty() || recorder != null) return
        val c = clip() ?: return
        if (c == found || c == copied || !HtmlShow.looksLikePage(c)) return
        val h = HtmlShow.extract(c)
        if (store.get(p)?.episodes.orEmpty().any { store.html(p, it.id) == h }) return
        found = c
        render()
    }

    private fun clipCard(c: Col, p: HtmlProject, e: HtmlEpisode?) {
        val f = found ?: return
        c.card {
            add(text(ctx, t("📋 В буфере HTML-страница от ИИ", "📋 An HTML page from an AI in the clipboard"), Type.TITLE_M, bold = true), 0)
            muted(HtmlShow.info(HtmlShow.extract(f)).title.ifBlank { t("без названия", "untitled") })
            row(*listOfNotNull(
                btn(ctx, if (e == null) t("✓ Взять шаблоном", "✓ Use as the template") else t("➕ Новый ролик", "➕ New video"), primary = true) { paste(f) },
                e?.let { btn(ctx, t("↻ Заменить код «${it.name.take(16)}»", "↻ Replace the code of \"${it.name.take(16)}\""), style = BtnStyle.TONAL) {
                    copied = f
                    found = null
                    replaced(p.id, it.id, HtmlShow.extract(f))
                } },
                btn(ctx, t("Не то", "Not this"), style = BtnStyle.TEXT) {
                    copied = f
                    found = null
                    render()
                }
            ).toTypedArray())
        }
    }

    private fun replaced(p: String, id: String, html: String) {
        saveInputs()
        store.replace(p, id, html, now())
        if (isDestroyed || pid != p) return
        // the text may have changed with the page
        textBox = null
        eid = id
        previews = emptyList()
        lastError = ""
        render()
        preview()
    }

    private fun langName(s: String): String = Studio.langName(lang(s))
    private fun lang(s: String): String = Studio.voiceLang(StudioPrefs.voiceLang, EdgeTts.detectLang(s), Settings.lang)

    /** Asks for a page; an answer that ends too early is continued (worker thread). */
    private fun ask(task: BgTasks.Task, prov: Provider, user: String): String {
        fun call(u: String) = Llm.complete(prov, prov.smartModel, HtmlShow.SYSTEM, u, maxTokens = if (prov.kind == ApiKind.GEMINI) 60_000 else 32_000,
            task = "studio_html", pid = "studio", media = MediaOpts(thinkingLevel = "low"))
        var r = call(user)
        var got = r.text
        var k = 0
        while (HtmlShow.isCut(got) && k++ < 2) {
            task.message = t("Ответ длинный — Gemini дописывает конец…", "A long answer — Gemini is writing the rest…")
            r = call(user + "\n\n" + HtmlShow.continueBrief(got) + "\n\nВЕСЬ ТВОЙ ОТВЕТ ДО ОБРЫВА:\n" + got)
            // some models start the page over
            got = if (r.text.contains("<!DOCTYPE", true)) r.text else HtmlShow.join(got, r.text)
        }
        val html = HtmlShow.extract(got)
        if (html.isBlank()) error(t("ИИ не прислал HTML-страницу. Ответ — в журнале ИИ.", "The AI sent no HTML page. The answer is in the AI journal."))
        if (HtmlShow.isCut(html)) error(t("Ответ ИИ оборвался: код страницы неполный. Попробуйте ролик короче или сделайте его в чате.", "The AI answer was cut: the page is incomplete. Try a shorter video or do it in a chat."))
        return html
    }

    /** Gemini first (the section is built around it), another connected AI without its key. */
    private fun provider(): Provider = Provider.GEMINI.takeIf { it.isConfigured } ?: AiTasks.requireProvider()

    private fun aiTask(p: HtmlProject, title: String, user: () -> String, done: (String) -> Unit) {
        val prov = try { provider() } catch (e: Exception) { return err(e) }
        lastError = ""
        note = ""
        BgTasks.run(this, TASK + p.id, title, BgTasks.reopen(this).putExtra(EXTRA_PID, p.id), { task ->
            task.message = "$title… " + t("обычно 1–4 минуты", "usually 1–4 minutes")
            ask(task, prov, user())
        }, { e -> if (!isDestroyed) { render(); err(e) } }) { html ->
            // after the task has left the list: the page is drawn right away
            Lumen.ui { done(html) }
        }
        render()
    }

    private fun continueTemplate(p: HtmlProject) {
        saveInputs()
        val tpl = p.template ?: return
        if (topic.isBlank()) return toast(t("Напишите тему нового ролика", "Write the topic of the new video"))
        val (tp, w, s, l) = listOf(topic, wish, seconds.toString(), langName(topic))
        aiTask(p, t("Gemini продолжает шаблон", "Gemini continues the template"), { HtmlShow.nextBrief(store.html(p.id, tpl.id), tp, w, s.toInt(), l, p.aspect) }) { html ->
            if (isDestroyed || pid != p.id) store.add(p.id, html, tp.trim(), now()) else {
                topic = tp
                topicBox = null
                take(p.id, html)
            }
        }
    }

    private fun fixSheet(p: HtmlProject, e: HtmlEpisode) {
        saveInputs()
        bottomSheet(t("Исправить анимацию", "Fix the animation")) { dismiss ->
            if (lastError.isNotBlank()) muted("✗ $lastError")
            val box = edit(t("Что изменить: «Нова пусть машет рукой в конце»…", "What to change: \"let Nova wave at the end\"…"), "", multiline = true)
            fun ready(): String? = box.text.toString().trim().takeIf { it.isNotEmpty() || lastError.isNotBlank() }
                ?: null.also { toast(t("Напишите, что изменить", "Write what to change")) }
            button(t("✨ Исправить в Gemini", "✨ Fix with Gemini"), primary = true) {
                val s = ready() ?: return@button
                dismiss()
                fix(p, e, s)
            }
            button(t("⧉ Скопировать запрос для чата", "⧉ Copy the request for a chat"), style = BtnStyle.TEXT) {
                val s = ready() ?: return@button
                dismiss()
                copyRequest(HtmlShow.fixBrief(store.html(p.id, e.id), s, lastError, p.aspect))
            }
        }
    }

    private fun fix(p: HtmlProject, e: HtmlEpisode, wish: String) {
        val problem = lastError
        saveInputs()
        aiTask(p, t("Gemini правит анимацию", "Gemini is changing the animation"), { HtmlShow.fixBrief(store.html(p.id, e.id), wish, problem, p.aspect) }) { replaced(p.id, e.id, it) }
    }

    // ---------- voice ----------

    private fun hasVoice(p: HtmlProject, e: HtmlEpisode) = e.voiced.isNotBlank() && store.voiceFile(p.id, e.id).length() > 44

    private fun voiceName(e: HtmlEpisode) = when (e.voiceBy) {
        "mic" -> t("Ваша запись", "Your recording")
        "file" -> t("Из файла", "From a file")
        else -> "Gemini " + MyVoices.nameOf(e.voiceBy)
    }

    /** Paragraphs of the text on the screen; null (with a hint) without a text. */
    private fun needText(id: String): List<String>? {
        saveInputs()
        val says = HtmlShow.paragraphs(project?.episodes?.firstOrNull { it.id == id }?.text.orEmpty())
        return says.ifEmpty { null.also { toast(t("Сначала напишите текст диктора", "Write the voice-over text first")) } }
    }

    private fun voiceTask(p: String, id: String, by: String, title: String, make: (BgTasks.Task) -> HtmlVoice.Take) {
        val text = store.get(p)?.episodes?.firstOrNull { it.id == id }?.text ?: return
        stopPlayer()
        lastError = ""
        note = ""
        BgTasks.run(this, TASK + p, title, BgTasks.reopen(this).putExtra(EXTRA_PID, p), { task ->
            val r = make(task)
            HtmlVoice.writeWav(store.voiceFile(p, id), r.pcm, r.rate)
            store.editEpisode(p, id, now()) { it.copy(voiced = text, words = r.words, voiceMs = r.ms, voiceBy = by) }
        }, { e -> if (!isDestroyed) { render(); err(e) } }) { if (!isDestroyed) render() }
        render()
    }

    private fun style(lang: String): String = VoiceTone.direction(Prompts.get("studio_tts_note"), StudioPrefs.tone, StudioPrefs.rate,
        StudioPrefs.geminiWish, StudioPrefs.geminiMix, Studio.langName(lang))

    private fun voiceGemini(p: HtmlProject, id: String) {
        val says = needText(id) ?: return
        val narrator = GeminiVoice.voice(StudioPrefs.geminiVoice).name
        val model = StudioPrefs.geminiModel
        val order = ClipsKit.voiceOrder
        val lang = lang(says.joinToString(" "))
        val style = style(lang)
        voiceTask(p.id, id, narrator, t("Gemini озвучивает", "Gemini is voicing")) { task ->
            // the choices as they are now: the sheet may have changed them after the screen was drawn
            val now = store.get(p.id) ?: throw CancellationException()
            val e = now.episodes.firstOrNull { it.id == id } ?: throw CancellationException()
            val o = now.cast
            val key = CutsCast.key(says, emptyList(), o, narrator)
            val g = if (!o.used) null else e.given?.takeIf { it.of == key && it.who.size == says.size } ?: run {
                task.message = t("Gemini раздаёт роли и интонации…", "Gemini is giving out the roles and intonations…")
                val heroes = HtmlShow.info(store.html(p.id, id)).heroes
                HtmlVoice.roles(says, o, narrator, now.roles, e.name + if (heroes.isEmpty()) "" else ". Герои в кадре: " + heroes.joinToString(), key).also { c ->
                    store.edit(p.id, now()) { x ->
                        x.copy(roles = x.roles + c.roles.filter { VoiceCast.roleOf(x.roles, it.name) == null }, episodes = x.episodes.map { if (it.id == id) it.copy(given = c) else it })
                    }
                }
            }
            val voices = if (g == null || !o.on) says.map { narrator } else g.who.map { VoiceCast.voiceOf(g.roles, it, narrator) }
            HtmlVoice.gemini(says, voices, if (o.emote) g?.say.orEmpty() else emptyList(), model, order, style, lang, File(cacheDir, "html5_tts")) { task.message = it }
        }
    }

    /** The voice as in "🎬 Clips": manner, own wishes, several voices, own voices, models, the prompt. */
    private fun voiceSheet(p: HtmlProject, eid: String) {
        saveInputs()
        val ru = Settings.lang == "ru"
        bottomSheet(t("🎙 Как озвучить", "🎙 How to voice"), onDismiss = { stopPlayer(); if (!isDestroyed) render() }) { dismiss ->
            spinner(t("Голос", "Voice"), MyVoices.choices(ru), GeminiVoice.voice(StudioPrefs.geminiVoice).name) { StudioPrefs.geminiVoice = it }
            button(t("▶ Послушать голос", "▶ Listen to the voice"), style = BtnStyle.TONAL) { tryVoice() }
            muted(t("Новый пример — один запрос из дневного лимита, повторно — бесплатно.", "A new sample is one request of the daily limit, playing it again is free."))
            button(t("🎤 Мои голоса: придумать или скопировать", "🎤 My voices: invent or copy"), style = BtnStyle.TEXT) {
                dismiss()
                myVoices { if (!isDestroyed) voiceSheet(p, eid) }
            }
            ClipsKit.voiceManner(this@HtmlActivity, this) {}
            spinner(t("Темп речи", "Speech rate"), listOf(-10 to t("спокойно", "calm"), 0 to t("обычно", "normal"), 10 to t("бодро", "brisk"), 20 to t("быстро", "fast")), StudioPrefs.rate) { StudioPrefs.rate = it }

            h2(t("🎭 Герои и интонации", "🎭 Heroes and intonations"))
            castOptions(this, store.get(p.id)?.cast ?: p.cast) { o -> store.edit(p.id, now()) { it.copy(cast = o) } }
            val roles = store.get(p.id)?.roles.orEmpty()
            if (roles.isNotEmpty()) {
                muted(t("Голоса героев этой серии. Они одинаковы во всех роликах проекта.", "Voices of the heroes of this series, the same in all videos of the project."))
                rolesEditor(this, roles) { l ->
                    store.edit(p.id, now()) { x -> x.copy(roles = l, episodes = x.episodes.map { e -> e.copy(given = e.given?.let { g -> g.copy(roles = HtmlVoice.keep(g.roles, l)) }) }) }
                }
                button(t("✨ Раздать роли заново", "✨ Give out the roles anew"), style = BtnStyle.TEXT) {
                    store.edit(p.id, now()) { x -> x.copy(roles = emptyList(), episodes = x.episodes.map { it.copy(given = null) }) }
                    dismiss()
                    toast(t("Роли раздадутся при следующей озвучке", "The roles are given out at the next voicing"))
                }
            }

            h2(t("⚙ Модель и промпт", "⚙ Model and prompt"))
            val order = ClipsKit.voiceOrder
            if (order.isEmpty()) spinner(t("Модель голоса", "Voice model"), GeminiVoice.MODELS.map { it.first to t(it.second, it.third) }, StudioPrefs.geminiModel) { StudioPrefs.geminiModel = it }
            else muted("🥇 " + order.joinToString(" → ") { GeminiVoice.shortName(it) })
            if (ClipsKit.FULL) button(t("🥇 Свой порядок моделей", "🥇 Your own order of models"), style = BtnStyle.TEXT) {
                dismiss()
                ClipsKit.voiceModels(this@HtmlActivity) { if (!isDestroyed) voiceSheet(p, eid) }
            }
            button(t("📝 Промпт озвучки", "📝 Voice-over prompt"), style = BtnStyle.TEXT) {
                dismiss()
                promptSheet("studio_tts_note", t("📝 Промпт озвучки Gemini", "📝 Gemini voice-over prompt"),
                    t("Одна короткая фраза диктору, не больше ${VoiceTone.MOST} знаков. {lang} — язык, {tone} — тон, {pace} — темп, {emotions} — эмоции, {wish} — ваше пожелание.",
                        "One short sentence for the narrator, at most ${VoiceTone.MOST} letters. {lang}, {tone}, {pace}, {emotions}, {wish} — your wish.")) { voiceSheet(p, eid) }
            }
            muted(t("Голос, манера и модель общие со Студией, роли — свои у каждого проекта.", "The voice, manner and model are shared with the Studio, the roles belong to the project."))
            button(t("✨ Озвучить", "✨ Voice it"), primary = true) {
                dismiss()
                voiceGemini(p, eid)
            }
        }
    }

    private fun promptSheet(key: String, title: String, hint: String, back: () -> Unit) = bottomSheet(title) { dismiss ->
        muted(hint)
        val ed = edit(t("Шаблон промпта", "Prompt template"), Prompts.get(key), multiline = true)
        row(
            btn(ctx, t("Сбросить", "Reset"), style = BtnStyle.TEXT) {
                Prompts.set(key, "")
                dismiss()
                back()
            },
            btn(ctx, t("Сохранить", "Save"), primary = true) {
                Prompts.set(key, ed.text.toString())
                dismiss()
                back()
            }
        )
    }

    private fun tryVoice() {
        val name = GeminiVoice.voice(StudioPrefs.geminiVoice).name
        val model = StudioPrefs.geminiModel
        val order = ClipsKit.voiceOrder
        val lang = lang("")
        val style = style(lang)
        val f = File(cacheDir, "html5_tts/try_${name.hashCode()}_${(listOf(model, style, lang) + order).hashCode()}.wav")
        val sample = if (lang == "ru") "Привет! Я ${MyVoices.nameOf(name)}. Так будет звучать ваш ролик." else "Hi! I'm ${MyVoices.nameOf(name)}. This is how your video will sound."
        if (f.length() <= 44) toast(t("Gemini озвучивает пример…", "Gemini is voicing a sample…"))
        Lumen.async({
            if (f.length() <= 44) GeminiVoice.audio(Llm.speech(sample, name, model, style, "studio_tts_gemini_try", careful = true, order = order)).let { (pcm, rate) -> HtmlVoice.writeWav(f, pcm, rate) }
        }, { err(it) }) {
            stopPlayer()
            if (!isDestroyed) play(f)
        }
    }

    /** The text of the voice-over by the author's prompt: ready prompts and "Mine" are those of "🎬 Clips". */
    private fun textSheet(p: HtmlProject, e: HtmlEpisode) {
        saveInputs()
        bottomSheet(t("✍ Текст от ИИ", "✍ Text by the AI")) { dismiss ->
            muted(t("Анимация остаётся, меняются только слова: по реплике на сцену.", "The animation stays, only the words change: a line per scene."))
            val box = edit(t("Что озвучить: тема, тон, призыв в конце…", "What to say: the topic, tone, call at the end…"), Lumen.prefs.getString("html5_ask", "").orEmpty(), multiline = true)
            if (ClipsKit.FULL) button(t("📚 Готовые промпты и мои", "📚 Ready prompts and mine"), style = BtnStyle.TONAL) { ClipsKit.templates(this@HtmlActivity, { box.text.toString() }) { box.setText(it) } }
            comicPicker(this, p.cast.comic) { id -> store.edit(p.id, now()) { it.copy(cast = it.cast.copy(comic = id)) } }
            button(t("📝 Промпт текста", "📝 Prompt of the text"), style = BtnStyle.TEXT) {
                dismiss()
                promptSheet("studio_html_text", t("📝 Промпт текста", "📝 Prompt of the text"),
                    t("{prompt} — ваше задание, {seconds} и {words} — длина, {lang} — язык, {count} — сколько реплик, {now} — текст сейчас, {html} — код анимации.",
                        "{prompt} — your task, {seconds} and {words} — the length, {lang}, {count} — how many lines, {now} — the present text, {html} — the code.")) { textSheet(p, e) }
            }
            button(t("✨ Написать текст", "✨ Write the text"), primary = true) {
                val ask = box.text.toString().trim()
                if (ask.isEmpty()) return@button toast(t("Напишите задание или выберите готовый промпт", "Write a task or pick a ready prompt"))
                Lumen.prefs.edit().putString("html5_ask", ask).apply()
                dismiss()
                writeText(p, e, ask)
            }
        }
    }

    private fun writeText(p: HtmlProject, e: HtmlEpisode, ask: String) {
        val prov = try { provider() } catch (x: Exception) { return err(x) }
        val comic = store.get(p.id)?.cast?.comic.orEmpty()
        lastError = ""
        note = ""
        BgTasks.run(this, TASK + p.id, t("ИИ пишет текст", "The AI is writing the text"), BgTasks.reopen(this).putExtra(EXTRA_PID, p.id), {
            val i = info(p, e)
            val n = i.scenes.size
            val sec = i.durationMs / 1000
            val user = Prompts.fill("studio_html_text", mapOf("prompt" to ask, "seconds" to "$sec", "words" to "${Math.round(sec * HtmlShow.WORDS_PER_SEC)}", "lang" to langName(ask),
                "count" to if (n > 0) "Ровно $n реплик, по одной на сцену, по порядку." else "Раздели анимацию на 3–8 сцен по тому, что меняется в кадре, и напиши по реплике на каждую.",
                "now" to e.text.ifBlank { "—" }, "html" to store.html(p.id, e.id))) + VoiceCast.comicRule(comic)
            val lines = LlmJson.call(prov, prov.smartModel, "Ты сценарист коротких видео. Отвечаешь только JSON.", user, "studio_html_text", "studio", 8_000,
                { HtmlShow.lines(it, n) }, hint = "{\"lines\":[\"…\"]}", fullRetries = 2).value
            store.editEpisode(p.id, e.id, now()) { it.copy(text = lines.joinToString("\n\n")) }
        }, { x -> if (!isDestroyed) { render(); err(x) } }) {
            if (!isDestroyed) {
                // the box still shows the old text
                if (eid == e.id) textBox = null
                note = "✅ " + t("Текст готов: проверьте его и озвучьте.", "The text is ready: check it and voice it.")
                render()
            }
        }
        render()
    }

    private fun stopPlayer() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
    }

    private fun listen(f: File) {
        if (player != null) stopPlayer() else play(f)
        render()
    }

    private fun play(f: File) {
        try {
            player = MediaPlayer().apply {
                setDataSource(f.absolutePath)
                setOnCompletionListener {
                    stopPlayer()
                    if (!isDestroyed) render()
                }
                prepare()
                start()
            }
        } catch (e: Exception) {
            stopPlayer()
            err(e)
        }
    }

    private fun startRecord() {
        val says = needText(eid) ?: return
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        stopPlayer()
        record(pid ?: return, eid, says)
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startRecord()
        else toast(t("Без доступа к микрофону запись невозможна", "Recording needs microphone access"))
    }

    /** The teleprompter: the text lit word by word by the recorder clock; what lit up when times the scenes. */
    private fun record(p: String, id: String, says: List<String>) {
        val (body, ranges) = StudioPrompter.layout(says.map { Studio.tokens(it) })
        val clock = PrompterClock(says.flatMap { Studio.tokens(it) }, StudioPrefs.prompterWpm)
        var recMs = 0L
        var close: () -> Unit = {}
        lateinit var state: TextView
        lateinit var speed: TextView
        lateinit var words: TextView
        lateinit var scroll: ScrollView
        lateinit var go: Button

        fun paint() {
            speed.text = t("${clock.wpm} сл/мин", "${clock.wpm} wpm") + if (clock.paused) t(" · пауза", " · paused") else ""
            val r = ranges.getOrNull(clock.index)
            if (r == null) {
                words.text = body
                return
            }
            val sp = android.text.SpannableString(body)
            val ex = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            if (r.first > 0) sp.setSpan(android.text.style.ForegroundColorSpan(Palette.MUTED), 0, r.first, ex)
            sp.setSpan(android.text.style.BackgroundColorSpan(Palette.ACCENT), r.first, r.last + 1, ex)
            sp.setSpan(android.text.style.ForegroundColorSpan(Palette.ON_ACCENT), r.first, r.last + 1, ex)
            words.text = sp
            words.post {
                val lay = words.layout ?: return@post
                scroll.smoothScrollTo(0, (lay.getLineTop(lay.getLineForOffset(r.first)) + words.paddingTop - scroll.height / 3).coerceAtLeast(0))
            }
        }

        fun finishTake(keep: Boolean) {
            val rec = recorder ?: return
            recorder = null
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val pcm = rec.stop()
            if (!keep || isDestroyed) return
            if (pcm.size < rec.rate) return toast(t("Запись слишком короткая", "The recording is too short"))
            val log = clock.log.toList()
            close()
            voiceTask(p, id, "mic", t("Обработка записи", "Processing the recording")) { HtmlVoice.recorded(says, pcm, rec.rate, log) }
        }

        bottomSheet(t("🎙 Запись с суфлёром", "🎙 Recording with the teleprompter"), onDismiss = { finishTake(false) }) { dismiss ->
            close = dismiss
            state = add(text(ctx, t("Читайте подсвеченные слова. Отстали или убежали — коснитесь нужного слова.", "Read the lit words. If you fall behind or run ahead, tap the right word."), 14f, bold = true), 8)
            speed = text(ctx, "", 14f, bold = true).apply { gravity = Gravity.CENTER }
            fun change(d: Int) {
                clock.tick(recMs)
                clock.wpm += d
                StudioPrefs.prompterWpm = clock.wpm
                paint()
            }
            val pause = btn(ctx, "⏸", style = BtnStyle.TONAL) {}
            pause.contentDescription = t("Пауза суфлёра", "Pause the teleprompter")
            pause.setOnClickListener {
                clock.togglePause(recMs)
                pause.text = if (clock.paused) "▶" else "⏸"
                paint()
            }
            row(
                btn(ctx, "−", style = BtnStyle.TONAL) { change(-StudioPrompter.STEP_WPM) }.apply { contentDescription = t("Медленнее", "Slower") },
                speed,
                btn(ctx, "＋", style = BtnStyle.TONAL) { change(StudioPrompter.STEP_WPM) }.apply { contentDescription = t("Быстрее", "Faster") },
                pause
            )
            words = text(ctx, body, 24f, bold = true).apply { setPadding(dp(16), dp(24), dp(16), dp(200)) }
            var downY = 0f
            words.setOnTouchListener { v, ev ->
                if (ev.action == MotionEvent.ACTION_DOWN) downY = ev.rawY
                // a tap, not a scroll
                if (ev.action == MotionEvent.ACTION_UP && recorder != null && kotlin.math.abs(ev.rawY - downY) < dp(12)) {
                    val k = StudioPrompter.wordAt(ranges, (v as TextView).getOffsetForPosition(ev.x, ev.y))
                    if (k >= 0 && clock.jump(k, recMs)) paint()
                    v.performClick()
                }
                true
            }
            scroll = ScrollView(ctx).apply {
                addView(words)
                background = roundBg(Palette.SURFACE, 12f, ctx)
            }
            add(scroll, 8).layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.45f).toInt())
            paint()
            go = button(t("⏺ Начать запись", "⏺ Start recording"), primary = true) {
                if (recorder != null) {
                    finishTake(true)
                    return@button
                }
                val rec = StudioRecorder { level, ms ->
                    if (recorder == null) return@StudioRecorder
                    recMs = ms
                    state.text = "⏺ " + Studio.clock(ms) + "  " + "▮".repeat((level * 12).toInt().coerceIn(0, 12))
                    if (clock.tick(ms)) paint()
                }
                try {
                    rec.start()
                } catch (e: Exception) {
                    err(e)
                    return@button
                }
                recorder = rec
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                go.text = t("⏹ Закончить", "⏹ Finish")
            }
            button(t("Отмена", "Cancel"), style = BtnStyle.TEXT) { dismiss() }
        }
    }

    // ---------- frames and the video ----------

    private class Plan(val clock: HtmlShow.Clock, val live: Boolean, val lumen: org.json.JSONObject?, val totalMs: Long, val times: List<Span>)

    private fun plan(p: HtmlProject, e: HtmlEpisode, i: HtmlShow.Info): Plan {
        val own = i.scenes.map { Span(it.startMs, it.endMs) }
        // without a voice the page plays by its own times
        if (!hasVoice(p, e)) return Plan(HtmlShow.clock(i, HtmlShow.Fit.HOLD, own, i.durationMs, false), false, null, i.durationMs, own)
        val says = HtmlShow.paragraphs(e.voiced)
        val total = e.voiceMs + TAIL_MS
        val times = HtmlShow.sceneTimes(says, e.words, total)
        val live = i.live && times.size == i.scenes.size
        return Plan(HtmlShow.clock(i, e.fit, times, total, live), live, if (live) HtmlShow.lumen(i, says, times, e.words, total) else null, total, times)
    }

    /** The screen while the page is drawn: the page itself must stay visible, or Android stops drawing it. */
    private fun stage(what: String, title: String, w: Int, h: Int) {
        saveInputs()
        stopPlayer()
        textBox = null
        topicBox = null
        wishBox = null
        busy = what
        cancel = false
        lastError = ""
        note = ""
        previews = emptyList()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val c = Col(this)
        status = c.p(t("Подготовка…", "Preparing…"))
        val bw = if (h > w) dp(200) else dp(300)
        val box = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        c.add(box, 12).layoutParams = LinearLayout.LayoutParams(bw, bw * h / w).apply {
            topMargin = dp(12)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        stageBox = box
        host.attach(box, bw, w, h)
        c.muted(t("Не сворачивайте приложение: кадры рисуются на экране.", "Keep the app open: the frames are drawn on the screen."))
        c.button(t("Остановить", "Stop"), style = BtnStyle.OUTLINED) { cancel = true }
        page(title, c.root)
    }

    private fun unstage() {
        busy = ""
        host.destroy()
        stageBox = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun failed(e: Throwable) {
        unstage()
        if (isDestroyed) return
        if (e is HtmlHost.PageError) lastError = e.message.orEmpty()
        render()
        if (e !is HtmlHost.PageError) err(e)
    }

    private fun say(s: String) = runOnUiThread { status?.text = s }

    private fun alive() {
        BgTasks.checkpoint()
        if (cancel) throw CancellationException()
    }

    private fun preview() {
        val p = project ?: return
        val e = p.episodes.firstOrNull { it.id == eid } ?: return
        if (busy.isNotEmpty() || BgTasks.find(TASK + p.id) != null) return
        val i = info(p, e)
        val pl = plan(p, e, i)
        val (w, h) = p.aspect.size(720)
        stage("preview", e.name, w, h)
        val html = HtmlShow.page(store.html(p.id, e.id), pl.lumen)
        Lumen.async({
            host.load(html)
            val big = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            var at = 0.0
            val shots = listOf(0.08, 0.33, 0.6, 0.86).mapIndexed { k, x ->
                say(t("Кадр ${k + 1} из 4…", "Frame ${k + 1} of 4…"))
                val to = pl.clock.at((pl.totalMs * x).toLong())
                // the page is led through the time between: some animations count on every step
                while (at + 50 < to) {
                    alive()
                    at += 50
                    host.step(at)
                }
                at = to
                host.frame(to, big)()
                Bitmap.createScaledBitmap(big, w / 3, h / 3, true)
            }
            big.recycle()
            shots
        }, { failed(it) }) { shots ->
            unstage()
            if (isDestroyed) return@async
            previews = shots
            if (shots.all { flat(it) }) note = "⚠ " + t("Кадры пустые: страница ничего не нарисовала. Попробуйте «🛠 Исправить».", "The frames are empty: the page drew nothing. Try \"🛠 Fix\".")
            render()
        }
    }

    /** One colour all over: nothing is drawn. */
    private fun flat(b: Bitmap): Boolean {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return px.all { it == px[0] }
    }

    private fun build() {
        saveInputs()
        val p = project ?: return
        val e = p.episodes.firstOrNull { it.id == eid } ?: return
        if (busy.isNotEmpty()) return
        val i = info(p, e)
        val pl = plan(p, e, i)
        val (w, h) = p.aspect.size(if (full) 1080 else 720)
        stage("render", e.name, w, h)
        val html = HtmlShow.page(store.html(p.id, e.id), pl.lumen)
        val voice = store.voiceFile(p.id, e.id).takeIf { hasVoice(p, e) }
        val out = store.videoFile(p.id, e.id)
        // the old video stays until the new one is whole
        val tmp = File(out.path + ".tmp")
        Lumen.async({
            host.load(html)
            say(t("Звук…", "Sound…"))
            val audio = voice?.let { f ->
                val (pcm, rate) = Studio.readWav(f.readBytes()) ?: error(t("Озвучка не читается: сделайте её заново", "The voice-over cannot be read: make it again"))
                StudioAudio.encodeAac(Studio.fit(pcm, (pl.totalMs * rate / 1000).toInt()), rate, { cancel }) { BgTasks.checkpoint() }
            }
            val frames = Studio.frameCount(pl.totalMs, FPS)
            val enc = FrameEncoder(tmp, w, h, FPS, audio)
            var ok = false
            try {
                // the page draws the next frame while this one is being encoded
                val bmp = Array(2) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
                val argb = IntArray(w * h)
                fun ask(f: Int) = host.frame(pl.clock.at(f * 1000L / FPS), bmp[f % 2])
                val started = now()
                var wait = ask(0)
                for (f in 0 until frames) {
                    alive()
                    wait()
                    if (f + 1 < frames) wait = ask(f + 1)
                    bmp[f % 2].getPixels(argb, 0, w, 0, 0, w, h)
                    enc.frame(f, argb) { cancel }
                    if (f % 10 == 0 || f == frames - 1) {
                        val left = if (f > 20) (now() - started) * (frames - f - 1) / (f + 1) else -1
                        say(t("Кадры ${f + 1}/$frames", "Frames ${f + 1}/$frames") + if (left >= 0) t(" · осталось ~", " · left ~") + Studio.clock(left) else "")
                    }
                }
                enc.finish(frames)
                ok = true
            } finally {
                enc.close(ok)
            }
            say(t("Сохранение…", "Saving…"))
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            val safe = e.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().replace(' ', '_').take(40).ifEmpty { "HTML5" }
            val saved = StudioJob.saveToMovies(this, out, "Lumen_${safe}_" + now() / 1000 + ".mp4")
            store.editEpisode(p.id, e.id, now()) { it.copy(saved = saved) }
        }, { failed(it) }) {
            unstage()
            if (isDestroyed) return@async
            note = "✅ " + t("Видео готово и сохранено в галерею.", "The video is ready and saved to the gallery.")
            render()
        }
    }

    private fun thumbs(shots: List<Bitmap>): LinearLayout = LinearLayout(this).apply {
        shots.forEach { b ->
            addView(ImageView(this@HtmlActivity).apply {
                setImageBitmap(b)
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
    }

    private fun openVideoFile(f: File) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(StudioJob.uriOf(this, f), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            ReportKit.share(this, f, false, f.name, "video/mp4")
        }
    }
}
