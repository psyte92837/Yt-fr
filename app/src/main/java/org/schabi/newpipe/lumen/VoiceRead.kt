/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import java.io.File
import java.util.concurrent.CancellationException

/**
 * A voiced part. [model] and [key] — what read it ("" — unknown), [noted] — the directions really went with it,
 * [words] — their times when the voice tells them ([VoiceCan.times]).
 */
class VoiceSound(
    val pcm: ShortArray, val rate: Int, val model: String = "", val key: String = "", val noted: Boolean = false, val words: List<SWord> = emptyList(),
    /** Taken from the disk. */
    val kept: Boolean = false,
    /** Read without the directions after all. */
    val bare: Boolean = false,
    /** Who listened to it. */
    val heard: VoiceEar.Heard? = null
) {
    val ms: Long get() = Studio.durationMs(pcm.size, rate)
    fun checked(bare: Boolean, heard: VoiceEar.Heard? = null) = VoiceSound(pcm, rate, model, key, noted, words, kept, bare, heard)
}

/** What a voice says about itself before it is chosen. */
fun voiceSample(name: String, lang: String): String =
    if (lang == "ru") "Привет! Я $name. Так будет звучать ваш ролик." else "Hi! I'm $name. This is how your video will sound."

/** Reads a text aloud (worker thread). [can] says beforehand which wishes of a part it follows; the others are left out. */
interface Speaker {
    val can: VoiceCan
    fun read(p: VoicePart): VoiceSound
}

// ---------- services ----------

/** Gemini by the author's [order] of models, or by [model] without one. */
class GeminiSpeaker(
    private val model: String,
    private val order: List<String>,
    private val task: String,
    private val pid: String = "",
    private val onModel: (String) -> Unit = {}
) : Speaker {
    override val can = VoiceCan(directions = GeminiVoice.chain(model, order, true).any(GeminiVoice::obeys), marks = true)

    override fun read(p: VoicePart): VoiceSound {
        val noted = ScriptFormat.note(p).isNotBlank()
        // every model of the chain gets the text in the form it understands
        val (pcm, rate) = GeminiVoice.audio(Llm.speech({ m -> ScriptFormat.write(p, VoiceCan(GeminiVoice.obeys(m), marks = true)) }, noted, p.voice, model, task, pid, order, onModel))
        val used = Llm.speechUsed
        return VoiceSound(pcm, rate, used, GeminiPool.used, noted && GeminiVoice.obeys(used))
    }
}

/** Azure: the tone is a style of the voice in SSML, the language comes with the voice. */
class AzureSpeaker(
    private val region: String, private val voices: List<AzureSpeech.Voice>, private val lang: String,
    private val tone: String, private val degree: Double, private val speed: Int, private val task: String = "studio_tts_azure"
) : Speaker {
    override val can = VoiceCan()

    override fun read(p: VoicePart): VoiceSound {
        val (pcm, rate) = Studio.readWav(wav(ScriptFormat.write(p, can), p.voice)) ?: error(t("Azure вернул не WAV", "Azure did not return a WAV"))
        return VoiceSound(pcm, rate)
    }

    fun wav(text: String, voice: String): ByteArray {
        val v = voices.first { it.shortName == voice }
        val style = AzureSpeech.styleFor(tone, v.styles)
        val (r, p) = AzureSpeech.prosody(tone, speed, style != null)
        return Llm.azureSpeech(AzureSpeech.ssml(text, v, lang, style, degree, r, p), region, voice, text.length, task)
    }
}

/** The free voices of Microsoft Edge with the speed and pitch of [o]: no directions, but the time of every word. [dir] — for the MP3 pieces. */
class EdgeSpeaker(private val o: TtsOptions, private val dir: File, private val cancelled: () -> Boolean) : Speaker {
    override val can = VoiceCan(times = true)

