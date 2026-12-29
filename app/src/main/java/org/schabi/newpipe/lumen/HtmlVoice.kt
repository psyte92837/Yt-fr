/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import java.io.File
import kotlin.math.max
import kotlin.math.min

/** The voice-over of an HTML5 video: made by Gemini, recorded or taken from a file — sound and the times of the words. */
object HtmlVoice {
    class Take(val pcm: ShortArray, val rate: Int, val words: List<SWord>) {
        val ms: Long get() = Studio.durationMs(pcm.size, rate)
    }

    fun writeWav(f: File, pcm: ShortArray, rate: Int) {
        val data = java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        data.asShortBuffer().put(pcm)
        f.parentFile?.mkdirs()
        f.outputStream().use {
            it.write(Studio.wavHeader(pcm.size * 2, rate))
            it.write(data.array())
        }
    }

    /** Without the silence before the first and after the last word. Pure, tested. */
    fun trim(take: Take, speech: List<Span>): Take {
        if (speech.isEmpty()) return take
        val a = max(0L, speech.first().startMs - 150)
        val b = min(take.ms, speech.last().endMs + 350)
        val from = (a * take.rate / 1000).toInt().coerceIn(0, take.pcm.size)
        val to = (b * take.rate / 1000).toInt().coerceIn(from, take.pcm.size)
        val len = b - a
        return Take(take.pcm.copyOfRange(from, to), take.rate,
            take.words.map { w -> val s = (w.startMs - a).coerceIn(0, max(0, len - 1)); SWord(w.text, s, (w.endMs - a).coerceIn(s + 1, max(s + 1, len))) })
    }

    /** A recording of [says]: times by the teleprompter [log], or by the pauses of the speech without it (worker thread). */
    fun recorded(says: List<String>, pcm: ShortArray, rate: Int, log: List<PromptMark>): Take {
        val tokens = says.flatMap { Studio.tokens(it) }
        val speech = Studio.speechSpans(pcm, rate)
        if (speech.isEmpty()) error(t("В записи не слышно речи", "No speech is heard in the recording"))
        val words = StudioPrompter.words(tokens, log, speech, Studio.durationMs(pcm.size, rate))
            .ifEmpty { GeminiVoice.words(says, GeminiVoice.Chunk("", says.indices.toList()), pcm, rate).flatten() }
        return trim(Take(Studio.normalize(pcm), rate, words), speech)
    }

    /**
     * Sound and words of every scene of a chunk: cut in the middle of the silence between the scenes. The outer ends keep
     * a little air only. Pure, tested.
     */
    fun cut(pcm: ShortArray, rate: Int, scenes: List<List<SWord>>): List<Take> {
        val ms = Studio.durationMs(pcm.size, rate)
        val said = scenes.filter { it.isNotEmpty() }
        if (said.isEmpty()) return scenes.map { Take(ShortArray(0), rate, emptyList()) }
        fun at(t: Long) = (t * rate / 1000).toInt().coerceIn(0, pcm.size)
        var k = 0
        return scenes.map { w ->
            if (w.isEmpty()) return@map Take(ShortArray(0), rate, emptyList())
            val a = if (k == 0) max(0L, w.first().startMs - 150) else (said[k - 1].last().endMs + w.first().startMs) / 2
            val b = if (k == said.lastIndex) min(ms, w.last().endMs + 350) else (w.last().endMs + said[k + 1].first().startMs) / 2
            k++
            Take(pcm.copyOfRange(at(a), max(at(a), at(b))), rate, w.map { it.copy(startMs = max(0, it.startMs - a), endMs = max(1, it.endMs - a)) })
        }
    }

