/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** The fixtures are shortened real answers of YouTube (31.12.2026). */
class ShortsChartTest {
    private fun answer(name: String): Any = JsonParser.`object`().from(javaClass.getResource("/lumen/charts_$name.json")!!.readText())

    @Test
    fun namesOfCharts() {
        assertEquals(ShortsChart.Chart("United States", false, "a"), ShortsChart.of("a", "Daily Top Songs on Shorts - United States"))
        assertEquals(ShortsChart.Chart("Global", true, "b"), ShortsChart.of("b", "Weekly Top Songs on Shorts - Global"))
        assertNull(ShortsChart.of("c", "Top 100 Songs Global"))
        assertNull(ShortsChart.of("d", "Daily Top Music Videos - Singapore"))
    }

    @Test
    fun builtInListIsWhole() {
        val l = ShortsChart.builtIn
        assertEquals(46, l.size)
        assertEquals(46, l.map { it.id }.toSet().size)
        assertTrue(l.all { it.id.length == 34 && it.id.startsWith("PL") })
        // every country is known by its code, so it has a flag and a translated name
        assertEquals(listOf("Global"), l.filter { ShortsChart.code(it.place).isEmpty() }.map { it.place }.distinct())
        assertEquals("PL4fGSI1pDJn4XZgmK_9TcrUoxgcQK7zwu", ShortsChart.find(l, "united states", false)!!.id)
    }

    @Test
    fun placesAndTheirNames() {
        val l = ShortsChart.builtIn
        val ru = { p: String -> ShortsChart.label(p, "ru", "Весь мир") }
        assertEquals("Весь мир", ru("Global"))
        assertEquals("\uD83C\uDDEF\uD83C\uDDF5 Япония", ru("Japan"))
        assertEquals("Atlantis", ru("Atlantis"))
        val places = ShortsChart.places(l, ru)
        assertEquals("Global", places.first())
        assertEquals(23, places.size)
        assertEquals("Turkey", ShortsChart.home(l, "tr"))
        assertEquals("Global", ShortsChart.home(l, "RU"))
        assertEquals("Global", ShortsChart.home(l, ""))
    }

    @Test
    fun freshLinksReplaceOldOnes() {
        val old = listOf(ShortsChart.Chart("Japan", false, "old"), ShortsChart.Chart("Egypt", false, "e"))
        val l = ShortsChart.merge(old, listOf(ShortsChart.Chart("Japan", false, "new"), ShortsChart.Chart("Spain", true, "s")))
        assertEquals("new", ShortsChart.find(l, "Japan", false)!!.id)
        assertEquals("e", ShortsChart.find(l, "Egypt", false)!!.id)
        assertEquals("s", ShortsChart.find(l, "Spain", true)!!.id)
        assertEquals(l, ShortsChart.chartsFrom(ShortsChart.chartsJson(l)))
    }

    @Test
    fun channelPage() {
        val o = answer("channel")
        assertTrue(ShortsChart.hasPlaylists(o))
        assertEquals(listOf(ShortsChart.Chart("Nigeria", true, "PL4fGSI1pDJn4dzGXaQGR0UgSHIB7JPuYF")), ShortsChart.charts(o))
        assertEquals("TOKEN1", ShortsChart.tokens(o).first())
        assertEquals("VISITOR", ShortsChart.visitor(o))
    }

    @Test
    fun playlistPage() {
        val l = ShortsChart.tracks(answer("playlist"))
        assertEquals(ShortsChart.Track("rP3VAmDyMEQ", "My Ordinary Life (Sped Up)", "10X", 195), l[0])
        assertEquals(ShortsChart.Track("srShRFdUgc0", "COMFORT FUNK VIBES", "DJ NÁUTICO", 81), l[1])
        assertEquals(l, ShortsChart.tracksFrom(ShortsChart.tracksJson(l)))
        assertTrue(ShortsChart.text("Head", l).startsWith("Head\n\n1. My Ordinary Life (Sped Up) — 10X\nhttps://www.youtube.com/watch?v=rP3VAmDyMEQ\n2. "))
        val gone = JsonParser.`object`().from("""{"alerts":[{"alertRenderer":{"type":"ERROR","text":{"runs":[{"text":"The playlist does not exist."}]}}}]}""")
        assertTrue(ShortsChart.tracks(gone).isEmpty())
        assertEquals("The playlist does not exist.", ShortsChart.alert(gone))
    }

    @Test
    fun soundPage() {
        val o = answer("sound")
        val l = ShortsCards.cards(o)
        assertEquals(ShortsCards.Card("OBTe6KWVwBs", "Gothamchess 🔥🔥", 6_800_000L), l[0])
        assertEquals("Gotham Chess, King of Chess on Minecraft Maps😱 #gothamchess #minecraft #chess #greenscreen", l[1].title)
        assertEquals(569_000L, ShortsChart.soundUses(o))
        assertEquals("TOKEN1", ShortsChart.tokens(o).last())
    }

    @Test
    fun soundParameter() {
        // the same bytes yt-dlp sends for /source/Lyj-MZSAA9o/shorts
        val want = byteArrayOf(0xF2.toByte(), 5) + "+\n)\u0012'\n\u000BLyj-MZSAA9o\u0012\u000BLyj-MZSAA9o\u001A\u000BLyj-MZSAA9o".toByteArray()
        assertEquals(Base64.getEncoder().encodeToString(want), Base64.getEncoder().encodeToString(ShortsChart.soundBytes("Lyj-MZSAA9o")))
    }

    @Test
    fun wordsToSearchASongBy() {
        fun name(title: String, artist: String) = ShortsChart.searchName(ShortsChart.Track("", title, artist, -1))
        assertEquals("Juice WRLD & Marshmello - Come & Go", name("Juice WRLD & Marshmello - Come & Go (Official Music Video)", "Juice WRLD"))
        assertEquals("Mochi Cat Dalkom Sounds", name("Mochi Cat", "Dalkom Sounds"))
        assertEquals("CHOD L (Super Slowed) WARMANE", name("CHOD L (Super Slowed)", "WARMANE"))
        assertEquals(195L, ShortsChart.seconds("3:15"))
        assertEquals(3723L, ShortsChart.seconds("1:02:03"))
        assertNull(ShortsChart.seconds("Now playing"))
    }
}
