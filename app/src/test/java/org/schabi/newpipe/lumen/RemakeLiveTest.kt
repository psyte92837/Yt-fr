/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Live check of "Create a video from this one" against Gemini with the app's own request, parser and voice cutting.
 * Skipped in normal builds: runs only with LUMEN_REMAKE_LIVE=<output folder> and GEMINI_API_KEY in the environment.
 */
class RemakeLiveTest {
    private fun post(model: String, body: JSONObject): String {
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 20_000
        c.readTimeout = 120_000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("x-goog-api-key", System.getenv("GEMINI_API_KEY"))
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        if (c.responseCode != 200) error("$model → ${c.responseCode}: ${c.errorStream?.bufferedReader()?.readText()?.take(300)}")
        return c.inputStream.bufferedReader().readText()
    }

    /** LUMEN_REMAKE_MODEL — the model to start from when the usual one is overloaded. */
    private fun models(proof: Boolean) = Remake.models(System.getenv("LUMEN_REMAKE_MODEL") ?: Remake.MODEL, proof)

    private fun first(models: List<String>, body: JSONObject): String = models.firstNotNullOfOrNull { m ->
        runCatching { post(m, body) }.onSuccess { println("$m ok") }.onFailure { println(it.message?.take(120)) }.getOrNull()
    } ?: error("no model answered")

    @Test
    fun wholeWay() {
        val out = System.getenv("LUMEN_REMAKE_LIVE").orEmpty()
        assumeTrue(out.isNotEmpty() && !System.getenv("GEMINI_API_KEY").isNullOrBlank())
        val dir = File(out).apply { mkdirs() }
        val url = System.getenv("LUMEN_REMAKE_URL") ?: "https://www.youtube.com/watch?v=i9bwnBcAZLA"
        val dur = (System.getenv("LUMEN_REMAKE_MS") ?: "43470").toLong()
        // from a file: Cyrillic in the environment comes to the test as "????"
        val request = File(dir, "prompt.txt").takeIf { it.exists() }?.readText()?.trim() ?: "озвучить с субтитрами по смыслу на татарском для рекламного ролика по теме"
        val mode = System.getenv("LUMEN_REMAKE_MODE") ?: Remake.BY_VIDEO
        val phrases = Remake.phrases(request)
        val title = System.getenv("LUMEN_REMAKE_TITLE").orEmpty()
        val text = if (mode == Remake.BY_TEXT) Remake.placePrompt(REMAKE_PROMPTS.getValue("remake_place"), phrases, title, dur, "", false, "Русский")
        else Remake.prompt(REMAKE_PROMPTS.getValue(if (mode == Remake.BY_TOPIC) "remake_own" else "remake"), request, System.getenv("LUMEN_REMAKE_TITLE").orEmpty(), "", dur, "", "Русский")
        val gen = JSONObject().put("maxOutputTokens", 32_000).put("responseMimeType", "application/json").put("responseSchema", if (mode == Remake.BY_TEXT) Remake.placeSchema(true, phrases.size) else Remake.SCHEMA)
            .put("thinkingConfig", MediaOpts.config(MediaOpts(thinkingLevel = "low"), Remake.MODEL))
        val planFile = File(dir, "answer.json")
        if (!planFile.exists()) {
            val raw = first(models(false), JSONObject().put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", Remake.SYSTEM))))
                .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray()
                    .put(JSONObject().put("fileData", JSONObject().put("fileUri", url)).put("videoMetadata", JSONObject().put("fps", Remake.fps(dur))))
                    .put(JSONObject().put("text", text))))).put("generationConfig", gen))
            val parts = JSONObject(raw).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            planFile.writeText((0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") })
        }
        val draft = (if (mode == Remake.BY_TEXT) Remake.parsePlaced(planFile.readText(), phrases, dur, "", false) else Remake.parse(planFile.readText(), dur))!!
        val proof = File(dir, "proof.json")
        if (!proof.exists() && mode != Remake.BY_TEXT) {
            val raw = first(models(true), JSONObject().put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", Remake.PROOF_SYSTEM))))
                .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", Remake.proofPrompt(REMAKE_PROMPTS.getValue("remake_proof"), request, if (mode == Remake.BY_VIDEO) draft else draft.copy(summary = "видео — только картинка под текст, говорить о нём не нужно"), "Русский"))))))
                .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("responseSchema", Remake.PROOF_SCHEMA)
                    .put("thinkingConfig", MediaOpts.config(MediaOpts(thinkingLevel = "medium"), Remake.MODEL))))
            val parts = JSONObject(raw).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            proof.writeText((0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") })
        }
        val plan = if (mode == Remake.BY_TEXT) draft else Remake.proofread(draft, proof.readText())
        val texts = plan.lines.map { it.text }
        val c = Remake.chunks(plan.lines, "Charon").single()
        val rawVoice = File(dir, "voice.json")
        if (!rawVoice.exists()) {
            // like the app: "Auto" goes to the next voice model when one is at its limit
            val body = JSONObject(GeminiVoice.body(GeminiVoice.text(texts, c), "Charon", ""))
            rawVoice.writeText(GeminiVoice.chain(GeminiVoice.AUTO).firstNotNullOfOrNull { m -> runCatching { post(m, body) }.onFailure { println(it.message) }.getOrNull() } ?: error("no voice"))
        }
        val (pcm, rate) = GeminiVoice.audio(rawVoice.readText())
        val pieces = Remake.cut(texts, c, pcm, rate)
        val slots = Remake.place(plan.lines, pieces.map { Studio.durationMs(it.pcm.size, rate) }, dur)
        val track = ShortArray((dur * rate / 1000).toInt())
        val words = ArrayList<SWord>()
        pieces.forEachIndexed { i, p ->
            val s = slots[i]
            val x = Studio.normalize(Remake.stretch(p.pcm, rate, s.tempo))
            val at = (s.startMs * rate / 1000).toInt()
            for (k in x.indices) if (at + k < track.size) track[at + k] = x[k]
            words += Remake.wordsAt(p, s)
        }
        val b = java.nio.ByteBuffer.allocate(track.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(track)
        File(dir, "voice.wav").outputStream().use { it.write(Studio.wavHeader(track.size * 2, rate)); it.write(b.array()) }
        val st = TextStyles.of("viral_yellow")!!
        File(dir, "subs.json").writeText(JSONArray(EditCaptions.cues(Remake.subWords(plan.lines, "voice", words), st.words).map {
            JSONObject().put("from", it.startMs).put("to", it.endMs).put("text", it.text)
        }).toString(1))
        val borders = Remake.borders(pcm, rate, texts.map { x -> Studio.tokens(x).sumOf { Studio.spokenWeight(it) } })
        File(dir, "report.txt").writeText("borders $borders\nlang ${plan.lang}, pcm ${Studio.durationMs(pcm.size, rate)} ms\n" + plan.lines.indices.joinToString("\n") {
            val l = plan.lines[it]
            "${l.fromMs}-${l.toMs} → ${slots[it].startMs}+${slots[it].lenMs} ×${"%.2f".format(slots[it].tempo)}  ${l.text}  |  ${l.tr}"
        } + "\n\n" + plan.scenes.joinToString("\n") { "${it.fromMs}-${it.toMs} ${it.what}" })
        assertTrue(plan.lines.size >= 4)
        slots.zipWithNext { a, n -> assertTrue(a.startMs + a.lenMs <= n.startMs) }
    }
}
