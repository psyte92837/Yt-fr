/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout

/**
 * Search across the app: projects, collected videos of every project, help topics, settings and screens.
 * The index is built in the background once per opening; matching is [SearchIndex] (pure, tested).
 */
class SearchActivity : LumenBase() {
    private var items: List<SearchIndex.Item> = emptyList()
    private var query = ""
    private lateinit var results: LinearLayout
    private lateinit var input: EditText
    private var loading = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        query = savedInstanceState?.getString("q") ?: intent.getStringExtra("q").orEmpty()
        val c = Col(this)
        input = c.edit(t("Проекты, видео, настройки, справка…", "Projects, videos, settings, help…"), query)
        input.onEnter { show(it) }
        input.addTextChangedListener(SimpleWatcher { s ->
            query = s
            input.removeCallbacks(refresh)
            input.postDelayed(refresh, 200)
        })
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.add(results, 8)
        page(t("Поиск", "Search"), c.root)
        input.requestFocus()
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        show(query)
        Lumen.async({ build(applicationContext) }, ::err) {
            items = it
            loading = false
            show(query)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("q", query)
    }

    private val refresh = Runnable { show(query) }

    private fun kindName(k: String) = when (k) {
        "project" -> t("Проект", "Project")
        "video" -> t("Видео", "Video")
        "help" -> t("Справка", "Help")
        "settings" -> t("Настройки", "Settings")
        else -> t("Раздел", "Screen")
    }

    private fun show(q: String) {
        results.removeAllViews()
        val c = Col(this, 0)
        if (q.isBlank()) {
            c.muted(t("Ищет по названиям проектов, видео всех проектов (название, канал, теги), справке, настройкам и разделам.",
                "Searches project names, videos of all projects (title, channel, tags), help, settings and screens."))
            destinations(this).take(8).let { d ->
                c.h2(t("Разделы", "Screens"))
                d.forEach { row(c, it) }
            }
        } else {
            val hits = SearchIndex.rank(q, items + destinations(this))
            if (hits.isEmpty()) {
                if (loading) c.muted(t("Собираю индекс…", "Building the index…"))
                else c.empty(t("Ничего не найдено", "Nothing found"), t("Попробуйте другое слово или начало слова.", "Try another word or the start of a word."))
            } else {
                c.muted(t("Найдено: ", "Found: ") + hits.size + if (loading) t(" · индекс ещё собирается", " · still indexing") else "")
                hits.groupBy { it.item.kind }.forEach { (kind, list) ->
                    c.h2(kindName(kind) + " · " + list.size)
                    list.take(20).forEach { row(c, it.item) }
                }
            }
        }
        results.addView(c.root)
    }

    private fun row(c: Col, it: SearchIndex.Item) {
        if (Fresh.on) {
            val video = it.kind == "video"
            c.item(if (video) null else when (it.kind) { "help" -> "help"; "settings" -> "settings"; else -> "chevron_right" }.takeIf { _ -> it.kind != "project" }, it.title, it.sub,
                if (video || it.kind == "project") Trail.Chevron else Trail.None,
                lead = if (video) videoThumb(this, it.key.substringAfter('|')) else if (it.kind == "project") letterBadge(this, it.title) else null) { open(it) }
            return
        }
        c.card {
            add(text(ctx, it.title, Type.TITLE_M, bold = true).apply { maxLines = 2 }, 0)
            if (it.sub.isNotBlank()) muted(it.sub)
        }.setOnClickListener { _ -> open(it) }
    }

    private fun open(it: SearchIndex.Item) {
        when (it.kind) {
            "project" -> Store.project(it.key)?.let { p -> openProjectScreen(p) }
            "video" -> {
                val (pid, vid) = it.key.split('|', limit = 2).let { p -> p[0] to p.getOrElse(1) { "" } }
                startActivity(Intent(this, VideoActivity::class.java).putExtra("pid", pid).putExtra("vid", vid))
            }
            "help" -> HelpActivity.open(this, it.key)
            else -> destinationOpen(this, it.key)
        }
    }

