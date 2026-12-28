/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Background music of a retelling, composed on the phone: chords, bass, a plucked pattern and light drums. Nothing is
 * downloaded and nobody else owns it. The same mood always gives the same tune. Pure, no Android.
 */
object RetellMusic {
    const val NONE = ""
    const val AUTO = "auto"
    /** The author's own file. */
    const val OWN = "own"
    const val VOLUME = 25
    const val RATE = 44_100

    /** [chords] — MIDI notes of four chords, two bars each; [arp] — which eighths of a bar are plucked; [drums] — 0 none, 1 light, 2 full. */
    class Mood(val id: String, val emoji: String, val ru: String, val en: String, val bpm: Int, val chords: List<List<Int>>, val arp: String, val drums: Int, val bass: String, val pad: Float, val bright: Float)

    val ALL = listOf(
        Mood("news", "📰", "Новостная", "News", 112, listOf(listOf(57, 60, 64), listOf(53, 57, 60), listOf(55, 59, 62), listOf(52, 55, 59)), "x.xxx.xx", 1, "xxxxxxxx", 0.7f, 0.5f),
        Mood("energy", "🔥", "Энергичная", "Energetic", 126, listOf(listOf(57, 60, 64), listOf(60, 64, 67), listOf(55, 59, 62), listOf(53, 57, 60)), "xxxxxxxx", 2, ".x.x.x.x", 0.6f, 0.8f),
        Mood("inspire", "🌟", "Вдохновляющая", "Inspiring", 104, listOf(listOf(60, 64, 67), listOf(55, 59, 62), listOf(57, 60, 64), listOf(53, 57, 60)), "x.x.x.xx", 1, "x...x...", 1f, 0.6f),
        Mood("calm", "🧘", "Спокойная", "Calm", 76, listOf(listOf(60, 64, 67, 71), listOf(57, 60, 64, 67), listOf(53, 57, 60, 64), listOf(55, 59, 62, 65)), "x..x..x.", 0, "x.......", 1f, 0.3f),
        Mood("mystery", "🕯", "Загадочная", "Mysterious", 84, listOf(listOf(50, 53, 57), listOf(50, 54, 57), listOf(46, 50, 53), listOf(49, 52, 55)), "x....x..", 0, "x...x...", 1f, 0.35f),
        Mood("drama", "🎭", "Драматичная", "Dramatic", 96, listOf(listOf(50, 53, 57), listOf(46, 50, 53), listOf(53, 57, 60), listOf(48, 52, 55)), "xxxxxxxx", 1, "xx.xxx.x", 1f, 0.45f),
        Mood("sad", "🕊", "Грустная", "Sad", 70, listOf(listOf(57, 60, 64), listOf(53, 57, 60), listOf(60, 64, 67), listOf(55, 59, 62)), "x...x.x.", 0, "x.......", 0.9f, 0.25f),
        Mood("fun", "😄", "Весёлая", "Funny", 120, listOf(listOf(60, 64, 67), listOf(57, 60, 64), listOf(62, 65, 69), listOf(55, 59, 62)), "x.xx.xx.", 2, "x..xx.x.", 0.3f, 0.9f)
    )

    fun of(id: String): Mood? = ALL.firstOrNull { it.id == id }

    /** The mood for [choice]; "auto" — by Gemini's answer [heard], else by the [tone] of the voice. Null — no composed music. */
    fun pick(choice: String, heard: String, tone: String): Mood? = when (choice) {
        NONE, OWN -> null
        AUTO -> of(heard.trim().lowercase()) ?: of(when (tone) {
            "excited", "ad" -> "energy"
            "motivational", "warm" -> "inspire"
            "calm", "whisper" -> "calm"
            "mystery" -> "mystery"
            "dramatic", "documentary" -> "drama"
            "sad" -> "sad"
            "humor", "funny", "sarcastic", "tale" -> "fun"
            else -> "news"
        })
        else -> of(choice)
    }

    /** Asked together with the lines when Gemini picks the music. */
    val RULE get() = "\n\nМУЗЫКА: в поле music напиши настроение фоновой музыки к этой новости, одно слово из списка: ${ALL.joinToString(", ") { it.id }}. О трагедиях — sad или calm."

