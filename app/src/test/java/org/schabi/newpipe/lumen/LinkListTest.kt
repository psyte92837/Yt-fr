/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LinkListTest {
    @Test
    fun linksInsideMessyText() {
        val text = """
            Смотри это: https://youtu.be/dQw4w9WgXcQ?si=abc, и ещё
            www.youtube.com/watch?app=desktop&v=9bZkp7q19f0&t=42s.
            склеено:https://m.youtube.com/shorts/aqz-KE-bpKQhttps://youtu.be/dQw4w9WgXcQ
            <a href="https://www.youtube.com/embed/kJQP7kiw5Fk?rel=0">x</a>
            {"url":"https:\/\/www.youtube.com\/watch?v=OPf0YbXqDm0"}
            https://www.youtube.com/attribution_link?u=%2Fwatch%3Fv%3DCevxZvSJLk8%26feature%3Dshare
            не видео: https://www.youtube.com/@channel https://youtu.be/short https://www.youtube.com/playlist?list=PL123
            https://www.youtube.com/live/jfKfPfyJRdk?feature=share
        """.trimIndent()
        assertEquals(listOf("dQw4w9WgXcQ", "9bZkp7q19f0", "aqz-KE-bpKQ", "kJQP7kiw5Fk", "OPf0YbXqDm0", "CevxZvSJLk8", "jfKfPfyJRdk"), LinkList.videoIds(text))
        assertEquals(1, LinkList.playlists(text))
    }

    @Test
    fun brokenAndPackedFiles() {
        // UTF-16 with a broken byte in the middle
        val utf16 = "мусор https://youtu.be/dQw4w9WgXcQ конец".toByteArray(Charsets.UTF_16LE) + byteArrayOf(-1, -2, 0x41)
        assertEquals(listOf("dQw4w9WgXcQ"), LinkList.videoIds(LinkList.readable(utf16)))
        val bad = byteArrayOf(-61, 0x28) + "x https://www.youtube.com/watch?v=9bZkp7q19f0".toByteArray()
        assertEquals(listOf("9bZkp7q19f0"), LinkList.videoIds(LinkList.readable(bad)))
        // a docx-like zip
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml"))
            z.write("<w:t>https://youtu.be/kJQP7kiw5Fk</w:t>".toByteArray())
            z.closeEntry()
        }
        assertEquals(listOf("kJQP7kiw5Fk"), LinkList.videoIds(LinkList.readable(bo.toByteArray())))
    }

    @Test
    fun oneFileWithAllVideos() {
        val a = PlaylistText.Meta(PlaylistText.Item(LinkList.url("dQw4w9WgXcQ"), "First", "Ch", 212), "2009-10-25", 100, 5, "Desc") to
            PlaylistText.Tr("[00:01] hello", lang = "en")
        val b = PlaylistText.Meta(PlaylistText.Item(LinkList.url("9bZkp7q19f0"))) to PlaylistText.Tr(missing = "no subtitles")
        val txt = LinkList.collection(listOf(a, b), md = false)
        assertTrue(txt.contains("2 videos, transcripts: 1"))
        assertTrue(txt.contains("1. First"))
        assertTrue(txt.contains("Views: 100"))
        assertTrue(txt.contains("[00:01] hello"))
        assertTrue(txt.contains("[no transcript: no subtitles]"))
        val md = LinkList.collection(listOf(a, b), md = true)
        assertEquals(1, Regex("(?m)^# ").findAll(md).count())
        assertTrue(md.contains("## 1. First"))
        assertTrue(md.contains("### Transcript"))
    }

    @Test
    fun searchHeaderAndFileName() {
        val f = PFilter(period = "y2024", views = 10_000, length = "long", shorts = "no", sort = "date")
        val about = LinkList.searchAbout("кофе дома", f, 50)
        assertEquals("Search: кофе дома", about.first())
        assertTrue(about.contains("Published: in 2024"))
        assertTrue(about.contains("Views: ≥ 10000"))
        assertTrue(about.contains("Length: > 20 min"))
        assertTrue(about.contains("Shorts: excluded"))
        assertTrue(about.contains("Order: newest first"))
        assertEquals(listOf("Search: x", "Videos asked: 10"), LinkList.searchAbout("x", PFilter(), 10))
        assertEquals("transcripts-кофе_дома-2026-12-13.md", LinkList.searchFile("кофе дома?", "2026-12-13", true))
        val a = PlaylistText.Meta(PlaylistText.Item(LinkList.url("dQw4w9WgXcQ"), "First")) to PlaylistText.Tr("text")
        val txt = LinkList.collection(listOf(a), false, "13.12.2026", "YouTube: кофе", about)
        assertTrue(txt.startsWith("YouTube: кофе\n13.12.2026\nSearch: кофе дома\n"))
    }

    @Test
    fun aiFilterInHeaderAndDroppedAtTheEnd() {
        val f = PFilter(domain = "science", rules = listOf("noclick"), custom = "только лекции")
        val about = LinkList.searchAbout("космос", f, 10)
        val line = about.first { it.startsWith("AI filter: ") }
        assertTrue(line.contains("Topic: science"))
        assertTrue(line.contains("Wish: только лекции"))
        assertTrue(!line.contains("\n"))
        val a = PlaylistText.Meta(PlaylistText.Item(LinkList.url("dQw4w9WgXcQ"), "First")) to PlaylistText.Tr("text")
        val txt = LinkList.collection(listOf(a), false, dropped = listOf("https://www.youtube.com/watch?v=9bZkp7q19f0 — Clip — off topic"))
        assertTrue(txt.trimEnd().endsWith("https://www.youtube.com/watch?v=9bZkp7q19f0 — Clip — off topic"))
        assertTrue(txt.contains("Dropped by the AI filter: 1"))
        assertTrue(!LinkList.collection(listOf(a), true).contains("Dropped"))
    }
}

