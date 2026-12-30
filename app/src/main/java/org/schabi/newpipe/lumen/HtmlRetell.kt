/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Intent
import android.os.Bundle

/**
 * "Retelling in an animation": Gemini watches a YouTube video and retells its point as an HTML5 animation of
 * [HtmlShow.PROTOCOL]. The first one becomes the template of a new series; a retelling into a series with a template keeps
 * its heroes (the story is written first, the template is then edited, see [HtmlEdit]). Pure, tested.
 */
object HtmlRetell {
    /** A look of the retelling: id, Russian and English names, what Gemini is asked for. */
    class Style(val id: String, val ru: String, val en: String, val ask: String) {
        val name: String get() = t(ru, en)
    }

    val STYLES = listOf(
        Style("motion", "🎬 Современный моушн", "🎬 Modern motion",
            "Современный моушн-дизайн, как в дорогом монтаже: плоские персонажи с характером, кинетическая типографика, смелая палитра из 3–4 цветов, " +
                "резкие и плавные переходы (match cut, вытеснение, наезд через объект), камера с наездами и параллаксом, каждые 1–2 секунды новое движение."),
        Style("explainer", "🧠 Объяснялка", "🧠 Explainer",
            "Научно-популярная объяснялка в стиле Kurzgesagt: милый ведущий персонаж, простые схемы, инфографика, которая собирается на глазах, " +
                "цифры крупно, сравнения в масштабе, мягкие градиенты и свечение."),
        Style("story", "📖 Мультфильм", "📖 Cartoon",
            "Короткий мультфильм: 2–3 персонажа с яркими силуэтами разыгрывают суть видео как историю, с мимикой, жестами и диалогом, " +
                "фон с несколькими планами, свет и тени, кинематографичная камера."),
        Style("comic", "😂 С юмором", "😂 Funny",
            "С юмором: преувеличенная мимика и позы, комичные паузы, неожиданные сравнения, наклейки и звуковые надписи в духе комикса, " +
                "но факты видео не искажай."),
        Style("news", "📰 Новостной разбор", "📰 News breakdown",
            "Динамичный новостной разбор: карточки фактов, цифры и даты крупно, таймлайн, карты и схемы, ведущий-персонаж реагирует на каждый факт, " +
                "строгая палитра с одним акцентным цветом."),
        Style("minimal", "◻ Минимализм", "◻ Minimal",
            "Минималистичный моушн: одна-две фигуры-персонажа из простых форм, много воздуха, точная типографика, " +
                "ритмичные переходы под смысл фраз, два цвета и акцент.")
    )

    fun style(id: String): Style = STYLES.firstOrNull { it.id == id } ?: STYLES.first()

    private val LINK = Regex("https?://(?:www\\.|m\\.|music\\.)?(?:youtube\\.com|youtu\\.be)/\\S+", RegexOption.IGNORE_CASE)

    /** The YouTube link in a shared [text] in its plain form, or null. */
    fun link(text: String?): String? {
        val raw = LINK.find(text.orEmpty())?.value?.trimEnd('.', ',', ')', ']', '»', '"') ?: return null
        val id = YtQuery.videoIdFromUrl(raw) ?: return null
        return "https://www.youtube.com/watch?v=$id"
    }

    private const val WATCH = "Посмотри видео по ссылке целиком: картинку, речь и надписи. Для себя выдели главную мысль, 3–6 ключевых моментов в их порядке, " +
        "имена, цифры и факты, которые там прозвучали. Пересказывай только то, что есть в видео: ничего не придумывай и не спорь с ним. " +
        "Текст диктора — пересказ своими словами, живо и коротко, с крючком в первой фразе, а не перевод речи по кусочкам."

    private fun task(style: Style, wish: String, seconds: Int, lang: String, aspect: StudioAspect): String = buildString {
        append("Стиль: ").append(style.ask).append('\n')
        if (wish.isNotBlank()) append("Пожелания автора (главное): ").append(wish.trim()).append('\n')
        append("Кадр ").append(aspect.label).append(", для просмотра на телефоне; длина около ").append(seconds).append(" секунд, текста диктора — примерно ")
            .append((seconds * HtmlShow.WORDS_PER_SEC).toInt()).append(" слов.\n")
        append("Язык речи и надписей: ").append(lang).append(".\n")
    }

    /** A new animation of the video: it becomes the template of a series. */
    fun newBrief(style: Style, wish: String, seconds: Int, lang: String, aspect: StudioAspect): String = HtmlShow.protocolFor(aspect) +
        "\n\nЗАДАНИЕ. Перескажи суть видео по ссылке в анимации. " + WATCH + "\n" +
        "Разработай: персонажей (разный силуэт, цвет и характер, у каждого свой предмет или жест; по ним узнают серию, они будут и в следующих роликах), " +
        "место и стиль, раскадровку по сценам и движения: персонажи действуют и реагируют, графика и надписи раскрывают факты, а не повторяют речь. " +
        "Персонажей и их части рисуй отдельными функциями и группами с понятными именами — по ним потом сделают новые выпуски.\n" +
        task(style, wish, seconds, lang, aspect)

    /** What Gemini says about the video before a template of a series is edited for it. */
    fun storyBrief(heroes: List<String>, style: Style, wish: String, seconds: Int, lang: String): String =
        "ЗАДАНИЕ. " + WATCH + "\nНапиши по нему сценарий ролика той же длины для анимированной серии" +
            (if (heroes.isEmpty()) "" else " с героями: " + heroes.joinToString(", ")) + ". Герои серии разыгрывают суть видео: кто что делает и говорит в каждой сцене.\n" +
            "Длина около $seconds секунд, текста диктора — примерно ${(seconds * HtmlShow.WORDS_PER_SEC).toInt()} слов. Язык речи и надписей: $lang.\n" +
            "Стиль: ${style.ask}\n" + (if (wish.isBlank()) "" else "Пожелания автора (главное): ${wish.trim()}\n") +
            "Ответ — обычным текстом, без кода: первой строкой короткое название ролика, дальше 4–8 сцен: секунды, что в кадре (действия героев, предметы, графика, надписи), реплика."

    /** A page too small for characters and scenes (a light model drew a few boxes). */
    fun bare(html: String): Boolean = HtmlScript.code(html).length < 14_000

    /** The title of the [story] (its first line). */
    fun title(story: String): String = story.lineSequence().map { it.trim().trim('#', '*', ' ', '"', '«', '»') }.firstOrNull { it.isNotEmpty() }
        ?.removePrefix("Название:")?.trim()?.take(60).orEmpty()
}

/** Share → "Пересказать в анимации": the retelling sheet of the HTML5 section with the link. */
class HtmlRetellShareActivity : LumenBase() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.dataString ?: ""
        L.i("html", "video shared for a retelling: ${text.take(200)}")
        if (!Settings.wizardDone) Settings.wizardDone = true
        Nav.show(this, HtmlActivity.retellIntent(this, text))
        finish()
    }
}
