/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout

/** Shared editor for search filters (used on project creation and in project settings). */
fun Col.filtersEditor(f: SearchFilters, regions: Boolean = true) {
    spinner(
        t("Сортировка", "Sort"),
        listOf(
            "relevance" to t("По релевантности", "Relevance"), "date" to t("Сначала новые", "Newest first"),
            "views" to t("По просмотрам", "Most viewed"), "rating" to t("По рейтингу (лайки/просмотры)", "Rating (likes/views)")
        ),
        f.sort
    ) { f.sort = it }
    val from = edt(ctx, t("С (ГГГГ-ММ-ДД)", "From (YYYY-MM-DD)"), f.from)
    val to = edt(ctx, t("По (ГГГГ-ММ-ДД)", "To (YYYY-MM-DD)"), f.to)
    val custom = rowOf(ctx, from, to)
    spinner(
        t("Период", "Period"),
        listOf(
            "any" to t("За всё время", "Any time"), "hour" to t("Последний час", "Last hour"),
            "today" to t("Сегодня (24 ч)", "Today (24h)"), "week" to t("Неделя", "Week"),
            "month" to t("Месяц", "Month"), "year" to t("Год", "Year"), "custom" to t("Свой диапазон", "Custom range")
        ),
        f.period
    ) {
        f.period = it
        custom.visibility = if (it == "custom") android.view.View.VISIBLE else android.view.View.GONE
    }
    add(custom, 4)
    custom.visibility = if (f.period == "custom") android.view.View.VISIBLE else android.view.View.GONE
    from.addTextChangedListener(SimpleWatcher { f.from = it.trim() })
    to.addTextChangedListener(SimpleWatcher { f.to = it.trim() })
    spinner(
        t("Длительность", "Duration"),
        listOf(
            "any" to t("Любая", "Any"), "short" to t("Короткие (< 4 мин)", "Short (< 4 min)"),
            "medium" to t("Средние (4–20 мин)", "Medium (4–20 min)"), "long" to t("Длинные (> 20 мин)", "Long (> 20 min)")
        ),
        f.duration
    ) { f.duration = it }
    check(t("Исключить Shorts", "Exclude Shorts"), f.excludeShorts) { f.excludeShorts = it }
    if (regions) {
        spinner(t("Страна поиска (необязательно)", "Search country (optional)"), Regions.countries, f.country) { f.country = it }
        spinner(t("Язык оригинала видео (необязательно)", "Original language of videos (optional)"), Regions.languages, f.origLang) { f.origLang = it }
        muted(t("Страна меняет выдачу YouTube как для зрителя из неё. Язык определяется по названию и описанию; если язык не ясен, видео остаётся.",
            "The country changes YouTube results as for a viewer there. The language is guessed from the title and description; unclear videos are kept."))
    }
    spinner(
        t("Лимит результатов", "Result limit"),
        listOf(20, 50, 100, 200, 500).map { it to it.toString() },
        listOf(20, 50, 100, 200, 500).minByOrNull { kotlin.math.abs(it - f.limit) } ?: 50
    ) { f.limit = it }
}

/** One-line summary of non-default search filters, e.g. "Сначала новые · Неделя · без Shorts · до 100". */
fun filtersSummary(f: SearchFilters): String {
    val parts = mutableListOf<String>()
    when (f.sort) {
        "date" -> parts.add(t("Сначала новые", "Newest first"))
        "views" -> parts.add(t("По просмотрам", "Most viewed"))
        "rating" -> parts.add(t("По рейтингу", "By rating"))
    }
    when (f.period) {
        "hour" -> parts.add(t("Последний час", "Last hour"))
        "today" -> parts.add(t("Сегодня", "Today"))
        "week" -> parts.add(t("Неделя", "Week"))
        "month" -> parts.add(t("Месяц", "Month"))
        "year" -> parts.add(t("Год", "Year"))
        "custom" -> parts.add(listOf(f.from, f.to).joinToString("…") { it.ifBlank { "?" } })
    }
    when (f.duration) {
        "short" -> parts.add(t("короткие", "short"))
        "medium" -> parts.add(t("средние", "medium"))
        "long" -> parts.add(t("длинные", "long"))
    }
    if (f.excludeShorts) parts.add(t("без Shorts", "no Shorts"))
    if (f.country.isNotBlank()) parts.add(Regions.countryName(f.country))
    if (f.origLang.isNotBlank()) parts.add(Regions.languageName(f.origLang))
    parts.add(t("до ", "up to ") + f.limit)
    return parts.joinToString(" · ")
}

class SimpleWatcher(val on: (String) -> Unit) : android.text.TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
    override fun afterTextChanged(s: android.text.Editable?) = on(s?.toString() ?: "")
}

/** Launcher screen: list of projects (topics). */
class LumenActivity : LumenBase() {
    private var showArchived = false
    /** Selection mode: tap toggles a project, the bar on top acts on all picked ones. */
    private var selecting = false
    private val picked = linkedSetOf<String>()
    /** Open destination of the dock: the home hub, projects, creation tools, utilities, the rest. */
    private var tab = TAB_HOME

