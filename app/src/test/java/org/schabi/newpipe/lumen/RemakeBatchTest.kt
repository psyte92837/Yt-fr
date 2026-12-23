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

class RemakeBatchTest {
    private val tpl = REMAKE_PROMPTS.getValue("remake_find")

    @Test
    fun theLinkGoesFirstAndThereAreNoQuotes() {
        val p = RemakeFind.findPrompt(tpl, "Найди шортсы про автомобили", 30, 60, "https://youtube.com/shorts/i9bwnBcAZLA")
        assertTrue(p, p.startsWith("https://youtube.com/shorts/i9bwnBcAZLA Найди шортсы про автомобили"))
        assertTrue(p.contains("30") && p.contains("шортсы"))
        assertFalse(p, p.contains('"') || p.contains('«') || p.contains('»') || p.contains('{'))
        val alone = RemakeFind.findPrompt(tpl, "Найди 10 шортсов про автомобили", 10, 600, "")
        assertTrue(alone, alone.startsWith("Найди 10 шортсов про автомобили"))
        assertTrue(RemakeFind.findPrompt(tpl, "", 5, 60, "https://youtu.be/i9bwnBcAZLA").contains("Найди похожие шортсы"))
        assertTrue(REMAKE_PROMPTS.getValue("remake_pick").let { "{list}" in it && "{count}" in it && "{request}" in it })
    }

    @Test
    fun linksQueriesAndChannelsAreTakenFromTheAnswer() {
        val a = RemakeFind.parseAnswer("""```json
            {"links":["https://youtube.com/shorts/tA8aPzJ3z-k","https://www.youtube.com/watch?v=xP9vLp7qY3w&t=3","youtu.be/tA8aPzJ3z-k","not a link","https://youtube.com/shorts/i9bwnBcAZLA"],
             "queries":["  cars   shorts ","«машины шортс»","Cars Shorts","https://x.y/z"],"channels":["@SupercarBlondie","Carwow"]}```""", "i9bwnBcAZLA")
        assertEquals(listOf("tA8aPzJ3z-k", "xP9vLp7qY3w"), a.ids)
        assertEquals(listOf("cars shorts", "машины шортс"), a.queries)
        assertEquals(listOf("SupercarBlondie", "Carwow"), a.channels)
        // plain text with markdown links, as a prompt changed in ⚙ may get
        val t = RemakeFind.parseAnswer("1. [Alfa](https://www.youtube.com/shorts/9fHhL_V8o6s)\n2. https://youtu.be/Z_4wR_lD7wM?si=1\n3. [x](https://youtube.com/@carwow)", null)
        assertEquals(listOf("9fHhL_V8o6s", "Z_4wR_lD7wM"), t.ids)
        assertTrue(t.queries.isEmpty())
        assertTrue(RemakeFind.parseAnswer("", null).ids.isEmpty())
        // a 12-letter tail is no id
        assertTrue(RemakeFind.ids("https://youtube.com/shorts/abcdefghijkl").isEmpty())
    }

    @Test
    fun searchFallsBackToChannelsAndTheRequest() {
        val a = RAnswer(emptyList(), listOf("cars"), listOf("Carwow"))
        assertEquals(listOf("cars", "Carwow shorts"), RemakeFind.searchQueries(a, "x", 60))
        assertEquals(listOf("cars", "Carwow"), RemakeFind.searchQueries(a, "x", 600))
        assertEquals(listOf("про машины"), RemakeFind.searchQueries(RAnswer(emptyList(), emptyList(), emptyList()), " про машины ", 60))
        assertTrue(RemakeFind.fits(45, 60, "a", "b"))
        assertFalse(RemakeFind.fits(0, 60, "a", "b"))
        assertFalse(RemakeFind.fits(61, 60, "a", "b"))
        assertFalse(RemakeFind.fits(30, 60, "b", "b"))
        assertEquals(listOf(2, 0), RemakeFind.parsePick("""{"picked":[3,1,3,9,0]}""", 4, 5))
        assertEquals(listOf(2), RemakeFind.parsePick("""{"picked":[3,1]}""", 4, 1))
    }

    @Test
    fun theSearchIsKeptAndTheLineGoesInOrder() {
        val f = RFound("tA8aPzJ3z-k", "https://www.youtube.com/watch?v=tA8aPzJ3z-k", "Машина", "Канал", 30_000, 1200, "t", true, "1 день", gemini = true)
        val s = RSearch("Найди шортсы", "", 30, 60, listOf(f, f.copy(id = "xP9vLp7qY3w", gemini = false)), setOf("xP9vLp7qY3w", "gone"), listOf("cars"), 5, links = 4, fake = 3, answer = "{}")
        val back = RemakeFind.searchFrom(RemakeFind.searchJson(s))
        assertEquals(s.copy(picked = setOf("xP9vLp7qY3w")), back)
        assertEquals(RSearch(), RemakeFind.searchFrom("broken"))

        fun item(id: String, done: Boolean, batch: String = "b1") = RItem(id, "u", 0, "p", ROptions(), state = if (done) "done" else "new", batch = batch,
            file = if (done) "f.mp4" else "")
        val items = listOf(item("r1", true), item("r2", false), item("r3", false), item("r4", false, "")).associateBy { it.id }
        assertEquals(if (items.getValue("r1").done) "r2" else "r1", RemakeFind.next(listOf("r1", "r2", "r3", "gone"), items))
        assertNull(RemakeFind.next(listOf("gone"), items))
        val back2 = Remake.itemFrom(Remake.itemJson(items.getValue("r2")))
        assertEquals("b1", back2?.batch)
    }

    @Test
    fun aRefusalOfYouTubeIsTriedAgainButAMissingVideoIsNot() {
        assertTrue(Remake.loadAgain("YouTube ответил HTTP 403"))
        assertTrue(Remake.loadAgain("YouTube answered HTTP 503"))
        assertTrue(Remake.loadAgain("Read timed out"))
        assertFalse(Remake.loadAgain("YouTube ответил HTTP 404"))
        assertFalse(Remake.loadAgain("Видео длиннее 10 минут"))
        assertFalse(Remake.loadAgain(null))
    }

    @Test
    fun againWithTheSameVideoTakesTheOriginalDownloadedBefore() {
        val dir = java.nio.file.Files.createTempDirectory("reuse").toFile()
        val base = java.io.File(dir, "base.mp4").apply { writeBytes(ByteArray(10)) }
        fun item(id: String, url: String, q: Int) = RItem(id, url, 0, "p", ROptions(quality = q))
        val old = item("r1", "https://youtube.com/shorts/litqvIpX0S0?si=x", 480)
        val other = item("r2", "https://youtube.com/shorts/i9bwnBcAZLA", 480)
        val files = mapOf("r1" to base)
        val again = item("r3", "https://www.youtube.com/watch?v=litqvIpX0S0", 480)
        assertEquals("r1", RemakeFind.reuse(listOf(other, old, again), again) { files[it.id] }?.first?.id)
        // another quality is downloaded anew, and so is a video whose file is gone
        assertNull(RemakeFind.reuse(listOf(old), again.copy(opt = again.opt.copy(quality = 720))) { files[it.id] })
        assertNull(RemakeFind.reuse(listOf(old), again) { null })
        dir.deleteRecursively()
    }
}