    override fun read(p: VoicePart): VoiceSound {
        val text = ScriptFormat.write(p, can)
        val pieces = EdgeTts.synthesizeWords(text, o.copy(voice = p.voice), cancelled) ?: throw CancellationException()
        val pcm = mutableListOf<ShortArray>()
        val words = mutableListOf<SWord>()
        var rate = 0
        var len = 0
        for ((mp3, ws) in pieces) {
            val f = File.createTempFile("dec_", ".mp3", dir)
            val d = try { f.writeBytes(mp3); StudioAudio.decode(f) } finally { f.delete() }
            if (rate == 0) rate = d.rate
            val shift = Studio.durationMs(len, rate)
            words += ws.map { it.copy(startMs = it.startMs + shift, endMs = it.endMs + shift) }
            pcm += if (d.rate == rate) d.data else Studio.resample(d.data, d.rate, rate)
            len += pcm.last().size
        }
        // Edge drops the punctuation
        return VoiceSound(Studio.concat(pcm), rate, words = Studio.dress(words, Studio.tokens(text)))
    }
}

// ---------- what is put around any of them ----------

/** A part kept on the disk as [file] is not asked for again. */
class CachedSpeaker(private val of: Speaker, private val file: (VoicePart) -> File) : Speaker {
    override val can get() = of.can

    override fun read(p: VoicePart): VoiceSound {
        val f = file(p)
        val times = File(f.path.removeSuffix(".wav") + ".words.json")
        val words = if (!can.times) emptyList() else times.takeIf { it.exists() }?.let { StudioTtsCache.parseWords(it.readText()) }
        if (words != null && f.length() > 44) Studio.readWav(f.readBytes())?.let { (pcm, rate) -> return VoiceSound(pcm, rate, words = words, kept = true) }
        return of.read(p).also {
            if (can.times) times.writeText(StudioTtsCache.wordsJson(it.words))
            // whole or not at all: scenes are voiced side by side, and a stopped writing must not pass for a voice
            f.parentFile?.mkdirs()
            val tmp = File.createTempFile("voice", ".tmp", f.parentFile)
            PcmWav.write(tmp, it.pcm, it.rate)
            f.takeOver(tmp)
        }
    }
}

/** What a reading tells about itself: the log and the progress line of its section. */
interface VoiceWatch {
    fun listening() {}
    fun info(s: String) {}
    fun warn(s: String) {}
}

/** Directions read aloud instead of obeyed, or a silent answer to them, are caught here: the part is asked for once more without them. */
class CheckedSpeaker(
    private val of: Speaker,
    private val watch: VoiceWatch = object : VoiceWatch {},
    /** The words are looked for in the sound, so directions said before the text can be cut off. */
    private val sync: Boolean = true,
    private val leaked: (heard: String, p: VoicePart) -> Boolean = ScriptFormat::leaked,
    private val ear: (ShortArray, Int) -> VoiceEar.Heard?
) : Speaker {
    override val can get() = of.can

    override fun read(p: VoicePart): VoiceSound {
        val note = if (can.directions) ScriptFormat.note(p) else ""
        val marked = can.marks && ScriptFormat.marks(p).isNotEmpty()
        // nothing but the text is sent: nothing to be read aloud by mistake
        if (note.isBlank() && !marked) return of.read(p)
        val s = try {
            of.read(p)
        } catch (e: LlmException) {
            if (e.code != GeminiVoice.NO_AUDIO) throw e
            watch.warn("${e.message}: once more without the directions")
            return again(p)
        }
        if (!s.noted && !marked) return s
        val clean = (if (sync) VoiceSync.chunk(p.lines, GeminiVoice.Chunk(p.voice, p.lines.indices.toList()), s.pcm, s.rate, style = note) else null)?.pcm ?: s.pcm
        val ms = Studio.durationMs(clean.size, s.rate)
        if (tooLong(ms, p.text)) {
            watch.warn("$ms ms for ${p.text.length} letters: the directions were probably read aloud, once more without them")
            return again(p)
        }
        watch.listening()
        val heard = ear(clean, s.rate) ?: return s
        val bad = leaked(heard.text, p) || s.noted && ScriptFormat.tagSaid(heard.text, p)
        watch.info("checked by ear · ${heard.model} · " + (if (bad) "directions heard" else "clean") + " · " + heard.text.replace(Regex("\\s+"), " ").take(2000))
        if (!bad) return s.checked(bare = false, heard = heard)
        watch.warn("the directions were read aloud, once more without them")
        return again(p, heard)
    }

    private fun again(p: VoicePart, heard: VoiceEar.Heard? = null) = of.read(p.bare()).checked(bare = true, heard = heard)

    companion object {
        /** Speech much longer than its text. */
        fun tooLong(ms: Long, text: String): Boolean = ms > text.length * 200L + 3000
    }
}