    private fun go(to: Int, archive: Boolean = false) {
        tab = to
        showArchived = archive
        selecting = false
        picked.clear()
        render()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (selecting) {
            selecting = false
            picked.clear()
            render()
        } else if (tab != TAB_HOME) {
            go(TAB_HOME)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notify.channels(this)
        Shortcuts.publish(this)
        if (!Settings.wizardDone) {
            startActivity(Intent(this, WizardActivity::class.java))
        }
        val crash = L.lastCrashAt()
        if (crash > Lumen.prefs.getLong("crash_seen_at", 0)) {
            Lumen.prefs.edit().putLong("crash_seen_at", crash).apply()
            confirm(t("Приложение закрылось с ошибкой", "The app crashed"),
                t("Отправить отчёт разработчику? В нём нет ключей и имён.", "Send a report to the developer? It contains no keys or names."),
                t("Отправить", "Send")) {
                shareText("Lumen crash report", L.report(this, context = "crash at ${Fmt.dateTime(crash)}", errorsOnly = true, maxLines = 200))
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        runCatching { Store.purgeExpired() }.onFailure { L.w("trash", "purge: ${it.message}") }
        render()
        AutoBackup.maybe(this)
        // monitoring jobs made before "Wi-Fi only" was removed still wait for Wi-Fi: schedule them again once
        if (!Lumen.prefs.getBoolean("monitor_any_net", false)) {
            runCatching { Store.projects().filter { it.monitor.enabled }.forEach { Monitoring.apply(this, it) } }
                .onFailure { L.w("monitor", "reschedule: ${it.message}") }
            Lumen.prefs.edit().putBoolean("monitor_any_net", true).apply()
        }
        try {
            Updates.cleanupOld(this)
        } catch (e: Exception) {
            L.w("update", "cleanup: ${e.message}")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == REQ_RESTORE && resultCode == RESULT_OK && uri != null) restoreFrom(uri) { render() }
    }

    private fun render() {
        val c = Col(this)
        val all = Store.projects()
        when (tab) {
            TAB_PROJECTS -> projectsTab(c, all)
            TAB_CREATE -> createTab(c)
            TAB_TOOLS -> toolsTab(c)
            TAB_MORE -> moreTab(c, all)
            else -> homeTab(c, all)
        }
        val archived = all.count { it.archived }
        val titles = listOf("Lumen", if (showArchived) t("Архив", "Archive") else t("Проекты", "Projects"), t("Создать", "Create"),
            t("Инструменты", "Tools"), t("Ещё", "More"))
        page(
            titles[tab], c.root, back = false,
            actions = listOf<Pair<String, () -> Unit>>("🔍" to { SearchActivity.open(this) }) +
                if (tab == TAB_PROJECTS) listOf<Pair<String, () -> Unit>>("⋮" to { homeMenu(archived) }) else emptyList(),
            fab = if (tab == TAB_PROJECTS && !selecting && !showArchived) {
                t("＋  Новый проект", "＋  New project") to { startActivity(Intent(this, NewProjectActivity::class.java)) }
            } else null,
            footer = bottomNav(this, listOf(
                Ic.HOME to t("Главная", "Home"), Ic.LIST to t("Проекты", "Projects"),
                Ic.MOVIE to t("Создать", "Create"), Ic.SPARK to t("Инструменты", "Tools"),
                Ic.MORE to t("Ещё", "More")
            ), tab) { if (it != tab || showArchived) go(it) }
        )
    }

    /** Status cards shown on top of the hub: running tasks and "AI is not connected". */
    private fun statusCards(c: Col) {
        TaskHub.count(this).takeIf { it > 0 }?.let { n ->
            c.nav("⚙", t("Задач в работе: $n", "Tasks running: $n"), t("Посмотреть или остановить", "View or stop them")) { TasksActivity.open(this) }
        }
        if (Provider.active() == null) {
            c.nav("✨", t("ИИ не подключён", "AI is not connected"),
                t("Поиск, сбор и аналитика работают. Для сводок подключите ИИ — есть бесплатные.", "Search, collection and analytics work. Connect an AI for summaries — free ones exist."),
                t("Подключить", "Connect")) { startActivity(Intent(this, SettingsActivity::class.java).putExtra("ai", true)) }
        }
    }

    /** Home hub: search, the main actions, recent projects, quick entries to the sections. */
    private fun homeTab(c: Col, all: List<Project>) {
        val search = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            background = ripple(this@LumenActivity, roundBg(Palette.TONAL, 18f, this@LumenActivity), Palette.ON_TONAL)
            setPadding(dp(8), 0, dp(16), 0)
            addView(android.widget.ImageView(context).apply {
                setImageDrawable(IconDrawable(Ic.SEARCH, Palette.MUTED))
                val p = dp(10)
                setPadding(p, p, p, p)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(text(context, t("Проекты, видео, разделы, настройки", "Projects, videos, sections, settings"), 15f, color = Palette.MUTED).apply { isSingleLine = true })
            contentDescription = t("Поиск по приложению", "Search the app")
            setOnClickListener { SearchActivity.open(this@LumenActivity) }
        }
        c.add(search, 0)
        statusCards(c)
        c.tiles(listOf(
            Tile("＋", t("Новый проект", "New project"), t("Тема, фраза или ссылка на видео, канал, плейлист", "A topic, a phrase or a link to a video, channel or playlist"), accent = true) {
                startActivity(Intent(this, NewProjectActivity::class.java))
            },
            Tile("▶", t("Плеер YouTube", "YouTube player"), t("Поиск с фильтрами и ИИ-отбором", "Search with filters and AI picking")) { PlayerActivity.open(this) }
        ))
        val live = all.filter { !it.archived }
        if (live.isNotEmpty()) {
            c.h2(t("Недавние проекты", "Recent projects"))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            live.sortedByDescending { maxOf(it.lastRunAt, it.createdAt) }.take(6).forEach { p ->
                val card = Col(this, 14)
                card.root.background = ripple(this, roundBg(Palette.CARD, Shape.CARD, this, Palette.HAIR), Palette.ON_SURFACE)
                card.add(text(this, p.name.ifBlank { p.phrase }, 15f, bold = true).apply {
                    maxLines = 2
                    minLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, 0)
                card.add(text(this, t("Видео: ", "Videos: ") + p.videoCount, 12.5f, color = Palette.MUTED), 6)
                card.add(text(this, if (p.newCount > 0) t("новых: ", "new: ") + p.newCount else Fmt.dateTime(p.lastRunAt), 12f, bold = p.newCount > 0,
                    color = if (p.newCount > 0) Palette.ON_SOFT else Palette.MUTED).apply {
                    if (p.newCount > 0) {
                        background = roundBg(Palette.ACCENT_SOFT, 10f, this@LumenActivity)
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                    }
                    isSingleLine = true
                }, 6).layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) }
                card.root.contentDescription = p.name
                card.root.setOnClickListener { openProjectScreen(p) }
                row.addView(card.root, LinearLayout.LayoutParams(dp(176), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginEnd = dp(10) })
            }
            row.addView(btn(this, t("Все →", "All →"), style = BtnStyle.TEXT) { go(TAB_PROJECTS) },
                LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_VERTICAL })
            c.add(android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            }, 10)
        } else {
            c.empty(t("Пока нет проектов", "No projects yet"),
                t("Проект — это тема на YouTube: слово, фраза или ссылка на видео, канал, плейлист.",
                    "A project is a YouTube topic: a word, a phrase or a link to a video, channel or playlist."),
                t("Создать проект", "Create project")) { startActivity(Intent(this, NewProjectActivity::class.java)) }
            c.button(t("Восстановить из резервной копии…", "Restore from a backup…"), style = BtnStyle.TEXT) {
                @Suppress("DEPRECATION")
                startActivityForResult(AutoBackup.pickIntent(), REQ_RESTORE)
            }
        }
        c.h2(t("Быстрый доступ", "Quick access"))
        val ideas = Ideas.configs()
        val latest = Ideas.latest()
        val bots = Bots.list()
        c.tiles(listOf(
            Tile("🎬", t("Студия", "Studio"), t("Ролик из сценария, клипов или озвучки", "A video from a script, clips or a voice-over")) { StudioActivity.open(this) },
            Tile("✂", t("Откусить", "Bite"), t("Отрезок видео или аудио с YouTube", "A piece of a YouTube video or audio")) { BiteActivity.open(this) },
            Tile("💡", t("Идеи для бизнеса", "Business ideas"), when {
                ideas.isEmpty() -> t("Сводки идей из свежих видео и комментариев", "Idea digests from fresh videos and comments")
                latest != null -> IdeasLogic.headline(latest.second.text)
                else -> t("Бизнесов: ${ideas.size}", "Businesses: ${ideas.size}")
            }, if (ideas.size > 1) ideas.size.toString() else "") { IdeasActivity.open(this, ideas.singleOrNull()?.id.orEmpty()) },
            Tile("🤖", t("Мои ТГ-боты", "My Telegram bots"),
                if (bots.isEmpty()) t("ИИ напишет бота, телефон станет сервером", "AI writes a bot, the phone is its server")
                else t("Ботов: ${bots.size} · работают: ${bots.count { it.enabled }}", "Bots: ${bots.size} · running: ${bots.count { it.enabled }}")) { BotsActivity.open(this) }
        ))
    }

    /** Everything that makes content: the Studio tasks, the Mix, the editors, read aloud. */
    private fun createTab(c: Col) {
        c.muted(t("Видео, звук и текст — от сценария до готового файла.", "Video, sound and text — from a script to a finished file."))
        c.h2(t("Ролик в Студии", "A video in the Studio"))
        c.tiles(listOf(
            Tile("📱", "Shorts", t("Вертикальный ролик из сценария", "A vertical video from a script"), accent = true) { StudioActivity.openTab(this, 0) },
            Tile("🎬", t("Видео", "Video"), t("Горизонтальный ролик", "A horizontal video")) { StudioActivity.openTab(this, 1) },
            Tile("🎙", t("Озвучка", "Voice-over"), t("Голос или подкаст → ролик", "A voice or a podcast → a video")) { StudioActivity.openTab(this, 2) },
            Tile("🎞", t("Клипы", "Clips"), t("Сценарий поверх клипов YouTube", "A script over YouTube clips")) { StudioActivity.openTab(this, 3) },
            Tile("🎨", t("Анимация", "Animation"), t("Персонажи и сцены", "Characters and scenes")) { StudioActivity.openTab(this, 4) },
            Tile("🔀", t("Микс", "Mix"), t("Нарезка из нескольких видео", "A cut of several videos")) { StudioMixActivity.open(this) }
        ))
        c.h2(t("Редакторы", "Editors"))
        c.nav("✏️", t("Редактор видео", "Video editor"), t("Монтаж, эффекты, инфоблоки, субтитры", "Cutting, effects, info blocks, subtitles")) { StudioEditorActivity.open(this) }
        c.nav("🎧", t("Аудиоредактор", "Audio editor"), t("Дорожки, эффекты, шумоподавление, MP3", "Tracks, effects, noise removal, MP3")) { AudioEditorActivity.open(this) }
        c.nav("🎛", t("Слой ИИ", "AI layer"), t("Графика поверх готового видео", "Graphics over a finished video")) { WebLayerActivity.open(this, null, false) }
        c.h2(t("Текст и план", "Text and planning"))
        c.nav("🗣", t("Читать вслух", "Read aloud"), t("Озвучить любой текст, сохранить в файл", "Read any text aloud, save it to a file")) { TtsActivity.open(this) }
        c.nav("📚", t("Шаблоны", "Templates"), t("Свои анимации и способы режиссуры", "Your animations and directing recipes")) { StudioTemplatesActivity.open(this) }
        c.nav("📋", t("Задачи", "Tasks"), t("Доска, сроки и планы автора", "The author's board, due dates and plans")) { BoardActivity.open(this) }
    }

    /** Utilities around YouTube and the web. */
    private fun toolsTab(c: Col) {
        c.tiles(listOf(
            Tile("▶", t("Плеер YouTube", "YouTube player"), t("Поиск, фильтры, фон", "Search, filters, background"), accent = true) { PlayerActivity.open(this) },
            Tile("✂", t("Откусить", "Bite"), t("Отрезок видео или аудио", "A piece of video or audio")) { BiteActivity.open(this) },
            Tile("🌐", t("Браузер", "Browser"), t("Страницы с разбором ИИ", "Pages with AI analysis")) { BrowserActivity.open(this) },
            Tile("🗣", t("Читать вслух", "Read aloud"), t("Текст → голос", "Text → voice")) { TtsActivity.open(this) }
        ))
        c.h2(t("Расшифровки", "Transcripts"))
        c.nav("📝", t("Расшифровки по списку ссылок", "Transcripts by a list of links"), t("Ссылки из любого файла или текста → один файл", "Links from any file or text → one file")) {
            VideoListActivity.open(this)
        }
        c.nav("🔎", t("Поиск по слову → расшифровки", "Search by word → transcripts"), t("Найти видео и собрать их текст в файл", "Find videos and gather their text into a file")) {
            SearchTranscriptsActivity.open(this)
        }
        c.h2(t("Автоматика", "Automation"))
        val ideas = Ideas.configs()
        val bots = Bots.list()
        c.nav("💡", t("Идеи для моего бизнеса", "Ideas for my business"),
            if (ideas.isEmpty()) t("Опишите бизнес и рынок — Lumen пришлёт сводки идей", "Describe the business and the market — Lumen sends idea digests")
            else t("Бизнесов: ${ideas.size}", "Businesses: ${ideas.size}")) { IdeasActivity.open(this, ideas.singleOrNull()?.id.orEmpty()) }
        c.nav("🤖", t("Мои ТГ-боты", "My Telegram bots"),
            if (bots.isEmpty()) t("ИИ напишет бота по описанию", "AI writes a bot from your description")
            else t("Ботов: ${bots.size} · работают: ${bots.count { it.enabled }}", "Bots: ${bots.size} · running: ${bots.count { it.enabled }}")) { BotsActivity.open(this) }
        c.nav("👁", t("Домен для наблюдения", "A domain to watch"), t("Следить за новыми видео по теме", "Watch for new videos on a topic")) {
            startActivity(Intent(this, NewProjectActivity::class.java).putExtra("watch", true))
        }
        c.h2(t("Служебное", "Service"))
        c.nav("🔍", t("Поиск по приложению", "Search the app"), t("Проекты, видео, справка, настройки", "Projects, videos, help, settings")) { SearchActivity.open(this) }
        val n = TaskHub.count(this)
        c.nav("⚙", t("Фоновые задачи", "Background tasks"), t("Что сейчас работает", "What is running now"), if (n > 0) n.toString() else "") { TasksActivity.open(this) }
    }

    /** Settings, data and help. */
    private fun moreTab(c: Col, all: List<Project>) {
        c.nav("⚙", t("Настройки", "Settings"), t("Оформление, язык, уведомления", "Look, language, notifications")) { startActivity(Intent(this, SettingsActivity::class.java)) }
        c.nav("✨", t("ИИ и ключи", "AI and keys"),
            if (Provider.active() == null) t("Не подключён", "Not connected") else t("Провайдер, модели, промпты", "Provider, models, prompts")) {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("ai", true))
        }
        c.nav("🎬", t("Настройки Студии", "Studio settings")) { startActivity(Intent(this, SettingsActivity::class.java).putExtra("studio", true)) }
        c.h2(t("Данные", "Data"))
        val archived = all.count { it.archived }
        c.nav("🗂", t("Архив проектов", "Project archive"), badge = if (archived > 0) archived.toString() else "") { go(TAB_PROJECTS, archive = true) }
        val trashed = runCatching { Store.trashed().size }.getOrDefault(0)
        c.nav("🗑", t("Корзина", "Trash"), t("Удалённые проекты хранятся ${TrashLogic.KEEP_DAYS} дней", "Deleted projects are kept for ${TrashLogic.KEEP_DAYS} days"),
            if (trashed > 0) trashed.toString() else "") { trashSheet() }
        c.nav("💾", t("Восстановить из копии", "Restore from a backup"), t("Файл «Загрузки/Lumen/${AutoBackup.FILE_NAME}»", "The file Downloads/Lumen/${AutoBackup.FILE_NAME}")) {
            @Suppress("DEPRECATION")
            startActivityForResult(AutoBackup.pickIntent(), REQ_RESTORE)
        }
        c.h2(t("Помощь", "Help"))
        c.nav("❓", t("Справка и о проекте", "Help and about")) { HelpActivity.open(this, "about") }
        c.nav("🧾", t("Журнал и отчёт об ошибке", "Logs and bug report")) { startActivity(Intent(this, SettingsActivity::class.java).putExtra("logs", true)) }
    }

