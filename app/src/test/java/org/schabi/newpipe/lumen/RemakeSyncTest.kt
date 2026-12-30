/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemakeSyncTest {
    // an answer of a light model: the shots stop at 2:00 of a 2:40 video, the lines name their shots
    private val answer = """{"title":"Exter","lang":"tt","summary":"машина","speech_in_source":false,"source_sound":"музыка",
        "scenes":[{"from":0,"to":0.5,"what":"логотип","text_on_screen":""},{"from":0.5,"to":3,"what":"баллон","text_on_screen":""},
                  {"from":3,"to":8.5,"what":"салон","text_on_screen":""},{"from":8.5,"to":120,"what":"кузов","text_on_screen":""}],
        "lines":[{"scene":2,"detail":"","text":"Салон эче заманча.","tr":"Салон современный."},
                 {"scene":0,"detail":"","text":"Бу яңа Hyundai.","tr":"Это новый Hyundai."},
                 {"scene":2,"detail":"","text":"Утыргычлар уңайлы.","tr":"Сиденья удобные."},
                 {"scene":3,"detail":"","text":"Тышкы кыяфәте матур.","tr":"Внешне красивая."},
                 {"scene":9,"detail":"","text":"Кадр юк.","tr":"Нет кадра."}]}"""

    @Test
    fun linesStandOnTheStartsOfTheirShots() {
        val p = Remake.parse(answer, 160_000, byShot = true)!!
        val at = p.lines.associate { it.text to it.fromMs }
        assertEquals(150L, at.getValue("Бу яңа Hyundai."))
        assertEquals(3_150L, at.getValue("Салон эче заманча."))
        // the second line of the same shot follows the first one
        assertTrue(at.getValue("Утыргычлар уңайлы.") > 3_150L + Remake.speechMs("Салон эче заманча.") && at.getValue("Утыргычлар уңайлы.") < 8_500)
        assertEquals(8_650L, at.getValue("Тышкы кыяфәте матур."))
        // a line of a shot that does not exist is dropped (no seconds of its own either)
        assertFalse(at.containsKey("Кадр юк."))
        // the list of shots that stopped early reaches the end of the video
        assertEquals(160_000L, Remake.shotsToEnd(p.scenes, 160_000).last().toMs)
        // without the option the model's own seconds are taken: these lines have none
        assertEquals(null, Remake.parse(answer, 160_000, byShot = false))
    }

    @Test
    fun theRequestAsksForShotsNotSeconds() {
        val s = Remake.SHOT_SCHEMA.getJSONObject("properties").getJSONObject("lines").getJSONObject("items")
        assertTrue(s.getJSONObject("properties").has("scene"))
        assertFalse(s.getJSONArray("required").toString().contains("\"from\""))
        // the plain schema is untouched
        assertFalse(Remake.SCHEMA.getJSONObject("properties").getJSONObject("lines").getJSONObject("items").getJSONObject("properties").has("scene"))
        assertTrue(Remake.SHOT_RULE.contains("scene"))
    }

    @Test
    fun theAuthorsEndingIsSaidLastWordForWord() {
        val tail = "Подписывайтесь на канал!"
        assertEquals("", Remake.tailRule("", 30_000))
        assertTrue(Remake.tailRule(tail, 30_000).contains(tail))
        val keep = Remake.tailMs(tail, 30_000)
        assertTrue(keep in 2_000..3_000)
        val p = RPlan("t", "tt", "", false, "", emptyList(), listOf(RLine(0, 5_000, "раз"), RLine(20_000, 29_000, "два"), RLine(28_500, 29_500, "три")))
        val w = Remake.withTail(p, "  $tail ", 30_000)
        assertEquals(tail, w.lines.last().text)
        assertEquals(30_000 - keep, w.lines.last().fromMs)
        assertEquals(Remake.TAIL, w.lines.last().detail)
        // a line that started inside the ending is gone, one that reached into it is cut short
        assertEquals(listOf("раз", "два", tail), w.lines.map { it.text })
        assertTrue(w.lines[1].toMs < w.lines.last().fromMs)
        // it comes with the lines, in their language
        assertEquals("Каналга язылыгыз!", Remake.parse("{\"lang\":\"tt\",\"ending\":\" Каналга  язылыгыз! \",\"lines\":[{\"from\":0,\"to\":3,\"text\":\"Сәлам\"}]}", 30_000)!!.ending)
        // added once
        assertEquals(w, Remake.withTail(w, tail, 30_000))
        // a long ending takes at most 40 % of the video
        assertEquals(4_000L, Remake.tailMs("а".repeat(500), 10_000))
    }

    @Test
    fun aShiftMovesTheVoiceAndSubtitlesFromWhereTheVoiceWasPut() {
        val o = ROptions(shiftMs = -1_200, tail = "Купите!", byShot = true)
        val i = RItem("r1", "u", 0, "p", o)
        val back = Remake.itemFrom(Remake.itemJson(i))!!
        assertEquals(-1_200L, back.opt.shiftMs)
        assertEquals("Купите!", back.opt.tail)
        assertTrue(back.opt.byShot)
        // an item of an older version: the model's own seconds
        assertFalse(Remake.itemFrom(JSONObject(Remake.itemJson(i).toString()).apply { remove("byShot") })!!.opt.byShot)
        assertEquals(3_000L, Remake.SHIFT_MAX)
    }

    @Test
    fun theReadingSpeedHasALimitThatCanBeOff() {
        // two lines 0.5 s apart, each 2 s of speech
        val lines = listOf(RLine(0, 500, "раз"), RLine(500, 3_000, "два"))
        val lens = listOf(2_000L, 2_000L)
        // never faster: normal speed, the second line moves later
        val off = Remake.place(lines, lens, 10_000, 1.0)
        assertTrue(off.all { it.tempo == 1.0 })
        assertTrue(off[1].startMs >= off[0].startMs + 2_000)
        // the default barely speeds up
        assertTrue(Remake.place(lines, lens, 10_000, Remake.TEMPO).all { it.tempo <= Remake.TEMPO + 1e-9 })
        // as in earlier builds: up to 2×
        assertTrue(Remake.place(lines, lens, 10_000, 2.0).maxOf { it.tempo } > 1.1)
        // too long even at normal speed: one after another from the start
        val long = Remake.place(lines, listOf(6_000L, 6_000L), 8_000, 1.0)
        assertEquals(0L, long[0].startMs)
        assertTrue(long.all { it.tempo == 1.0 })
    }

    @Test
    fun ownContentIsNotPutOnShotsUnlessAsked() {
        assertTrue(ROptions(mode = Remake.BY_VIDEO).shots)
        assertFalse(ROptions(mode = Remake.BY_TOPIC).shots)
        assertTrue(ROptions(mode = Remake.BY_TOPIC, byShotOwn = true).shots)
        assertFalse(ROptions(mode = Remake.BY_VIDEO, byShot = false, byShotOwn = true).shots)
        val back = Remake.itemFrom(Remake.itemJson(RItem("r", "u", 0, "p", ROptions(maxTempo = 1.0, byShotOwn = true))))!!
        assertEquals(1.0, back.opt.maxTempo, 0.0)
        assertTrue(back.opt.byShotOwn)
        // a video of an older version keeps the speed it was made with
        assertEquals(2.0, Remake.itemFrom(JSONObject(Remake.itemJson(back).toString()).apply { remove("maxTempo") })!!.opt.maxTempo, 0.0)
    }

    @Test
    fun theAuthorKeepsOwnTemplates() {
        val a = RemakeTemplates.addMine(emptyList(), "Мой обзор", "Расскажи про [товар] весело", "m1")
        val b = RemakeTemplates.addMine(a, "", "Коротко и смешно", "m2")
        assertEquals(listOf("Коротко и смешно", "Мой обзор"), b.map { it.ru })
        // the same text again replaces the old one
        val c = RemakeTemplates.addMine(b, "Обзор 2", "Расскажи про [товар] весело", "m3")
        assertEquals(listOf("m3", "m2"), c.map { it.id })
        val back = RemakeTemplates.mineFrom(RemakeTemplates.mineJson(c))
        assertEquals(c, back)
        assertTrue(back.all { it.group == RemakeTemplates.MINE })
        assertEquals("m3", RemakeTemplates.search("товар", back).first().id)
        assertTrue(RemakeTemplates.mineFrom("broken").isEmpty())
    }
}
