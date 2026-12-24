/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.os.Build
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import java.net.HttpURLConnection
import java.net.URL

/** Is a video vertical? YouTube puts its frames into a 4:3 picture: what is left between the bars tells the shape. */
object Shape {
    const val UNKNOWN = -1
    const val WIDE = 0
    const val TALL = 1
    private const val DARK = 28

    /** Shape by frames of one size ([w]×[h], ARGB); bars filled with a blurred picture and very dark scenes — unknown. */
    fun of(frames: List<IntArray>, w: Int, h: Int): Int {
        val rows = BooleanArray(h)
        val cols = BooleanArray(w)
        for (px in frames) {
            if (px.size != w * h) continue
            val inRow = IntArray(h)
            val inCol = IntArray(w)
            for (y in 0 until h) for (x in 0 until w) {
                val c = px[y * w + x]
                if (((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 > DARK) { inRow[y]++; inCol[x]++ }
            }
            for (y in 0 until h) if (inRow[y] * 50 > w) rows[y] = true
            for (x in 0 until w) if (inCol[x] * 50 > h) cols[x] = true
        }
        val top = rows.indexOf(true)
        if (top < 0) return UNKNOWN
        val ch = rows.lastIndexOf(true) - top + 1f
        val cw = cols.lastIndexOf(true) - cols.indexOf(true) + 1f
        return when {
            ch >= 0.9f * h && cw < 0.9f * ch -> TALL
            ch <= 0.8f * h && cw >= 0.6f * w -> WIDE
            else -> UNKNOWN
        }
    }

    /** The page youtube.com/shorts/ID opens only for a Short, for others it leads to /watch. */
    fun byPage(code: Int, location: String?): Int = when {
        code == 200 -> TALL
        code in 300..399 && location.orEmpty().contains("/watch") -> WIDE
        else -> UNKNOWN
    }

    fun ask(id: String): Int = runCatching {
        Par.gate()
        val c = URL("https://www.youtube.com/shorts/$id").openConnection() as HttpURLConnection
        c.requestMethod = "HEAD"
        c.instanceFollowRedirects = false
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        // a phone is sent to m.youtube.com, whatever the video is
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0")
        // without it Europe gets the page about cookies
        c.setRequestProperty("Cookie", "SOCS=CAI")
        try {
            val to = c.getHeaderField("Location")
            byPage(c.responseCode, to).also { if (it == UNKNOWN) RemakeLog.w("", "shape of $id: HTTP ${c.responseCode} → ${to?.take(120)}") }
        } finally { c.disconnect() }
    }.getOrElse { RemakeLog.w("", "shape of $id: ${it.javaClass.simpleName}: ${it.message}"); UNKNOWN }
}

/** The language of a found video: by its title here, by the speech (automatic subtitles) on its page. */
object VideoLang {
    const val ANY = ""
    const val ONLY = "only"
    const val NOT = "not"
    private val otherScript = setOf("ru", "uk", "be", "kk", "tt", "ja", "ko", "zh", "ar", "hi", "th", "el", "he")

    val all: List<Pair<String, String>> get() = Regions.languages.filter { it.first.isNotEmpty() }.sortedBy { listOf("en", "ru").indexOf(it.first).let { k -> if (k < 0) 9 else k } } +
        listOf("vi" to t("Вьетнамский", "Vietnamese"), "th" to t("Тайский", "Thai"))

    /** Codes as in [all]: "en-US" → "en", old Java codes. */
    fun code(s: String): String = s.lowercase().substringBefore('-').substringBefore('_').let { when (it) { "in" -> "id"; "iw" -> "he"; else -> it } }

    /** Does a video in [lang] ("" — not known) pass? An unknown one is judged by the letters of its title. */
    fun ok(mode: String, langs: Collection<String>, lang: String, title: String): Boolean = when {
        langs.isEmpty() || mode == ANY -> true
        lang.isNotEmpty() -> (code(lang) in langs) == (mode == ONLY)
        mode == NOT -> true
        else -> title.none { it.isLetter() } || langs.any { it !in otherScript }
    }

    /** By the title without tags; "" — cannot tell ("Ferrari SF90"). */
    fun guess(title: String): String {
        val s = title.replace(Regex("[#@]\\S+|https?://\\S+"), " ").trim().ifBlank { title.replace('#', ' ') }
        val g = LangGuess.guess(s)
        if (g in otherScript) return g
        return phone(s) ?: g
    }

    /** The language detector of Android itself (10 and newer), when it is sure. */
    private fun phone(s: String): String? {
        if (Build.VERSION.SDK_INT < 29 || s.count { it.isLetter() } < 12) return null
        return runCatching {
            val r = Lumen.app.getSystemService(TextClassificationManager::class.java).textClassifier.detectLanguage(TextLanguage.Request.Builder(s).build())
            if (r.localeHypothesisCount == 0) null else r.getLocale(0).let { l -> code(l.language).takeIf { r.getConfidenceScore(l) >= 0.7f } }
        }.getOrNull()
    }

    /** Region of the search that brings more videos in the only chosen language. */
    fun country(mode: String, langs: Collection<String>): String = if (mode != ONLY || langs.size != 1) "" else when (langs.first()) {
        "en" -> "US"; "ru" -> "RU"; "uk" -> "UA"; "be" -> "BY"; "kk" -> "KZ"; "de" -> "DE"; "fr" -> "FR"; "es" -> "ES"; "pt" -> "BR"; "it" -> "IT"; "pl" -> "PL"; "tr" -> "TR"
        "ja" -> "JP"; "ko" -> "KR"; "ar" -> "SA"; "hi" -> "IN"; "id" -> "ID"; "vi" -> "VN"; "th" -> "TH"; else -> ""
    }
}

/** The graph of recommendations: from the found videos to those YouTube shows next to them, and on, level by level. */
object RecWalk {
    val PAGES = listOf(30, 60, 120, 200)
    /** Videos of one page the walk goes on from. */
    const val WIDE = 4

    /**
     * Opens at most [pages] pages down to [depth]; every level has its share, so the walk does get deep.
     * [open] gives the fitting recommendations of each of the ids; the answer is (depth, video) without repeats.
     */
    fun <T> walk(seeds: List<String>, depth: Int, pages: Int, idOf: (T) -> String, open: (Int, List<String>) -> List<List<T>>): List<Pair<Int, T>> {
        val seen = seeds.toHashSet()
        val out = ArrayList<Pair<Int, T>>()
        var front = seeds
        var left = pages
        for (d in 1..depth) {
            val now = front.take((left + depth - d) / (depth - d + 1))
            if (now.isEmpty()) break
            left -= now.size
            val got = open(d, now).map { l -> l.filter { seen.add(idOf(it)) } }
            got.forEach { l -> l.forEach { out += d to it } }
            // one from every page in turn: the next level is not all from one video
            front = (0 until WIDE).flatMap { k -> got.mapNotNull { it.getOrNull(k) } }.map(idOf)
        }
        return out
    }
}
