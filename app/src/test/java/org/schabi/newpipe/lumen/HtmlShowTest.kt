/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HtmlShowTest {
    @get:Rule val tmp = TemporaryFolder()

    private val passport = """{"title":"Фокус","live":true,"duration":10,"heroes":[{"name":"Тим"},{"name":"Нова"}],"scenes":[{"id":"a","start":0,"end":3,"say":"Раз два три."},{"id":"b","start":3,"end":10,"say":"Четыре пять."}]}"""
    private fun doc(p: String = passport, body: String = "const s=(window.LUMEN||show).scenes;") =
        "<!DOCTYPE html>\n<html lang=\"ru\">\n<head>\n<title>Док</title>\n<script type=\"application/json\" id=\"lumen\">$p</script>\n</head>\n<body><svg data-lumen-stage></svg><script>$body</script></body>\n</html>"

    @Test
    fun pageIsFoundInAnAnswer() {
        val h = doc()
        assertEquals(h, HtmlShow.extract("Вот файл:\n```html\n$h\n```\nГотово!"))
        assertEquals(h, HtmlShow.extract("текст $h ещё текст"))
        // the file itself, with Windows line ends
        assertEquals(h, HtmlShow.extract(h.replace("\n", "\r\n")))
        assertEquals("", HtmlShow.extract("Просто ответ без кода"))
        assertTrue(HtmlShow.extract("```\n<svg viewBox='0 0 1 1'></svg>\n```").startsWith("<svg"))
        assertTrue(HtmlShow.looksLikePage(h))
        assertFalse(HtmlShow.looksLikePage("function frame(t){}".repeat(30)))
        assertFalse(HtmlShow.looksLikePage(RelayText.request("studio_html", "", HtmlShow.nextBrief(h, "x", "", 30, "Русский", StudioAspect.PORTRAIT), false, null, false, "")))
    }

    @Test
    fun cutAnswerIsJoined() {
        val h = doc()
        val a = "```html\n" + h.substring(0, 200)
        assertTrue(HtmlShow.isCut(a))
        // the continuation repeats a piece of the seam
        assertEquals(h, HtmlShow.extract(HtmlShow.join(a, "```html\n" + h.substring(170) + "\n```")))
        assertEquals(h, HtmlShow.extract(HtmlShow.join(a, h.substring(200))))
        assertFalse(HtmlShow.isCut(h))
    }

    @Test
    fun passportGivesScenesAndText() {
        val i = HtmlShow.info(doc())
        assertTrue(i.live && i.known)
        assertEquals("Фокус", i.title)
        assertEquals(10_000L, i.durationMs)
        assertEquals(listOf("Тим", "Нова"), i.heroes)
        assertEquals("Раз два три.\n\nЧетыре пять.", HtmlShow.textOf(i))
        // says it follows the voice but never reads it
        assertFalse(HtmlShow.info(doc(body = "render(0)")).live)
        val raw = HtmlShow.info("<html><title>Т</title><script>const DURATION = 8000;</script></html>")
        assertFalse(raw.known)
        assertEquals(8_000L, raw.durationMs)
        assertEquals(12_000L, HtmlShow.guessMs("const totalSec = 12;"))
        assertEquals(HtmlShow.DEFAULT_MS, HtmlShow.guessMs("<svg/>"))
    }

    @Test
    fun pageIsAsWideAsThePicture() {
        val tag = Regex("<meta[^>]*viewport[^>]*>")
        val own = "<html><head>\n<META content='width=1080'\n name='viewport'>\n<title>T</title></head><body></body></html>"
        for (h in listOf(own, "<html><head><title>T</title></head></html>", "<svg></svg>")) {
            val p = HtmlShow.page(h, null)
            assertTrue(tag.findAll(p).single().value.contains("width=device-width"))
            assertFalse(p.contains("width=1080"))
            assertEquals(h.lines().size, p.lines().size)
        }
    }

    @Test
    fun lateModelIsLikeABusyOne() {
        val e = runCatching { HtmlEdit.timely<String> { throw java.net.SocketTimeoutException("timeout") } }.exceptionOrNull() as LlmException
        assertEquals(504, e.code)
        assertNull(e.fatal)
        assertEquals("ok", HtmlEdit.timely { "ok" })
    }

    @Test
    fun clockGoesInFirstAndLinesStay() {
        val h = doc()
        val p = HtmlShow.page(h, org.json.JSONObject().put("say", "</script>"))
        assertTrue(p.indexOf("__lv") in 0 until p.indexOf("id=\"lumen\""))
        assertEquals(h.lines().size, p.lines().size)
        assertFalse("the text of the voice must not close the script", p.contains("\"</script>\""))
        assertTrue(HtmlShow.page("<svg></svg>", null).contains("window.LUMEN=null"))
        // the engine is joined into one line: a line comment would swallow the rest
        assertTrue(HtmlShow.PRELUDE.lines().none { it.trimStart().startsWith("//") })
    }

    private fun words(vararg w: Triple<String, Long, Long>) = w.map { SWord(it.first, it.second, it.third) }

    @Test
    fun scenesFollowTheVoice() {
        val i = HtmlShow.info(doc())
        val says = HtmlShow.paragraphs(HtmlShow.textOf(i))
        val ws = words(Triple("Раз", 200, 500), Triple("два", 600, 900), Triple("три.", 1000, 1500), Triple("Четыре", 6000, 6500), Triple("пять.", 6600, 7000))
        val times = HtmlShow.sceneTimes(says, ws, 8_000)
        assertEquals(listOf(Span(0, 6000), Span(6000, 8000)), times)
        val c = HtmlShow.clock(i, HtmlShow.Fit.AUTO, times, 8_000, live = false)
        assertEquals(1500.0, c.at(3_000), 0.01)
        assertEquals(3000.0, c.at(6_000), 0.01)
        assertEquals(6500.0, c.at(7_000), 0.01)
        assertTrue("the page must not start over at the end", c.at(8_000) < 10_000)
        assertEquals(0.5, c.speeds().first, 0.01)
        assertEquals(3000.0, HtmlShow.clock(i, HtmlShow.Fit.AUTO, times, 8_000, live = true).at(3_000), 0.01)
        assertEquals(5000.0, HtmlShow.clock(i, HtmlShow.Fit.STRETCH, emptyList(), 20_000, false).at(10_000), 0.01)
        assertEquals(15_000.0, HtmlShow.clock(i, HtmlShow.Fit.LOOP, emptyList(), 20_000, false).at(15_000), 0.01)
        assertEquals(9960.0, HtmlShow.clock(i, HtmlShow.Fit.HOLD, emptyList(), 20_000, false).at(15_000), 0.01)
        val l = HtmlShow.lumen(i, says, times, ws, 8_000)
        assertEquals("b", l.getJSONArray("scenes").getJSONObject(1).getString("id"))
        assertEquals(6.0, l.getJSONArray("scenes").getJSONObject(1).getDouble("start"), 0.001)
        assertEquals(5, l.getJSONArray("words").length())
    }

    @Test
    fun clockNeverGoesBack() {
        val i = HtmlShow.info(doc())
        for (fit in HtmlShow.Fit.entries) for (total in listOf(1L, 900L, 10_000L, 61_234L)) {
            val c = HtmlShow.clock(i, fit, listOf(Span(0, total / 3), Span(total / 3, total)), total, false)
            var last = -1.0
            for (ms in 0..total step maxOf(1, total / 200)) c.at(ms).let { assertTrue("$fit $total $ms", it >= last); last = it }
        }
    }

    @Test
    fun problemsAreTold() {
        assertTrue(HtmlShow.problems(doc()).isEmpty())
        assertEquals(1, HtmlShow.problems(doc().replace("<title>", "<script src=\"https://cdn.x/gsap.js\"></script><title>")).size)
        assertEquals(1, HtmlShow.problems(doc(body = "c.getContext('webgl')")).size)
        assertTrue(HtmlShow.problems("<html><body>").isNotEmpty())
        // the SVG namespace is not a download
        assertTrue(HtmlShow.problems(doc().replace("<svg ", "<svg xmlns=\"http://www.w3.org/2000/svg\" ")).isEmpty())
    }

    @Test
    fun requestsCarryTheTemplate() {
        val s = HtmlShow.nextBrief(doc(), "Сон", "весело", 30, "Русский", StudioAspect.PORTRAIT)
        assertTrue(s.contains("0 0 1080 1920") && s.contains("Сон") && s.contains(doc()) && s.contains("героев один в один"))
        assertFalse(HtmlShow.nextBrief(null, "Сон", "", 30, "Русский", StudioAspect.PORTRAIT).contains("ШАБЛОН:"))
        assertTrue(HtmlShow.newBrief("", "", 30, "Русский", StudioAspect.LANDSCAPE).contains("0 0 1920 1080"))
    }

    @Test
    fun aChatGivesAReadyFileThatStartsByItself() {
        assertTrue(HtmlShow.chatFile("Cats & Dogs 2").contains("cats_dogs_2.html"))
        assertTrue(HtmlShow.chatFile("англ").contains("lumen_video.html"))
        val b = HtmlShow.newBrief("", "", 30, "Русский", StudioAspect.PORTRAIT)
        assertTrue(b.contains("Tap to Play") && b.contains("drawHero") && !b.contains("{w}"))
    }

    @Test
    fun projectsKeepTheirSeries() {
        val st = HtmlStore(tmp.root)
        val p = st.create("Серия", StudioAspect.PORTRAIT, 1000)
        val a = st.add(p.id, doc(), "тема", 1001)!!
        val b = st.add(p.id, doc().replace("Фокус", "Сон"), "", 1001)!!
        assertTrue(a.id != b.id)
        assertEquals(a.id, st.get(p.id)!!.template!!.id)
        assertEquals("Сон", b.name)
        st.editEpisode(p.id, b.id, 1002) { it.copy(voiced = it.text, words = words(Triple("Раз", 0, 5)), voiceMs = 5, voiceBy = "mic", fit = HtmlShow.Fit.LOOP) }
        val e = HtmlStore(tmp.root).get(p.id)!!.episodes[1]
        assertEquals(listOf(SWord("Раз", 0, 5)), e.words)
        assertEquals(HtmlShow.Fit.LOOP, e.fit)
        // the text of a changed page is taken only when the author did not touch the old one
        st.replace(p.id, a.id, doc().replace("Четыре пять.", "Шесть."), 1003)
        assertTrue(st.get(p.id)!!.episodes[0].text.endsWith("Шесть."))
        st.editEpisode(p.id, a.id, 1004) { it.copy(text = "Мой текст") }
        st.replace(p.id, a.id, doc(), 1005)
        assertEquals("Мой текст", st.get(p.id)!!.episodes[0].text)
        val copy = st.duplicate(p.id, "Копия", 1006)!!
        assertEquals(doc(), st.html(copy.id, a.id))
        st.removeEpisode(p.id, a.id, 1007)
        assertEquals(b.id, st.get(p.id)!!.template!!.id)
        assertEquals("", st.html(p.id, a.id))
        assertEquals(2, st.list().size)
        st.delete(p.id)
        assertNull(st.get(p.id))
        assertNotNull(st.get(copy.id))
    }

    @Test
    fun takeLosesOnlyTheSilence() {
        val t = HtmlVoice.trim(HtmlVoice.Take(ShortArray(10_000), 1000, words(Triple("Да", 2000, 2500), Triple("нет", 5000, 6000))), listOf(Span(2000, 2500), Span(5000, 6000)))
        assertEquals(4500L, t.ms)
        assertEquals(listOf(SWord("Да", 150, 650), SWord("нет", 3150, 4150)), t.words)
    }

    @Test
    fun dialogueIsPutInOrder() {
        // two paragraphs of one voice in a chunk: 1000 samples = 1 s
        val cut = HtmlVoice.cut(ShortArray(6000), 1000, listOf(words(Triple("Раз", 1000, 2000)), words(Triple("три", 4000, 5000))))
        assertEquals(listOf(2150L, 2350L), cut.map { it.ms })
        assertEquals(SWord("Раз", 150, 1150), cut[0].words.single())
        assertEquals(SWord("три", 1000, 2000), cut[1].words.single())
        assertEquals(0L, HtmlVoice.cut(ShortArray(10), 1000, listOf(emptyList())).single().ms)
    }

    @Test
    fun heroesKeepTheirVoices() {
        val known = listOf(CastRole("Тим", "m", "", "Puck"))
        val l = HtmlVoice.keep(listOf(CastRole("Нова", "f", "", "Kore"), CastRole("тим", "m", "", "Charon"), CastRole("Бит", "m", "", "Puck")), known)
        assertEquals("Kore", l[0].voice)
        assertEquals("Puck", l[1].voice)
        assertTrue(l[2].voice.isNotBlank() && l[2].voice !in setOf("Puck", "Kore"))
        val st = HtmlStore(tmp.root)
        val p = st.create("С", StudioAspect.SQUARE, 1)
        val e = st.add(p.id, doc(), "", 2)!!
        st.edit(p.id, 3) { it.copy(cast = CastOpt(on = true, comic = "epic"), roles = l) }
        st.editEpisode(p.id, e.id, 4) { it.copy(given = CutsCast("k", l, listOf("Нова", "Бит"), listOf("angry", ""))) }
        val got = st.get(p.id)!!
        assertEquals(l, got.roles)
        assertEquals(CastOpt(on = true, comic = "epic"), got.cast)
        assertEquals(listOf("Нова", "Бит"), got.episodes[0].given!!.who)
    }

    @Test
    fun scriptOfTheAi() {
        val none = HtmlShow.info("<html><script>const DURATION = 52;</script></html>")
        val a = """{"seconds":52,"roles":[{"name":"Шурале","gender":"m","about":"леший","voice":"Puck"},{"name":"Батыр","gender":"m","about":"парень"}],
            "lines":[{"t":0,"who":"Батыр","say":"scared","text":"Кто здесь?"},{"t":6.5,"who":"шурале","say":"Laughing!","text":"Я, Шурале!"},{"t":5,"who":"Батыр","say":"","text":"Не боюсь."},{"t":9,"text":" "}]}"""
        val s = HtmlScript.parse(a, HtmlScript.CAST, none)!!
        assertEquals(listOf("Кто здесь?", "Я, Шурале!", "Не боюсь."), s.lines)
        assertEquals(listOf(0L, 6500L, 6500L), s.marks)
        assertEquals(listOf("Батыр", "Шурале", "Батыр"), s.who)
        assertEquals("scared", s.how[0])
        assertEquals(52_000L, s.pageMs)
        // the answer of an older prompt: words only
        val old = HtmlScript.parse("```json\n{\"lines\":[\"Раз.\",\"Два.\"]}\n```", CastOpt(), none)!!
        assertEquals(listOf("Раз.", "Два."), old.lines)
        assertTrue(old.marks.isEmpty())
        assertNull(HtmlScript.parse("{\"lines\":[]}", CastOpt(), none))
        // a scene without words
        val two = none.copy(scenes = listOf(HtmlShow.Scene("a", 0, 5000, ""), HtmlShow.Scene("b", 5000, 9000, "")))
        assertNull(HtmlScript.parse("{\"lines\":[{\"t\":0,\"text\":\"Раз\"},{\"t\":1,\"text\":\"Два\"}]}", CastOpt(), two))
        assertEquals(listOf("Раз Два", "Три"), HtmlScript.joined(listOf("Раз", "Два", "Три"), HtmlScript.groups(listOf(0, 1000, 5000), two.scenes)))
        assertTrue(STUDIO_PROMPTS["studio_html_text"]!!.contains("{html}"))
        assertTrue(HtmlScript.code("<img src=\"data:image/png;base64," + "A".repeat(500) + "\">").length < 40)
    }

    @Test
    fun linesHoldTheMomentsOfThePage() {
        fun at(vararg s: Long) = s.mapIndexed { i, x -> Span(x, s.getOrElse(i + 1) { 20_000 }) }
        assertEquals(listOf(0, 1, 2), HtmlScript.ties(listOf(0, 5000, 10_000), at(0, 4000, 11_000), 20_000, 20_000))
        // two lines at one moment, then a jump
        assertEquals(listOf(0, 1), HtmlScript.ties(listOf(0, 5000, 5000), at(0, 4000, 11_000), 20_000, 20_000))
        // nothing is left of the page for the last words
        assertEquals(listOf(0, 1), HtmlScript.ties(listOf(0, 5000, 19_500), at(0, 4000, 11_000), 20_000, 20_000))
        assertTrue(HtmlScript.ties(listOf(0), emptyList(), 1000, 1000).isEmpty())
        val st = HtmlStore(tmp.root)
        val p = st.create("М", StudioAspect.SQUARE, 1)
        assertTrue(p.cast.on && p.cast.emote)
        val e = st.add(p.id, doc(), "", 2)!!
        st.editEpisode(p.id, e.id, 3) { it.copy(marks = listOf(0, 700)) }
        assertEquals(listOf(0L, 700L), st.get(p.id)!!.episodes[0].marks)
    }

    @Test
    fun directionsInTheVoiceAreHeard() {
        val text = "Кто здесь? Я Шурале, хозяин леса!"
        assertFalse(HtmlVoice.leaked("Кто здесь? Я Шурале, хозяин леса.", "Прочитай по-русски, ровно и уверенно", "scared", text))
        assertFalse(HtmlVoice.leaked("[laughing loudly] Кто здесь?", "", "laughing", text))
        assertTrue(HtmlVoice.leaked("Director's notes, never spoken. Кто здесь?", "Прочитай по-русски", "", text))
        assertTrue(HtmlVoice.leaked("Прочитай по-русски ровно и уверенно. Кто здесь?", "Прочитай по-русски, ровно и уверенно", "", text))
        assertTrue(HtmlVoice.leaked("Scared whispering. Кто здесь?", "", "scared, whispering", text))
    }

    @Test
    fun languageOfThePage() {
        assertEquals("ru", VoiceLangs.page("<html lang=\"en\"><script>const subtitles = ['Привет, это большой лес', 'Кто здесь живёт?'];</script>"))
        assertEquals("tt", VoiceLangs.page("<html><script>say('Шүрәле урманда яши, бик көчле һәм көлкеле')</script>"))
        assertEquals("de", VoiceLangs.page("<html lang=\"de\"><body>Hallo</body>"))
        assertFalse(VoiceLangs.fits("Who is there in the forest?", "ru"))
        assertTrue(VoiceLangs.fits("Кто там, YouTube?", "ru"))
        assertNull(HtmlScript.parse("{\"lines\":[{\"t\":0,\"text\":\"Who is there in the forest\"}]}", CastOpt(), HtmlShow.info("<html></html>"), "ru"))
        assertTrue(VoiceLangs.rule("tt").contains("татарский"))
    }

    @Test
    fun retellingOfAVideo() {
        assertEquals("https://www.youtube.com/watch?v=N8gHhtN7aM4", HtmlRetell.link("Смотри https://youtu.be/N8gHhtN7aM4?si=98lyISNjpqJKwG_r!"))
        assertEquals("https://www.youtube.com/watch?v=N8gHhtN7aM4", HtmlRetell.link("https://m.youtube.com/watch?v=N8gHhtN7aM4&t=3"))
        assertEquals("https://www.youtube.com/watch?v=N8gHhtN7aM4", HtmlRetell.link("https://youtube.com/shorts/N8gHhtN7aM4"))
        assertNull(HtmlRetell.link("https://example.com/watch?v=N8gHhtN7aM4"))
        assertNull(HtmlRetell.link(null))
        assertEquals("motion", HtmlRetell.style("nope").id)
        val a = StudioAspect.entries.first { it.label == "9:16" }
        val b = HtmlRetell.newBrief(HtmlRetell.style("comic"), "про кота", 45, HtmlRetell.Langs("English", "English"), a)
        assertTrue(b.contains("lumen.html") && b.contains("про кота") && b.contains("Язык речи и надписей: English") && b.contains("108 слов") && b.contains("комикс"))
        assertFalse(b.contains("Тон диктора"))
        val two = HtmlRetell.storyBrief(listOf("Тим"), HtmlRetell.style("story"), "", 30, HtmlRetell.Langs("English", "русский", "Весело"))
        assertTrue(two.contains("Тим") && two.contains("в кадре (заголовки, подписи, цифры, имена): English") && two.contains("реплик (say в паспорте): русский") && two.contains("Тон диктора: Весело"))
        assertEquals("Спор о рыбе", HtmlRetell.title("**Название: Спор о рыбе**\n00:00 сцена"))
        assertEquals("", HtmlRetell.promo(emptyList()))
        val pr = HtmlRetell.promo(listOf("question", "comment", "nope"))
        assertTrue(pr.startsWith("Продвижение") && pr.contains("вопроса прямо к зрителю") && pr.contains("для комментариев") && pr.lines().size == 3)
        assertTrue(HtmlRetell.newBrief(HtmlRetell.style("motion"), "", 30, HtmlRetell.Langs("English", "English"), a, listOf("shock")).contains("неожиданный факт"))
        assertEquals(HtmlRetell.PROMOS.size, HtmlRetell.PROMOS.map { it.id }.toSet().size)
        assertEquals(HtmlRetell.FRAMES.size, HtmlRetell.FRAMES.map { it.id }.toSet().size)
        // the author of the retold video is not named
        val named = HtmlRetell.newBrief(HtmlRetell.style("motion"), "", 30, HtmlRetell.Langs("English", "English"), a, channel = "Mr Tech Guy")
        assertTrue(named.contains("не называй автора видео") && named.contains("«Mr Tech Guy»"))
        assertTrue(HtmlRetell.storyBrief(emptyList(), HtmlRetell.style("story"), "", 30, HtmlRetell.Langs("English", "English"), channel = "Mr Tech Guy").contains("«Mr Tech Guy»"))
        assertTrue(HtmlRetell.names("<script>say:'Thanks to mr tech guy!'</script>", "Mr Tech Guy"))
        assertTrue(HtmlRetell.names("<div>@MrTechGuy</div>", "Mr Tech Guy"))
        assertFalse(HtmlRetell.names("<div>Muse Video Two</div>", "Mr Tech Guy"))
        assertFalse(HtmlRetell.names("<div>AB</div>", "AB"))
        assertFalse(HtmlRetell.names("<img src=\"data:image/png;base64,MrTechGuyAAAA\">", "MrTechGuy"))
        assertEquals("", HtmlRetell.author(""))
        assertEquals("", StudioFootage.langRule(""))
        assertEquals("", StudioFootage.langRule("zz"))
        assertTrue(StudioFootage.langRule("en").contains("«Английский» (English)") && StudioFootage.langRule("en").contains("даже если"))
        assertEquals("с дрона, без людей", HtmlRetell.plus("с дрона", "без людей"))
        assertEquals("с дрона", HtmlRetell.plus("с дрона", "с дрона"))
        assertEquals("без людей", HtmlRetell.plus("", "без людей"))
        assertTrue(HtmlRetell.gist("Alejavi Rivera").contains("«Alejavi Rivera»") && HtmlRetell.gist("").contains("не называй автора"))
        HtmlRetell.cutsTopic("Главное: X", "весело").let { assertTrue(it.contains("Подача (главное): весело") && it.endsWith("Главное: X") && it.contains("не называй автора")) }
        assertEquals("", HtmlRetell.framing(""))
        assertEquals("", HtmlRetell.framing("nope"))
        val fr = HtmlRetell.newBrief(HtmlRetell.style("story"), "", 45, HtmlRetell.Langs("English", "English"), a, emptyList(), "whatif")
        assertTrue(fr.contains("Каркас сюжета (обязательно)") && fr.contains("кольцевой финал") && fr.contains("речевая метка"))
        assertTrue(HtmlRetell.storyBrief(emptyList(), HtmlRetell.style("story"), "", 30, HtmlRetell.Langs("English", "English"), listOf("plotcta"), "mystery").let { it.contains("ложный след") && it.contains("внутри сюжета") || it.contains("частью сюжета") })
        assertTrue(HtmlRetell.bare("<html>" + "x".repeat(5000) + "</html>"))
        assertFalse(HtmlRetell.bare(doc() + "x".repeat(20_000)))
    }

    @Test
    fun editsKeepTheRestOfThePage() {
        val pic = "data:image/png;base64," + "A".repeat(500)
        val src = (1..60).map { if (it == 7) "<img src='$pic'>" else "<path d='M$it 0'/>" }.joinToString("\r\n")
        assertTrue(HtmlEdit.usable(src))
        assertFalse(HtmlEdit.usable("<html>" + "x".repeat(9000)))
        assertTrue(HtmlEdit.numbered(src).contains("7| <img src='data:KEEP0'>"))
        val r = HtmlEdit.apply(src, "```\n<<<10-12\nnew\n>>>\n<<<7\n<img id='a' src='data:KEEP0'>\n>>>\n<<<60+\nend\n>>>\n<<<20-21\n>>>\n```")
        val l = r.html.split("\n")
        assertEquals(57, l.size)
        assertEquals("<img id='a' src='$pic'>", l[6])
        assertEquals("<path d='M9 0'/>", l[8])
        assertEquals("new", l[9])
        assertEquals("<path d='M13 0'/>", l[10])
        assertEquals("end", l.last())
        assertEquals(54, r.kept)
        assertEquals(54 / 59.0, HtmlEdit.shapes(src, r.html), 0.001)
        assertTrue(HtmlShow.info(doc()).live)
        assertFalse(HtmlShow.info(HtmlEdit.timed(doc())).live)
        assertEquals(HtmlShow.info(doc()).scenes, HtmlShow.info(HtmlEdit.timed(doc())).scenes)
        // copied line numbers are dropped
        assertEquals("a", HtmlEdit.apply(src, "<<<1-1\n1| a\n>>>").html.lines().first())
        for (bad in listOf("OK", "<<<1-5\na\n>>>\n<<<4-6\nb\n>>>", "<<<70-71\na\n>>>", "<<<1-2\ncut", "<<<5-3\na\n>>>"))
            assertTrue(bad, runCatching { HtmlEdit.apply(src, bad) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(HtmlShow.nextEdits(src, "Рыба", "", 30, "русский", StudioAspect.SQUARE, true).contains("Рыба"))
    }

    @Test
    fun shortenedPageIsNotTaken() {
        val old = "<!DOCTYPE html><html>" + "function hero(){draw()}".repeat(5000) + "</html>"
        assertNull(HtmlShow.lost(old, old.take(105_000), 0.8))
        assertTrue(HtmlShow.lost(old, old.take(42_000), 0.8) != null)
        assertTrue(HtmlShow.lost(old, old.take(42_000), 0.5) != null)
        assertTrue(HtmlShow.lost(old, "$old// ... остальной код без изменений", 0.8) != null)
        assertTrue(HtmlShow.lost(old, "$old/* ... rest of the code */", 0.8) != null)
        assertNull(HtmlShow.lost(old, "$old// рисуем героя и фон", 0.8))
        assertFalse(HtmlShow.pageModels("gemini-3.1-flash-lite").any { "lite" in it })
        assertEquals("gemini-pro-latest", HtmlShow.pageModels("gemini-pro-latest").first())
        val st = HtmlStore(tmp.root)
        val p = st.create("Н", StudioAspect.SQUARE, 1)
        val e = st.add(p.id, doc(), "", 2)!!
        st.replace(p.id, e.id, "<html>2</html>", 3)
        assertEquals(doc(), st.prevFile(p.id, e.id).readText())
        st.replace(p.id, e.id, st.prevFile(p.id, e.id).readText(), 4)
        assertEquals(doc(), st.html(p.id, e.id))
        assertEquals("<html>2</html>", st.prevFile(p.id, e.id).readText())
    }

    @Test
    fun scriptInAnotherLanguage() {
        val ru = "Полночь в лесу. Дровосек ещё не знает, кто следит за ним из темноты."
        val tt = "Шүрәле урманда яши, бик көчле һәм көлкеле."
        assertFalse(VoiceLangs.other(ru, "", ""))
        assertFalse(VoiceLangs.other(ru, "", "ru"))
        assertTrue(VoiceLangs.other(ru, "", "en"))
        assertTrue(VoiceLangs.other(ru, "ru", "tt"))
        assertTrue(VoiceLangs.other(ru, "", "tt"))
        assertTrue(VoiceLangs.other(tt, "", "ru"))
        assertFalse(VoiceLangs.other(tt, "tt", "tt"))
        // German or English cannot be told by the letters: the author's words stay
        assertFalse(VoiceLangs.other("Der Wald ist dunkel und still", "", "de"))
        assertTrue(VoiceLangs.other("The forest is dark and quiet", "en", "de"))
        assertEquals("ru", VoiceLangs.read(ru, "ru", "tt"))
        assertEquals("tt", VoiceLangs.read(tt, "", ""))
        assertTrue(HtmlScript.translatePrompt(listOf("Раз"), listOf("Тим"), "tt").contains("1. [Тим] Раз"))
    }

    @Test
    fun endingAndSubtitles() {
        val s = HtmlScript.Script(listOf("Раз.", "Два."), listOf(0, 4000), emptyList(), listOf("А", "Б"), listOf("sad", ""), 0)
        val x = HtmlScript.withTail(s, " Подпишись! ", 10_000)
        assertEquals(listOf("Раз.", "Два.", "Подпишись!"), x.lines)
        assertEquals("Б", x.who.last())
        assertTrue(x.marks.last() in 9000..10_000)
        assertEquals(2, HtmlScript.withTail(s, "", 10_000).lines.size)
        assertNull(HtmlScript.proofread("{\"lines\":[\"Раз\"]}", 2, "ru"))
        val w = listOf(SWord("Кто", 0, 300), SWord("здесь?", 350, 800), SWord("Я", 900, 1000), SWord("Шурале", 1050, 1600), SWord("дальше", 3000, 3400))
        val g = HtmlSubs.groups(w)
        assertEquals(listOf(0..1, 2..3, 4..4), g)
        assertEquals(0 to 1, HtmlSubs.at(w, g, 500))
        assertEquals(1 to 0, HtmlSubs.at(w, g, 950))
        assertNull(HtmlSubs.at(w, g, 2500))
    }

    @Test
    fun frameNumberIsReadBack() {
        fun cells(n: Int) = IntArray(HtmlShow.CELLS) { i -> if (i == 0 || i == 31 || i in 2..15 && n shr (i - 2) and 1 == 1 || i in 16..29 && n shr (i - 16) and 1 == 0) 240 else 9 }
        for (n in listOf(0, 1, 5000, HtmlShow.MARKS)) assertEquals(n, HtmlShow.marker(cells(n)))
        // an empty picture, a picture without the strip, a torn number
        assertEquals(-1, HtmlShow.marker(IntArray(HtmlShow.CELLS)))
        assertEquals(-1, HtmlShow.marker(IntArray(HtmlShow.CELLS) { 255 }))
        assertEquals(-1, HtmlShow.marker(cells(7).also { it[2] = 0 }))
    }

    @Test
    fun movementOfThePicture() {
        assertEquals(0, HtmlShow.moved(IntArray(100) { 50 }, IntArray(100) { 53 }))
        assertEquals(1, HtmlShow.moved(IntArray(1000) { 50 }, IntArray(1000) { if (it == 7) 90 else 50 }))
        assertEquals(50, HtmlShow.moved(IntArray(100) { 50 }, IntArray(100) { if (it < 50) 90 else 50 }))
        assertEquals(0, HtmlShow.moved(IntArray(0), IntArray(5)))
    }

    @Test
    fun partsCoverTheWholeVideo() {
        for (n in 1..3) {
            val c = HtmlFilm.cuts(13, 1553, n)
            assertEquals(1553, c.last())
            assertEquals(n, c.size)
            assertTrue(c.first() > 13 && c.zipWithNext().all { (a, b) -> b > a })
        }
        assertEquals(1, HtmlFilm.lanes(100, 1.0, 3))
        assertEquals(3, HtmlFilm.lanes(1500, 4.0, 3))
        assertEquals(2, HtmlFilm.lanes(1500, 4.0, 2))
        assertEquals(1, HtmlFilm.lanes(1500, 80.0, 3))
    }

    @Test
    fun readyStylesOfSubtitles() {
        assertEquals(null, HtmlSubs.styled(""))
        assertEquals(null, HtmlSubs.styled("yellow"))
        assertEquals("viral_yellow", HtmlSubs.styled("ts:viral_yellow")?.id)
        // a style that is gone falls back to the default one
        assertEquals("viral_yellow", HtmlSubs.styled("ts:nope")?.id)
        val w = listOf("One", "two", "three", "four", "five").mapIndexed { i, x -> SWord(x, i * 300L, i * 300L + 250) }
        assertEquals(listOf(0..1, 2..3, 4..4), HtmlSubs.groups(w, 40, 2))
        val st = HtmlStyledSubs(w, TextStyles.of("viral_yellow")!!, 0.78f, 30)
        assertEquals(null, st.at(-500))
        assertTrue(st.at(320) != null)
        assertEquals(null, st.at(5000))
    }

    @Test
    fun blurAreasKeepTheirPlaceAndTime() {
        val a = RArea(0.8f, 0.05f, 0.95f, 0.15f, 1000, 9000, 0.5f)
        assertEquals(listOf(a), BlurAreas.from(BlurAreas.json(listOf(a))))
        assertEquals(emptyList<RArea>(), BlurAreas.from("not json"))
        val c = BlurAreas.clean(RArea(0.9f, 0.4f, 0.1f, 0.2f, -5, 99_000, 3f), 20_000)
        assertTrue(c.l < c.r && c.t < c.b && c.fromMs == 0L && c.toMs == 20_000L && c.k == 1f)
    }
}
