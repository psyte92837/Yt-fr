/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.json.JSONObject
import java.io.File

/** The author's ending is said in the language of the script, and every section reads its text through [Speaker]. */
class EndingTest {
    private val sub = "Подписывайтесь на канал!"
    private val tt = listOf("Бүген без яңа машина турында сөйләшәбез.", "Аның бәясе һәркемне гаҗәпләндерәчәк.")

    @Test
    fun theEndingComesWithTheScript() {
        assertEquals("", Endings.rule(" "))
        assertTrue(Endings.rule(" $sub\n").let { "«$sub»" in it && Endings.FIELD in it })
        val plain = JSONObject("""{"type":"OBJECT","properties":{"lines":{}},"required":["lines"],"propertyOrdering":["lines"]}""")
        assertFalse(Endings.withField(plain, "").getJSONObject("properties").has("ending"))
        val s = Endings.withField(plain, sub)
        assertTrue(s.getJSONObject("properties").has("ending"))
        assertTrue("ending" in s.getJSONArray("required").toString() && "ending" in s.getJSONArray("propertyOrdering").toString())
        assertEquals("Каналга язылыгыз!", Endings.of("{\"lines\":[],\"ending\":\"Каналга \\n язылыгыз!\"}"))
        assertEquals("", Endings.of("{\"lines\":[]}"))
        assertEquals("", Endings.of("not a JSON"))
    }

    @Test
    fun aUselessEndingLeavesTheWordsOfTheAuthor() {
        assertEquals("Каналга язылыгыз!", Endings.said(" $sub ", "Каналга язылыгыз!", "tt"))
        // already in the language of the script: not a word is touched
        assertEquals(sub, Endings.said(sub, "Подпишитесь!", "ru"))
        assertEquals(sub, Endings.said(sub, "", "tt"))
        assertEquals(sub, Endings.said(sub, "Подпишитесь на этот канал", "en"))
        assertEquals(sub, Endings.said(sub, "Каналга язылыгыз! ".repeat(20), "tt"))
        assertEquals("", Endings.said("", "Каналга язылыгыз!", "tt"))
        // the language is not named, but the AI knew it
        assertEquals("Abonniert den Kanal!", Endings.said(sub, "Abonniert den Kanal!", ""))
    }

    @Test
    fun theEndingIsFoundByBothItsWordings() {
        val x = Endings.line(tt + "Каналга язылыгыз!", "", "", sub, "Каналга язылыгыз!")!!
        assertEquals(2, x.at)
        assertEquals("tt", x.lang)
        assertEquals("tt", Endings.line(tt + sub, "", "", sub, "")!!.lang)
        assertNull(Endings.find(tt, sub, ""))
        assertNull(Endings.find(emptyList(), sub))
        // German in the "auto" mode cannot be told from English: the language is not named by a guess
        val de = listOf("Heute sprechen wir über ein neues Auto.")
        assertEquals("", VoiceLangs.script(de, "", ""))
        assertEquals("de", VoiceLangs.script(de, "de", ""))
        assertEquals("de", VoiceLangs.script(de, "", "de"))
        // the setting is "auto", but the text came out in Tatar
        assertEquals("tt", VoiceLangs.script(tt, "ru", ""))
        assertEquals("ky", VoiceLangs.script(listOf("Бүгүн жаңы унаа жөнүндө сүйлөшөбүз"), "ky", ""))
    }

    @Test
    fun theVoiceGetsTheEndingMarkedOnlyWhereItIsAndOnlyIfItUnderstands() {
        val s = VoiceScript(tt + sub, "tt", "Прочитай по-татарски, бодро:\n", listOf("cheerful"), EndingLine(2, "tt"))
        val a = s.part(GeminiVoice.Chunk("Kore", listOf(0, 1)))
        val b = s.part(GeminiVoice.Chunk("Kore", listOf(1, 2)))
        val gemini = VoiceCan(directions = true, marks = true)
        assertEquals("Прочитай по-татарски, бодро:\n", ScriptFormat.note(a))
        assertEquals("Прочитай по-татарски, бодро. Текст внутри <ending> произнеси по-татарски, на языке всего сценария", ScriptFormat.note(b))
        assertEquals("cheerful", ScriptFormat.marks(a))
        assertTrue("<speak>\n[cheerful] " in ScriptFormat.write(a, gemini))
        assertTrue(ScriptFormat.write(b, gemini).endsWith("\n\n<ending>$sub</ending>\n</speak>"))
        // Lite reads tags and directions aloud, Edge and Azure take nothing but the words
        assertEquals(tt[1] + "\n\n" + sub, ScriptFormat.write(b, VoiceCan(marks = true)))
        assertEquals(tt.joinToString("\n\n"), ScriptFormat.write(a, VoiceCan()))
        assertEquals(b.text, ScriptFormat.write(b.bare(), gemini))
        // without wishes of the author the language is told all the same
        fun note(lang: String) = ScriptFormat.note(VoicePart("Kore", listOf(sub), ending = EndingLine(0, lang)))
        assertEquals("Текст внутри <ending> произнеси по-русски, на языке всего сценария", note("ru"))
        assertTrue("на том же языке, что и весь сценарий" in note(""))
        assertTrue("на языке: хинди" in note("hi"))
        assertTrue(ScriptFormat.key(b, "x") != ScriptFormat.key(VoicePart("Kore", b.lines, b.marks, b.style), "x"))
        assertTrue(ScriptFormat.tagSaid("Каналга. Ending, каналга язылыгыз", b))
        assertFalse(ScriptFormat.tagSaid("Каналга язылыгыз", b))
    }

