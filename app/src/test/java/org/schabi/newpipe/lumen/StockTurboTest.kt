/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** StockTurbo: keys, searches, choice of the files and the way to the Studio. */
class StockTurboTest {
    private fun clip(id: String, photo: Boolean = false, ms: Long = 10_000) =
        StockClip("pexels", id, listOf("https://v/$id.mp4"), "https://t/$id.jpg", 1080, 1920, if (photo) 0 else ms, "title", "Ann", "pexels", "https://p/$id", photo)

    @Test
    fun keysTakeTurns() {
        val keys = StockTurbo.keys("aaaaaaaaaaaa, bbbbbbbbbbbb\ncccccccccccc,aaaaaaaaaaaa, short")
        assertEquals(listOf("aaaaaaaaaaaa", "bbbbbbbbbbbb", "cccccccccccc"), keys)
        // the vault keeps them as one line
        assertEquals(keys, StockTurbo.keys(KeyText.clean(keys.joinToString(","))))
        assertEquals(listOf("bbbbbbbbbbbb", "cccccccccccc", "aaaaaaaaaaaa"), StockTurbo.turn(keys, 4))
        assertEquals(keys.toSet(), StockTurbo.turn(keys, Int.MIN_VALUE).toSet())
        assertEquals(emptyList<String>(), StockTurbo.keys(null))
    }

    @Test
    fun failuresAreToldApart() {
        val json = "application/json"
        assertNull(StockTurbo.failure(200, json, "{}"))
        assertEquals(StockFail.BAD_KEY, StockTurbo.failure(401, json, ""))
        assertEquals(StockFail.BAD_KEY, StockTurbo.failure(400, "text/html", "[ERROR 400] Invalid or missing API key"))
        // the real answer of Pixabay
        assertEquals(StockFail.BAD_KEY, StockTurbo.failure(400, "text/plain", "[ERROR 400] Invalid or missing API key (https://pixabay.com/api/docs/)."))
        assertEquals(StockFail.LIMIT, StockTurbo.failure(429, json, ""))
        assertEquals(StockFail.BLOCKED, StockTurbo.failure(403, "text/html", "<title>Just a moment...</title>"))
        assertEquals(StockFail.FAILED, StockTurbo.failure(200, "text/html", "<html>"))
        assertTrue(StockTurbo.nextKey(StockFail.LIMIT) && !StockTurbo.nextKey(StockFail.BLOCKED))
    }

    @Test
    fun addressesOfTheSearch() {
        val p = StudioStock.pexelsUrl("море", StudioAspect.PORTRAIT, "ru", 2, photo = true)
        assertTrue(p, p.startsWith("https://api.pexels.com/v1/search?query=%D0%BC") && p.endsWith("&orientation=portrait&locale=ru-RU&page=2"))
        assertFalse(StudioStock.pexelsUrl("sea", null).contains("locale"))
        val x = StudioStock.pixabayUrl("sea", "k", "ru", photo = true, aspect = StudioAspect.PORTRAIT)
        assertTrue(x, x.startsWith("https://pixabay.com/api/?key=k&q=sea") && x.contains("image_type=photo&orientation=vertical&lang=ru"))
        assertTrue(StudioStock.pixabayUrl("sea", "k").startsWith("https://pixabay.com/api/videos/?"))
    }

    @Test
    fun smallestFileThatFillsTheFrameIsFirst() {
        fun f(w: Int, h: Int) = """{"file_type":"video/mp4","width":$w,"height":$h,"link":"https://v/$w.mp4"}"""
        val json = """{"videos":[{"id":1,"duration":9,"video_files":[${f(540, 960)},${f(1440, 2560)},${f(1080, 1920)},${f(720, 1280)}]}]}"""
        assertEquals(listOf("https://v/1080.mp4", "https://v/1440.mp4", "https://v/720.mp4"), StudioStock.parsePexels(json, 1080).single().urls.take(3))
        assertEquals("https://v/1440.mp4", StudioStock.parsePexels(json).single().urls.first())
    }

