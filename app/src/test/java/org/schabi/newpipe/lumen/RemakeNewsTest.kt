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

class RemakeNewsTest {
    private fun n(title: String, url: String = "https://a.b/" + title.hashCode(), from: String = News.BING, at: Long = 0) = News.make(title, url, "S", at, "", "", from, "ru")!!

    @Test
    fun googleFeedIsRead() {
        val x = News.feed("""<?xml version="1.0"?><rss version="2.0"><channel><title>q - Google News</title><item><title>Стартап Безоса выпустил пикап - ТКС</title>
            <link>https://news.google.com/rss/articles/CBMiAbc_-1?oc=5</link><guid isPermaLink="false">CBMi</guid><pubDate>Wed, 23 Dec 2026 07:00:00 GMT</pubDate>
            <description>&lt;a href="https://news.google.com/x"&gt;Стартап&lt;/a&gt;</description><source url="https://www.tks.ru">ТКС</source></item></channel></rss>""", News.GOOGLE, "ru").single()
        assertEquals("Стартап Безоса выпустил пикап", x.title)
        assertEquals("ТКС", x.source)
        assertEquals("", x.summary)
        assertEquals(java.time.Instant.parse("2026-12-23T07:00:00Z").toEpochMilli(), x.at)
        assertEquals("CBMiAbc_-1", News.googleId(x.url))
    }

    @Test
    fun bingGivesTheRealAddress() {
        val x = News.feed("""<rss xmlns:News="https://www.bing.com/news/search?q=x&amp;format=rss"><channel><item><title>Slate Truck ships</title>
            <link>http://www.bing.com/news/apiclick.aspx?ref=FexRss&amp;aid=&amp;tid=1&amp;url=https%3a%2f%2fcars.example%2fslate%3fa%3d1&amp;c=2&amp;mkt=en-us</link>
            <description>A cheap truck</description><pubDate>Wed, 23 Dec 2026 10:00:00 GMT</pubDate><News:Source>Cars</News:Source><News:Image>http://www.bing.com/th?id=1</News:Image></item></channel></rss>""", News.BING, "en").single()
        assertEquals("https://cars.example/slate?a=1", x.url)
        assertEquals("Cars", x.source)
        assertEquals("A cheap truck", x.summary)
        assertTrue(x.image.startsWith("http://www.bing.com/th"))
    }

    @Test
    fun redditLeadsToTheArticleOrToThePost() {
        fun entry(link: String) = """<entry><category term="cars" label="r/cars"/><content type="html">&lt;div class="md"&gt;&lt;p&gt;My words&lt;/p&gt;&lt;/div&gt; submitted by &lt;a href="https://www.reddit.com/user/x"&gt;x&lt;/a&gt;
            &lt;a href="$link"&gt;[link]&lt;/a&gt;</content><id>t3_1</id><link href="https://www.reddit.com/r/cars/comments/1/a/"/><updated>2026-12-23T10:00:00+00:00</updated><title>A strange pickup $link</title></entry>"""
        val l = News.feed("<feed xmlns=\"http://www.w3.org/2005/Atom\"><title>r</title>" + entry("https://cars.example/a") + entry("https://i.redd.it/a.jpg") + "</feed>", News.REDDIT, "en")
        assertEquals(listOf("https://cars.example/a", "https://www.reddit.com/r/cars/comments/1/a/"), l.map { it.url })
        assertEquals("r/cars", l[0].source)
        assertEquals("My words", l[0].summary)
        assertTrue(l[0].at > 0)
    }

    @Test
    fun trendsHackerNewsAndGdeltAreRead() {
        val tr = News.feed("""<rss xmlns:ht="https://trends.google.com/trending/rss"><channel><item><title>slate truck</title><pubDate>Wed, 23 Dec 2026 01:00:00 -0800</pubDate>
            <ht:news_item><ht:news_item_title>Slate truck is here</ht:news_item_title><ht:news_item_url>https://a.example/1</ht:news_item_url><ht:news_item_source>A</ht:news_item_source></ht:news_item>
            <ht:news_item><ht:news_item_title>Why everyone looks for it</ht:news_item_title><ht:news_item_url>https://a.example/2</ht:news_item_url></ht:news_item></item></channel></rss>""", News.TRENDS, "en")
        assertEquals(listOf("https://a.example/1", "https://a.example/2"), tr.map { it.url })
        assertEquals("https://news.ycombinator.com/item?id=5", News.hn("""{"hits":[{"title":"Show the truck","objectID":"5","created_at_i":10}]}""").single().url)
        val g = News.gdelt("""{"articles":[{"url":"https://b.example/","title":"Пикап за 25 000 долларов , который удивил","seendate":"20261223T101500Z","domain":"b.example"}]}""", "ru").single()
        assertEquals("Пикап за 25 000 долларов, который удивил", g.title)
        assertEquals(java.time.Instant.parse("2026-12-23T10:15:00Z").toEpochMilli(), g.at)
    }