    private fun hz(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    /** Eight bars of [m] that go round without a seam: tails past the end are heard at the beginning. */
    fun loop(m: Mood, rate: Int = RATE): ShortArray {
        val step = 60.0 / m.bpm / 2
        val n = (step * 64 * rate).toInt()
        val b = FloatArray(n)
        val sine = FloatArray(4096) { sin(2 * PI * it / 4096).toFloat() }
        fun wave(phase: Double): Float = sine[((phase - Math.floor(phase)) * 4096).toInt() and 4095]
        /** A tone of [secs] from eighth [at]: [env] by seconds, [over] — loudness of the harmonics. */
        fun tone(at: Double, midi: Int, secs: Double, amp: Float, over: FloatArray, detune: Double = 0.0, env: (Double) -> Float) {
            val start = (at * step * rate).toInt()
            val f = hz(midi) * (1 + detune) / rate
            for (i in 0 until (secs * rate).toInt()) {
                var v = 0f
                for (h in over.indices) if (f * (h + 1) < 0.4) v += over[h] * wave(f * (h + 1) * i)
                b[(start + i) % n] += v * amp * env(i.toDouble() / rate)
            }
        }
        val padTone = floatArrayOf(1f, 0.45f * m.bright, 0.3f * m.bright, 0.15f * m.bright)
        val pluckTone = floatArrayOf(1f, 0.5f * m.bright, 0.35f * m.bright, 0.2f * m.bright, 0.12f * m.bright)
        val bassTone = floatArrayOf(1f, 0.35f, 0.12f)
        val long = step * 16
        m.chords.forEachIndexed { c, notes ->
            val at = c * 16.0
            for (x in notes) for (d in doubleArrayOf(-0.0025, 0.0025)) tone(at, x, long + 0.6, 0.045f * m.pad, padTone, d) { t ->
                (min(1.0, t / 0.35) * min(1.0, max(0.0, long + 0.6 - t) / 0.6)).toFloat()
            }
            for (s in 0 until 16) {
                if (m.bass[s % 8] == 'x') {
                    val len = step * if (m.bass.count { it == 'x' } <= 2) 3.2 else 0.9
                    tone(at + s, notes[0] - 24 + if (notes[0] < 52) 12 else 0, len, 0.2f, bassTone) { t -> (min(1.0, t / 0.008) * exp(-t * 1.2 / len) * min(1.0, (len - t) / 0.03)).toFloat() }
                }
                if (m.arp[s % 8] == 'x') {
                    // up the chord and back, an octave higher in the second bar
                    val up = notes + (notes[0] + 12)
                    val k = s % (up.size * 2 - 2)
                    val note = up[if (k < up.size) k else up.size * 2 - 2 - k] + 12 + if (c % 2 == 1 && s >= 8) 12 else 0
                    tone(at + s, note, 0.9, 0.075f, pluckTone) { t -> (min(1.0, t / 0.004) * exp(-t * 5.5) * min(1.0, (0.9 - t) / 0.05)).toFloat() }
                }
            }
        }
        if (m.drums > 0) {
            var seed = 7L
            fun noise(): Float { seed = (seed * 1103515245 + 12345) and 0x7fffffff; return seed.toFloat() / 0x3fffffff - 1f }
            fun hit(at: Double, secs: Double, amp: Float, decay: Double, smooth: Float) {
                val start = (at * step * rate).toInt()
                var low = 0f
                for (i in 0 until (secs * rate).toInt()) {
                    val x = noise()
                    low += (x - low) * smooth
                    b[(start + i) % n] += (x - low) * amp * exp(-i * decay / rate).toFloat()
                }
            }
            for (s in 0 until 64) {
                if (if (m.drums == 2) s % 2 == 0 else s % 8 == 0 || s % 8 == 5) {
                    val start = (s * step * rate).toInt()
                    var ph = 0.0
                    for (i in 0 until rate / 4) {
                        val t = i.toDouble() / rate
                        ph += (48 + 110 * exp(-t * 32)) / rate
                        b[(start + i) % n] += wave(ph) * (if (m.drums == 2) 0.3f else 0.22f) * (exp(-t * 13) * min(1.0, (0.25 - t) / 0.02)).toFloat()
                    }
                }
                if (s % 4 == 2 && s % 8 != 2 || m.drums == 2 && s % 4 == 2) hit(s.toDouble(), 0.16, if (m.drums == 2) 0.11f else 0.07f, 26.0, 0.25f)
                hit(s.toDouble(), 0.05, if (s % 2 == 1) 0.05f else 0.025f, 90.0, 0.6f)
            }
        }
        // a little room: two echoes, round the seam as well
        val dry = b.copyOf()
        for ((d, g) in listOf(step * 1.5 to 0.22f, step * 3 to 0.1f)) {
            val off = (d * rate).toInt()
            for (i in 0 until n) b[(i + off) % n] += dry[i] * g
        }
        val peak = b.maxOf { abs(it) }.coerceAtLeast(1e-6f)
        return ShortArray(n) { (b[it] / peak * 0.85f * 32767).toInt().toShort() }
    }

    /** [ms] of [m]: its loop again and again, the very beginning rises softly. */
    fun render(m: Mood, ms: Long, rate: Int = RATE): ShortArray {
        val l = loop(m, rate)
        val rise = rate / 20
        return ShortArray((ms * rate / 1000).toInt()) { i -> if (i < rise) (l[i % l.size] * i / rise).toShort() else l[i % l.size] }
    }
}
