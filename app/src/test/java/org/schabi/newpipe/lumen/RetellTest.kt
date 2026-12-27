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

class RetellTest {
    private val page = "https://news.example/2026/12/truck.html"

    @Test
    fun onlyPagesAreNews() {
        assertEquals("https://share.google/udNq0srX1Jx5wr1Zv", Retell.link("Пикап за 25 000 https://share.google/udNq0srX1Jx5wr1Zv"))
        assertEquals(page, Retell.link("«$page»"))
        for (s in listOf("https://youtu.be/i9bwnBcAZLA", "https://www.youtube.com/watch?v=i9bwnBcAZLA", "https://www.instagram.com/reel/AbC-d_12345/", "просто текст", "")) assertNull(s, Retell.link(s))
        assertEquals("https://notyoutube.com/a", Retell.link("https://notyoutube.com/a"))
    }

    @Test
    fun shareLinksLeadToTheArticle() {
        assertEquals(page, Retell.hop("<html></html>", "https://www.google.com/url?q=https%3A%2F%2Fnews.example%2F2026%2F12%2Ftruck.html&sa=D"))
        assertEquals(page, Retell.hop("<meta http-equiv=\"Refresh\" content=\"0; url='$page'\">", "https://share.google/abc"))
        assertEquals(page, Retell.hop("<script>window.location.replace(\"$page\")</script>", "https://share.google/abc"))
        assertEquals(page, Retell.hop("<a href='https://policies.google.com/x'>Privacy</a><a href='$page'>Go</a>", "https://share.google/abc"))
        // the article itself: its links and its own reload every 5 minutes lead nowhere
        val text = "Слово за словом о новом пикапе. ".repeat(30)
        assertNull(Retell.hop("<meta http-equiv='refresh' content='300; url=/other'><p>$text</p><a href='https://a.b/'>x</a><script>if (x) location.href = 'https://ads.example/'</script>", page))
    }

    @Test
    fun picturesOfTheArticleOnly() {
        val p = "<p>${"Компания показала пикап с пластиковым кузовом. ".repeat(8)}</p>"
        val l = Retell.images("""<html><head><meta property="og:image" content="https://cdn.example/a/truck-1200x675.jpg"></head><body class="has-widget">
            <header><img src="/img/logo.png"></header>
            <article><h1>T</h1><img src="https://cdn.example/a/truck-640x360.jpg" alt="Пикап спереди">$p
            <figure><picture><source srcset="/p/cabin-480.webp 480w, /p/cabin-1280.webp 1280w, /p/cabin-4000.webp 4000w"><img src="data:image/gif;base64,AA"></picture><figcaption>Салон без экрана</figcaption></figure>$p
            <img data-src="/p/bed.jpg" src="/blank.gif"><img src="/p/dot.jpg" width="1" height="1"><img src="/p/x.svg">
            <div class="related"><img src="/p/other.jpg"></div></article>
            <aside><img src="/p/side.jpg"></aside></body></html>""", page)
        assertEquals(listOf("https://cdn.example/a/truck-1200x675.jpg" to "Пикап спереди", "https://news.example/p/cabin-1280.webp" to "Салон без экрана", "https://news.example/p/bed.jpg" to ""), l)
        // a resizer keeps the picture in its query
        assertEquals(2, Retell.images("<div><p>${"слово ".repeat(60)}</p><img src='/img?u=1'><img src='/img?u=2'></div>", page).size)
        assertEquals("https://a.b/c,d_1.jpg", Retell.fromSet("https://a.b/c,d_1.jpg 800w, https://a.b/c,d_2.jpg 400w"))
    }

    private val art = RtArticle("Пикап {wish}", "Текст с {lang} и \$1", "news.example", page, listOf(RtPic("retell_0.jpg", "Спереди", 1200, 675), RtPic("retell_1.jpg", "", 800, 1200), RtPic("retell_2.jpg", "Лого", 600, 600)))