    @Test
    fun encodingOfTheFeedIsKept() {
        val s = "<?xml version=\"1.0\" encoding=\"windows-1251\"?><rss><channel><item><title>Новый пикап</title><link>https://a.b/1</link></item></channel></rss>"
        assertEquals("Новый пикап", News.feed(News.text(s.toByteArray(charset("windows-1251")), null), News.OWN, "").single().title)
        assertEquals("ё", News.text("ё".toByteArray(), null))
    }

    @Test
    fun addressesHaveTheLanguageAndTheTerm() {
        assertEquals("https://news.google.com/rss/search?q=%D0%B0+when%3A2d&hl=ru&gl=RU&ceid=RU:ru", News.googleUrl(NQuery("ru", "а"), 48))
        assertTrue("sourcelang%3Arussian" in News.gdeltUrl(NQuery("ru", "а"), 24))
        assertTrue("cc=US" in News.bingUrl(NQuery("en", "a"), 24))
        assertEquals(listOf("cars", "electricvehicles", "ev"), News.subreddits("r/cars, https://www.reddit.com/r/electricvehicles/\nev"))
        assertEquals(listOf("https://tks.ru/rss", "http://a.b"), News.feeds("tks.ru/rss\n\nhttp://a.b\nпросто слова"))
        assertEquals("https://a.b/feed.xml", News.feedOf("<head><link rel=alternate type=\"application/rss+xml\" href=\"/feed.xml\"></head>", "https://a.b/x"))
    }

    @Test
    fun googleLinkIsOpenedByItsSignature() {
        val body = News.googleAsk("CBMi1", "<c-wiz data-n-a-ts=\"1766\" data-n-a-sg=\"Ab_c\">")!!
        val req = org.json.JSONArray(java.net.URLDecoder.decode(body.removePrefix("f.req="), "UTF-8")).getJSONArray(0).getJSONArray(0)
        assertEquals("Fbv4je", req.getString(0))
        val inner = org.json.JSONArray(req.getString(1))
        assertEquals(listOf("garturlreq", "CBMi1", "1766", "Ab_c"), listOf(inner.getString(0), inner.getString(2), inner.get(3).toString(), inner.getString(4)))
        assertNull(News.googleAsk("CBMi1", "<html>"))
        val answer = ")]}'\n\n" + org.json.JSONArray().put(org.json.JSONArray().put("wrb.fr").put("Fbv4je").put("[\"garturlres\",\"https://a.b/c?x\\u003d1\\u0026y=2\",1]")).toString()
        assertEquals("https://a.b/c?x=1&y=2", News.googleAnswer(answer))
    }

    @Test
    fun articleTextIsTakenWithoutTheRest() {
        val p = "Компания показала пикап с пластиковым кузовом и почти без электроники, цена — от 25 000 долларов. ".repeat(3)
        val (title, text, image) = News.article("""<html><head><meta property="og:title" content="Пикап"><meta property="og:image" content="https://a.b/i.jpg"></head><body><nav><p>${"Меню ".repeat(300)}</p></nav>
            <div class="news"><h1>Пикап</h1><p>$p</p><p>Второй абзац.</p><script>var a = 1</script></div><div class="comments"><p>${"Комментарий ".repeat(200)}</p></div></body></html>""", "https://a.b/1")
        assertEquals("Пикап", title)
        assertEquals("https://a.b/i.jpg", image)
        assertTrue(text.startsWith("Компания показала") && text.endsWith("Второй абзац."))
        assertFalse("Меню" in text || "Комментарий" in text)
        // an old site without paragraphs
        assertTrue(News.article("<body><div><b>Т</b><br>$p<br>$p</div></body>", "https://a.b/1").second.contains("25 000"))
        assertTrue(News.article("<script type=\"application/ld+json\">{\"articleBody\":\"Line \\\"q\\\" ${"word ".repeat(80)}\"}</script>", "https://a.b/1").second.startsWith("Line \"q\""))
    }

    @Test
    fun oneEventIsOneNews() {
        val g = n("Стартап Безоса выпустил электропикап с пластиковым кузовом", "https://news.google.com/rss/articles/CBM1", News.GOOGLE)
        val b = n("Электропикап с пластиковым кузовом выпустил стартап Джеффа Безоса", "https://tks.ru/1")
        val o = n("Ferrari показала первый электромобиль")
        val l = News.merge(listOf(g, b, o))
        assertEquals(2, l.size)
        // the direct page leads, the closed link stays as a spare
        assertEquals(listOf("https://tks.ru/1", g.url), l[0].urls)
        assertEquals(2, l[0].met)
        assertEquals(listOf(News.GOOGLE, News.BING), l[0].from)
    }

