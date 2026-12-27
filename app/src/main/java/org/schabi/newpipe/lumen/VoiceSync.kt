/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Finds every word of a known text in its recording, on the phone, without a network or a language model
 * (forced alignment). The letters of the text are the states of a chain, a silence may stand between words; the sound is
 * cut into 10 ms frames with mel cepstra. The first pass tells only vowels, hissing, stops and silence apart; then
 * the sound of every letter is learnt from this very recording and the path is found again, several times over.
 * It needs no training data, so any alphabet written by sound works. Measured on synthetic speech with
 * known marks (Tatar, Russian, English): the middle error of a word start is under 10 ms, the largest 100 ms.
 *
 * The same chain hears directions read aloud before the text: they stand in front as words that may be skipped.
 * Pure, no Android.
 */
object VoiceSync {
    /** [words]: a place for every given word; [lead]: directions were said before the first of them. */
    class Found(val words: List<Span>, val lead: Boolean)

    private const val COEF = 13
    private const val DIM = COEF * 2
    private const val BANDS = 26
    private const val PASSES = 6
    private const val HOP_MS = 10
    /** Directions read aloud take at least this long. */
    private const val LEAD_MS = 1000L
    /** A longer grid (frames × states) is not worth the memory of a phone. */
    private const val MAX_CELLS = 70_000_000L

    private const val VOWELS = "аеёиоуыэюяәөүіїєaeiouyáéíóúàèìòùâêîôûäöüëïãõåæøąęıаэ"
    private const val HISS = "сшщчцзжҗsczxçşšžćč"
    private const val STOPS = "ктпқкхфһғkptqfhґ"

    /** Sound classes the first pass starts from. */
    private fun kind(c: Char): Int = when (c) {
        '_' -> 0
        in VOWELS -> 1
        in HISS -> 2
        in STOPS -> 3
        else -> 4
    }

    // expected loudness against the loud frames (ln), its spread; the first cepstral slope (low = hissing), its spread
    private val START = arrayOf(
        floatArrayOf(-11f, 2.5f, 0f, 1.5f), floatArrayOf(-1.5f, 2f, .4f, .8f), floatArrayOf(-4f, 2.5f, -1.6f, .8f),
        floatArrayOf(-6f, 3f, -.6f, 1f), floatArrayOf(-3f, 2.5f, .4f, .9f)
    )

    /** Letters that are heard; a figure is a whole word, so it takes several places. */
    fun letters(word: String): String = buildString {
        for (c in word.lowercase()) when {
            c == 'ь' || c == 'ъ' -> Unit
            c.isLetter() -> append(c)
            c.isDigit() -> append("####")
        }
    }.ifEmpty { "#" }

    /**
     * Places of [words] in [pcm]; [notes] are the words of the directions that must not be heard (any tail of them may
     * have been read). Null when the recording is too short or too long for the text or the result makes no sense.
     */
    fun find(words: List<String>, pcm: ShortArray, rate: Int, notes: List<String> = emptyList()): Found? {
        if (words.isEmpty() || rate < 8000) return null
        val f = features(pcm, rate) ?: return null
        val frames = f.loud.size
        // states: silence, letters of a word, silence, letters …
        val all = notes + words
        val text = StringBuilder("_")
        val first = IntArray(all.size)
        val last = IntArray(all.size)
        all.forEachIndexed { i, w ->
            first[i] = text.length
            text.append(letters(w))
            last[i] = text.length - 1
            text.append('_')
        }
        val n = text.length
        val own = words.sumOf { letters(it).length }
        if (frames < own + words.size || frames.toLong() * n > MAX_CELLS) return null
        val signs = text.toSet().sorted()
        val sign = IntArray(n) { signs.indexOf(text[it]) }
        val quiet = BooleanArray(n) { text[it] == '_' }
        val entries = (0..notes.size).map { first[it] - 1 }
        var fit = startFit(f, signs)
        var path = best(fit, signs.size, sign, quiet, entries, frames) ?: return null
        repeat(PASSES) {
            fit = learn(f, signs, sign, path)
            path = best(fit, signs.size, sign, quiet, entries, frames) ?: return null
        }
        val hop = rate * HOP_MS / 1000
        val from = IntArray(n) { -1 }
        val to = IntArray(n)
        for (t in 0 until frames) { val s = path[t]; if (from[s] < 0) from[s] = t; to[s] = t + 1 }
        val out = words.indices.map { i ->
            val k = i + notes.size
            // by whole samples: 10 ms of 22 050 Hz is not a round number
            Span(from[first[k]].toLong() * hop * 1000 / rate, to[last[k]].toLong() * hop * 1000 / rate)
        }
        // words squeezed to nothing: the text is not what is said
        val squeezed = words.indices.count { out[it].ms <= (letters(words[it]).length + 1) * HOP_MS.toLong() }
        if (words.size >= 4 && squeezed * 4 > words.size) return null
        return Found(out, notes.indices.any { from[first[it]] >= 0 })
    }

