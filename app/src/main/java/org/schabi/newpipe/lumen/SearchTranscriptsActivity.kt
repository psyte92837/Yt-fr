/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import org.json.JSONObject

/**
 * "🔎 Search → transcripts" (home screen button, app search): a word or phrase with the player's filters (date, views,
 * comments, length, Shorts, order), an optional AI filter (topic, criteria, own words) and how many videos; in the background the search runs, then every found video's
 * title, link, channel, length, date, views, likes, transcript and description go into one file in Downloads/Lumen.
 */
class SearchTranscriptsActivity : LumenBase() {
    companion object {
        fun open(ctx: Context, query: String = "") = ctx.startActivity(Intent(ctx, SearchTranscriptsActivity::class.java)
            .putExtra("q", query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private var query = ""
    private val watch: () -> Unit = { render() }

    private var filter: PFilter
        get() = PFilter.from(runCatching { JSONObject(Lumen.prefs.getString("st_filter", "{}") ?: "{}") }.getOrNull())
        set(v) = Lumen.prefs.edit().putString("st_filter", v.toJson().toString()).apply()
    private var count: Int
        get() = Lumen.prefs.getInt("st_count", 25)
        set(v) = Lumen.prefs.edit().putInt("st_count", v).apply()
    private val subLang get() = Lumen.prefs.getString("pl_sub_lang", "auto").orEmpty()
    private val timecodes get() = Lumen.prefs.getBoolean("vt_timecodes", true)
    private val md get() = Lumen.prefs.getBoolean("pl_md", false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        query = intent.getStringExtra("q")?.takeIf { it.isNotBlank() } ?: Lumen.prefs.getString("st_query", "").orEmpty()
        render()
    }

    override fun onStart() {
        super.onStart()
        BgTasks.watchers += watch
        render()
    }

    override fun onStop() {
        BgTasks.watchers -= watch
        super.onStop()
    }

    private fun render() {
        val c = Col(this)
        val f = filter
        c.card {
            add(label(ctx, t("🔎 Поиск → расшифровки в файл", "🔎 Search → transcripts to a file"), Type.TITLE_M, bold = true), 0)
            muted(t("Слово или фраза, фильтры — и Lumen в фоне найдёт видео на YouTube и соберёт расшифровки всех найденных в один файл " +
                "(название, ссылка, канал, длина, дата, просмотры, лайки, расшифровка, описание) в «Загрузки/Lumen».",
                "A word or phrase and filters — Lumen searches YouTube in the background and puts the transcripts of every found video into one file " +
                "(title, link, channel, length, date, views, likes, transcript, description) in Downloads/Lumen."))
            val e = edit(t("Что искать", "What to search"), query) { go() } as EditText
            e.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty() }
            })
        }
        c.card {
            add(text(ctx, t("Фильтры", "Filters"), Type.TITLE_M, bold = true), 0)
            val now = System.currentTimeMillis()
            spinner(t("Дата публикации", "Upload date"), listOf("any" to t("Любая", "Any"), "today" to t("Сегодня", "Today"), "week" to t("Неделя", "Week"),
                "month" to t("Месяц", "Month"), "year" to t("Год", "Year")) + PlayerCore.years(now).map { "y$it" to it.toString() }, f.period) { filter = filter.copy(period = it); render() }
            spinner(t("Просмотров не меньше", "At least views"), listOf(0L to t("Любое", "Any")) + PlayerCore.VIEWS.map { it to Fmt.num(it) }, f.views) { filter = filter.copy(views = it); render() }
            spinner(t("Длина", "Length"), listOf("any" to t("Любая", "Any"), "short" to t("< 4 мин", "< 4 min"), "medium" to t("4–20 мин", "4–20 min"),
                "long" to t("> 20 мин", "> 20 min")), f.length) { filter = filter.copy(length = it); render() }
            spinner("Shorts", listOf("any" to t("Все", "All"), "no" to t("Без Shorts", "No Shorts"), "only" to t("Только Shorts", "Shorts only")), f.shorts) { filter = filter.copy(shorts = it); render() }
            spinner(t("Комментариев не меньше (медленнее)", "At least comments (slower)"), listOf(0 to t("Любое", "Any")) + PlayerCore.COMMENTS.map { it to Fmt.num(it.toLong()) }, f.comments) { filter = filter.copy(comments = it); render() }
            spinner(t("Порядок в файле", "Order in the file"), listOf("relevance" to t("Как в поиске", "As in search"), "date" to t("Сначала новые", "Newest first"),
                "views" to t("Сначала популярные", "Most viewed first")), f.sort) { filter = filter.copy(sort = it); render() }
            spinner(t("Сколько видео", "How many videos"), LinkList.COUNTS.map { it to it.toString() }, count.takeIf { it in LinkList.COUNTS } ?: 25) { count = it; render() }
            if (PlayerCore.active(f) > 0) button(t("↺ Сбросить фильтры", "↺ Reset the filters"), style = BtnStyle.TEXT) { filter = PFilter(); render() }
        }
        c.card {
            add(label(ctx, t("🧠 ИИ-фильтр", "🧠 AI filter"), Type.TITLE_M, bold = true), 0)
            muted(t("ИИ уберёт из найденного видео не по теме и не по критериям, а Lumen доберёт поиском до нужного числа. Отброшенное с причинами — в конце файла.",
                "The AI removes found videos off the topic or criteria, and Lumen searches on to the asked number. The dropped ones with reasons go to the end of the file."))
            if (PlayerCore.aiOn(f) && !PlayerAi.ready()) {
                add(label(ctx, t("⚠ Нужен ИИ: подключите провайдера в Настройках → AI (подойдут и бесплатные).",
                    "⚠ Needs an AI: connect a provider in Settings → AI (free ones work too)."), 13f, color = Palette.WARN), 8)
                add(btn(ctx, t("Подключить ИИ", "Connect an AI"), style = BtnStyle.TONAL) {
                    startActivity(Intent(ctx, SettingsActivity::class.java).putExtra("ai", true))
                }, 4)
            }
            add(text(ctx, t("Тема", "Topic"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
            add(chipRow(ctx, PlayerCore.DOMAINS.map { d ->
                chip(ctx, d.emoji + " " + t(d.ru, d.en), d.id == f.domain) { filter = filter.copy(domain = if (filter.domain == d.id) "" else d.id); render() }
            }, collapseAfter = 99), 4)
            add(text(ctx, t("Критерии (можно несколько)", "Criteria (several allowed)"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
            add(chipRow(ctx, PlayerCore.RULES.map { r ->
                chip(ctx, r.emoji + " " + t(r.ru, r.en), r.id in f.rules) {
                    val now = filter.rules.toMutableSet()
                    if (!now.add(r.id)) now.remove(r.id)
                    filter = filter.copy(rules = PlayerCore.RULES.map { it.id }.filter { it in now })
                    render()
                }
            }, collapseAfter = 99), 4)
            add(text(ctx, t("Своими словами", "In your own words"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
            val own = add(edt(ctx, t("Например: только разборы с практикой, без новостей и реакций", "E.g. only walkthroughs with practice, no news or reactions"),
                f.custom, multiline = true), 4) as EditText
            own.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { filter = filter.copy(custom = s?.toString().orEmpty().take(400)) }
            })
            val projects = runCatching { Store.projects().filter { !it.archived && it.phrase.isNotBlank() }.take(8) }.getOrDefault(emptyList())
            if (projects.isNotEmpty()) {
                add(text(ctx, t("Тема моего проекта", "My project's topic"), Type.LABEL, bold = true, color = Palette.MUTED), 12)
                add(chipScroller(ctx, projects.map { p ->
                    chip(ctx, "📁 " + p.name.ifBlank { p.phrase }.take(30)) { own.setText(p.phrase + if (p.domain.isNotBlank()) " — " + p.domain.take(200) else "") }
                }), 4)
            }
            if (PlayerCore.aiOn(f)) button(t("Выключить ИИ-фильтр", "Turn the AI filter off"), style = BtnStyle.TEXT) {
                filter = filter.copy(domain = "", rules = emptyList(), custom = ""); render()
            }
        }
        c.card {
            add(text(ctx, t("Файл", "File"), Type.TITLE_M, bold = true), 0)
            add(choiceChips(ctx, listOf("auto" to t("Язык видео", "Video's language"), "ru" to "RU", "en" to "EN", "app" to t("Язык приложения", "App language")),
                subLang) { Lumen.prefs.edit().putString("pl_sub_lang", it).apply() }, 4)
            add(choiceChips(ctx, listOf(true to t("С таймкодами", "With timecodes"), false to t("Без таймкодов", "No timecodes")), timecodes) {
                Lumen.prefs.edit().putBoolean("vt_timecodes", it).apply()
            }, 4)
            add(choiceChips(ctx, listOf(false to "TXT", true to "Markdown"), md) { Lumen.prefs.edit().putBoolean("pl_md", it).apply() }, 4)
        }
        if (TranscriptsJob.running) c.card {
            add(label(ctx, t("⏳ Идёт в фоне", "⏳ Running in the background"), Type.TITLE_M, bold = true), 0)
            muted(TranscriptsJob.status.ifBlank { t("Начинаю…", "Starting…") })
            muted(t("Экран можно закрыть: по готовности придёт уведомление.", "You may close the screen: a notification comes when it is ready."))
            button(t("■ Остановить", "■ Stop"), style = BtnStyle.TEXT) { TranscriptsJob.stop() }
        } else c.button(t("🔎 Найти и собрать расшифровки", "🔎 Search and collect transcripts"), style = BtnStyle.FILLED) { go() }
        TranscriptsJob.last?.takeIf { TranscriptsJob.lastFind }?.let { r ->
            c.card {
                add(label(ctx, t("✓ Готово: ${r.count} видео, с расшифровкой ${r.withText}", "✓ Done: ${r.count} videos, with transcript ${r.withText}"), Type.TITLE_M, bold = true), 0)
                muted(if (r.savedAs.isNotBlank()) t("Сохранено: ", "Saved: ") + r.savedAs else t("Файл в Lumen (в «Загрузки» не сохранился)", "The file is in Lumen (not saved to Downloads)"))
                row(
                    btn(ctx, t("↗ Поделиться", "↗ Share"), style = BtnStyle.FILLED) {
                        runCatching { ReportKit.share(this@SearchTranscriptsActivity, r.file, false, t("Расшифровки YouTube", "YouTube transcripts"), "text/plain") }.onFailure { err(it) }
                    },
                    btn(ctx, t("📂 Открыть", "📂 Open"), style = BtnStyle.TONAL) {
                        TranscriptsJob.view(this@SearchTranscriptsActivity, r.file)?.let { runCatching { startActivity(it) }.onFailure { err(it) } }
                    }
                )
                button(t("📋 Показать", "📋 Show"), style = BtnStyle.TEXT) { showText(r.file.name, runCatching { r.file.readText() }.getOrDefault("")) }
                if (r.dropped.isNotEmpty()) muted(t("🧠 ИИ отбросил: ${r.dropped.size} (список в конце файла)", "🧠 AI dropped: ${r.dropped.size} (listed at the end of the file)"))
                if (r.failed.isNotEmpty()) {
                    add(text(ctx, t("Без расшифровки: ${r.failed.size}", "Without transcript: ${r.failed.size}"), 14f, bold = true), 8)
                    add(text(ctx, r.failed.take(100).joinToString("\n"), 12f, color = Palette.MUTED).apply { setTextIsSelectable(true) }, 2)
                }
            }
        }
        page(t("🔎 Поиск → расшифровки", "🔎 Search → transcripts"), c.root, keepScroll = true)
    }

    private fun go() {
        val q = query.trim()
        if (q.isBlank()) return toast(t("Введите, что искать", "Type what to search"))
        if (TranscriptsJob.running) return toast(t("Сбор уже идёт — дождитесь уведомления", "Collection is already running — wait for the notification"))
        if (PlayerCore.aiOn(filter) && !PlayerAi.ready()) return toast(t("Для ИИ-фильтра подключите ИИ в Настройках или выключите фильтр", "Connect an AI in Settings for the AI filter, or turn the filter off"))
        Lumen.prefs.edit().putString("st_query", q).apply()
        TranscriptsJob.start(this, emptyList(), TranscriptFetch.want(subLang), timecodes, md, TranscriptsJob.Find(q, filter, count))
        toast(t("Ищу и собираю в фоне. Экран можно закрыть — придёт уведомление", "Searching and collecting in the background. You may close the screen — a notification will come"))
        render()
    }
}