    /**
     * Gemini reads [says], paragraph i in [voices] i with the intonation [marks] i; lines of one voice go in one request.
     * Chunks already voiced come from [cache], so a repeat costs no requests (worker thread).
     */
    fun gemini(says: List<String>, voices: List<String>, marks: List<String>, model: String, order: List<String>, note: String, lang: String,
               cache: File, log: (String) -> Unit = {}, progress: (String) -> Unit): Take {
        val said = says.mapIndexed { i, s -> VoiceCast.marked(VoiceSync.said(s, lang), marks.getOrElse(i) { "" }) }
        val chunks = VoiceCast.chunks(says, voices)
        if (chunks.isEmpty()) error(t("Нет текста озвучки", "There is no voice-over text"))
        cache.mkdirs()
        cache.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 7 * 86_400_000L }?.forEach { it.delete() }
        val done = arrayOfNulls<Take>(says.size)
        var rate = 24_000
        val models = order.joinToString(",").ifEmpty { model }
        // nothing that must not be spoken goes with the text once more: neither the directions nor the marks
        val plain = says.map { VoiceSync.said(it, lang) }
        chunks.forEachIndexed { k, c ->
            BgTasks.checkpoint()
            progress(t("Gemini озвучивает ${k + 1}/${chunks.size}…", "Gemini is voicing ${k + 1}/${chunks.size}…"))
            val text = GeminiVoice.text(said, c)
            val f = File(cache, "html2" + StudioTtsCache.key("$models\n$note\n$text", TtsOptions(c.voice)) + ".wav")
            fun ask(style: String, s: String = text) = GeminiVoice.audio(Llm.speech(s, c.voice, model, style, "studio_html_voice", "studio", careful = true, order = order))
            fun sync(a: Pair<ShortArray, Int>) = VoiceSync.chunk(says, c, a.first, a.second, lang, note)
            var got = f.takeIf { it.length() > 44 }?.let { Studio.readWav(it.readBytes()) }
            if (got != null) log("voice ${k + 1}/${chunks.size}: ${c.voice}, made before") else {
                val t0 = System.currentTimeMillis()
                val bare = GeminiVoice.text(plain, c)
                val how = c.scenes.mapNotNull { marks.getOrNull(it)?.let(VoiceCast::mark)?.ifEmpty { null } }.distinct().joinToString(", ")
                val told = note.isNotEmpty() || how.isNotEmpty()
                log("voice ${k + 1}/${chunks.size}: ${c.voice} · ${c.scenes.size} lines · $lang · directions «$note» · intonations «$how»")
                got = try { ask(note) } catch (e: LlmException) {
                    if (e.code != GeminiVoice.NO_AUDIO || !told) throw e
                    log("no sound with the directions, once more without them: ${e.message}")
                    ask("", bare)
                }
                if (told) {
                    progress(t("Проверяю озвучку на слух…", "Listening to the voice…"))
                    // directions read before the text are cut off; what is left is listened to
                    val clean = sync(got)?.pcm ?: got.first
                    val long = Studio.durationMs(clean.size, got.second) > bare.length * 200L + 3000
                    val ear = if (long) null else heard(clean, got.second)
                    log(if (long) "too long for its text" else "heard: " + (ear?.replace(Regex("\\s+"), " ")?.take(300) ?: "nobody could listen"))
                    if (long || ear != null && leaked(ear, note, how, bare)) {
                        log("⚠ the directions were read aloud, once more without them")
                        got = ask("", bare)
                    }
                }
                writeWav(f, got.first, got.second)
                log("${Llm.speechUsed} · ${Studio.durationMs(got.first.size, got.second)} ms of speech · took ${(System.currentTimeMillis() - t0) / 1000} s")
            }
            if (k == 0) rate = got.second
            var pcm = if (got.second == rate) got.first else Studio.resample(got.first, got.second, rate)
            val s = sync(pcm to rate)
            if (s != null) pcm = s.pcm
            log(if (s == null) "words placed by the pauses" else "words found in the voice" + if (s.lead > 0) ", ${s.lead} ms of directions cut off" else "")
            cut(pcm, rate, s?.scenes ?: GeminiVoice.words(says, c, pcm, rate)).forEachIndexed { i, x -> done[c.scenes[i]] = x }
        }
        val takes = done.filterNotNull().filter { it.pcm.isNotEmpty() }
        if (takes.isEmpty()) error(t("Gemini не вернул речь. Попробуйте другой голос.", "Gemini returned no speech. Try another voice."))
        val words = mutableListOf<SWord>()
        var len = 0
        takes.forEach { x ->
            val shift = Studio.durationMs(len, rate)
            x.words.forEach { words += it.copy(startMs = it.startMs + shift, endMs = it.endMs + shift) }
            len += x.pcm.size
        }
        return Take(Studio.concat(takes.map { it.pcm }), rate, words)
    }

    /** What is said in the first seconds of [pcm]; null — nobody could listen (worker thread). */
    private fun heard(pcm: ShortArray, rate: Int): String? {
        val head = Studio.resample(pcm.copyOf(min(pcm.size, rate * 40)), rate, 16_000)
        val b = java.nio.ByteBuffer.allocate(head.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(head)
        val sound = android.util.Base64.encodeToString(Studio.wavHeader(head.size * 2, 16_000) + b.array(), android.util.Base64.NO_WRAP)
        for (m in listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite")) try {
            return Llm.complete(Provider.GEMINI, m, "You transcribe speech exactly. Answer with the plain text only.",
                "Write down every word you hear from the very beginning, each in the language it is spoken in (it may change on the way). Do not translate, do not describe sounds.",
                maxTokens = 2048, task = "studio_html_check", pid = "studio", image = sound, imageMime = "audio/wav").text
        } catch (e: Exception) {
            if (e is java.util.concurrent.CancellationException) throw e
            L.w("studio", "html5 voice not checked by $m: ${e.message?.take(120)}")
        }
        return null
    }

    private val ASIDE = Regex("[\\[(][^\\])]*[\\])]")
    private val LATIN = Regex("[A-Za-z]{3,}")

    /** The directions [note] or the English [marks] are heard in [transcript] of [text]. Pure, tested. */
    fun leaked(transcript: String, note: String, marks: String, text: String): Boolean {
        // "[laughs]" is a note of the one who listened
        val said = ASIDE.replace(transcript, " ")
        if (GeminiVoice.leaked(said, "$note $marks", text)) return true
        fun latin(s: String) = LATIN.findAll(s).map { it.value.lowercase() }.toList()
        // two English words in a text that has none
        return latin(text).isEmpty() && VoiceLangs.fits(text, "ru") && latin(said).size >= 2
    }

    /** Roles and intonations of [says]; a hero of [known] keeps the voice of the series (worker thread). */
    fun roles(says: List<String>, o: CastOpt, narrator: String, known: List<CastRole>, about: String, key: String): CutsCast {
        val prov = AiTasks.requireProvider()
        val cast = if (known.isEmpty()) "" else "\nРоли этой серии уже известны, имена не меняй: " + known.joinToString("; ") { it.name + if (it.about.isBlank()) "" else " — " + it.about }
        val text = VoiceCast.givePrompt(Prompts.get("voice_cast"), says, o, about + cast) + "\n\nОтвет — строго JSON по схеме: " + VoiceCast.giveSchema(o)
        val g = LlmJson.call(prov, prov.smartModel, VoiceCast.SYSTEM, text, "voice_cast", "studio", 12_000, { VoiceCast.given(it, says.size, o) }, fullRetries = 2).value
        return CutsCast(key, keep(VoiceCast.voiced(g.roles, o, narrator), known), g.who, g.say)
    }

    /** [known] heroes of the series and the new ones of [c]. */
    fun withNew(known: List<CastRole>, c: CutsCast?): List<CastRole> = known + c?.roles.orEmpty().filter { VoiceCast.roleOf(known, it.name) == null }

    /** [known] heroes with the voices chosen by hand in [now]. */
    fun withVoices(known: List<CastRole>, now: List<CastRole>): List<CastRole> = known.map { r -> VoiceCast.roleOf(now, r.name)?.let { r.copy(voice = it.voice) } ?: r }

    /** [roles] with the voices of [known] heroes; a new hero does not take a voice of a known one. Pure, tested. */
    fun keep(roles: List<CastRole>, known: List<CastRole>): List<CastRole> {
        val out = roles.map { r -> VoiceCast.roleOf(known, r.name)?.takeIf { it.voice.isNotBlank() }?.let { r.copy(voice = it.voice) } }
        val used = out.mapNotNull { it?.voice }.toMutableSet()
        return roles.mapIndexed { i, r ->
            out[i] ?: if (used.add(r.voice)) r else {
                val v = GeminiVoice.VOICES.firstOrNull { it.name !in used && (r.gender.isEmpty() || it.female == (r.gender == "f")) }?.name ?: r.voice
                used += v
                r.copy(voice = v)
            }
        }
    }
}
