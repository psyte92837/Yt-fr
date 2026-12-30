/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/** Where the author's ending stands among the voiced lines and the language of the script it has to be said in ("" — not known by name). */
class EndingLine(val at: Int, val lang: String)

/** What a voice understands besides the words. [times] — it tells when every word was said. */
class VoiceCan(val directions: Boolean = false, val marks: Boolean = false, val times: Boolean = false)

/** One request to a voice: what is said and how, not the way it is written down for a service ([ScriptFormat]). */
class VoicePart(
    val voice: String, val lines: List<String>,
    /** Intonation of every line, "" — none. */
    val marks: List<String> = emptyList(),
    /** Directions of the author for the whole part. */
    val style: String = "",
    val ending: EndingLine? = null
) {
    val text: String get() = lines.joinToString("\n\n")

    /** The words alone. */
    fun bare() = VoicePart(voice, lines)
}

/** What a section wants to be read: its lines, their language, intonations and the author's [ending]. Only data. */
class VoiceScript(
    val says: List<String>, val lang: String, private val style: String = "",
    private val marks: List<String> = emptyList(), private val ending: EndingLine? = null
) {
    /** The lines as they are said, without anything that must not be spoken. */
    val plain: List<String> = says.map { VoiceSync.said(it, lang) }

    fun part(c: GeminiVoice.Chunk) = VoicePart(c.voice, c.scenes.map { plain[it].trim() },
        c.scenes.map { i -> marks.getOrNull(i)?.let(VoiceCast::mark).orEmpty() }, style,
        ending?.let { e -> c.scenes.indexOf(e.at).takeIf { it >= 0 }?.let { EndingLine(it, e.lang) } })
}

/** The only place where a [VoicePart] turns into the text of a request: tags, intonations, directions, the marked ending. */
object ScriptFormat {
    /** The request for a voice that understands [can]: what it does not is left out. */
    fun write(p: VoicePart, can: VoiceCan): String {
        val note = if (can.directions) note(p) else ""
        val lines = p.lines.mapIndexed { i, s ->
            val x = if (note.isNotEmpty() && i == p.ending?.at) "<ending>$s</ending>" else s
            if (can.marks) VoiceCast.marked(x, p.marks.getOrElse(i) { "" }) else x
        }
        return wrap(lines.joinToString("\n\n"), note)
    }

    /** All directions of [p]: the author's own and the language of the ending. */
    fun note(p: VoicePart): String {
        val e = p.ending ?: return p.style
        val own = p.style.trim().trimEnd(':', '.', ' ')
        return (if (own.isEmpty()) "" else "$own. ") + "Текст внутри <ending> произнеси " +
            (if (e.lang.isBlank()) "на том же языке, что и весь сценарий" else VoiceLangs.how(e.lang) + ", на языке всего сценария")
    }

    fun marks(p: VoicePart): String = p.marks.filter { it.isNotEmpty() }.distinct().joinToString(", ")

    /**
     * What goes before the text: a plain order to voice only what is marked, then the direction. Under headings
     * ("director's notes, never spoken") the direction was now and then read aloud, the heading too.
     */
    fun lead(note: String): String = if (note.isBlank()) "" else
        "Voice only the text between <speak> and </speak>, word for word. Never say anything outside these tags, the tags themselves or the hints in [square brackets].\n" +
            "Manner of reading (an instruction, do not say it): ${note.trim().trimEnd(':')}"

    /** The [text] with the directions [note] before it, the text to be voiced is marked. */
    fun wrap(text: String, note: String): String = if (note.isBlank()) text else "${lead(note)}\n\n<speak>\n$text\n</speak>"

    /** Name of the kept sound of [p]; [salt] — the models and the style. */
    fun key(p: VoicePart, salt: String): String =
        StudioTtsCache.key(salt + "\n" + (if (p.ending != null) note(p) + "\n" else "") + write(VoicePart(p.voice, p.lines, p.marks), VoiceCan(marks = true)), TtsOptions(p.voice))

    /** The directions or intonations of [p] are heard in the [heard] words. */
    fun leaked(heard: String, p: VoicePart): Boolean = GeminiVoice.leaked(heard, "${note(p)} ${marks(p)}".trim(), p.text)

    private val TAG = Regex("(?<!\\p{L})(ending|эндинг)(?!\\p{L})", RegexOption.IGNORE_CASE)

    /** The tag of the ending is said aloud. */
    fun tagSaid(heard: String, p: VoicePart): Boolean = p.ending != null && TAG.containsMatchIn(heard) && !TAG.containsMatchIn(p.text)
}
