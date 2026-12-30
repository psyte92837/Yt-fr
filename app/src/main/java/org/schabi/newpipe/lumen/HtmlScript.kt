/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/**
 * The script of an HTML5 animation written by the AI from the code of the page: what is said, at which moment of the page,
 * by which hero and with which intonation (pure logic).
 */
internal object HtmlScript {
    /** [marks] — page time of every line, empty when the answer has none; [who] and [how] go by the lines. */
    class Script(val lines: List<String>, val marks: List<Long>, val roles: List<CastRole>, val who: List<String>, val how: List<String>, val pageMs: Long, val post: String = "",
                 /** The author's ending as it came with the lines. */
                 val ending: String = "")

    /** A new project starts with a voice and an intonation for every hero. */
    val CAST = CastOpt(on = true, emote = true)

    const val SYSTEM = "Ты сценарист и режиссёр озвучки коротких анимационных видео. Отвечаешь только JSON."

    private val DATA = Regex("data:[a-z]+/[a-z0-9.+-]+;base64,[A-Za-z0-9+/=]{200,}", RegexOption.IGNORE_CASE)

    /** The code without embedded pictures and fonts: they say nothing to the AI and take the whole request. */
    fun code(html: String): String = DATA.replace(html, "data:…")

    /** What the request says about the lines of a page of [i]. */
    fun count(i: HtmlShow.Info): String = if (i.scenes.isEmpty())
        "Разбери по коду, что и на какой секунде происходит: тайминги, фазы, надписи, субтитры, появление героев. Раздели ролик на 4–12 реплик по этим событиям."
    else "Сцены анимации: " + i.scenes.joinToString("; ") { "${it.id} — ${sec(it.startMs)}–${sec(it.endMs)} с" } + ". На каждую сцену нужна хотя бы одна реплика, в диалоге — несколько."

    private fun sec(ms: Long) = String.format(java.util.Locale.US, "%.1f", ms / 1000.0)

    /** Added to every request, so a prompt changed by the author still brings the times and the roles. */
    fun rule(o: CastOpt, known: List<CastRole>): String = "\n\nФОРМАТ. Верни строго JSON: {\"seconds\": полная длина анимации по коду, \"title\": \"цепляющее название ролика\", \"about\": \"описание для поста в 1–2 предложениях\", \"tags\": \"5–8 хэштегов\", " + (if (o.on) "\"roles\":[…], " else "") +
        "\"lines\":[{\"t\": секунда анимации, на которой начинается реплика, \"text\":\"слова\"" + (if (o.on) ", \"who\":\"имя роли\"" else "") + (if (o.emote) ", \"say\":\"интонация\"" else "") + "}]}. " +
        "t растут от реплики к реплике, первая — 0. Реплика должна успеть прозвучать до следующей: около 2,4 слова в секунду. В text — только произносимые слова, без имени и ремарок." +
        VoiceCast.rule(o, false) +
        (if (o.on) "\nГерои в кадре говорят сами, от первого лица и каждый в своём характере; диктор нужен, только если без него непонятно." else "") +
        (if (o.on && known.isNotEmpty()) "\nГерои серии уже известны, их имена не меняй: " + known.joinToString("; ") { it.name + if (it.about.isBlank()) "" else " — " + it.about } else "")

    /** Null when the [answer] has no lines or leaves a scene of [i] without words. */
    fun parse(answer: String, o: CastOpt, i: HtmlShow.Info, lang: String = ""): Script? {
        val x = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val a = x.optJSONArray("lines") ?: return null
        val all = (0 until a.length()).map { k -> a.optJSONObject(k) ?: JSONObject().put("text", a.optString(k)) }
            .map { it.put("text", it.optString("text").trim().replace(Regex("\\s+"), " ")) }.filter { Studio.tokens(it.optString("text")).isNotEmpty() }
        if (all.isEmpty()) return null
        // the answer came in the language of the code
        if (!VoiceLangs.fits(all.joinToString(" ") { it.optString("text") }, lang)) return null
        val said = all.map { it.optString("who").trim() }
        val roles = if (o.on) VoiceCast.roles(x.optJSONArray("roles"), said) else emptyList()
        if (o.on && roles.isEmpty()) return null
        val t = all.map { it.optDouble("t", Double.NaN) }
        val page = x.optDouble("seconds", 0.0).takeIf { it in 2.0..600.0 }?.let { Math.round(it * 1000) } ?: 0L
        val marks = if (t.any { it.isNaN() || it < 0 }) emptyList() else t.map { Math.round(it * 1000) }.runningReduce { p, m -> max(p, m) }
        if (i.scenes.isNotEmpty() && marks.isNotEmpty() && groups(marks, i.scenes).toSet().size < i.scenes.size) return null
        return Script(all.map { it.optString("text") }, marks, roles, said.map { VoiceCast.roleOf(roles, it)?.name.orEmpty() },
            all.map { if (o.emote) VoiceCast.mark(it.optString("say")) else "" }, page,
            listOf("title", "about", "tags").map { x.optString(it).trim() }.filter { it.isNotEmpty() }.joinToString("\n\n"), Endings.of(x))
    }

