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
import android.graphics.Canvas
import android.os.Build
import android.os.Bundle
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CancellationException

/**
 * "🦴 Bones": skeletal animation. The AI writes a short plan of scenes ([StudioBones]), the phone does the rest: the voice (Edge),
 * the skeleton animation ([StudioBonesRig], OpenBone runtime), the preview and the MP4 through the common [StudioService].
 */
class StudioBonesActivity : LumenBase() {
    companion object {
        private const val TASK = "studio:bones:"
        private const val FILE_PREFIX = "Lumen_Bones_"
        private const val REQ_PACK = 7420

        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, StudioBonesActivity::class.java))

        /** Voice, animation and sounds of [plan] put together; [voiced] as in [BonesTrack.build]. */
        fun film(ctx: Context, plan: BonePlan, portrait: Boolean, subs: Boolean, rate: Int, voiced: List<Pair<ShortArray, List<SWord>>?>): Pair<StudioPlan, StudioAudio.Pcm> {
            val tr = BonesTrack.build(plan, rate, voiced)
            val film = StudioBonesRig(BonesShow.stage(ctx), plan, tr.times, tr.words, tr.totalMs, portrait).build()
            val show = BonesShow(film, plan.scenes, portrait, BonesShow.pictures(ctx))
            val loud = film.sfx.filter { it.third }.map { it.first to it.second }
            val quiet = film.sfx.filter { !it.third }.map { it.first to it.second }
            val sound = StudioSfx.mix(StudioSfx.mix(tr.pcm, rate, loud, 0.3f), rate, quiet, 0.09f)
            val studio = StudioPlan(StudioBones.script(plan), tr.words, tr.times, tr.times.map { Studio.captions(tr.words, it.words) }, tr.totalMs,
                StudioStyle.DARK, 0xFFFFE27A.toInt(), layers = if (subs) StudioLayers.ALL else StudioLayers.GRAPHICS, bones = show)
            return studio to StudioAudio.Pcm(sound, rate)
        }
    }

    /** Settings and the text of the idea, kept between visits. */
    private object Prefs {
        private val p get() = Lumen.prefs
        var topic: String
            get() = p.getString("studio_bones_topic", "") ?: ""
            set(v) = p.edit().putString("studio_bones_topic", v).apply()
        var portrait: Boolean
            get() = p.getBoolean("studio_bones_portrait", true)
            set(v) = p.edit().putBoolean("studio_bones_portrait", v).apply()
        var seconds: Int
            get() = p.getInt("studio_bones_seconds", 30)
            set(v) = p.edit().putInt("studio_bones_seconds", v).apply()
        var voice: Boolean
            get() = p.getBoolean("studio_bones_voice", true)
            set(v) = p.edit().putBoolean("studio_bones_voice", v).apply()
        var subs: Boolean
            get() = p.getBoolean("studio_bones_subs", true)
            set(v) = p.edit().putBoolean("studio_bones_subs", v).apply()
        /** How the plan is made: by the AI of the app (a key) or by a file from any AI chat. */
        var byFile: Boolean
            get() = p.getBoolean("studio_bones_by_file", false)
            set(v) = p.edit().putBoolean("studio_bones_by_file", v).apply()
        var newHero: Boolean
            get() = p.getBoolean("studio_bones_new_hero", false)
            set(v) = p.edit().putBoolean("studio_bones_new_hero", v).apply()
        var newPlace: Boolean
            get() = p.getBoolean("studio_bones_new_place", false)
            set(v) = p.edit().putBoolean("studio_bones_new_place", v).apply()
        /** Wishes for the new hero and the new place. */
        var hero: String
            get() = p.getString("studio_bones_hero", "") ?: ""
            set(v) = p.edit().putString("studio_bones_hero", v).apply()
        var place: String
            get() = p.getString("studio_bones_place", "") ?: ""
            set(v) = p.edit().putString("studio_bones_place", v).apply()
        /** Tokens of the last AI request, "in/out". */
        var tokens: String
            get() = p.getString("studio_bones_tokens", "") ?: ""
            set(v) = p.edit().putString("studio_bones_tokens", v).apply()
        /** The last built video and where it was saved. */
        var video: String
            get() = p.getString("studio_bones_video", "") ?: ""
            set(v) = p.edit().putString("studio_bones_video", v).apply()
        var savedAs: String
            get() = p.getString("studio_bones_saved", "") ?: ""
            set(v) = p.edit().putString("studio_bones_saved", v).apply()
        var pending: Boolean
            get() = p.getBoolean("studio_bones_pending", false)
            set(v) = p.edit().putBoolean("studio_bones_pending", v).apply()
    }

    private val planFile by lazy { File(filesDir, "lumen/studio/bones/plan.json").apply { parentFile?.mkdirs() } }
    private var plan: BonePlan? = null
    private var topicEdit: EditText? = null
    private var heroEdit: EditText? = null
    private var placeEdit: EditText? = null
    private var status: Pair<TextView, ProgressBar>? = null
    private var renderBar: Pair<TextView, ProgressBar>? = null
    private var preview: BonesPreview? = null
    private var showPreview = false
    /** A task of this section was running at the last [render]. */
    private var busy = false

    private val jobListener: () -> Unit = { onJob() }
    private val watcher: () -> Unit = {
        val task = BgTasks.find(TASK)
        if (task == null && busy && alive()) {
            // done, failed or stopped — maybe started from an earlier opening of this screen
            load()
            render()
        } else if (task != null && task.message.isNotBlank()) status?.let { (tv, bar) ->
            tv.text = task.message
            bar.showProgress(task.message)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BgTasks.watchers += watcher
        load()
        render()
    }

    override fun onDestroy() {
        BgTasks.watchers -= watcher
        preview?.stop()
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        StudioJob.listener = jobListener
        if (!StudioJob.running) adoptResult()
        render()
    }

    override fun onStop() {
        saveTopic()
        preview?.stop()
        if (StudioJob.listener === jobListener) StudioJob.listener = null
        super.onStop()
    }

    private fun load() {
        plan = if (planFile.exists()) StudioBones.parse(planFile.readText()) else null
    }

    private fun save(p: BonePlan) {
        val ok = StudioBones.checked(p)
        plan = ok
        runCatching { planFile.writeText(StudioBones.toJson(ok).toString()) }.onFailure { L.w("studio", "bones: ${it.message}") }
    }

    private fun saveTopic() {
        topicEdit?.let { Prefs.topic = it.text.toString().trim() }
        heroEdit?.let { Prefs.hero = it.text.toString().trim() }
        placeEdit?.let { Prefs.place = it.text.toString().trim() }
    }

    private fun lang() = Studio.voiceLang(StudioPrefs.voiceLang, EdgeTts.detectLang(plan?.scenes?.joinToString(" ") { it.say } ?: Prefs.topic), Settings.lang)

    // ---------- layout ----------

    private fun render() {
        saveTopic()
        preview?.stop()
        preview = null
        status = null
        renderBar = null
        topicEdit = null
        heroEdit = null
        placeEdit = null
        val c = Col(this)
        c.add(StudioActivity.tabs(this, StudioActivity.BONES_TAB) { i -> if (i != StudioActivity.BONES_TAB) StudioActivity.openTab(this, i) }, 0)
        c.muted(t("Мультик на скелетной анимации: герой ходит, прыгает, говорит. ИИ пишет короткий план сцен, движения телефон строит сам. Это прототип.",
            "A cartoon on skeletal animation: the hero walks, jumps and talks. AI writes a short plan of scenes, the phone builds the motion. This is a prototype."))
        val busy = BgTasks.find(TASK)
        this.busy = busy != null
        ideaCard(c, busy)
        plan?.let {
            scenesCard(c, it, busy != null)
            videoCard(c, it, busy)
        }
        page(t("🦴 Кости", "🦴 Bones"), c.root, keepScroll = true)
    }

    private fun working(c: Col, busy: BgTasks.Task) {
        status = c.working(busy.message.ifBlank { busy.title })
        c.button(t("Отмена", "Cancel"), style = BtnStyle.TEXT) { BgTasks.stop(busy) }
    }

    private fun ideaCard(c: Col, busy: BgTasks.Task?) = c.card {
        add(text(ctx, t("1. Идея", "1. Idea"), Type.TITLE_M, bold = true), 0)
        topicEdit = edit(t("О чём ролик? Например: почему звёзды мерцают", "What is it about? For example: why stars twinkle"), Prefs.topic, multiline = true)
        spinner(t("Кадр", "Frame"), listOf(true to "📱 9:16", false to "🖥 16:9"), Prefs.portrait) {
            Prefs.portrait = it
            render()
        }
        spinner(t("Длина", "Length"), StudioBones.SECONDS.map { it to t("$it с", "$it s") }, Prefs.seconds) { Prefs.seconds = it }
        spinner(t("Язык озвучки (общий со Студией)", "Voice-over language (shared with the Studio)"), Studio.VOICE_LANGS.map { it to Studio.langName(it) }, lang()) { StudioPrefs.voiceLang = it }
        check(t("🎭 Новый герой (иначе нынешний)", "🎭 A new hero (otherwise the present one)"), Prefs.newHero) {
            Prefs.newHero = it
            render()
        }
        if (Prefs.newHero) heroEdit = edit(t("Какой? Например: рыжий кот-космонавт", "Which one? For example: a ginger astronaut cat"), Prefs.hero, multiline = true)
        check(t("🏞 Новое место (иначе нынешнее)", "🏞 A new place (otherwise the present one)"), Prefs.newPlace) {
            Prefs.newPlace = it
            render()
        }
        if (Prefs.newPlace) placeEdit = edit(t("Какое? Например: пустыня на Марсе", "Which one? For example: a desert on Mars"), Prefs.place, multiline = true)
        if (Prefs.newHero || Prefs.newPlace) muted(t("Картинки рисует ИИ кодом SVG: ответ длиннее (около 3–10 тыс. токенов), и сильная модель рисует заметно лучше.",
            "The AI draws the pictures as SVG code: the answer is longer (about 3–10 thousand tokens), and a strong model draws much better."))
        if (busy?.key == TASK + "plan") return@card working(this, busy)
        if (busy != null) return@card
        spinner(t("Кто составляет", "Who makes it"), listOf(false to t("✨ ИИ в приложении", "✨ AI in the app"), true to t("📄 Файл из ИИ-чата", "📄 A file from an AI chat")), Prefs.byFile) {
            Prefs.byFile = it
            render()
        }
        if (Prefs.byFile) fromFile(this)
        else button(if (plan == null) t("✨ Составить", "✨ Make it") else t("✨ Составить заново", "✨ Make it again"), primary = plan == null, style = if (plan == null) null else BtnStyle.TONAL) { makePlan() }
        button(t("Показать пример без ИИ", "Show an example without AI"), style = BtnStyle.TEXT) { replace(StudioBones.sample(lang() != "ru")) }
        val own = BonesArt.files(ctx).size
        if (own > 0) button(t("↩ Вернуть робота и лес", "↩ Bring back the robot and the forest"), style = BtnStyle.TEXT) {
            BonesArt.clear(this@StudioBonesActivity)
            render()
        }
    }

    // ---------- one file from any AI chat, by choice ----------

    private fun fromFile(c: Col) = with(c) {
        muted(t("Ключ не нужен: скопируйте задание в Gemini, Claude, ChatGPT или другой чат и вставьте сюда его ответ — файл .json, .zip или текст.",
            "No key is needed: copy the task to Gemini, Claude, ChatGPT or another chat and put its answer here — a .json or .zip file, or the text."))
        row(
            btn(ctx, t("📋 Скопировать задание", "📋 Copy the task"), style = BtnStyle.TONAL) {
                request()?.let {
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Lumen", it))
                    toast(t("Скопировано. Вставьте в чат, потом верните сюда файл или ответ.", "Copied. Paste it into the chat, then bring the file or the answer here."))
                }
            },
            btn(ctx, t("↗ Отправить", "↗ Send"), style = BtnStyle.TEXT) { request()?.let { shareText("Lumen", it) } }
        )
        row(
            btn(ctx, t("📥 Открыть файл", "📥 Open a file"), style = BtnStyle.TONAL) { pickPack() },
            btn(ctx, t("Вставить ответ", "Paste the answer"), style = BtnStyle.TEXT) {
                val s = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@StudioBonesActivity)?.toString().orEmpty()
                if (s.isBlank()) toast(t("Буфер пуст", "The clipboard is empty"))
                else if (s.trimStart().startsWith("⟦Lumen")) toast(t("Это само задание — скопируйте ответ чата", "This is the task itself — copy the answer of the chat"))
                else takePack { s.toByteArray() }
            }
        )
    }

    /** The request for the scenes and, when chosen, the pictures; the same for the AI of the app and for a chat. Null = no idea written. */
    private fun request(): String? {
        saveTopic()
        val topic = Prefs.topic
        if (topic.isEmpty()) {
            toast(t("Напишите, о чём ролик", "Write what the video is about"))
            return null
        }
        // the language of the new plan follows the idea, not the old plan
        val lang = Studio.voiceLang(StudioPrefs.voiceLang, EdgeTts.detectLang(topic), Settings.lang)
        return StudioBonesPack.request(Prompts.fill("studio_bones", StudioBones.vars(topic, Prefs.seconds, Studio.langName(lang))),
            Prefs.hero.takeIf { Prefs.newHero }, Prefs.place.takeIf { Prefs.newPlace })
    }

    private fun pickPack() {
        try {
            // chats and file managers call these files by many types
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_PACK)
        } catch (e: Exception) {
            err(e)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != REQ_PACK || resultCode != RESULT_OK) return
        takePack {
            val out = java.io.ByteArrayOutputStream()
            contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(64 * 1024)
                while (out.size() <= StudioBonesPack.MAX_FILE) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            out.toByteArray()
        }
    }

    /** Keeps the pictures of a pack that can be drawn (worker thread): a broken one is found now, not in the finished video. */
    private fun keepArt(app: Context, pack: BonePack): BonePack {
        val good = pack.art.filter { (n, a) ->
            val f = File(app.cacheDir, "bones_check.${a.ext}").apply { writeBytes(a.bytes) }
            (BonesArt.decode(n, f) != null).also { f.delete() }
        }
        if (good.isNotEmpty()) BonesArt.save(app, good)
        return BonePack(pack.plan, good, pack.skipped + (pack.art.keys - good.keys))
    }

    /** Puts the scenes of a pack in place of the present ones and tells what has come. */
    private fun show(pack: BonePack) {
        val old = plan
        pack.plan?.let(::save)
        if (!alive()) return
        render()
        val got = listOfNotNull(pack.plan?.let { t("сцен: ${it.scenes.size}", "scenes: ${it.scenes.size}") }, pack.art.size.takeIf { it > 0 }?.let { t("картинок: $it", "pictures: $it") })
        val msg = t("Готово — ", "Done — ") + got.joinToString(", ").ifEmpty { "0" } + if (pack.skipped.isEmpty()) "" else t(". Пропущено: ", ". Skipped: ") + pack.skipped.take(4).joinToString(", ")
        // the scenes can be brought back, the pictures of the old hero are gone
        if (old == null || pack.plan == null || pack.art.isNotEmpty()) snack(msg)
        else snack(msg, t("Отменить", "Undo")) {
            save(old)
            render()
        }
    }

    /** Reads a pack; [open] runs in the background. */
    private fun takePack(open: () -> ByteArray) {
        val app = applicationContext
        Lumen.async({ keepArt(app, StudioBonesPack.read(open())) }, { if (alive()) err(it) }) { show(it) }
    }

    /** A new plan instead of the present one, with "Undo". */
    private fun replace(p: BonePlan) {
        val old = plan
        save(p)
        if (!alive()) return
        render()
        if (old != null) snack(t("План заменён", "The plan was replaced"), t("Отменить", "Undo")) {
            save(old)
            render()
        }
    }

    private fun moodName(m: String) = when (m) {
        "happy" -> t("😊 радость", "😊 happy")
        "think" -> t("🤔 думает", "🤔 thinking")
        "surprise" -> t("😮 удивление", "😮 surprise")
        "sad" -> t("😔 грусть", "😔 sad")
        "explain" -> t("👉 объясняет", "👉 explaining")
        else -> t("🙂 спокойно", "🙂 calm")
    }

    private fun actName(a: String) = when (a) {
        "walk" -> t("🚶 идёт", "🚶 walks")
        "jump" -> t("⤴ прыжок", "⤴ jump")
        "wave" -> t("👋 машет", "👋 waves")
        "reach" -> t("🤲 тянется", "🤲 reaches")
        "look" -> t("👀 смотрит вверх", "👀 looks up")
        else -> t("💃 танец", "💃 dance")
    }

    private fun camName(a: String) = when (a) {
        "wide" -> t("общий план", "wide shot")
        "close" -> t("крупный план", "close-up")
        else -> t("средний план", "medium shot")
    }

    private fun setName(a: String) = when (a) {
        "night" -> t("🌙 ночь", "🌙 night")
        "dawn" -> t("🌅 рассвет", "🌅 dawn")
        else -> t("как раньше", "as before")
    }

    private fun starName(a: String) = when (a) {
        "fall" -> t("⭐ падает", "⭐ falls")
        "light" -> t("💡 зажигает лампочку", "💡 lights the bulb")
        else -> t("нет", "no")
    }

    private fun describe(s: BoneScene): String = (listOf(moodName(s.mood)) + s.acts.map { actName(it.act) } +
        listOfNotNull(s.set.takeIf { it.isNotEmpty() }?.let(::setName), s.star.takeIf { it.isNotEmpty() }?.let(::starName), camName(s.cam), s.card?.let { "🪧 ${it.icon} ${it.text}".trim() })).joinToString(" · ")

    private fun scenesCard(c: Col, p: BonePlan, busy: Boolean) = c.card {
        add(text(ctx, t("2. Сцены", "2. Scenes"), Type.TITLE_M, bold = true), 0)
        muted((if (p.title.isNotEmpty()) "«${p.title}». " else "") + t("Нажмите на сцену, чтобы изменить.", "Tap a scene to change it."))
        p.scenes.forEachIndexed { i, s ->
            add(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                val pad = dp(12)
                setPadding(pad, pad, pad, pad)
                background = ripple(ctx, roundBg(Palette.SURFACE, 12f, ctx), Palette.ON_SURFACE)
                addView(text(ctx, "${i + 1}. " + s.say.ifEmpty { t("(без слов)", "(no words)") }, Type.BODY))
                addView(text(ctx, describe(s), 13f, color = Palette.MUTED))
                if (!busy) setOnClickListener { sceneSheet(i) }
            }, 8)
        }
        if (Prefs.tokens.isNotEmpty()) muted(t("Последний запрос к ИИ, токены (вход/выход): ", "Last AI request, tokens (in/out): ") + Prefs.tokens)
    }

    private fun sceneSheet(i: Int) {
        val p = plan ?: return
        var s = p.scenes.getOrNull(i) ?: return
        var say: EditText? = null
        var icon: EditText? = null
        var label: EditText? = null
        fun read() {
            val card = BoneCard(icon?.text.toString().trim().take(8), label?.text.toString().trim().take(StudioBones.MAX_CARD))
            s = s.copy(say = say?.text.toString().trim().take(StudioBones.MAX_SAY), card = card.takeIf { it.icon.isNotEmpty() || it.text.isNotEmpty() })
        }
        bottomSheet(t("Сцена ${i + 1}", "Scene ${i + 1}")) { dismiss ->
            say = edit(t("Реплика", "Line"), s.say, multiline = true)
            spinner(t("Настроение", "Mood"), StudioBones.MOODS.map { it to moodName(it) }, s.mood) { s = s.copy(mood = it) }
            add(text(ctx, t("Действия (до ${StudioBones.MAX_ACTS}, по порядку)", "Actions (up to ${StudioBones.MAX_ACTS}, in order)"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
            for (a in StudioBones.ACTS) check(actName(a), s.acts.any { it.act == a }) { on ->
                // a walk goes on along the road, and back from its end
                val here = p.scenes.take(i).flatMap { it.acts }.lastOrNull { it.act == "walk" }?.to ?: StudioBones.START
                s = s.copy(acts = if (on) (s.acts + BoneAct(a, if (a == "walk") (if (here > 70) here - 30 else here + 30) else 0)).takeLast(StudioBones.MAX_ACTS) else s.acts.filter { it.act != a })
            }
            spinner(t("Время суток", "Time of day"), (listOf("") + StudioBones.SETS).map { it to setName(it) }, s.set) { s = s.copy(set = it) }
            spinner(t("Звезда", "Star"), (listOf("") + StudioBones.STARS).map { it to starName(it) }, s.star) { s = s.copy(star = it) }
            spinner(t("Камера", "Camera"), StudioBones.CAMS.map { it to camName(it) }, s.cam) { s = s.copy(cam = it) }
            icon = edit(t("Карточка: эмодзи", "Card: emoji"), s.card?.icon.orEmpty())
            label = edit(t("Карточка: текст", "Card: text"), s.card?.text.orEmpty())
            button(t("Готово", "Done"), primary = true) {
                read()
                if (s.say.isEmpty() && s.acts.isEmpty() && s.card == null) return@button toast(t("Нужна реплика или действие", "A line or an action is needed"))
                dismiss()
                save(p.copy(scenes = p.scenes.toMutableList().also { it[i] = s }))
                render()
            }
            button(t("✨ Переписать сцену с ИИ", "✨ Rewrite the scene with AI"), style = BtnStyle.TONAL) {
                read()
                dismiss()
                prompt(t("Что изменить?", "What to change?"), t("Например: смешнее и с прыжком", "For example: funnier, with a jump"), multiline = true) { rewrite(p, i, it) }
            }
            if (p.scenes.size > 1) button(t("Удалить сцену", "Delete the scene"), style = BtnStyle.TEXT) {
                dismiss()
                replace(p.copy(scenes = p.scenes.filterIndexed { k, _ -> k != i }))
            }
        }
    }

    private fun videoCard(c: Col, p: BonePlan, busy: BgTasks.Task?) = c.card {
        add(text(ctx, t("3. Ролик", "3. Video"), Type.TITLE_M, bold = true), 0)
        if (showPreview) {
            val v = BonesPreview(ctx, Prefs.portrait)
            add(v, 8)
            preview = v
            val subs = Prefs.subs
            val portrait = Prefs.portrait
            v.start { film(applicationContext, p, portrait, subs, 8000, emptyList()).first }
            muted(t("Предпросмотр без звука, длина сцен примерная: точную задаст озвучка.", "A silent preview, scene lengths are approximate: the voice sets the exact ones."))
            button(t("Скрыть предпросмотр", "Hide the preview"), style = BtnStyle.TEXT) {
                showPreview = false
                render()
            }
        } else button(t("▶ Предпросмотр", "▶ Preview"), style = BtnStyle.TONAL) {
            showPreview = true
            render()
        }
        check(t("🎙 Озвучка (бесплатный голос Edge, нужен интернет)", "🎙 Voice-over (free Edge voice, needs internet)"), Prefs.voice) { Prefs.voice = it }
        check(t("💬 Субтитры", "💬 Subtitles"), Prefs.subs) {
            Prefs.subs = it
            if (showPreview) render()
        }
        if (busy != null && busy.key == TASK + "build") return@card working(this, busy)
        if (StudioJob.running) {
            renderBar = working(StudioJob.message)
            button(t("Отмена", "Cancel"), style = BtnStyle.TEXT) { StudioService.cancel(this@StudioBonesActivity) }
            return@card
        }
        if (busy == null) button(t("🎬 Собрать видео", "🎬 Build the video"), primary = true) { build(p) }
        val f = File(Prefs.video).takeIf { Prefs.video.isNotEmpty() && it.exists() } ?: return@card
        add(text(ctx, "✅ " + t("Сохранено в галерею: ", "Saved to the gallery: ") + Prefs.savedAs.ifBlank { f.name }, 14f, bold = true), 12)
        row(
            btn(ctx, t("▶ Открыть", "▶ Open")) { openFile(f) },
            btn(ctx, t("↗ Поделиться", "↗ Share"), style = BtnStyle.TONAL) { ReportKit.share(this@StudioBonesActivity, f, false, f.name, "video/mp4") },
            btn(ctx, t("✏️ В Редактор", "✏️ To the Editor"), style = BtnStyle.TEXT) { startActivity(StudioEditorActivity.intentFor(this@StudioBonesActivity, f)) }
        )
        muted(t("Движок анимации — OpenBone (лицензия MIT).", "Animation engine: OpenBone (MIT licence)."))
    }

    private fun openFile(f: File) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(StudioJob.uriOf(this, f), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            ReportKit.share(this, f, false, f.name, "video/mp4")
        }
    }

    // ---------- work ----------

    private fun alive() = !isFinishing && !isDestroyed

    private fun <T> task(name: String, title: String, work: (BgTasks.Task) -> T, retry: () -> Unit, done: (T) -> Unit) {
        if (BgTasks.find(TASK) != null) return
        BgTasks.run(this, TASK + name, title, BgTasks.reopen(this), work, { e -> if (alive()) err(e, retry) }, onDone = done)
        render()
    }

    private fun <T : Any> ask(key: String, prompt: String, limit: Int, arrayKey: String?, parse: (String) -> T?): LlmJson.Out<T> {
        val prov = AiTasks.requireProvider()
        return LlmJson.call(prov, prov.smartModel, "You direct short animations. Answer with JSON only.", prompt, key, "studio", limit, parse,
            arrayKey = arrayKey, fullRetries = 1)
    }

    private fun makePlan() {
        val prompt = request() ?: return
        val app = applicationContext
        val art = Prefs.newHero || Prefs.newPlace
        task("plan", if (art) t("ИИ пишет сцены и рисует…", "AI writes the scenes and draws…") else t("ИИ пишет план сцен…", "AI writes the plan…"), {
            val out = ask("studio_bones", prompt, if (art) 24_000 else 3000, "scenes".takeIf { !art }) { s -> StudioBonesPack.read(s.toByteArray()).takeIf { it.plan != null && (!art || it.art.isNotEmpty()) } }
            "${out.inTokens}/${out.outTokens}" to keepArt(app, out.value)
        }, { makePlan() }) { (tokens, pack) ->
            Prefs.tokens = tokens
            show(pack)
        }
    }

    private fun rewrite(p: BonePlan, i: Int, wish: String) {
        val vars = mapOf("n" to (i + 1).toString(), "ask" to wish, "lang" to Studio.langName(lang()), "plan" to StudioBones.toJson(p).toString())
        task("plan", t("ИИ переписывает сцену…", "AI rewrites the scene…"), { ask("studio_bones_scene", Prompts.fill("studio_bones_scene", vars), 1200, "scenes") { StudioBones.rewritten(it) } }, { rewrite(p, i, wish) }) { out ->
            Prefs.tokens = "${out.inTokens}/${out.outTokens}"
            replace(p.copy(scenes = p.scenes.toMutableList().also { it[i] = out.value }))
        }
    }

    /** Every scene read by the Edge voice; scenes voiced before are taken from the disk. */
    private fun voice(p: BonePlan, lang: String, task: BgTasks.Task): Pair<Int, List<Pair<ShortArray, List<SWord>>?>> {
        val rate = 24_000
        val voices = EdgeTts.voices()
        val name = StudioPrefs.voice.takeIf { v -> voices.any { it.shortName == v } && v.startsWith(lang, true) }
            ?: EdgeTts.pickVoice(voices, lang, TtsPrefs.voiceFor(lang))?.shortName ?: TtsPrefs.voice
        val o = TtsOptions(name, StudioPrefs.rate)
        val dir = File(cacheDir, "bones_tts").apply { mkdirs() }
        val ready = java.util.concurrent.atomic.AtomicInteger(0)
        val n = p.scenes.size
        val keys = p.scenes.map { StudioTtsCache.key(it.say, o) }
        val out = Par.mapAll(p.scenes, EdgeTts.WORKERS) { i, s ->
            if (task.cancelled) throw CancellationException()
            // an empty list = a silent scene (Par.mapAll takes no nulls)
            val r: List<Pair<ShortArray, List<SWord>>> = if (Studio.tokens(s.say).isEmpty()) emptyList() else {
                val pieces = StudioTtsCache.load(dir, keys[i]) ?: (EdgeTts.synthesizeWords(s.say, o) { task.cancelled } ?: throw CancellationException())
                    .also { StudioTtsCache.store(dir, keys[i], it) }
                val pcm = mutableListOf<ShortArray>()
                val words = mutableListOf<SWord>()
                var len = 0
                pieces.forEachIndexed { k, (mp3, ws) ->
                    val f = File(dir, "dec_${i}_$k.mp3").apply { writeBytes(mp3) }
                    val d = StudioAudio.decode(f).also { f.delete() }
                    val shift = Studio.durationMs(len, rate)
                    words += Studio.dress(ws, Studio.tokens(s.say)).map { it.copy(startMs = it.startMs + shift, endMs = it.endMs + shift) }
                    pcm += Studio.resample(d.data, d.rate, rate)
                    len += pcm.last().size
                }
                listOf(Studio.concat(pcm) to words.toList())
            }
            BgTasks.progress(task.key, t("Озвучка сцен ${ready.incrementAndGet()}/$n", "Voicing scenes ${ready.get()}/$n"))
            r
        }
        dir.listFiles()?.forEach { f -> if (keys.none { f.name.startsWith(it) }) f.delete() }
        return rate to out.map { it.firstOrNull() }
    }

    private fun build(p: BonePlan) {
        if (StudioJob.running) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            runCatching { requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1) }
        }
        val app = applicationContext
        val portrait = Prefs.portrait
        val subs = Prefs.subs
        val speak = Prefs.voice
        val lang = lang()
        showPreview = false
        task("build", t("Озвучка и анимация…", "Voice and animation…"), { task ->
            val (rate, voiced) = if (speak) voice(p, lang, task) else 24_000 to emptyList()
            BgTasks.progress(task.key, t("Скелет и движения…", "Skeleton and motion…"))
            film(app, p, portrait, subs, rate, voiced)
        }, { build(p) }) { (plan, sound) ->
            // another section may have started its video meanwhile
            if (StudioJob.running) return@task toast(t("Сейчас собирается другой ролик — попробуйте ещё раз, когда он закончится", "Another video is being built — try again when it is done"))
            val (w, h) = (if (portrait) StudioAspect.PORTRAIT else StudioAspect.LANDSCAPE).size(StudioPrefs.quality)
            val name = FILE_PREFIX + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
            Prefs.pending = true
            StudioService.start(app, StudioJob.Request(plan, sound, ReportKit.shareFile(app, name), name, w, h, null, null, 0f, false, sfx = false))
        }
    }

    private fun onJob() {
        if (StudioJob.running) {
            renderBar?.let { (tv, bar) ->
                tv.text = StudioJob.message
                bar.showProgress(StudioJob.message)
            }
            return
        }
        if (!Prefs.pending) return
        adoptResult()
        render()
        StudioJob.error?.let { e ->
            StudioJob.error = null
            err(IllegalStateException(e))
        }
    }

    /** Takes over the video of this section when its build has ended. */
    private fun adoptResult() {
        if (!Prefs.pending) return
        Prefs.pending = false
        val r = StudioJob.result?.takeIf { it.exists() && it.name.startsWith(FILE_PREFIX) } ?: return
        Prefs.video = r.absolutePath
        Prefs.savedAs = StudioJob.savedAs
    }
}

