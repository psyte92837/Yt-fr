/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class MusicTest {
    @Test
    fun libraryIsKept() {
        val l = listOf(MusicLib.Track("f_1", "Песня", "f_1", 90_000, "by A", true, 45_000), MusicLib.Track("own", "Своя", "own", 5000))
        assertEquals(l, MusicLib.parse(MusicLib.json(l).toString()))
        assertEquals(emptyList<MusicLib.Track>(), MusicLib.parse("broken"))
        // a file outside of the library is never opened
        assertTrue(MusicLib.parse("""{"tracks":[{"id":"x","file":"../secret","ms":5000}]}""").isEmpty())
        assertEquals(45_000, l[0].start)
        assertEquals(0, l[0].copy(fromMs = 89_500).start)
    }

    @Test
    fun shortTrackGoesRoundFromItsStart() {
        val b = MusicMix.blocks(emptyList(), 100_000, 50_000, 10_000, 30, "T", "music_f_1", "m")
        assertEquals(listOf(0L, 40_000L, 80_000L), b.map { it.startMs })
        assertEquals(100_000, b.last().endMs)
        assertTrue(b.all { it.srcMs == 10_000L && it.volume == 0.3f && it.kind == EditMusic.KIND && it.ask == "m" })
        assertEquals(listOf("none", "none", "fade"), b.map { it.animOut })
        assertEquals(3, b.map { it.id }.toSet().size)
        assertEquals(1, MusicMix.blocks(b, 20_000, 50_000, 0, 30, "T", "f", "m").size)
    }

    @Test
    fun musicIsFittedToTheLengthOfTheVideo() {
        // a long song is cut at the end of the video and dies away
        val long = MusicMix.blocks(emptyList(), 30_000, 240_000, 60_000, 25, "T", "f", "").single()
        assertEquals(Triple(30_000L, 60_000L, "fade"), Triple(long.endMs, long.srcMs, long.animOut))
        // a rest shorter than a block is not left silent
        val b = MusicMix.blocks(emptyList(), 50_100, 50_000, 0, 25, "T", "f", "")
        assertEquals(listOf(0L to 49_800L, 49_800L to 50_100L), b.map { it.startMs to it.endMs })
        assertEquals("fade", b.last().animOut)
        // from the middle of the video
        val c = MusicMix.blocks(emptyList(), 25_000, 10_000, 0, 100, "T", "f", "", 8_000)
        assertEquals(listOf(8_000L, 18_000L), c.map { it.startMs })
        assertEquals(25_000L, c.last().endMs)
    }

    @Test
    fun musicIsQuieterUnderTheVoice() {
        val r = MusicMix.RATE
        val music = ShortArray(r) { (8000 * sin(it * 0.05)).toInt().toShort() }
        val voice = ShortArray(r * 6) { if (it in r * 2 until r * 4) (12_000 * sin(it * 0.03)).toInt().toShort() else 0 }
        val out = MusicMix.mix(voice, music, 50)
        assertEquals(voice.size, out.size)
        fun loud(from: Int, to: Int) = (from until to).maxOf { abs(out[it] - voice[it]) }
        assertTrue(loud(r * 5 / 4, r * 3 / 2) in 3500..4100)
        assertTrue(loud(r * 5 / 2, r * 3) < 2000)
        assertTrue(MusicMix.mix(voice, music, 0).contentEquals(voice))
    }

    @Test
    fun usualVideosHaveNoMusicUntilItIsChosen() {
        assertEquals("", ROptions(mode = Remake.BY_VIDEO).tune)
        assertEquals(RetellMusic.AUTO, ROptions(mode = Remake.BY_NEWS).tune)
        val o = Remake.itemFrom(Remake.itemJson(RItem("r1", "", 1, "", ROptions(music = "f_7", musicVol = 60))))!!.opt
        assertEquals("f_7" to 60, o.tune to o.musicVol)
    }

    @Test
    fun animationKeepsItsMusic() {
        val e = HtmlEpisode("1", "A", music = "calm", musicVol = 40)
        assertEquals(e, HtmlEpisode.of(e.json()))
        assertEquals("", HtmlEpisode.of(JSONObject("""{"id":"1"}"""))!!.music)
    }

    @Test
    fun chartIsAskedFromAnotherHost() {
        val asked = ArrayList<String>()
        val got = ShortsWeb.retrying(0) { h -> asked += h; if (h == "www.youtube.com") throw java.net.UnknownHostException(h); "ok" }
        assertEquals("ok" to listOf("www.youtube.com", "youtubei.googleapis.com"), got to asked)
        asked.clear()
        val e = runCatching { ShortsWeb.retrying(0) { h -> asked += h; throw java.net.UnknownHostException(h) } }.exceptionOrNull()
        assertTrue(e is java.net.UnknownHostException && asked.size == 4)
    }
}
