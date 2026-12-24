/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import java.io.File
import java.util.concurrent.CancellationException

/** The voice-over of a list of phrases, for the sections of the Studio that place every phrase by themselves (Bones, Lesson). */
object StudioVoice {
    /** Every phrase of [says] read by the Edge voice of the Studio, null = nothing to say; what was voiced before is taken from [folder] in the cache. */
    fun read(ctx: Context, says: List<String>, lang: String, folder: String, cancelled: () -> Boolean, progress: (String) -> Unit): Pair<Int, List<Pair<ShortArray, List<SWord>>?>> {
        val rate = 24_000
        val voices = EdgeTts.voices()
        val name = StudioPrefs.voice.takeIf { v -> voices.any { it.shortName == v } && v.startsWith(lang, true) }
            ?: EdgeTts.pickVoice(voices, lang, TtsPrefs.voiceFor(lang))?.shortName ?: TtsPrefs.voice
        val o = TtsOptions(name, StudioPrefs.rate)
        val dir = File(ctx.cacheDir, folder).apply { mkdirs() }
        val ready = java.util.concurrent.atomic.AtomicInteger(0)
        val n = says.size
        val keys = says.map { StudioTtsCache.key(it, o) }
        val out = Par.mapAll(says, EdgeTts.WORKERS) { i, say ->
            if (cancelled()) throw CancellationException()
            // an empty list = a silent scene (Par.mapAll takes no nulls)
            val r: List<Pair<ShortArray, List<SWord>>> = if (Studio.tokens(say).isEmpty()) emptyList() else {
                val pieces = StudioTtsCache.load(dir, keys[i]) ?: (EdgeTts.synthesizeWords(say, o) { cancelled() } ?: throw CancellationException())
                    .also { StudioTtsCache.store(dir, keys[i], it) }
                val pcm = mutableListOf<ShortArray>()
                val words = mutableListOf<SWord>()
                var len = 0
                pieces.forEachIndexed { k, (mp3, ws) ->
                    val f = File(dir, "dec_${i}_$k.mp3").apply { writeBytes(mp3) }
                    val d = StudioAudio.decode(f).also { f.delete() }
                    val shift = Studio.durationMs(len, rate)
                    words += Studio.dress(ws, Studio.tokens(say)).map { it.copy(startMs = it.startMs + shift, endMs = it.endMs + shift) }
                    pcm += Studio.resample(d.data, d.rate, rate)
                    len += pcm.last().size
                }
                listOf(Studio.concat(pcm) to words.toList())
            }
            progress(t("Озвучка ${ready.incrementAndGet()}/$n", "Voicing ${ready.get()}/$n"))
            r
        }
        dir.listFiles()?.forEach { f -> if (keys.none { f.name.startsWith(it) }) f.delete() }
        return rate to out.map { it.firstOrNull() }
    }
}
