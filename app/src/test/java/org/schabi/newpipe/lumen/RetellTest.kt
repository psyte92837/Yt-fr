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
        assertTrue(Retell.letters(30_000, "") in 420..460)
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

    // ---------- motion, tight voice, music ----------

    private val said = listOf(RLine(0, 0, "Пикап за 25 000 долларов уже в продаже", atMs = 0, lenMs = 5200, pic = 0, emoji = "🚗"),
        RLine(0, 0, "В 2026 году спрос вырос на 40%", atMs = 5250, lenMs = 4000, pic = 1), RLine(0, 0, "Очередь огромная", atMs = 9300, lenMs = 3000, pic = 0, emoji = "😮"))

    @Test
    fun livelyPicturesKeepMoving() {
        val plan = RPlan("Заголовок", "ru", "", false, "", emptyList(), said)
        val p = Retell.dress(EProject("e", "", 720, 1280, 13_000), plan, art, true, 12_800, lively = true)
        val shots = p.blocks.filter { it.kind == "image" && it.file.startsWith("retell_") && "back" !in it.file && it.file != RetellMotion.BAR }
        assertTrue(shots.size in 6..8)
        val starts = shots.map { it.startMs }.sorted() + 12_800L
        assertEquals(0, starts.first())
        assertTrue(starts.zipWithNext().all { (a, b) -> b - a in 900..3000 })
        assertEquals(12_800, shots.maxOf { it.endMs })
        // something on the screen moves at every moment
        for (t in 0L..12_600L step 100) assertTrue("$t", shots.any { b -> t >= b.startMs && t + 100 <= b.endMs && EditKeys.at(b, t).let { a -> EditKeys.at(b, t + 100).let { z -> a.x != z.x || a.y != z.y || a.w != z.w } } })
        // a photo over the whole frame never shows its edge while it runs
        for (b in shots.filter { it.look == "plain" }) for (t in b.startMs..b.endMs step 50) EditKeys.at(b, t).let { k ->
            assertTrue("${b.file} $t", k.x - k.w / 2 <= 0.001f && k.x + k.w / 2 >= 0.999f && k.y - k.w * b.ratio * 9 / 16 / 2 <= 0.001f && k.y + k.w * b.ratio * 9 / 16 / 2 >= 0.999f)
        }
        assertEquals(listOf("25 000 долларов", "40%"), p.blocks.filter { it.look == "accent" }.map { it.text })
        assertEquals(listOf("🚗", "😮"), p.blocks.filter { it.kind == "emoji" }.map { it.text })
        assertTrue(p.blocks.all { it.endMs <= 12_800 && it.durMs >= StudioEdit.MIN_MS })
        assertEquals(p, StudioEdit.fromJson(StudioEdit.toJson(p).toString()))
        assertEquals(p, Retell.dress(p, plan, art, true, 12_800, lively = true))
        System.getenv("LUMEN_RETELL_PAGE")?.let { java.io.File(java.io.File(it).parentFile, "blocks.json").writeText(StudioEdit.toJson(p).toString()) }
    }

    @Test
    fun numbersWorthShowing() {
        assertEquals("1 500 рублей", RetellMotion.number("В 2025 году это стоило 1 500 рублей")!!.first)
        assertEquals("3,5 млн", RetellMotion.number("Почти 3,5 млн человек")!!.first)
        assertEquals("120", RetellMotion.number("Осталось 120 машин")!!.first)
        assertNull(RetellMotion.number("Это случилось в 2026 году, 5 мая"))
        assertNull(RetellMotion.number("Без чисел"))
    }

    @Test
    fun voiceHasNoLongPauses() {
        val rate = 24_000
        fun talk(ms: Int) = ShortArray(rate * ms / 1000) { (9000 * Math.sin(it * 0.06)).toInt().toShort() }
        fun hush(ms: Int) = ShortArray(rate * ms / 1000)
        val pcm = talk(600) + hush(900) + talk(500) + hush(120) + talk(400)
        val p = RetellMotion.tight(Remake.Piece(pcm, listOf(SWord("a", 0, 600), SWord("b", 1500, 2000), SWord("c", 2120, 2520))), rate)
        val ms = p.pcm.size * 1000L / rate
        assertTrue("$ms", ms in 1760L..1860L)
        assertTrue(p.words.toString(), p.words[1].startMs in 740L..820L && p.words[1].endMs - p.words[1].startMs in 480L..520L && p.words[2].endMs <= ms + 20)
        val same = Remake.Piece(talk(600), emptyList())
        assertTrue(RetellMotion.tight(same, rate) === same)
        // shorter than asked: usual speed, no waiting; longer: all lines equally faster
        val s = RetellMotion.pack(listOf(3000, 4000, 2000), 30_000, 1.1)
        assertEquals(listOf(0L, 3040L, 7080L), s.map { it.startMs })
        assertTrue(s.all { it.tempo == 1.0 })
        val f = RetellMotion.pack(listOf(6000, 6000), 11_500, 1.1)
        assertTrue(f.all { it.tempo > 1.05 && it.tempo <= 1.1 } && f.last().let { it.startMs + it.lenMs } <= 11_500)
        assertTrue(RetellMotion.pack(listOf(9000, 9000), 10_000, 1.0).all { it.tempo == 1.0 })
    }

    @Test
    fun musicIsComposed() {
        assertNull(RetellMusic.pick(RetellMusic.NONE, "news", ""))
        assertNull(RetellMusic.pick(RetellMusic.OWN, "news", ""))
        assertEquals("sad", RetellMusic.pick(RetellMusic.AUTO, "Sad", "excited")!!.id)
        assertEquals("energy", RetellMusic.pick(RetellMusic.AUTO, "?", "excited")!!.id)
        assertTrue(VoiceTone.ALL.all { RetellMusic.pick(RetellMusic.AUTO, "", it.id) != null })
        val all = RetellMusic.ALL
        assertEquals(100, all.size)
        assertTrue(RetellTunes.GROUPS.size == 10 && RetellTunes.GROUPS.all { g -> RetellTunes.inGroup(g.id).let { it.size == 10 && it.first().id == g.id } })
        for (key in listOf<(RetellMusic.Mood) -> Any>({ it.id }, { it.ru }, { it.en }, { it.copy(id = "", group = "", emoji = "", ru = "", en = "") })) assertEquals(100, all.map(key).toSet().size)
        for (m in all) {
            assertTrue(m.id, m.chords.size == 4 && m.chords.all { c -> c.size in 3..4 && c.all { it in 46..73 } })
            assertTrue(m.id, m.arp.length == 8 && m.bass.length == 8 && m.inst in RetellMusic.INSTS && m.order in RetellMusic.ORDERS)
            assertTrue(m.id, m.drums in listOf("none", "light", "full") || m.drums in RetellMusic.KITS)
            assertTrue(m.id, m.lead.isEmpty() == m.melody.isEmpty() && (m.lead.isEmpty() || m.lead in RetellMusic.INSTS && m.melody.length == 16 && m.melody.all { it in ".01234" }))
        }
        assertTrue(RetellMusic.KITS.values.all { k -> k.toList().all { it.isEmpty() || it.length == 16 } })
        assertTrue(RetellTunes.search("пианино").size > 8 && RetellTunes.search("rain").isNotEmpty())
        // the title picks one of the ten of the mood
        assertEquals("tech", RetellMusic.pick(RetellMusic.AUTO, "tech", "")!!.id)
        assertTrue((1..60).map { RetellMusic.pick(RetellMusic.AUTO, "sad", "", "Новость $it")!! }.let { l -> l.all { it.group == "sad" } && l.toSet().size >= 7 })
        assertEquals("fun_3", RetellMusic.pick("fun_3", "sad", "", "T")!!.id)
        val rate = 22_050
        val said = all.parallelStream().map { m ->
            val l = RetellMusic.loop(m, rate)
            assertEquals(60.0 / m.bpm * 32, l.size.toDouble() / rate, 0.01)
            // heard all the time, and the end of the loop runs into its beginning without a click
            val rms = l.toList().chunked(rate / 2).map { c -> Math.sqrt(c.sumOf { it.toDouble() * it } / c.size) }
            assertTrue("${m.id} ${rms.min()} ${rms.max()}", rms.min() > 600 && rms.max() < 16_000)
            val jump = l.toList().zipWithNext().maxOf { (a, b) -> Math.abs(a - b) }
            assertTrue("${m.id} seam", Math.abs(l.first() - l.last()) <= jump)
            if (m.id == m.group) assertEquals(rate * 3, RetellMusic.render(m, 3000, rate).size)
            System.getenv("LUMEN_TUNES")?.let { d -> RemakeRetell.wav(java.io.File(d, m.id + ".wav"), l, rate) }
            "music ${m.id}: rms ${rms.average().toInt()} of ${rms.min().toInt()}..${rms.max().toInt()}"
        }.toList()
        System.getenv("LUMEN_RETELL_PAGE")?.let { println(said.joinToString("\n")) }
    }

    @Test
    fun answerHasEmojiAndMusic() {
        val p = Retell.parse("""{"title":"T","lang":"ru","summary":"","bad":[],"music":"drama","lines":[{"text":"Один","tr":"","pic":1,"emoji":"🔥"},{"text":"Два","tr":"","pic":1,"emoji":"огонь"}]}""", 30_000, "", 1)!!
        assertEquals("drama", p.sound)
        assertEquals(listOf("🔥", ""), p.lines.map { it.emoji })
        assertTrue("emoji" in Retell.schema(true, true).toString() && "drama" in Retell.schema(true, true).toString())
        assertEquals(Retell.SCHEMA.toString(), Retell.schema(false, false).toString())
        val o = ROptions(mode = Remake.BY_NEWS, lively = false, music = "calm", musicVol = 40)
        assertEquals(o, Remake.itemFrom(Remake.itemJson(RItem("r1", page, 1, "", o)))!!.opt)
        // a video made before all this is not changed by a new build
        val old = Remake.itemJson(RItem("r1", page, 1, "", o)).apply { remove("lively"); remove("music") }
        assertTrue(Remake.itemFrom(old)!!.opt.let { !it.lively && it.music.isEmpty() })
    }

    @Test
    fun linksOfSharesAndPosts() {
        assertTrue(Retell.leads("https://share.google/qmC5viNZJmQQX2vYn") && Retell.leads("https://www.google.com/share.google?q=x") && Retell.leads("https://t.co/abc"))
        assertFalse(Retell.leads("https://t-j.ru/a/"))
        assertEquals("https://t-j.ru/dizain/", Retell.clean("https://t-j.ru/dizain/?shem=dsdf,sharefoc,,sh/x/discover/m1/4"))
        assertEquals("https://a.b/c?id=5&p=2#x", Retell.clean("https://a.b/c?id=5&utm_source=g&p=2#x"))
        assertEquals("https://a.b/c", Retell.clean("https://a.b/c"))
        assertEquals("2137115742944338230", Retell.postId("https://x.com/rozetked/status/2137115742944338230?shem=dsdf"))
        assertNull(Retell.postId("https://x.com/rozetked"))
        assertTrue(Regex("https://cdn\\.syndication\\.twimg\\.com/tweet-result\\?id=2137115742944338230&lang=ru&token=[1-9a-z]{4,}").matches(Retell.postUrl("2137115742944338230")))
    }

    @Test
    fun postBecomesAnArticle() {
        val p = Retell.post("""{"text":"Представлен новый телефон &amp; часы.\nЦена — 500 долларов https://t.co/AbC","user":{"name":"Rozetked"},
            "mediaDetails":[{"media_url_https":"https://pbs.twimg.com/media/a.jpg","type":"photo"}],"quoted_tweet":{"text":"Первое фото","user":{"name":"Кто-то"}}}""", "https://x.com/a/status/1")!!
        assertEquals("Представлен новый телефон & часы.\nЦена — 500 долларов\nЦитата, Кто-то: Первое фото", p.text)
        assertEquals("Представлен новый телефон & часы.", p.title)
        assertEquals("Rozetked · X", p.source)
        assertEquals(listOf("https://pbs.twimg.com/media/a.jpg"), p.pics.map { it.file })
        assertNull(Retell.post("{}", "u"))
        assertNull(Retell.post("<html>", "u"))
    }

    @Test
    fun shortTextIsAskedAgain() {
        // the retelling of 28.12.2026: 265 letters for 30 s, 17 s of voice
        assertTrue(Retell.poor(265, 30_000, "", 1599))
        assertFalse(Retell.poor(400, 30_000, "", 1599))
        assertFalse(Retell.poor(200, 30_000, "", 280))
        assertTrue("265" !in Retell.lengthRule(30_000, "") && Retell.more("abc", 30_000, "").endsWith("abc"))
    }

    @Test
    fun geminiReadsTheLinkItself() {
        val u = "https://t-j.ru/dizain/"
        val s = Retell.prompt(REMAKE_PROMPTS.getValue("remake_retell"), RtArticle("", Retell.byLink(u), "t-j.ru", u), 30_000, "", "", "", "Русский") + Retell.linkRule(true)
        assertTrue(s, u in s && "интересно" in s && "read: false" in s)
        assertFalse("Перескажи статью интересно" in Retell.linkRule(false))
        val j = Retell.schema(true, true, link = true)
        assertTrue("read" in j.getJSONArray("required").toString() && j.getJSONArray("propertyOrdering").getString(0) == "read")
        assertTrue(Retell.unread("""{"read":false,"lines":[]}"""))
        assertFalse(Retell.unread("""{"read":true}""") || Retell.unread("""{"lines":[]}""") || Retell.unread("x"))
        fun reply(status: String) = LlmParse.gemini("""{"candidates":[{"content":{"parts":[{"text":"{}"}]}$status}]}""", "m").opened
        assertNull(reply(""))
        assertEquals(true, reply(""","urlContextMetadata":{"urlMetadata":[{"retrievedUrl":"$u","urlRetrievalStatus":"URL_RETRIEVAL_STATUS_ERROR"},{"urlRetrievalStatus":"URL_RETRIEVAL_STATUS_SUCCESS"}]}"""))
        assertEquals(false, reply(""","urlContextMetadata":{"urlMetadata":[{"urlRetrievalStatus":"URL_RETRIEVAL_STATUS_ERROR"}]}"""))
    }

    @Test
    fun hundredHeadlinePlates() {
        val all = HeadStyles.ALL
        assertEquals(100, all.size)
        assertEquals(100, all.map { it.id }.toSet().size)
        assertEquals(100, all.map { it.name }.toSet().size)
        assertEquals(100, all.map { it.nameEn }.toSet().size)
        assertEquals(100, all.map { it.copy(id = "", name = "", nameEn = "", area = "") }.toSet().size)
        assertTrue(HeadStyles.AREAS.all { HeadStyles.inArea(it.id).size == 10 })
        // the same rules of reading as for the subtitles; the groups are their own
        val bad = all.associate { it.id to TextStyles.problems(it).filterNot { p -> p.startsWith("area") } }.filterValues { it.isNotEmpty() }
        assertTrue(bad.toString(), bad.isEmpty())
        assertTrue(all.all { TextStyles.ofLook(it.look) == it } && TextStyles.ALL.none { it in all })
        assertTrue(HeadStyles.search("неон").isNotEmpty() && HeadStyles.search("gold").size >= 3)
    }

    @Test
    fun plateIsOptionalAndPicked() {
        assertEquals("h_tech", HeadStyles.pick("Tech", "sad", "T").area)
        assertEquals("h_drama", HeadStyles.pick("?", "mystery", "T").area)
        assertEquals(HeadStyles.pick("news", "", "Один"), HeadStyles.pick("news", "", " Один"))
        assertTrue((1..60).map { HeadStyles.pick("news", "", "Новость $it").id }.toSet().size >= 7)
        assertTrue(HeadStyles.KINDS.all { "$it — " in HeadStyles.RULE })
        val plan = RPlan("Заголовок", "ru", "", false, "", emptyList(), said, plate = "biz")
        val base = EProject("e", "", 720, 1280, 13_000)
        fun top(head: Boolean, style: String, src: Boolean) = Retell.dress(base, plan, art, head, 12_800, true, true, style, src).blocks.filter { Retell.isHead(it) }
        assertEquals(emptyList<EBlock>(), top(false, HeadStyles.AUTO, false))
        assertEquals(listOf("news.example"), top(false, HeadStyles.AUTO, true).map { it.text })
        assertEquals("plate", top(true, HeadStyles.PLAIN, false).single().look)
        assertEquals("ts:h_luxe_1", top(true, "h_luxe_1", false).single().look)
        assertTrue(top(true, HeadStyles.AUTO, true).first().look.startsWith("ts:h_biz_"))
        // another plate on a made video: only the headline changes
        val p = Retell.dress(base, plan, art, true, 12_800, true, true, "h_luxe_1", true)
        val q = Retell.rehead(p, Retell.heads(plan, art, true, "h_fun_1", false, 12_800, "", true))
        assertEquals(p.blocks.filterNot { Retell.isHead(it) }, q.blocks.filterNot { Retell.isHead(it) })
        assertEquals(listOf("ts:h_fun_1"), q.blocks.filter { Retell.isHead(it) }.map { it.look })
        assertEquals(q.blocks.size, q.blocks.map { it.id }.toSet().size)
        val none = Retell.rehead(q, emptyList())
        assertEquals(2, Retell.rehead(none, Retell.heads(plan, art, true, HeadStyles.AUTO, true, 12_800, "", true)).blocks.count { Retell.isHead(it) })
        assertEquals("biz", Remake.itemFrom(Remake.itemJson(RItem("r1", page, 1, "", ROptions(headStyle = "h_fun_2", headSrc = false), plan = plan)))!!.let { assertEquals("h_fun_2", it.opt.headStyle); assertFalse(it.opt.headSrc); it.plan!!.plate })
        assertTrue("luxe" in Retell.schema(false, false, plate = true).toString())
        assertEquals("tech", Retell.parse("""{"title":"T","plate":"tech","lines":[{"text":"Один","pic":0}]}""", 30_000, "", 0)!!.plate)
    }
}
