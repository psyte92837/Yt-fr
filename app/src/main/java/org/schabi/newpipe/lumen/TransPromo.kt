/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.view.Gravity
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** Editable prompt of the texts for publishing (added to [Prompts.defaults]). */
val TRANS_PROMPTS = linkedMapOf(TransPromoUi.TASK to TPromo.PROMPT, TransJobs.TASK to JobLogic.PROMPT)

/** Texts for publishing a finished translation: several titles and descriptions, tags, hashtags, words for the cover. */
data class TPromo(val titles: List<String>, val descriptions: List<String>, val tags: List<String>, val hashtags: List<String>, val covers: List<String>, val comment: String) {
    fun json(): String = JSONObject().put("titles", JSONArray(titles)).put("descriptions", JSONArray(descriptions)).put("tags", JSONArray(tags)).put("hashtags", JSONArray(hashtags))
        .put("covers", JSONArray(covers)).put("comment", comment).toString()

    val tagLine get() = tags.joinToString(", ")
    val hashLine get() = hashtags.joinToString(" ")

    /** Description [n] as it goes to YouTube: hashtags in the last line, unless it has them already. */
    fun description(n: Int): String = descriptions.getOrNull(n).orEmpty().let { d -> if (hashtags.isEmpty() || hashtags.any { d.contains(it, ignoreCase = true) }) d else d + "\n\n" + hashLine }

    fun all(): String = listOfNotNull(titles.firstOrNull(), description(0).ifBlank { null }, tagLine.ifBlank { null }).joinToString("\n\n")

    companion object {
        /** Limits of YouTube. */
        const val TITLE = 100
        const val DESCRIPTION = 5000
        const val TAGS = 500

        /** Reads and tidies an answer; null when it has neither titles nor descriptions. */
        fun from(s: String): TPromo? = runCatching {
            val o = JSONObject(JsonText.firstObject(s) ?: return null)
            fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it).trim() } }.orEmpty().filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
            val titles = list("titles").map { cut(it, TITLE) }
            val descriptions = list("descriptions").map { cut(it, DESCRIPTION) }
            if (titles.isEmpty() && descriptions.isEmpty()) return null
            var left = TAGS
            val tags = list("tags").map { it.trimStart('#').replace(',', ' ').trim() }.filter { it.isNotEmpty() }.takeWhile { left -= it.length + 2; left >= 0 }
            val hash = list("hashtags").map { "#" + it.trimStart('#').replace(Regex("""[^\p{L}\p{N}_]"""), "") }.filter { it.length > 1 }.distinctBy { it.lowercase() }.take(5)
            TPromo(titles, descriptions, tags, hash, list("covers"), o.optString("comment").trim())
        }.getOrNull()

        /** [s] within [max] characters, cut at a space. */
        private fun cut(s: String, max: Int): String = if (s.length <= max) s else s.take(max - 1).let { x -> x.substringBeforeLast(' ', x).ifEmpty { x } }.trimEnd(',', '.', ' ', '-', ':') + "…"

        const val PROMPT = "Придумай тексты для публикации видео на YouTube. Это закадровый перевод чужого ролика.\n" +
            "Пиши на языке: {lang}. Всё, кроме имён и ссылок, на этом языке.\n\n{data}\n\n" +
            "Правила:\n" +
            "- titles: 7 разных названий до 90 символов. Разные приёмы: прямой ответ на запрос, вопрос, польза, интрига, цифра или имя гостя. Главные слова запроса ближе к началу. Без капса и без обещаний, которых в ролике нет.\n" +
            "- descriptions: 3 разных описания. Первое короткое, 2–3 предложения. Второе среднее: о чём ролик и что зритель узнает, списком. Третье полное, 900–1500 символов: ключевые слова в первых двух строках, " +
            "содержание, а если ниже есть текст ролика с временем, то и 4–10 таймкодов (первый 0:00, времена только из текста). В каждом описании в конце строка об источнике: автор, название и ссылка на оригинал.\n" +
            "- tags: 15–25 поисковых тегов, вместе до 480 символов: от точных фраз к общим, с частыми вариантами написания имён.\n" +
            "- hashtags: 3–5 хэштегов со знаком #.\n" +
            "- covers: 4 коротких текста на обложку, 2–5 слов.\n" +
            "- comment: один комментарий для закрепления, с вопросом к зрителям.\n" +
            "- Факты, имена и цифры бери только из данных ниже, ничего не выдумывай.\n" +
            "{wish}\n" +
            "Верни строго JSON: {\"titles\":[\"...\"],\"descriptions\":[\"...\"],\"tags\":[\"...\"],\"hashtags\":[\"#...\"],\"covers\":[\"...\"],\"comment\":\"...\"}"

        /** What the AI is told about the video. [subs] are taken evenly over the whole video when there are too many. */
        fun data(head: String, m: TMeta?, url: String, durMs: Long, subs: List<TSub>, maxText: Int = 14_000): String = buildString {
            append("ДАННЫЕ О РОЛИКЕ\n")
            if (m != null) append("Название оригинала: ").append(m.title).append("\nАвтор: ").append(m.channel).append('\n')
            if (m == null || head != m.title) append("Тема этого куска: ").append(head).append('\n')
            append("Ссылка на оригинал: ").append(url).append('\n')
            if (durMs > 0) append("Длительность: ").append(StudioCuts.stamp(durMs / 1000 * 1000)).append(if (durMs <= 180_000) " (подойдёт для Shorts)" else "").append('\n')
            if (m != null) {
                if (m.tags.isNotEmpty()) append("Теги оригинала: ").append(m.tags.joinToString(", ").take(600)).append('\n')
                if (m.about.isNotBlank()) append("Описание оригинала:\n").append(TransFile.plain(m.about).trim().take(2500)).append('\n')
            }
            if (subs.isNotEmpty()) {
                append("\nТЕКСТ РОЛИКА В ПЕРЕВОДЕ (время от начала файла):\n")
                val lines = subs.map { StudioCuts.stamp(it.fromMs / 1000 * 1000) + " " + it.text }
                val total = lines.sumOf { it.length + 1 }
                val step = if (total <= maxText) 1.0 else total / maxText.toDouble()
                var k = 0.0
                while (k < lines.size) { append(lines[k.toInt()]).append('\n'); k += step }
            }
        }

        fun prompt(template: String, lang: String, data: String, wish: String): String =
            // the texts of the video go in last: braces in them are not fields of the template
            template.replace("{lang}", lang).replace("{wish}", if (wish.isBlank()) "" else "- Пожелание автора: " + wish.trim().take(500)).replace("{data}", data)
    }
}