    @Test
    fun requestHasEverything() {
        val s = Retell.prompt(REMAKE_PROMPTS.getValue("remake_retell"), art, 30_000, "", "с юмором", "Подписывайтесь!", "Русский")
        assertTrue("Текст с {lang} и \$1" in s && "Пикап {wish}" in s && "с юмором" in s && "Подписывайтесь!" in s && "1. Спереди" in s && "2. без подписи" in s && "длиной 30 с" in s)
        val clean = Retell.prompt(REMAKE_PROMPTS.getValue("remake_retell"), RtArticle("T", "текст", "", ""), 30_000, "tt", "", "", "Русский")
        assertFalse(clean, Regex("\\{[a-z]+\\}").containsMatchIn(clean))
        assertTrue("татарский" in clean)
        assertTrue(Retell.letters(30_000, "") in 330..380)
        assertTrue(Retell.letters(30_000, "Подписывайтесь на канал!") < Retell.letters(30_000, ""))
    }

    @Test
    fun everyLineGetsAPicture() {
        assertEquals(listOf(1, 0, 3, 0), Retell.share(listOf(1, -1, 3, 7), 4, setOf(2)))
        assertEquals(listOf(-1, -1), Retell.share(listOf(0, 1), 2, setOf(0, 1)))
        assertEquals(listOf(0, 0, 0), Retell.share(listOf(-1, -1, -1), 1, emptySet()))
    }

    private fun answer(n: Int, len: Int = 50) = """{"title":"Пикап за 25 000","lang":"ru","summary":"О пикапе","bad":[3],"lines":[""" +
        (1..n).joinToString(",") { """{"text":"$it ${"а".repeat(len)}","tr":"","pic":${if (it % 2 == 0) 3 else 1}}""" } + "]}"

    @Test
    fun linesFillTheChosenLength() {
        val p = Retell.parse(answer(6), 30_000, "", 3)!!
        assertEquals(6, p.lines.size)
        assertTrue(p.lines.zipWithNext().all { (a, b) -> b.fromMs >= a.toMs } && p.lines.last().toMs <= 30_000)
        assertTrue(p.lines.last().toMs > 24_000)
        assertTrue(p.lines.none { it.pic == 2 })
        assertEquals("Пикап за 25 000", p.title)
        // far too much text: shortened, the ending stays
        val long = Retell.parse(answer(30), 30_000, "", 3)!!
        assertTrue(long.lines.size in 3..12 && long.lines.last().text.startsWith("30 "))
        assertNull(Retell.parse("{\"lines\":[]}", 30_000, "", 3))
        // the ending of the author has its own time
        val t = Remake.withTail(Retell.parse(answer(5), 30_000, "Подписывайтесь на канал!", 3)!!, "Подписывайтесь на канал!", 30_000)
        assertEquals(-1, t.lines.last().pic)
        assertEquals(6, t.lines.size)
    }

    @Test
    fun picturesFollowTheVoice() {
        val lines = listOf(RLine(0, 5000, "a", atMs = 200, lenMs = 4000, pic = 0), RLine(5000, 9000, "b", atMs = 6000, lenMs = 3000, pic = 1), RLine(9000, 12_000, "c", pic = 0), RLine(13_000, 15_000, "end"))
        assertEquals(listOf(RtSlide(0, 6000, 0, 0), RtSlide(6000, 9000, 1, 0), RtSlide(9000, 16_000, 0, 1)), Retell.slides(lines, 16_000))
        val plan = RPlan("Заголовок", "ru", "", false, "", emptyList(), lines)
        val voice = EBlock("b1", EditMusic.KIND, 0, 1000, ask = Remake.VOICE)
        val p = Retell.dress(EProject("e", "", 720, 1280, 15_000, listOf(voice)), plan, art, true, 16_000)
        // a wide photo stands on its blurred copy, a tall one fills the frame
        assertEquals(listOf("retell_back_0.jpg", "retell_0.jpg", "retell_1.jpg", "retell_back_0.jpg", "retell_0.jpg"), p.blocks.filter { it.kind == "image" }.map { it.file })
        assertEquals(p.blocks.size, p.blocks.map { it.id }.toSet().size)
        assertEquals(16_000, p.blocks.filter { it.kind == "image" }.maxOf { it.endMs })
        assertEquals(listOf("Заголовок", "news.example"), p.blocks.filter { it.kind == "text" }.map { it.text })
        // put again: nothing doubles, the voice stays; subtitles are made over the pictures
        val again = Retell.dress(p, plan, art, false, 16_000)
        assertEquals(6, again.blocks.size)
        assertTrue(again.blocks.any { it.ask == Remake.VOICE })
        assertEquals(again, StudioEdit.fromJson(StudioEdit.toJson(again).toString()))
        val d = Remake.dress(again, ROptions(mode = Remake.BY_NEWS, original = 0), lines, emptyList(), emptyList())
        assertTrue(d.blocks.indexOfFirst { EditCaptions.isSub(it) } > d.blocks.indexOfLast { it.kind == "image" })
    }

