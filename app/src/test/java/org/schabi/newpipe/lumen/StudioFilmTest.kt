/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Infographic film: templates, plan check, length and pictures. */
class StudioFilmTest {
    private val svg = "<circle cx='200' cy='200' r='90' fill='#fc0'/>"

    private fun item(label: String, word: String, value: String = "") = SItem("🌞", label, value, word, "a $label")

    private val plan = SScript("Небо", listOf(
        SScene("Почему небо синее, а закат красный?", "tpl:film_hero", "Цвет неба", listOf(item("Небо", "небо"))),
        SScene("Свет идёт от солнца, ударяется о воздух и рассеивается.", "tpl:film_flow", "Путь света",
            listOf(item("Солнце", "солнца"), item("Воздух", "воздух"))),
        SScene("Синего рассеивается девяносто, а красного только десять.", "tpl:film_compare", "Кто сильнее",
            listOf(item("Синий", "синего", "90 %"), item("Красный", "красного", "10 %")))
    ))

    private fun words(s: String) = Studio.tokens(s).mapIndexed { i, w -> SWord(w, i * 400L, i * 400L + 350) }

    @Test
    fun readyTemplatesAreValid() {
        assertEquals(StudioFilm.KINDS.map { "film_" + it.id }.toSet(), StudioFilm.TEMPLATES.keys)
        StudioFilm.TEMPLATES.values.forEach { t ->
            val r = StudioMotionTpl.parse(t.json)
            assertEquals(t.id, emptyList<String>(), r.errors)
        }
    }

    @Test
    fun itemsAppearOnTheirWords() {
        val sc = StudioFilm.attach(plan, StudioFilm.withArt(plan, 1, 1, SvgArt.clean(svg))).scenes[1]
        val w = words(sc.say)
        val shapes = StudioMotionTpl.compile(StudioFilm.TEMPLATES.getValue("film_flow"), sc, w, w.indices, 0, 8000, null)
        val arts = shapes.filter { it.first.el == "art" }
        assertEquals(2, arts.size)
        // "солнца" is word 3, "воздух" word 6; a picture starts 100 ms before its word
        assertEquals(listOf(1100L, 2300L), arts.map { it.second.first() })
        assertEquals("🌞", arts[0].first.text)
        assertTrue(arts[1].first.text.startsWith("<svg"))
        assertTrue(shapes.all { (sh, t) -> sh.keys.size == t.size && t == t.sorted() })
    }

    @Test
    fun barsFollowTheValues() {
        val sc = plan.scenes[2]
        val w = words(sc.say)
        val bars = StudioMotionTpl.compile(StudioFilm.TEMPLATES.getValue("film_compare"), sc, w, w.indices, 0, 8000, null).filter { it.first.el == "bar" }
        assertEquals(9f, bars[0].first.h / bars[1].first.h, 0.05f)
        // both stand on one line
        val base = bars.map { (sh, _) -> sh.keys.last().y!! + sh.h * 9 / 16 / 2 }
        assertEquals(base[0], base[1], 0.002f)
    }

    @Test
    fun everyTemplateStaysInsideTheFrame() {
        val say = "раз два три четыре пять шесть семь восемь"
        for (k in StudioFilm.KINDS) for (n in k.items) {
            val sc = SScene(say, "tpl:film_" + k.id, "Заголовок", say.split(' ').take(n).map { item(it, it, "50 %") })
            val w = words(say)
            val shapes = StudioMotionTpl.compile(StudioFilm.TEMPLATES.getValue("film_" + k.id), sc, w, w.indices, 0, 6000, null)
            assertTrue(k.id, shapes.isNotEmpty())
            shapes.filter { it.first.el in listOf("art", "rect", "bar", "circle", "ring") }.forEach { (sh, times) ->
                val st = StudioKeys.state(sh, times, 5000) ?: return@forEach
                val half = sh.w * st.s / 2
                assertTrue("${k.id} $n ${sh.el} x=${st.x}", st.x - half >= -0.001f && st.x + half <= 1.001f)
                val hy = (if (sh.el == "art") sh.w else sh.h) * st.s / 2 * 9 / 16
                // between the title and the captions
                assertTrue("${k.id} $n ${sh.el} y=${st.y}", st.y - hy >= 0.16f && st.y + hy <= 0.76f)
            }
        }
    }

    @Test
    fun problemsAreFoundAndSettled() {
        assertEquals(emptyList<String>(), StudioFilm.problems(plan, 0))
        assertTrue(StudioFilm.problems(plan, 150).single().contains("слогов"))
        val bad = SScript("", listOf(
            SScene("Лёд легче воды.", "tpl:film_steps", "", listOf(item("Лёд", "снег"))),
            SScene("Он плавает.", "tpl:film_number", "", listOf(item("Он", "Он"))),
            SScene("Вода и лёд рядом.", "tpl:film_flow", "", listOf(item("Лёд", "лёд"), item("Вода", "Вода"))),
            SScene("Без шаблона.", "big", "", emptyList())
        ))
        val e = StudioFilm.problems(bad, 0)
        assertEquals(5, e.size)
        val ok = StudioFilm.settle(bad)
        assertEquals(listOf("tpl:film_hero", "tpl:film_hero", "tpl:film_flow", "text"), ok.scenes.map { it.kind })
        assertEquals("", ok.scenes[0].items[0].word)
    }

