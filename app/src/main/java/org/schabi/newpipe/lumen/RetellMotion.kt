/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lively pictures of a retelling: a new shot about every two seconds (a card flies in, the camera runs along the photo or
 * comes closer), numbers said by the voice pop up, emoji jump out, a bar shows how much is left. Everything is ordinary
 * blocks with keyframes, so it can be changed in the full editor. Pure, no Android.
 */
object RetellMotion {
    /** How long one shot lasts, about. */
    const val SHOT_MS = 2000L
    private const val IN_MS = 380L
    const val BAR = "retell_bar.png"
    private const val PIC_Y = 0.45f
    private const val SMALL = 0.2f

    /** Pieces of [fromMs, toMs) near [SHOT_MS] each. */
    fun cuts(fromMs: Long, toMs: Long): List<LongRange> {
        val len = toMs - fromMs
        val n = max(1, (len.toDouble() / SHOT_MS).roundToInt())
        return (0 until n).map { fromMs + len * it / n until fromMs + len * (it + 1) / n }
    }

    private fun image(at: Long, len: Long, file: String, ratio: Float, keys: List<EKey>, look: String = "plain", anim: String = "none"): EBlock {
        val rest = keys.last()
        return EBlock("", "image", at, len, x = rest.x, y = rest.y, w = rest.w, ratio = ratio, rot = rest.rot, animIn = anim, animOut = "none", look = look, file = file, keys = keys)
    }

    /** The pictures of [slides] in a frame [fr] times as tall as it is wide. */
    fun pictures(slides: List<RtSlide>, a: RtArticle, fr: Float): List<EBlock> {
        val out = ArrayList<EBlock>()
        val times = HashMap<Int, Int>()
        val all = slides.flatMap { s -> cuts(s.fromMs, s.toMs).map { s.pic to it } }
        all.forEachIndexed { k, (n, t) ->
            val pic = a.pics.getOrNull(n) ?: return@forEachIndexed
            val shot = times[n] ?: 0
            times[n] = shot + 1
            val first = k == 0
            // the shot before stays under the new one while that is coming in
            val len = t.last + 1 - t.first + if (k < all.lastIndex) IN_MS + 100 else 0
            val shape = pic.h.toFloat() / max(1, pic.w)
            val side = if (k % 2 == 0) 1f else -1f
            val file = Retell.picFile(n)
            if (shape >= 1.3f || shot % 2 == 1) {
                // the whole frame is the photo: the camera runs along it, or up a tall one
                val keys = if (shape >= 1.3f) {
                    val w = 1.35f
                    // room between the edge of the photo and the edge of the frame
                    val free = (w - 1f) / 2
                    val far = free * 0.9f * side
                    if (shot % 2 == 0) listOf(EKey(0, 0.5f, 0.5f + far, w, 0f, 1f), EKey(len, 0.5f, 0.5f - far, w, 0f, 1f))
                    else listOf(EKey(0, 0.5f, 0.5f, 1.45f, 0f, 1f), EKey(min(IN_MS, len / 2), 0.5f, 0.5f, 1.2f, 0f, 1f), EKey(len, 0.5f, 0.5f, 1.02f, 0f, 1f))
                } else {
                    val far = 0.36f * side
                    listOf(EKey(0, 0.5f + far, 0.5f, 2f, 0f, 1f), EKey(len, 0.5f - far, 0.5f, 2f, 0f, 1f))
                }
                out += image(t.first, len, file, if (shape >= 1.3f) fr else fr / 2, keys, anim = if (first) "none" else "zoom")
                return@forEachIndexed
            }
            // the blurred copy drifts slowly behind the card
            out += image(t.first, len, Retell.backFile(n), fr, listOf(EKey(0, 0.5f - 0.05f * side, 0.5f, 1.15f, 0f, 1f), EKey(len, 0.5f + 0.05f * side, 0.5f, 1.35f, 0f, 1f)), anim = if (first) "none" else "fade")
            val ratio = max(shape, 0.7f)
            val rest = EKey(IN_MS, 0.5f, PIC_Y, 0.88f, 1.5f * side, 1f)
            // in: from a side, from below, from above, out of the depth; then past the place a little and back
            val from = when ((k / 2) % 4) {
                0 -> rest.copy(x = 0.5f + 1.1f * side, rot = 14f * side)
                1 -> rest.copy(y = 1.45f, rot = -10f * side)
                2 -> rest.copy(y = -0.5f, rot = 10f * side)
                else -> rest.copy(w = 0.3f, rot = -25f * side, opacity = 0f)
            }.copy(atMs = 0)
            val over = rest.copy(atMs = IN_MS * 7 / 10, x = 0.5f - (from.x - 0.5f) * 0.03f, y = PIC_Y - (from.y - PIC_Y) * 0.03f, w = 0.92f, rot = -1f * side)
            val last = EKey(len, 0.5f, PIC_Y, 0.98f, -1.5f * side, 1f)
            val keys = if (len < IN_MS * 2) listOf(from, rest.copy(atMs = len / 2), last) else listOf(from, over, rest, last)
            // the very first frame is what people see before the video starts: the picture is already there
            out += image(t.first, len, file, ratio, if (first) listOf(rest.copy(atMs = 0, w = 0.8f), over.copy(atMs = 250), last) else keys, "card")
        }
        return out
    }

