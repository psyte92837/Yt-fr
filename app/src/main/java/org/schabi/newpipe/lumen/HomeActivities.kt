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
        spinner(t("Страна поиска (необязательно)", "Search country (optional)"), Regions.places, f.place) { f.place = it }
        spinner(t("Язык оригинала видео (необязательно)", "Original language of videos (optional)"), Regions.languages, f.origLang) { f.origLang = it }
        muted(t("Страна меняет выдачу YouTube как для зрителя из неё. Если выбрать язык, Lumen переведёт на него и запросы: писать можно на любом. Язык видео определяется по названию и описанию; если язык не ясен, видео остаётся.",
            "The country changes YouTube results as for a viewer there. With a language chosen, Lumen translates the queries into it: write in any. The language of a video is guessed from the title and description; unclear videos are kept."))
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
    if (f.place.isNotBlank()) parts.add(Regions.countryName(f.place))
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (selecting) {
            selecting = false
            picked.clear()
            render()
        } else if (Fresh.on && showArchived) {
            showArchived = false
            render()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notify.channels(this)
        Shortcuts.publish(this)
        // after a forced stop Android starts nothing by itself: the queue of translations goes on from here
        TransJobs.wake(applicationContext)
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

    private var allShown = false

    /** New look: translations as tiles, then the last projects, then the tools as tiles, like in "Create". */
    private fun renderFresh() {
        val c = Col(this)
        TaskHub.count(this).takeIf { it > 0 }?.let { n ->
            c.note("autorenew", t("Выполняется задач: $n", "Tasks running: $n"), t("Открыть", "Open")) { TasksActivity.open(this) }
        }
        val all = Store.projects()
        val pins = ProjectOrder.parsePins(Lumen.prefs.getString("home_pins", null))
        val byId = all.associateBy { it.id }
        val list = ProjectOrder.sort(all.filter { it.archived == showArchived }
            .map { ProjectOrder.Row(it.id, it.name.ifBlank { it.phrase }, it.createdAt, it.lastRunAt, it.videoCount) },
            Lumen.prefs.getString("home_sort", "recent") ?: "recent", pins).mapNotNull { byId[it.id] }
        if (!showArchived && !selecting) {
            c.h2(t("Переводы", "Translations"))
            val now = DubJob.running().size
            fun tab(n: Int) { startActivity(TransActivity.intent(this, n)) }
            c.tiles(listOf(
                Tile("translate", t("Перевести видео", "Translate a video"), if (now > 0) t("Сейчас в работе: $now", "In progress: $now") else t("С голосом Яндекса", "With the voice of Yandex")) { tab(TransActivity.MAKE) },
                Tile("view_list", t("Задания", "Jobs"), t("Собрать и перевести пачкой", "Gather and translate many")) { tab(TransActivity.JOBS) },
                Tile("manage_search", t("Поиск по темам", "Search in topics"), t("Проекты с таймкодами авторов", "Projects with the authors' timecodes")) { tab(TransActivity.PROJECTS) },
                Tile("movie", t("Галерея", "Gallery"), t("Готовое, редактор, отправка", "Finished files, editor, sharing")) { tab(TransActivity.GALLERY) },
                Tile("schedule", t("История", "History"), t("Все переводы и повтор", "All translations, retry")) { tab(TransActivity.HISTORY) },
                Tile("description", t("Журнал", "Journal"), t("Что делал Lumen и где ошибки", "What Lumen did and where it failed")) { tab(TransActivity.LOG) }
            ))
        }
        if (selecting) selectionBar(c, list)
        when {
            list.isEmpty() && showArchived -> c.empty(t("📦 В архиве пусто", "📦 The archive is empty"),
                t("Сюда попадают проекты, которые вы убрали с главного экрана.", "Projects you took off the main screen are kept here."))
            list.isEmpty() -> {
                c.empty(t("🎯 С чего начнём?", "🎯 Where do we start?"),
                    t("Введите тему или вставьте ссылку на видео, канал или плейлист. Lumen найдёт ролики и покажет, о чём говорят люди.",
                        "Enter a topic or paste a link to a video, a channel or a playlist. Lumen finds the videos and shows what people talk about."))
                c.item("settings_backup_restore", t("Восстановить из копии", "Restore from a backup"), t("Файл лежит в «Загрузки/Lumen»", "The file is in Downloads/Lumen")) {
                    @Suppress("DEPRECATION")
                    startActivityForResult(AutoBackup.pickIntent(), REQ_RESTORE)
                }
            }
            else -> {
                c.h2(if (showArchived) t("Архив", "Archive") else t("Проекты", "Projects"))
                val some = if (allShown || selecting || showArchived || list.size <= 4) list else list.take(3)
                some.forEach { projectRow(c, it, it.id in pins) }
                if (some.size < list.size) c.item("view_list", t("Все проекты", "All projects"), trail = Trail.Text(list.size.toString())) {
                    allShown = true
                    render()
                }
            }
        }
        if (!showArchived && !selecting) {
            if (Provider.active() == null) c.note("key", t("Подключите ИИ, чтобы получать сводки и идеи", "Connect an AI to get digests and ideas"), t("Подключить", "Connect")) {
                startActivity(Intent(this, SettingsActivity::class.java).putExtra("ai", true))
            }
            c.h2(t("Инструменты", "Tools"))
            val ideas = Ideas.configs()
            val bots = Bots.list()
            c.tiles(listOf(
            Tile("lightbulb", t("Идеи для бизнеса", "Ideas for business"), Ideas.latest()?.let { t("Новая сводка: ", "New digest: ") + IdeasLogic.headline(it.second.text) }
                ?: if (ideas.isEmpty()) t("Свежие идеи с вашего рынка", "Fresh ideas from your market") else ideas[0].business.take(60)) {
                IdeasActivity.open(this, ideas.singleOrNull()?.id.orEmpty())
            },
            Tile("subtitles", t("Расшифровки по ссылкам", "Transcripts by links"), t("Текст любых видео одним файлом", "The text of any videos in one file")) { VideoListActivity.open(this) },
            Tile("manage_search", t("Расшифровки по слову", "Transcripts by a word"), t("Lumen сам найдёт видео и соберёт текст", "Lumen finds the videos and collects the text")) { SearchTranscriptsActivity.open(this) },
            Tile("music_note", t("Чарт Shorts", "Shorts chart"), t("Топ треков по странам", "Top songs by country")) { ShortsChartActivity.open(this) },
            Tile("smart_toy", t("Telegram-боты", "Telegram bots"), if (bots.isEmpty()) t("ИИ напишет бота по описанию", "AI writes a bot from your description")
                else t("Ботов: ${bots.size}, работают: ${bots.count { it.enabled }}", "Bots: ${bots.size}, running: ${bots.count { it.enabled }}")) { BotsActivity.open(this) },
            Tile("autorenew", t("Ролик из ролика", "Video from a video"), t("Пересказ, перевод, новости", "Retelling, translation, news")) { RemakeActivity.open(this) }
            ))
        }
        val archived = all.count { it.archived }
        page(if (showArchived) t("Архив", "Archive") else t("Главная", "Home"), c.root, back = false,
            actions = listOf("🔍" to { SearchActivity.open(this) }, "⋮" to { homeMenu(archived) }),
            fab = if (selecting || showArchived) null else t("＋ Новый проект", "＋ New project") to { startActivity(Intent(this, NewProjectActivity::class.java)) },
            footer = Root.nav(this, Root.PROJECTS), keepScroll = true)
    }

    private fun projectRow(c: Col, p: Project, pinned: Boolean) {
        val name = p.name.ifBlank { p.phrase }
        val on = p.id in picked
        val sub = listOfNotNull(
            t("Закреплён", "Pinned").takeIf { pinned },
            if (p.videoCount == 0) t("Видео ещё не собраны", "No videos yet") else t("${p.videoCount} видео", "${p.videoCount} videos"),
            Fmt.dateTime(p.lastRunAt).takeIf { p.lastRunAt > 0 && p.videoCount > 0 },
            t("следим за темой", "watching").takeIf { p.monitor.enabled && Settings.monitoringAllowed }
        ).joinToString(" · ")
        val row = c.item(null, name, sub, if (selecting) Trail.None else Trail.Menu { projectMenu(p) },
            lead = if (selecting) (if (on) symBadge(this, "check", bg = Palette.ACCENT, fg = Palette.ON_ACCENT) else letterBadge(this, name))
                else letterBadge(this, name)) { if (selecting) toggle(p.id) else openProjectScreen(p) }
        if (p.newCount > 0 && !selecting) row.addView(text(this, "+" + p.newCount, 13f, bold = true, color = Palette.ON_ACCENT).apply {
            background = roundBg(Palette.ACCENT, 12f, this@LumenActivity)
            setPadding(dp(9), dp(3), dp(9), dp(3))
            contentDescription = t("новых: ", "new: ") + p.newCount
        }, row.childCount - 1)
        if (on) row.setBackgroundColor(Palette.ACCENT_SOFT)
        if (!selecting) row.onSwipe { bulkArchive(listOf(p)) }
        row.setOnLongClickListener {
            if (!selecting) {
                selecting = true
                picked.clear()
            }
            toggle(p.id)
            true
        }
    }

    private fun render() {
        if (Fresh.on) return renderFresh()
        val c = Col(this)
        TaskHub.count(this).takeIf { it > 0 }?.let { n ->
            c.card {
                add(label(ctx, t("⚙ Задач в работе: $n", "⚙ Tasks running: $n"), Type.TITLE_M, bold = true), 0)
                muted(t("Нажмите, чтобы посмотреть или остановить", "Tap to view or stop them"))
            }.setOnClickListener { TasksActivity.open(this) }
        }
        if (Provider.active() == null) {
            c.card {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val msg = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(ctx, t("AI не подключён", "AI is not connected"), Type.TITLE_M, bold = true))
                    addView(text(ctx, t("Поиск, сбор и аналитика работают. Сводки нужен API.", "Search, collection and analytics work. Summaries need an API."), 13f, color = Palette.MUTED))
                }
                row.addView(msg, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(btn(ctx, t("Подключить", "Connect"), style = BtnStyle.TONAL) {
                    startActivity(Intent(ctx, SettingsActivity::class.java).putExtra("ai", true))
                })
                add(row, 0)
            }
        }
        if (!showArchived) ideasCard(c)
        if (!showArchived) botsCard(c)
        if (!showArchived) c.button(t("🌐 Переводы видео", "🌐 Translations of videos"), style = BtnStyle.TONAL) { TransActivity.open(this) }
        if (!showArchived) c.button(t("📝 Расшифровки видео по списку ссылок", "📝 Video transcripts by a list of links"), style = BtnStyle.TONAL) { VideoListActivity.open(this) }
        if (!showArchived) c.button(t("🔎 Поиск по слову → расшифровки в файл", "🔎 Search by word → transcripts to a file"), style = BtnStyle.TONAL) { SearchTranscriptsActivity.open(this) }
        if (!showArchived) c.button(t("🎵 Чарт Shorts: топ треков по странам", "🎵 Shorts chart: top songs by country"), style = BtnStyle.TONAL) { ShortsChartActivity.open(this) }
        val all = Store.projects()
        val pins = ProjectOrder.parsePins(Lumen.prefs.getString("home_pins", null))
        val byId = all.associateBy { it.id }
        val list = ProjectOrder.sort(all.filter { it.archived == showArchived }
            .map { ProjectOrder.Row(it.id, it.name.ifBlank { it.phrase }, it.createdAt, it.lastRunAt, it.videoCount) },
            Lumen.prefs.getString("home_sort", "recent") ?: "recent", pins).mapNotNull { byId[it.id] }
        c.h2(if (showArchived) t("Архив", "Archive") + " (${list.size})" else t("Проекты", "Projects") + " (${list.size})")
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
                val title = text(ctx, mark + (if (p.id in pins) "📌 " else "") + p.name.ifBlank { p.phrase }, Type.TITLE_M, bold = true).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                val head = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                    if (p.newCount > 0) addView(text(ctx, t("новых: ", "new: ") + p.newCount, 12f, bold = true, color = Palette.ON_ACCENT).apply {
                        background = roundBg(Palette.ACCENT, 10f, ctx)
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
                if (added > 0) add(text(ctx, t("В последнем запуске добавлено: +$added", "Added in the last run: +$added"), 13f, bold = true, color = Palette.ACCENT), 4)
                add(kmapButton(ctx, p.id), 8).layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dp(8) }
            }
            card.contentDescription = p.name
            if (selecting && p.id in picked) card.background = roundBg(Palette.ACCENT_SOFT, 12f, this, Palette.ACCENT)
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
        val archived = all.count { it.archived }
        page(
            "Lumen", c.root, back = false,
            actions = listOf("🔍" to { SearchActivity.open(this) }, "⋮" to { homeMenu(archived) }),
            fab = t("＋  Новый проект", "＋  New project") to { startActivity(Intent(this, NewProjectActivity::class.java)) },
            footer = bottomNav(this, listOf(
                Ic.HOME to t("Проекты", "Projects"), Ic.WEB to t("Браузер", "Browser"),
                Ic.SPEAKER to t("Озвучка", "Read aloud"), Ic.MOVIE to t("Студия", "Studio"),
                Ic.CLIP to t("Ролики", "Clips"),
                Ic.SETTINGS to t("Настройки", "Settings")
            ), 0) {
                when (it) {
                    1 -> BrowserActivity.open(this)
                    2 -> TtsActivity.open(this)
                    3 -> StudioActivity.open(this)
                    4 -> RemakeActivity.open(this)
                    5 -> startActivity(Intent(this, SettingsActivity::class.java))
                    else -> Unit
                }
            }
        )
    }

    /** Big entry to "Ideas for my business": setup on first tap, then the latest digest headline. */
    private fun ideasCard(c: Col) {
        val all = Ideas.configs()
        val latest = Ideas.latest()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = ripple(this@LumenActivity, roundBg(Palette.ACCENT, 20f, this@LumenActivity), Palette.ON_ACCENT)
            elevation = dp(2).toFloat()
            addView(label(context, t("💡 Идеи для моего бизнеса", "💡 Ideas for my business"), Type.TITLE_L, bold = true, color = Palette.ON_ACCENT))
            val sub = when {
                all.isEmpty() -> t("Опишите бизнес, выберите рынок (например, США) — Lumen будет следить за свежими видео и комментариями и присылать сводку идей",
                    "Describe your business, pick a market (e.g. USA): Lumen watches fresh videos and comments and sends a digest of ideas")
                latest != null -> (if (all.size > 1) t("Бизнесов: ${all.size} · ", "Businesses: ${all.size} · ") else "") +
                    Fmt.dateTime(latest.second.at) + " · " + IdeasLogic.headline(latest.second.text)
                all.size == 1 -> all[0].business.take(60) + " · " + Ideas.countryName(all[0].country) + " · " + IdeasActivity.freq(all[0].hours)
                else -> t("Бизнесов: ${all.size}", "Businesses: ${all.size}")
            }
            addView(text(context, sub, 14f, color = Palette.ON_ACCENT).apply {
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(6), 0, dp(14))
            })
            addView(text(context, if (all.isEmpty()) t("Настроить за минуту  →", "Set up in a minute  →") else t("Открыть сводки  →", "Open digests  →"),
                15f, bold = true, color = Palette.ACCENT).apply {
                background = roundBg(Palette.ON_ACCENT, 24f, this@LumenActivity)
                setPadding(dp(20), dp(12), dp(20), dp(12))
            }, LinearLayout.LayoutParams(-2, -2))
            contentDescription = t("Идеи для моего бизнеса", "Ideas for my business")
            // a single business opens right away, several open the list
            setOnClickListener { IdeasActivity.open(this@LumenActivity, all.singleOrNull()?.id.orEmpty()) }
        }
        c.add(box, 12)
    }

    /** Entry to the separate "My Telegram bots" section (it also has its own launcher icon). */
    private fun botsCard(c: Col) {
        val bots = Bots.list()
        val on = bots.count { it.enabled }
        val card = c.card {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val msg = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(ctx, t("🤖 Мои ТГ боты", "🤖 My Telegram bots"), Type.TITLE_M, bold = true))
                addView(text(ctx, when {
                    bots.isEmpty() -> t("ИИ напишет бота по описанию, телефон станет сервером", "AI writes a bot from your description, the phone is its server")
                    else -> t("Ботов: ${bots.size} · работают: $on", "Bots: ${bots.size} · running: $on")
                }, 13f, color = Palette.MUTED))
            }
            row.addView(msg, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(btn(ctx, t("Открыть", "Open"), style = BtnStyle.TONAL) { BotsActivity.open(ctx) })
            add(row, 0)
        }
        card.setOnClickListener { BotsActivity.open(this) }
    }

    private fun homeMenu(archived: Int) {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        items.add(t("Задать домен для наблюдения", "Set a domain to watch") to {
            startActivity(Intent(this, NewProjectActivity::class.java).putExtra("watch", true))
        })
        if (!Fresh.on) items.add(t("▶ Плеер YouTube", "▶ YouTube player") to { PlayerActivity.open(this) })
        if (showArchived || archived > 0) {
            items.add((if (showArchived) t("К проектам", "Projects") else t("Архив ($archived)", "Archive ($archived)")) to {
                showArchived = !showArchived
                render()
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
        if (!Fresh.on) items.add(t("🔍 Поиск по приложению", "🔍 Search the app") to { SearchActivity.open(this) })
        items.add(t("🗣 Переводы", "🗣 Translations") to { TransActivity.open(this) })
        items.add(t("✂ Откусить видео или аудио", "✂ Bite a video or audio") to { BiteActivity.open(this) })
        items.add(t("Восстановить из резервной копии…", "Restore from a backup…") to {
            @Suppress("DEPRECATION")
            startActivityForResult(AutoBackup.pickIntent(), REQ_RESTORE)
        })
        items.add(t("⚙ Задачи", "⚙ Tasks") + TaskHub.count(this).let { if (it > 0) " ($it)" else "" } to { TasksActivity.open(this) })
        if (!Fresh.on) items.add(t("Справка и о проекте", "Help and about") to { HelpActivity.open(this, "about") })
        items.add(t("Журнал и отчёт об ошибке", "Logs and bug report") to {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("logs", true))
        })
        Dlg(this).setTitle("Lumen").setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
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
        Dlg(this).setTitle(t("Сортировка проектов", "Sort projects"))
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
        Dlg(this).setTitle(p.name).setItems(items) { _, which ->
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
        if (step >= WizardSteps.keys.size) {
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

    /** New look: language, look, AI. Everything else has a sensible default and is asked where it is needed. */
    private fun renderFresh() {
        val c = Col(this)
        c.steps(step, WizardSteps.keys.size)
        when (WizardSteps.keys[step]) {
            "lang" -> {
                c.add(symBadge(this, "wand_stars", 72), 32).layoutParams = LinearLayout.LayoutParams(dp(72), dp(72)).apply { topMargin = dp(32) }
                c.add(text(this, t("Добро пожаловать в Lumen", "Welcome to Lumen"), 28f, bold = true).apply { heading() }, 20)
                c.p(t("Lumen находит, о чём говорят на YouTube, и помогает сделать своё видео.", "Lumen finds what people talk about on YouTube and helps you make your own video."), color = Palette.MUTED)
                c.spinner(t("Язык интерфейса", "Interface language"), listOf("ru" to "Русский", "en" to "English"), Settings.lang) { Settings.lang = it; render() }
                c.h2(t("Уже пользовались Lumen?", "Used Lumen before?"))
                c.item("settings_backup_restore", t("Восстановить из копии", "Restore from a backup"), t("Файл ${AutoBackup.FILE_NAME} в «Загрузки/Lumen»", "The file ${AutoBackup.FILE_NAME} in Downloads/Lumen")) {
                    @Suppress("DEPRECATION")
                    startActivityForResult(AutoBackup.pickIntent(), REQ_RESTORE)
                }
            }
            "look" -> {
                c.add(text(this, t("Как выглядит приложение", "How the app looks"), 28f, bold = true).apply { heading() }, 24)
                c.p(t("Нажмите — вид изменится сразу.", "Tap: the look changes right away."), color = Palette.MUTED)
                val pick = { v: String -> if (v != Settings.theme) { Settings.theme = v; recreate() } }
                for ((v, name, sym) in listOf(Triple("system", t("Как в системе", "Follow the system"), "mobile"), Triple("light", t("Светлая", "Light"), "light_mode"), Triple("dark", t("Тёмная", "Dark"), "dark_mode"))) {
                    val on = Settings.theme == v
                    c.item(sym, name, trail = if (on) Trail.Action("check", t("выбрано", "selected")) {} else Trail.None) { pick(v) }
                }
                c.spinner(t("Размер текста", "Text size"), listOf(85, 100, 115, 130, 150).map { it to "$it%" }, Settings.textScale) { Settings.textScale = it; recreate() }
            }
            else -> {
                c.add(text(this, t("Подключить ИИ", "Connect an AI"), 28f, bold = true).apply { heading() }, 24)
                c.p(t("ИИ пишет сводки, сценарии и идеи. Поиск, сбор видео и аналитика работают и без него.", "The AI writes digests, scripts and ideas. Search, collection and analytics work without it."), color = Palette.MUTED)
                c.item("bolt", t("Бесплатные ИИ", "Free AIs"), t("Часть работает без ключа", "Some work without a key")) { FreeAiActivity.open(this) }
                c.item("key", t("Свой ключ", "Your own key"), t("Gemini, OpenAI, Claude и другие. Хранится только на телефоне", "Gemini, OpenAI, Claude and others. Kept only on the phone")) {
                    startActivity(Intent(this, SettingsActivity::class.java).putExtra("ai", true))
                }
                c.muted(t("Можно пропустить и подключить позже: «Ещё» → «ИИ и промпты».", "You can skip this and connect later: More → AI and prompts."))
            }
        }
        val last = step == WizardSteps.keys.size - 1
        val foot = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
            if (step > 0) addView(btn(this@WizardActivity, t("Назад", "Back"), style = BtnStyle.TEXT) { step--; render() })
            addView(btn(this@WizardActivity, if (last) t("Начать", "Start") else t("Далее", "Next"), primary = true) { next() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        page("Lumen", c.root, back = false, footer = foot)
    }

    private fun nextButton(c: Col) = c.button(WizardSteps.nextLabel(step), true) { next() }

    private fun render() {
        step = step.coerceIn(0, WizardSteps.keys.size - 1)
        if (Fresh.on) return renderFresh()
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
                c.p(t("Нажмите на тему — она применится сразу.", "Tap a theme — it applies right away."))
                c.h2(t("Белая", "White"))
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
        // "none" is the plain white theme here: white whatever the system says
        val selected = Settings.style == key && (key != "none" || Settings.theme == "light")
        val prev = Palette.gradientPreview(key)
        val bg = if (prev != null) {
            android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, prev.first)
        } else {
            android.graphics.drawable.GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()) }
        }
        bg.cornerRadius = dp(16).toFloat()
        bg.setStroke(dp(if (selected) 3 else 1), if (selected) Palette.ACCENT else Palette.OUTLINE)
        val dark = prev?.second ?: false
        val onTile = if (dark) 0xFFFFFFFF.toInt() else 0xFF1D1B20.toInt()
        return text(this, (if (selected) "✓ " else "") + label, Type.BODY, bold = true, color = onTile).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            minHeight = dp(88)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = ripple(this@WizardActivity, bg, onTile)
            isClickable = true
            contentDescription = label
            setOnClickListener {
                if (!selected) {
                    Settings.style = key
                    if (key == "none") Settings.theme = "light"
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

    /** The new look asks only what has no good default. */
    val keys get() = if (Fresh.on) listOf("lang", "look", "ai") else KEYS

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

    /** New look: one field for a topic or a link; what a link offers appears when it is pasted. */
    private fun renderFresh() {
        val c = Col(this)
        if (watch) c.p(t("Lumen будет проверять новые видео каждые ${Settings.defaultMonitorHours} ч и пришлёт уведомление.",
            "Lumen will check for new videos every ${Settings.defaultMonitorHours} h and notify you."), color = Palette.MUTED)
        val input = c.edit(if (watch) t("За какой темой следить", "Topic to watch") else t("Тема или ссылка", "Topic or link"), phrase)
        val link = !watch && YtLink.classify(phrase).type != "unknown"
        input.addTextChangedListener(SimpleWatcher {
            phrase = it
            // the form changes only when the text becomes a link or stops being one
            if (!watch && (YtLink.classify(it).type != "unknown") != link) input.post {
                val at = input.selectionStart
                focusAt = at
                render()
            }
        })
        if (focusAt >= 0) {
            input.requestFocus()
            input.setSelection(focusAt.coerceAtMost(phrase.length))
            focusAt = -1
        }
        if (!watch && phrase.isBlank()) c.muted(t("Слово, фраза или ссылка YouTube: видео, канал, плейлист.", "A word, a phrase or a YouTube link: video, channel, playlist."))
        if (link) {
            c.h2(t("Что сделать со ссылкой", "What to do with the link"))
            c.item("analytics", t("Полный анализ", "Full analysis"), t("Видео, канал, комментарии и похожие ролики", "The video, the channel, the comments and similar videos")) { byLink("") }
            if (YtLink.classify(phrase).type == "video") c.item("palette", t("Стиль видео", "Video style"), t("Монтаж, темп, обложка. Тратит токены ИИ", "Editing, pace, thumbnail. Uses AI tokens")) { byLink("style") }
            page(t("Новый проект", "New project"), c.root, fab = t("Анализировать", "Analyse") to { byLink("") }, keepScroll = true)
            return
        }
        c.row(
            btn(this, t("🔎 Как ищут люди", "🔎 How people search"), style = BtnStyle.TONAL) { suggest() },
            btn(this, t("✨ Уточнить с ИИ", "✨ Refine with AI"), style = BtnStyle.TONAL) { refine() }
        )
        if (busy) c.working(t("ИИ думает…", "AI is thinking…"))
        if (suggestions.isNotEmpty()) {
            c.h2(t("Добавить запросы из поиска YouTube", "Add queries from YouTube search"))
            suggestions.forEach { q -> c.check(q, q in chosen) { on -> if (on) chosen.add(q) else chosen.remove(q) } }
        }
        for ((name, desc, queries) in domains) {
            c.h2(name)
            c.muted(desc)
            queries.forEach { q -> c.check(q, q in chosen) { on -> domain = name; if (on) chosen.add(q) else chosen.remove(q) } }
        }
        if (watch) {
            c.h2(t("Наблюдение", "Watching"))
            c.check(t("Только видео по теме (отбирает ИИ, без него — по словам)", "Only videos on the topic (AI picks them, without it — by words)"), aiFilter) { aiFilter = it }
            c.check(t("Искать на всех языках", "Search in all languages"), anyLang) { anyLang = it; render() }
            if (!anyLang) {
                c.spinner(t("Страна поиска", "Search country"), Regions.places, filters.place) { filters.place = it }
                c.spinner(t("Язык видео", "Language of videos"), Regions.languages, filters.origLang) { filters.origLang = it }
            }
        }
        c.section(t("🔎 Ещё запросы", "🔎 More queries"), if (extraText.isBlank()) t("Необязательно, по одному в строке", "Optional, one per line") else extraText.trim().replace("\n", ", "), extraOpen, { extraOpen = it; render() }) {
            edit(t("По одному в строке", "One per line"), extraText, multiline = true).addTextChangedListener(SimpleWatcher { extraText = it })
        }
        c.section(t("🎚 Фильтры поиска", "🎚 Search filters"), filtersSummary(filters), filtersOpen, { filtersOpen = it; render() }) { filtersEditor(filters, regions = !watch) }
        page(if (watch) t("Наблюдение", "Watch") else t("Новый проект", "New project"), c.root, keepScroll = true,
            fab = (if (watch) t("Начать наблюдение", "Start watching") else t("Создать и искать", "Create and search")) to { create() })
    }

    private var focusAt = -1
    private var extraOpen = false

    private fun byLink(mode: String) {
        if (QuickAnalysis.start(this, phrase, mode)) finish()
    }

    private fun suggest() {
        if (phrase.isBlank()) return toast(t("Введите фразу", "Enter a phrase"))
        Lumen.async({ RecEngine.suggestions(phrase.trim()) }, ::err) { list ->
            suggestions = list
            render()
        }
    }

    private fun refine() {
        if (phrase.isBlank()) return toast(t("Введите фразу", "Enter a phrase"))
        if (Provider.active() == null) return confirm(t("AI не подключён", "AI not connected"), t("Подключить API-ключ сейчас?", "Connect an API key now?")) {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("ai", true))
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

    private fun create() {
        if (phrase.isBlank()) return toast(t("Введите фразу", "Enter a phrase"))
        val qs = (chosen + extraText.lines().map { it.trim() }.filter { it.isNotEmpty() }).toMutableList()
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

    private fun render() {
        if (Fresh.on) return renderFresh()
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
                c.spinner(t("Страна поиска (необязательно)", "Search country (optional)"), Regions.places, filters.place) { filters.place = it }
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
        page(
            if (watch) t("Наблюдение", "Watch") else t("Новый проект", "New project"), c.root,
            fab = (if (watch) t("Начать наблюдение", "Start watching") else t("Создать и искать", "Create and search")) to { create() }
        )
    }
}

/** Focused collections open their own result screen, everything else the project. */
fun android.app.Activity.openProjectScreen(p: Project) {
    if (p.quickMode == "harvest") HarvestActivity.open(this, p.id) else startActivity(Intent(this, ProjectActivity::class.java).putExtra("id", p.id))
}
