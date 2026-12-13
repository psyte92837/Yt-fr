/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/**
 * "Links of a playlist" (from Share): the list of video links of a playlist and a file with the transcripts.
 * Pure logic: texts for the clipboard and files, file names, choice of the subtitle track.
 */
object PlaylistText {
    data class Item(val url: String, val title: String = "", val channel: String = "", val durSec: Long = -1)

    /** A subtitle track: language tag and whether YouTube made it automatically. */
    data class Track(val lang: String, val auto: Boolean)

    /** Transcript of one video: text or the reason it is missing. */
    data class Tr(val text: String = "", val missing: String = "", val lang: String = "")

    /** Bare links one per line, without repeats, in playlist order. */
    fun links(items: List<Item>): String = items.map { it.url }.distinct().joinToString("\n")

    /** Links with numbers, titles, channel and length; [header] = playlist name and link. */
    fun list(name: String, url: String, items: List<Item>): String = buildString {
        if (name.isNotBlank()) append(name).append('\n')
        if (url.isNotBlank()) append(url).append('\n')
        if (isNotEmpty()) append('\n')
        items.forEachIndexed { i, v ->
            append(i + 1).append(". ").append(v.title.ifBlank { v.url })
            val meta = listOfNotNull(v.channel.takeIf { it.isNotBlank() }, v.durSec.takeIf { it > 0 }?.let { clock(it) })
            if (meta.isNotEmpty()) append(" (").append(meta.joinToString(" · ")).append(')')
            append('\n').append(v.url).append("\n\n")
        }
    }.trimEnd() + "\n"

    /** One file: playlist header, list of links, then each video's transcript under its title ([md] = Markdown). */
    fun transcripts(name: String, url: String, items: List<Item>, tr: Map<String, Tr>, md: Boolean): String = buildString {
        val h1 = if (md) "# " else ""
        val h2 = if (md) "## " else ""
        append(h1).append(name.ifBlank { "Playlist" }).append('\n')
        if (url.isNotBlank()) append(url).append('\n')
        val got = items.count { tr[it.url]?.text?.isNotBlank() == true }
        append('\n').append("${items.size} videos, transcripts: $got").append("\n\n")
        append(h2).append("Links").append("\n\n")
        items.forEachIndexed { i, v -> append(i + 1).append(". ").append(v.url).append('\n') }
        items.forEachIndexed { i, v ->
            append('\n')
            if (!md) append("==========\n")
            append(h2).append(i + 1).append(". ").append(v.title.ifBlank { v.url }).append('\n')
            append(v.url).append('\n')
            val meta = listOfNotNull(v.channel.takeIf { it.isNotBlank() }, v.durSec.takeIf { it > 0 }?.let { clock(it) })
            if (meta.isNotEmpty()) append(meta.joinToString(" · ")).append('\n')
            append('\n')
            val t = tr[v.url]
            when {
                t == null -> append("[transcript not loaded]\n")
                t.text.isNotBlank() -> append(t.text.trim()).append('\n')
                else -> append("[no transcript: ").append(t.missing.ifBlank { "none" }).append("]\n")
            }
        }
    }

    /** Facts of one video for its transcript file. */
    data class Meta(val item: Item, val date: String = "", val views: Long = -1, val likes: Long = -1, val description: String = "")

    /** One video's file: title, link, channel, length, date, views, transcript (with timecodes if asked), then the description. */
    fun video(m: Meta, tr: Tr, md: Boolean): String = buildString {
        val v = m.item
        append(if (md) "# " else "").append(v.title.ifBlank { v.url }).append('\n')
        append(v.url).append("\n\n")
        fun line(k: String, value: String) { if (value.isNotBlank()) append(if (md) "- **$k:** " else "$k: ").append(value).append('\n') }
        line("Channel", v.channel)
        line("Length", v.durSec.takeIf { it > 0 }?.let { clock(it) }.orEmpty())
        line("Published", m.date)
        line("Views", m.views.takeIf { it >= 0 }?.toString().orEmpty())
        line("Likes", m.likes.takeIf { it >= 0 }?.toString().orEmpty())
        line("Subtitles", tr.lang)
        append('\n').append(if (md) "## " else "").append("Transcript").append(if (md) "\n\n" else "\n==========\n")
        if (tr.text.isNotBlank()) append(tr.text.trim()).append('\n')
        else append("[no transcript: ").append(tr.missing.ifBlank { "none" }).append("]\n")
        if (m.description.isNotBlank()) {
            append('\n').append(if (md) "## " else "").append("Description").append(if (md) "\n\n" else "\n==========\n")
            append(m.description.trim()).append('\n')
        }
    }

    /**
     * Index of the track to take. [want] "auto" = the video's own language: the language of YouTube's automatic
     * track (it is made from the speech), a manual track of that language first; otherwise a track of [want].
     */
    fun pick(tracks: List<Track>, want: String): Int {
        if (tracks.isEmpty()) return -1
        fun best(lang: String): Int {
            val manual = tracks.indexOfFirst { !it.auto && same(it.lang, lang) }
            return if (manual >= 0) manual else tracks.indexOfFirst { same(it.lang, lang) }
        }
        if (want.isNotBlank() && want != "auto") best(want).let { if (it >= 0) return it }
        val own = tracks.firstOrNull { it.auto }?.lang
        if (own != null) best(own).let { if (it >= 0) return it }
        val manual = tracks.indexOfFirst { !it.auto }
        return if (manual >= 0) manual else 0
    }

    private fun same(a: String, b: String) = a.substringBefore('-').substringBefore('_').equals(b.substringBefore('-').substringBefore('_'), ignoreCase = true)

    fun fileName(name: String, kind: String, ext: String): String {
        val base = name.replace(Regex("[^\\p{L}\\p{Nd}_-]+"), "_").trim('_').take(40).ifBlank { "playlist" }
        return "$base-$kind.$ext"
    }

    fun clock(sec: Long): String {
        val h = sec / 3600
        val m = sec % 3600 / 60
        val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** Playlist link inside a shared text: a /playlist link or watch?v=…&list=… (mixes RD… keep the video link). */
    fun playlistOf(text: String): String? {
        val url = Regex("""https?://\S+""").find(text)?.value?.trimEnd('.', ',', ')', ']') ?: return null
        if (!Regex("""(youtube\.com|youtu\.be)""").containsMatchIn(url)) return null
        val list = Regex("""[?&]list=([A-Za-z0-9_-]+)""").find(url)?.groupValues?.get(1) ?: return null
        return if (list.startsWith("RD")) url else "https://www.youtube.com/playlist?list=$list"
    }
}
