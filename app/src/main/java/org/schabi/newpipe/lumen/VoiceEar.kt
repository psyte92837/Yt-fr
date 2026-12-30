/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import kotlin.math.min

/** Listens to a Gemini voice-over: were the directions for the narrator read aloud with the text? */
object VoiceEar {
    /** Task of the check in the Studio: a light model is chosen for it on purpose ([WeakAi] says nothing). */
    const val STUDIO = "studio_tts_check"
    /** A chunk is at most ~2–3 minutes long: the directions may be said in the middle of it too, so all of it is heard. */
    const val MOST_SEC = 200
    private val MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite")

    class Heard(val text: String, val model: String)

    /** Everything said in [pcm]; null — nobody could listen, every failure goes to [warn] (worker thread). */
    fun listen(pcm: ShortArray, rate: Int, task: String, pid: String = "", warn: (String) -> Unit): Heard? {
        val part = Studio.resample(pcm.copyOf(min(pcm.size, rate * MOST_SEC)), rate, 16_000)
        val b = java.nio.ByteBuffer.allocate(part.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(part)
        val sound = android.util.Base64.encodeToString(Studio.wavHeader(part.size * 2, 16_000) + b.array(), android.util.Base64.NO_WRAP)
        for (m in MODELS) try {
            return Heard(Llm.complete(Provider.GEMINI, m, "You transcribe speech exactly. Answer with the plain text only.",
                "Write down every word you hear from the very beginning to the end, each in the language it is spoken in (it may change on the way). " +
                    "Do not translate, do not leave out anything, do not describe sounds.",
                maxTokens = 4096, task = task, pid = pid, image = sound, imageMime = "audio/wav").text, m)
        } catch (e: Exception) {
            if (e is java.util.concurrent.CancellationException) throw e
            warn("voice not checked by $m: ${e.message?.take(120)}")
        }
        return null
    }
}
