/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject

/**
 * The author's ending ("post-prompt", «Подписывайтесь на канал!»): said last in Remake, the Cuts and the HTML5 videos.
 * The AI that writes the script returns it in the same answer ([rule], [FIELD]) in the language of the script, so the
 * subtitles show what is said; the voice is told that language once more ([ScriptFormat.note]).
 */
object Endings {
    /** Field of the answer with the script. */
    const val FIELD = "ending"

    fun clean(s: String): String = s.replace(Regex("\\s+"), " ").trim()

    /** Added to every request for a script, "" without an [ending]. */
    fun rule(ending: String): String = clean(ending).let { x ->
        if (x.isEmpty()) "" else "\n\nПОЛЕ $FIELD: в корне ответа верни ещё одно поле — $FIELD, строку с концовкой автора на том же языке, что и текст реплик. Концовка автора: «$x». " +
            "Если она уже на этом языке, верни её без изменений. Иначе переведи живо, как сказал бы носитель языка: смысл и длину сохрани, ничего не добавляй, " +
            "имена, марки, названия каналов, ссылки, промокоды и числа не меняй. Она прозвучит сразу после реплик, в сами реплики её не добавляй."
    }

    /** A Gemini [schema] of a script with the ending in it. */
    fun withField(schema: JSONObject, ending: String): JSONObject = if (clean(ending).isEmpty()) schema else schema.apply {
        getJSONObject("properties").put(FIELD, JSONObject().put("type", "STRING"))
        (optJSONArray("required") ?: JSONArray().also { put("required", it) }).put(FIELD)
        optJSONArray("propertyOrdering")?.put(FIELD)
    }

    /** The ending in the [answer] with a script, "" — not there. */
    fun of(answer: JSONObject?): String = clean(answer?.optString(FIELD).orEmpty())
    fun of(answer: String): String = of(JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() })

    /**
     * What is said: the author's [ending] when it is in the language [lang] of the script already, else the one that came
     * with the script ([came]); as typed when that is no use: empty, in other letters or a story instead of a line.
     */
    fun said(ending: String, came: String, lang: String): String {
        val text = clean(ending)
        if (text.isEmpty() || lang.isNotBlank() && lang != "en" && VoiceLangs.of(text) == lang) return text
        return clean(came).takeIf { Studio.tokens(it).isNotEmpty() && VoiceLangs.fits(it, lang) && it.length <= text.length * 3 + 40 } ?: text
    }

    /** Index of the ending in [says]: the last line when it is one of the [known] wordings (as typed, as it came); null — another text is last. */
    fun find(says: List<String>, vararg known: String): Int? {
        val at = says.indexOfLast { it.isNotBlank() }
        return at.takeIf { it >= 0 && known.any { k -> clean(k).let { x -> x.isNotEmpty() && x.equals(clean(says[at]), true) } } }
    }

    /** [find] with the language of the lines before it. */
    fun line(says: List<String>, made: String, chosen: String, vararg known: String): EndingLine? =
        find(says, *known)?.let { EndingLine(it, VoiceLangs.script(says.subList(0, it), made, chosen)) }
}
