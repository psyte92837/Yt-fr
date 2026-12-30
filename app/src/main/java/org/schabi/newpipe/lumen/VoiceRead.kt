/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import java.io.File

/** A voiced text. [model] and [key] — what read it ("" — unknown), [noted] — the directions really went with it. */
class VoiceSound(val pcm: ShortArray, val rate: Int, val model: String = "", val key: String = "", val noted: Boolean = false) {
    val ms: Long get() = Studio.durationMs(pcm.size, rate)
}

/** What a voice says about itself before it is chosen. */
fun voiceSample(name: String, lang: String): String =
    if (lang == "ru") "Привет! Я $name. Так будет звучать ваш ролик." else "Hi! I'm $name. This is how your video will sound."

/** A service that reads a text aloud (worker thread). */
interface Speaker {
    /** [note] — directions for the narrator, "" — none; a service that has no place for them leaves them out. */
    fun read(text: String, voice: String, note: String): VoiceSound
}

/** Gemini by the author's [order] of models, or by [model] without one. */
class GeminiSpeaker(
    private val model: String,
    private val order: List<String>,
    private val task: String,
    private val pid: String = "",
    private val onModel: (String) -> Unit = {}
) : Speaker {
    override fun read(text: String, voice: String, note: String): VoiceSound {
        val (pcm, rate) = GeminiVoice.audio(Llm.speech(text, voice, model, note, task, pid, careful = true, order = order, onModel = onModel))
        val used = Llm.speechUsed
        return VoiceSound(pcm, rate, used, GeminiPool.used, note.isNotBlank() && GeminiVoice.obeys(used))
    }
}

/** Azure: the tone is a style of the voice in SSML. */
class AzureSpeaker(
    private val region: String, private val voices: List<AzureSpeech.Voice>, private val lang: String,
    private val tone: String, private val degree: Double, private val speed: Int, private val task: String = "studio_tts_azure"
) : Speaker {
    override fun read(text: String, voice: String, note: String): VoiceSound {
        val (pcm, rate) = Studio.readWav(wav(text, voice)) ?: error(t("Azure вернул не WAV", "Azure did not return a WAV"))
        return VoiceSound(pcm, rate)
    }

    fun wav(text: String, voice: String): ByteArray {
        val v = voices.first { it.shortName == voice }
        val style = AzureSpeech.styleFor(tone, v.styles)
        val (r, p) = AzureSpeech.prosody(tone, speed, style != null)
        return Llm.azureSpeech(AzureSpeech.ssml(text, v, lang, style, degree, r, p), region, voice, text.length, task)
    }
}

/**
 * What goes to the voice, built the same way in every section: figures in words where the voice needs it, intonations before
 * the lines, the directions — and for the author's [ending] an explicit order to say it in the language of the script.
 */
class VoiceScript(
    val says: List<String>, val lang: String, private val style: String = "",
    private val marks: List<String> = emptyList(), private val ending: EndingLine? = null
) {
    /** The lines as they are said, without anything that must not be spoken. */
    val plain: List<String> = says.map { VoiceSync.said(it, lang) }
    private val sent = plain.mapIndexed { i, s -> VoiceCast.marked(s, marks.getOrElse(i) { "" }) }

    fun text(c: GeminiVoice.Chunk): String = GeminiVoice.text(sent, c)
    fun bare(c: GeminiVoice.Chunk): String = GeminiVoice.text(plain, c)
    fun hasEnding(c: GeminiVoice.Chunk): Boolean = ending != null && ending.at in c.scenes
    fun note(c: GeminiVoice.Chunk): String = if (ending != null && hasEnding(c)) Endings.direction(style, ending.lang) else style
    fun marks(c: GeminiVoice.Chunk): String = c.scenes.mapNotNull { marks.getOrNull(it)?.let(VoiceCast::mark)?.ifEmpty { null } }.distinct().joinToString(", ")

    /** Name of the cached sound of [c]; [salt] — the models and the style. */
    fun key(salt: String, c: GeminiVoice.Chunk): String =
        StudioTtsCache.key(salt + "\n" + (if (hasEnding(c)) note(c) + "\n" else "") + text(c), TtsOptions(c.voice))
}

/** What a reading tells about itself: the log and the progress line of its section. */
interface VoiceWatch {
    fun listening() {}
    fun info(s: String) {}
    fun warn(s: String) {}
}

/**
 * Reads chunks of a [script] with any [speaker]. Directions read aloud instead of obeyed, or a silent answer to them, are caught
 * here for all sections: the chunk is asked for once more without them. A chunk kept on disk is not asked for again.
 */
class ChunkReader(
    private val speaker: Speaker,
    private val script: VoiceScript,
    private val watch: VoiceWatch = object : VoiceWatch {},
    /** The words are looked for in the sound, so directions said before the text can be cut off. */
    private val sync: Boolean = true,
    private val leaked: (heard: String, note: String, marks: String, text: String) -> Boolean = { h, n, m, x -> GeminiVoice.leaked(h, "$n $m".trim(), x) },
    private val ear: (ShortArray, Int) -> VoiceEar.Heard?
) {
    /** [kept] — taken from the disk; [bare] — read without the directions after all; [heard] — who listened to it. */
    class Read(val sound: VoiceSound, val kept: Boolean = false, val bare: Boolean = false, val heard: VoiceEar.Heard? = null)

    fun read(c: GeminiVoice.Chunk, file: File): Read {
        file.takeIf { it.length() > 44 }?.let { Studio.readWav(it.readBytes()) }?.let { (pcm, rate) -> return Read(VoiceSound(pcm, rate), kept = true) }
        return fresh(c).also { PcmWav.write(file, it.sound.pcm, it.sound.rate) }
    }

    private fun fresh(c: GeminiVoice.Chunk): Read {
        val note = script.note(c)
        val marks = script.marks(c)
        val bare = script.bare(c)
        val told = note.isNotBlank() || marks.isNotEmpty()
        val s = try {
            speaker.read(script.text(c), c.voice, note)
        } catch (e: LlmException) {
            if (e.code != GeminiVoice.NO_AUDIO || !told) throw e
            watch.warn("${e.message}: once more without the directions")
            return Read(speaker.read(bare, c.voice, ""), bare = true)
        }
        // nothing but the text was sent: nothing to be read aloud by mistake
        if (!s.noted && marks.isEmpty()) return Read(s)
        val clean = (if (sync) VoiceSync.chunk(script.says, c, s.pcm, s.rate, script.lang, note) else null)?.pcm ?: s.pcm
        val ms = Studio.durationMs(clean.size, s.rate)
        if (tooLong(ms, bare)) {
            watch.warn("$ms ms for ${bare.length} letters: the directions were probably read aloud, once more without them")
            return Read(speaker.read(bare, c.voice, ""), bare = true)
        }
        watch.listening()
        val heard = ear(clean, s.rate) ?: return Read(s)
        val bad = leaked(heard.text, note, marks, bare)
        watch.info("checked by ear · ${heard.model} · " + (if (bad) "directions heard" else "clean") + " · " + heard.text.replace(Regex("\\s+"), " ").take(2000))
        if (!bad) return Read(s, heard = heard)
        watch.warn("the directions were read aloud, once more without them")
        return Read(speaker.read(bare, c.voice, ""), bare = true, heard = heard)
    }

    companion object {
        /** Speech much longer than its text. */
        fun tooLong(ms: Long, text: String): Boolean = ms > text.length * 200L + 3000
    }
}
