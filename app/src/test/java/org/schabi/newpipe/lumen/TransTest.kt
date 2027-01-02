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
import org.junit.Test
import java.io.File

class TransTest {
    private val pack = TPack("Списки <b>& \"темы\"", "Спросите автора </script>", listOf(
        TSource("Канал </script><!-- x", "https://www.youtube.com/@name", "IT", "en", true, "заметка"),
        TSource("Без ссылки", "", "Дом", "es")))

    @Test
    fun ownFileIsReadBackWithoutLosses() {
        assertEquals(pack, TransFile.parse(TransFile.html(pack)))
        assertEquals(pack, TransFile.parse("```json\n" + TransFile.json(pack) + "\n```"))
    }

    @Test
    fun sampleOfThePromptIsAValidFile() {
        val p = TransFile.prompt("подкасты о психологии")
        assertTrue("подкасты о психологии" in p && TransFile.PROTOCOL in p)
        val sample = TransFile.parse(p.substring(p.indexOf("<!DOCTYPE")))!!
        assertEquals(2, sample.items.size)
        assertEquals("https://www.youtube.com/@name", sample.items[0].url)
        assertTrue(sample.items[0].guests)
    }

    @Test
    fun pageWithAListInAScript() {
        val s = """<html><head><title>Подкасты</title></head><body><p class="note">Нужно разрешение.</p><script>
            const D=[{"n": "It's [A]", "t": "psy", "l": "en", "c": 1}, {"n": "Uno", "t": "car", "l": "es", "c": 0}, {"n": "Uno", "t": "car", "l": "es"}];
            const T={all:'Все темы',psy:'Психология и жизнь',car:'Авто'},L={en:'Английский'};
            li.innerHTML='<a href="https://www.youtube.com/results?search_query=">YouTube</a>';</script></body></html>"""
        val p = TransFile.parse(s)!!
        assertEquals("Подкасты", p.title)
        assertEquals("Нужно разрешение.", p.note)
        assertEquals(listOf(TSource("It's [A]", "", "Психология и жизнь", "en", true), TSource("Uno", "", "Авто", "es")), p.items)
    }

    @Test
    fun linksAndPlainLines() {
        val h = TransFile.parse("<ul><li><a href=\"https://youtu.be/dQw4w9WgXcQ?si=1\">Song</a><li><a href=\"https://example.com\">no</a></ul>")!!
        assertEquals(listOf(TSource("Song", "https://www.youtube.com/watch?v=dQw4w9WgXcQ")), h.items)
        val l = TransFile.parse("1. Modern Wisdom\n- Lex — https://www.youtube.com/@lexfridman/videos\n\n")!!
        assertEquals(listOf("Modern Wisdom", "Lex"), l.items.map { it.name })
        assertEquals("https://www.youtube.com/@lexfridman", l.items[1].url)
        assertNull(TransFile.parse("   "))
        assertNull(TransFile.parse("<html><body>nothing</body></html>"))
    }

    private fun topics(s: String, durS: Long = 3600) = Timecodes.parse(s, durS * 1000).map { it.fromMs / 1000 to it.title }

    @Test
    fun timecodesAsAuthorsWriteThem() {
        assertEquals(listOf(0L to "Intro", 83L to "Main part", 3600L + 125 to "End"), topics("Hi\n0:00 Intro\n1:23 - Main part\n(1:02:05) End\nBye 20% off", 9000))
        assertEquals(listOf(0L to "One", 150L to "Two"), topics("• [00:00 – 02:30] One\n• [02:30 – 04:00] Two"))
        assertEquals(listOf(5L to "Начало", 60L to "Дальше"), topics("1. Начало 0:05\n2. Дальше 1:00").map { it.first to it.second.substringAfter(". ") })
        assertEquals(listOf(0L to "A a", 80L to "B b", 330L to "C c"), topics("0:00 A a 1:20 B b 5:30 C c"))
        assertEquals(listOf(0L to "First", 70L to "Second"), topics("0:00\nFirst\n\n1:10\nSecond"))
        // the description as YouTube gives it: links inside, <br> for lines
        assertEquals(listOf(0L to "Q&A", 90L to "Rest"), topics("<a href=\"https://www.youtube.com/watch?v=x&amp;t=0s\">0:00</a> Q&amp;A<br><a href=\"#\">1:30</a> Rest"))
    }