/** The sheet "Title and description": asks Gemini and shows the variants, every one is copied by a tap. */
object TransPromoUi {
    const val TASK = "trans_promo"
    private val LANGS = listOf("ru", "en", "kk", "uk", "es", "de", "fr", "pt", "it", "tr", "ar", "hi", "zh", "ja", "ko")

    private fun name(code: String, inRu: Boolean = I18n.ru) = java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.forLanguageTag(if (inRu) "ru" else "en")).replaceFirstChar { it.uppercase() }
    private fun key(w: TransDb.Work) = "transpromo:${w.id}"

    private fun make(a: LumenBase, w: TransDb.Work, lang: String, wish: String, onEnd: (Throwable?) -> Unit) {
        // the key of Gemini when there is one, otherwise the AI chosen in the settings
        val p = if (Llm.geminiKey() != null) Provider.GEMINI else Provider.active() ?: return a.confirm(t("Нужен ключ Gemini", "A Gemini key is needed"),
            t("Его можно получить бесплатно. Откройте настройки ИИ и вставьте ключ.", "It is free to get. Open the AI settings and paste the key."), t("Настройки ИИ", "AI settings")) {
            a.startActivity(android.content.Intent(a, SettingsActivity::class.java).putExtra("ai", true))
        }
        val key = key(w)
        if (BgTasks.has(key)) return
        BgTasks.run(a.applicationContext, key, t("Название и описание: ", "Title and description: ") + w.head.take(40), TransActivity.intent(a, TransActivity.GALLERY), { _ ->
            val full = TransDb.work(w.id) ?: error(t("Этого перевода уже нет", "This translation is gone"))
            BgTasks.progress(key, t("Собираю данные о ролике…", "Collecting the data of the video…"))
            val meta = TransDb.meta(w.vid) ?: runCatching { DubJob.meta(w) }.onFailure { L.w("trans", "meta: ${it.message}") }.getOrNull()
            val text = TPromo.prompt(Prompts.get(TASK), name(lang, inRu = true), TPromo.data(full.head, meta, TransFacts.link(w.vid, full.cuts.firstOrNull()?.fromMs ?: 0), full.durMs, TransSubs.from(full.subs)), wish)
            BgTasks.progress(key, t("ИИ придумывает варианты…", "The AI is writing the variants…"))
            val got = LlmJson.call(p, p.smartModel, "Ты опытный редактор YouTube-канала. Отвечаешь только JSON.", text, TASK, "", 8_000, { TPromo.from(it) }).value
            TransDb.setPromo(w.id, lang, got)
        }, { onEnd(it) }) { onEnd(null) }
    }

    fun open(a: LumenBase, w: TransDb.Work) {
        var alive = true
        a.bottomSheet(t("Название и описание", "Title and description"), onDismiss = { alive = false }) { _ ->
            muted(w.head)
            val out = Col(ctx, 0)
            var lang = (Lumen.prefs.getString("trans_promo_lang", "") ?: "").ifEmpty { w.opt.target }
            lateinit var show: () -> Unit
            spinner(t("Язык текстов", "Language of the texts"), (LANGS + lang).distinct().map { it to name(it) }, lang) {
                if (it != lang) { lang = it; Lumen.prefs.edit().putString("trans_promo_lang", it).apply(); show() }
            }
            val wish = edit(t("Пожелания, если есть: для Shorts, строже, с юмором…", "Wishes, if any: for Shorts, stricter, with humour…"))
            fun start() = make(a, w, lang, wish.text.toString()) { e ->
                if (e != null && e !is java.util.concurrent.CancellationException) a.toast(t("Не получилось: ", "Failed: ") + NetWait.reason(e))
                if (alive && !a.isDestroyed) show() else if (e == null && !a.isDestroyed) a.snack(t("Название и описание готовы", "The title and the description are ready"), t("Открыть", "Open")) { open(a, w) }
            }.also { show() }
            show = {
                val want = lang
                out.clear()
                if (BgTasks.has(key(w))) out.working(t("ИИ придумывает варианты…", "The AI is writing the variants…"))
                else Lumen.async({ TransDb.promo(w.id, want) }, { a.err(it) }) { x ->
                    if (!alive || a.isDestroyed || want != lang || BgTasks.has(key(w))) return@async
                    out.clear()
                    if (x == null) {
                        out.button(t("Придумать", "Write"), primary = true) { start() }
                        out.muted(t("Данные о ролике и текст перевода уйдут в ИИ.", "The data of the video and the text of the translation go to the AI."))
                    } else result(a, out, x) { start() }
                }
            }
            add(out.root, 8)
            show()
        }
    }

    private fun result(a: LumenBase, c: Col, x: TPromo, again: () -> Unit) = with(c) {
        fun copy(s: String) = TransUi.copy(a, s)
        /** The text itself and a button under the thumb; a tap on the text copies it too. */
        fun block(s: String, note: String = "") = add(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(14), ctx.dp(10), ctx.dp(8), ctx.dp(2))
            background = ripple(ctx, roundBg(Palette.CARD, 14f, ctx), Palette.ON_SURFACE)
            addView(text(ctx, s, 15f))
            addView(LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text(ctx, note, 12f, color = Palette.MUTED), LinearLayout.LayoutParams(0, -2, 1f))
                addView(btn(ctx, t("Копировать", "Copy"), style = BtnStyle.TEXT) { copy(s) })
            })
            setOnClickListener { copy(s) }
        }, 8)
        row(btn(ctx, t("Копировать набор", "Copy a set"), primary = true) { copy(x.all()) }, btn(ctx, t("Другие варианты", "Other variants"), style = BtnStyle.TONAL) { again() })
        muted(t("Набор — первое название, первое описание и теги.", "A set is the first title, the first description and the tags."))
        if (x.titles.isNotEmpty()) h2(t("Названия", "Titles"))
        for (s in x.titles) block(s, t("${s.length} из ${TPromo.TITLE}", "${s.length} of ${TPromo.TITLE}"))
        if (x.descriptions.isNotEmpty()) h2(t("Описания", "Descriptions"))
        for (i in x.descriptions.indices) x.description(i).let { block(it, t("Символов: ", "Characters: ") + it.length) }
        if (x.tags.isNotEmpty()) { h2(t("Теги", "Tags")); block(x.tagLine, t("${x.tagLine.length} из ${TPromo.TAGS}", "${x.tagLine.length} of ${TPromo.TAGS}")) }
        if (x.hashtags.isNotEmpty()) { h2(t("Хэштеги", "Hashtags")); block(x.hashLine) }
        if (x.covers.isNotEmpty()) { h2(t("Текст на обложку", "Text for the cover")); for (s in x.covers) block(s) }
        if (x.comment.isNotEmpty()) { h2(t("Комментарий для закрепления", "Comment to pin")); block(x.comment) }
    }
}
