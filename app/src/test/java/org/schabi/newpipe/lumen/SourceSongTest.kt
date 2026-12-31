/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test

class SourceSongTest {
    private fun page(name: String, endpoint: String, id: String, artist: String) = JsonParser.`object`().from("""{"engagementPanels":[{"other":{}},
        {"engagementPanelSectionListRenderer":{"content":{"richGridRenderer":{"header":{"pageHeaderViewModel":{
        "title":{"dynamicTextViewModel":{"text":{"content":"$name"},"rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"$endpoint":{"videoId":"$id"}}}}}}},
        "metadata":{"contentMetadataViewModel":{"metadataRows":[{"metadataParts":[{"avatarStack":{"avatarStackViewModel":{"text":{"content":"$artist"}}}}]}]}}}}}}}}]}""")

    @Test
    fun songIsNamedWithItsArtist() {
        val s = SourceSong.from(page("My Ordinary Life (Sped Up)", "watchEndpoint", "rP3VAmDyMEQ", "10X - Topic"), "OBTe6KWVwBs")!!
        assertEquals("My Ordinary Life (Sped Up) — 10X" to "https://www.youtube.com/watch?v=rP3VAmDyMEQ", s.name to s.url)
        assertEquals("A - B (Official Video)", SourceSong.from(page("A - B (Official Video)", "watchEndpoint", "x", "@a"), "y")!!.name)
    }

    @Test
    fun ownSoundIsNotASong() {
        assertNull(SourceSong.from(page("My day", "reelWatchEndpoint", "a", "@me"), "a"))
        assertNull(SourceSong.from(page("My day", "watchEndpoint", "a", "@me"), "a"))
        assertNull(SourceSong.from(null, "a"))
    }

    @Test
    fun takenAwayMusicIsFoundInTheLog() {
        assertEquals("Song — B", SourceSong.logged("12:00 I music: Old · 25% · 1000 ms\n12:01 I music: Song — B · 40% · 90000 ms\nend"))
        assertEquals("", SourceSong.logged("nothing"))
    }

    @Test
    fun nameIsKeptInTheHistory() {
        val i = RItem("r1", "u", 1, "", ROptions(), song = "S — A", songUrl = "l", musicWas = "M")
        val x = Remake.itemFrom(Remake.itemJson(i))!!
        assertEquals(listOf("S — A", "l", "M"), listOf(x.song, x.songUrl, x.musicWas))
    }

    @Test
    fun liveShortNamesItsSong() {
        assumeTrue(System.getenv("LUMEN_CHARTS_LIVE") == "1")
        org.schabi.newpipe.extractor.NewPipe.init(LiveYouTubeTest.JvmDownloader())
        assertEquals("My Ordinary Life (Sped Up) — 10X", SourceSong.from(ShortsWeb.reel("US", "OBTe6KWVwBs"), "OBTe6KWVwBs")?.name)
    }
}
