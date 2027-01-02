/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * What the person typed, in the language of the videos looked for: one writes in one's own language and finds the originals.
 * The free translator of Google needs no key; names become as they are written there ("Джо Диспенза" → "Joe Dispenza").
 */
object QueryLang {
    private val known = ConcurrentHashMap<String, String>()

    /** The translation out of the answer of the translator, "" — there is none (pure). */
    fun parse(answer: String): String = runCatching {
        val a = JSONArray(answer).getJSONArray(0)
        (0 until a.length()).joinToString("") { i -> a.optJSONArray(i)?.takeIf { !it.isNull(0) }?.optString(0).orEmpty() }.trim()
    }.getOrDefault("")

    /** [s] in [lang]; as it was when [lang] is empty or the translator does not answer. Not for the main thread. */
    fun to(s: String, lang: String): String {
        val text = s.trim().take(500)
        if (lang.isEmpty() || text.none { it.isLetter() }) return s
        val key = "$lang|$text"
        known[key]?.let { return it }
        return try {
            val c = URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=${if (lang == "zh") "zh-CN" else lang}&dt=t&q=" + URLEncoder.encode(text, "UTF-8")).openConnection() as HttpURLConnection
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            val got = try { parse(c.inputStream.bufferedReader().use { it.readText() }) } finally { c.disconnect() }
            if (got.isEmpty()) s else got.also { known[key] = it }
        } catch (e: Exception) {
            L.w("query", "translator: ${e.javaClass.simpleName}: ${e.message}")
            s
        }
    }

    fun all(l: List<String>, lang: String): List<String> = if (lang.isEmpty()) l else l.map { to(it, lang) }.distinctBy { it.lowercase() }

    /** Words by commas as typed and in [lang]: a condition has to work for titles in the other language too. */
    fun words(s: String, lang: String): String = if (lang.isEmpty() || s.isBlank()) s else (TopicLogic.words(s) + TopicLogic.words(s).map { to(it, lang) }).map { it.lowercase() }.distinct().joinToString(", ")

    /** The country whose YouTube is asked when only the language is chosen: results of one's own country are in one's own language. */
    fun country(lang: String): String = when (lang) {
        "en" -> "US"; "zh" -> "TW"; "ko" -> "KR"; "ja" -> "JP"; "ar" -> "EG"; "fr" -> "FR"; "it" -> "IT"; "es" -> "ES"; "de" -> "DE"; "ru" -> "RU"
        else -> ""
    }

    /** By the letters alone: the language of a title not in Latin ones, "" — cannot tell. Russian stands for all Cyrillic ones. */
    fun script(title: String): String {
        val l = title.filter { it.isLetter() }
        if (l.length < 4) return ""
        fun many(vararg b: Character.UnicodeBlock) = l.count { Character.UnicodeBlock.of(it) in b } * 2 > l.length
        val han = Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
        return when {
            many(Character.UnicodeBlock.CYRILLIC) -> "ru"
            many(Character.UnicodeBlock.HANGUL_SYLLABLES) -> "ko"
            many(Character.UnicodeBlock.ARABIC) -> "ar"
            l.any { Character.UnicodeBlock.of(it) == Character.UnicodeBlock.HIRAGANA || Character.UnicodeBlock.of(it) == Character.UnicodeBlock.KATAKANA } &&
                many(han, Character.UnicodeBlock.HIRAGANA, Character.UnicodeBlock.KATAKANA) -> "ja"
            many(han) -> "zh"
            else -> ""
        }
    }
}
