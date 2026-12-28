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
    /** Average loudness of a tune, a fraction of the full scale. */
    private const val LEVEL = 0.17f

    /**
     * [notes] — four chords as MIDI notes, two bars each; [arp] and [bass] — which eighths of a bar are played; [drums] — "none", "light",
     * "full" or a kit of [KITS]; [inst] plays the chords in the [order] updown, up, down, zig or chord (all at once); [lead] plays the
     * [melody] over them: 16 eighths, a digit is a note of the chord; [swing] — how late the off-beats are, a fraction of an eighth.
     */
    data class Mood(
        val id: String, val group: String, val emoji: String, val ru: String, val en: String, val bpm: Int, val notes: String, val arp: String, val drums: String,
        val bass: String, val pad: Float, val bright: Float, val inst: String = "pluck", val order: String = "updown", val lead: String = "", val melody: String = "",
        val swing: Float = 0f
    ) {
        val chords: List<List<Int>> get() = notes.split(' ').map { c -> c.split(',').map { it.toInt() } }
    }

    /** An instrument: loudness of its partials, their [ratios] (null — harmonics), [decay] a second, length and the rise in seconds. */
    private class Inst(val over: FloatArray, val decay: Double, val secs: Double, val rise: Double = 0.004, val amp: Float = 0.075f, val ratios: DoubleArray? = null, val shift: Int = 0)

    private fun inst(id: String, k: Float): Inst = when (id) {
        "piano" -> Inst(floatArrayOf(1f, 0.6f * k + 0.1f, 0.4f * k, 0.28f * k, 0.18f * k, 0.1f * k), 2.8, 1.6)
        "guitar" -> Inst(floatArrayOf(1f, 0.9f * k + 0.1f, 0.7f * k, 0.45f * k, 0.35f * k, 0.25f * k, 0.15f * k), 4.0, 1.1, 0.002, 0.065f)
        "marimba" -> Inst(floatArrayOf(1f, 0.35f * k + 0.05f, 0.12f * k), 8.0, 0.6, 0.002, 0.1f, doubleArrayOf(1.0, 3.98, 9.2))
        "bell" -> Inst(floatArrayOf(1f, 0.35f, 0.3f * k, 0.15f * k), 2.0, 2.2, 0.003, 0.055f, doubleArrayOf(1.0, 2.0, 2.76, 5.4))
        "box" -> Inst(floatArrayOf(1f, 0.3f * k, 0.15f * k), 3.4, 1.4, 0.002, 0.06f, doubleArrayOf(1.0, 3.0, 6.2), 12)
        "organ" -> Inst(floatArrayOf(1f, 0.7f, 0.35f * k, 0.4f * k, 0f, 0.2f * k), 0.8, 0.55, 0.012, 0.045f)
        "synth" -> Inst(FloatArray(9) { h -> if (h == 0) 1f else (0.3f + 0.9f * k) / (h + 1) }, 5.0, 0.7, 0.004, 0.06f)
        "strings" -> Inst(FloatArray(7) { h -> if (h == 0) 1f else (0.4f + 0.7f * k) / (h + 1) }, 1.0, 0.9, 0.07, 0.05f)
        "flute" -> Inst(floatArrayOf(1f, 0.18f, 0.1f * k), 0.7, 1.0, 0.06, 0.075f)
        "chip" -> Inst(floatArrayOf(1f, 0f, 0.33f, 0f, 0.2f, 0f, 0.14f * k), 6.0, 0.4, 0.002, 0.05f)
        else -> Inst(floatArrayOf(1f, 0.5f * k, 0.35f * k, 0.2f * k, 0.12f * k), 5.5, 0.9)
    }
    val INSTS = listOf("pluck", "piano", "guitar", "marimba", "bell", "box", "organ", "synth", "strings", "flute", "chip")
    val ORDERS = listOf("updown", "up", "down", "zig", "chord")

    /** A bar in sixteenths: the kick, the snare and the hat. */
    val KITS: Map<String, Triple<String, String, String>> = mapOf(
        "four" to Triple("x...x...x...x...", "....x.......x...", "..x...x...x...x."),
        "rock" to Triple("x.......x.x.....", "....x.......x...", "x.x.x.x.x.x.x.x."),
        "break" to Triple("x.x.......xx....", "....x..x.x..x...", "x.x.x.x.x.x.x.x."),
        "trap" to Triple("x.....x...x.....", "........x.......", "x.x.x.xxx.x.xxx."),
        "half" to Triple("x.........x.....", "........x.......", "x...x...x...x..."),
        "lofi" to Triple("x.....x...x.....", "....x.......x...", "x.x.x.x.x.x.x.x."),
        "march" to Triple("x.......x.......", "x..xx.x.x..xxxxx", ""),
        "heart" to Triple("x..x............", "", ""),
        "toms" to Triple("x..x..x.x..x..x.", "............x...", ""),
        "clap" to Triple("", "....x.......x...", "..x...x...x...x."),
        "shaker" to Triple("", "", "x.xxx.xxx.xxx.xx")
    )

    val ALL: List<Mood> get() = RetellTunes.ALL

    fun of(id: String): Mood? = ALL.firstOrNull { it.id == id }

    /**
     * The tune for [choice]; "auto" — of the mood by Gemini's answer [heard], else by the [tone] of the voice, and the [title] picks one of
     * the ten, always the same for it. Null — no composed music.
     */
    fun pick(choice: String, heard: String, tone: String, title: String = ""): Mood? = when (choice) {
        NONE, OWN -> null
        AUTO -> {
            val h = heard.trim().lowercase()
            val g = h.takeIf { x -> RetellTunes.GROUPS.any { it.id == x } } ?: when (tone) {
                "excited", "ad" -> "energy"
                "motivational", "warm" -> "inspire"
                "calm", "whisper" -> "calm"
                "mystery" -> "mystery"
                "dramatic", "documentary" -> "drama"
                "sad" -> "sad"
                "humor", "funny", "sarcastic", "tale" -> "fun"
                else -> "news"
            }
            RetellTunes.inGroup(g).let { if (title.isBlank()) it.first() else it[Math.floorMod(title.trim().hashCode(), it.size)] }
        }
        else -> of(choice)
    }

    /** Asked together with the lines when Gemini picks the music. */
    val RULE get() = "\n\nМУЗЫКА: в поле music напиши настроение фоновой музыки к этой новости, одно слово из списка: ${RetellTunes.GROUPS.joinToString(", ") { it.id }}. " +
        "tech — технологии и наука, lounge — отдых, мода, культура. О трагедиях — только sad или calm."

    private fun hz(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    /** Eight bars of [m] that go round without a seam: tails past the end are heard at the beginning. */
    fun loop(m: Mood, rate: Int = RATE): ShortArray {
        val step = 60.0 / m.bpm / 2
        val n = (step * 64 * rate).toInt()
        val b = FloatArray(n)
        val sine = FloatArray(4096) { sin(2 * PI * it / 4096).toFloat() }
        fun wave(phase: Double): Float = sine[((phase - Math.floor(phase)) * 4096).toInt() and 4095]
        /** A tone of [secs] from eighth [at]: [env] by seconds, [over] — loudness of the harmonics. */
        fun tone(at: Double, midi: Int, secs: Double, amp: Float, over: FloatArray, detune: Double = 0.0, ratios: DoubleArray? = null, env: (Double) -> Float) {
            val start = (at * step * rate).toInt()
            val f = hz(midi) * (1 + detune) / rate
            for (i in 0 until (secs * rate).toInt()) {
                var v = 0f
                for (h in over.indices) { val g = f * (ratios?.get(h) ?: (h + 1.0)); if (g < 0.4 && over[h] != 0f) v += over[h] * wave(g * i) }
                b[(start + i) % n] += v * amp * env(i.toDouble() / rate)
            }
        }
        val padTone = floatArrayOf(1f, 0.45f * m.bright, 0.3f * m.bright, 0.15f * m.bright)
        /** The off-beats of a swinging tune come later. */
        fun late(s: Double): Double = if (Math.floorMod(s.toInt(), 2) == 1) s + m.swing else s
        fun play(k: Inst, at: Double, note: Int, amp: Float) = tone(late(at), note + k.shift, k.secs, k.amp * amp, k.over, ratios = k.ratios) { t ->
            (min(1.0, t / k.rise) * exp(-t * k.decay) * min(1.0, (k.secs - t) / 0.05)).toFloat()
        }
        val chordInst = inst(m.inst, m.bright)
        val leadInst = inst(m.lead, m.bright)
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
                    tone(late(at + s), notes[0] - 24 + if (notes[0] < 52) 12 else 0, len, 0.2f, bassTone) { t -> (min(1.0, t / 0.008) * exp(-t * 1.2 / len) * min(1.0, (len - t) / 0.03)).toFloat() }
                }
                if (m.arp[s % 8] == 'x') {
                    // the chord with its root above, an octave higher in the second bar
                    val up = notes + (notes[0] + 12)
                    val lift = 12 + if (c % 2 == 1 && s >= 8 && m.melody.isEmpty()) 12 else 0
                    if (m.order == "chord") for (x in notes) play(chordInst, at + s, x + if (m.melody.isEmpty()) 12 else 0, 0.6f)
                    else {
                        val turn = s % (up.size * 2 - 2)
                        val k = when (m.order) {
                            "up" -> s % up.size
                            "down" -> up.size - 1 - s % up.size
                            "zig" -> (s % up.size).let { x -> if (x % 2 == 0) x / 2 else up.size - 1 - x / 2 }
                            else -> if (turn < up.size) turn else up.size * 2 - 2 - turn
                        }
                        play(chordInst, at + s, up[k] + lift, if (m.melody.isEmpty()) 1f else 0.7f)
                    }
                }
                m.melody.getOrNull(s)?.digitToIntOrNull()?.let { d ->
                    // the last chord is answered from the other end, so that the phrase does not repeat four times
                    val line = notes + notes.map { it + 12 }
                    play(leadInst, at + s, line[if (c == 3) 4 - d else d] + 12, 1.5f)
                }
            }
        }
        if (m.drums != "none") {
            val full = m.drums == "full"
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
            fun kick(at: Double, amp: Float) {
                val start = (at * step * rate).toInt()
                var ph = 0.0
                for (i in 0 until rate / 4) {
                    val t = i.toDouble() / rate
                    ph += (48 + 110 * exp(-t * 32)) / rate
                    b[(start + i) % n] += wave(ph) * amp * (exp(-t * 13) * min(1.0, (0.25 - t) / 0.02)).toFloat()
                }
            }
            val kit = KITS[m.drums]
            if (kit != null) for (s in 0 until 128) {
                val at = late(s / 2.0)
                val k = s % 16
                if (kit.first.getOrNull(k) == 'x') kick(at, if (m.drums == "heart") 0.2f else 0.26f)
                if (kit.second.getOrNull(k) == 'x') hit(at, 0.16, if (m.drums == "march" && k % 8 != 0) 0.04f else 0.09f, 26.0, 0.25f)
                if (kit.third.getOrNull(k) == 'x') hit(at, 0.05, if (k % 4 == 2) 0.045f else 0.025f, 90.0, 0.6f)
            } else for (s in 0 until 64) {
                val at = late(s.toDouble())
                if (if (full) s % 2 == 0 else s % 8 == 0 || s % 8 == 5) kick(at, if (full) 0.3f else 0.22f)
                if (s % 4 == 2 && s % 8 != 2 || full && s % 4 == 2) hit(at, 0.16, if (full) 0.11f else 0.07f, 26.0, 0.25f)
                hit(at, 0.05, if (s % 2 == 1) 0.05f else 0.025f, 90.0, 0.6f)
            }
        }
        // a little room: two echoes, round the seam as well
        val dry = b.copyOf()
        for ((d, g) in listOf(step * 1.5 to 0.22f, step * 3 to 0.1f)) {
            val off = (d * rate).toInt()
            for (i in 0 until n) b[(i + off) % n] += dry[i] * g
        }
        val peak = b.maxOf { abs(it) }.coerceAtLeast(1e-6f)
        // all the tunes are about as loud: sharp drums do not make the rest quieter than a calm tune, nor a dense one louder
        val rms = kotlin.math.sqrt(b.sumOf { it.toDouble() * it } / n).toFloat().coerceAtLeast(1e-6f)
        val gain = min(0.85f / peak, LEVEL / rms)
        return ShortArray(n) { (b[it] * gain * 32767).toInt().toShort() }
    }

    /** [ms] of [m]: its loop again and again, the very beginning rises softly. */
    fun render(m: Mood, ms: Long, rate: Int = RATE): ShortArray {
        val l = loop(m, rate)
        val rise = rate / 20
        return ShortArray((ms * rate / 1000).toInt()) { i -> if (i < rise) (l[i % l.size] * i / rise).toShort() else l[i % l.size] }
    }
}