    /** The project list (or the archive): order, selection, swipe to archive. */
    private fun projectsTab(c: Col, all: List<Project>) {
        val pins = ProjectOrder.parsePins(Lumen.prefs.getString("home_pins", null))
        val byId = all.associateBy { it.id }
        val list = ProjectOrder.sort(all.filter { it.archived == showArchived }
            .map { ProjectOrder.Row(it.id, it.name.ifBlank { it.phrase }, it.createdAt, it.lastRunAt, it.videoCount) },
            Lumen.prefs.getString("home_sort", "recent") ?: "recent", pins).mapNotNull { byId[it.id] }
        val archived = all.count { it.archived }
        if (!selecting) {
            c.add(chipScroller(this, listOfNotNull(
                chip(this, "⇅ " + sortName(Lumen.prefs.getString("home_sort", "recent") ?: "recent")) { sortDialog() },
                if (showArchived || archived > 0) chip(this, t("Архив", "Archive") + if (archived > 0) " ($archived)" else "", showArchived) { go(TAB_PROJECTS, archive = !showArchived) } else null,
                if (list.isNotEmpty()) chip(this, t("☑ Выбрать", "☑ Select")) {
                    selecting = true
                    picked.clear()
                    render()
                } else null
            )), 0)
        }
        c.muted((if (showArchived) t("В архиве: ", "Archived: ") else t("Всего: ", "Total: ")) + list.size)
        if (selecting) selectionBar(c, list)
        if (list.isEmpty()) {
            if (showArchived) c.muted(t("В архиве пусто.", "The archive is empty."))
            else c.empty(t("Пока нет проектов", "No projects yet"),
                t("Проект — это тема на YouTube: слово, фраза или ссылка на видео, канал, плейлист.",
                    "A project is a YouTube topic: a word, a phrase or a link to a video, channel or playlist."),
                t("Создать проект", "Create project")) { startActivity(Intent(this, NewProjectActivity::class.java)) }
            if (!showArchived) {
                c.button(t("Восстановить из резервной копии…", "Restore from a backup…"), style = BtnStyle.TEXT) {
                    @Suppress("DEPRECATION")
                    startActivityForResult(AutoBackup.pickIntent(), REQ_RESTORE)
                }
                c.muted(t("Lumen сам сохраняет копию в «Загрузки/Lumen/${AutoBackup.FILE_NAME}». После переустановки выберите этот файл.",
                    "Lumen keeps a copy in Downloads/Lumen/${AutoBackup.FILE_NAME}. After reinstalling, pick that file."))
            }
        }
        for (p in list) {
            val card = c.card {
                val mark = if (selecting) (if (p.id in picked) "☑ " else "☐ ") else ""
                val title = text(ctx, mark + (if (p.id in pins) "📌 " else "") + p.name.ifBlank { p.phrase }, 17f, bold = true).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                val head = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                    if (p.newCount > 0) addView(text(ctx, t("новых: ", "new: ") + p.newCount, 12f, bold = true, color = Palette.ON_SOFT).apply {
                        background = roundBg(Palette.ACCENT_SOFT, 10f, ctx)
                        setPadding(ctx.dp(8), ctx.dp(2), ctx.dp(8), ctx.dp(2))
                    })
                    addView(iconBtn(ctx, "⋮", Palette.MUTED) { projectMenu(p) }, LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40)).apply {
                        marginEnd = -ctx.dp(8)
                    })
                }
                add(head, 0)
                muted("«${p.phrase}»" + if (p.domain.isNotBlank()) " · ${p.domain}" else "")
                muted(t("Видео: ", "Videos: ") + p.videoCount + " · " + t("последний запуск: ", "last run: ") + Fmt.dateTime(p.lastRunAt) +
                    if (p.monitor.enabled && Settings.monitoringAllowed) " · ⏱" else "")
                val added = p.runs.lastOrNull()?.added ?: 0
                if (added > 0) add(text(ctx, t("В последнем запуске добавлено: +$added", "Added in the last run: +$added"), 13f, bold = true, color = Palette.OK), 4)
                add(kmapButton(ctx, p.id), 8).layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dp(8) }
            }
            card.contentDescription = p.name
            if (selecting && p.id in picked) card.background = roundBg(Palette.ACCENT_SOFT, Shape.CARD, this, Palette.ACCENT)
            card.setOnClickListener { if (selecting) toggle(p.id) else openProjectScreen(p) }
            // swipe sideways: archive (or back from the archive) with Undo
            if (!selecting) card.onSwipe { bulkArchive(listOf(p)) }
            card.setOnLongClickListener {
                // long press starts selecting (like Android lists); the ⋮ on the card keeps the menu
                if (!selecting) {
                    selecting = true
                    picked.clear()
                }
                toggle(p.id)
                true
            }
        }
    }

    private fun homeMenu(archived: Int) {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        items.add(t("Задать домен для наблюдения", "Set a domain to watch") to {
            startActivity(Intent(this, NewProjectActivity::class.java).putExtra("watch", true))
        })
        items.add(t("▶ Плеер YouTube", "▶ YouTube player") to { PlayerActivity.open(this) })
        if (showArchived || archived > 0) {
            items.add((if (showArchived) t("К проектам", "Projects") else t("Архив ($archived)", "Archive ($archived)")) to {
                go(TAB_PROJECTS, archive = !showArchived)
            })
        }
        items.add(t("☑ Выбрать несколько", "☑ Select several") to {
            selecting = true
            picked.clear()
            render()
        })
        items.add(t("Сортировка: ", "Sort: ") + sortName(Lumen.prefs.getString("home_sort", "recent") ?: "recent") to { sortDialog() })
        val trashed = runCatching { Store.trashed().size }.getOrDefault(0)
        if (trashed > 0) items.add(t("🗑 Корзина ($trashed)", "🗑 Trash ($trashed)") to { trashSheet() })
        items.add(t("🔍 Поиск по приложению", "🔍 Search the app") to { SearchActivity.open(this) })
        items.add(t("✂ Откусить видео или аудио", "✂ Bite a video or audio") to { BiteActivity.open(this) })
        items.add(t("Восстановить из резервной копии…", "Restore from a backup…") to {
            @Suppress("DEPRECATION")
            startActivityForResult(AutoBackup.pickIntent(), REQ_RESTORE)
        })
        items.add(t("⚙ Задачи", "⚙ Tasks") + TaskHub.count(this).let { if (it > 0) " ($it)" else "" } to { TasksActivity.open(this) })
        items.add(t("Справка и о проекте", "Help and about") to { HelpActivity.open(this, "about") })
        items.add(t("Журнал и отчёт об ошибке", "Logs and bug report") to {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("logs", true))
        })
        AlertDialog.Builder(this).setTitle("Lumen").setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun toggle(id: String) {
        if (!picked.add(id)) picked.remove(id)
        if (picked.isEmpty()) selecting = false
        render()
    }

    /** "Picked: n" with All / None and actions on the picked projects (archive and trash with Undo, pin). */
    private fun selectionBar(c: Col, list: List<Project>) {
        val chosen = list.filter { it.id in picked }
        c.card {
            add(text(ctx, t("Выбрано: ", "Picked: ") + chosen.size, Type.TITLE_M, bold = true).apply { heading() }, 0)
            add(chipScroller(ctx, listOf(
                chip(ctx, t("Все", "All")) { picked.addAll(list.map { it.id }); render() },
                chip(ctx, t("Снять", "None")) { picked.clear(); selecting = false; render() },
                chip(ctx, if (showArchived) t("Из архива", "Unarchive") else t("В архив", "Archive")) { bulkArchive(chosen) },
                chip(ctx, t("📌 Закрепить", "📌 Pin")) {
                    val pins = ProjectOrder.parsePins(Lumen.prefs.getString("home_pins", null))
                    Lumen.prefs.edit().putString("home_pins", ProjectOrder.pins(pins + chosen.map { it.id })).apply()
                    render()
                },
                chip(ctx, t("🗑 В корзину", "🗑 To trash")) { bulkTrash(chosen) }
            )), 8)
        }
    }

    private fun bulkArchive(chosen: List<Project>) {
        if (chosen.isEmpty()) return
        val to = !showArchived
        undoable(t("Проектов: ${chosen.size} → ", "Projects: ${chosen.size} → ") + if (to) t("архив", "archive") else t("список", "list"), apply = {
            chosen.forEach { it.archived = to; Store.save(it); Monitoring.apply(this, it) }
            selecting = false
            picked.clear()
            render()
        }, revert = {
            chosen.forEach { it.archived = !to; Store.save(it); Monitoring.apply(this, it) }
            render()
        })
    }

    private fun bulkTrash(chosen: List<Project>) {
        if (chosen.isEmpty()) return
        undoable(t("В корзине проектов: ${chosen.size}", "Projects moved to trash: ${chosen.size}"), apply = {
            chosen.forEach { Monitoring.cancel(this, it.id); Store.trash(it.id) }
            selecting = false
            picked.clear()
            render()
        }, revert = {
            chosen.forEach { if (Store.restore(it.id)) Store.project(it.id)?.let { p -> Monitoring.apply(this, p) } }
            render()
        })
    }

    private fun sortName(mode: String) = when (mode) {
        "created" -> t("по дате создания", "by creation date")
        "name" -> t("по названию", "by name")
        "size" -> t("по числу видео", "by video count")
        else -> t("недавние", "recent")
    }

    private fun sortDialog() {
        val cur = Lumen.prefs.getString("home_sort", "recent") ?: "recent"
        val modes = ProjectOrder.MODES
        AlertDialog.Builder(this).setTitle(t("Сортировка проектов", "Sort projects"))
            .setSingleChoiceItems(modes.map { sortName(it) }.toTypedArray(), modes.indexOf(cur).coerceAtLeast(0)) { d, i ->
                Lumen.prefs.edit().putString("home_sort", modes[i]).apply()
                d.dismiss()
                render()
            }.setNegativeButton(t("Отмена", "Cancel"), null).show()
    }

    private fun togglePin(id: String) {
        val pins = ProjectOrder.parsePins(Lumen.prefs.getString("home_pins", null))
        val next = if (id in pins) pins - id else pins + id
        Lumen.prefs.edit().putString("home_pins", ProjectOrder.pins(next)).apply()
        render()
    }

    /** Deleted projects: restore or remove for good; everything older than a week goes by itself. */
    private fun trashSheet() {
        bottomSheet(t("Корзина", "Trash")) { dismiss ->
            val list = Store.trashed()
            val now = System.currentTimeMillis()
            muted(t("Удалённые проекты хранятся ${TrashLogic.KEEP_DAYS} дней, потом стираются сами.",
                "Deleted projects are kept for ${TrashLogic.KEEP_DAYS} days, then erased by themselves."))
            if (list.isEmpty()) muted(t("Корзина пуста.", "The trash is empty."))
            list.forEach { (p, at) ->
                card {
                    add(text(ctx, p.name.ifBlank { p.phrase }, Type.TITLE_M, bold = true), 0)
                    muted(t("Удалён: ", "Deleted: ") + Fmt.dateTime(at) + " · " + t("осталось дней: ", "days left: ") + TrashLogic.daysLeft(at, now))
                    row(btn(ctx, t("Восстановить", "Restore"), style = BtnStyle.TONAL) {
                        if (Store.restore(p.id)) {
                            Store.project(p.id)?.let { Monitoring.apply(this@LumenActivity, it) }
                            toast(t("Проект восстановлен", "Project restored"))
                        }
                        dismiss()
                        render()
                    }, btn(ctx, t("Стереть", "Erase"), style = BtnStyle.TEXT) {
                        confirm(t("Стереть навсегда?", "Erase for good?"), p.name, t("Удалить", "Delete")) {
                            Store.purge(p.id)
                            dismiss()
                            render()
                        }
                    })
                }
            }
            if (list.size > 1) button(t("Очистить корзину", "Empty the trash"), style = BtnStyle.TEXT) {
                confirm(t("Очистить корзину?", "Empty the trash?"), t("Проектов: ${list.size}. Это нельзя отменить.", "Projects: ${list.size}. This cannot be undone."),
                    t("Очистить", "Clear")) {
                    list.forEach { Store.purge(it.first.id) }
                    dismiss()
                    render()
                }
            }
        }
    }

    /** Deletes [p] into the trash with "Undo". */
    private fun trashProject(p: Project) {
        undoable(t("Проект «${p.name.take(30)}» в корзине", "Project \"${p.name.take(30)}\" moved to trash"), apply = {
            Monitoring.cancel(this, p.id)
            Store.trash(p.id)
            render()
        }, revert = {
            if (Store.restore(p.id)) Store.project(p.id)?.let { Monitoring.apply(this, it) }
            render()
        })
    }

    private fun projectMenu(p: Project) {
        val pinned = p.id in ProjectOrder.parsePins(Lumen.prefs.getString("home_pins", null))
        val items = arrayOf(
            t("Открыть", "Open"), t("🗺 Карта знаний", "🗺 Knowledge map"), t("Дублировать", "Duplicate"),
            if (p.archived) t("Вернуть из архива", "Unarchive") else t("В архив", "Archive"),
            t("Удалить", "Delete"),
            if (pinned) t("Открепить", "Unpin") else t("📌 Закрепить сверху", "📌 Pin to top"),
            t("Переименовать", "Rename")
        )
        AlertDialog.Builder(this).setTitle(p.name).setItems(items) { _, which ->
            when (which) {
                0 -> openProjectScreen(p)
                1 -> KnowledgeMapActivity.open(this, p.id)
                2 -> {
                    Store.duplicate(p.id)
                    render()
                }
                3 -> {
                    val was = p.archived
                    undoable(if (was) t("Проект возвращён из архива", "Project unarchived") else t("Проект в архиве", "Project archived"), apply = {
                        p.archived = !was
                        Store.save(p)
                        Monitoring.apply(this, p)
                        render()
                    }, revert = {
                        p.archived = was
                        Store.save(p)
                        Monitoring.apply(this, p)
                        render()
                    })
                }
                4 -> trashProject(p)
                5 -> togglePin(p.id)
                6 -> prompt(t("Название проекта", "Project name"), t("Название", "Name"), p.name.ifBlank { p.phrase }) { name ->
                    if (name.isNotBlank()) {
                        p.name = name.trim()
                        Store.save(p)
                        render()
                    }
                }
            }
        }.show()
    }
}

