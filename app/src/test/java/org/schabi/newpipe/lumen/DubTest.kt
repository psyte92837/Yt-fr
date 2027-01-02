/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DubTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun messagesAreProtobuf() {
        // field 1 "ab"; field 2 double 1.0 — bytes by the protobuf specification
        assertArrayEquals(hex("0a026162" + "11000000000000f03f"), YaProto.Writer().str(1, "ab").double(2, 1.0).bytes())
        assertArrayEquals(hex("08ac02"), YaProto.Writer().int(1, 300).bytes())
        // numbers of fields above 15 take two bytes: 18 as a bool is 90 01 01
        assertTrue(YaProto.hex(YaProto.translate("u", "", 1.0, "en", "ru", live = true, first = false)).contains("900101"))
        val m = YaProto.parse(YaProto.translate("https://youtu.be/x", "Имя", 61.5, "en", "ru", live = false, first = true))
        assertEquals("https://youtu.be/x", m.str(3))
        assertEquals(1, m.int(5))
        assertEquals("en", m.str(8))
        assertEquals("ru", m.str(14))
        assertEquals("Имя", m.str(19))
        assertFalse(m.has(18))
    }

    @Test(expected = IllegalArgumentException::class)
    fun cutMessageIsRefused() {
        YaProto.parse(hex("0a056162"))
    }

    @Test
    fun soundIsSentInNumberedPieces() {
        val m = YaProto.parse(YaProto.audio("u", "id", "f", 2, 3, byteArrayOf(7, 8)))
        assertEquals("id", m.str(1))
        val part = m.msg(4)!!
        assertEquals(3, part.int(2))
        assertEquals("f", part.str(3))
        assertEquals(2, part.msg(1)!!.int(1))
        assertEquals("\u0007\u0008", part.msg(1)!!.str(2))
    }

    @Test
    fun repeatedQuestionSaysItIsNotTheFirst() {
        // Yandex answers HTTP 400 to a repeated question with field 5 left out
        val again = YaProto.parse(YaProto.translate("u", "", 1.0, "auto", "ru", live = false, first = false))
        assertTrue(again.has(5))
        assertEquals(0, again.int(5))
    }

    @Test
    fun refusalOfOneLanguageIsNotTheEnd() {
        assertEquals(listOf("en", "auto"), Dub.sourcesToTry("en"))
        assertEquals(listOf("auto"), Dub.sourcesToTry(Dub.AUTO))
        assertTrue(YaProto.plainOnly("Доступна только Обычная озвучка"))
        assertFalse(YaProto.plainOnly("Возникла ошибка при переводе, попробуйте позже"))
    }

    @Test
    fun missingSoundIsAnEmptyFile() {
        val m = YaProto.parse(YaProto.noAudio("u", "id", "vid"))
        assertEquals("id", m.str(1))
        assertFalse(m.has(4))
        assertEquals("fallback-empty-audio:video-translation:vid", m.msg(6)!!.str(1))
        assertFalse(m.msg(6)!!.has(2))
    }

    @Test
    fun answersOfTheServer() {
        fun a(status: Int) = YaProto.answer(YaProto.Writer().str(1, "https://a/b.mp3").int(4, status).int(5, 90).str(7, "t").str(9, "m").bool(10, true).bytes())
        assertEquals(
            listOf(YaProto.State.FAILED, YaProto.State.READY, YaProto.State.WAIT, YaProto.State.WAIT, YaProto.State.PART, YaProto.State.NEED_AUDIO, YaProto.State.NEED_LOGIN),
            listOf(0, 1, 2, 3, 5, 6, 7).map { a(it).state })
        assertEquals("https://a/b.mp3", a(1).url)
        assertEquals(90, a(2).seconds)
        assertTrue(a(1).live)
        // an empty item means "ready", no item — nobody translated it
        val plain = YaProto.Writer().raw(1, ByteArray(0)).bytes()
        assertTrue(YaProto.cached(plain, live = false))
        assertFalse(YaProto.cached(plain, live = true))
        assertFalse(YaProto.cached(YaProto.Writer().raw(1, YaProto.Writer().int(1, 2).bytes()).bytes(), live = false))
    }

    @Test
    fun requestsAreSigned() {
        val body = byteArrayOf(1, 2, 3)
        val s = YaProto.sign(body)
        assertTrue(Regex("[0-9a-f]{64}").matches(s))
        val h = YaProto.headers(body, "/p", "U", "secret", "tok")
        assertEquals(s, h["Vtrans-Signature"])
        val t = "U:/p:${YaProto.VERSION}"
        assertEquals(YaProto.sign(t.toByteArray()) + ":" + t, h["Sec-Vtrans-Token"])
        assertEquals("OAuth tok", h["Authorization"])
        assertFalse("Authorization" in YaProto.headers(body, "/p", "U", "secret"))
        assertFalse("Sec-Vtrans-Sk" in YaProto.headers(body, "/p", "U", ""))
        assertTrue(Regex("[0-9A-F]{32}").matches(YaProto.uuid()))
    }

    @Test
    fun base64LikeTheStandardOne() {
        for (n in 0..40) {
            val b = ByteArray(n) { (it * 37 - 90).toByte() }
            assertEquals(java.util.Base64.getEncoder().encodeToString(b), YaProto.base64(b))
            assertEquals(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b), YaProto.base64(b, url = true))
        }
    }

    @Test
    fun signInWithPkce() {
        // the example of RFC 7636, appendix B
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", YaAuth.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val a = YaAuth.Attempt("st", "ver")
        val back = "https://oauth.yandex.ru/verification_code"
        assertEquals("12 3", YaAuth.code(a, "$back?code=12%203&state=st"))
        assertNull(YaAuth.code(a, "$back?code=123&state=other"))
        assertNull(YaAuth.code(a, "$back?error=access_denied&state=st"))
        assertNull(YaAuth.code(a, "https://evil.example/verification_code?code=1&state=st"))
        assertTrue(YaAuth.isYandex("passport.yandex.ru"))
        assertTrue(YaAuth.isYandex("ya.ru"))
        assertFalse(YaAuth.isYandex("notyandex.ru"))
        assertFalse(YaAuth.isYandex("yandex.ru.evil.example"))
    }

    @Test
    fun optionsSurviveAndAreCleaned() {
        val o = Dub.Opt(voice = Dub.VOICE_PLAIN, target = "kk", source = "en", sound = Dub.SOUND_TWO, under = 35, gain = 100, duck = false, quality = 480, proxy = "vot.example.com", burn = true, style = "cine_subs", subY = 0.5f, join = true)
        assertEquals(o, Dub.optOf(Dub.optJson(o)))
        assertEquals(Dub.Opt(), Dub.optOf("rubbish"))
        // two tracks make sense only next to a picture
        assertEquals(Dub.SOUND_OVER, o.copy(video = false).clean().sound)
        assertEquals("vot.example.com", Dub.host(" https://VOT.example.com/path "))
        assertEquals("", Dub.host("not an address"))
    }

    @Test
    fun accountNeverGoesThroughAProxy() {
        assertTrue(Dub.Opt().liveAllowed())
        assertFalse(Dub.Opt(proxy = "vot.example.com").liveAllowed())
        assertFalse(Dub.Opt(target = "en").liveAllowed())
        val s3 = "https://vtrans.s3-private.mds.yandex.net/tts/prod/a.mp3?x=1"
        assertEquals(s3, YaProto.trackUrl(s3, ""))
        assertEquals("https://p.example/video-translation/audio-proxy/a.mp3?x=1", YaProto.trackUrl(s3, "p.example"))
    }

    @Test
    fun languageOfTheSpeech() {
        assertEquals("de", Dub.spoken("de", listOf("en")))
        assertEquals("en", Dub.spoken(Dub.AUTO, listOf("en-US", "en")))
        assertEquals(Dub.AUTO, Dub.spoken(Dub.AUTO, listOf("en", "es")))
        assertEquals(Dub.AUTO, Dub.spoken(Dub.AUTO, emptyList()))
    }

    @Test
    fun waitsBetweenQuestions() {
        assertEquals(15, Dub.pollSeconds(0, 0))
        assertEquals(60, Dub.pollSeconds(0, 50))
        assertEquals(40, Dub.pollSeconds(50, 0))
        assertEquals(60, Dub.pollSeconds(900, 0))
        assertEquals(10, Dub.pollSeconds(3, 0))
    }

    @Test
    fun subtitlesOfTheTarget() {
        fun item(from: String, to: String, url: String) = YaProto.Writer().str(1, from).str(4, to).str(5, url).bytes()
        val b = YaProto.Writer().raw(2, item("en", "kk", "K")).raw(2, item("fr", "ru", "F")).raw(2, item("en", "ru", "R")).bytes()
        assertEquals(false to "R", YaProto.subsAnswer(b, "en", "ru"))
        assertEquals(false to "F", YaProto.subsAnswer(b, "auto", "ru"))
        assertEquals(true to "", YaProto.subsAnswer(YaProto.Writer().bool(1, true).bytes(), "en", "ru"))
        assertEquals(setOf("Vsubs-Signature", "Sec-Vsubs-Sk", "Sec-Vsubs-Token"), YaProto.headers(b, "/p", "U", "s", kind = "Vsubs").keys.filter { "subs" in it }.toSet())
    }

    private fun level(x: FloatArray, from: Int, to: Int) = (from until to).maxOf { kotlin.math.abs(x[it * 2]) }

    @Test
    fun originalSinksUnderTheVoiceAndComesBack() {
        val rate = 1000
        val sec = 6
        val orig = FloatArray(rate * sec * 2) { 0.5f }
        // the voice is a constant far below the original, so the levels are easy to tell
        val voice = FloatArray(rate * sec * 2) { if (it / 2 in rate until 2 * rate) 0.02f else 0f }
        val out = FloatArray(orig.size)
        Dub.Mixer(rate, 0.2f, 1f, duck = true).mix(orig, voice, out, rate * sec)
        assertEquals(0.5f, level(out, 0, 900), 0.001f)
        assertEquals(0.12f, level(out, 1800, 1990), 0.01f)
        assertEquals(0.5f, level(out, 5800, 6000), 0.01f)
        Dub.Mixer(rate, 0.2f, 1f, duck = false).mix(orig, voice, out, rate * sec)
        assertEquals(0.1f, level(out, 0, 900), 0.001f)
        assertEquals(0.1f, level(out, 5800, 6000), 0.001f)
    }

    @Test
    fun loudVoiceNeverClips() {
        val x = FloatArray(200) { 0.9f }
        val out = FloatArray(200)
        Dub.Mixer(1000, 1f, 3f, duck = false).mix(x, x, out, 100)
        assertTrue(out.all { it <= 1f })
    }
}