    companion object {
        fun open(ctx: Context, q: String = "") = ctx.startActivity(Intent(ctx, SearchActivity::class.java).putExtra("q", q))

        /** Projects, videos and help topics (background thread). */
        fun build(ctx: Context): List<SearchIndex.Item> {
            val out = ArrayList<SearchIndex.Item>()
            val projects = runCatching { Store.projects() }.getOrDefault(emptyList())
            projects.forEach { p ->
                out.add(SearchIndex.Item("project", p.name.ifBlank { p.phrase }, "«${p.phrase}»" + if (p.domain.isNotBlank()) " · ${p.domain}" else "",
                    p.id, p.domain))
            }
            projects.forEach { p ->
                val name = p.name.ifBlank { p.phrase }
                runCatching { Store.videos(p.id).values }.getOrDefault(emptyList()).forEach { v ->
                    out.add(SearchIndex.Item("video", v.title.ifBlank { v.url }, v.channel + " · " + name, p.id + "|" + v.id,
                        (v.tags + v.labels).joinToString(" ")))
                }
            }
            runCatching { Help.topics() }.getOrDefault(emptyList()).forEach { h ->
                out.add(SearchIndex.Item("help", h.title, h.what.take(140), h.id, h.steps.joinToString(" ")))
            }
            return out
        }

        /** Screens and settings sections reachable from search (key → [destinationOpen]). */
        fun destinations(ctx: Context): List<SearchIndex.Item> = listOf(
            SearchIndex.Item("screen", t("🎬 Lumen Studio", "🎬 Lumen Studio"), t("ролики Shorts, видео, озвучка, нарезка", "Shorts, videos, voice-over, cuts"), "studio", "studio shorts видео ролик"),
            SearchIndex.Item("screen", t("🎧 Аудиоредактор", "🎧 Audio editor"), t("обрезка, склейка, шумоподавление, эффекты, запись", "trim, join, noise removal, effects, recording"), "audio",
                "аудио звук редактор обрезать склеить mp3 wav m4a шум запись микрофон эффекты громкость audio sound editor trim join cut noise record mix"),
            SearchIndex.Item("screen", t("📋 Задачи Студии", "📋 Studio tasks"), t("доска, планы, сроки, чек-листы", "board, plans, dates, checklists"), "board", "задачи доска канбан спринт план jira trello todo tasks board kanban sprint"),
            SearchIndex.Item("screen", t("✏️ Редактор видео", "✏️ Video editor"), t("монтаж, схемы, надписи, эмодзи", "editing, schemes, captions, emoji"), "editor", "монтаж edit editor capcut"),
            SearchIndex.Item("screen", t("🔀 Микс", "🔀 Mix"), t("нарезка чужих роликов под озвучку", "cuts of videos under a voice-over"), "mix", "mix микс нарезка"),
            SearchIndex.Item("screen", t("▶ Плеер YouTube", "▶ YouTube player"), t("поиск с фильтрами, ИИ-отбор, фон, прошлые поиски", "search with filters, AI picks, background, past searches"), "player", "плеер player смотреть слушать фон поиск youtube видео музыка background"),
            SearchIndex.Item("screen", t("🔎 Поиск → расшифровки в файл", "🔎 Search → transcripts to a file"), t("слово и фильтры → расшифровки всех найденных видео", "a word and filters → transcripts of all found videos"), "stx", "поиск слово фильтры расшифровка стенограмма субтитры файл search filters transcript subtitles file"),
            SearchIndex.Item("screen", t("🎵 Чарт Shorts", "🎵 Shorts chart"), t("топ треков по странам → шортсы с треком", "top songs by country → Shorts with a song"), "charts", "чарт топ треки музыка песни звук шортс страна неделя день тренды chart top songs music sound shorts country weekly daily trends"),
            SearchIndex.Item("screen", t("📝 Расшифровки по списку ссылок", "📝 Transcripts by a list of links"), t("файл или буфер со ссылками → один файл расшифровок", "a file or clipboard with links → one transcripts file"), "vlist", "расшифровка стенограмма субтитры список ссылок файл буфер transcript subtitles links list file clipboard"),
            SearchIndex.Item("screen", t("🎬 Ролики на основе видео", "🎬 Clips from a video"), t("озвучка и субтитры по смыслу, 100 промптов, концовка", "voice and subtitles by meaning, 100 prompts, outro"), "remake", "ролик создать озвучить субтитры перевод реклама сторис концовка блюр remake gemini"),
            SearchIndex.Item("screen", t("🗞 Пересказ новости", "🗞 Retelling of a news"), t("ссылка на статью → короткий ролик с её картинками", "a link to an article → a short video with its pictures"), "retell", "новость пересказ статья ссылка шортс картинки озвучить плашка заголовок шаблоны факты суть интонация news retell article shorts templates"),
            SearchIndex.Item("screen", t("🗞 Пересказ новости в анимации", "🗞 Retell a news in an animation"), t("ссылка на статью → мультфильм с героями и озвучкой", "a link to an article → a cartoon with characters and a voice"), "retell_html", "новость пересказ статья ссылка анимация мультфильм html5 персонажи news retell article animation"),
            SearchIndex.Item("screen", t("🗞 Пересказ новости через клипы", "🗞 Retell a news through the Clips"), t("ссылка на статью → видеоряд по смыслу и озвучка", "a link to an article → footage by the meaning and a voice"), "retell_cuts", "новость пересказ статья ссылка клипы нарезка видеоряд кадры news retell article clips footage"),
            SearchIndex.Item("screen", t("🗣 Переводы", "🗣 Translations"), t("видео с голосом Яндекса, проекты, поиск по темам", "videos with the voice of Yandex, projects, a search in topics"), "dub", "таймкоды темы субтитры подкасты timecodes topics subtitles podcasts перевод перевести дубляж озвучка яндекс закадровый скачать живые голоса translate dub voice over yandex download"),
            SearchIndex.Item("screen", t("✂ Откусить видео или аудио", "✂ Bite a video or audio"), t("кусок видео или звук с YouTube на телефон", "a piece of a YouTube video or its sound to the phone"), "bite", "откусить вырезать скачать кусок аудио звук mp3 m4a bite cut download"),
            SearchIndex.Item("screen", t("🔊 Озвучка текста", "🔊 Read aloud"), t("голоса, MP3", "voices, MP3"), "tts", "tts голос озвучка mp3 voice"),
            SearchIndex.Item("screen", t("🌐 Браузер", "🌐 Browser"), "", "browser", "browser браузер web"),
            SearchIndex.Item("screen", t("🤖 Мои ТГ боты", "🤖 My Telegram bots"), "Telegram", "bots", "telegram боты bot"),
            SearchIndex.Item("screen", t("⚙ Задачи", "⚙ Tasks"), t("идущие задачи, остановка, история", "running tasks, stop, history"), "tasks", "задачи tasks менеджер"),
            SearchIndex.Item("screen", t("🧾 Журнал ответов AI", "🧾 AI answer journal"), "", "journal", "журнал ai ответы journal"),
            SearchIndex.Item("screen", t("💡 Идеи для бизнеса", "💡 Business ideas"), "", "ideas", "идеи ideas бизнес"),
            SearchIndex.Item("screen", t("🗑 Корзина проектов", "🗑 Project trash"), t("восстановить удалённый проект", "restore a deleted project"), "home", "корзина trash удалённые восстановить"),
            SearchIndex.Item("settings", t("Настройки: общие", "Settings: general"), t("язык, тема, оформление, мониторинг, сбор, уведомления", "language, theme, look, monitoring, collection, notifications"), "set_general", "язык тема цвет шрифт размер текста theme language"),
            SearchIndex.Item("settings", t("Настройки: AI и промпты", "Settings: AI and prompts"), t("провайдер, ключ, модель, промпты", "provider, key, model, prompts"), "set_ai", "ai ключ key gemini claude openai промпт prompt модель"),
            SearchIndex.Item("settings", t("Настройки: данные", "Settings: data"), t("резервная копия, журнал, статистика", "backup, logs, statistics"), "set_data", "бэкап backup лог журнал статистика"),
            SearchIndex.Item("settings", t("Настройки: о приложении", "Settings: about"), t("версия, проверка YouTube, быстрый анализ", "version, YouTube check, instant analysis"), "set_about", "версия обновление update youtube быстрый анализ"),
            SearchIndex.Item("settings", t("Настройки: Lumen Studio", "Settings: Lumen Studio"), t("эффекты, B-roll, качество экспорта, другой ИИ", "effects, B-roll, export quality, another AI"), "set_studio", "студия studio broll эффекты экспорт качество relay подсказки"),
            SearchIndex.Item("settings", t("Бесплатные ИИ", "Free AI"), t("ключи бесплатных моделей", "free model keys"), "freeai", "бесплатные free ai ключи")
        )

        fun destinationOpen(ctx: Context, key: String) {
            fun settings(extra: String?) = ctx.startActivity(Intent(ctx, SettingsActivity::class.java).also { i -> extra?.let { i.putExtra(it, true) } })
            when (key) {
                "studio" -> StudioActivity.open(ctx)
                "editor" -> StudioEditorActivity.open(ctx)
                "board" -> BoardActivity.open(ctx)
                "audio" -> AudioEditorActivity.open(ctx)
                "mix" -> StudioMixActivity.open(ctx)
                "remake" -> RemakeActivity.open(ctx)
                "retell" -> ctx.startActivity(RemakeActivity.retellIntent(ctx))
                "retell_html" -> ctx.startActivity(HtmlActivity.retellIntent(ctx, "", true))
                "retell_cuts" -> ctx.startActivity(StudioActivity.retellIntent(ctx, "", true))
                "bite" -> BiteActivity.open(ctx)
                "dub" -> TransActivity.open(ctx)
                "vlist" -> VideoListActivity.open(ctx)
                "stx" -> SearchTranscriptsActivity.open(ctx)
                "charts" -> ShortsChartActivity.open(ctx)
                "player" -> PlayerActivity.open(ctx)
                "tts" -> TtsActivity.open(ctx)
                "browser" -> BrowserActivity.open(ctx)
                "bots" -> BotsActivity.open(ctx)
                "tasks" -> TasksActivity.open(ctx)
                "journal" -> AiJournalActivity.open(ctx)
                "ideas" -> IdeasActivity.open(ctx)
                "home" -> Nav.home(ctx)
                "set_general" -> settings("general")
                "set_ai" -> settings("ai")
                "set_data" -> settings("logs")
                "set_about" -> settings("quick")
                "set_studio" -> settings("studio")
                "freeai" -> ctx.startActivity(Intent(ctx, FreeAiActivity::class.java))
            }
        }
    }
}