    @Test
    fun picturesSurviveTheTextEditor() {
        var full = plan
        StudioFilm.undrawn(plan).forEach { (i, j) -> full = StudioFilm.withArt(full, i, j, SvgArt.clean(svg)) }
        val text = Studio.toText(full)
        assertFalse(text.contains("<"))
        assertEquals(full, StudioFilm.attach(Studio.parseText(text), full))
        // a corrected label keeps its picture, a removed scene does not shift the others
        val edited = Studio.parseText(text.replace("Воздух", "Газ").substringAfter("\n\n").substringAfter("\n\n"))
        val back = StudioFilm.attach(edited, full)
        assertEquals("tpl:film_flow", back.scenes[0].kind)
        assertEquals(listOf("солнца", "воздух"), back.scenes[0].items.map { it.word })
        assertTrue(back.scenes.all { s -> s.items.all { it.art.isNotEmpty() } })
        assertEquals(full, Studio.parseScript(Studio.toJson(full)))
    }

    @Test
    fun ownTextIsKeptWordForWord() {
        val text = "Кофе открыли в Эфиопии. По легенде, козы съели ягоды и не могли уснуть! Пастух удивился. " +
            "Потом зёрна попали в Йемен, оттуда в Стамбул, затем в Венецию, а уже из Венеции напиток разошёлся по всей Европе, и в каждом городе появились свои кофейни."
        val says = StudioFilm.cut(text)
        assertEquals(Studio.tokens(text), says.flatMap { Studio.tokens(it) })
        assertTrue(says.size in 3..6)
        assertTrue(says.all { StudioFilm.syllables(it) <= 42 })
        val reply = """{"scenes":[{"say":"другое","kind":"hero","items":[{"label":"Кофе","word":"Кофе","draw":"cup"}]}]}"""
        val sc = StudioFilm.parse(reply, says)!!
        assertEquals(says, sc.scenes.map { it.say })
        assertEquals("tpl:film_hero", sc.scenes[0].kind)
    }

    @Test
    fun lengthFollowsTheVoice() {
        // a digit counts as two
        assertEquals(7, StudioFilm.syllables("молоко, вода 5"))
        assertEquals(3, StudioFilm.syllables("good idea"))
        assertEquals(1.0, StudioFilm.tempo(29_500, 30), 1e-9)
        assertEquals(1.0, StudioFilm.tempo(90_000, StudioFilm.AUTO), 1e-9)
        assertEquals(120, StudioFilm.rebudget(150, 1.25))
        val tempo = StudioFilm.tempo(32_000, 30)
        val pcm = ShortArray(32 * 8000) { (8000 * kotlin.math.sin(it * 0.17)).toInt().toShort() }
        assertEquals(29_500.0, Studio.durationMs(Studio.stretch(pcm, 8000, tempo).size, 8000).toDouble(), 5.0)
        val w = StudioFilm.stretch(listOf(SWord("a", 0, 1000), SWord("b", 31_000, 32_000)), tempo)
        assertEquals(29_500L, w.last().endMs)
    }

    @Test
    fun numbersCountUp() {
        assertEquals("90 %", StudioFilm.counted("90 %", 1f))
        assertEquals("45 %", StudioFilm.counted("90 %", 0.5f))
        assertEquals("2 750 °C", StudioFilm.counted("5 500 °C", 0.5f))
        assertEquals("1,8 млн", StudioFilm.counted("3,5 млн", 0.5f))
        assertEquals("много", StudioFilm.counted("много", 0.5f))
    }

    @Test
    fun svgIsCleaned() {
        val dirty = "<?xml version='1.0'?><!DOCTYPE svg [<!ENTITY a 'b'>]><svg viewBox='0 0 100 100' onload='x()'><script>alert(1)</script>" +
            "<defs><linearGradient id='p1_a'><stop offset='0' stop-color='red'/></linearGradient><linearGradient id='p1_b' xlink:href='#p1_a'/></defs>" +
            "<image href='http://x/y.png'/><rect width='9' height='9' fill='url(#p1_a)' onclick='y()'/><path d='M0 0' fill='url(http://x)'/></svg>"
        val c = SvgArt.clean(dirty)
        assertTrue(c.contains("viewBox=\"0 0 100 100\"") && c.contains("url(#p1_a)") && c.contains("xlink:href='#p1_a'"))
        listOf("script", "image", "http://x", "onclick", "onload", "ENTITY").forEach { assertFalse(it, c.contains(it)) }
        assertEquals("", SvgArt.clean("<g><circle r='4'/>"))
        assertEquals("", SvgArt.clean("no picture"))
        assertEquals(c, SvgArt.clean(c))
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(c.byteInputStream())
        assertNotNull(doc.documentElement)
        assertEquals(listOf(true, false), StudioFilm.arts("""{"art":["$svg","<g>"]}""", 2).map { it.isNotEmpty() })
    }
}
