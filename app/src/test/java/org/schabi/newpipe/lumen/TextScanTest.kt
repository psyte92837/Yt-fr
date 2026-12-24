/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPInputStream

class TextScanTest {
    private val w = 288
    private val h = 512

    /** A map the real model gave for a frame of a real video, one byte a point. */
    private fun map(name: String): FloatArray = GZIPInputStream(javaClass.getResourceAsStream("/text_scan/$name.gz")!!).use { it.readBytes() }.let { b -> FloatArray(b.size) { (b[it].toInt() and 255) / 255f } }
    private fun drawn(vararg r: IntArray) = FloatArray(w * h).also { p -> for ((x, y, rw, rh) in r) for (a in y until y + rh) for (b in x until x + rw) p[a * w + b] = 0.95f }

    @Test
    fun aTatarCaptionIsFound() {
        val b = TextBoxes.find(map("sub"), w, h).single()
        // as the script the limits were chosen with gives
        assertEquals(0.096f, b.x0, 0.002f)
        assertEquals(0.732f, b.y0, 0.002f)
        assertEquals(0.901f, b.x1, 0.002f)
        assertEquals(0.776f, b.y1, 0.002f)
        assertEquals(2, TextBoxes.level(listOf(b)))
    }

    @Test
    fun aPlainFrameAndLettersOnADashboard() {
        assertEquals(0, TextBoxes.level(TextBoxes.find(map("plain"), w, h)))
        assertEquals(1, TextBoxes.level(TextBoxes.find(map("gauge"), w, h)))
    }

    @Test
    fun shapes() {
        // a nick in the corner
        assertEquals(1, TextBoxes.level(TextBoxes.find(drawn(intArrayOf(200, 490, 60, 6)), w, h)))
        // a title of two lines
        assertEquals(2, TextBoxes.level(TextBoxes.find(drawn(intArrayOf(60, 60, 160, 20), intArrayOf(80, 100, 120, 20)), w, h)))
        // a big bright spot and a tall post are not lines of text
        assertTrue(TextBoxes.find(drawn(intArrayOf(10, 200, 260, 120)), w, h).isEmpty())
        assertTrue(TextBoxes.find(drawn(intArrayOf(100, 100, 12, 70)), w, h).isEmpty())
        // a slanting edge
        val p = FloatArray(w * h)
        for (i in 0 until 200) for (d in 0 until 6) p[(100 + i / 3 + d) * w + 20 + i] = 0.9f
        assertTrue(TextBoxes.find(p, w, h).isEmpty())
        assertEquals(0, TextBoxes.level(emptyList()))
    }

    @Test
    fun weakModels() {
        assertEquals(listOf(1, 1, 1, 1, 1), listOf("gemini-3.5-flash-lite", "gemini-3.8-flash-lite-tts", "gpt-5-mini", "claude-haiku-4-5", "llama-3.1-8b-instant").map { LlmTier.of(it) })
        assertEquals(listOf(2, 2, 3, 2, 2), listOf("gemini-3.5-flash", "gemini-4-hydrogen", "gemini-pro-latest", "MiniMax-M2", "gemma-4-31b-it").map { LlmTier.of(it) })
        val lite = "gemini-3.5-flash-lite"
        val flash = "gemini-3.5-flash"
        assertTrue(LlmTier.weaker(lite, flash))
        assertFalse(LlmTier.weaker("gemini-3.6-flash", flash))
        assertFalse(LlmTier.weaker(lite, lite))
        assertTrue(LlmTier.weaker("gemini-3.1-flash-tts-preview", GeminiVoice.BEST))
        assertEquals(listOf(true, true, false), listOf("all", "spare", "off").map { LlmTier.told(it, lite, flash) })
        assertEquals(listOf(true, false, false), listOf("all", "spare", "off").map { LlmTier.told(it, lite, lite) })
        assertFalse(LlmTier.told("all", flash, flash))
    }

    @Test
    fun theWantedModelIsTheFirstOfTheList() {
        val got = ArrayList<String>()
        assertEquals(7, Llm.wanting("a") { Llm.wanting("b") { got += "in" }; 7 })
        assertEquals(listOf("in"), got)
    }
}