    @Test
    fun oldSeenAndStoppedNewsAreLeftOut() {
        val l = listOf(n("Свежая новость о пикапе", at = 100), n("Старая новость о седане", at = 10), n("Гороскоп водителя сегодня", at = 100), n("Дрифт рекорд установлен Японией", at = 100))
        assertEquals(listOf(l[0]), News.fresh(l, 50, listOf("гороскоп"), emptySet(), listOf(News.stems("Установлен рекорд: дрифт в Японии"))))
        assertTrue(News.fresh(l, 50, emptyList(), l.map { it.id }.toSet(), emptyList()).isEmpty())
    }

    @Test
    fun answersOfGeminiAreRead() {
        val t = NTopic("n1", "Авто", langs = listOf("ru", "tt"), count = 1)
        val q = News.queries("""{"queries":[{"lang":"ru","q":"электромобиль"},{"lang":"de","q":"Auto"},{"lang":"ru","q":"Электромобиль"}]}""", t)
        assertEquals(listOf(NQuery("ru", "электромобиль"), NQuery("tt", "Авто")), q)
        assertEquals(listOf("ru", "en"), News.queries("", t.copy(langs = emptyList())).map { it.lang })
        val l = listOf(n("Первая новость"), n("Вторая новость"))
        val p = News.picked("""{"news":[{"n":2,"title":"B","why":"w"},{"n":9,"title":"x","why":""},{"n":1,"title":"A","why":""}]}""", l, 1)
        assertEquals(listOf("B" to "w"), p.map { it.tr to it.why })
        assertNull(News.brief("""{"title":"x","facts":[]}"""))
        assertEquals(listOf("Slate Truck"), News.brief("""{"title":"x","facts":["f"],"subject":"s","queries":["Slate Truck","slate truck"]}""")!!.queries)
    }

    @Test
    fun promptsHaveNoEmptyFields() {
        val t = NTopic("n1", "Авто", "пикапы")
        val x = n("Пикап").copy(facts = listOf("Цена 25 000"))
        for (s in listOf(News.queryPrompt(REMAKE_PROMPTS.getValue("remake_news_query"), t), News.pickPrompt(REMAKE_PROMPTS.getValue("remake_news_pick"), t, listOf(x), "русский"),
            News.briefPrompt(REMAKE_PROMPTS.getValue("remake_news_facts"), "T", "", "текст", "русский"), RemakeFind.pickPrompt(REMAKE_PROMPTS.getValue("remake_news_clip"), "Slate", emptyList(), 5),
            News.sayPrompt(REMAKE_PROMPTS.getValue("remake_news_say"), x, "с юмором"))) assertFalse(s, Regex("\\{[a-z]+\\}").containsMatchIn(s))
        assertTrue(News.sayPrompt(REMAKE_PROMPTS.getValue("remake_news_say"), x, "с юмором").let { "— Цена 25 000" in it && it.endsWith("с юмором") })
    }

    @Test
    fun themesAndNewsAreKept() {
        val t = NTopic("n1", "Авто", "пикапы", 7, listOf(News.HN), "a.b", "cars", listOf("ru"), 24, "стоп", false, "h", 60, false, false, "p", ROptions(mode = Remake.BY_TOPIC, lang = "tt"), listOf(NQuery("ru", "q")), "k", "2026-12-24")
        assertEquals(listOf(t), News.topicsFrom(News.topicsJson(listOf(t))))
        val f = RFound("AAAAAAAAAAA", "u", "T", "c", 30_000, 1, "", true)
        val l = NList(listOf(n("Пикап").copy(state = "ready", clips = listOf(f), clip = f.id, facts = listOf("a"), tr = "x", why = "y", batch = "b1")), setOf("a"), 5, 6, listOf("Reddit" to "HTTP 403"))
        assertEquals(l.copy(items = l.items.map { it.copy(clips = emptyList()) }), News.listFrom(News.listJson(l)).let { r -> assertEquals(f.id, r.items[0].clips.single().id); r.copy(items = r.items.map { it.copy(clips = emptyList()) }) })
        assertEquals(NList(), News.listFrom("broken"))
    }

    @Test
    fun theNewListKeepsWhatIsInWork() {
        val made = n("Сделанная новость").copy(state = "made")
        val seen = n("Просмотренная новость")
        val old = NList(listOf(made, seen), emptySet(), 1, 2)
        val x = n("Новая новость")
        assertEquals(listOf(x, made), News.list(old, listOf(x), 9, emptyList()).items)
        assertEquals(3, News.list(old.copy(viewedAt = 0), listOf(x), 9, emptyList()).items.size)
    }

    @Test
    fun footageGoesByShapeThenByTexts() {
        fun f(id: String, shape: Int, text: Int) = RFound(id, "", "", "", 1, 0, "", false, text = text, shape = shape)
        val l = listOf(f("wide", Shape.WIDE, 0), f("text", Shape.TALL, 2), f("dark", Shape.UNKNOWN, 0), f("good", Shape.TALL, 0))
        assertEquals(listOf("good", "text", "dark", "wide"), News.order(l, "v", true).map { it.id })
        assertEquals(l.map { it.id }, News.order(l, "", false).map { it.id })
    }
}
