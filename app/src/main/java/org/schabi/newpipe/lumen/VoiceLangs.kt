/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/** Languages of a voice-over, the same in "🎬 Clips" and in the HTML5 videos (pure logic). */
object VoiceLangs {
    /** Code, Russian name, English name; "" = as the prompt says. */
    val ALL = listOf(
        Triple("", "По промпту", "As in the prompt"),
        Triple("ru", "Русский", "Russian"), Triple("tt", "Татарский", "Tatar"), Triple("en", "Английский", "English"), Triple("ba", "Башкирский", "Bashkir"),
        Triple("kk", "Казахский", "Kazakh"), Triple("ky", "Киргизский", "Kyrgyz"), Triple("uz", "Узбекский", "Uzbek"), Triple("tg", "Таджикский", "Tajik"),
        Triple("az", "Азербайджанский", "Azerbaijani"), Triple("tr", "Турецкий", "Turkish"), Triple("uk", "Украинский", "Ukrainian"), Triple("be", "Белорусский", "Belarusian"),
        Triple("hy", "Армянский", "Armenian"), Triple("ka", "Грузинский", "Georgian"), Triple("de", "Немецкий", "German"), Triple("fr", "Французский", "French"),
        Triple("es", "Испанский", "Spanish"), Triple("it", "Итальянский", "Italian"), Triple("pt", "Португальский", "Portuguese"), Triple("pl", "Польский", "Polish"),
        Triple("ar", "Арабский", "Arabic"), Triple("hi", "Хинди", "Hindi"), Triple("zh", "Китайский", "Chinese"), Triple("ja", "Японский", "Japanese"), Triple("ko", "Корейский", "Korean")
    )

    fun ru(code: String): String = ALL.firstOrNull { it.first == code && code.isNotEmpty() }?.second ?: code

    /** Languages whose figures a voice tends to read in Russian (Tatar is done by [TatarSay]). */
    private val SPELL = setOf("ba", "kk", "ky", "uz", "az", "tg", "cv")

    /** Added to the request: the text in one language only, whatever the request itself is written in. */
    fun rule(lang: String): String = if (lang.isBlank()) "" else
        "\n\nЯЗЫК: title и text всех реплик целиком на языке: ${ru(lang).lowercase()}. Запрос может быть на другом языке — это задание, а не готовые фразы: " +
            "примеры и слова из него переводи. Слов и оборотов другого языка в text быть не должно, кроме имён и марок; единицы и сокращения («л.с.», «км/ч») — словами этого языка." +
            (if (lang in SPELL) " Числа в text пиши словами." else "")

    private val CYRILLIC = setOf("ru", "tt", "ba", "kk", "ky", "tg", "uk", "be")
    private val LATIN = setOf("en", "uz", "az", "tr", "de", "fr", "es", "it", "pt", "pl")

    private fun cyrillic(c: Char) = c in '\u0400'..'\u04FF'

    /** False when [text] is clearly in letters of another language than [lang]: an English answer to a Russian request. */
    fun fits(text: String, lang: String): Boolean {
        val l = text.filter { it.isLetter() }
        if (l.length < 8) return true
        val c = l.count { cyrillic(it) }.toDouble() / l.length
        return when (lang) { in CYRILLIC -> c > 0.35; in LATIN -> c < 0.3; else -> true }
    }

    private val WORDS = Regex("[\\u0400-\\u04FF]{2,}(?:[ ,.!?-]+[\\u0400-\\u04FF]+)*")
    private val ATTR = Regex("<html[^>]*\\blang\\s*=\\s*[\"']([a-z]{2})", RegexOption.IGNORE_CASE)

    /** Language of a text by its letters: Tatar, Bashkir and Kazakh are told from Russian; null — too little to tell. */
    fun of(text: String): String? {
        val low = text.lowercase()
        fun n(s: String) = low.count { it in s }
        if (n("әөүҗңһғқұіҙҫҡ") >= 2) return when {
            n("ҙҫҡ") > 0 -> "ba"
            n("әөүҗңһ") > 0 && n("ұіқғ") == 0 -> "tt"
            n("ұқғ") > 0 -> "kk"
            else -> EdgeTts.detectLang(text)
        }
        return EdgeTts.detectLang(text)
    }

    /** Language of a page: by the words in it (its titles and lines), not by its English code; null — not known. */
    fun page(html: String): String? {
        val said = WORDS.findAll(html).joinToString(" ") { it.value }
        if (said.count { it.isLetter() } >= 12) return of(said)
        return ATTR.find(html)?.groupValues?.get(1)?.lowercase()
    }
}