    private val NUMBER = Regex("(?<![\\p{L}\\d])[$€₽£]?\\d+(?:[ \\u00A0]\\d{3})*(?:[.,]\\d+)?(?:\\s?(?:%|‰|°C?|[$€₽£])|\\s(?:проц[а-я]*|тыс[а-я]*|млн|млрд|миллион[а-я]*|миллиард[а-я]*|руб[а-я]*|доллар[а-я]*|евро|percent|million|billion|thousand|dollars|euros)(?![\\p{L}]))?", RegexOption.IGNORE_CASE)

    /** The number of a line worth showing large, and where in the line it is said (0..1); a year alone is not. */
    fun number(text: String): Pair<String, Float>? = NUMBER.findAll(text)
        .filterNot { Regex("(19|20)\\d\\d").matches(it.value) || Regex("\\d").matches(it.value) }
        .maxByOrNull { m -> m.value.length + if (m.value.any { !it.isDigit() && !it.isWhitespace() }) 10 else 0 }
        ?.let { it.value.trim() to it.range.first.toFloat() / max(1, text.length) }

    /** Numbers and emoji over the pictures at the moments of the [lines]; [low] — the subtitles are in the lower half. */
    fun accents(lines: List<RLine>, endMs: Long, low: Boolean): List<EBlock> {
        val out = ArrayList<EBlock>()
        lines.sortedBy { it.startMs }.forEachIndexed { k, l ->
            val side = if (k % 2 == 0) 1f else -1f
            val len = l.endMs - l.startMs
            fun add(at: Long, most: Long, make: (Long, Long) -> EBlock) {
                val ms = min(most, endMs - at)
                if (ms >= 700) out += make(at, ms)
            }
            number(l.text)?.let { (s, at) ->
                add(l.startMs + (len * at).toLong(), 1800) { t, ms ->
                    EBlock("", "text", t, ms, 0.5f, if (low) 0.63f else 0.7f, min(0.8f, 0.28f + s.length * 0.035f), 0.3f, rot = -4f * side, animIn = "pop", animOut = "zoom", look = "accent", text = s, emph = "pulse")
                }
            }
            if (l.emoji.isNotBlank()) add(l.startMs + min(300L, len / 4), 1700) { t, ms ->
                EBlock("", "emoji", t, ms, 0.5f + 0.34f * side, 0.27f, SMALL, 1f, animIn = "spin", animOut = "pop", text = l.emoji, emph = if (k % 2 == 0) "bounce" else "wiggle")
            }
        }
        return out
    }

    /** A thin line along the top edge that grows to the end of the video. */
    fun bar(endMs: Long): EBlock = image(0, endMs, BAR, 0.05f, listOf(EKey(0, -0.5f, -0.005f, 1f, 0f, 1f), EKey(endMs, 0.5f, -0.005f, 1f, 0f, 1f)))

    // ---------- a voice without long pauses ----------

    /** A pause inside a line longer than this is shortened to it. */
    const val PAUSE_MS = 180L
    /** Silence between two lines (each has a little of its own at its ends). */
    const val GAP_MS = 40L

    /** [p] with its pauses at most [PAUSE_MS]; the words move with their sound. */
    fun tight(p: Remake.Piece, rate: Int): Remake.Piece {
        val sp = Studio.speechSpans(p.pcm, rate, minPauseMs = PAUSE_MS.toInt() + 60)
        if (sp.size < 2) return p
        // what is thrown away, in samples: the middle of every long pause
        val cut = sp.zipWithNext().mapNotNull { (a, b) ->
            val from = ((a.endMs + PAUSE_MS / 2) * rate / 1000).toInt()
            val to = ((b.startMs - PAUSE_MS / 2) * rate / 1000).toInt()
            if (to > from) from until to else null
        }.filter { it.last < p.pcm.size }
        if (cut.isEmpty()) return p
        val out = ShortArray(p.pcm.size - cut.sumOf { it.last + 1 - it.first })
        var at = 0
        var o = 0
        for (c in cut) {
            p.pcm.copyInto(out, o, at, c.first)
            o += c.first - at
            at = c.last + 1
        }
        p.pcm.copyInto(out, o, at, p.pcm.size)
        fun moved(ms: Long): Long {
            val s = ms * rate / 1000
            return (s - cut.sumOf { c -> (s - c.first).coerceIn(0L, (c.last + 1 - c.first).toLong()) }) * 1000 / rate
        }
        return Remake.Piece(out, p.words.map { w -> val a = moved(w.startMs); w.copy(startMs = a, endMs = max(a + 1, moved(w.endMs))) })
    }

    /** Lines of [lens] ms one right after another; all of them a little faster, up to [maxTempo], when they are longer than [durMs]. */
    fun pack(lens: List<Long>, durMs: Long, maxTempo: Double): List<Remake.Slot> {
        val room = max(1L, durMs - Remake.TAIL_MS - GAP_MS * (lens.size - 1).coerceAtLeast(0))
        val tempo = (lens.sum().toDouble() / room).coerceIn(1.0, maxTempo.coerceIn(1.0, 2.0))
        var at = 0L
        return lens.map { l -> Remake.Slot(at, (l / tempo).toLong(), tempo).also { at += it.lenMs + GAP_MS } }
    }
}