const val REQ_RESTORE = 61
private const val TAB_HOME = 0
private const val TAB_PROJECTS = 1
private const val TAB_CREATE = 2
private const val TAB_TOOLS = 3
private const val TAB_MORE = 4

/** Restores a picked backup, then reports and calls [done]. API keys are not in backups. */
fun LumenBase.restoreFrom(uri: android.net.Uri, done: () -> Unit) {
    bgTask(t("Восстановление", "Restore"), { AutoBackup.restore(this, uri); Store.projects().size }, ::err) { n ->
        toast(t("Восстановлено проектов: $n. API-ключ AI нужно ввести заново.", "Projects restored: $n. Re-enter the AI API key."))
        done()
    }
}

/** First-run wizard. Every step is optional and can be changed later in settings. */
class WizardActivity : LumenBase() {
    private var step = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        step = savedInstanceState?.getInt("step", 0) ?: 0
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("step", step)
    }

    private fun next() {
        step++
        if (step >= WizardSteps.KEYS.size) {
            Settings.wizardDone = true
            finish()
        } else {
            render()
        }
    }

    /** Option button: tap saves the choice and redraws the step; moving on is always the explicit «Далее» button. */
    private fun choice(c: Col, label: String, selected: Boolean, pick: () -> Unit) =
        c.button((if (selected) "✓ " else "") + label, style = if (selected) BtnStyle.TONAL else BtnStyle.OUTLINED) {
            pick()
            render()
        }

    private fun nextButton(c: Col) = c.button(WizardSteps.nextLabel(step), true) { next() }

    private fun render() {
        step = step.coerceIn(0, WizardSteps.KEYS.size - 1)
        val c = Col(this)
        val total = WizardSteps.KEYS.size
        var foot: Col? = null
        c.steps(step, total)
        c.muted(t("Шаг ${step + 1} из $total · всё можно изменить позже", "Step ${step + 1} of $total · everything can be changed later"))
        when (WizardSteps.KEYS[step]) {
            "lang" -> {
                c.title("Lumen")
                c.p(t("Язык интерфейса", "Interface language"))
                choice(c, "Русский", Settings.lang == "ru") { Settings.lang = "ru" }
                choice(c, "English", Settings.lang == "en") { Settings.lang = "en" }
                nextButton(c)
                c.h2(t("Уже пользовались Lumen?", "Used Lumen before?"))
                c.button(t("Восстановить из резервной копии…", "Restore from a backup…"), style = BtnStyle.OUTLINED) {
                    @Suppress("DEPRECATION")
                    startActivityForResult(AutoBackup.pickIntent(), REQ_RESTORE)
                }
                c.muted(t("Файл ${AutoBackup.FILE_NAME} лежит в «Загрузки/Lumen» (или в папке копий, выбранной в настройках).",
                    "The file ${AutoBackup.FILE_NAME} is in Downloads/Lumen (or in the backup folder chosen in settings)."))
            }
            "look" -> {
                c.title(t("Оформление", "Appearance"))
                c.p(t("Нажмите на готовую градиентную тему — она применится сразу.", "Tap a ready-made gradient theme — it applies right away."))
                c.h2(t("Светлые", "Light"))
                themeTiles(c, Palette.lightGradients)
                c.h2(t("Тёмные", "Dark"))
                themeTiles(c, Palette.darkGradients)
                // "Next" lives in a pinned footer: choosing a tile recreates the screen (scroll resets to the top)
                foot = Col(this, 12).apply {
                    button(WizardSteps.nextLabel(step), true) { next() }
                    if (step > 0) button(t("← Назад", "← Back"), style = BtnStyle.TEXT) {
                        step--
                        render()
                    }
                }
            }
            "mode" -> {
                c.title(t("Режим", "Mode"))
                c.p(t("Оставить плеер NewPipe (просмотр, фон, скачивание) или только аналитику?",
                    "Keep the NewPipe player (watching, background, downloads) or analytics only?"))
                choice(c, t("Только аналитика", "Analytics only"), Settings.mode == "analytics") { Settings.mode = "analytics" }
                choice(c, t("Аналитика + плеер", "Analytics + player"), Settings.mode == "player") { Settings.mode = "player" }
                nextButton(c)
            }
            "ai" -> {
                c.title(t("AI-провайдер", "AI provider"))
                c.p(t("Для уточнения темы и сводок нужен ваш API-ключ (Gemini, OpenRouter, OpenAI, Claude, DeepSeek, Groq или локальная модель). Ключ хранится зашифрованно только на устройстве.",
                    "Domain refinement and summaries need your own API key (Gemini, OpenRouter, OpenAI, Claude, DeepSeek, Groq or a local model). The key is stored encrypted on this device only."))
                c.button(t("Подключить сейчас", "Connect now"), style = BtnStyle.TONAL) {
                    startActivity(Intent(this, SettingsActivity::class.java).putExtra("ai", true))
                }
                c.muted(t("Можно подключить позже в Настройках → AI.", "You can connect it later in Settings → AI."))
                nextButton(c)
            }
            "monitor" -> {
                c.title(t("Мониторинг тем", "Topic monitoring"))
                c.p(t("Приложение может само проверять новые видео по расписанию и присылать уведомление. Включается отдельно для каждого проекта.",
                    "The app can check for new videos on a schedule and notify you. It is enabled per project."))
                choice(c, t("Разрешить мониторинг", "Allow monitoring"), Settings.monitoringAllowed) { Settings.monitoringAllowed = true }
                choice(c, t("Не использовать", "Don't use"), !Settings.monitoringAllowed) { Settings.monitoringAllowed = false }
                if (Settings.monitoringAllowed) {
                    c.spinner(t("Частота по умолчанию", "Default frequency"),
                        listOf(6 to t("каждые 6 ч", "every 6 h"), 12 to t("каждые 12 ч", "every 12 h"), 24 to t("ежедневно", "daily"), 168 to t("еженедельно", "weekly")),
                        Settings.defaultMonitorHours) { Settings.defaultMonitorHours = it }
                }
                nextButton(c)
            }
            "transcribe" -> {
                c.title(t("Транскрибация через AI", "AI transcription"))
                c.p(t("Если у видео нет субтитров, его можно расшифровать через Gemini (по ссылке на видео). Это расходует токены вашего ключа — перед запуском покажем оценку.",
                    "If a video has no subtitles it can be transcribed with Gemini (via the video link). This uses tokens of your key — an estimate is shown before running."))
                choice(c, t("Разрешить", "Allow"), Settings.aiTranscriptionAllowed) { Settings.aiTranscriptionAllowed = true }
                choice(c, t("Не использовать", "Don't use"), !Settings.aiTranscriptionAllowed) { Settings.aiTranscriptionAllowed = false }
                nextButton(c)
            }
            "backup" -> {
                c.title(t("Резервные копии", "Backups"))
                c.p(t("По умолчанию всё хранится только в приложении, экспорт — вручную. Можно выбрать папку для резервных копий в Настройках → Резервная копия.",
                    "By default everything stays inside the app and export is manual. You can choose a backup folder in Settings → Backup."))
                nextButton(c)
            }
        }
        if (foot == null && step > 0) c.button(t("← Назад", "← Back"), style = BtnStyle.TEXT) {
            step--
            render()
        }
        page("Lumen", c.root, back = false, footer = foot?.root?.apply {
            if (Palette.gradient == null) setBackgroundColor(Palette.SURFACE)
        })
    }

    /** Two-column grid of gradient swatches; a tap saves the theme and repaints the wizard on the same step. */
    private fun themeTiles(c: Col, keys: List<String>) {
        Palette.gradientNames.filter { it.first in keys }.chunked(2).forEach { pair ->
            val tiles = pair.map { (key, label) -> themeTile(key, label) }.toMutableList()
            if (tiles.size == 1) tiles += android.view.View(this)
            c.add(rowOf(this, *tiles.toTypedArray()), 10)
        }
    }

    private fun themeTile(key: String, label: String): android.view.View {
        val selected = Settings.style == key
        val prev = Palette.gradientPreview(key)
        val night = isNight()
        val bg = if (prev != null) {
            android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, prev.first)
        } else {
            android.graphics.drawable.GradientDrawable().apply { setColor(if (night) 0xFF1D1B20.toInt() else 0xFFF7F2FA.toInt()) }
        }
        bg.cornerRadius = dp(16).toFloat()
        bg.setStroke(dp(if (selected) 3 else 1), if (selected) Palette.ACCENT else Palette.OUTLINE)
        val dark = prev?.second ?: night
        val onTile = if (dark) 0xFFFFFFFF.toInt() else 0xFF1D1B20.toInt()
        return text(this, (if (selected) "✓ " else "") + label, Type.BODY, bold = true, color = onTile).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            minHeight = dp(88)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = ripple(this@WizardActivity, bg, onTile)
            isClickable = true
            contentDescription = label
            setOnClickListener {
                if (Settings.style != key) {
                    Settings.style = key
                    recreate()
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == REQ_RESTORE && resultCode == RESULT_OK && uri != null) restoreFrom(uri) { next() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        Settings.wizardDone = true
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }
}

