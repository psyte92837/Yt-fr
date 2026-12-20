/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistTextTest {
    private val a = PlaylistText.Item("https://www.youtube.com/watch?v=aaa", "First", "Chan", 75)
    private val b = PlaylistText.Item("https://www.youtube.com/watch?v=bbb", "", "", -1)

    @Test
    fun linksAndList() {
        assertEquals("${a.url}\n${b.url}", PlaylistText.links(listOf(a, b, a)))
        val l = PlaylistText.list("My list", "https://www.youtube.com/playlist?list=PL1", listOf(a, b))
        assertTrue(l.startsWith("My list\nhttps://www.youtube.com/playlist?list=PL1\n\n1. First (Chan · 1:15)\n${a.url}\n\n2. ${b.url}\n${b.url}"))
        assertEquals("1:01:05", PlaylistText.clock(3665))
    }

    @Test
    fun transcriptsFile() {
        val tr = mapOf(a.url to PlaylistText.Tr("hello world"), b.url to PlaylistText.Tr(missing = "no subtitles"))
        val md = PlaylistText.transcripts("P", "", listOf(a, b), tr, md = true)
        assertTrue(md.startsWith("# P\n"))
        assertTrue(md.contains("2 videos, transcripts: 1"))
        assertTrue(md.contains("## 1. First\n${a.url}\nChan · 1:15\n\nhello world\n"))
        assertTrue(md.contains("[no transcript: no subtitles]"))
        val txt = PlaylistText.transcripts("P", "", listOf(a), emptyMap(), md = false)
        assertTrue(txt.contains("==========\n1. First") && txt.contains("[transcript not loaded]"))
    }

    @Test
    fun pickTheVideosOwnLanguage() {
        val t = listOf(PlaylistText.Track("en", false), PlaylistText.Track("ru", true), PlaylistText.Track("ru-RU", false))
        assertEquals(2, PlaylistText.pick(t, "auto"))
        assertEquals(0, PlaylistText.pick(t, "en"))
        assertEquals(2, PlaylistText.pick(t, "de"))
        assertEquals(0, PlaylistText.pick(listOf(PlaylistText.Track("de", false)), "auto"))
        assertEquals(-1, PlaylistText.pick(emptyList(), "auto"))
    }

    @Test
    fun playlistInSharedText() {
        assertEquals("https://www.youtube.com/playlist?list=PLx_1", PlaylistText.playlistOf("see https://youtube.com/watch?v=abc&list=PLx_1&si=z"))
        assertEquals("https://www.youtube.com/playlist?list=PLq", PlaylistText.playlistOf("https://www.youtube.com/playlist?list=PLq"))
        assertNull(PlaylistText.playlistOf("https://youtu.be/abc"))
        assertTrue(PlaylistText.fileName("Мой: лист!", "links", "txt") == "Мой_лист-links.txt")
    }

    @Test
    fun oneVideoFile() {
        val m = PlaylistText.Meta(a, "2026-12-01", 1200, -1, "About it")
        val txt = PlaylistText.video(m, PlaylistText.Tr("[00:01] hi", lang = "ru"), md = false)
        assertTrue(txt.startsWith("First\n${a.url}\n\nChannel: Chan\nLength: 1:15\nPublished: 2026-12-01\nViews: 1200\nSubtitles: ru\n"))
        assertTrue(txt.contains("Transcript\n==========\n[00:01] hi\n") && txt.trimEnd().endsWith("About it"))
        assertTrue(!txt.contains("Likes"))
        val md = PlaylistText.video(m, PlaylistText.Tr(missing = "no subtitles"), md = true)
        assertTrue(md.startsWith("# First\n") && md.contains("- **Channel:** Chan") && md.contains("## Transcript\n\n[no transcript: no subtitles]"))
    }
}
