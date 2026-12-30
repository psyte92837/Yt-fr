/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject

/** Subtitles of an HTML5 video, drawn by the page itself over the picture: a few words at a time, the spoken one is lit (pure logic). */
internal object HtmlSubs {
    /** Id, Russian and English name. */
    val STYLES = listOf(Triple("", "Без субтитров", "None"), Triple("yellow", "Белые, слово жёлтым", "White, the word in yellow"),
        Triple("green", "Белые, слово зелёным", "White, the word in green"), Triple("plate", "На тёмной плашке", "On a dark plate"))

    /** A ready style of the Clips ([TextStyles]): the phone paints it over every frame. */
    const val STYLED = "ts:"

    /** The ready style of [subs], or null — the page draws its own subtitles or none. */
    fun styled(subs: String): TextStyle? = if (subs.startsWith(STYLED)) TextStyles.of(subs.removePrefix(STYLED)) ?: TextStyles.of("viral_yellow") else null

    /** Words shown together: at most [count] and [most] letters, a sentence or a pause ends them. */
    fun groups(words: List<SWord>, most: Int = 24, count: Int = 4): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var a = 0
        for (i in words.indices) {
            val next = words.getOrNull(i + 1)
            val len = (a..minOf(i + 1, words.lastIndex)).sumOf { words[it].text.length + 1 }
            if (next == null || i - a >= count - 1 || len > most || words[i].text.last() in ".!?…" || next.startMs - words[i].endMs > 500) {
                out += a..i
                a = i + 1
            }
        }
        return out
    }

    /** What stands on the frame at [ms]: [index of the words, the lit one], or null. */
    fun at(words: List<SWord>, groups: List<IntRange>, ms: Long): Pair<Int, Int>? {
        val g = groups.indexOfLast { words[it.first].startMs <= ms }.takeIf { it >= 0 } ?: return null
        val r = groups[g]
        // a little longer than the word, but not over a long silence
        if (ms > words[r.last].endMs + 400) return null
        return g to (r.last { words[it].startMs <= ms } - r.first)
    }

    /** The words for the page: __lv.subs(…). */
    fun json(words: List<SWord>, groups: List<IntRange>, style: String, y: Double): String =
        JSONObject().put("style", style).put("y", y).put("g", JSONArray().apply { groups.forEach { r -> put(JSONArray(r.map { words[it].text })) } }).toString()
}

/** Subtitles for [HtmlFilm]: [data] goes to the page once, [at] tells the group and the lit word of a frame. */
internal class HtmlCaptions(val data: String, val at: (Int) -> Pair<Int, Int>?, val styled: HtmlStyledSubs? = null)

/** Subtitles in a ready style of the Clips over the frames: [words] of the voice, [y] — the middle of the line in the frame (0..1). */
internal class HtmlStyledSubs(val words: List<SWord>, val style: TextStyle, val y: Float, val fps: Int) {
    val groups = HtmlSubs.groups(words, 26, style.words.coerceIn(1, 6))

    /** The group said at [ms], or null. */
    fun at(ms: Long): IntRange? {
        val g = groups.lastOrNull { words[it.first].startMs - 90 <= ms } ?: return null
        return if (ms > words[g.last].endMs + 900) null else g
    }
}
