/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** The author's ending is said in the language of the script, and every section reads its text through [ChunkReader]. */
class EndingTest {
    private val sub = "Подписывайтесь на канал!"
    private val tt = listOf("Бүген без яңа машина турында сөйләшәбез.", "Аның бәясе һәркемне гаҗәпләндерәчәк.")

    private class Memory : EndingMemory {
        val m = HashMap<Pair<String, String>, String>()
        override fun get(text: String, lang: String) = m[text to lang]
        override fun put(text: String, lang: String, said: String) { m[text to lang] = said }
        override fun all(text: String) = m.filterKeys { it.first == text }.values.toList()
    }

    private class Ask(val answer: String?) : AiAsk {
        val prompts = mutableListOf<String>()
        override fun <T : Any> json(q: JsonAsk<T>): T {
            prompts += q.prompt
            return q.parse(answer ?: throw LlmException("limit", code = 429)) ?: throw LlmException(q.failed)
        }
    }

    private fun said(text: String, lang: String, ai: AiAsk, m: Memory = Memory()) = Endings.inLang(text, lang, ai, m, { Endings.PROMPT }) {}

    @Test
    fun anEndingInAnotherLanguageIsTranslatedOnce() {
        val m = Memory()
        val ai = Ask("{\"text\":\"Каналга язылыгыз!\"}")
        assertEquals("Каналга язылыгыз!", said("  $sub ", "tt", ai, m))
        assertTrue(ai.prompts.single().let { "татарский" in it && sub in it })
        assertEquals("Каналга язылыгыз!", said(sub, "tt", ai, m))
        assertEquals(1, ai.prompts.size)
    }

    @Test
    fun theSameLanguageOrNoAnswerLeavesTheWordsOfTheAuthor() {
        val ai = Ask("{\"text\":\"нет\"}")
        assertEquals(sub, said(sub, "ru", ai))
        assertEquals(sub, said(sub, "", ai))
        assertEquals("", said(" ", "tt", ai))
        assertTrue(ai.prompts.isEmpty())
        assertEquals(sub, said(sub, "tt", Ask(null)))
        // an answer in Russian letters is no English
        assertEquals(sub, said(sub, "en", Ask("{\"text\":\"Подпишитесь на этот канал\"}")))
        assertNull(Endings.parse("{\"text\":\"\"}", sub, "tt"))
    }

    @Test
    fun theEndingIsFoundByItsWordsOrItsTranslation() {
        val m = Memory().apply { put(sub, "tt", "Каналга язылыгыз!") }
        val x = Endings.find(tt + "Каналга язылыгыз!", sub, "", "", m)!!
        assertEquals(2, x.at)
        assertEquals("tt", x.lang)
        assertEquals("tt", Endings.find(tt + sub, sub, "", "", m)!!.lang)
        assertNull(Endings.find(tt, sub, "", "", m))
        assertNull(Endings.find(tt, "", "", "", m))
        // German in the "auto" mode cannot be told from English: the language is not named by a guess
        val de = listOf("Heute sprechen wir über ein neues Auto.")
        assertEquals("", Endings.langOf(de, "", ""))
        assertEquals("de", Endings.langOf(de, "de", ""))
        assertEquals("de", Endings.langOf(de, "", "de"))
        // the setting is "auto", but the text came out in Tatar
        assertEquals("tt", Endings.langOf(tt, "ru", ""))
        assertEquals("ky", Endings.langOf(listOf("Бүгүн жаңы унаа жөнүндө сүйлөшөбүз"), "ky", ""))
    }

    @Test
    fun theVoiceIsToldTheLanguageOfTheEndingOnlyWhereItIs() {
        val c = listOf(GeminiVoice.Chunk("Kore", listOf(0, 1)), GeminiVoice.Chunk("Kore", listOf(2)))
        val s = VoiceScript(tt + sub, "tt", "Прочитай по-татарски, бодро:\n", listOf("cheerful"), EndingLine(2, "tt"))
        assertEquals("Прочитай по-татарски, бодро:\n", s.note(c[0]))
        assertEquals("Прочитай по-татарски, бодро. Последнюю фразу произнеси по-татарски, на языке всего сценария", s.note(c[1]))
        assertEquals("cheerful", s.marks(c[0]))
        assertTrue(s.text(c[0]).startsWith("[cheerful] "))
        assertFalse("[" in s.bare(c[0]))
        // without wishes of the author the language is told all the same
        assertEquals("Последнюю фразу произнеси по-русски, на языке всего сценария", Endings.direction("", "ru"))
        assertTrue("на том же языке, что и весь сценарий" in Endings.direction("", ""))
        assertTrue("на языке: хинди" in Endings.direction("", "hi"))
    }

    private class Fake(val answers: List<() -> VoiceSound>) : Speaker {
        val notes = mutableListOf<String>()
        override fun read(text: String, voice: String, note: String): VoiceSound = answers[notes.size].also { notes += note }()
    }

    private fun sound(noted: Boolean, ms: Int = 2000) = VoiceSound(ShortArray(ms), 1000, "m", "", noted)
    private val one = GeminiVoice.Chunk("Kore", listOf(0))
    private fun reader(f: Fake, heard: String?) = ChunkReader(f, VoiceScript(listOf(sub), "ru", "", ending = EndingLine(0, "ru")), sync = false) { _, _ -> heard?.let { VoiceEar.Heard(it, "ear") } }

    private fun file(block: (File) -> Unit) {
        val f = File.createTempFile("lumen", ".wav").also { it.delete() }
        try { block(f) } finally { f.delete() }
    }

    @Test
    fun directionsReadAloudAreAskedForOnceMoreWithoutThem() = file { f ->
        val bad = Fake(listOf({ sound(true) }, { sound(false) }))
        val r = reader(bad, "Последнюю фразу произнеси по-русски. $sub").read(one, f)
        assertTrue(r.bare)
        assertEquals("", bad.notes.last())
        assertTrue("по-русски" in bad.notes.first())
        // kept on disk: no third request
        assertTrue(reader(bad, null).read(one, f).kept)
        assertEquals(2, bad.notes.size)
    }

    @Test
    fun aCleanReadingAndASilentAnswer() {
        file { f ->
            val ok = Fake(listOf({ sound(true) }))
            assertFalse(reader(ok, sub).read(one, f).bare)
        }
        file { f ->
            // the model that takes no directions got none: nobody has to listen
            val lite = Fake(listOf({ sound(false) }))
            assertNull(reader(lite, "что угодно").read(one, f).heard)
        }
        file { f ->
            val mute = Fake(listOf({ throw LlmException("no audio", code = GeminiVoice.NO_AUDIO) }, { sound(false) }))
            assertTrue(reader(mute, sub).read(one, f).bare)
        }
        file { f ->
            val limit = Fake(listOf({ throw LlmException("limit", code = 429) }))
            try { reader(limit, sub).read(one, f); fail() } catch (e: LlmException) { assertEquals(429, e.code) }
            assertFalse(f.exists())
        }
    }
}
