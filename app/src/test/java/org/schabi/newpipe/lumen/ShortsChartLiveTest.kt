/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe

/** Charts of Shorts against real YouTube with the app's own requests. Skipped in normal builds: runs only with LUMEN_CHARTS_LIVE=1. */
class ShortsChartLiveTest {
    @Test
    fun chartsAndSounds() {
        assumeTrue(!System.getenv("LUMEN_CHARTS_LIVE").isNullOrBlank())
        NewPipe.init(LiveYouTubeTest.JvmDownloader())
        var o = ShortsWeb.browse("US", "", ShortsWeb.channel())
        val visitor = ShortsChart.visitor(o)
        val found = ArrayList<ShortsChart.Chart>()
        var pages = 0
        while (ShortsChart.hasPlaylists(o) && ++pages < 40) {
            found += ShortsChart.charts(o)
            o = ShortsWeb.browse("US", visitor, ShortsWeb.next(ShortsChart.tokens(o).firstOrNull() ?: break))
        }
        println("LIVE channel: $pages pages, ${found.size} charts; not built in: ${found - ShortsChart.builtIn.toSet()}; gone: ${ShortsChart.builtIn - found.toSet()}")
        assertTrue(found.size >= 40)
        val bad = ShortsChart.builtIn.map { c -> c to ShortsChart.tracks(ShortsWeb.browse("US", "", ShortsWeb.playlist(c.id))) }
            .onEach { (c, l) -> println("LIVE ${c.place} weekly=${c.weekly}: ${l.size} · ${l.firstOrNull()}") }
            .filter { (_, l) -> l.size < 10 || l.any { it.title.isBlank() || it.artist.isBlank() || it.durSec <= 0 } }
        assertEquals(emptyList<Any>(), bad.map { (c, l) -> c to l.filter { it.title.isBlank() || it.artist.isBlank() || it.durSec <= 0 } })
        val first = ShortsWeb.browse("US", "", ShortsWeb.sound("rP3VAmDyMEQ"))
        val a = ShortsCards.cards(first)
        val b = ShortsCards.cards(ShortsWeb.browse("US", ShortsChart.visitor(first), ShortsWeb.next(ShortsChart.tokens(first).last())))
        println("LIVE sound: uses ${ShortsChart.soundUses(first)}, pages ${a.size} + ${b.size}, new ${(b.map { it.id } - a.map { it.id }.toSet()).size}\n" + (a.take(3) + b.take(3)).joinToString("\n"))
        assertTrue(a.isNotEmpty() && b.isNotEmpty() && ShortsChart.soundUses(first) > 0 && a.all { it.views > 0 })
    }
}