    private class Sound(val data: FloatArray, val loud: FloatArray)

    private fun features(pcm: ShortArray, rate: Int): Sound? {
        val hop = rate * HOP_MS / 1000
        val win = rate / 40
        val frames = (pcm.size - win) / hop + 1
        if (frames < 10) return null
        var size = 1
        while (size < win) size *= 2
        val hamming = FloatArray(win) { (0.54 - 0.46 * cos(2 * PI * it / (win - 1))).toFloat() }
        // mel triangles 80 … 7600 Hz
        fun mel(h: Double) = 2595 * log10(1 + h / 700)
        val top = min(7600.0, rate / 2.0 - 100)
        val edge = IntArray(BANDS + 2) { i ->
            val m = mel(80.0) + (mel(top) - mel(80.0)) * i / (BANDS + 1)
            ((size + 1) * 700 * (10.0.pow(m / 2595) - 1) / rate).toInt()
        }
        val dct = Array(COEF) { c -> FloatArray(BANDS) { k -> cos(PI * c * (k + 0.5) / BANDS).toFloat() } }
        val loud = FloatArray(frames)
        val cep = FloatArray(frames * COEF)
        val re = FloatArray(size)
        val im = FloatArray(size)
        val bands = FloatArray(BANDS)
        for (t in 0 until frames) {
            re.fill(0f)
            im.fill(0f)
            var sum = 0.0
            for (k in 0 until win) {
                val at = t * hop + k
                val v = pcm[at] / 32768f - (if (at > 0) 0.97f * pcm[at - 1] / 32768f else 0f)
                sum += v * v
                re[k] = v * hamming[k]
            }
            loud[t] = ln(sum / win + 1e-10).toFloat()
            SpectralGate.fft(re, im, false)
            for (b in 0 until BANDS) {
                var e = 0.0
                val (l, m, r) = Triple(edge[b], edge[b + 1], edge[b + 2])
                for (k in l until r) {
                    val w = if (k < m) (k - l).toDouble() / max(1, m - l) else (r - k).toDouble() / max(1, r - m)
                    e += w * (re[k] * re[k] + im[k] * im[k]) / size
                }
                bands[b] = ln(e + 1e-10).toFloat()
            }
            for (c in 0 until COEF) {
                var s = 0f
                for (b in 0 until BANDS) s += bands[b] * dct[c][b]
                cep[t * COEF + c] = s
            }
        }
        val data = FloatArray(frames * DIM)
        for (t in 0 until frames) for (c in 0 until COEF) {
            data[t * DIM + c] = cep[t * COEF + c]
            if (t in 2 until frames - 2) data[t * DIM + COEF + c] = (2 * (cep[(t + 2) * COEF + c] - cep[(t - 2) * COEF + c]) +
                cep[(t + 1) * COEF + c] - cep[(t - 1) * COEF + c]) / 5
        }
        // loudness against the loud frames; the features are levelled by the speech, not by the pauses
        val peak = loud.sortedArray()[(frames * 0.95).toInt().coerceAtMost(frames - 1)]
        for (t in 0 until frames) loud[t] -= peak
        for (d in 0 until DIM) {
            var n = 0
            var s = 0.0
            var q = 0.0
            for (t in 0 until frames) if (loud[t] > -9) { val v = data[t * DIM + d].toDouble(); n++; s += v; q += v * v }
            val mean = s / max(1, n)
            val dev = Math.sqrt(max(0.0, q / max(1, n) - mean * mean)) + 1e-6
            for (t in 0 until frames) data[t * DIM + d] = ((data[t * DIM + d] - mean) / dev).toFloat()
        }
        return Sound(data, loud)
    }

    /** Frames × signs: how well each frame suits each sign, by the broad classes. */
    private fun startFit(f: Sound, signs: List<Char>): FloatArray {
        val k = signs.size
        val out = FloatArray(f.loud.size * k)
        for ((s, c) in signs.withIndex()) {
            val g = START[kind(c)]
            val norm = ln(g[1]) + ln(g[3])
            for (t in f.loud.indices) {
                val a = (max(f.loud[t], -14f) - g[0]) / g[1]
                val b = (f.data[t * DIM + 1] - g[2]) / g[3]
                out[t * k + s] = -.5f * (a * a + b * b) - norm
            }
        }
        return out
    }

