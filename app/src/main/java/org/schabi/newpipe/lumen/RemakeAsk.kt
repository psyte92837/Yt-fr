/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/** Prompts of the Remake video [id]: the author's models in turn with the limits and the journal of [RemakeJob.ask], the schema goes to Gemini as it is. */
class RemakeAsk(private val id: String, private val what: String, private val models: List<String>, private val by: (String) -> Unit = {}) : AiAsk {
    override fun <T : Any> json(q: JsonAsk<T>): T = RemakeJob.ask(id, what, models, by) { m ->
        val a = Llm.complete(Provider.GEMINI, m, q.system, q.prompt, json = true, maxTokens = q.maxTokens, task = q.task,
            media = MediaOpts(thinkingLevel = "low"), schema = q.schema, neighbours = false)
        // an answer that cannot be used is as good as none: the next model is asked
        q.parse(a.text) ?: throw LlmException(q.failed, a.text.take(500), code = 500)
    }
}
