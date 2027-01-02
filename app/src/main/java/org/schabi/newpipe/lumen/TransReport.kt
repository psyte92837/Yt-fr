// SPDX-FileCopyrightText: 2026 Lumen contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package org.schabi.newpipe.lumen

import android.content.Context
import android.os.Build

/** What went wrong in the translations, as one text to copy or send to the developer. */
object TransReport {
    /** About as much as a chat takes in one message. */
    const val MAX = 30_000
    private const val LINES = 25

    /** [e] with its causes and the places of the code it came from: the short message alone does not tell what broke. */
    fun trace(e: Throwable): String {
        val out = ArrayList<String>()
        var c: Throwable? = e
        while (c != null && out.size < 5) {
            val at = c.stackTrace.filter { "newpipe" in it.className }.take(3).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }
            out += c.javaClass.simpleName + ": " + c.message.orEmpty().take(200) + if (at.isEmpty()) "" else " @ $at"
            c = c.cause.takeIf { it !== c }
        }
        return out.joinToString(" ← ")
    }

    /** The same reasons together, the most frequent first. */
    fun reasons(rows: List<TransDb.JobRow>): List<Pair<String, Int>> = rows.filter { it.state == TransDb.W_ERROR }.groupingBy { it.message.ifBlank { "?" } }.eachCount().toList().sortedByDescending { it.second }

    fun header(ctx: Context): String = L.appVersion(ctx) + "\nAndroid " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") · " + Build.MANUFACTURER + " " + Build.MODEL

    fun steps(l: List<TransDb.Line>): String = l.reversed().joinToString("\n") { Fmt.dateTime(it.at) + (if (it.bad) " ✗ " else " ") + it.text }

    /** One failed video: link, reason, the last steps of its journal ([l] — the newest first). */
    fun video(title: String, vid: String, message: String, l: List<TransDb.Line>): String =
        "✗ " + title + "\nhttps://www.youtube.com/watch?v=" + vid + "\n" + t("Ошибка: ", "Error: ") + message + "\n" + steps(l.take(LINES))

    fun text(header: String, about: List<String>, reasons: List<Pair<String, Int>>, videos: List<String>): String {
        val out = StringBuilder(t("Отчёт Lumen о переводах", "Lumen report on translations")).append('\n').append(header).append("\n\n").append(about.filter { it.isNotBlank() }.joinToString("\n")).append('\n')
        if (reasons.isNotEmpty()) out.append('\n').append(t("Причины:", "Reasons:")).append('\n').append(reasons.joinToString("\n") { "• ${it.first} — ${it.second}" }).append('\n')
        for ((n, v) in videos.withIndex()) {
            if (out.length + v.length > MAX) {
                out.append("\n").append(t("…и ещё ${videos.size - n}, не поместились", "…and ${videos.size - n} more that did not fit")).append('\n')
                break
            }
            out.append('\n').append(v).append('\n')
        }
        return L.redact(out.toString().trim())
    }

    /** Worker thread. */
    fun job(ctx: Context, id: Long): String {
        val x = TransDb.job(id) ?: return ""
        val rows = TransDb.jobRows(id)
        return text(header(ctx), listOf(t("Задание: ", "Job: ") + x.j.name, TransJobActivity.about(x), x.message, JobLogic.limits(x.j).joinToString(" · "), choice(x.j.opt)), reasons(rows),
            rows.filter { it.state == TransDb.W_ERROR }.map { video(it.v.title, it.v.vid, it.message, TransDb.lines(work = it.work, limit = LINES)) })
    }

    /** One translation from the history. Worker thread. */
    fun work(ctx: Context, w: TransDb.Work): String = text(header(ctx), listOf(choice(w.opt)), emptyList(), listOf(video(w.head, w.vid, w.message, TransDb.lines(work = w.id, limit = LINES))))

    private fun choice(o: Dub.Opt) = t("Перевод: ", "Translation: ") + listOf(o.voice, (o.source.ifEmpty { "auto" }) + "→" + o.target, o.sound, if (o.video) "${o.quality}p" else "audio", if (o.burn) "subs ${o.style}" else "no subs").joinToString(", ")
}