/** Order of first-run wizard steps; the appearance step comes right after the language. */
object WizardSteps {
    val KEYS = listOf("lang", "look", "mode", "ai", "monitor", "transcribe", "backup")

    /** Every step ends with this button; the last one finishes the wizard. */
    fun nextLabel(step: Int) = if (step >= KEYS.size - 1) t("Готово", "Done") else t("Далее →", "Next →")
}

/** Enter a phrase → optional AI domain refinement → filters → create project and search. */
class NewProjectActivity : LumenBase() {
    private val filters = SearchFilters()
    private val chosen = linkedSetOf<String>()
    private var domain = ""
    private var domains: List<Triple<String, String, List<String>>> = emptyList()
    private var phrase = ""
    private var extraText = ""
    private var suggestions: List<String> = emptyList()
    private var busy = false
    private var filtersOpen = false

    /** Started from "Set a domain to watch": the project is created with monitoring switched on. */
    private val watch by lazy { intent.getBooleanExtra("watch", false) }
    private var aiFilter = true
    private var anyLang = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    private fun render() {
        val c = Col(this)
        if (watch) {
            c.title(t("Домен для наблюдения", "Domain to watch"))
            c.muted(t("Введите тему и уточните домен через AI. Lumen будет сам проверять новые видео " +
                "каждые ${Settings.defaultMonitorHours} ч и присылать уведомление" + (if (Provider.active() != null) " со сводкой." else "."),
                "Enter a topic and refine the domain with AI. Lumen will check for new videos " +
                    "every ${Settings.defaultMonitorHours} h and notify you" + (if (Provider.active() != null) " with a summary." else ".")))
        } else {
            c.title(t("Что исследуем?", "What to research?"))
        }
        if (!watch) c.card {
            add(text(ctx, t("Есть ссылка на видео, канал или плейлист? Вставьте — анализ запустится сразу (или поделитесь ей из приложения YouTube → Lumen). " +
                "Для видео можно определить стиль видеоряда и монтажа (тратит токены AI).",
                "Have a video, channel or playlist link? Paste it — the analysis starts at once (or share it from the YouTube app → Lumen). " +
                    "For a video you can detect its footage and editing style (uses AI tokens)."), 13f, color = Palette.MUTED), 0)
            val link = edt(ctx, "https://youtube.com/…")
            add(link, 8)
            add(btn(ctx, t("Анализировать ссылку", "Analyse link"), primary = true) {
                if (QuickAnalysis.start(this@NewProjectActivity, link.text.toString())) finish()
            }, 8)
            add(btn(ctx, t("🎨 Определить стиль видео", "🎨 Detect video style"), style = BtnStyle.TONAL) {
                if (QuickAnalysis.start(this@NewProjectActivity, link.text.toString(), "style")) finish()
            }, 4)
        }
        val input = c.edit(t("Слово или фраза, напр. «электромобили»", "Word or phrase, e.g. \"electric cars\""), phrase)
        input.addTextChangedListener(SimpleWatcher { phrase = it })
        val ai = Provider.active()
        if (busy) c.working(t("AI думает…", "AI is thinking…"))
        c.button(t("✨ Уточнить доменную область через AI", "✨ Refine domain with AI")) {
            if (phrase.isBlank()) return@button toast(t("Введите фразу", "Enter a phrase"))
            if (ai == null) {
                confirm(t("AI не подключён", "AI not connected"), t("Подключить API-ключ сейчас?", "Connect an API key now?")) {
                    startActivity(Intent(this, SettingsActivity::class.java).putExtra("ai", true))
                }
                return@button
            }
            busy = true
            render()
            Lumen.async({ AiTasks.domains(phrase.trim()) }, {
                busy = false
                render()
                err(it)
            }) {
                busy = false
                domains = it
                render()
            }
        }
        c.button(t("🔎 Подсказки YouTube (как ищут люди)", "🔎 YouTube suggestions (how people search)"), style = BtnStyle.OUTLINED) {
            if (phrase.isBlank()) return@button toast(t("Введите фразу", "Enter a phrase"))
            Lumen.async({ RecEngine.suggestions(phrase.trim()) }, ::err) { list ->
                suggestions = list
                render()
            }
        }
        if (suggestions.isNotEmpty()) {
            c.card {
                add(text(ctx, t("Подсказки поиска YouTube — отметьте, чтобы добавить в запросы", "YouTube search suggestions — check to add as queries"), 13f, bold = true, color = Palette.MUTED), 0)
                suggestions.forEach { q -> add(chk(ctx, q, q in chosen) { on -> if (on) chosen.add(q) else chosen.remove(q) }, 0) }
            }
        }
        if (domains.isNotEmpty()) {
            c.h2(t("Варианты доменных областей", "Domain options"))
            c.muted(t("Отметьте запросы, которые войдут в проект", "Check the queries to include in the project"))
            for ((name, desc, queries) in domains) {
                c.card {
                    val head = chk(ctx, name, domain == name) {}.apply { typeface = Type.medium }
                    add(head, 0)
                    muted(desc)
                    val boxes = queries.map { q ->
                        chk(ctx, q, q in chosen) { on -> if (on) chosen.add(q) else chosen.remove(q) }.also { add(it, 0) }
                    }
                    head.setOnCheckedChangeListener { _, on ->
                        if (on) domain = name else if (domain == name) domain = ""
                        boxes.forEach { it.isChecked = on }
                    }
                }
            }
        }
        c.h2(t("Дополнительные запросы", "Extra queries"))
        val extra = c.edit(t("По одному в строке (необязательно)", "One per line (optional)"), extraText, multiline = true)
        extra.addTextChangedListener(SimpleWatcher { extraText = it })
        if (watch) {
            c.h2(t("Наблюдение", "Watching"))
            c.check(t("AI-отсев: добавлять только видео по теме", "AI filter: add only on-topic videos"), aiFilter) { aiFilter = it }
            c.muted(if (Provider.active() != null) t("Новые видео проверяются AI на соответствие теме и домену, остальные отбрасываются.",
                "New videos are checked by AI against the topic and domain; the rest are dropped.")
                else t("AI не подключён — отсев будет по ключевым словам темы.", "AI is not connected — the filter will use the topic's keywords."))
            c.check(t("Искать на всех языках", "Search in all languages"), anyLang) {
                anyLang = it
                render()
            }
            if (anyLang) {
                c.muted(if (Provider.active() != null) t("AI переведёт тему на ${WatchLangs.DEFAULT.size} языков; в уведомлении — сколько вышло, на каких языках и о чём.",
                    "AI will translate the topic into ${WatchLangs.DEFAULT.size} languages; the notification says how many came out, in which languages and what about.")
                    else t("AI не подключён — поиск только по введённым запросам.", "AI is not connected — only the entered queries are searched."))
            } else {
                c.spinner(t("Страна поиска (необязательно)", "Search country (optional)"), Regions.countries, filters.country) { filters.country = it }
                c.spinner(t("Язык оригинала видео (необязательно)", "Original language of videos (optional)"), Regions.languages, filters.origLang) {
                    filters.origLang = it
                }
            }
        }
        c.section(t("Фильтры поиска", "Search filters"), filtersSummary(filters), filtersOpen, { open ->
            filtersOpen = open
            render()
        }) {
            filtersEditor(filters, regions = !watch)
        }
        val create: () -> Unit = create@{
            if (phrase.isBlank()) return@create toast(t("Введите фразу", "Enter a phrase"))
            val qs = (chosen + extra.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }).toMutableList()
            if (qs.isEmpty()) qs.add(phrase.trim())
            val p = Project(name = phrase.trim().replaceFirstChar { it.uppercase() }, phrase = phrase.trim(), domain = domain,
                queries = qs, filters = filters)
            p.monitor.hours = Settings.defaultMonitorHours
            p.collect.aiTranscribe = false
            if (watch) {
                Settings.monitoringAllowed = true
                p.monitor.enabled = true
                p.monitor.aiSummary = Provider.active() != null
                p.monitor.aiFilter = aiFilter
                p.monitor.anyLang = anyLang
            }
            Store.save(p)
            if (watch) Monitoring.apply(this, p)
            startActivity(Intent(this, ProjectActivity::class.java).putExtra("id", p.id).putExtra("autoSearch", true))
            finish()
        }
        page(
            if (watch) t("Наблюдение", "Watch") else t("Новый проект", "New project"), c.root,
            fab = (if (watch) t("Начать наблюдение", "Start watching") else t("Создать и искать", "Create and search")) to create
        )
    }
}

/** Focused collections open their own result screen, everything else the project. */
fun android.app.Activity.openProjectScreen(p: Project) {
    if (p.quickMode == "harvest") HarvestActivity.open(this, p.id) else startActivity(Intent(this, ProjectActivity::class.java).putExtra("id", p.id))
}
