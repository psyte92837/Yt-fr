/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioPageTest {
    private val page = "<!DOCTYPE html>\n<html lang=\"ru\"><head><meta name=\"viewport\" content=\"width=device-width\"><title>Урок  1</title></head><body><div id=\"stage\"></div></body></html>"

    @Test
    fun pageIsTakenOutOfAnAnswer() {
        assertEquals(page, StudioPage.extract("Вот код:\n```html\n$page\n```\nГотово"))
        assertEquals(page, StudioPage.extract("Вот код: $page Удачи"))
        assertTrue(StudioPage.looksLikePage(page))
        assertFalse(StudioPage.looksLikePage("просто текст"))
        assertFalse(StudioPage.looksLikePage(RelayText.request("studio_page", StudioPage.SYSTEM, StudioPage.brief("x", StudioAspect.LANDSCAPE, 30, true, "русский"), false, null, false, "")))
        assertEquals("Урок 1", StudioPage.title(page))
    }

    @Test
    fun lengthIsReadFromThePage() {
        assertEquals(30_000L, StudioPage.durationMs("<meta name=\"lumen-duration\" content=\"30\"> const DURATION_MS = 9000;"))
        assertEquals(9_000L, StudioPage.durationMs("const DURATION_MS = 9000; // 9 секунд"))
        assertEquals(12_000L, StudioPage.durationMs("let duration = 12;"))
        assertEquals(20_000L, StudioPage.durationMs("var totalDuration = 20 * 1000;"))
        assertEquals(0L, StudioPage.durationMs("const fadeDuration = 400;"))
        assertEquals(StudioPage.MAX_MS, StudioPage.durationMs("const DURATION = 100000000;"))
    }

    @Test
    fun clockGoesBeforeThePageAndOldViewportIsGone() {
        val p = StudioPage.prepare(page, 960, 0.4)
        assertTrue(p.startsWith("<!DOCTYPE html>"))
        assertTrue(p.indexOf("__lumen") in 0 until p.indexOf("<title>"))
        assertFalse(p.contains("device-width"))
        assertTrue(p.contains("width=960,initial-scale=0.40000"))
        assertTrue(StudioPage.prepare("<div>x</div>", 960, 1.0).startsWith("<!DOCTYPE html><meta"))
    }

    @Test
    fun problemsAreNamed() {
        assertTrue(StudioPage.problems(page).isEmpty())
        assertEquals(1, StudioPage.problems(page.replace("</head>", "<script src=\"https://cdn.x/a.js\"></script></head>")).size)
        assertEquals(1, StudioPage.problems(page.removeSuffix("</html>")).size)
    }

    @Test
    fun videoKeepsTheProportionsOfTheStage() {
        assertEquals(1280 to 720, StudioPage.outSize(960, 540, 720))
        assertEquals(1080 to 1920, StudioPage.outSize(720, 1280, 1080))
        assertEquals(720 to 720, StudioPage.outSize(500, 500, 720))
    }

    @Test
    fun sampleIsACompleteLesson() {
        val s = StudioPage.sample()
        assertEquals(3, StudioPage.cues(s).size)
        assertEquals(12_000L, StudioPage.durationMs(s))
        assertTrue(StudioPage.problems(s).isEmpty())
        assertFalse(s.contains("{a}") || s.contains("{voice}"))
    }

    @Test
    fun withoutVoiceTimeIsTheSame() {
        val t = PageTime(9_000, emptyList(), emptyList())
        assertEquals(9_000L, t.totalMs)
        assertEquals(4_500.0, t.pageAt(4_500), 0.001)
        assertEquals(9_000.0, t.pageAt(20_000), 0.001)
    }

    @Test
    fun longPhraseSlowsThePageDown() {
        val cues = listOf(PageCue(1_000, "a"), PageCue(3_000, "b"))
        val t = PageTime(6_000, cues, listOf(3_750, 1_000))
        // the first phrase takes 4 s instead of 2, the second one fits
        assertEquals(listOf(1_000L, 5_000L), t.starts)
        assertEquals(8_000L, t.totalMs)
        assertEquals(500.0, t.pageAt(500), 0.001)
        assertEquals(2_000.0, t.pageAt(3_000), 0.001)
        assertEquals(3_000.0, t.pageAt(5_000), 0.001)
        var last = -1.0
        for (ms in 0..8_000L step 33) t.pageAt(ms).let { assertTrue(it >= last); last = it }
    }

    @Test
    fun lastPhraseIsNotCutAndPhrasesLieAtTheirPlaces() {
        val t = PageTime(2_000, listOf(PageCue(0, "a"), PageCue(0, "b")), listOf(500, 3_000))
        assertEquals(listOf(0L, 750L), t.starts)
        assertEquals(4_000L, t.totalMs)
        val pcm = t.mix(listOf(ShortArray(500) { 1 }, ShortArray(3_000) { 2 }), 1000)
        assertEquals(4_000, pcm.size)
        assertEquals(1, pcm[499].toInt())
        assertEquals(0, pcm[600].toInt())
        assertEquals(2, pcm[750].toInt())
    }
}