    /** The same, by the frames every sign got on [path]; a rare letter leans on its class. */
    private fun learn(f: Sound, signs: List<Char>, sign: IntArray, path: IntArray): FloatArray {
        val k = signs.size
        val kinds = IntArray(k) { kind(signs[it]) }
        val n = IntArray(k)
        val sum = Array(k) { DoubleArray(DIM) }
        val sq = Array(k) { DoubleArray(DIM) }
        for (t in path.indices) {
            val s = sign[path[t]]
            n[s]++
            for (d in 0 until DIM) { val v = f.data[t * DIM + d].toDouble(); sum[s][d] += v; sq[s][d] += v * v }
        }
        val out = FloatArray(path.size * k)
        val all = (0 until k).toList()
        for (s in 0 until k) {
            val kin = all.filter { kinds[it] == kinds[s] }.let { l -> if (l.sumOf { n[it] } > 5) l else all }
            val kn = kin.sumOf { n[it] }.toDouble()
            val mu = FloatArray(DIM)
            val inv = FloatArray(DIM)
            var norm = 0.0
            for (d in 0 until DIM) {
                val pm = kin.sumOf { sum[it][d] } / kn
                val pv = max(0.0, kin.sumOf { sq[it][d] } / kn - pm * pm) + .05
                val m = (sum[s][d] + PRIOR * pm) / (n[s] + PRIOR)
                val v = (max(0.0, sq[s][d] - 2 * m * sum[s][d] + n[s] * m * m) + PRIOR * pv) / (n[s] + PRIOR) + .05
                mu[d] = m.toFloat()
                inv[d] = (1 / v).toFloat()
                norm += ln(v)
            }
            val c = (.5 * norm).toFloat()
            for (t in path.indices) {
                var q = 0f
                val o = t * DIM
                for (d in 0 until DIM) { val x = f.data[o + d] - mu[d]; q += x * x * inv[d] }
                out[t * k + s] = (-.5f * q - c) * .5f
            }
        }
        return out
    }

    private const val PRIOR = 15.0

    /**
     * The best path through the states: stay, go on, or skip a silence. Starts at any of [entries]
     * (silences between the words of the directions, the last one stands before the text), may leave the directions at any of
     * them for the text, ends at the end.
     */
    private fun best(fit: FloatArray, signs: Int, sign: IntArray, quiet: BooleanArray, entries: List<Int>, frames: Int): IntArray? {
        val n = sign.size
        val bad = -1e15f
        var cur = FloatArray(n) { bad }
        var next = FloatArray(n)
        for (e in entries) { cur[e] = fit[sign[e]]; cur[e + 1] = fit[sign[e + 1]] - 1 }
        val back = ByteArray(frames * n)
        val gate = entries.last()
        val jump = if (entries.size > 1) IntArray(frames) else null
        for (t in 1 until frames) {
            val o = t * signs
            val b = t * n
            for (s in 0 until n) {
                var v = cur[s] + if (quiet[s]) -.02f else -.12f
                var k = 0
                if (s >= 1) { val g = cur[s - 1] + if (quiet[s - 1]) -1.5f else -2.2f; if (g > v) { v = g; k = 1 } }
                if (s >= 2 && quiet[s - 1]) { val g = cur[s - 2] - 2.5f; if (g > v) { v = g; k = 2 } }
                if (s == gate && jump != null) for (e in entries) {
                    if (e < gate && cur[e] - 4f > v) { v = cur[e] - 4f; k = 3; jump[t] = gate - e }
                }
                next[s] = v + fit[o + sign[s]]
                back[b + s] = k.toByte()
            }
            val x = cur; cur = next; next = x
        }
        var s = if (cur[n - 1] >= cur[n - 2]) n - 1 else n - 2
        if (cur[s] < bad / 2) return null
        val path = IntArray(frames)
        for (t in frames - 1 downTo 0) { path[t] = s; s -= if (back[t * n + s] == 3.toByte()) jump!![t] else back[t * n + s].toInt() }
        return path
    }

    // ---------- a voiced chunk ----------

    /** Sound of a chunk without the directions that were read aloud, and the words of its scenes ([lead] ms were cut off). */
    class Synced(val pcm: ShortArray, val scenes: List<List<SWord>>, val lead: Long)

    /** Words of the scenes of [c] as they are said in [pcm]; [style] is the direction that was sent with the text. */
    fun chunk(says: List<String>, c: GeminiVoice.Chunk, pcm: ShortArray, rate: Int, lang: String = "", style: String = ""): Synced? {
        val per = c.scenes.map { Studio.tokens(says[it]) }
        val flat = per.flatten()
        val notes = if (style.isBlank()) emptyList() else Studio.tokens(GeminiVoice.script("", style))
        val own = flat.map { said(it, lang) }
        val heard = find(own, pcm, rate, notes) ?: return null
        // a breath or the first sound taken for the directions: nobody says them that fast
        val f = if (heard.lead && heard.words.first().startMs < LEAD_MS) find(own, pcm, rate) ?: return null else heard
        val start = f.words.first().startMs
        // a breath before the first word stays
        val cut = if (f.lead) max(0L, start - 80) else 0L
        val out = ArrayList<List<SWord>>()
        var k = 0
        for (p in per) out += p.map { w -> f.words[k++].let { SWord(w, it.startMs - cut, max(it.startMs + 1, it.endMs) - cut) } }
        return Synced(if (cut > 0) pcm.copyOfRange((cut * rate / 1000).toInt().coerceAtMost(pcm.size), pcm.size) else pcm, out, cut)
    }

    /** The text for the voice: Tatar figures in words, see [TatarSay]. */
    fun said(text: String, lang: String): String = if (lang == "tt") TatarSay.say(text) else text
}