    @Test
    fun topicsGoForwardAndEndWithTheNext() {
        val l = Timecodes.parse("0:00 A1\n2:00 B1\n1:00 wrong\n4:00 C1\n99:00 past the end", 300_000)
        assertEquals(listOf("A1", "B1", "C1"), l.map { it.title })
        assertEquals(listOf(120_000L, 240_000L, 300_000L), l.map { it.toMs })
        // a clock time or one mark is not a list of topics
        assertTrue(topics("Live every day at 18:30 in Berlin").isEmpty())
        assertTrue(topics("0:00 Only").isEmpty())
    }

    @Test
    fun searchQueryIsSafe() {
        assertEquals("sleep* or* \"".dropLast(2), Timecodes.ftsQuery("Sleep OR \"* -"))
        assertEquals("", Timecodes.ftsQuery("  *\" "))
        assertEquals("сон* и* мозг*", Timecodes.ftsQuery("Сон и мозг"))
    }

    @Test
    fun channelNames() {
        assertTrue(NameMatch.score("Dwarkesh Podcast", "Dwarkesh") >= NameMatch.SURE)
        assertTrue(NameMatch.score("Lo que tú digas", "Lo Que Tu Digas") >= NameMatch.SURE)
        assertTrue(NameMatch.score("VINwiki", "Vin Wiki") >= NameMatch.SURE)
        assertTrue(NameMatch.score("Being Well Podcast", "Well Done Recipes") < NameMatch.SURE)
        assertEquals(0.0, NameMatch.score("", "x"), 0.0)
    }

    @Test
    fun theChannelWithTheVideosWins() {
        fun c(name: String, subs: Long, votes: Int) = NameMatch.Cand(name + subs, name, subs, votes, votes * 1000L)
        // a copy with the exact name against the host's own channel: taken, but to be checked
        val host = NameMatch.pick("Modern Wisdom", listOf(c("Modern Wisdom", 435, 0), c("Chris Williamson", 4_000_000, 15)))!!
        assertEquals("Chris Williamson", host.first.name)
        assertFalse(host.second)
        assertTrue(NameMatch.pick("Lex Fridman Podcast", listOf(c("Lex Fridman", 4_000_000, 12), c("Lex Clips", 1_000_000, 3)))!!.second)
        assertNull(NameMatch.pick("Being Well", listOf(c("Cooking", 1_000_000, 1))))
    }

    @Test
    fun subtitles() {
        val y = TransSubs.fromYandex("""{"containsTokens":false,"subtitles":[{"text":"Раз  два","startMs":1000.0,"durationMs":2000.0,"speakerId":"0"},{"text":"три четыре","startMs":5000.0,"durationMs":1000.0}]}""")
        assertEquals(listOf(TSub(1000, 3000, "Раз два"), TSub(5000, 6000, "три четыре")), y)
        assertEquals(listOf(TSub(100, 1100, "Раз два")), TransSubs.cut(y, 2000, 4000, 100))
        assertEquals(y, TransSubs.from(TransSubs.json(y)))
        assertTrue(TransSubs.srt(y).startsWith("1\n00:00:01,000 --> 00:00:03,000\nРаз два\n\n2\n"))
        val s = TransSubs.split(y, 0)
        assertEquals(listOf("Раз", "два", "три четыре"), s.map { it.text })
        assertEquals(s[0].toMs, s[1].fromMs)
        assertEquals(y, TransSubs.merge(s, 0))
        assertEquals(listOf(TSub(3500, 4500, "три четыре")), TransSubs.shift(y, -1500).drop(1))
        assertEquals(4, TransSubs.words(y).size)
    }

    @Test
    fun piecesNextToEachOtherAreOne() {
        val l = TransCuts.joined(listOf(TCut(60_000, 90_000, "B"), TCut(0, 60_000, "A"), TCut(200_000, 210_000, "C")))
        assertEquals(listOf(TCut(0, 90_000, "A + B"), TCut(200_000, 210_000, "C")), l)
        assertEquals(l, TransCuts.from(TransCuts.json(l)))
    }

    @Test
    fun looks() {
        for (l in TransLooks.builtIn()) assertNotNull(l.style, TextStyles.of(l.style))
        assertEquals(TransLooks.builtIn(), TransLooks.from(TransLooks.json(TransLooks.builtIn())))
        assertTrue(TransLooks.from("x").isEmpty())
    }

