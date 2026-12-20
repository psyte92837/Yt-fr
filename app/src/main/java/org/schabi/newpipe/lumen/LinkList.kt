/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * "📝 Transcripts by a list of links": YouTube video links pulled out of any text or file (broken, mixed with
 * ordinary text, HTML, JSON, Word/Excel), and one file with every video's facts and transcript. Pure logic.
 */
object LinkList {
    const val MAX = 500
    private const val ID = "([A-Za-z0-9_-]{11})"
    // the id ends at a non-id char, at the end, or where the next glued link starts
    private const val END = "(?=[^A-Za-z0-9_-]|$|https?:|www\\.)"
    private val patterns = listOf(
        Regex("""youtu\.be/+$ID$END""", RegexOption.IGNORE_CASE),
        Regex("""youtube(?:-nocookie)?\.com/+(?:shorts|embed|live|v|e)/+$ID$END""", RegexOption.IGNORE_CASE),
        Regex("""youtube(?:-nocookie)?\.com/[^\s"'<>]*?[?&#]v=$ID$END""", RegexOption.IGNORE_CASE),
        Regex("""youtube\.com/+watch/+$ID$END""", RegexOption.IGNORE_CASE)
    )

    /** Text made comparable: JSON-escaped slashes, HTML entities, %-encoding (attribution links), zero-width chars. */
    fun normalize(text: String): String {
        var s = text.replace("\\/", "/").replace("\\u0026", "&").replace("&amp;", "&").replace("&#38;", "&")
            .replace(Regex("[​-‍﻿­]"), "")
        repeat(2) {
            s = s.replace(Regex("%(2[Ff]|3[Ff]|3[Dd]|26|23)")) { m ->
                when (m.value.uppercase()) { "%2F" -> "/"; "%3F" -> "?"; "%3D" -> "="; "%26" -> "&"; else -> "#" }
            }
        }
        return s
    }

    /** Video ids in order of appearance, without repeats, at most [MAX]. */
    fun videoIds(text: String): List<String> {
        val s = normalize(text)
        val found = ArrayList<Pair<Int, String>>()
        for (p in patterns) p.findAll(s).forEach { found += it.range.first to it.groupValues[1] }
        return found.sortedBy { it.first }.map { it.second }.distinct().take(MAX)
    }

    fun url(id: String) = "https://www.youtube.com/watch?v=$id"

    /** Count of playlist links without a video (they are not expanded here). */
    fun playlists(text: String): Int = Regex("""youtube\.com/+playlist\?[^\s"'<>]*?list=([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
        .findAll(normalize(text)).map { it.groupValues[1] }.distinct().count()

    /**
     * Text of a file of any kind: zip-based documents (docx, xlsx, odt, pptx) are unpacked; otherwise the bytes
     * are read as UTF-8 and, for broken or other encodings, as Latin-1 with NULs dropped (UTF-16) — links are ASCII.
     */
    fun readable(bytes: ByteArray): String {
        if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            val out = StringBuilder()
            runCatching {
                ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                    var e = z.nextEntry
                    var total = 0L
                    while (e != null && total < 50_000_000) {
                        if (!e.isDirectory) {
                            val b = z.readBytes()
                            total += b.size
                            out.append(String(b, Charsets.UTF_8)).append('\n')
                        }
                        e = z.nextEntry
                    }
                }
            }
            if (out.isNotEmpty()) return out.toString()
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        val latin = String(bytes, Charsets.ISO_8859_1).replace("\u0000", "")
        return if (latin == utf8) utf8 else utf8 + "\n" + latin
    }

    /** One file: header, list of links, then each video's file ([PlaylistText.video]) one after another. */
    fun collection(videos: List<Pair<PlaylistText.Meta, PlaylistText.Tr>>, md: Boolean, date: String = "", title: String = "", about: List<String> = emptyList(),
                   dropped: List<String> = emptyList()): String = buildString {
        val got = videos.count { it.second.text.isNotBlank() }
        append(if (md) "# " else "").append(title.ifBlank { "YouTube transcripts" }).append('\n')
        if (date.isNotBlank()) append(date).append('\n')
        about.forEach { append(if (md) "- " else "").append(it).append('\n') }
        append('\n').append("${videos.size} videos, transcripts: $got").append("\n\n")
        append(if (md) "## " else "").append("Links").append("\n\n")
        videos.forEachIndexed { i, (m, _) ->
            append(i + 1).append(". ").append(m.item.url)
            if (m.item.title.isNotBlank()) append(" — ").append(m.item.title)
            append('\n')
        }
        videos.forEachIndexed { i, (m, tr) ->
            append('\n').append(if (md) "---\n\n" else "\n##########\n\n")
            val one = PlaylistText.video(m, tr, md)
            // numbered title, the rest one level down in Markdown so the file keeps one top heading
            val body = if (md) one.replace(Regex("(?m)^## "), "### ").removePrefix("# ") else one
            append(if (md) "## " else "").append(i + 1).append(". ").append(body.trimEnd()).append('\n')
        }
        if (dropped.isNotEmpty()) {
            append('\n').append(if (md) "---\n\n## " else "\n##########\n\n").append("Dropped by the AI filter: ${dropped.size}").append("\n\n")
            dropped.forEach { append(if (md) "- " else "").append(it).append('\n') }
        }
    }

    /** Search results asked for: 10…500. */
    val COUNTS = listOf(10, 25, 50, 100, 200)

    /** Lines of the file header for a search: query and every filter that is not at its default (English, like the rest of the file). */
    fun searchAbout(q: String, f: PFilter, count: Int): List<String> {
        val out = ArrayList<String>()
        out += "Search: $q"
        val y = PlayerCore.year(f)
        if (f.period != "any") out += "Published: " + if (y > 0) "in $y" else when (f.period) { "today" -> "today"; "week" -> "this week"; "month" -> "this month"; "year" -> "this year"; else -> f.period }
        if (f.views > 0) out += "Views: ≥ ${f.views}"
        if (f.comments > 0) out += "Comments: ≥ ${f.comments}"
        if (f.length != "any") out += "Length: " + when (f.length) { "short" -> "< 4 min"; "medium" -> "4–20 min"; else -> "> 20 min" }
        if (f.shorts != "any") out += "Shorts: " + if (f.shorts == "no") "excluded" else "only"
        if (f.sort != "relevance") out += "Order: " + if (f.sort == "date") "newest first" else "most viewed first"
        if (PlayerCore.aiOn(f)) out += "AI filter: " + PlayerCore.criteria(f, true).replace("\n", "; ")
        out += "Videos asked: $count"
        return out
    }

    /** File name of a search: the query and the date. */
    fun searchFile(q: String, stamp: String, md: Boolean): String =
        "transcripts-" + q.replace(Regex("[^\\p{L}\\p{Nd}_-]+"), "_").trim('_').take(40).ifBlank { "search" } + "-$stamp." + if (md) "md" else "txt"
}