    /** [s] with the author's ending [tail] as the last line, said by the one who spoke last. */
    fun withTail(s: Script, tail: String, pageMs: Long): Script {
        val x = Endings.clean(tail)
        if (Studio.tokens(x).isEmpty() || s.lines.last().equals(x, true)) return s
        return Script(s.lines + x, if (s.marks.isEmpty()) s.marks else s.marks + max(s.marks.last(), pageMs - HtmlShow.speechMs(x)), s.roles, s.who + s.who.last(), s.how + "", s.pageMs, s.post, x)
    }

    fun tailRule(tail: String): String = if (tail.isBlank()) "" else "\n\nКОНЦОВКА АВТОРА прозвучит сразу после твоих реплик: «${tail.trim()}». Подведи к ней и оставь ей время в конце, сам её не повторяй." + Endings.rule(tail)

    fun proofPrompt(lines: List<String>, who: List<String>, lang: String): String = "Реплики озвучки короткого ролика, язык — ${lang.lowercase()}. Проверь каждую как придирчивый носитель языка: исправь ошибки, кальку, " +
        "слова не к месту и бессмыслицу. Характер каждого героя сохрани, хорошие реплики не трогай, новых фактов не добавляй, длиннее не делай. " +
        "Верни строго JSON {\"lines\":[\"…\"]}: ровно ${lines.size} реплик в том же порядке, без имён и номеров.\n\n" +
        lines.withIndex().joinToString("\n") { (i, s) -> "${i + 1}. " + who.getOrNull(i)?.takeIf { it.isNotBlank() }?.let { "[$it] " }.orEmpty() + s }

    fun translatePrompt(lines: List<String>, who: List<String>, lang: String): String = "Переведи сценарий озвучки короткого ролика. Переводи живо и разговорно, как сказал бы носитель языка: шутки и характер героев сохрани, " +
        "имена и марки оставь, длину реплик держи близкой к исходной. Верни строго JSON {\"lines\":[\"…\"]}: ровно ${lines.size} реплик в том же порядке, без имён и номеров." + VoiceLangs.rule(lang) + "\n\n" +
        lines.withIndex().joinToString("\n") { (i, s) -> "${i + 1}. " + who.getOrNull(i)?.takeIf { it.isNotBlank() }?.let { "[$it] " }.orEmpty() + s }

    fun proofread(answer: String, count: Int, lang: String): List<String>? {
        val a = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() }?.optJSONArray("lines") ?: return null
        val l = (0 until a.length()).map { k -> (a.optJSONObject(k)?.optString("text") ?: a.optString(k)).trim().replace(Regex("\\s+"), " ") }
        return l.takeIf { it.size == count && it.all { s -> Studio.tokens(s).isNotEmpty() } && VoiceLangs.fits(it.joinToString(" "), lang) }
    }

    /** Scene of every line by its page time. */
    fun groups(marks: List<Long>, scenes: List<HtmlShow.Scene>): List<Int> = marks.map { m -> max(0, scenes.indexOfLast { it.startMs <= m + 50 }) }

    /** Lines of one scene together: a dialogue is one scene for the page. */
    fun joined(says: List<String>, groups: List<Int>): List<String> = groups.distinct().map { g -> says.filterIndexed { k, _ -> groups[k] == g }.joinToString(" ") }

    /**
     * Lines whose [marks] tie the page to the voice ([times]): one that would make the page run more than 2.5 times slower or
     * faster than on the average is skipped, and the page plays through it evenly.
     */
    fun ties(marks: List<Long>, times: List<Span>, totalMs: Long, pageMs: Long): List<Int> {
        if (marks.size != times.size || marks.isEmpty() || totalMs <= 0 || pageMs <= 0) return emptyList()
        val mean = pageMs.toDouble() / totalMs
        fun fine(m: Long, v: Long) = v > 0 && m.toDouble() / v in mean / 2.5..mean * 2.5
        val out = mutableListOf(0)
        fun mark(k: Int) = if (k == 0) 0L else marks[k]
        for (k in 1 until marks.size) if (fine(marks[k] - mark(out.last()), times[k].startMs - times[out.last()].startMs)) out += k
        while (out.size > 1 && !fine(pageMs - mark(out.last()), totalMs - times[out.last()].startMs)) out.removeAt(out.lastIndex)
        return out
    }

    /** What the roles of a text of [count] lines depend on. Corrected words keep the heroes they were given to. */
    fun key(count: Int, o: CastOpt, narrator: String): String = CutsCast.key(emptyList(), listOf("$count"), o, if (o.on) "" else narrator)

    fun marksJson(l: List<Long>) = JSONArray(l)
}
