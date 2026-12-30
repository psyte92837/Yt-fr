/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONObject

/** Where the author's ending stands among the voiced lines and the language of the script it has to be said in ("" — not known by name). */
class EndingLine(val at: Int, val lang: String)

/** Endings already translated, by language: a hundred videos with one ending take one request. */
interface EndingMemory {
    fun get(text: String, lang: String): String?
    fun put(text: String, lang: String, said: String)
    /** Every translation of [text]. */
    fun all(text: String): List<String>
}

/**
 * The author's ending ("post-prompt", «Подписывайтесь на канал!»): said last in Remake, the Cuts and the HTML5 videos.
 * It is always voiced in the language of the script: a text in another one is translated first ([inLang]: the subtitles
 * show what is said), and the voice is told the language of this line explicitly ([direction]).
 */
object Endings {
    const val PROMPT = "Это призыв автора, он прозвучит последним в озвучке ролика. Переведи его на язык: {lang}. " +
        "Переведи живо, как сказал бы носитель языка; смысл и длину сохрани, ничего не добавляй. " +
        "Имена, марки, названия каналов, ссылки, промокоды и числа не меняй. Если призыв уже на этом языке, верни его без изменений.\n\nПРИЗЫВ:\n{text}"
    const val SYSTEM = "Ты переводчик и носитель языка. Отвечаешь только JSON."
    const val TASK = "voice_ending"
    val SCHEMA: JSONObject get() = JSONObject("""{"type":"OBJECT","properties":{"text":{"type":"STRING"}},"required":["text"]}""")

    private val GUESSED = setOf("", "ru", "en")
    private val OWN_LETTERS = setOf("tt", "ba", "kk", "uk")

    fun clean(s: String): String = s.replace(Regex("\\s+"), " ").trim()

    /**
     * Language of a script by its lines [says] (without the ending); [made] — the one it was written in, [chosen] — the
     * author's setting. "" — not sure: Latin letters alone do not tell German from English.
     */
    fun langOf(says: List<String>, made: String, chosen: String): String {
        val text = says.joinToString(" ")
        // the author asked for it in the prompt, the setting is "auto": letters of its own tell more than a guess
        if (chosen.isBlank() && made in GUESSED) VoiceLangs.of(text)?.takeIf { it in OWN_LETTERS }?.let { return it }
        val l = VoiceLangs.read(text, made, chosen) ?: return chosen
        return if (l == "en" && made.isBlank() && chosen.isBlank()) "" else l
    }

    /** The [ending] in the language [lang] of the script; without an answer of [ai] — as the author typed it (worker thread). */
    fun inLang(ending: String, lang: String, ai: AiAsk, memory: EndingMemory = EndingPrefs, template: () -> String = { Prompts.get(TASK) }, warn: (String) -> Unit): String {
        val text = clean(ending)
        if (text.isEmpty() || lang.isBlank() || VoiceLangs.of(text) == lang && lang != "en") return text
        memory.get(text, lang)?.let { return it }
        return try {
            ai.json(JsonAsk(TASK, SYSTEM, template().replace("{lang}", VoiceLangs.name(lang)).replace("{text}", text), SCHEMA, 2_000,
                t("ИИ не перевёл концовку", "The AI did not translate the ending")) { parse(it, text, lang) }).also { memory.put(text, lang, it) }
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            warn("the ending is not translated to $lang, it goes as typed: ${e.javaClass.simpleName}: ${e.message?.take(200)}")
            text
        }
    }

    /** Null when the [answer] is no translation of [text]: empty, in other letters or a story instead of a line. */
    fun parse(answer: String, text: String, lang: String): String? {
        val o = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        return clean(o.optString("text")).takeIf { Studio.tokens(it).isNotEmpty() && VoiceLangs.fits(it, lang) && it.length <= text.length * 3 + 40 }
    }

    /** The author's [ending] or its translation as the last line of [says]; null — the text ends with something else. */
    fun find(says: List<String>, ending: String, made: String, chosen: String, memory: EndingMemory = EndingPrefs): EndingLine? {
        val text = clean(ending)
        val at = says.indexOfLast { it.isNotBlank() }
        if (text.isEmpty() || at < 0) return null
        val last = clean(says[at])
        if ((listOf(text) + memory.all(text)).none { it.equals(last, true) }) return null
        return EndingLine(at, langOf(says.subList(0, at), made, chosen))
    }

    /** The direction for a request with the ending in it: the author's [style] ("" — none) and the language of the last line. */
    fun direction(style: String, lang: String): String {
        val own = style.trim().trimEnd(':', '.', ' ')
        return (if (own.isEmpty()) "" else "$own. ") + "Последнюю фразу произнеси " +
            (if (lang.isBlank()) "на том же языке, что и весь сценарий" else VoiceLangs.how(lang) + ", на языке всего сценария")
    }
}

/** [EndingMemory] in the settings of the app. */
object EndingPrefs : EndingMemory {
    private const val KEY = "ending_langs"
    private const val MOST = 200

    private fun read(): JSONObject = runCatching { JSONObject(Lumen.prefs.getString(KEY, "{}") ?: "{}") }.getOrDefault(JSONObject())
    private fun key(text: String, lang: String) = "$lang|$text"

    override fun get(text: String, lang: String): String? = synchronized(this) { read().optString(key(text, lang)).ifBlank { null } }

    override fun put(text: String, lang: String, said: String) = synchronized(this) {
        val o = read()
        if (o.length() >= MOST) o.keys().asSequence().take(MOST / 4).toList().forEach { o.remove(it) }
        Lumen.prefs.edit().putString(KEY, o.put(key(text, lang), said).toString()).apply()
    }

    override fun all(text: String): List<String> = synchronized(this) {
        val o = read()
        o.keys().asSequence().filter { it.substringAfter('|') == text }.map { o.optString(it) }.toList()
    }
}
