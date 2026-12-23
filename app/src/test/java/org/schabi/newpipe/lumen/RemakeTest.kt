/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class RemakeTest {
    private val answer = """```json
        {"title":"Новый ролик","lang":"tt-RU","summary":"Машина","speech_in_source":false,"source_sound":"музыка",
         "scenes":[{"from":3.3,"to":6,"what":"фары","text_on_screen":""},{"from":0,"to":3.3,"what":"кузов","text_on_screen":"33"}],
         "lines":[{"from":3.4,"to":5.0,"text":"Икенче  юл","tr":"Вторая строка"},{"from":"0:00.2","to":3.9,"text":"Беренче юл","tr":"Первая"},
                  {"from":6,"to":99,"text":"Соңгы","tr":"Последняя"},{"from":50,"to":52,"text":"за концом","tr":""},{"from":7,"to":8,"text":" ","tr":""}]}
        ```"""

    private fun line(a: Long, b: Long, s: String = "раз два") = RLine(a, b, s, "one two")

    // ---------- request ----------

    @Test
    fun promptKeepsTheRequestAsTyped() {
        val s = Remake.prompt(REMAKE_PROMPTS.getValue("remake"), "сделай {lang} и \$1", "Название", "", 43_470, "", "Русский")
        assertTrue("«сделай {lang} и \$1»" in s)
        assertTrue("43.5 с" in s)
        assertTrue("тот, что назван в запросе; если не назван — русский" in s)
        assertFalse(Regex("\\{(title|channel|dur|ui|request|count)}").containsMatchIn(s))
        assertTrue("татарский (обязательно" in Remake.prompt(REMAKE_PROMPTS.getValue("remake"), "x", "", "", 1000, "tt", "Русский"))
    }

    @Test
    fun shortVideosAreWatchedCloser() {
        assertEquals(3.0, Remake.fps(43_000), 0.0)
        assertEquals(2.0, Remake.fps(120_000), 0.0)
        assertEquals(1.0, Remake.fps(600_000), 0.0)
        // every model has its own daily limit: both requests have somewhere to go
        assertEquals(Remake.MODEL, Remake.models(Remake.MODEL, false).first())
        assertEquals("gemini-3.6-flash", Remake.models(Remake.MODEL, true).first())
        assertEquals("gemini-pro-latest", Remake.models("gemini-pro-latest", true).first())
        assertEquals(Remake.models(Remake.MODEL, false).toSet(), Remake.models(Remake.MODEL, true).toSet())
        assertTrue(Remake.nextModel(429) && !Remake.nextModel(403))
        assertEquals("low", MediaOpts.config(MediaOpts(thinkingLevel = "low"), "gemini-3.5-flash")!!.getString("thinkingLevel"))
        assertNull(MediaOpts.config(MediaOpts(thinkingLevel = "low"), "gemini-2.5-flash"))
        assertEquals("minimal", MediaOpts.config(MediaOpts(noThinking = true, thinkingLevel = "low"), "gemini-3.5-flash")!!.getString("thinkingLevel"))
        assertNull(MediaOpts.config(MediaOpts(), "gemini-3.5-flash"))
    }

    // ---------- answer ----------

    @Test
    fun answerIsPutInOrder() {
        val p = Remake.parse(answer, 10_000)!!
        assertEquals("tt", p.lang)
        assertEquals(listOf("кузов", "фары"), p.scenes.map { it.what })
        assertEquals(listOf("Беренче юл", "Икенче юл", "Соңгы"), p.lines.map { it.text })
        assertEquals(200L, p.lines[0].fromMs)
        // no line runs into the next one or past the end
        p.lines.zipWithNext { a, b -> assertTrue(a.toMs <= b.fromMs) }
        assertTrue(p.lines.last().toMs <= 10_000)
        assertNull(Remake.parse("нет", 10_000))
        assertNull(Remake.parse("""{"lines":[]}""", 10_000))
    }

    @Test
    fun strayLatinLettersArePutRight() {
        assertEquals("Мотор тавышы", Remake.oneScript("Мотoр тавышы"))
        assertEquals("Alfa Romeo 33 Stradale-ны", Remake.oneScript("Alfa Romeo 33 Stradale-ны"))
        assertEquals("от 9 до 12", Remake.count(43_470))
        assertEquals("от 2 до 3", Remake.count(3000))
    }

    @Test
    fun proofreadingChangesOnlyGoodLines() {
        val p = Remake.parse(answer, 10_000)!!
        val s = Remake.proofPrompt(REMAKE_PROMPTS.getValue("remake_proof"), "реклама", p, "Русский")
        assertTrue("язык — татарский" in s && "«реклама»" in s && "3. (до " in s)
        assertFalse(Regex("\\{[a-z]+}").containsMatchIn(s))
        val q = Remake.proofread(p, """{"lines":[{"n":1,"text":"Яңа юл","tr":"Новая"},{"n":2,"text":"","tr":""},{"n":3,"text":"${"а".repeat(200)}","tr":""}]}""")
        assertEquals(listOf("Яңа юл", "Икенче юл", "Соңгы"), q.lines.map { it.text })
        assertEquals("Новая", q.lines[0].tr)
        assertEquals(p.lines.map { it.fromMs }, q.lines.map { it.fromMs })
        assertEquals(p, Remake.proofread(p, "ошибка"))
    }

    // ---------- journal ----------

    @Test
    fun journalKeepsNoKeysAndStaysSmall() {
        val key = "AIza" + "Sy" + "0123456789abcdefghijklmnopqrstu"
        val r = RemakeLog.compose(listOf("app" to "x"), listOf("Журнал" to listOf("→ lines · gemini-3.5-flash", "url ?key=$key", ""), "Пусто" to emptyList()))
        assertFalse(key in r)
        assertTrue("### Журнал" in r && "→ lines" in r && "(пусто)" in r)
        val big = (1..5000).joinToString("\n") { "строка $it" }
        val cut = RemakeLog.keepTail(big, 1000)
        assertTrue(cut.length < 1100 && cut.endsWith("строка 5000") && "\nстрока" in cut)
        assertEquals("1:05", RemakeLog.took(65_400))
        assertEquals("t I a b\n    at x\n", RemakeLog.line("t", "I", "a\nb", "at x"))
    }

    // ---------- the author's own content ----------

    @Test
    fun readyTextIsCutWithoutLosingAWord() {
        val s = "Привет! Меня зовут Анна, т. е. Аня. Открываю курсы английского для взрослых: занятия проходят вечером, группы маленькие, преподаватели терпеливые, а первый урок бесплатный.\n\n- Запись в Telegram.\n***\nЖду вас"
        val p = Remake.phrases(s)
        fun words(x: String) = Regex("[\\p{L}\\d]+").findAll(x).map { it.value }.toList()
        assertEquals(words(s), p.flatMap { words(it) })
        assertTrue("$p", p.all { it.length <= 100 } && p.first() == "Привет! Меня зовут Анна, т. е. Аня." && p.last() == "Жду вас")
        assertEquals(200, Remake.phrases("слово ".repeat(200)).sumOf { words(it).size })
        assertTrue(Remake.phrases(" \n — \n").isEmpty())
        assertTrue(Remake.tooLong("а".repeat(1400), 60_000) && !Remake.tooLong("а".repeat(700), 60_000))
    }

    @Test
    fun readyTextStaysTheAuthorsOwn() {
        val ph = listOf("Первая фраза.", "Вторая фраза.", "Третья фраза.", "Четвёртая.")
        // the AI changed words, forgot the third, mixed up the time of the last
        val a = """{"title":"T","lang":"ru","source_lang":"ru","scenes":[{"from":0,"to":5,"what":"к","text_on_screen":""}],
            "lines":[{"n":1,"from":0.2,"to":2,"text":"Другое","tr":"First"},{"n":2,"from":3,"to":5,"tr":"Second"},{"n":4,"from":2,"to":9,"tr":"Fourth"},{"n":9,"from":1,"to":2}]}"""
        for (lang in listOf("", "ru")) {
            val p = Remake.parsePlaced(a, ph, 6_000, lang, false)!!
            assertEquals(ph, p.lines.map { it.text })
            assertEquals(200L, p.lines[0].fromMs)
            assertEquals(3000L, p.lines[1].fromMs)
            p.lines.zipWithNext { x, y -> assertTrue("${p.lines}", x.toMs <= y.fromMs) }
            assertTrue(p.lines.last().toMs <= 6_000)
            assertEquals("Second", p.lines[1].tr)
        }
        // a translation with a hole is refused, a shortened text may skip phrases
        assertNull(Remake.parsePlaced(a, ph, 10_000, "tt", false))
        assertEquals(listOf("Другое"), Remake.parsePlaced(a, ph, 10_000, "", true)!!.lines.map { it.text })
        assertNull(Remake.parsePlaced("{}", ph, 10_000, "", false))
    }

    @Test
    fun readyTextFillsTheVideo() {
        // as the light model answered: six phrases in the first half of 43 s
        val at = listOf(300L, 4700L, 9300L, 12_900L, 17_500L, 19_300L)
        val cuts = listOf(0L, 3200L, 6200L, 11_000L, 14_900L, 20_000L, 26_200L, 29_600L, 36_500L)
        val s = Remake.spread(at, 3300, cuts, 43_470)
        assertEquals(300L, s.first())
        assertTrue("$s", s.last() in 34_000..39_800 && s.zipWithNext().all { (a, b) -> b - a > 2000 })
        assertEquals("to the cut nearby", 26_350L, s[3])
        // already over the whole video, or too short to be spread
        assertEquals(listOf(300L, 20_000L, 38_000L), Remake.spread(listOf(300L, 20_000L, 38_000L), 3000, cuts, 43_470))
        assertEquals(listOf(300L, 5000L), Remake.spread(listOf(300L, 5000L), 3000, cuts, 43_470))
        assertTrue(Remake.spread(emptyList(), 0, cuts, 43_470).isEmpty())
    }

    @Test
    fun ownContentHasItsOwnRequests() {
        val tpl = REMAKE_PROMPTS.getValue("remake_place")
        val s = Remake.placePrompt(tpl, listOf("Скидка {ui} 20%", "Ждём"), "Видео", 30_000, "", false, "Русский")
        assertTrue("1. (1.1 с) Скидка {ui} 20%\n2. (0.3 с) Ждём" in s && "Слова автора не меняй" in s)
        assertFalse(Regex("\\{(fields|rule|dur|title|request)}").containsMatchIn(s))
        assertTrue("Переведи фразы на татарский" in Remake.placePrompt(tpl, listOf("а"), "", 30_000, "tt", false, "Русский"))
        assertTrue("сократи его" in Remake.placePrompt(tpl, listOf("а"), "", 30_000, "", true, "Русский"))
        fun keys(exact: Boolean) = Remake.placeSchema(exact, 3).getJSONObject("properties").getJSONObject("lines").getJSONObject("items").getJSONObject("properties")
        assertFalse(keys(true).has("text"))
        assertTrue(keys(false).has("text") && keys(false).has("n"))
        assertEquals(3, Remake.placeSchema(true, 3).getJSONObject("properties").getJSONObject("lines").getInt("minItems"))
        assertFalse(Remake.SCHEMA.getJSONObject("properties").has("source_lang"))
        val o = Remake.prompt(REMAKE_PROMPTS.getValue("remake_own"), "мои курсы", "V", "", 30_000, "", "Русский")
        assertTrue("«мои курсы»" in o && !Regex("\\{[a-z]+}").containsMatchIn(o))
        val i = RItem("r1", "u", 1, "текст", ROptions(mode = Remake.BY_TEXT, fit = true, proofSec = 0))
        assertEquals(i, Remake.fromJson(Remake.toJson(listOf(i))).single())
        // videos made before the variants existed
        assertEquals(Remake.BY_VIDEO, Remake.itemFrom(JSONObject().put("id", "r2"))!!.opt.mode)
        assertEquals(Remake.PROOF_SEC, Remake.itemFrom(JSONObject().put("id", "r2"))!!.opt.proofSec)
        assertTrue(Remake.PROOF_SEC in Remake.PROOF_LIMITS && 0 in Remake.PROOF_LIMITS)
    }

    // ---------- the voice ----------

    @Test
    fun linesStayOnTheirShotsWhenTheyFit() {
        val l = listOf(line(0, 2000), line(3000, 5000), line(6000, 8000))
        val s = Remake.place(l, listOf(1500L, 2500L, 1000L), 10_000)
        assertEquals(listOf(0L, 3000L, 6000L), s.map { it.startMs })
        assertTrue(s.all { it.tempo == 1.0 })
    }

    @Test
    fun longLinesAreSpedUpAndNeverOverlap() {
        val l = listOf(line(0, 2000), line(2000, 4000), line(4000, 6000), line(6000, 7800))
        for (lens in listOf(listOf(2300L, 2300L, 2300L, 2300L), listOf(3000L, 1000L, 3500L, 2500L), listOf(9000L, 9000L, 9000L, 9000L))) {
            val s = Remake.place(l, lens, 8000)
            s.zipWithNext { a, b -> assertTrue("$lens $s", a.startMs + a.lenMs <= b.startMs) }
            assertTrue(s.first().startMs >= 0)
            assertTrue(s.all { it.tempo in 1.0..2.0 })
        }
        val s = Remake.place(l, listOf(2300L, 2300L, 2300L, 2300L), 8000)
        assertTrue(s.last().startMs + s.last().lenMs <= 8000)
    }

    /** Lines as tones between silences, like the answer of a voice model that reads paragraphs. */
    private fun voice(rate: Int, vararg ms: Int): ShortArray = Studio.concat(ms.mapIndexed { i, d ->
        if (i % 2 == 1) ShortArray(rate * d / 1000) else ShortArray(rate * d / 1000) { (8000 * sin(2 * PI * 220 * it / rate)).toInt().toShort() }
    })

    @Test
    fun oneSoundIsCutIntoLines() {
        val rate = 24_000
        val l = listOf(line(0, 2000, "Один два три"), line(3000, 5000, "Четыре пять"), line(6000, 8000, "Шесть семь восемь девять"))
        val c = Remake.chunks(l, "Charon")
        assertEquals(1, c.size)
        val pcm = voice(rate, 1200, 900, 800, 900, 1600)
        val p = Remake.cut(l.map { it.text }, c[0], pcm, rate)
        assertEquals(listOf(3, 2, 4), p.map { it.words.size })
        val lens = p.map { Studio.durationMs(it.pcm.size, rate) }
        listOf(1200L, 800L, 1600L).forEachIndexed { i, want -> assertTrue("$lens", abs(lens[i] - want) < 350) }
        p.forEach { x -> assertTrue(x.words.first().startMs in 0..200 && x.words.last().endMs <= Studio.durationMs(x.pcm.size, rate) + 1) }
    }

    /** The light voice model hardly pauses between lines, yet stops at a dash inside one. */
    @Test
    fun aPauseInsideALineIsNotItsEnd() {
        val rate = 24_000
        // line 1: 1.5 s · 0.1 s · line 2: 1.0 s, 0.5 s pause, 1.4 s · 0.1 s · line 3: 1.3 s
        val pcm = voice(rate, 1500, 100, 1000, 500, 1400, 100, 1300)
        val b = Remake.borders(pcm, rate, listOf(15.0, 24.0, 13.0))
        listOf(0L, 1550L, 4550L, 5900L).forEachIndexed { i, want -> assertTrue("$b", abs(b[i] - want) <= 60) }
        assertEquals(listOf(0L, 900L), Remake.borders(ShortArray(rate * 9 / 10), rate, listOf(3.0)))
    }

    @Test
    fun stretchKeepsThePitch() {
        val rate = 24_000
        val src = ShortArray(rate) { (9000 * sin(2 * PI * 200 * it / rate)).toInt().toShort() }
        val out = Remake.stretch(src, rate, 1.25)
        assertEquals(rate / 1.25, out.size.toDouble(), 2.0)
        fun crossings(a: ShortArray) = (1 until a.size).count { a[it - 1] < 0 && a[it] >= 0 }
        assertEquals(200.0, crossings(out) * rate.toDouble() / out.size, 6.0)
        // no holes and no jumps in loudness
        val mid = out.copyOfRange(2000, out.size - 2000)
        val rms = Math.sqrt(mid.sumOf { it.toDouble() * it } / mid.size)
        assertEquals(9000 / Math.sqrt(2.0), rms, 700.0)
        assertTrue(Remake.stretch(src, rate, 1.0) === src)
    }

    // ---------- subtitles ----------

    @Test
    fun subtitlesFollowTheChoice() {
        val l = listOf(line(1000, 3000))
        val v = listOf(SWord("раз", 1000, 1500), SWord("два", 1500, 2000))
        assertEquals(v, Remake.subWords(l, "voice", v))
        assertEquals(listOf("one", "two"), Remake.subWords(l, "tr", v).map { it.text })
        assertTrue(Remake.subWords(l, "", v).isEmpty())
        // without a voice the text takes the time of its line
        val s = Remake.subWords(l, "voice", emptyList())
        assertEquals(listOf("раз", "два"), s.map { it.text })
        assertTrue(s.first().startMs >= 1000 && s.last().endMs <= 3000)
    }

    @Test
    fun rareLettersGetAFontThatHasThem() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "studio/shared-files.txt").exists() }
        assertEquals("lf:comfortaa", Remake.fontFor("Сүзләр", "viral_one"))
        assertEquals("", Remake.fontFor("Слова", "viral_one"))
        assertEquals("", Remake.fontFor("Сүзләр", "pod_soft"))
        val files = root.walkTopDown().onEnter { it.name != "build" && it.name != ".git" }.filter { it.extension == "ttf" }.toList()
        for (id in Remake.WIDE_FONTS) {
            val f = files.firstOrNull { it.nameWithoutExtension.lowercase().replace(Regex("[^a-z0-9]"), "").startsWith(id) } ?: error("no font $id")
            val font = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, f)
            for (ch in "ӘәӨөҮүҖҗҢңҺһҚқҒғҰұ") assertTrue("$id has no $ch", font.canDisplay(ch))
        }
    }

    // ---------- project ----------

    private fun project() = EProject("e1", "", 1080, 1920, 10_000)

    @Test
    fun areaCoversExactlyWhatWasDrawn() {
        val a = Remake.cleanArea(RArea(0.8f, 0.6f, 0.2f, 0.5f, 1000, 4000), 10_000)
        assertEquals(0.2f, a.l, 0f)
        val b = Remake.areaBlock("b1", a, 1080, 1920)
        val r = StudioEdit.blurRect(b, 1080f, 1920f)!!
        assertEquals(216f, r.l, 1f); assertEquals(864f, r.r, 1f); assertEquals(960f, r.t, 1f); assertEquals(1152f, r.b, 1f)
        // hidden from the very first frame to the last
        assertEquals(1f, StudioEdit.dimAlpha(b, 1000), 0f)
        assertEquals(1f, StudioEdit.dimAlpha(b, 3999), 0f)
        assertEquals(0f, StudioEdit.dimAlpha(b, 4000), 0f)
        assertEquals(b, StudioEdit.blockFrom(StudioEdit.blockJson(b)))
        // tall and thin, wide and flat areas survive saving
        for (x in listOf(RArea(0f, 0f, 0.01f, 1f, 0, 10_000), RArea(0f, 0f, 1f, 0.01f, 0, 10_000))) {
            val k = Remake.areaBlock("b1", Remake.cleanArea(x, 10_000), 1080, 1920)
            val back = StudioEdit.blurRect(StudioEdit.blockFrom(StudioEdit.blockJson(k))!!, 1080f, 1920f)!!
            val want = StudioEdit.blurRect(k, 1080f, 1920f)!!
            assertEquals(want.b - want.t, back.b - back.t, 1f)
        }
    }

    @Test
    fun dressSetsSoundSubtitlesAndAreas() {
        val lines = listOf(line(1000, 3000), line(5000, 7000))
        val voice = EBlock("b1", "audio", 1000, 1500, file = "voice_0.wav", ask = Remake.VOICE)
        val area = RArea(0f, 0f, 0.5f, 0.2f, 0, 10_000)
        val p = Remake.dress(project().copy(blocks = listOf(voice)), ROptions(original = 0), lines, emptyList(), listOf(area))
        assertEquals(0f, p.clips.single().volume, 0f)
        assertEquals(1, p.blocks.count { StudioEdit.isArea(it) })
        assertTrue(p.blocks.any { EditCaptions.isSub(it) })
        // again: nothing doubles, the voice can be turned off
        val q = Remake.dress(p, ROptions(original = 100, voice = false, subs = ""), lines, emptyList(), emptyList())
        assertEquals(listOf("b1"), q.blocks.map { it.id })
        assertEquals(0f, q.blocks.single().volume, 0f)
        assertEquals(1f, q.clips.single().volume, 0f)
    }

    @Test
    fun clipIsGluedInAndTakenOut() {
        val lines = listOf(line(1000, 3000), line(5000, 7000))
        val area = RArea(0f, 0f, 0.5f, 0.2f, 0, 10_000)
        fun make(place: String, at: Long = 0) = Remake.dress(project(), ROptions(clip = place, clipAtMs = at), lines, emptyList(), listOf(area), 2000)
        val plain = Remake.dress(project(), ROptions(), lines, emptyList(), listOf(area))
        val subs = { p: EProject -> p.blocks.filter { EditCaptions.isSub(it) }.map { it.startMs } }

        val end = make("end")
        assertEquals(12_000L, EditTrack.total(end.clips))
        assertEquals(Remake.CLIP_FILE, end.clips.last().src)
        assertEquals(1f, end.clips.last().volume, 0f)
        assertEquals(0.25f, end.clips.first().volume, 0f)
        assertEquals(subs(plain), subs(end))

        val start = make("start")
        assertEquals(Remake.CLIP_FILE, start.clips.first().src)
        assertEquals(subs(plain).map { it + 2000 }, subs(start))

        // a moment inside a line moves to its nearest edge
        val mid = make("at", 5400)
        assertEquals(listOf("", Remake.CLIP_FILE, ""), mid.clips.map { it.src })
        assertEquals(5000L, mid.clips[0].toMs)
        val areas = mid.blocks.filter { StudioEdit.isArea(it) }.sortedBy { it.startMs }
        assertEquals(listOf(0L to 5000L, 7000L to 12_000L), areas.map { it.startMs to it.endMs })
        assertEquals(mid.blocks.size, mid.blocks.map { it.id }.toSet().size)

        // no clip in the settings: no gluing; and a clip put in before goes away without a trace
        for (p in listOf(end, start, mid)) {
            val back = Remake.dress(p, ROptions(clip = "end"), lines, emptyList(), listOf(area), 0)
            assertEquals(subs(plain), subs(back))
            assertEquals(1, back.clips.size)
            assertEquals(10_000L, EditTrack.total(back.clips))
        }
        assertTrue(StudioEdit.fromJson(StudioEdit.toJson(end).toString())!!.blur)
    }

    @Test
    fun voiceComesBackAfterTheClip() {
        val v = EBlock("b1", "audio", 5000, 1000, file = "voice_1.wav", ask = Remake.VOICE)
        val p = Remake.withClip(project().copy(blocks = listOf(v)), emptyList(), 2000, "at", 3000)
        assertEquals(7000L, p.blocks.single().startMs)
        assertEquals(5000L, Remake.withoutClip(p).blocks.single().startMs)
    }

    // ---------- history ----------

    @Test
    fun historyKeepsEverything() {
        val plan = Remake.parse(answer, 10_000)!!
        val i = RItem("r1", "https://youtu.be/x", 5, "мой промпт", ROptions("tt", 480, false, "Kore", "auto", 0, "tr", "pod_soft", 0.5f, "gemini-3.5-flash", "at", 4000),
            "done", "", "Исходник", "Канал", 10_000, "отправлено", "gemini-x", 10, 20, plan, "e1", "r1/v.mp4", "Movies/Lumen/v.mp4", 480, 854, 1000, 2000,
            listOf(RArea(0.1f, 0.2f, 0.5f, 0.6f, 0, 900, 0.5f)))
        assertEquals(listOf(i), Remake.fromJson(Remake.toJson(listOf(i))))
        assertTrue(Remake.fromJson("испорчено").isEmpty())
        // an id is a folder name: nothing with a path gets in
        assertNull(Remake.itemFrom(JSONObject().put("id", "../x")))
        val d = Remake.describe(i)
        for (s in listOf("мой промпт", "отправлено", "gemini-x", "Беренче юл", "Первая", "фары")) assertTrue(s, s in d)
    }

    // ---------- templates ----------

    @Test
    fun hundredTemplates() {
        val all = RemakeTemplates.ALL
        assertEquals(100, all.size)
        assertEquals(100, all.map { it.id }.toSet().size)
        assertEquals(100, all.map { it.ru }.toSet().size)
        assertEquals(100, all.map { it.prompt }.toSet().size)
        val groups = RemakeTemplates.GROUPS.map { it.id }
        assertTrue(all.all { it.group in groups && it.prompt.length > 60 })
        assertTrue(groups.all { RemakeTemplates.inGroup(it).size >= 5 })
        // the language is chosen apart
        assertTrue(all.none { Regex("татарск|на русск|на англ", RegexOption.IGNORE_CASE).containsMatchIn(it.prompt) })
        // every template asks for facts, numbers or history, not for filler
        assertTrue(all.filterNot { Regex("факт|цифр|дат|статист|истори|характеристик|величин", RegexOption.IGNORE_CASE).containsMatchIn(it.prompt) }.map { it.id }.toString(),
            all.all { Regex("факт|цифр|дат|статист|истори|характеристик|величин", RegexOption.IGNORE_CASE).containsMatchIn(it.prompt) })
        // the request itself forbids filler and keeps the facts in proofreading
        assertTrue(REMAKE_PROMPTS.getValue("remake").contains("ПЛОТНОСТЬ") && REMAKE_PROMPTS.getValue("remake_own").contains("ПЛОТНОСТЬ"))
        assertTrue(REMAKE_PROMPTS.getValue("remake_proof").contains("Факты, цифры"))
        assertTrue(RemakeTemplates.search("новости").isNotEmpty() && RemakeTemplates.search("luxury").isNotEmpty())
        assertEquals(listOf("размер скидки"), RemakeTemplates.blanks("Акция [размер скидки] !"))
    }
}