    @Test
    fun photosOfBothServices() {
        val p = StudioStock.parsePexelsPhotos("""{"photos":[{"id":3,"width":4000,"height":6000,"url":"https://www.pexels.com/photo/x-3/","photographer":"Ann","alt":"Sea",
            "src":{"original":"https://i/o.jpg","large2x":"https://i/l.jpg","medium":"https://i/m.jpg"}}]}""").single()
        assertEquals(listOf("https://i/l.jpg", "https://i/o.jpg"), p.urls)
        assertTrue(p.photo && StudioStock.credit(p).startsWith("Photo") && StudioStock.credit(p).contains("Ann (Pexels)"))
        val x = StudioStock.parsePixabayPhotos("""{"hits":[{"id":5,"pageURL":"https://pixabay.com/p-5/","tags":"sea","user":"bob","imageWidth":3000,"imageHeight":2000,
            "webformatURL":"https://x/w.jpg","largeImageURL":"https://x/l.jpg"}]}""").single()
        assertEquals("https://x/l.jpg", x.urls.first())
        assertEquals("pixabay:p5", StockTurbo.id(x))
    }

    @Test
    fun searchWords() {
        val got = StockTurbo.parseTerms("""ok {"terms":[{"n":2,"q":" blue  sky "},{"n":1,"q":"sun"},{"n":9,"q":"x"},{"n":3,"q":""}]}""", 3)
        assertEquals(mapOf(0 to "sun", 1 to "blue sky"), got)
        assertEquals(mapOf(0 to "sun", 1 to "sky"), StockTurbo.parseTerms("""{"terms":["sun","sky"]}""", 2))
        assertNull(StockTurbo.parseTerms("no", 2))
        assertEquals("солнца рассеивается", StockTurbo.localQuery("Свет от солнца рассеивается."))
        assertEquals("", StockTurbo.localQuery("и в 5"))
    }

    @Test
    fun orderPutsFootageFirstAndRepeatsLast() {
        val hits = listOf(clip("p", photo = true), clip("a"), clip("b"), clip("a"))
        assertEquals(listOf("b", "p", "a"), StockTurbo.order(hits, StudioAspect.PORTRAIT, "Свет идёт от солнца.", setOf("pexels:a")).map { it.id })
    }

    @Test
    fun catalogsByKind() {
        val all = setOf(StudioStock.PEXELS, StudioStock.PIXABAY, StockTurbo.COMMONS_FREE)
        assertEquals(listOf("pexels" to false, "pixabay" to false, "commons" to false), StockTurbo.plan(StockTurbo.VIDEO, all))
        assertEquals(listOf("openverse" to true), StockTurbo.plan(StockTurbo.PHOTO, setOf(StockTurbo.COMMONS_FREE)))
        assertEquals(6, StockTurbo.plan(StockTurbo.ANY, all).size)
        // the catalogs without a key are the last to be asked
        assertEquals(listOf(4, 2), StockTurbo.rounds(StockTurbo.plan(StockTurbo.ANY, all)).map { it.size })
        assertEquals(1, StockTurbo.rounds(StockTurbo.plan(StockTurbo.VIDEO, setOf(StockTurbo.COMMONS_FREE))).size)
    }

    @Test
    fun fragmentsReachTheStudio() {
        val frags = listOf(
            StockFrag("Небо синее из-за рассеяния света.", "blue sky", clip("a"), "/f/a.mp4"),
            StockFrag("А закат красный, потому что путь длиннее.", "sunset")
        )
        assertEquals(frags, StockTurbo.fromJson(StockTurbo.toJson(frags)))
        val sc = StockTurbo.script("", frags)
        val back = StockTurbo.attach(Studio.parseText(Studio.toText(sc)), Studio.parseScript(Studio.toJson(sc))) { true }
        assertEquals(sc.scenes, back.scenes)
        assertTrue(back.scenes[0].credit.contains("Ann"))
        // the scene without a file and the one whose file is gone are left for the search of the Studio
        assertEquals(listOf(1), StudioDirector.needBroll(back))
        val gone = StockTurbo.attach(Studio.parseText(Studio.toText(sc)), sc) { false }
        assertEquals(listOf(0, 1), StudioDirector.needBroll(gone))
        // an edited scene no longer matches its file
        val edited = StockTurbo.attach(Studio.parseText("Совсем другой текст."), sc) { true }
        assertEquals("", edited.scenes[0].media)
    }
}