/** Plays a bone animation without sound: frames are drawn on a thread of its own, as many as the phone manages. */
class BonesPreview(ctx: Context, portrait: Boolean) : ImageView(ctx) {
    private val fw = if (portrait) 360 else 640
    private val fh = if (portrait) 640 else 360
    @Volatile private var run = 0

    init {
        scaleType = ScaleType.FIT_CENTER
        adjustViewBounds = true
        maxHeight = ctx.dp(420)
        minimumHeight = ctx.dp(200)
        contentDescription = t("Предпросмотр анимации", "Animation preview")
    }

    /** [make] prepares the animation (on the thread). */
    fun start(make: () -> StudioPlan) {
        val my = ++run
        Thread {
            try {
                val plan = make()
                val painter = StudioPainter(fw, fh, plan)
                // one picture is on the screen while the other is drawn
                val pair = Array(2) { Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888) }
                var n = 0
                var t0 = System.nanoTime()
                while (run == my) {
                    var at = (System.nanoTime() - t0) / 1_000_000
                    if (at >= plan.totalMs) {
                        t0 = System.nanoTime()
                        at = 0
                    }
                    val b = pair[n++ % 2]
                    painter.draw(Canvas(b), at)
                    val shown = java.util.concurrent.CountDownLatch(1)
                    post {
                        if (run == my) setImageBitmap(b)
                        shown.countDown()
                    }
                    shown.await(1, java.util.concurrent.TimeUnit.SECONDS)
                    val left = 33 - ((System.nanoTime() - t0) / 1_000_000 - at)
                    if (left > 0) Thread.sleep(left)
                }
                painter.close()
            } catch (e: Exception) {
                L.e("studio", "bones preview: ${e.message}", e)
            }
        }.apply { name = "bones-preview"; isDaemon = true; start() }
    }

    fun stop() {
        run++
    }
}
