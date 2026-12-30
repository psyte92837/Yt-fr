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

class NewsRetellTest {
    private val url = "https://habr.com/ru/news/123456/"
    private val article = "Завод открыли в мае, на нём работают 40 человек. ".repeat(20)
    private val langs = HtmlRetell.Langs("English", "русский")

    @Test
    fun source() {
        assertEquals(url, NewsRetell.source("Новый завод · Хабр\n$url"))
        assertEquals(url, NewsRetell.source("($url)."))
        assertNull(NewsRetell.source("https://youtu.be/N8gHhtN7aM4"))
        assertNull(NewsRetell.source("https://www.instagram.com/reel/abc/"))
        assertNull(NewsRetell.source("короткая фраза"))
        assertNull(NewsRetell.source(null))
        // links inside a pasted article do not replace it
        assertEquals((article + url).trim(), NewsRetell.source(article + url))
        assertEquals(article.take(300).trim(), NewsRetell.source(article.take(300)))
        assertTrue(NewsRetell.isLink(url))
        assertFalse(NewsRetell.isLink(article + url))
        assertEquals("Заголовок", NewsRetell.name("\nЗаголовок\nтекст"))
    }

    @Test
    fun noArticle() {
        assertTrue(NewsRetell.none("«НЕТ СТАТЬИ»."))
        assertTrue(NewsRetell.none("**Нет статьи**"))
        assertFalse(NewsRetell.none("Завод открыт. Нет статьи расходов."))
    }

    @Test
    fun gist() {
        assertTrue(HtmlRetell.newsGist(url, "русский").let { it.contains("открой страницу по ссылке") && it.contains(url) && it.contains(NewsRetell.NONE) && !it.contains("видео") })
        assertTrue(HtmlRetell.newsGist(article).let { it.endsWith(article.trim()) && !it.contains("открой страницу") && it.contains("на языке новости") })
        HtmlRetell.newsTopic("Главное: X", "строго").let { assertTrue(it.contains("Подача (главное): строго") && it.endsWith("Главное: X") && !it.contains("видео")) }
    }

    @Test
    fun animation() {
        val style = HtmlRetell.style("story")
        val b = HtmlRetell.newBrief(style, "", 45, langs, StudioAspect.PORTRAIT, listOf("shock"), news = article)
        assertTrue(b.contains("Перескажи новость ниже") && b.endsWith(article.trim()))
        assertTrue(b.contains("разыгрывают суть новости") && b.contains("цифра из новости"))
        assertFalse(b.contains("Посмотри видео") || b.contains("суть видео"))
        val s = HtmlRetell.storyBrief(listOf("Тим"), style, "", 30, langs, news = article)
        assertTrue(s.contains("Напиши по ней сценарий") && s.contains("Тим") && s.endsWith(article.trim()))
        assertFalse(s.contains("Посмотри видео") || s.contains("суть видео"))
        // a video is asked for as before
        assertTrue(HtmlRetell.newBrief(style, "", 45, langs, StudioAspect.PORTRAIT).let { it.contains("Посмотри видео") && !it.contains("НОВОСТЬ") })
        assertTrue(HtmlRetell.storyBrief(emptyList(), style, "", 30, langs).let { it.contains("Напиши по нему сценарий ролика той же длины") && !it.contains("НОВОСТЬ") })
    }
}
