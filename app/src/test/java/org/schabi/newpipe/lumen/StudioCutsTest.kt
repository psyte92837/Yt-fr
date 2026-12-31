/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class StudioCutsTest {

    @Test
    fun partsOfADownloadFollowOneAnother() {
        val to = StudioCuts.PART_BYTES * 2 + 10
        val got = generateSequence(StudioCuts.nextPart(5, to)) { p -> if (p.last >= to) null else StudioCuts.nextPart(p.last + 1, to) }.toList()
        assertEquals(to - 5 + 1, got.sumOf { it.last - it.first + 1 })
        assertEquals(3, got.size)
        assertEquals(7L..7L, StudioCuts.nextPart(7, 7))
    }

    // ---------- time ----------

    @Test
    fun parsesTimes() {
        assertEquals(83_000L, StudioCuts.parseTime("83"))
        assertEquals(83_500L, StudioCuts.parseTime("83,5"))
        assertEquals(83_000L, StudioCuts.parseTime("1:23"))
        assertEquals(3_723_000L, StudioCuts.parseTime("1:02:03"))
        assertEquals(83_000L, StudioCuts.parseTime("1m23s"))
        assertEquals(7_200_000L, StudioCuts.parseTime("2h"))
        assertEquals(1_500L, StudioCuts.parseTime("0:01.5"))
        assertNull(StudioCuts.parseTime(""))
        assertNull(StudioCuts.parseTime("abc"))
        assertNull(StudioCuts.parseTime("1:75"))
        assertNull(StudioCuts.parseTime("1::2"))
    }

    @Test
    fun stampsAndLinks() {
        assertEquals("1:05.5", StudioCuts.stamp(65_500))
        assertEquals("0:07", StudioCuts.stamp(7_000))
        assertEquals("1:02:05", StudioCuts.stamp(3_725_000))
        assertEquals(83_000L, StudioCuts.startOf("https://youtu.be/abc?t=83"))
        assertEquals(83_000L, StudioCuts.startOf("https://www.youtube.com/watch?v=abc&t=1m23s"))
        assertEquals(10_000L, StudioCuts.startOf("https://www.youtube.com/watch?v=abc#t=10s"))
        assertNull(StudioCuts.startOf("https://www.youtube.com/watch?v=abc"))
        // the round trip through the edit dialog keeps the time
        assertEquals(65_500L, StudioCuts.parseTime(StudioCuts.stamp(65_500)))
    }

    @Test
    fun spansAreValid() {
        assertEquals(10_000L to 15_000L, StudioCuts.span(10_000, null))
        assertEquals(10_000L to 15_000L, StudioCuts.span(10_000, 9_000))
        assertEquals(10_000L to 40_000L, StudioCuts.span(10_000, 90_000))
        assertEquals(0L to 3_000L, StudioCuts.span(-5, 3_000))
    }

    @Test
    fun idsAndJson() {
        val a = SClip("c1", "https://youtu.be/x", 1000, 4000, "кот в шоке", "Title", "c1.mp4", 700, 3000)
        val b = SClip("c7", "https://youtu.be/y", 0, 5000)
        assertEquals("c8", StudioCuts.newId(listOf(a, b)))
        assertEquals("c1", StudioCuts.newId(emptyList()))
        assertEquals(listOf(a, b), StudioCuts.fromJson(StudioCuts.toJson(listOf(a, b))))
        assertTrue(StudioCuts.fromJson("not json").isEmpty())
        assertEquals(3000L, a.ms)
    }

    // ---------- DASH index ----------

    private fun sidx(version: Int, timescale: Long, earliest: Long, firstOffset: Long, refs: List<Pair<Long, Long>>): ByteArray {
        val body = ByteArrayOutputStream()
        fun u32(v: Long) = repeat(4) { body.write(((v shr (24 - it * 8)) and 0xFF).toInt()) }
        fun u64(v: Long) {
            u32(v ushr 32)
            u32(v and 0xFFFFFFFFL)
        }
        u32(1) // reference_ID
        u32(timescale)
        if (version == 0) {
            u32(earliest)
            u32(firstOffset)
        } else {
            u64(earliest)
            u64(firstOffset)
        }
        body.write(0)
        body.write(0)
        body.write(0)
        body.write(refs.size)
        refs.forEach { (size, dur) ->
            u32(size)
            u32(dur)
            u32(0x90000000)
        }
        val inner = body.toByteArray()
        val out = ByteArrayOutputStream()
        val total = 8 + 4 + inner.size
        listOf(total shr 24, total shr 16, total shr 8, total).forEach { out.write(it and 0xFF) }
        out.write("sidx".toByteArray())
        out.write(version)
        out.write(0)
        out.write(0)
        out.write(0)
        out.write(inner)
        return out.toByteArray()
    }

    @Test
    fun readsSidx() {
        val box = sidx(0, 1000, 0, 0, listOf(1000L to 5000L, 2000L to 5000L, 1500L to 4000L))
        val segs = StudioCuts.parseSidx(box, 700)
        assertNotNull(segs)
        segs!!
        assertEquals(3, segs.size)
        // the first fragment starts right after the sidx box
        assertEquals(700L + box.size, segs[0].offset)
        assertEquals(segs[0].offset + 1000, segs[1].offset)
        assertEquals(5_000_000L, segs[1].startUs)
        assertEquals(4_000_000L, segs[2].durUs)
    }

    @Test
    fun readsSidxVersion1WithOffset() {
        val box = sidx(1, 90_000, 90_000, 16, listOf(500L to 180_000L))
        val segs = StudioCuts.parseSidx(box, 0)!!
        assertEquals(box.size + 16L, segs[0].offset)
        assertEquals(1_000_000L, segs[0].startUs)
        assertEquals(2_000_000L, segs[0].durUs)
        assertNull(StudioCuts.parseSidx(ByteArray(10), 0))
    }

    @Test
    fun picksFragments() {
        val segs = (0 until 10).map { DashSeg(it * 100L, 100, it * 5_000_000L, 5_000_000) }
        val p = StudioCuts.pickSegs(segs, 12_000_000, 17_000_000)
        assertEquals(listOf(2, 3), p.map { (it.startUs / 5_000_000).toInt() })
        assertEquals(1, StudioCuts.pickSegs(segs, 10_000_000, 15_000_000).size)
        assertTrue(StudioCuts.pickSegs(segs, 60_000_000, 65_000_000).isEmpty())
    }

    @Test
    fun shiftsZeroBasedFragments() {
        assertEquals(60_000_000L, StudioCuts.shiftUs(0, 60_000_000))
        assertEquals(0L, StudioCuts.shiftUs(60_000_000, 60_000_000))
        assertEquals(0L, StudioCuts.shiftUs(0, 0))
    }

    // ---------- montage ----------

    private fun times(vararg ms: Long): List<SceneTime> = ms.toList().zipWithNext().mapIndexed { i, (a, b) -> SceneTime(i, a, b, i..i) }

    @Test
    fun slotsFollowScenes() {
        val clips = mapOf(
            "c1" to SClip("c1", "u", 0, 3000, file = "c1.mp4", leadMs = 400, lenMs = 3000),
            "c2" to SClip("c2", "u", 0, 5000, file = "c2.mp4", leadMs = 0, lenMs = 5000),
            "c3" to SClip("c3", "u", 0, 5000)
        )
        val t = times(0, 2000, 4000, 6000, 8000, 10_000)
        val slots = StudioCuts.slots(t, listOf("c1", "c1", "", "c3", "c2"), clips)
        // c3 is not downloaded: its scene stays graphics
        assertEquals(listOf("c1", "c1", "c2"), slots.map { it.id })
        // the same clip on the next scene goes on
        assertEquals(2000L, slots[1].offsetMs)
        assertEquals(400L, StudioCuts.fileTime(slots[0], 0))
        assertEquals(400L + 2500, StudioCuts.fileTime(slots[1], 2500))
        // longer than the clip: loops
        assertEquals(400L + 500, StudioCuts.fileTime(slots[1], 3500))
        assertEquals(0, StudioCuts.slotAt(slots, 1999))
        assertEquals(1, StudioCuts.slotAt(slots, 2000))
        assertEquals(-1, StudioCuts.slotAt(slots, 5000))
        assertEquals(2, StudioCuts.slotAt(slots, 9000))
        assertEquals(-1, StudioCuts.slotAt(slots, 10_000))
        assertEquals(-1, StudioCuts.slotAt(emptyList(), 0))
    }

    @Test
    fun autoAssignMatchesNotesAndSpreads() {
        val scenes = listOf(
            SScene("Сегодня разберём новые нейросети"),
            SScene("Котики захватили интернет"),
            SScene("Дальше про деньги"),
            SScene("Ещё одна мысль"),
            SScene("Итоги")
        )
        val clips = listOf(SClip("c1", "u", 0, 1, note = "смешной котик в шоке"), SClip("c2", "u", 0, 1, note = "что-то"))
        val a = StudioCuts.autoAssign(scenes, clips)
        assertEquals("c1", a[1])
        assertEquals(1, a.count { it == "c2" })
        assertEquals(5, a.size)
        assertTrue(StudioCuts.autoAssign(scenes, emptyList()).all { it.isEmpty() })
        // more clips than scenes: every scene gets one, the rest wait
        val many = (1..8).map { SClip("c$it", "u", 0, 1) }
        assertEquals(5, StudioCuts.autoAssign(scenes, many).count { it.isNotEmpty() })
    }

    @Test
    fun promptListsOnlyReadyClips() {
        assertEquals("", StudioCuts.promptBlock(listOf(SClip("c1", "u", 0, 1))))
        val p = StudioCuts.promptBlock(listOf(SClip("c2", "u", 0, 3000, note = "Хоумлендер в шоке", file = "c2.mp4", lenMs = 3000)))
        assertTrue(p.contains("c2 — «Хоумлендер в шоке», 3 с"))
        assertTrue(p.contains("\"clip\""))
    }

    // ---------- director and scenes ----------

    @Test
    fun directorKeepsKnownClips() {
        val reply = """{"title":"t","scenes":[{"from":0,"to":1,"kind":"text","clip":"c1"},{"from":2,"to":3,"kind":"text","clip":"c9"}]}"""
        val d = StudioDirector.parse(reply, 4, setOf("c1"))!!
        assertEquals(listOf("c1", ""), d.scenes.map { it.clip })
        // without clips (other tasks) nothing is kept
        assertTrue(StudioDirector.parse(reply, 4)!!.scenes.all { it.clip.isEmpty() })
        val words = listOf("a", "b", "c", "d").mapIndexed { i, w -> SWord(w, i * 500L, i * 500L + 400) }
        val ap = StudioDirector.apply(d, words, 2000, emptySet())
        assertEquals("c1", ap.script.scenes[0].clip)
    }

    @Test
    fun sceneClipIsSaved() {
        val sc = SScript("t", listOf(SScene("привет мир", clip = "c3"), SScene("пока")))
        val back = Studio.parseScript(Studio.toJson(sc))!!
        assertEquals("c3", back.scenes[0].clip)
        assertEquals("", back.scenes[1].clip)
    }

    // ---------- search by title ----------

    @Test
    fun hitsBlockNumbersVideos() {
        val b = StudioCuts.hitsBlock(listOf(CutHit("u1", "Cat\nfails", "Pets", 200_000), CutHit("u2", "Dog")))
        assertEquals("[1] Cat fails — Pets, 3:20\n[2] Dog", b)
    }

    @Test
    fun parsesPicks() {
        val m = StudioCuts.parsePicks("ok {\"picks\":[{\"n\":2,\"note\":\"кот падает\"},{\"n\":9},{\"n\":2},{\"n\":1}]} ", 3)!!
        assertEquals(mapOf(1 to "кот падает", 0 to ""), m)
        assertNull(StudioCuts.parsePicks("nope", 3))
    }

    @Test
    fun addsHitsWithoutRepeats() {
        val old = listOf(SClip("c1", "u1", 0, 5000))
        val hits = listOf(CutHit("u1", "A"), CutHit("u2", "B"), CutHit("u3", "C"))
        val out = StudioCuts.addHits(old, hits, mapOf("u3" to "note"))
        assertEquals(listOf("c1", "c2", "c3"), out.map { it.id })
        assertEquals("B", out[1].note)
        assertEquals("note", out[2].note)
        assertEquals(5000L, out[2].toMs)
        val full = List(StudioCuts.MAX_CLIPS) { SClip("c${it + 1}", "x$it", 0, 5000) }
        assertEquals(StudioCuts.MAX_CLIPS, StudioCuts.addHits(full, hits).size)
    }

    @Test
    fun bareScenesKeepTheClip() {
        val text = SScene("но", "text")
        val icon = SScene("машины", "icons", items = listOf(SItem("🚗", "машины")))
        val grid = SScene("три", "icons", items = listOf(SItem("1", "a"), SItem("2", "b"), SItem("3", "c")))
        val stat = SScene("40%", "stat", "Статистика")
        assertTrue(StudioCuts.bare(text))
        assertTrue(StudioCuts.bare(icon))
        assertTrue(!StudioCuts.bare(grid))
        assertTrue(!StudioCuts.bare(stat))
        assertTrue(!StudioCuts.bare(text.copy(media = "/x.jpg")))
        val scenes = listOf(text, text.copy(clip = "c1"), text, grid, icon, stat, text.copy(clip = "c9"), text)
        // c9 is not downloaded: its scene is bare and continues c1; graphic scenes stay inserts
        assertEquals(listOf("c1", "c1", "c1", "", "c1", "", "c1", "c1"), StudioCuts.effectiveClips(scenes, setOf("c1")))
        assertEquals(List(3) { "" }, StudioCuts.effectiveClips(listOf(text, grid, text), setOf("c1")))
        // full-screen schemes off: every scene without a clip plays the clip next to it
        assertEquals(listOf("c1", "c1", "c1", "c1", "c1", "c1", "c1", "c1"), StudioCuts.effectiveClips(scenes, setOf("c1"), all = true))
        assertEquals(listOf("c1", "c1", "c1"), StudioCuts.effectiveClips(listOf(grid, text.copy(clip = "c1"), stat), setOf("c1"), all = true))
        // continued scenes play on in the clip instead of starting it again
        val slots = StudioCuts.slots(times(0, 1000, 2000, 3000), listOf("c1", "c1", "c1"), mapOf("c1" to SClip("c1", "u", 0, 10_000, file = "f", lenMs = 10_000)))
        assertEquals(listOf(0L, 1000L, 2000L), slots.map { it.offsetMs })
    }

    @Test
    fun longScenesGoOnWithOtherClipsInsteadOfLooping() {
        val clips = mapOf("c1" to SClip("c1", "u1", 0, 4_000, file = "c1.mp4", lenMs = 4_000),
            "c2" to SClip("c2", "u2", 0, 6_000, file = "c2.mp4", lenMs = 6_000))
        val times = listOf(SceneTime(0, 0, 7_000, IntRange.EMPTY), SceneTime(1, 7_000, 9_000, IntRange.EMPTY))
        val s = StudioCuts.fillSlots(times, listOf("c1", "c1"), clips)
        assertEquals(0L, s.first().startMs)
        assertEquals(9_000L, s.last().endMs)
        assertTrue(s.zipWithNext().all { (a, b) -> a.endMs == b.startMs })
        // c1 runs out after 4 s, the scene goes on with c2; scene 2 asks c1 again but it is used up → c2 goes on
        assertEquals(listOf("c1", "c2", "c2"), s.map { it.id })
        assertEquals(3_000L, s[2].offsetMs)
        assertTrue(s.all { it.offsetMs + (it.endMs - it.startMs) <= it.lenMs })
    }

    @Test
    fun severalSearchTopicsOnePerLine() {
        assertEquals(listOf("кошки", "1080p dogs", "горы"),
            StudioCuts.topics("  - кошки\n\n1) 1080p dogs\nКОШКИ\n• горы\n"))
        assertEquals(StudioCuts.MAX_TOPICS, StudioCuts.topics((1..15).joinToString("\n") { "t$it" }).size)
        assertEquals(30, StudioCuts.perTopic(1))
        assertEquals(20, StudioCuts.perTopic(3))
        assertEquals(8, StudioCuts.perTopic(10))
        val a = listOf(CutHit("u1", "a1"), CutHit("u2", "a2"), CutHit("u3", "a3"))
        val b = listOf(CutHit("u2", "b1"), CutHit("u4", "b2"))
        assertEquals(listOf("u1", "u2", "u4", "u3"), StudioCuts.mergeHits(listOf(a, b)).map { it.url })
    }

    @Test
    fun downloadQualityByShortSide() {
        // a vertical Short: 1080×1920 is 1080p, not skipped for a 1080 cap (the old check fell back to 144p)
        val vertical = listOf(144 to 256, 360 to 640, 720 to 1280, 1080 to 1920)
        assertEquals(3, StudioCuts.bestSize(vertical, 1080))
        assertEquals(2, StudioCuts.bestSize(vertical, 720))
        val wide = listOf(1920 to 1080, 640 to 360, 1280 to 720)
        assertEquals(2, StudioCuts.bestSize(wide, 720))
        // all bigger than the cap: the nearest, not the worst
        assertEquals(1, StudioCuts.bestSize(listOf(1920 to 1080, 1280 to 720), 480))
        assertEquals(-1, StudioCuts.bestSize(emptyList(), 720))
        assertEquals(1080, StudioCuts.shortSide(0, 1080))
        assertEquals(720, StudioCuts.capOf(0, 720))
        assertEquals(1080, StudioCuts.capOf(1080, 720))
        val old = SClip("c1", "u", 0, 5000, file = "c1.mp4", lenMs = 5000)
        val hq = old.copy(id = "c2", q = 1080)
        val none = old.copy(id = "c3", file = "")
        assertEquals(listOf("c1"), StudioCuts.belowCap(listOf(old, hq, none), 1080).map { it.id })
        assertEquals(1080, StudioCuts.fromJson(StudioCuts.toJson(listOf(hq))).single().q)
    }

    @Test
    fun piecesCutAtTheStoryboardFillTheVoiceOver() {
        val a = SClip("c1", "https://youtu.be/aaaaaaaaaaa", 10_000, 15_000, "кот", durMs = 600_000)
        val b = SClip("c2", "https://youtu.be/bbbbbbbbbbb", 0, 5_000, "пёс", durMs = 300_000)
        val clips = mapOf("c1" to a, "c2" to b)
        val times = listOf(SceneTime(0, 0, 4_000, 0..3), SceneTime(1, 4_000, 10_000, 4..9), SceneTime(2, 10_000, 11_000, 10..10))
        val ids = listOf("c1", "c2", "c1")
        // one piece per scene: from the author's start, the next piece of a video right after the previous one
        val per = StudioCuts.cutPlan(times, ids, clips, 0)
        assertEquals(listOf("p0_0", "p1_0", "p2_0"), per.map { it.id })
        assertEquals(10_000L, per[0].fromMs)
        assertEquals(4_000L + StudioCuts.PIECE_MARGIN_MS, per[0].ms)
        assertEquals(per[0].toMs, per[2].fromMs)
        // pieces of 2 s: the scene of 6 s gets 3, together exactly the scene
        val two = StudioCuts.cutPlan(times, ids, clips, 2_000)
        assertEquals(3, two.count { it.scene == 1 })
        assertEquals(2, StudioCuts.piecesOf(4_000, 2_000))
        assertEquals(2, StudioCuts.piecesOf(50_000, 0))
        // other places: away from the pieces before, inside the video
        val used = two.groupBy({ it.url }, { it.fromMs to it.toMs })
        val again = StudioCuts.cutPlan(times, ids, clips, 2_000, seed = 42, used = used)
        assertTrue(again.all { p -> used[p.url].orEmpty().none { (x, y) -> p.fromMs < y && p.toMs > x } })
        assertTrue(again.all { it.toMs <= it.durMs })
        // downloaded pieces share the scene time evenly; nothing missing → nothing to cut
        val ready = two.map { it.copy(file = it.id + ".mp4", lenMs = it.ms) }
        val slots = StudioCuts.pieceSlots(times, ids, ready)
        assertEquals(11_000L, slots.sumOf { it.endMs - it.startMs })
        assertEquals(listOf(4_000L, 6_000L, 8_000L), slots.filter { it.id.startsWith("p1_") }.map { it.startMs })
        assertTrue(StudioCuts.needCut(times, ids, ready).isEmpty())
        // another clip on a scene, or a scene that grew: cut again
        assertEquals(listOf(0), StudioCuts.needCut(times, listOf("c2", "c2", "c1"), ready))
        assertEquals(listOf(2), StudioCuts.needCut(times.take(2) + SceneTime(2, 10_000, 14_000, 10..10), ids, ready))
        val back = StudioCuts.fromJson(StudioCuts.toJson(ready)).first { it.id == "p1_2" }
        assertEquals(1, back.scene)
        assertEquals("c2", back.src)
        assertEquals(2, back.part)
        assertEquals(3, back.parts)
    }
}
