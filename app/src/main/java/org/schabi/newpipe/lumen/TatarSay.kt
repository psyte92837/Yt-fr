/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/**
 * Tatar text as it has to be said: figures and units in Tatar words. A voice model that meets "1962 елда" or "303 л.с."
 * often says the figures in Russian and goes on in Russian. Only the voice gets this text, subtitles keep the figures.
 * Pure, no Android.
 */
object TatarSay {
    private val ONES = listOf("", "бер", "ике", "өч", "дүрт", "биш", "алты", "җиде", "сигез", "тугыз")
    private val TENS = listOf("", "ун", "егерме", "утыз", "кырык", "илле", "алтмыш", "җитмеш", "сиксән", "туксан")
    private val BIG = listOf(1_000_000_000L to "миллиард", 1_000_000L to "миллион")
    private val ORDINAL = mapOf(
        "ноль" to "ноленче", "бер" to "беренче", "ике" to "икенче", "өч" to "өченче", "дүрт" to "дүртенче", "биш" to "бишенче",
        "алты" to "алтынчы", "җиде" to "җиденче", "сигез" to "сигезенче", "тугыз" to "тугызынчы", "ун" to "унынчы", "егерме" to "егерменче",
        "утыз" to "утызынчы", "кырык" to "кырыгынчы", "илле" to "илленче", "алтмыш" to "алтмышынчы", "җитмеш" to "җитмешенче",
        "сиксән" to "сиксәненче", "туксан" to "туксанынчы", "йөз" to "йөзенче", "мең" to "меңенче", "миллион" to "миллионынчы", "миллиард" to "миллиардынчы"
    )

    fun number(n: Long): String {
        if (n == 0L) return "ноль"
        val out = ArrayList<String>()
        var x = n
        for ((k, name) in BIG) if (x >= k) { out += number(x / k); out += name; x %= k }
        if (x >= 1000) { if (x / 1000 > 1) out += number(x / 1000); out += "мең"; x %= 1000 }
        if (x >= 100) { if (x / 100 > 1) out += ONES[(x / 100).toInt()]; out += "йөз"; x %= 100 }
        if (x >= 10) { out += TENS[(x / 10).toInt()]; x %= 10 }
        if (x > 0) out += ONES[x.toInt()]
        return out.joinToString(" ")
    }

    fun ordinal(n: Long): String = number(n).let { w -> val last = w.substringAfterLast(' '); w.dropLast(last.length) + (ORDINAL[last] ?: last) }

    private const val NUM = """\d{1,3}(?:[ \u00A0\u202F]\d{3})+(?!\d)|\d+"""
    private val MONEY = Regex("""([$€₽])\s?($NUM)((?:[.,]\d+)?)""")
    private val UNITS = listOf(
        """л\.\s?с\.?""" to "ат көче", """км/(?:ч|сәг|с)(?!\p{L})\.?""" to "километр сәгатенә", """%""" to "процент", """₽""" to "сум", """\$""" to "доллар", """€""" to "евро",
        """км(?!\p{L})""" to "километр", """см(?!\p{L})""" to "сантиметр", """мм(?!\p{L})""" to "миллиметр", """кг(?!\p{L})""" to "килограмм",
        """м(?!\p{L})""" to "метр", """л(?!\p{L})""" to "литр", """т(?!\p{L})""" to "тонна"
    ).map { (re, w) -> Regex("""(?<=\d)\s?$re""") to " $w" }
    private val NUMBER = Regex("""(?<!\d)($NUM)(?:[.,](\d{1,3})(?!\d))?(?:-?(е?нче|ы?нчы)(\p{L}*)|(\s+(?:ел|гасыр)))?""")

    fun say(text: String): String {
        if (text.none { it.isDigit() }) return text
        var s = MONEY.replace(text) { m -> m.groupValues[2] + m.groupValues[3] + " " + mapOf("$" to "доллар", "€" to "евро", "₽" to "сум")[m.groupValues[1]] }
        for ((re, w) in UNITS) s = re.replace(s) { w }
        s = NUMBER.replace(s) { m ->
            val n = m.groupValues[1].filter { it.isDigit() }.takeIf { it.length <= 12 }?.toLongOrNull() ?: return@replace m.value
            val part = m.groupValues[2]
            val year = m.groupValues[5]
            // "1962 ел" is a year (ordinal); "5 ел" is an age or a term
            val said = when {
                part.isNotEmpty() -> number(n) + " бөтен " + listOf("уннан", "йөздән", "меңнән")[part.length - 1] + " " + number(part.toLong())
                m.groupValues[3].isNotEmpty() -> ordinal(n) + m.groupValues[4]
                year.isNotEmpty() && (n in 1000..2100 || "гасыр" in year) -> ordinal(n)
                else -> number(n)
            }
            // "V8", "GT500": the letters stay apart from the words
            val before = s.getOrNull(m.range.first - 1)?.isLetter() == true
            val after = s.getOrNull(m.range.last + 1)?.let { it in 'A'..'Z' || it in 'a'..'z' } == true
            (if (before) " " else "") + said + (if (part.isNotEmpty() || m.groupValues[3].isEmpty()) year else "") + (if (after) " " else "")
        }
        return s.replace(Regex(" {2,}"), " ").trim()
    }
}
