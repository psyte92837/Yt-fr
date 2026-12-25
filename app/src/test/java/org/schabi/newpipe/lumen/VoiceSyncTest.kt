/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** Words found in a made-up voice: every letter has a sound of its own, so the true places are known. */
class VoiceSyncTest {
    private val rate = 16_000
    private val rnd = Random(5)

    private fun sound(c: Char, ms: Int): ShortArray {
        val n = ms * rate / 1000
        val hiss = c in "сшщчцз"
        val stop = c in "ктпх"
        val a = 300 + (c.code * 37) % 500
        val b = 1000 + (c.code * 131) % 1500
        return ShortArray(n) { i ->
            val x = i.toDouble() / rate
            val v = when {
                hiss -> (rnd.nextDouble() - .5) * .25
                stop -> (rnd.nextDouble() - .5) * if (i > n * 2 / 3) .12 else .004
                else -> (sin(2 * PI * 120 * x) * .1 + sin(2 * PI * a * x) * .2 + sin(2 * PI * b * x) * .12) * if (c in "аоуыэияею") 1.0 else .4
            }
            (v * 20_000).toInt().toShort()
        }
    }

    /** The voice says [text]; the places of its words. */
    private fun say(text: String): Pair<ShortArray, List<Span>> {
        val out = ArrayList<ShortArray>()
        val at = ArrayList<Span>()
        var len = 0
        fun add(s: ShortArray) { out += s; len += s.size }
        fun rest(ms: Int) = add(ShortArray(ms * rate / 1000) { rnd.nextInt(-12, 12).toShort() })
        rest(200)
        for (w in Studio.tokens(text)) {
            val a = len
            for (c in VoiceSync.letters(w)) add(sound(c, rnd.nextInt(50, 130)))
            at += Span(a * 1000L / rate, len * 1000L / rate)
            // the light voice hardly stops between words
            rest(if (Studio.breakStrength(w) > 0) rnd.nextInt(250, 700) else rnd.nextInt(0, 60))
        }
        rest(200)
        return Studio.concat(out) to at
    }

    private val text = "Хотите, чтобы ваш костюм выглядел как настоящий? Первое правило. Качественный бархат. Он не должен блестеть. " +
        "Короткая борода сразу выдает новичка. Для Снегурочки секрет в деталях. Кружево и вышивка решают всё."

    @Test
    fun everyWordIsFound() {
        val (pcm, at) = say(text)
        val f = VoiceSync.find(Studio.tokens(text), pcm, rate)!!
        assertFalse(f.lead)
        val err = f.words.zip(at) { a, b -> abs(a.startMs - b.startMs) }
        assertTrue("$err", err.sorted()[err.size / 2] <= 30 && err.maxOrNull()!! <= 150)
        assertTrue(f.words.zipWithNext().all { (a, b) -> a.endMs <= b.startMs })
    }

    @Test
    fun aNoteReadAloudIsCutOff() {
        val note = "Прочитай по-русски, забавно и игриво, меняя интонацию по смыслу"
        val (bad, _) = say(note)
        val (good, at) = say(text)
        val says = text.split(Regex("(?<=[.?]) ")).filter { it.isNotBlank() }
        val c = GeminiVoice.Chunk("Kore", says.indices.toList())
        val s = VoiceSync.chunk(says, c, Studio.concat(listOf(bad, good)), rate, "ru", note)!!
        assertTrue("${s.lead}", abs(s.lead - Studio.durationMs(bad.size, rate) - at[0].startMs + 80) < 200)
        assertEquals(says.map { Studio.tokens(it).size }, s.scenes.map { it.size })
        assertTrue(s.scenes.flatten().zip(at) { a, b -> abs(a.startMs + at[0].startMs - 80 - b.startMs) }.maxOrNull()!! < 250)
        // the pieces of the lines hold their own words
        val p = Remake.cut(s, rate)
        assertTrue(p.zip(s.scenes) { a, b -> abs(a.words.last().endMs - a.words.first().startMs - b.last().endMs + b.first().startMs) }.all { it < 50 })
        // nothing is cut from a clean voice
        assertEquals(0L, VoiceSync.chunk(says, c, good, rate, "ru", note)!!.lead)
    }

    @Test
    fun noSenseNoAnswer() {
        assertNull(VoiceSync.find(Studio.tokens(text), ShortArray(rate), rate))
        assertNull(VoiceSync.find(emptyList(), ShortArray(rate * 5), rate))
        assertEquals("####", VoiceSync.letters("7"))
        assertEquals("слн", VoiceSync.letters("сльн"))
    }
}
