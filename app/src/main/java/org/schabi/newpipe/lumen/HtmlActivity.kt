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
        private const val REQ_SWAP = 7449
        private const val REQ_MIC = 7441
        private const val REQ_AUDIO = 7442
        private const val TASK = HtmlJob.KEY
        private const val EXTRA_EID = "eid"
        private const val EXTRA_RETELL = "retell"
        private const val EXTRA_NEWS = "news"

        /** The section with the retelling sheet open for a shared [text]: a video, or a [news] when it is not one. */
        fun retellIntent(ctx: Context, text: String, news: Boolean = HtmlRetell.link(text) == null && NewsRetell.source(text) != null): Intent =
            Intent(ctx, HtmlActivity::class.java).putExtra(EXTRA_RETELL, text).putExtra(EXTRA_NEWS, news)

        fun open(ctx: Context, pid: String? = null) = ctx.startActivity(Intent(ctx, HtmlActivity::class.java).putExtra(EXTRA_PID, pid))

        fun intent(ctx: Context, pid: String, eid: String): Intent = Intent(ctx, HtmlActivity::class.java).putExtra(EXTRA_PID, pid).putExtra(EXTRA_EID, eid)
    }

    /** What an animation is made of: a video, a news, a prompt of the author or their ready text. */
    private enum class Src { VIDEO, NEWS, PROMPT, TEXT }

    private val store by lazy { HtmlJob.store(this) }
    private var pid: String? = null
    private var eid = ""
    private val project: HtmlProject? get() = pid?.let { store.get(it) }

    private var taskSeen = false
    private var status: TextView? = null
    /** What is wrong with the page of the episode on the screen. */
    private var lastError: String
        get() = pid?.let { HtmlJob.errors[HtmlJob.id(it, eid)] }.orEmpty()
        set(v) { pid?.let { if (v.isEmpty()) HtmlJob.errors.remove(HtmlJob.id(it, eid)) } }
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
        if (!isDestroyed) {
            if ((task != null) != taskSeen) render() else if (task != null) status?.text = task.message.ifBlank { task.title }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pid = savedInstanceState?.getString("html_pid") ?: intent.getStringExtra(EXTRA_PID)
        eid = savedInstanceState?.getString("html_eid") ?: intent.getStringExtra(EXTRA_EID).orEmpty()
        BgTasks.watchers += watcher
        render()
        if (savedInstanceState == null) intent.getStringExtra(EXTRA_RETELL)?.let { retellSheet(it, null, if (intent.getBooleanExtra(EXTRA_NEWS, false)) Src.NEWS else Src.VIDEO) }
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
        recorder?.stop()
        recorder = null
        stopPlayer()
        super.onDestroy()
    }

    override fun navigateUp() {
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
        c.muted(t("Ролики из HTML5-анимаций с озвучкой. Проект — это серия с одними героями: создайте первый ролик с нуля по промпту или своему тексту (или загрузите готовый шаблон), а новые выпуски Gemini сделает по нему.",
            "Videos of HTML5 animations with a voice-over. A project is a series with the same heroes: make the first video from scratch by a prompt or your own text (or load a ready template), and Gemini makes the next videos by it."))
        c.button(t("➕ Новый проект", "➕ New project"), primary = true) { newProject() }
        c.button(t("🎬 Пересказ видео в анимации", "🎬 Retell a video in an animation"), style = BtnStyle.TONAL) { retellSheet(clip(), null) }
        c.button(t("🗞 Пересказ новости в анимации", "🗞 Retell a news in an animation"), style = BtnStyle.TONAL) { retellSheet(NewsRetell.link(clip()), null, Src.NEWS) }
        val all = store.list()
        finished(c, all)
        if (all.isEmpty()) c.empty(t("Проектов пока нет", "No projects yet"), t("Создайте первый: внутри можно сделать ролик с нуля по промпту или своему тексту.", "Create the first one: inside you can make a video from scratch by a prompt or your own text."))
        all.forEach { p ->
            c.card {
                add(text(ctx, p.name, Type.TITLE_M, bold = true), 0)
                muted(p.aspect.label + " · " + (if (p.episodes.isEmpty()) t("пока пусто", "empty yet") else t("роликов: ", "videos: ") + p.episodes.size) + " · " + Fmt.dateTime(p.updated))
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
        page(t("🧩 HTML5-ролики", "🧩 HTML5 videos"), c.root, actions = listOf("🐞" to { HtmlLog.sheet(this, "", "") }), keepScroll = true)
    }

    /** The built videos of all the projects, the newest first: to find and watch them quickly. */
    private fun finished(c: Col, all: List<HtmlProject>) {
        val done = all.flatMap { p -> p.episodes.map { e -> Triple(p, e, store.videoFile(p.id, e.id)) } }.filter { it.third.length() > 0 }.sortedByDescending { it.third.lastModified() }
        if (done.isEmpty()) return
        c.section(t("🎞 Готовые ролики", "🎞 Ready videos") + " · " + done.size, "", doneOpen, { doneOpen = it; render() }) {
            done.take(if (doneAll) done.size else 6).forEach { (p, e, f) ->
                card {
                    add(text(ctx, e.name, 15f, bold = true), 0)
                    muted(p.name + " · " + Fmt.dateTime(f.lastModified()) + " · " + Studio.clock(e.voiceMs) + (if (e.saved.isNotBlank()) " · " + t("в галерее", "in the gallery") else ""))
                    row(
                        btn(ctx, t("▶ Смотреть", "▶ Watch"), style = BtnStyle.TONAL) { openVideoFile(f) },
                        btn(ctx, t("Поделиться", "Share"), style = BtnStyle.TEXT) { ReportKit.share(this@HtmlActivity, f, false, f.name, "video/mp4") },
                        btn(ctx, t("Открыть", "Open"), style = BtnStyle.TEXT) { forget(); pid = p.id; eid = e.id; render() }
                    )
                }
            }
            if (done.size > 6 && !doneAll) button(t("Показать все", "Show all") + " (${done.size})", style = BtnStyle.TEXT) { doneAll = true; render() }
        }
    }

    private var doneOpen = true
    private var doneAll = false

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
        // the phone does not fall asleep in the middle of the work while its screen is open
        if (task != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val c = Col(this)
        if (task != null) c.card {
            status = add(text(ctx, task.message.ifBlank { task.title }, 15f, bold = true), 0)
            add(busyBar(ctx), 8)
            muted(t("Можно закрыть экран или открыть другое приложение: всё идёт в фоне, прогресс и готовый ролик — в уведомлении.", "You may close the screen or open another app: the work goes on in the background, the progress and the video are in the notification."))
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
                    note = ""
                    stopPlayer()
                    render()
                }
            })
            episode(c, p, e, idle)
            next(c, p, idle)
        }
        page(p.name, c.root, actions = listOf("🐞" to { saveInputs(); HtmlLog.sheet(this, p.id, e?.id.orEmpty()) }), keepScroll = true)
    }

    /** An empty project: the template to load and how to get it. */
    private fun template(c: Col, p: HtmlProject, idle: Boolean) {
        c.card {
            add(label(ctx, t("✨ Создать ролик с нуля", "✨ Make a video from scratch"), Type.TITLE_M, bold = true), 0)
            muted(t("Файл не нужен. Напишите промпт, о чём ролик, или вставьте свой готовый текст и опишите, какой должна быть картинка. Gemini нарисует анимацию, а Lumen озвучит её и соберёт видео.",
                "No file is needed. Write a prompt about the video or paste your ready text and describe the picture. Gemini draws the animation, Lumen voices it and builds the video."))
            if (idle) button(t("✨ Создать с нуля", "✨ Make from scratch"), primary = true) { retellSheet(null, p.id, Src.PROMPT) }
        }
        c.card {
            add(text(ctx, t("Или загрузите HTML5-шаблон", "Or load an HTML5 template"), Type.TITLE_M, bold = true), 0)
            muted(t("Файл .html с анимацией, который сделал Gemini, ChatGPT, Claude или другой ИИ. Его герои и стиль станут основой серии.",
                "An .html file with an animation made by Gemini, ChatGPT, Claude or another AI. Its heroes and style become the base of the series."))
            if (idle) row(
                btn(ctx, t("📂 Загрузить файл", "📂 Load a file"), style = BtnStyle.TONAL) { pick(REQ_HTML, "*/*") },
                btn(ctx, t("📥 Вставить код", "📥 Paste the code"), style = BtnStyle.TONAL) { paste(null) }
            )
        }
        c.card {
            add(text(ctx, t("Без ключа Gemini: сделайте шаблон в чате", "Without a Gemini key: make a template in a chat"), Type.TITLE_M, bold = true), 0)
            p(t("① Напишите ниже, о чём серия и какие герои (можно оставить пустым).\n② «⧉ Скопировать запрос» и вставьте его в Gemini. Лучше включить модель Pro.\n③ Посмотрите результат, попросите поправить героев, если нужно.\n④ ИИ отдаст готовый файл .html: скачайте его и загрузите здесь. Или скопируйте весь код и вернитесь — Lumen увидит его в буфере.",
                "① Write below what the series is about and who the heroes are (may stay empty).\n② Tap \"⧉ Copy the request\" and paste it into Gemini. The Pro model is better.\n③ Look at the result and ask to change the heroes if needed.\n④ The AI gives a ready .html file: download it and load it here. Or copy the whole code and come back — Lumen sees it in the clipboard."), 15f)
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

    private fun info(p: HtmlProject, e: HtmlEpisode): HtmlShow.Info = HtmlJob.info(store, p, e)

    private fun episode(c: Col, p: HtmlProject, e: HtmlEpisode, idle: Boolean) {
        val html = store.html(p.id, e.id)
        val i = info(p, e)
        // 1. the animation
        c.card {
            add(text(ctx, (if (p.template?.id == e.id) "⭐ " else "") + e.name, Type.TITLE_M, bold = true), 0)
            muted(t("Анимация ", "Animation ") + Studio.clock(i.durationMs) + (if (i.scenes.isNotEmpty()) t(" · сцен: ", " · scenes: ") + i.scenes.size else "") +
                (if (i.heroes.isNotEmpty()) " · " + i.heroes.joinToString(", ") else "") + (if (p.template?.id == e.id) t(" · шаблон серии", " · template of the series") else ""))
            HtmlShow.problems(html).forEach { muted("⚠ $it") }
            if (HtmlJob.id(p.id, e.id) in HtmlJob.still) {
                add(label(ctx, t("⚠ Анимация почти не двигается: кадры в начале, середине и конце одинаковые. Если в браузере она идёт, страница, видимо, ждёт нажатия «Play», а Lumen не узнал кнопку: добавьте ей атрибут data-lumen-start. Иначе ИИ мог потерять часть кода: верните прежнюю версию или загрузите исходный файл.",
                    "⚠ The animation hardly moves: its frames are the same all along. If it plays in a browser, the page probably waits for a tap on Play and Lumen did not recognise the button: give it the data-lumen-start attribute. Otherwise the AI may have lost a part of the code: bring the previous version back or load the original file."), 14f, color = Palette.BAD), 6)
                if (idle) button(t("📂 Заменить исходным файлом", "📂 Replace with the original file"), style = BtnStyle.TONAL) { pick(REQ_SWAP, "*/*") }
            }
            if (idle && store.prevFile(p.id, e.id).exists()) button(t("↩ Вернуть прежнюю анимацию", "↩ Bring the previous animation back"), style = BtnStyle.TEXT) { replaced(p.id, e.id, store.prevFile(p.id, e.id).readText()) }
            HtmlJob.previews[HtmlJob.id(p.id, e.id)]?.takeIf { it.isNotEmpty() }?.let { l ->
                val base = HtmlJob.templates[p.id].orEmpty().takeIf { e.id != p.template?.id && it.size == 6 }
                if (base != null) {
                    muted(t("Шаблон:", "The template:"))
                    add(thumbs(listOf(0, 2, 3, 5).map { base[it] }), 4)
                    muted(t("Этот ролик:", "This video:"))
                }
                add(thumbs(l), 8)
            }
            if (idle) {
                row(
                    btn(ctx, t("👁 Кадры", "👁 Frames"), style = BtnStyle.TONAL) { preview() },
                    btn(ctx, t("🛠 Исправить", "🛠 Fix"), style = BtnStyle.TEXT) { fixSheet(p, e) },
                    btn(ctx, t("⋯ Ещё", "⋯ More"), style = BtnStyle.TEXT) { more(p, e, i) }
                )
                if (!i.known) {
                    muted(t("В этом файле нет разметки сцен. Автосценарий ниже справится и так: реплики привяжутся к моментам анимации. Код анимации при этом не меняется.",
                        "This file has no scene marks. The auto script below copes with that: the lines are tied to the moments of the animation. The code of the animation stays as it is."))
                }
            }
        }
        // 2. the voice
        c.card {
            add(label(ctx, t("🎙 Озвучка", "🎙 Voice-over"), Type.TITLE_M, bold = true), 0)
            val tr = HtmlShow.paragraphs(e.text).isEmpty()
            if (idle) langSpinner(p.id) { render() }
            if (idle && !tr && VoiceLangs.other(e.text, e.lang, p.lang)) {
                muted(t("Сценарий сейчас на другом языке. При озвучке в Gemini он переведётся сам, герои и интонации останутся.", "The script is in another language now. Voicing with Gemini translates it, the heroes and intonations stay."))
                button("🌐 " + t("Перевести сейчас: ", "Translate now: ") + Studio.langName(p.lang), style = BtnStyle.TONAL) { translateNow(p.id, e.id) }
            }
            if (tr && idle) muted(t("Писать самому не нужно: ИИ разберёт анимацию, придумает реплики и озвучит каждого героя своим голосом.", "No need to write it yourself: the AI studies the animation, writes the lines and gives every hero a voice."))
            if (idle) button(if (tr) t("🪄 Автосценарий и озвучка", "🪄 Auto script and voice") else t("🪄 Переписать сценарий", "🪄 Rewrite the script"), primary = tr, style = if (tr) BtnStyle.FILLED else BtnStyle.TEXT) { textSheet(p, e.id) }
            // a task may be writing the text now: the box would put the old one back
            if (idle) textBox = edit(t("Сценарий: абзац — одна реплика. Можно написать свой", "The script: a paragraph is a line. You may write your own"), e.text, multiline = true)
            else if (!tr) p(e.text, 14f)
            val says = HtmlShow.paragraphs(e.text)
            if (says.isNotEmpty()) muted(t("≈${Studio.clock(HtmlShow.speechMs(e.text))} речи", "≈${Studio.clock(HtmlShow.speechMs(e.text))} of speech") +
                (if (i.scenes.isNotEmpty() && says.size != i.scenes.size && says.size != e.marks.size) t(" · абзацев ${says.size}, а сцен ${i.scenes.size}: сцены не совпадут со словами", " · ${says.size} paragraphs for ${i.scenes.size} scenes: the scenes will not match the words") else ""))
            e.given?.takeIf { p.cast.used && says.isNotEmpty() && it.who.size == says.size }?.let { g ->
                if (g.roles.isNotEmpty()) muted("🎭 " + g.roles.joinToString(" · ") { it.name + " — " + MyVoices.nameOf(it.voice) })
                if (idle) button(t("🎭 Кто и как говорит", "🎭 Who speaks and how"), style = BtnStyle.TONAL) { whoSheet(p, e, g) }
            }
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
            add(label(ctx, t("🎬 Видео", "🎬 Video"), Type.TITLE_M, bold = true), 0)
            val voice = hasVoice(p, e)
            val pl = HtmlJob.plan(store, p, e, i)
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
                if (voice) {
                    subsOptions(this, p)
                    if (p.subs.isNotEmpty()) spinner(t("Место субтитров", "Place of the subtitles"), listOf("0.2" to t("Сверху", "Top"), "0.5" to t("Посередине", "Middle"), "0.68" to t("Ниже середины", "Below the middle"), "0.78" to t("Снизу", "Bottom"), "0.88" to t("У самого края", "At the edge")), p.subY.toString()) { v ->
                        store.edit(p.id, now()) { it.copy(subY = v.toDoubleOrNull() ?: 0.78) }
                    }
                }
                musicOptions(this, e.music, e.musicVol) { m, v ->
                    saveInputs()
                    store.editEpisode(p.id, e.id, now()) { it.copy(music = m, musicVol = v) }
                    render()
                }
                check(t("Полное качество 1080p (без него 720p — быстрее)", "Full quality 1080p (720p without it — faster)"), full) { full = it }
                val fresh = voice && e.voiced.trim() == e.text.trim()
                if (!fresh) button(if (e.text.isBlank()) t("🚀 Сценарий, озвучка и сборка сразу", "🚀 Script, voice and video at once") else t("🚀 Озвучить в Gemini и собрать", "🚀 Voice with Gemini and build"), primary = true) { moving(p.id, e.id) { voiceGemini(p, e.id, thenBuild = true) } }
                button(if (fresh) t("🎬 Собрать видео", "🎬 Build the video") else if (voice) t("🎬 Собрать с прежней озвучкой", "🎬 Build with the present voice") else t("🎬 Собрать без озвучки", "🎬 Build without a voice"),
                    primary = fresh, style = if (fresh) BtnStyle.FILLED else BtnStyle.TEXT) { moving(p.id, e.id) { build() } }
            }
            if (e.post.isNotBlank()) {
                muted(t("Для публикации:", "For the post:"))
                add(text(ctx, e.post, 14f).apply { setTextIsSelectable(true) }, 2)
                button(t("⧉ Скопировать название и описание", "⧉ Copy the title and description"), style = BtnStyle.TEXT) { copy(e.post); toast(t("Скопировано", "Copied")) }
            }
            val f = store.videoFile(p.id, e.id)
            if (e.saved.isNotBlank() && f.exists()) {
                p("✅ " + e.saved, 14f)
                row(
                    btn(ctx, t("▶ Открыть", "▶ Open"), style = BtnStyle.TONAL) { openVideoFile(f) },
                    btn(ctx, t("Поделиться", "Share"), style = BtnStyle.TONAL) { ReportKit.share(this@HtmlActivity, f, false, e.name + ".mp4", "video/mp4") },
                    btn(ctx, t("✏️ В редактор", "✏️ To the editor"), style = BtnStyle.TEXT) { StudioEditorActivity.open(ctx, f, e.words) }
                )
                if (idle && (e.music.isNotEmpty() && e.musicVol > 0 || MusicMix.has(f))) {
                    button(if (e.music.isEmpty() || e.musicVol <= 0) t("🔇 Убрать музыку из готового видео", "🔇 Take the music out of the ready video") else t("🎵 Обновить музыку в готовом видео", "🎵 Update the music in the ready video"), style = BtnStyle.TONAL) { remusic() }
                    muted(t("Меняется только звук, кадры заново не рисуются: это занимает секунды.", "Only the sound changes, the frames are not drawn again: it takes seconds."))
                }
                muted(t("Субтитры и звуки можно добавить в редакторе.", "Subtitles and sounds can be added in the editor."))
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
            muted(t("Gemini получит файл шаблона «${tpl.name}» и его кадры и пришлёт только правки: рисунок героев остаётся вашим, новые — история, сцены и текст. Потом Lumen проверит страницу и сравнит кадры с шаблоном.",
                "Gemini gets the file of the template \"${tpl.name}\" with its frames and sends only edits: the drawing of the heroes stays yours, the story, scenes and text are new. Then Lumen checks the page and compares the frames with the template."))
            topicBox = edit(t("Тема нового ролика", "Topic of the new video"), topic, multiline = true)
            wishBox = edit(t("Пожелания: что делают герои, тон (по желанию)", "Wishes: what the heroes do, the tone (optional)"), wish, multiline = true)
            promoChips(this)
            if (ClipsKit.FULL) button(t("📚 Готовые промпты и мои", "📚 Ready prompts and mine"), style = BtnStyle.TEXT) {
                ClipsKit.templates(this@HtmlActivity, { wishBox?.text?.toString().orEmpty() }) { wishBox?.setText(it) }
            }
            spinner(t("Длина", "Length"), listOf(15, 20, 30, 45, 60, 90).map { it to t("$it с", "$it s") }, seconds) { seconds = it }
            if (idle) {
                button(t("✨ Продолжить шаблон в Gemini", "✨ Continue the template with Gemini"), primary = true) { continueTemplate(p) }
                button(t("⧉ Сделать в чате (Gemini, ChatGPT, Claude)", "⧉ Do it in a chat (Gemini, ChatGPT, Claude)"), style = BtnStyle.TEXT) { chatSheet(p, tpl) }
                button(t("🎬 Пересказ видео YouTube с этими героями", "🎬 Retell a YouTube video with these heroes"), style = BtnStyle.TONAL) { retellSheet(clip(), p.id) }
                button(t("🗞 Пересказ новости с этими героями", "🗞 Retell a news with these heroes"), style = BtnStyle.TONAL) { retellSheet(NewsRetell.link(clip()), p.id, Src.NEWS) }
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
        act(t("🐞 Журнал ролика", "🐞 Log of the video")) { HtmlLog.sheet(this@HtmlActivity, p.id, e.id) }
        act(t("📂 Заменить анимацию файлом", "📂 Replace the animation with a file")) { pick(REQ_SWAP, "*/*") }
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
            REQ_HTML, REQ_SWAP -> Lumen.async({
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
            }, { err(it) }) { if (requestCode == REQ_SWAP) replaced(p, eid, it) else take(p, it) }
            REQ_AUDIO -> {
                val id = eid
                val says = needText(id) ?: return
                voiceTask(p, id, t("Озвучка из файла", "Voice-over from a file")) {
                    val pcm = StudioAudio.decode(applicationContext, uri)
                    "file" to HtmlVoice.recorded(says, pcm.data, pcm.rate, emptyList())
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
        copy(RelayText.request("studio_html", HtmlShow.SYSTEM, user + HtmlShow.chatFile(project?.name.orEmpty()), false, null, false, ""))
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
        if (!hasFocus || recorder != null) return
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
            add(label(ctx, t("📋 В буфере HTML-страница от ИИ", "📋 An HTML page from an AI in the clipboard"), Type.TITLE_M, bold = true), 0)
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
        val was = store.htmlFile(p, id).length()
        store.replace(p, id, html, now())
        HtmlLog.i(p, id, "the page is replaced: $was → ${store.htmlFile(p, id).length()} B")
        if (isDestroyed || pid != p) return
        // the text may have changed with the page
        textBox = null
        eid = id
        HtmlJob.forget(p, id)
        render()
        preview()
    }

    private fun langName(s: String): String = Studio.langName(lang(s))
    /** The language chosen in the project, else that of the text itself. */
    private fun lang(s: String): String = project?.lang.orEmpty().ifBlank { VoiceLangs.of(s) ?: Settings.lang }

    /**
     * Asks for a page; an answer that ends too early is continued. The code is written by the strong models only, one after
     * another; a page that lost the drawing of [old] ([share] of its size) is not taken (worker thread).
     */
    private fun ask(task: BgTasks.Task, prov: Provider, user: String, old: String, share: Double, log: (String) -> Unit): String {
        val models = if (prov.kind == ApiKind.GEMINI) HtmlShow.pageModels(prov.smartModel) else listOf(prov.smartModel)
        var last: Exception? = null
        for (m in models) try {
            val html = ask(task, prov, m, user)
            val why = HtmlShow.lost(old, html, share)
            log("page by $m: ${old.length} → ${html.length} B" + if (why == null) "" else " · rejected: $why")
            if (why == null) return html
            last = IllegalStateException(why + " " + t("Прежняя анимация осталась на месте. Попробуйте ещё раз или сделайте это в чате с моделью Pro.", "The present animation is kept. Try again or do it in a chat with the Pro model."))
            task.message = t("ИИ потерял часть кода, пробую другую модель…", "The AI lost a part of the code, trying another model…")
        } catch (e: LlmException) {
            log("page by $m: ${e.message}")
            if (e.code != 429 && e.code != 404 && e.code !in 500..599) throw e
            last = e
            task.message = t("Модель занята, пробую следующую…", "The model is busy, trying the next one…")
        }
        throw last ?: IllegalStateException("no model")
    }

    private fun ask(task: BgTasks.Task, prov: Provider, model: String, user: String, video: String? = null): String {
        // the video goes with the first question only: the rest of a long answer needs the answer, not the video again
        fun call(u: String, v: String? = null) = HtmlEdit.timely { Llm.complete(prov, model, HtmlShow.SYSTEM, u, maxTokens = if (prov.kind == ApiKind.GEMINI) 60_000 else 32_000,
            task = "studio_html", pid = "studio", fileUri = v, lowMedia = v != null, media = MediaOpts(thinkingLevel = "low"), neighbours = false) }
        var r = call(user, video)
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

    // ---------- a retelling of a YouTube video or a news ----------

    private val prefs get() = Lumen.prefs

    /**
     * The retelling of a video or a news: a new template, or a new video of a series [target] with a template. With
     * [Src.PROMPT] — the first video of the empty project [target] by the author's prompt or ready text.
     */
    private fun retellSheet(text: String?, target: String?, from: Src = Src.VIDEO) {
        val news = from == Src.NEWS
        val own = from == Src.PROMPT || from == Src.TEXT
        // a news and a video from scratch have their own style and wishes
        val key = if (news) "html_news" else if (own) "html_own" else "html_retell"
        val langKey = if (own) "html_own" else "html_retell"
        val home = if (own) store.get(target.orEmpty()) ?: return else null
        // what was typed stays with the project until its first video is made
        val draft = "html_own_${home?.id}_"
        var byText = own && prefs.getBoolean(draft + "ready", false)
        saveInputs()
        val series = store.list().filter { it.template != null }
        var into = home?.id ?: target?.takeIf { id -> series.any { it.id == id } }.orEmpty()
        var style = prefs.getString(key + "_style", null) ?: if (news) "news" else if (own) HtmlRetell.OWN_LOOK.id else "motion"
        var lang = prefs.getString(langKey + "_lang", null) ?: if (own) Settings.lang else "en"
        var shown = prefs.getString(langKey + "_vlang", lang) ?: lang
        var secs = prefs.getInt("html_retell_sec", 45)
        var aspect = StudioAspect.PORTRAIT
        var keep = {}
        bottomSheet(if (own) t("✨ Ролик с нуля", "✨ A video from scratch") else if (news) t("🗞 Пересказ новости в анимации", "🗞 Retelling a news in an animation") else t("🎬 Пересказ видео в анимации", "🎬 Retelling a video in an animation"), onDismiss = { keep() }) { dismiss ->
            muted(if (own) t("Gemini нарисует анимацию по вашим словам. Она станет шаблоном серии: следующие ролики можно делать с теми же героями.", "Gemini draws an animation by your words. It becomes the template of the series: the next videos may keep its heroes.")
            else if (news) t("Gemini откроет ссылку, прочитает новость и перескажет её в HTML5-анимации: персонажи, сцены, движения. Картинки сайта не нужны. Дальше — озвучка и сборка как обычно. Новая анимация станет шаблоном серии: следующие новости можно рассказывать с теми же героями.",
                "Gemini opens the link, reads the news and retells it in an HTML5 animation: characters, scenes, moves. The pictures of the site are not needed. Then the voice-over and the build as usual. A new animation becomes the template of a series: the next news may keep its heroes.")
            else t("Gemini посмотрит видео YouTube и перескажет его суть в HTML5-анимации: персонажи, сцены, движения. Дальше — озвучка и сборка как обычно. Новая анимация станет шаблоном серии: следующие пересказы можно делать с теми же героями.",
                "Gemini watches a YouTube video and retells its point in an HTML5 animation: characters, scenes, moves. Then the voice-over and the build as usual. A new animation becomes the template of a series: the next retellings may keep its heroes."))
            // these make no sense for a ready text: it sets the length and the language and is not rewritten
            val free = Col(ctx, 0)
            val spoken = Col(ctx, 0)
            var prompted = if (own) prefs.getString(draft + "prompt", "").orEmpty() else ""
            var typed = if (own) prefs.getString(draft + "text", "").orEmpty() else ""
            var ownBox: EditText? = null
            fun took() { ownBox?.text?.toString()?.let { if (byText) typed = it else prompted = it } }
            if (own) add(segBar(ctx, listOf(t("✨ По промпту", "✨ By a prompt"), t("✍ Свой текст", "✍ My text")), if (byText) 1 else 0) {
                took()
                byText = it == 1
                ownBox?.apply {
                    hint = ownHint(byText)
                    setText(if (byText) typed else prompted)
                }
                for (x in listOf(free, spoken)) x.root.visibility = if (byText) android.view.View.GONE else android.view.View.VISIBLE
            }, 8)
            val box = if (own) edit(ownHint(byText), if (byText) typed else prompted, multiline = true).apply { minLines = 3; maxLines = 10 }.also { ownBox = it }
                else if (news) edit(t("Ссылка на новость или её текст целиком", "A link to the news or its whole text"), NewsRetell.source(text).orEmpty(), multiline = true).apply { maxLines = 6 }
                else edit(t("Ссылка на видео YouTube", "Link to a YouTube video"), HtmlRetell.link(text).orEmpty())
            if (!own) {
                add(text(ctx, t("Куда", "Where to"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
                add(choiceChips(ctx, listOf("" to t("✨ Новый шаблон", "✨ A new template")) + series.map { it.id to "🧩 " + it.name.take(28) }, into) { into = it }, 4)
            }
            val visual = if (own) edit(t("Какой должна быть картинка: персонажи, место, стиль, цвета, движения", "What is to be seen: characters, place, style, colours, moves"), prefs.getString(draft + "look", "").orEmpty(), multiline = true).apply { minLines = 3; maxLines = 10 } else null
            add(text(ctx, t("Стиль", "Style"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
            add(choiceChips(ctx, ((if (own) listOf(HtmlRetell.OWN_LOOK) else emptyList()) + HtmlRetell.STYLES).map { it.id to it.name }, style) { style = it }, 4)
            promoChips(free)
            add(free.root, 0)
            val wishBox = visual ?: edit(t("Пожелания: персонажи, тон, что выделить (по желанию)", "Wishes: characters, tone, what to stress (optional)"), prefs.getString(key + "_wish", "").orEmpty(), multiline = true)
            if (ClipsKit.FULL) free.button(t("📚 Готовые промпты и мои", "📚 Ready prompts and mine"), style = BtnStyle.TEXT) {
                val to = if (own) box else wishBox
                ClipsKit.templates(this@HtmlActivity, { to.text.toString() }) { to.setText(it) }
            }
            val langs = VoiceLangs.ALL.filter { it.first.isNotEmpty() }.map { (id, r, e) -> id to if (Settings.lang == "ru") r else e }
            spinner(t("🖼 Язык надписей в кадре", "🖼 Language of the writing on screen"), langs, shown) { shown = it }
            spoken.spinner(t("🎙 Язык сценария и озвучки", "🎙 Language of the script and voice"), langs, lang) { lang = it }
            spoken.spinner(t("Длина", "Length"), listOf(20, 30, 45, 60, 90).map { it to t("$it с", "$it s") }, secs) { secs = it }
            add(spoken.root, 0)
            for (x in listOf(free, spoken)) x.root.visibility = if (byText) android.view.View.GONE else android.view.View.VISIBLE
            add(text(ctx, t("Тон озвучки", "Tone of the voice"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
            add(choiceChips(ctx, VoiceTone.ALL.map { it.id to VoiceTone.label(it, Settings.lang == "ru") }, VoiceTone.of(StudioPrefs.tone).id) { StudioPrefs.tone = it }, 4)
            muted(t("Тон общий с «⚙ Как озвучить»: там же темп, свои пожелания и голоса героев.", "The tone is shared with \"⚙ How to voice\": the pace, your wishes and the voices of the heroes are there."))
            if (!own) {
                add(text(ctx, t("Кадр нового шаблона", "Frame of a new template"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
                add(choiceChips(ctx, StudioAspect.entries.map { it to it.label }, aspect) { aspect = it }, 4)
            }
            add(label(ctx, t("🎙 Голос диктора", "🎙 Narrator's voice"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
            voiceChips(this)
            var several = prefs.getBoolean("html_retell_cast", true)
            check(t("🎭 Многоголосая: у каждого героя свой голос", "🎭 Several voices: every hero has their own"), several) { several = it; prefs.edit().putBoolean("html_retell_cast", it).apply() }
            var subs = prefs.getBoolean("html_retell_subs", true)
            val styleBtn = btn(ctx, subsLabel(), style = BtnStyle.OUTLINED) {}
            check(t("💬 Субтитры озвучки снизу", "💬 Subtitles of the voice at the bottom"), subs) { subs = it; prefs.edit().putBoolean("html_retell_subs", it).apply(); styleBtn.visibility = if (it) android.view.View.VISIBLE else android.view.View.GONE }
            styleBtn.setOnClickListener { TplPicker.texts(this@HtmlActivity, cacheDir, StudioEditStore.styleDir(this@HtmlActivity), subsStyle) { s -> subsStyle = s.id; styleBtn.text = subsLabel() } }
            styleBtn.visibility = if (subs) android.view.View.VISIBLE else android.view.View.GONE
            add(styleBtn, 4)
            var whole = prefs.getBoolean("html_retell_whole", true)
            check(t("🚀 Сразу озвучить в Gemini и собрать видео в галерею", "🚀 Voice with Gemini and build the video into the gallery at once"), whole) { whole = it; prefs.edit().putBoolean("html_retell_whole", it).apply() }
            if (own) keep = {
                took()
                prefs.edit().putBoolean(draft + "ready", byText).putString(draft + "prompt", prompted).putString(draft + "text", typed).putString(draft + "look", wishBox.text.toString()).apply()
            }
            fun ready(): String? {
                if (own) {
                    val s = box.text.toString().trim()
                    val n = Studio.tokens(s).size
                    if (n == 0) return null.also { toast(if (byText) t("Вставьте текст, который должен прозвучать", "Paste the text to be said") else t("Напишите, о чём ролик", "Write what the video is about")) }
                    if (byText && n > HtmlRetell.MAX_WORDS) return null.also { toast(t("Текст слишком длинный: $n слов, а помещается до ${HtmlRetell.MAX_WORDS}", "The text is too long: $n words, at most ${HtmlRetell.MAX_WORDS} fit")) }
                    // a ready text is said in its own language
                    if (byText) lang = VoiceLangs.of(s) ?: lang
                    prefs.edit().putString(key + "_style", style).putString(langKey + "_vlang", shown).putInt("html_retell_sec", secs).apply { if (!byText) putString(langKey + "_lang", lang) }.apply()
                    return s
                }
                val link = (if (news) NewsRetell.source(box.text.toString()) else HtmlRetell.link(box.text.toString()))
                    ?: return null.also { toast(if (news) t("Вставьте ссылку на новость или её текст целиком", "Paste a link to the news or its whole text") else t("Вставьте ссылку на видео YouTube", "Paste a link to a YouTube video")) }
                prefs.edit().putString(key + "_style", style).putString("html_retell_lang", lang).putString("html_retell_vlang", shown).putInt("html_retell_sec", secs)
                    .putString(key + "_wish", wishBox.text.toString().trim()).apply()
                return link
            }
            button(if (own) t("✨ Создать в Gemini", "✨ Make with Gemini") else t("✨ Пересказать в Gemini", "✨ Retell with Gemini"), primary = true) {
                val link = ready() ?: return@button
                if (!Provider.GEMINI.isConfigured) return@button err(IllegalStateException(if (own) t("Анимацию рисует Gemini: добавьте ключ в Настройки → ИИ → Google Gemini или возьмите запрос для чата.", "Gemini draws the animation: add its key in Settings → AI → Google Gemini or take the request for a chat.") else if (news) t("Новость читает и рисует Gemini: добавьте ключ в Настройки → ИИ → Google Gemini.", "Gemini reads and draws the news: add its key in Settings → AI → Google Gemini.") else t("Видео YouTube смотрит только Gemini: добавьте ключ в Настройки → ИИ → Google Gemini.", "Only Gemini watches YouTube videos: add its key in Settings → AI → Google Gemini.")))
                dismiss()
                val p = store.get(into) ?: store.create(t("🎬 Пересказ", "🎬 Retelling"), aspect, now())
                enter(p.id)
                retell(p.id, link, HtmlRetell.style(style), wishBox.text.toString(), lang, shown, secs, whole, several, subs, if (!own) from else if (byText) Src.TEXT else Src.PROMPT)
            }
            button(if (own) t("⧉ Запрос для чата Gemini", "⧉ Request for the Gemini chat") else t("⧉ Запрос для чата Gemini (новый шаблон)", "⧉ Request for the Gemini chat (a new template)"), style = BtnStyle.TEXT) {
                val link = ready() ?: return@button
                dismiss()
                val p = home ?: store.create(t("🎬 Пересказ", "🎬 Retelling"), aspect, now())
                enter(p.id)
                store.edit(p.id, now()) { it.copy(lang = lang) }
                copyRequest(if (own) scratch(if (byText) Src.TEXT else Src.PROMPT, link, HtmlRetell.style(style), wishBox.text.toString(), secs, retellLangs(shown, lang), p.aspect)
                else (if (news) "" else link + "\n\n") + HtmlRetell.newBrief(HtmlRetell.style(style), wishBox.text.toString(), secs, retellLangs(shown, lang), aspect, promos, frameId, news = if (news) link else ""))
                note = t("Запрос скопирован. Вставьте его в Gemini (лучше модель Pro), скачайте файл .html или скопируйте код и вернитесь сюда — Lumen увидит его.",
                    "The request is copied. Paste it into Gemini (the Pro model is better), download the .html file or copy the code and come back here — Lumen sees it.")
                render()
            }
        }
    }

    private fun ownHint(byText: Boolean) = if (byText) t("Готовый текст: прозвучит слово в слово. Новая строка — новая сцена", "The ready text: said word for word. A new line is a new scene")
        else t("О чём ролик: «почему кошки боятся огурцов, смешно и с фактами»", "What the video is about: \"why cats fear cucumbers, funny and with facts\"")

    /** The request for a video from scratch by the author's prompt or ready text [s]. */
    private fun scratch(from: Src, s: String, style: HtmlRetell.Style, visual: String, secs: Int, langs: HtmlRetell.Langs, aspect: StudioAspect): String =
        if (from == Src.TEXT) HtmlRetell.pieces(s).let { l -> HtmlRetell.scratchBrief("", l, style, visual, Math.ceil(HtmlShow.speechMs(s) / 1000.0).toInt().coerceAtLeast(5), langs, aspect) }
        else HtmlRetell.scratchBrief(s, emptyList(), style, visual, secs, langs, aspect, promos, frameId)

    /** The chosen devices of promotion, kept between the videos. */
    private var promos: Set<String>
        get() = prefs.getStringSet("html_promos", setOf("shock", "comment"))?.toSet().orEmpty()
        set(v) = prefs.edit().putStringSet("html_promos", v).apply()

    /** The last ready style of the subtitles. */
    private var subsStyle: String
        get() = prefs.getString("html_subs_style", "viral_yellow").orEmpty()
        set(v) = prefs.edit().putString("html_subs_style", v).apply()

    private fun subsLabel(id: String = subsStyle) = t("🎨 Стиль субтитров: ", "🎨 Subtitle style: ") + (TextStyles.of(id)?.let { TextStyles.name(it, Settings.lang == "ru") } ?: "—")

    /** The author chose one voice or several for project [pid]: it is not turned on by itself again. */
    private fun castChosen(pid: String) = prefs.edit().putBoolean("html_cast_$pid", true).apply()
    private fun castSet(pid: String) = prefs.getBoolean("html_cast_$pid", false)

    /** Subtitles of the voice: none, a ready style of the Clips (100 of them) or a simple one drawn by the page. */
    private fun subsOptions(c: Col, p: HtmlProject) = with(c) {
        val styled = HtmlSubs.styled(p.subs)
        val kind = if (styled != null) "ts" else p.subs
        spinner(t("Субтитры", "Subtitles"), listOf("" to t("Без субтитров", "None"), "ts" to t("🎨 Готовый стиль, как в «Роликах»", "🎨 A ready style, as in the Clips")) +
            HtmlSubs.STYLES.drop(1).map { it.first to t("Простые: ", "Simple: ") + t(it.second, it.third) }, kind) { v ->
            if (v == kind) return@spinner
            store.edit(p.id, now()) { it.copy(subs = if (v == "ts") HtmlSubs.STYLED + subsStyle else v, subY = if (v == "ts" && it.subs.isEmpty()) 0.78 else it.subY) }
            render()
        }
        if (styled != null) button(subsLabel(styled.id), style = BtnStyle.OUTLINED) {
            TplPicker.texts(this@HtmlActivity, cacheDir, StudioEditStore.styleDir(this@HtmlActivity), styled.id) { s ->
                subsStyle = s.id
                store.edit(p.id, now()) { it.copy(subs = HtmlSubs.STYLED + s.id) }
                render()
            }
        }
    }

    /** The narrator's voice in chips, as in the Studio: own voices, then female and male ones. */
    private fun voiceChips(c: Col) = with(c) {
        val views = ArrayList<Pair<String, TextView>>()
        fun look() = views.forEach { (id, v) ->
            val on = id == GeminiVoice.voice(StudioPrefs.geminiVoice).name || id == StudioPrefs.geminiVoice
            v.isSelected = on
            v.setTextColor(if (on) Palette.ON_SOFT else Palette.MUTED)
            v.background = ripple(this@HtmlActivity, if (on) roundBg(Palette.ACCENT_SOFT, 8f, this@HtmlActivity) else roundBg(0x00000000, 8f, this@HtmlActivity, Palette.OUTLINE), Palette.ON_SURFACE)
        }
        fun group(label: String, items: List<Pair<String, String>>, after: Int) {
            if (items.isEmpty()) return
            add(text(this@HtmlActivity, label, Type.LABEL, bold = true, color = Palette.MUTED), 8)
            chips(items.map { (id, name) -> chip(this@HtmlActivity, name, false) { StudioPrefs.geminiVoice = id; look() }.also { views += id to it } }, collapseAfter = after)
        }
        val own = MyVoices.choices(Settings.lang == "ru").filter { (id, _) -> GeminiVoice.VOICES.none { it.name == id } }
        group(t("⭐ Мои голоса", "⭐ My voices"), own, 8)
        for ((female, label) in listOf(true to t("♀ Женские", "♀ Female"), false to t("♂ Мужские", "♂ Male")))
            group(label, GeminiVoice.VOICES.filter { it.female == female }.map { v -> v.name to (if (female) "♀ " else "♂ ") + v.name + " · " + t(v.ru, v.en) }, 8)
        look()
    }

    /** The frame of the story, kept between the videos ("" — none). */
    private var frameId: String
        get() = prefs.getString("html_frame", "").orEmpty()
        set(v) = prefs.edit().putString("html_frame", v).apply()

    /** Quick choice of the frame of the story, hooks and calls (several at once). */
    private fun promoChips(c: Col) {
        c.add(label(this, t("📐 Каркас сюжета", "📐 Frame of the story"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
        c.add(choiceChips(this, HtmlRetell.FRAMES.map { it.id to it.name }, frameId) { frameId = it }, 4)
        c.add(label(this, t("🚀 Продвижение: хуки и призывы (можно несколько)", "🚀 Promotion: hooks and calls (several at once)"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
        val views = ArrayList<TextView>()
        HtmlRetell.PROMOS.forEach { pr ->
            views += chip(this, pr.name, pr.id in promos) {
                promos = if (pr.id in promos) promos - pr.id else promos + pr.id
                // the chip is drawn again in its new state
                val on = pr.id in promos
                val v = views[HtmlRetell.PROMOS.indexOf(pr)]
                v.isSelected = on
                v.setTextColor(if (on) Palette.ON_SOFT else Palette.MUTED)
                v.background = ripple(this, if (on) roundBg(Palette.ACCENT_SOFT, 8f, this) else roundBg(0x00000000, 8f, this, Palette.OUTLINE), Palette.ON_SURFACE)
            }
        }
        c.chips(views, collapseAfter = 6)
    }

    private fun retellLangs(shown: String, lang: String) = HtmlRetell.Langs(Studio.langName(shown), Studio.langName(lang),
        VoiceTone.of(StudioPrefs.tone).takeIf { it.id != VoiceTone.DEFAULT }?.let { "${it.ru} (${it.sayRu})" }.orEmpty())

    /** [link] — the video, the link or the text of the news, the prompt or the ready text of the author: as [from] says. */
    private fun retell(pid: String, link: String, style: HtmlRetell.Style, wish: String, lang: String, shown: String, secs: Int, whole: Boolean, several: Boolean, subs: Boolean, from: Src) {
        val isNews = from == Src.NEWS
        val own = from == Src.PROMPT || from == Src.TEXT
        val says = if (from == Src.TEXT) HtmlRetell.pieces(link) else emptyList()
        val prov = Provider.GEMINI
        val p = store.edit(pid, now()) { it.copy(lang = lang) } ?: return
        lastError = ""
        note = ""
        val app = applicationContext
        val lines = java.util.Collections.synchronizedList(ArrayList<String>())
        // into the journal of the project at once: a retelling that fails leaves no video to keep it
        val log = { s: String -> lines += s; HtmlLog.i(p.id, "", "retell: $s") }
        val side = side
        var made: HtmlEpisode? = null
        BgTasks.run(this, TASK + p.id, if (own) t("Новый ролик", "A new video") else if (isNews) t("Пересказ новости", "Retelling a news") else t("Пересказ видео", "Retelling a video"), intent(this, p.id, ""), { task ->
          val (html, title) = run {
            val say = { s: String -> BgTasks.progress(task.key, s) }
            val language = Studio.langName(lang)
            val langs = retellLangs(shown, lang)
            val tpl = p.template
            // the channel of the video is not named in the retelling: its name is asked for and looked for afterwards
            val channel = if (from != Src.VIDEO) "" else runCatching { YouTube.single(link).channel.trim() }.getOrDefault("")
            log("${from.name.lowercase()} ${NewsRetell.name(link)} · ${style.id} · picture $shown · voice $lang · tone ${StudioPrefs.tone} · $secs s · channel «$channel» · " + (if (tpl == null) "new template" else "series ${p.name}"))
            // Gemini reads the news once; the models that draw get its facts and open nothing
            val news = if (isNews) NewsRetell.read(link, language, false, HtmlShow.pageModels(prov.smartModel), "studio_html_retell", { BgTasks.checkpoint() }, say, log) else ""
            if (isNews) log("news: " + news.replace("\n", " | ").take(1500))
            // null: there is no video to watch
            val video = link.takeIf { from == Src.VIDEO }
            if (tpl == null) {
                val user = if (own) scratch(from, link, style, wish, secs, langs, p.aspect) else HtmlRetell.newBrief(style, wish, secs, langs, p.aspect, promos, frameId, channel, news)
                // a light model draws a bare page: the next one is asked, the bare page is kept for the worst case
                var plain: Pair<String, String>? = null
                var other = false
                try {
                    busy(HtmlShow.pageModels(prov.smartModel), say, log, video != null) { m ->
                        say(if (own) t("Gemini рисует анимацию… обычно 2–5 минут", "Gemini draws the animation… usually 2–5 minutes") else if (isNews) t("Gemini рисует анимацию по новости… обычно 2–5 минут", "Gemini draws an animation of the news… usually 2–5 minutes") else t("Gemini смотрит видео и рисует анимацию… обычно 2–5 минут", "Gemini watches the video and draws the animation… usually 2–5 minutes"))
                        val html = ask(task, prov, m, user, video)
                        log("page by $m: ${html.length} B")
                        if (HtmlRetell.bare(html)) {
                            if (plain == null) plain = html to m
                            throw LlmException("a bare page", code = 503)
                        }
                        // scenes that do not match the author's text: asked once more, then taken as they are
                        val scenes = HtmlShow.info(html).scenes.size
                        if (says.isNotEmpty() && scenes != says.size && !other) {
                            log("$scenes scenes for ${says.size} pieces of the text")
                            other = true
                            plain = html to m
                            throw LlmException("other scenes", code = 503)
                        }
                        HtmlMaker(app, prov, p, html, say, log).run { checked(m, html).let { if (HtmlRetell.names(it, channel)) scrub(m, it, channel) else it } } to ""
                    }
                } catch (e: Exception) {
                    val (html, m) = plain ?: throw e
                    log("the best of what came: $m")
                    HtmlMaker(app, prov, p, html, say, log).run { checked(m, html).let { if (HtmlRetell.names(it, channel)) scrub(m, it, channel) else it } } to ""
                }
            } else {
                val old = store.html(p.id, tpl.id)
                val story = busy(HtmlShow.pageModels(prov.smartModel), say, log, video != null) { m ->
                    say(if (isNews) t("Gemini пишет сценарий по новости…", "Gemini writes a script of the news…") else t("Gemini смотрит видео и пишет сценарий…", "Gemini watches the video and writes the script…"))
                    HtmlEdit.timely { Llm.complete(prov, m, "You are a scriptwriter of short animated videos.", HtmlRetell.storyBrief(HtmlShow.info(old).heroes, style, wish, secs, langs, promos, frameId, channel, news),
                        fileUri = video, lowMedia = video != null, maxTokens = 8_000, task = "studio_html_retell", pid = "studio", media = MediaOpts(thinkingLevel = "low"), neighbours = false) }.text.trim()
                }
                log("story: " + story.replace("\n", " | ").take(1500))
                val title = HtmlRetell.title(story)
                val topic = (if (isNews) t("Пересказ новости. Сценарий:\n", "A retelling of a news. The script:\n") else t("Пересказ видео. Сценарий:\n", "A retelling of a video. The script:\n")) + story
                (if (!HtmlEdit.usable(old)) ask(task, prov, HtmlShow.nextBrief(old, topic, "", secs, language, p.aspect), old, 0.5, log)
                else HtmlMaker(app, prov, p, old, say, log).make({ seen -> HtmlShow.nextEdits(old, topic, "", secs, language, p.aspect, seen) }, title.ifBlank { NewsRetell.name(link) }, 0.85).let {
                    HtmlJob.templates[p.id] = it.before
                    it.html
                }).let { h -> if (HtmlRetell.names(h, channel)) HtmlMaker(app, prov, p, h, say, log).scrub(HtmlShow.pageModels(prov.smartModel).first(), h, channel) else h } to title
            }
          }
            // the animation is kept before the voice: a failed voice or build does not lose it
            val e = store.add(p.id, html, NewsRetell.name(link), now(), title) ?: throw CancellationException()
            made = e
            // the author's words are said as they are, whatever the page has written down
            if (says.isNotEmpty()) store.editEpisode(p.id, e.id, now()) { it.copy(text = says.joinToString("\n\n"), lang = lang) }
            if (own) prefs.edit().apply { for (k in listOf("ready", "prompt", "text", "look")) remove("html_own_${p.id}_$k") }.apply()
            synchronized(lines) { lines.forEach { HtmlLog.i(p.id, e.id, it) } }
            if (p.template == null && !own) store.edit(p.id, now()) { it.copy(name = (if (isNews) "🗞 " else "🎬 ") + e.name.take(50)) }
            if (whole) {
                // one voice or several, and the subtitles, as the retelling sheet chose
                castChosen(p.id)
                store.edit(p.id, now()) { x ->
                    x.copy(cast = x.cast.copy(on = several, emote = x.cast.emote || several),
                        subs = if (!subs) (if (p.template == null) "" else x.subs) else if (HtmlSubs.styled(x.subs) != null) x.subs else HtmlSubs.STYLED + subsStyle,
                        subY = if (subs && HtmlSubs.styled(x.subs) == null) 0.78 else x.subY)
                }
                // the animation of a retelling says its text in the passport: the script is written only when it does not
                if (says.isEmpty() && HtmlShow.paragraphs(e.text).isEmpty()) HtmlLog.step(p.id, e.id, "script") { writeScript(prov, p.id, e.id, "", task) }
                voiced(app, p.id, e.id, task) { geminiTake(p.id, e.id, it) }
                HtmlJob.build(app, p.id, e.id, side, task)
            }
            e
        }, { x ->
            val e = made
            if (x !is CancellationException) HtmlLog.w(p.id, e?.id.orEmpty(), "✗ retell: ${x.javaClass.simpleName}: ${x.message}", x)
            if (whole && x !is CancellationException) HtmlJob.note(app, p.id, e?.id.orEmpty(), "✗ " + (if (e == null) (if (own) t("Анимация не получилась", "The animation failed") else t("Пересказ не получился", "The retelling failed")) else t("Ролик не собрался: ", "The video was not built: ") + e.name),
                x.message ?: x.javaClass.simpleName, null)
            if (!isDestroyed) {
                if (e != null && this.pid == p.id) eid = e.id
                render()
                err(x)
            }
        }) { e ->
            Lumen.ui {
                if (isDestroyed || this.pid != p.id) return@ui
                textBox = null
                forget()
                eid = e.id
                if (whole) built() else {
                    render()
                    preview()
                }
            }
        }.ownReport = whole
        render()
    }

    /** The voice of [make] saved to the episode (worker thread). */
    private fun voiced(app: Context, p: String, id: String, task: BgTasks.Task, make: (BgTasks.Task) -> Pair<String, HtmlVoice.Take>) {
        val text = store.get(p)?.episodes?.firstOrNull { it.id == id }?.text ?: throw CancellationException()
        val (by, r) = HtmlLog.step(p, id, "voice") { make(task) }
        HtmlLog.i(p, id, "voice-over: $by · ${r.ms} ms · ${r.words.size} words")
        HtmlVoice.writeWav(store.voiceFile(p, id), r.pcm, r.rate)
        store.editEpisode(p, id, now()) { it.copy(voiced = text, words = r.words, voiceMs = r.ms, voiceBy = by) }
    }

    /** [work] with the models in turn while they are busy or out of their limit (worker thread). */
    private fun <T> busy(models: List<String>, say: (String) -> Unit, log: (String) -> Unit, video: Boolean, work: (String) -> T): T {
        var last: Exception? = null
        for (m in models) try {
            return work(m)
        } catch (e: LlmException) {
            log("$m: HTTP ${e.code}: ${e.message}")
            if (e.code != 429 && e.code != 404 && e.code !in 500..599) throw if (!video) e else IllegalStateException(t("Gemini не открыл видео: ", "Gemini could not open the video: ") + e.message + t(". Видео должно быть открытым, не приватным и не слишком длинным.", ". The video must be public, not private and not too long."), e)
            last = e
            say(t("Модель занята, пробую следующую…", "The model is busy, trying the next one…"))
        } catch (e: IllegalStateException) {
            // no page, a cut page, a page that does not run: another model may do better
            log("$m: ${e.message}")
            last = e
            say(t("Ответ не подошёл, пробую другую модель…", "The answer did not fit, trying another model…"))
        }
        throw last ?: IllegalStateException("no model")
    }

    /** Gemini first (the section is built around it), another connected AI without its key. */
    private fun provider(): Provider = Provider.GEMINI.takeIf { it.isConfigured } ?: AiTasks.requireProvider()

    private fun aiTask(p: HtmlProject, from: String, share: Double, title: String, user: () -> String, topic: String?, edits: (String, Boolean) -> String, done: (String) -> Unit) {
        val prov = try { provider() } catch (e: Exception) { return err(e) }
        lastError = ""
        note = ""
        val app = applicationContext
        BgTasks.run(this, TASK + p.id, title, intent(this, p.id, eid), { task ->
            task.message = "$title… " + t("обычно 1–4 минуты", "usually 1–4 minutes")
            HtmlLog.step(p.id, from, title) {
                val old = store.html(p.id, from)
                val log = { s: String -> HtmlLog.i(p.id, from, s) }
                // a page without lines cannot be edited, only written anew
                if (!HtmlEdit.usable(old)) ask(task, prov, user(), old, share, log)
                else HtmlMaker(app, prov, p, old, { BgTasks.progress(task.key, it) }, log).make({ edits(old, it) }, topic, if (topic != null) 0.85 else 0.6).let {
                    if (topic != null) HtmlJob.templates[p.id] = it.before
                    it.html
                }
            }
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
        val (tp, w, s, l) = listOf(topic, listOf(wish.trim(), HtmlRetell.framing(frameId), HtmlRetell.promo(promos)).filter { it.isNotEmpty() }.joinToString("\n"), seconds.toString(), langName(topic))
        aiTask(p, tpl.id, 0.5, t("Gemini продолжает шаблон", "Gemini continues the template"), { HtmlShow.nextBrief(store.html(p.id, tpl.id), tp, w, s.toInt(), l, p.aspect) }, tp,
            { old, seen -> HtmlShow.nextEdits(old, tp, w, s.toInt(), l, p.aspect, seen) }) { html ->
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
        aiTask(p, e.id, 0.8, t("Gemini правит анимацию", "Gemini is changing the animation"), { HtmlShow.fixBrief(store.html(p.id, e.id), wish, problem, p.aspect) }, null,
            { old, seen -> HtmlEdit.fix(old, wish, problem, seen) }) { replaced(p.id, e.id, it) }
    }

    // ---------- voice ----------

    private fun hasVoice(p: HtmlProject, e: HtmlEpisode) = HtmlJob.hasVoice(store, p, e)

    private fun voiceName(e: HtmlEpisode) = when (e.voiceBy) {
        "mic" -> t("Ваша запись", "Your recording")
        "file" -> t("Из файла", "From a file")
        else -> "Gemini " + MyVoices.nameOf(e.voiceBy)
    }

    /** Paragraphs of the text on the screen; without a text null, and the auto script is offered. */
    private fun needText(id: String): List<String>? {
        saveInputs()
        val says = HtmlShow.paragraphs(project?.episodes?.firstOrNull { it.id == id }?.text.orEmpty())
        return says.ifEmpty { null.also { project?.let { textSheet(it, id) } } }
    }

    /** [write] makes the text first, when there is none; [make] reads it: who speaks and the sound. */
    private fun voiceTask(p: String, id: String, title: String, thenBuild: Boolean = false, write: ((BgTasks.Task) -> Unit)? = null, make: (BgTasks.Task) -> Pair<String, HtmlVoice.Take>) {
        val e = store.get(p)?.episodes?.firstOrNull { it.id == id } ?: return
        if (BgTasks.find(TASK + p) != null) return
        val app = applicationContext
        val side = side
        stopPlayer()
        lastError = ""
        note = ""
        BgTasks.run(this, TASK + p, title, intent(this, p, id), { task ->
            write?.let { HtmlLog.step(p, id, "script") { it(task) } }
            voiced(app, p, id, task, make)
            if (thenBuild) HtmlJob.build(app, p, id, side, task)
        }, { x -> if (thenBuild) told(app, p, e, x); failed(x) }) { if (thenBuild) built() else if (!isDestroyed) render() }.ownReport = thenBuild
        render()
    }

    private fun style(lang: String): String = VoiceTone.direction(Prompts.get("studio_tts_note"), StudioPrefs.tone, StudioPrefs.rate,
        StudioPrefs.geminiWish, StudioPrefs.geminiMix, Studio.langName(lang)).takeIf {
            // as in "Clips": without a choice of the author nothing goes to the voice but the text, so there is nothing to read aloud
            VoiceTone.of(StudioPrefs.tone).id != VoiceTone.DEFAULT || StudioPrefs.geminiWish.isNotBlank() || StudioPrefs.rate !in 0..10
        }.orEmpty()

    /** Without a text the AI writes the script by itself first. */
    private fun voiceGemini(p: HtmlProject, id: String, thenBuild: Boolean = false) {
        saveInputs()
        val e = store.get(p.id)?.episodes?.firstOrNull { it.id == id } ?: return
        if (HtmlShow.paragraphs(e.text).isEmpty()) {
            if (!castSet(p.id)) store.edit(p.id, now()) { if (it.cast.used) it else it.copy(cast = it.cast.copy(on = true, emote = true)) }
            return auto(p.id, id, "", voice = true, build = thenBuild)
        }
        // the text is still in the old language: it is translated on the way
        val other = VoiceLangs.other(e.text, e.lang, project?.lang.orEmpty())
        val prov = if (!other) null else try { provider() } catch (x: Exception) { return err(x) }
        voiceTask(p.id, id, t("Gemini озвучивает", "Gemini is voicing"), thenBuild, prov?.let { a -> { task: BgTasks.Task -> translate(a, p.id, id, task) } }) { geminiTake(p.id, id, it) }
    }

    /** The text of the episode in the voices of its heroes (worker thread). */
    private fun geminiTake(pid: String, id: String, task: BgTasks.Task): Pair<String, HtmlVoice.Take> {
        val p = store.get(pid) ?: throw CancellationException()
        val e = p.episodes.firstOrNull { it.id == id } ?: throw CancellationException()
        val says = HtmlShow.paragraphs(e.text)
        val narrator = GeminiVoice.voice(StudioPrefs.geminiVoice).name
        // the words are ready: their own letters say more than a setting
        val said = says.joinToString(" ")
        val lang = VoiceLangs.read(said, e.lang, p.lang) ?: Settings.lang
        val o = p.cast
        val key = HtmlScript.key(says.size, o, narrator)
        val g = if (!o.used) null else e.given?.takeIf { it.of == key && it.who.size == says.size } ?: run {
            task.message = t("Gemini раздаёт роли и интонации…", "Gemini is giving out the roles and intonations…")
            val heroes = HtmlShow.info(store.html(pid, id)).heroes
            HtmlVoice.roles(says, o, narrator, p.roles, e.name + if (heroes.isEmpty()) "" else ". Герои в кадре: " + heroes.joinToString(), key).also { c ->
                store.edit(pid, now()) { x -> x.copy(roles = HtmlVoice.withNew(x.roles, c), episodes = x.episodes.map { if (it.id == id) it.copy(given = c) else it }) }
            }
        }
        val voices = if (g == null || !o.on) says.map { narrator } else g.who.map { VoiceCast.voiceOf(g.roles, it, narrator) }
        return narrator to HtmlVoice.gemini(says, voices, if (o.emote) g?.say.orEmpty() else emptyList(), StudioPrefs.geminiModel, ClipsKit.voiceOrder, style(lang), lang, File(cacheDir, "html5_tts"), { HtmlLog.i(pid, id, it) }) { task.message = it }
    }

    /** The voice as in "🎬 Clips": manner, own wishes, several voices, own voices, models, the prompt. */
    private fun voiceSheet(p: HtmlProject, eid: String) {
        saveInputs()
        val ru = Settings.lang == "ru"
        bottomSheet(t("🎙 Как озвучить", "🎙 How to voice"), onDismiss = { stopPlayer(); if (!isDestroyed) render() }) { dismiss ->
            langSpinner(p.id)
            muted(t("Готовый сценарий на другом языке перед озвучкой переведётся сам. Надписи в самой анимации не меняются.", "A ready script in another language is translated before the voicing. The writing in the animation itself does not change."))
            muted(t("Голос диктора. При многоголосой озвучке (ниже) он читает текст без героя, а герои получают свои голоса.", "The narrator's voice. With several voices (below) it reads the lines of no hero, the heroes get voices of their own."))
            voiceChips(this)
            button(t("▶ Послушать голос", "▶ Listen to the voice"), style = BtnStyle.TONAL) { tryVoice() }
            muted(t("Новый пример — один запрос из дневного лимита, повторно — бесплатно.", "A new sample is one request of the daily limit, playing it again is free."))
            button(t("🎤 Мои голоса: придумать или скопировать", "🎤 My voices: invent or copy"), style = BtnStyle.TEXT) {
                dismiss()
                myVoices { if (!isDestroyed) voiceSheet(p, eid) }
            }
            ClipsKit.voiceManner(this@HtmlActivity, this) {}
            spinner(t("Темп речи", "Speech rate"), listOf(-10 to t("спокойно", "calm"), 0 to t("обычно", "normal"), 10 to t("бодро", "brisk"), 20 to t("быстро", "fast")), StudioPrefs.rate) { StudioPrefs.rate = it }

            h2(t("🎭 Герои и интонации", "🎭 Heroes and intonations"))
            castOptions(this, store.get(p.id)?.cast ?: p.cast) { o -> castChosen(p.id); store.edit(p.id, now()) { it.copy(cast = o) } }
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
    /** The AI looks through the animation and writes the script: words, heroes, intonations. */
    private fun textSheet(p: HtmlProject, id: String) {
        saveInputs()
        val old = store.get(p.id)?.cast ?: p.cast
        var cast = if (old.used) old else old.copy(on = true, emote = true)
        bottomSheet(t("🪄 Автосценарий", "🪄 Auto script")) { dismiss ->
            muted(t("ИИ сам разберёт анимацию, придумает реплики под её сцены и раздаст их героям. Сама анимация не меняется.", "The AI looks through the animation, writes the lines for its scenes and gives them to the heroes. The animation itself does not change."))
            val box = edit(t("Пожелания (необязательно): тема, тон, призыв в конце…", "Wishes (optional): the topic, tone, call at the end…"), Lumen.prefs.getString("html5_ask", "").orEmpty(), multiline = true)
            if (ClipsKit.FULL) button(t("📚 Готовые промпты и мои", "📚 Ready prompts and mine"), style = BtnStyle.TONAL) { ClipsKit.templates(this@HtmlActivity, { box.text.toString() }) { box.setText(it) } }
            langSpinner(p.id)
            val tail = edit(t("Концовка слово в слово: «Подпишись!» (необязательно)", "The ending word for word: \"Subscribe!\" (optional)"), store.get(p.id)?.tail.orEmpty())
            var proof = store.get(p.id)?.proof != false
            check(t("✍ Вычитка редактором (ещё один запрос)", "✍ Proofreading (one more request)"), proof) { proof = it }
            h2(t("🎭 Герои и интонации", "🎭 Heroes and intonations"))
            castOptions(this, cast) { cast = it.copy(comic = cast.comic) }
            comicPicker(this, cast.comic) { cast = cast.copy(comic = it) }
            button(t("📝 Промпт сценария", "📝 Prompt of the script"), style = BtnStyle.TEXT) {
                dismiss()
                promptSheet("studio_html_text", t("📝 Промпт сценария", "📝 Prompt of the script"),
                    t("{prompt} — ваши пожелания, {seconds} и {words} — длина, {lang} — язык, {count} — сцены и число реплик, {now} — текст сейчас, {html} — код анимации. Роли, интонации и время добавятся сами.",
                        "{prompt} — your wishes, {seconds} and {words} — the length, {lang}, {count} — scenes and the number of lines, {now} — the present text, {html} — the code. Roles, intonations and times are added by themselves.")) { textSheet(p, id) }
            }
            fun go(voice: Boolean, build: Boolean) {
                val ask = box.text.toString().trim()
                Lumen.prefs.edit().putString("html5_ask", ask).apply()
                store.edit(p.id, now()) { it.copy(cast = cast, tail = tail.text.toString().trim(), proof = proof) }
                dismiss()
                auto(p.id, id, ask, voice, build)
            }
            button(t("🚀 Сценарий, озвучка и сборка", "🚀 Script, voice and video"), primary = true) { go(voice = true, build = true) }
            button(t("✨ Сценарий и озвучка", "✨ Script and voice"), style = BtnStyle.TONAL) { go(voice = true, build = false) }
            button(t("✍ Только сценарий", "✍ The script only"), style = BtnStyle.TEXT) { go(voice = false, build = false) }
        }
    }

    private fun Col.langSpinner(pid: String, then: () -> Unit = {}) = spinner(t("🌐 Язык сценария и озвучки", "🌐 Language of the script and voice"),
        VoiceLangs.ALL.map { (id, r, e) -> id to if (id.isEmpty()) t("Как в анимации", "As in the animation") else if (Settings.lang == "ru") r else e }, store.get(pid)?.lang.orEmpty()) { l ->
            if (l != store.get(pid)?.lang) {
                saveInputs()
                store.edit(pid, now()) { it.copy(lang = l) }
                then()
            }
        }

    private fun auto(pid: String, id: String, ask: String, voice: Boolean, build: Boolean) {
        val prov = try { provider() } catch (x: Exception) { return err(x) }
        if (voice) return voiceTask(pid, id, t("Сценарий и озвучка", "Script and voice"), build, { writeScript(prov, pid, id, ask, it) }) { geminiTake(pid, id, it) }
        if (BgTasks.find(TASK + pid) != null) return
        lastError = ""
        note = ""
        BgTasks.run(this, TASK + pid, t("ИИ пишет сценарий", "The AI is writing the script"), intent(this, pid, id), { HtmlLog.step(pid, id, "script") { writeScript(prov, pid, id, ask, it) } },
            { x -> if (!isDestroyed) { render(); err(x) } }) {
            if (!isDestroyed) {
                note = "✅ " + t("Сценарий готов: проверьте слова и кто их говорит, потом озвучьте.", "The script is ready: check the words and who says them, then voice it.")
                render()
            }
        }
        render()
    }

    /** Worker thread. */
    private fun writeScript(prov: Provider, pid: String, id: String, ask: String, task: BgTasks.Task) {
        task.message = t("ИИ разбирает анимацию и пишет сценарий…", "The AI studies the animation and writes the script…")
        val p = store.get(pid) ?: throw CancellationException()
        val e = p.episodes.firstOrNull { it.id == id } ?: throw CancellationException()
        val o = p.cast
        val i = info(p, e)
        val html = store.html(pid, id)
        val sec = i.durationMs / 1000
        val lang = p.lang.ifBlank { VoiceLangs.page(html) ?: VoiceLangs.of(e.text.ifBlank { i.title + " " + e.topic }) ?: Settings.lang }
        val user = Prompts.fill("studio_html_text", mapOf("prompt" to ask.ifBlank { "Придумай сам: пойми по коду, о чём анимация, кто в ней герои и что они делают, и напиши живой сценарий с зацепкой и концовкой." },
            "seconds" to "$sec", "words" to "${Math.round(sec * HtmlShow.WORDS_PER_SEC)}", "lang" to Studio.langName(lang), "count" to HtmlScript.count(i),
            "now" to e.text.ifBlank { "—" }, "html" to HtmlScript.code(html))) + HtmlScript.rule(o, p.roles) + VoiceLangs.rule(lang) + HtmlScript.tailRule(p.tail) + VoiceCast.comicRule(o.comic)
        var r = LlmJson.call(prov, prov.smartModel, HtmlScript.SYSTEM, user, "studio_html_text", "studio", 12_000, { HtmlScript.parse(it, o, i, lang) },
            hint = "{\"lines\":[{\"t\":0,\"text\":\"…\"}]}", fullRetries = 2).value
        if (p.proof) try {
            task.message = t("Редактор вычитывает реплики…", "The editor is reading the lines…")
            val l = LlmJson.call(prov, prov.smartModel, "Ты редактор и носитель языка. Отвечаешь только JSON.", HtmlScript.proofPrompt(r.lines, r.who, Studio.langName(lang)) + VoiceCast.comicRule(o.comic),
                "studio_html_proof", "studio", 8_000, { HtmlScript.proofread(it, r.lines.size, lang) }).value
            r = HtmlScript.Script(l, r.marks, r.roles, r.who, r.how, r.pageMs, r.post)
        } catch (x: CancellationException) {
            throw x
        } catch (x: Exception) {
            HtmlLog.w(pid, id, "the script goes without proofreading: ${x.message?.take(120)}")
        }
        r = HtmlScript.withTail(r, p.tail, i.durationMs)
        HtmlLog.i(pid, id, "script by ${prov.name} ${prov.smartModel} · $lang · page ${i.durationMs} ms (the AI says ${r.pageMs}) · " +
            r.lines.indices.joinToString(" | ") { k -> "${r.marks.getOrNull(k) ?: "?"} ${r.who.getOrElse(k) { "" }} [${r.how.getOrElse(k) { "" }}] ${r.lines[k]}" })
        val narrator = GeminiVoice.voice(StudioPrefs.geminiVoice).name
        val given = if (!o.used) null else CutsCast(HtmlScript.key(r.lines.size, o, narrator), HtmlVoice.keep(VoiceCast.voiced(r.roles, o, narrator), p.roles), r.who, r.how)
        store.edit(pid, now()) { x ->
            x.copy(roles = HtmlVoice.withNew(x.roles, given), episodes = x.episodes.map {
                if (it.id != id) it else it.copy(text = r.lines.joinToString("\n\n"), marks = r.marks, given = given, post = r.post.ifBlank { it.post }, lang = lang,
                    // the length was not found in the code of the page
                    pageMs = if (!i.known && it.pageMs == 0L && i.durationMs == HtmlShow.DEFAULT_MS) r.pageMs else it.pageMs)
            })
        }
    }

    /** The script in the language of the project; the heroes, intonations and moments stay (worker thread). */
    private fun translate(prov: Provider, pid: String, id: String, task: BgTasks.Task) {
        val p = store.get(pid) ?: throw CancellationException()
        val e = p.episodes.firstOrNull { it.id == id } ?: throw CancellationException()
        val says = HtmlShow.paragraphs(e.text)
        task.message = t("Перевожу сценарий: ", "Translating the script: ") + Studio.langName(p.lang) + "…"
        val l = LlmJson.call(prov, prov.smartModel, "Ты переводчик и носитель языка. Отвечаешь только JSON.", HtmlScript.translatePrompt(says, e.given?.who.orEmpty(), p.lang),
            "studio_html_translate", "studio", 8_000, { HtmlScript.proofread(it, says.size, p.lang) }, hint = "{\"lines\":[\"…\"]}", fullRetries = 2).value
        HtmlLog.i(pid, id, "translated to ${p.lang}: " + l.joinToString(" | "))
        store.editEpisode(pid, id, now()) { it.copy(text = l.joinToString("\n\n"), lang = p.lang) }
    }

    private fun translateNow(pid: String, id: String) {
        val prov = try { provider() } catch (x: Exception) { return err(x) }
        if (BgTasks.find(TASK + pid) != null) return
        saveInputs()
        note = ""
        BgTasks.run(this, TASK + pid, t("Перевод сценария", "Translating the script"), intent(this, pid, id), { HtmlLog.step(pid, id, "translate") { translate(prov, pid, id, it) } }, { x -> failed(x) }) {
            if (!isDestroyed) {
                note = "✅ " + t("Сценарий переведён: проверьте и озвучьте.", "The script is translated: check it and voice it.")
                render()
            }
        }
        render()
    }

    /** Who says every line and how, changed by hand. */
    private fun whoSheet(p: HtmlProject, e: HtmlEpisode, g: CutsCast) {
        saveInputs()
        val says = HtmlShow.paragraphs(e.text)
        val ru = Settings.lang == "ru"
        var now = g
        fun keep(n: CutsCast) {
            now = n
            store.edit(p.id, now()) { x -> x.copy(roles = HtmlVoice.withVoices(x.roles, n.roles), episodes = x.episodes.map { if (it.id == e.id) it.copy(given = n, voiced = "") else it }) }
        }
        bottomSheet(t("🎭 Кто и как говорит", "🎭 Who speaks and how"), onDismiss = { if (!isDestroyed) render() }) {
            muted(t("Голос героя один на всю серию. После изменений озвучьте ролик заново.", "A hero has one voice in the whole series. Voice the video again after a change."))
            if (now.roles.isNotEmpty()) rolesEditor(this, now.roles) { keep(now.copy(roles = it)) }
            says.forEachIndexed { k, s ->
                p("${k + 1}. $s", 15f)
                if (now.roles.size > 1) spinner(t("Кто говорит", "Who speaks"), now.roles.map { it.name to it.name }, now.who.getOrElse(k) { "" }) { w ->
                    if (w != now.who.getOrNull(k)) keep(now.copy(who = says.indices.map { if (it == k) w else now.who.getOrElse(it) { "" } }))
                }
                val how = now.say.getOrElse(k) { "" }
                val marks = VoiceCast.MARKS.map { it.first to if (ru) it.second else it.third }
                spinner(t("Интонация", "Intonation"), if (marks.any { it.first == how }) marks else listOf(how to how) + marks, how) { m ->
                    if (m != now.say.getOrElse(k) { "" }) keep(now.copy(say = says.indices.map { if (it == k) m else now.say.getOrElse(it) { "" } }))
                }
            }
        }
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
            voiceTask(p, id, t("Обработка записи", "Processing the recording")) { "mic" to HtmlVoice.recorded(says, pcm, rec.rate, log) }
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

    private fun preview() {
        val p = project ?: return
        val id = p.episodes.firstOrNull { it.id == eid }?.id ?: return
        if (BgTasks.find(TASK + p.id) != null) return
        saveInputs()
        note = ""
        val app = applicationContext
        BgTasks.run(this, TASK + p.id, t("Кадры ролика", "Frames of the video"), intent(this, p.id, id), { HtmlJob.preview(app, p.id, id, it) }, { failed(it) }) {
            if (isDestroyed) return@run
            if (HtmlJob.previews[HtmlJob.id(p.id, id)].orEmpty().all { flat(it) }) note = "⚠ " + t("Кадры пустые: страница ничего не нарисовала. Попробуйте «🛠 Исправить».", "The frames are empty: the page drew nothing. Try \"🛠 Fix\".")
            render()
        }.ownReport = true
        render()
    }

    private fun failed(e: Throwable) {
        if (isDestroyed) return
        render()
        if (e !is HtmlHost.PageError) err(e)
    }

    /** One colour all over: nothing is drawn. */
    private fun flat(b: Bitmap): Boolean {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return px.all { it == px[0] }
    }

    private val side: Int get() = if (full) 1080 else 720

    /** Asks before a long work on a page that hardly moves. */
    private fun moving(p: String, id: String, go: () -> Unit) {
        if (HtmlJob.id(p, id) !in HtmlJob.still) return go()
        confirm(t("Анимация почти не двигается", "The animation hardly moves"), t("В видео будет стоячая картинка. Лучше сначала вернуть прежнюю анимацию или загрузить исходный файл.", "The video will be a still picture. Better bring the previous animation back or load the original file first."),
            t("Всё равно собрать", "Build anyway")) { go() }
    }

    private fun build() {
        val p = project ?: return
        val e = p.episodes.firstOrNull { it.id == eid } ?: return
        if (BgTasks.find(TASK + p.id) != null) return
        saveInputs()
        stopPlayer()
        note = ""
        val app = applicationContext
        val side = side
        BgTasks.run(this, TASK + p.id, t("Сборка: ", "Building: ") + e.name, intent(this, p.id, e.id), { HtmlJob.build(app, p.id, e.id, side, it) },
            { x -> told(app, p.id, e, x); failed(x) }) { built() }.ownReport = true
        render()
    }

    private fun remusic() {
        val p = project ?: return
        val e = p.episodes.firstOrNull { it.id == eid } ?: return
        if (BgTasks.find(TASK + p.id) != null) return
        saveInputs()
        note = ""
        val app = applicationContext
        BgTasks.run(this, TASK + p.id, t("Музыка: ", "Music: ") + e.name, intent(this, p.id, e.id), { HtmlJob.music(app, p.id, e.id, it) },
            { x -> told(app, p.id, e, x); failed(x) }) { built() }.ownReport = true
        render()
    }

    private fun built() {
        if (isDestroyed) return
        note = "✅ " + t("Видео готово и сохранено в галерею.", "The video is ready and saved to the gallery.")
        render()
    }

    /** A failed build is told about in a notification when the app is not on the screen. */
    private fun told(app: Context, p: String, e: HtmlEpisode, x: Throwable) {
        if (!BgTasks.visible && x !is CancellationException) HtmlJob.note(app, p, e.id, "✗ " + t("Ролик не собрался: ", "The video was not built: ") + e.name, x.message ?: x.javaClass.simpleName, null)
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
