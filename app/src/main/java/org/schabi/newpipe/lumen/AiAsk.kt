/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONObject

/** One prompt with a JSON answer: what is asked, not who is asked nor how the failures are handled. */
class JsonAsk<T : Any>(
    val task: String,
    val system: String,
    val prompt: String,
    val schema: JSONObject,
    val maxTokens: Int = 12_000,
    /** What the author is told when no model gave a usable answer. */
    val failed: String = "",
    val parse: (String) -> T?
)

/**
 * Sends a prompt and brings back the parsed answer (worker thread). Shared steps — roles, the translation of the ending —
 * are written against it once, and every section brings its own order of models, limits and journal.
 */
interface AiAsk {
    fun <T : Any> json(q: JsonAsk<T>): T
}

/**
 * Any provider, its [models] in turn: a limit, an overload, a timeout or a broken answer passes to the next one;
 * a bad key or a blocked region stops at once. The schema goes in the words of the prompt: not every provider takes one.
 */
class ProviderAsk(
    private val provider: Provider,
    private val models: List<String>,
    private val pid: String = "studio",
    private val fullRetries: Int = 2,
    private val cancelled: () -> Boolean = { false }
) : AiAsk {
    override fun <T : Any> json(q: JsonAsk<T>): T = each { m ->
        LlmJson.call(provider, m, q.system, q.prompt + "\n\nОтвет — строго JSON по схеме: " + q.schema, q.task, pid, q.maxTokens, q.parse, fullRetries = fullRetries).value
    }

    fun <T> each(call: (String) -> T): T {
        var last: Exception? = null
        for ((n, m) in models.withIndex()) {
            if (cancelled()) throw java.util.concurrent.CancellationException()
            try {
                return call(m)
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                if (n == models.lastIndex || (e is LlmException && e.code in STOP)) throw e
                L.w(pid, "model $m: ${e.javaClass.simpleName}: ${e.message?.take(200)} → ${models[n + 1]}")
            }
        }
        throw last ?: IllegalStateException("no model")
    }

    private companion object {
        val STOP = listOf(400, 401, 403)
    }
}

/** Roles and intonations for a ready text, the same request in every section. */
object CastGiver {
    fun give(ai: AiAsk, lines: List<String>, o: CastOpt, about: String = "", who: List<String> = emptyList(), task: String = "voice_cast", maxTokens: Int = 12_000): VoiceCast.Given =
        ai.json(JsonAsk(task, VoiceCast.SYSTEM, VoiceCast.givePrompt(Prompts.get("voice_cast"), lines, o, about, who), VoiceCast.giveSchema(o), maxTokens,
            t("Gemini не раздал роли. Нажмите «Продолжить» или выключите многоголосый режим.", "Gemini gave out no roles. Tap \"Continue\" or turn off several voices.")) { VoiceCast.given(it, lines.size, o, who) })
}