    @Test
    fun everythingIsKept() {
        assertEquals(art, Retell.from(Retell.json(art)))
        assertNull(Retell.from("x"))
        val i = RItem("r1", page, 1, "с юмором", ROptions(mode = Remake.BY_NEWS, head = false), plan = RPlan("T", "ru", "", false, "", emptyList(), listOf(RLine(0, 1000, "a", pic = 2))))
        val b = Remake.itemFrom(Remake.itemJson(i))!!
        assertEquals(i.opt, b.opt)
        assertEquals(2, b.plan!!.lines[0].pic)
    }

    /** What is taken from a real page: LUMEN_RETELL_PAGE=<saved HTML>, LUMEN_RETELL_URL=<its address>; skipped in normal builds. */
    @Test
    fun savedPage() {
        val f = java.io.File(System.getenv("LUMEN_RETELL_PAGE").orEmpty())
        org.junit.Assume.assumeTrue(f.isFile)
        val url = System.getenv("LUMEN_RETELL_URL").orEmpty()
        val html = f.readText()
        assertNull(Retell.hop(html, url))
        val (title, text, _) = News.article(html, url)
        val pics = Retell.images(html, url)
        java.io.File(f.path + ".txt").writeText("$title\n${text.length}\n${text.take(600)}\n" + pics.joinToString("\n"))
        assertTrue(text.length >= News.MIN_TEXT && pics.isNotEmpty())
    }

    @Test
    fun hundredWaysToRetell() {
        val all = RetellTemplates.ALL
        assertEquals(100, all.size)
        for (key in listOf<(RtTemplate) -> String>({ it.id }, { it.ru }, { it.en }, { it.prompt })) assertEquals(100, all.map(key).toSet().size)
        assertEquals(all.map { it.group }.toSet(), RetellTemplates.GROUPS.map { it.id }.toSet())
        assertTrue(RetellTemplates.GROUPS.all { RetellTemplates.inGroup(it.id).size == 10 })
        assertTrue(all.filter { r -> VoiceTone.ALL.none { it.id == r.tone } }.toString(), all.all { r -> VoiceTone.ALL.any { it.id == r.tone } })
        // the note for the voice is one short phrase, the text is ready to use: nothing to fill in
        assertTrue(all.all { it.say.length in 5..80 && ':' !in it.say && it.prompt.length in 60..300 })
        assertTrue(all.none { Regex("[\\[\\]{}]").containsMatchIn(it.prompt + it.say) })
        assertEquals("f_stress", RetellTemplates.search("подчеркнуть факты").first().id)
        assertTrue(RetellTemplates.search("whisper").isNotEmpty() && RetellTemplates.search("щщщ").isEmpty())
        val r = RetellTemplates.ALL.first { it.id == "f_stress" }
        assertEquals(r, RetellTemplates.of(" ${r.prompt}\n"))
        assertNull(RetellTemplates.of("с юмором"))
        val style = Remake.voiceStyle(ROptions(tone = r.tone, wish = r.say), "", "ru")
        assertTrue(style, "диктор новостей" in style && r.say in style)
        val p = Retell.prompt(REMAKE_PROMPTS.getValue("remake_retell"), art, 30_000, "ru", r.prompt, "", "Русский")
        assertTrue(p, r.prompt in p && "важнее правила 2" in p)
    }
}
