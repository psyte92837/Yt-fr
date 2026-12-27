/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class InstaTest {
    @Test
    fun linksOfPostsAreRead() {
        val clean = "https://www.instagram.com/reel/AbC-d_12345/"
        for (s in listOf("https://www.instagram.com/reel/AbC-d_12345/?igsh=aWly", "Смотри https://instagram.com/p/AbC-d_12345 !", "https://www.instagram.com/some.user/reel/AbC-d_12345/",
            "https://m.instagram.com/reels/AbC-d_12345/", "https://www.instagram.com/tv/AbC-d_12345/")) assertEquals(s, clean, InstaLink.url(s))
        assertEquals("https://www.instagram.com/share/reel/BAxyz_123/", InstaLink.url("https://www.instagram.com/share/reel/BAxyz_123?x=1"))
        assertNull(InstaLink.code("https://www.instagram.com/share/reel/BAxyz_123"))
        for (s in listOf("https://www.instagram.com/some.user/", "https://www.instagram.com/stories/user/123456789/", "https://www.instagram.com/reels/audio/123456789/",
            "https://youtu.be/i9bwnBcAZLA", "https://example.com/reel/AbC-d_12345/", "")) assertFalse(s, InstaLink.isLink(s))
    }

    @Test
    fun oneVideoHasOneKey() {
        assertEquals(InstaLink.key("https://www.instagram.com/p/AbC-d_12345/"), InstaLink.key("https://www.instagram.com/reel/AbC-d_12345/?igsh=1"))
        assertEquals("i9bwnBcAZLA", InstaLink.key("https://youtube.com/shorts/i9bwnBcAZLA"))
        assertNull(InstaLink.key("https://example.com/"))
    }

    private fun html(media: String) = """<script type="application/json" data-sjs>{"a":1}</script>
        <script type="application/json" data-content-len="9" data-sjs>{"require":[["x",[{"data":{"xig_polaris_media":{"if_not_gated_logged_out":$media}}}]]]}</script>"""

    @Test
    fun thePostIsTakenFromThePage() {
        val p = InstaLink.parse(html("""{"code":"AbC","user":{"username":"u","full_name":"Имя"},"caption":{"text":"\n🔥\nПервая строка\nвторая"},
            "video_dash_manifest":"<MPD mediaPresentationDuration=\"PT1M24.5S\">","video_versions":[{"url":"https://a/1.mp4","height":480},{"url":"https://a/2.mp4","height":720}]}"""))!!
        assertEquals(InstaPost("AbC", "https://a/2.mp4", "\n🔥\nПервая строка\nвторая", "Имя", 84_500), p)
        assertEquals("Первая строка", p.title)
        val slides = InstaLink.parse(html("""{"code":"AbC","user":{"username":"u","full_name":null},"caption":null,"video_versions":null,
            "carousel_media":[{"video_versions":null},{"video_duration":5.5,"video_versions":[{"url":"https://a/3.mp4"}]}]}"""))!!
        assertEquals("https://a/3.mp4", slides.video)
        assertEquals(5_500, slides.durMs)
        assertEquals("Instagram · u", slides.title)
        assertEquals("", InstaLink.parse(html("""{"code":"AbC","caption":null}"""))!!.video)
        assertNull(InstaLink.parse(html("null")))
        assertNull(InstaLink.parse("<html>login</html>"))
    }

    @Test
    fun aReadyTextNeedsNoRequest() {
        val o = ROptions(mode = Remake.BY_TEXT)
        val text = "Первая фраза автора. Вторая фраза автора подлиннее. Третья фраза!"
        assertTrue(Remake.asTyped(text, o, 60_000))
        assertFalse(Remake.asTyped(text, o.copy(lang = "tt"), 60_000))
        assertFalse(Remake.asTyped(text, o.copy(subs = "tr"), 60_000))
        assertFalse(Remake.asTyped(text, o.copy(mode = Remake.BY_TOPIC), 60_000))
        assertFalse(Remake.asTyped(text, o, 2_000))
        for (dur in listOf(5_000L, 60_000L)) {
            val p = Remake.layOut(Remake.phrases(text), dur)
            assertEquals(text, p.lines.joinToString(" ") { it.text })
            assertEquals(0, p.lines.first().fromMs)
            p.lines.zipWithNext { a, b -> assertTrue("$p", a.toMs <= b.fromMs && b.fromMs - a.toMs <= 1500) }
            assertTrue("$p", p.lines.last().toMs <= dur)
        }
    }

    @Test
    fun theCaptionStaysInTheHistory() {
        val i = RItem("r1", "https://www.instagram.com/reel/AbC-d_12345/", 0, "p", ROptions(), caption = "Подпись")
        assertEquals("Подпись", Remake.fromJson(Remake.toJson(listOf(i))).single().caption)
        assertTrue(Remake.blindRule("Подпись").contains("«Подпись»"))
    }

    /** The real site: only with LUMEN_INSTA_LIVE=<link>. */
    @Test
    fun live() {
        val link = System.getenv("LUMEN_INSTA_LIVE").orEmpty()
        assumeTrue(link.isNotEmpty())
        val p = InstaLoad.post(link)
        println("$p".take(300))
        assertTrue(p.durMs > 0)
        val f = File.createTempFile("insta", ".mp4")
        try {
            InstaLoad.download(p.video, f, { false }) {}
            assertTrue(f.length() > 100_000)
            assertEquals("ftyp", String(f.inputStream().use { i -> ByteArray(8).also { i.read(it) } }, 4, 4))
            println("${f.length()} B")
        } finally {
            f.delete()
        }
    }
}