    /** MPEG-2 Layer III, 128 kbit/s, 24 kHz, as Yandex sends it: 24 ms and 384 bytes a frame; the number of the frame inside. */
    private fun mp3(frames: Int): File {
        val f = File.createTempFile("trans", ".mp3")
        f.outputStream().use { o ->
            o.write("ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 0, 5) + ByteArray(5))
            repeat(frames) { n -> o.write(ByteArray(384).also { b -> b[0] = -1; b[1] = 0xF3.toByte(); b[2] = 0xC4.toByte(); b[3] = 0xC4.toByte(); b[4] = (n shr 8).toByte(); b[5] = n.toByte() }) }
        }
        return f
    }

    @Test
    fun voiceIsCutByFrames() {
        val src = mp3(1000)
        val dst = File.createTempFile("trans", ".cut")
        try {
            val lead = Mp3Cut.cut(src, dst, 12_000, 14_400)!!
            val b = dst.readBytes()
            assertEquals(0, b.size % 384)
            val first = (b[4].toInt() and 255 shl 8) or (b[5].toInt() and 255)
            // what is before the piece is told exactly
            assertEquals(12_000L, first * 24L + lead)
            assertEquals(600, first + b.size / 384)
            assertEquals(0L, Mp3Cut.cut(src, dst, 0, 1000))
            assertNull(Mp3Cut.cut(src, dst, 60_000, 70_000))
            src.writeText("not an mp3 at all, just text ".repeat(20))
            assertTrue(runCatching { Mp3Cut.cut(src, dst, 0, 1000) }.isFailure)
        } finally {
            src.delete()
            dst.delete()
        }
    }

    @Test
    fun baseGoesToTheBackupWithoutItsJournal() {
        assertFalse(Store.backupSkip("trans.db"))
        assertTrue(Store.backupSkip("trans.db-journal") && Store.backupSkip("trans.db-wal"))
    }

    @Test
    fun editKeepsEverythingAndKnowsWhatChanged() {
        val e = TEdit(7, 35, 180, false, true, TLook("", "cine_subs", 0.5f, 1.3f), listOf(RArea(0.1f, 0.2f, 0.5f, 0.6f, 1000, 5000, 0.5f)))
        assertEquals(e, TEdit.from(e.json().toString()))
        assertEquals(null, TEdit.from(""))
        assertTrue(e.sameSound(e.copy(subs = false)))
        assertFalse(e.sameSound(e.copy(under = 36)))
        // at full loudness there is nothing to bring back in the pauses
        assertTrue(e.copy(under = 100, duck = true).sameSound(e.copy(under = 100, duck = false)))
        assertEquals(0, TEdit.of(1, Dub.Opt(sound = Dub.SOUND_ONLY)).under)
        assertEquals(20, TEdit.of(1, Dub.Opt()).under)
        val wild = TEdit(under = 999, gain = -5, areas = listOf(RArea(0f, 0f, 1f, 1f, 9000, 9500))).clean(8000)
        assertEquals(TEdit.MAX_UNDER, wild.under)
        assertEquals(0, wild.gain)
        assertTrue(wild.areas.isEmpty())
    }

    @Test
    fun templateFitsAnyLength() {
        val made = TransTemplates.make(" Мой ", TEdit(base = 9, areas = listOf(RArea(0.1f, 0.1f, 0.3f, 0.3f, 0, 60_000), RArea(0.5f, 0.5f, 0.9f, 0.9f, 1000, 2000))), 60_000)
        val back = TransTemplates.from(TransTemplates.json(listOf(made)))
        assertEquals(listOf(made), back)
        val put = TransTemplates.put(back[0], TEdit(base = 3), 200_000)
        assertEquals(3L, put.base)
        assertEquals(listOf(200_000L, 2000L), put.areas.map { it.toMs })
        for (x in TransTemplates.builtIn()) {
            assertNotNull(x.name, TextStyles.of(x.edit.look.style))
            assertTrue(x.edit.under + x.edit.gain > 0)
        }
    }

    @Test
    fun blurGoesUnderTheSubtitlesAndSizeWidensThem() {
        val p = EProject("x", "", 1280, 720, 10_000)
        val subs = listOf(TSub(0, 2000, "Привет, мир"))
        val e = TEdit(subs = true, areas = listOf(TransTemplates.places()[0].second))
        val b = TransBurn.blocks(p, subs, e)
        assertTrue(StudioEdit.isArea(b.first()) && EditCaptions.isSub(b.last()))
        assertEquals(10_000L, b.first().endMs)
        assertEquals(b.size, b.map { it.id }.toSet().size)
        val small = TransBurn.blocks(p, subs, e.copy(look = e.look.copy(size = 0.6f)))
        assertTrue(small.last().w < b.last().w)
        assertEquals(1, TransBurn.blocks(p, subs, e.copy(subs = false)).size)
    }

    @Test
    fun styleAloneKeepsPlaceAndSize() {
        val was = TLook("", "pod_clean", 0.5f, 1.4f)
        assertEquals(TLook("", "viral_yellow", 0.5f, 1.4f), lookOver(was, TLook("Имя", "viral_yellow", Float.NaN)))
        assertEquals(0.9f, lookOver(was, TLook("Кино", "cine_subs", 0.9f)).y)
    }

    @Test
    fun factsOfTheSource() {
        val m = TMeta("Имя", "Канал", "https://www.youtube.com/channel/UC1", 999, 1_234_567, -1, "01.02.2026", 65_000, listOf("es"), "", listOf("a", "b"), "0:00 x", 5)
        assertEquals(m, TMeta.from(m.json()))
        assertEquals(null, TMeta.from(""))
        val l = TransFacts.source(m, "abc", { "<$it>" }, { "N" })
        // hidden likes and an empty category are left out
        assertFalse(l.any { it.symbol == "thumb_up" || it.symbol == "folder" })
        assertEquals("N (1 234 567)" to "1234567", l.first { it.symbol == "visibility" }.let { it.show to it.copy })
        assertEquals("999", l.first { it.symbol == "group" }.show)
        assertEquals("<es>", l.first { it.symbol == "language" }.show)
        assertEquals("https://www.youtube.com/watch?v=abc&t=61s", TransFacts.link("abc", 61_500))
        assertEquals(l.size, TransFacts.text(l).lines().size)
    }

    @Test
    fun textsForPublishing() {
        val long = "слово ".repeat(30)
        val tags = (1..80).joinToString(",") { "\"#тег номер $it\"" }
        val p = TPromo.from("Вот: {\"titles\":[\"Раз\",\"раз\",\"$long\"],\"descriptions\":[\"Текст\",\"Есть #Мир\"],\"tags\":[$tags],\"hashtags\":[\"мир\",\"#два слова\"],\"covers\":[],\"comment\":\"?\"}")!!
        assertEquals(2, p.titles.size)
        assertTrue(p.titles.all { it.length <= TPromo.TITLE })
        assertTrue(p.tagLine.length <= TPromo.TAGS && p.tags.size > 10 && p.tags[0] == "тег номер 1")
        assertEquals(listOf("#мир", "#дваслова"), p.hashtags)
        assertTrue(p.description(0).endsWith("#мир #дваслова"))
        assertEquals("Есть #Мир", p.description(1))
        assertEquals(p, TPromo.from(p.json()))
        assertEquals(null, TPromo.from("{}"))

        val subs = (0 until 5000).map { TSub(it * 1000L, it * 1000L + 900, "фраза {lang} $it") }
        val data = TPromo.data("Тема", null, "https://y", 5_000_000, subs)
        assertTrue(data.length < 16_000)
        // the end of the video is there too
        assertTrue(data.lines().last { it.isNotBlank() }.substringAfterLast(' ').toInt() > 4900)
        val q = TPromo.prompt(TPromo.PROMPT, "русский", data, "")
        assertTrue(q.contains("Пиши на языке: русский") && q.contains("фраза {lang} 0") && !q.contains("{data}") && !q.contains("{wish}"))
    }

    @Test
    fun conditionsOfJobs() {
        val day = 86_400_000L
        val now = 1_800_000_000_000L
        val j = TJob(query = "Джо", minViews = 1_000_000, period = "month", must = "dispenza, джо", stop = "реклама", opt = Dub.Opt(burn = true), queries = listOf("a"))
        assertEquals(j, TJob.from(j.json()))
        assertEquals("Джо", j.name)
        assertEquals("drjoe", TJob(channels = "\nhttps://www.youtube.com/drjoe/").name)
        val v = JobVideo("abc", "Joe Dispenza", "C", 2_000_000, 50, now - day, true)
        fun why(x: TJob, y: JobVideo, lang: String = "en") = JobLogic.why(x, y, lang, now)
        assertEquals("", why(j, v))
        // what a card does not tell is not held against the video
        assertEquals("", why(j, v.copy(views = -1, sec = -1, upMs = -1), ""))
        assertEquals("views", why(j, v.copy(views = 999_999)))
        assertEquals("date", why(j, v.copy(upMs = now - 40 * day)))
        assertEquals("words", why(j, v.copy(title = "Other")))
        assertEquals("words", why(j, v.copy(channel = "РЕКЛАМА")))
        // already in the language of the translation
        assertEquals("lang", why(j, v, "ru"))
        assertEquals("lang", why(j.copy(lang = "es"), v))
        assertEquals("kind", why(j.copy(kind = JobLogic.VIDEO), v))
        assertEquals("kind", why(j, v.copy(short = false, sec = 181)))
        assertEquals("length", why(j.copy(maxSec = 30), v))
        // the last day is taken whole
        val c = TJob(period = "custom", from = "2026-01-01", to = "2026-01-31")
        assertEquals("", why(c, v.copy(upMs = Fmt.parseIsoDay("2026-01-31") + day / 2)))
        assertEquals("date", why(c, v.copy(upMs = Fmt.parseIsoDay("2026-02-01") + 1)))
        assertEquals("2026-01-31", JobLogic.filters(c, now, 10).to)
        assertEquals("any", JobLogic.filters(TJob(), now, 10).period)
        assertEquals(0L, JobLogic.nextAt(j, now))
        assertEquals(now + 7 * day, JobLogic.nextAt(j.copy(repeat = "week"), now))
        assertEquals(0L, JobLogic.nextAt(j.copy(repeat = "day"), 0))
        assertEquals(listOf("b", "a"), JobLogic.sorted(j, listOf(JobVideo("a", "", views = 1), JobVideo("b", "", views = 2))).map { it.vid })
    }

    @Test
    fun growingVideos() {
        val day = 86_400_000L
        val now = 1_800_000_000_000L
        // on the average since it came out; a very fresh one counts as half a day old
        assertEquals(100_000L, JobLogic.speed(1_000_000, now - 10 * day, now))
        assertEquals(20_000L, JobLogic.speed(10_000, now - 1000, now))
        // a second look tells the real gain: the video has almost stopped
        assertEquals(4_000L, JobLogic.speed(1_000_000, now - 10 * day, now, 999_000, now - day / 4))
        // the looks are too close to compare
        assertEquals(100_000L, JobLogic.speed(1_000_000, now - 10 * day, now, 999_000, now - 1000))
        assertEquals(-1L, JobLogic.speed(5, -1, now))
        val small = JobVideo("s", "", views = 1_000_000, speed = 100, subs = 10_000)
        val big = JobVideo("b", "", views = 1_000_000, speed = 150, subs = 50_000_000)
        val j = TJob(sort = JobLogic.RISE, minSpeed = 120)
        assertEquals(listOf("s", "b"), JobLogic.sorted(j, listOf(big, small)).map { it.vid })
        assertEquals("speed", JobLogic.why(j, small, "", now))
        assertEquals("date", JobLogic.why(j, big.copy(upMs = now - 40 * day), "", now))
        for (n in 0..20) for (k in 0..n) assertEquals(k, JobLogic.older(n, 100) { i -> if (i < k) 200L - i else 50L - i })
        assertEquals(5, JobLogic.older(5, 100) { null })
    }

    @Test
    fun plainTextOfHtml() {
        assertEquals("a & b\n<c> 'd'", TransFile.plain("a &amp; b<br/>&lt;c&gt; &#39;d&#x27;"))
        assertFalse("<" in TransFile.plain("<script>x</script>"))
    }

    @Test
    fun listsOfChannels() {
        fun m(vararg p: Pair<String, Any?>) = mapOf(*p)
        val card = m("lockupViewModel" to m("contentId" to "2nAC-3HqXCA", "contentImage" to m("overlays" to listOf(m("thumbnailBadgeViewModel" to m("text" to "8:08")))),
            "metadata" to m("lockupMetadataViewModel" to m("title" to m("content" to "GOLOV-20"), "metadata" to m("contentMetadataViewModel" to m("metadataRows" to listOf(
                m("metadataParts" to listOf(m("text" to m("content" to "4.1M views")), m("text" to m("content" to "6 years ago")))))))))))
        val v = FeedCards.videos(listOf(card, card)).single()
        assertEquals("GOLOV-20", v.title)
        assertEquals(4_100_000L, v.views)
        assertEquals(488L, v.duration)
        assertEquals(3723L, FeedCards.seconds("1:02:03"))
        assertNull(FeedCards.seconds("LIVE"))
        fun chip(s: String, k: String) = m("chipViewModel" to m("text" to s, "tapCommand" to m("innertubeCommand" to m("continuationCommand" to m("token" to k)))))
        assertEquals("b", FeedCards.popular(listOf(chip("Latest", "a"), chip("Popular", "b"))))
        assertNull(FeedCards.popular(listOf(chip("Latest", "a"))))
        assertEquals("https://www.youtube.com/@drjoedispenza", TransLink.of("Канал https://youtube.com/@drjoedispenza?si=abc"))
        assertEquals("https://www.youtube.com/@drjoedispenza", TransLink.of(" @drjoedispenza "))
        assertEquals("https://www.youtube.com/playlist?list=PL123", TransLink.of("https://www.youtube.com/watch?v=2nAC-3HqXCA&list=PL123"))
        assertNull(TransLink.of("https://youtu.be/2nAC-3HqXCA"))
    }

    @Test
    fun limitsOfJobs() {
        val now = 1_767_000_000_000L
        fun v(sec: Long, title: String = "Ten steps to sleep", views: Long = 500, subs: Long = 100) = JobVideo("a$sec", title, views = views, sec = sec, subs = subs)
        val j = TJob(kind = JobLogic.ANY, maxSec = 1200, maxViews = 1000, minSubs = 50, maxSubs = 200, totalMin = 30, noCopies = false)
        assertEquals(j, TJob.from(j.json()))
        assertEquals("", JobLogic.why(j, v(1200), "", now))
        assertEquals("length", JobLogic.why(j, v(1201), "", now))
        assertEquals("famous", JobLogic.why(j, v(60, views = 1001), "", now))
        assertEquals("subs", JobLogic.why(j, v(60, subs = 201), "", now))
        assertEquals("subs", JobLogic.why(j, v(60, subs = 49), "", now))
        assertEquals("", JobLogic.why(j, v(60, subs = -1), "", now))
        assertEquals("length", JobLogic.why(TJob(kind = JobLogic.ANY), v(5 * 3600L), "", now))
        assertEquals(listOf(1000L, 600L), JobLogic.within(j, listOf(v(1000), v(1100), v(600), v(500)), 10).map { it.sec })
        assertEquals(2, JobLogic.within(TJob(), listOf(v(1), v(2), v(3)), 2).size)
        assertTrue(JobLogic.isCopy(v(60), v(61, "TEN steps — to sleep!")))
        assertFalse(JobLogic.isCopy(v(60), v(90)))
        assertFalse(JobLogic.isCopy(v(-1), v(-1)))
        assertEquals(listOf("https://www.youtube.com/playlist?list=PL1", "https://www.youtube.com/@a"), TopicLogic.channels("https://www.youtube.com/playlist?list=PL1&si=x\nhttps://www.youtube.com/@a?si=x").first)
    }

    @Test
    fun discussedVideos() {
        fun m(vararg p: Pair<String, Any?>) = mapOf(*p)
        fun panel(id: String, n: String) = m("engagementPanelSectionListRenderer" to m("panelIdentifier" to id, "header" to m("engagementPanelTitleHeaderRenderer" to m("contextualInfo" to m("runs" to listOf(m("text" to n)))))))
        assertEquals(1_200L, TalkCount.parse(listOf(panel("engagement-panel-structured-description", "9"), panel("engagement-panel-comments-section", "1.2K"))))
        assertEquals(0L, TalkCount.parse(listOf(panel("engagement-panel-structured-description", "9"))))
        val big = JobVideo("a", "a", views = 1_000_000, comments = 900)
        val small = JobVideo("b", "b", views = 20_000, comments = 400)
        val tiny = JobVideo("c", "c", views = 10, comments = 2)
        assertEquals(listOf(big, small, tiny), JobLogic.sorted(TJob(sort = JobLogic.TALK), listOf(tiny, small, big)))
        assertEquals(listOf(small, big, tiny), JobLogic.sorted(TJob(sort = JobLogic.HOT), listOf(tiny, big, small)))
        val j = TJob(minTalk = 500)
        assertEquals(j, TJob.from(j.json()))
        assertTrue(j.talks && !TJob().talks)
        assertEquals("talk", JobLogic.why(j, small, "", 0))
        assertEquals("", JobLogic.why(j, big, "", 0))
        assertEquals("", JobLogic.why(j, big.copy(comments = -1), "", 0))
    }

    @Test
    fun languageOfSearch() {
        assertEquals("meditation Joe Dispenza", QueryLang.parse("""[[["meditation Joe Dispenza","медитация Джо Диспенза",null,null,3]],null,"bg"]"""))
        assertEquals("ab", QueryLang.parse("""[[["a","а"],["b","б"],[null,null,"x"]],null,"ru"]"""))
        assertEquals("", QueryLang.parse("<html>"))
        assertEquals("ru", QueryLang.script("Джо Диспенза: медитация #shorts"))
        assertEquals("", QueryLang.script("Joe Dispenza meditation"))
        assertEquals("ja", QueryLang.script("朝の瞑想について"))
        assertEquals("ko", QueryLang.script("아침 명상"))
        assertEquals("zh", QueryLang.script("早晨冥想指南"))
        val j = TJob(lang = "en", country = "GB")
        assertEquals(j, TJob.from(j.json()))
        assertEquals("GB", JobLogic.filters(j, 0, 10).country)
        assertEquals("US", JobLogic.filters(j.copy(country = ""), 0, 10).country)
        assertEquals("", JobLogic.filters(TJob(), 0, 10).country)
    }

    @Test
    fun whatIsLeft() {
        assertEquals("", DubLeft.text(0, 1, 0))
        assertEquals("", DubLeft.text(5, 0, 60_000))
        assertTrue(DubLeft.text(0, 30, 60_000).let { "30" in it && "·" !in it })
        // ten files in ten minutes, twenty to go
        assertTrue(DubLeft.text(10, 20, 600_000).let { "20" in it && "30" in it && Regex("· .* 20 ").containsMatchIn(it) })
        assertTrue(Regex(" 1 \\S+ 30 ").containsMatchIn(DubLeft.text(2, 9, 20 * 60_000)))
    }

    @Test
    fun countriesOfSearch() {
        val l = Regions.countries
        assertEquals(l.size, l.map { it.first }.toSet().size)
        assertTrue(l.size > 100 && l.none { it.second.isBlank() || it.second == it.first })
        assertEquals(Regions.WORLD, Regions.places[1].first)
        assertTrue(Dub.SOURCES.flatMap { Regions.world(it) }.all { c -> l.any { it.first == c } })
        val f = SearchFilters(country = "US")
        f.place = Regions.WORLD
        assertTrue(f.world && f.country.isEmpty() && SearchFilters.from(f.toJson()).place == Regions.WORLD)
        f.place = "TH"
        assertTrue(!f.world && f.country == "TH")
        assertEquals(listOf("US"), JobLogic.places(TJob(lang = "en")))
        assertEquals(listOf("TH"), JobLogic.places(TJob(lang = "en", country = "TH")))
        assertTrue(JobLogic.places(TJob(lang = "en", country = Regions.WORLD)).size > 3)
    }

    @Test
    fun reportOfFailures() {
        val e = java.io.IOException("outer", IllegalStateException("inner"))
        assertTrue(TransReport.trace(e).let { "IOException: outer" in it && "IllegalStateException: inner" in it && "TransTest" in it })
        fun row(m: String, state: Int = TransDb.W_ERROR) = TransDb.JobRow(JobVideo("aaaaaaaaaaa", "T", "C"), 1, state, m)
        assertEquals(listOf("x" to 2, "y" to 1), TransReport.reasons(listOf(row("y"), row("x"), row("x"), row("z", TransDb.W_DONE))))
        // the newest line comes first from the base and last in the text
        val v = TransReport.video("T", "aaaaaaaaaaa", "x", listOf(TransDb.Line(2000, 1, true, "second"), TransDb.Line(1000, 1, false, "first")))
        assertTrue(v.indexOf("first") < v.indexOf("second") && "watch?v=aaaaaaaaaaa" in v)
        val long = TransReport.text("h", listOf("a"), listOf("x" to 50), List(50) { "v".repeat(2000) })
        assertTrue(long.length <= TransReport.MAX + 200 && "• x — 50" in long)
    }
}