    private class Fake(override val can: VoiceCan, val answers: List<() -> VoiceSound>) : Speaker {
        val asked = mutableListOf<VoicePart>()
        override fun read(p: VoicePart): VoiceSound = answers[asked.size].also { asked += p }()
    }

    private fun gemini(vararg a: () -> VoiceSound) = Fake(VoiceCan(directions = true, marks = true), a.toList())
    private fun sound(noted: Boolean, ms: Int = 2000, words: List<SWord> = emptyList()) = VoiceSound(ShortArray(ms), 1000, "m", "", noted, words)
    private val one = VoicePart("Kore", listOf(sub), ending = EndingLine(0, "ru"))
    private fun checked(f: Speaker, heard: String?) = CheckedSpeaker(f, sync = false) { _, _ -> heard?.let { VoiceEar.Heard(it, "ear") } }

    private fun file(block: (File) -> Unit) {
        val f = File.createTempFile("lumen", ".wav").also { it.delete() }
        try { block(f) } finally { f.delete() }
    }

    @Test
    fun directionsReadAloudAreAskedForOnceMoreWithoutThem() = file { f ->
        val bad = gemini({ sound(true) }, { sound(false) })
        val r = CachedSpeaker(checked(bad, "Текст внутри произнеси по-русски. $sub")) { f }.read(one)
        assertTrue(r.bare)
        assertNotNull(bad.asked.first().ending)
        assertNull(bad.asked.last().ending)
        // kept on disk: no third request
        assertTrue(CachedSpeaker(checked(bad, null)) { f }.read(one).kept)
        assertEquals(2, bad.asked.size)
        // the tag alone read aloud is caught too
        assertTrue(checked(gemini({ sound(true) }, { sound(false) }), "Ending. $sub").read(one).bare)
        // a sound much longer than its text needs no ear
        assertTrue(checked(gemini({ sound(true, 60_000) }, { sound(false) }), null).read(one).bare)
    }

    @Test
    fun aCleanReadingAndASilentAnswer() {
        assertFalse(checked(gemini({ sound(true) }), sub).read(one).bare)
        // the model that takes no directions got none: nobody has to listen
        assertNull(checked(gemini({ sound(false) }), "что угодно").read(one).heard)
        assertTrue(checked(gemini({ throw LlmException("no audio", code = GeminiVoice.NO_AUDIO) }, { sound(false) }), sub).read(one).bare)
        // a voice that says it takes no directions is not checked at all
        assertNull(checked(Fake(VoiceCan(), listOf({ sound(true) })), "что угодно").read(one).heard)
        file { f ->
            val limit = gemini({ throw LlmException("limit", code = 429) })
            try { CachedSpeaker(checked(limit, sub)) { f }.read(one); fail() } catch (e: LlmException) { assertEquals(429, e.code) }
            assertFalse(f.exists())
        }
    }

    @Test
    fun theTimesOfTheWordsAreKeptWithTheSound() = file { f ->
        val words = listOf(SWord("Привет", 0, 400))
        val edge = Fake(VoiceCan(times = true), listOf({ sound(false, words = words) }, { sound(false, words = words) }))
        val v = CachedSpeaker(edge) { f }
        val times = File(f.path.removeSuffix(".wav") + ".words.json")
        try {
            assertFalse(v.read(one).kept)
            assertTrue(v.read(one).let { it.kept && it.words == words })
            // a sound without its times is of no use for the subtitles
            times.delete()
            assertFalse(v.read(one).kept)
        } finally { times.delete() }
    }
}