/** Launcher shortcuts (long press on the Lumen icon): built in code, Back from each leads to the home screen. */
object Shortcuts {
    fun publish(ctx: Context) {
        if (android.os.Build.VERSION.SDK_INT < 25) return
        runCatching {
            val sm = ctx.getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
            val home = Intent(ctx, LumenActivity::class.java).setAction(Intent.ACTION_MAIN)
            fun item(id: String, label: String, ic: Ic, target: Intent) = android.content.pm.ShortcutInfo.Builder(ctx, id)
                .setShortLabel(label).setLongLabel(label).setIcon(icon(ctx, ic))
                .setIntents(arrayOf(home, target.setAction(Intent.ACTION_VIEW))).build()
            val list = listOf(
                item("new_project", t("Новый проект", "New project"), Ic.ADD, Intent(ctx, NewProjectActivity::class.java)),
                item("search", t("Поиск", "Search"), Ic.SEARCH, Intent(ctx, SearchActivity::class.java)),
                item("player", t("Плеер", "Player"), Ic.PLAY, Intent(ctx, PlayerActivity::class.java)),
                item("studio", "Studio", Ic.MOVIE, Intent(ctx, StudioActivity::class.java)),
                item("tts", t("Озвучка", "Read aloud"), Ic.SPEAKER, Intent(ctx, TtsActivity::class.java)),
                item("remake", t("Ролики", "Clips"), Ic.CLIP, Intent(ctx, RemakeActivity::class.java))
            ).take((sm.maxShortcutCountPerActivity - 1).coerceAtLeast(1)) +
                // opens in its own process: works even when Lumen freezes on start
                android.content.pm.ShortcutInfo.Builder(ctx, "crash_log").setShortLabel(t("Лог сбоя", "Crash log"))
                    .setLongLabel(t("Отправить лог сбоя", "Send crash log")).setIcon(icon(ctx, Ic.BUG))
                    .setIntent(Intent(ctx, CrashLogActivity::class.java).setAction(Intent.ACTION_VIEW)).build()
            sm.dynamicShortcuts = list
        }.onFailure { L.w("shortcuts", it.message.orEmpty()) }
    }

    /** Our line icon on an accent circle (adaptive-icon safe zone). */
    private fun icon(ctx: Context, ic: Ic): android.graphics.drawable.Icon {
        val size = ctx.dp(108)
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        cv.drawColor(Palette.ACCENT_SOFT)
        val d = IconDrawable(ic, Palette.ON_SOFT)
        val inset = size * 30 / 108
        d.setBounds(inset, inset, size - inset, size - inset)
        d.draw(cv)
        return android.graphics.drawable.Icon.createWithAdaptiveBitmap(bmp)
    }
}
