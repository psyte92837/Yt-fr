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

    private fun words(raw: String): String = JSONObject(raw).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        .let { p -> (0 until p.length()).joinToString("") { p.getJSONObject(it).optString("text") } }

    /** Several voices: LUMEN_DUB_LIVE=<a WAV with a dialogue> is translated with roles, then the bare lines get their roles from the text alone. */
    @Test
    fun dubWithRoles() {
        val wav = File(System.getenv("LUMEN_DUB_LIVE").orEmpty())
        assumeTrue(wav.isFile && !System.getenv("GEMINI_API_KEY").isNullOrBlank())
        val (pcm, rate) = Studio.readWav(wav.readBytes())!!
        val dur = Studio.durationMs(pcm.size, rate)
        val o = ROptions(mode = Remake.BY_DUB, lang = "ru", cast = CastOpt(on = true, emote = true, comic = "goblin"))
        fun ask(system: String, parts: JSONArray, schema: JSONObject) = words(first(listOf(Remake.hearing(o.mode, Remake.MODEL)) + models(false), JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", JSONObject().put("maxOutputTokens", 16_000).put("responseMimeType", "application/json").put("responseSchema", schema)
                .put("thinkingConfig", MediaOpts.config(MediaOpts(thinkingLevel = "low"), Remake.MODEL)))))
        val text = Remake.prompt(REMAKE_PROMPTS.getValue("remake_dub"), Remake.PLAIN_DUB, "", "", dur, "ru", "Русский") + VoiceCast.comicRule(o.cast.comic) + VoiceCast.rule(o.cast, true)
        val plan = Remake.cast(Remake.parse(ask(Remake.SYSTEM, JSONArray()
            .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav").put("data", java.util.Base64.getEncoder().encodeToString(wav.readBytes()))))
            .put(JSONObject().put("text", text)), VoiceCast.withCast(Remake.SCHEMA, o.cast)), dur)!!, o)
        fun show(p: RPlan) {
            p.roles.forEach { println("ROLE ${it.name} | ${it.gender} | ${it.voice} | ${it.about}") }
            p.lines.forEach { println("LINE ${it.fromMs}-${it.toMs} ${it.who} [${it.say}] ${it.text} = ${it.tr} (${it.text.length * 1000 / (it.toMs - it.fromMs).coerceAtLeast(1)}/s)") }
        }
        println("DUR $dur")
        show(plan)
        assertTrue(plan.roles.size > 1 && plan.lines.all { it.who.isNotEmpty() })
        // the sound: a request for every voice, cut into lines and put on their places
        val spoken = plan.lines.map { Remake.spoken(it.text, "ru") }
        val pieces = arrayOfNulls<Remake.Piece>(plan.lines.size)
        var hz = 24_000
        for (c in Remake.chunks(plan, o.voiceName)) {
            val sent = GeminiVoice.text(spoken.mapIndexed { i, s -> VoiceCast.marked(s, plan.lines[i].say) }, c)
            val raw = first(listOf("gemini-3.8-flash-lite-tts", "gemini-3.1-flash-tts-preview"), JSONObject(GeminiVoice.body(sent, c.voice, "")))
            val (sound, r) = GeminiVoice.audio(raw)
            hz = r
            println("VOICE ${c.voice} lines ${c.scenes} ${Studio.durationMs(sound.size, r)} ms")
            Remake.cut(plan.lines.map { it.text }, c, sound, r, spoken).forEachIndexed { j, p -> pieces[c.scenes[j]] = p }
        }
        val ready = pieces.map { it!! }
        val slots = Remake.place(plan.lines, ready.map { Studio.durationMs(it.pcm.size, hz) }, dur)
        val track = ShortArray((dur * hz / 1000).toInt())
        ready.forEachIndexed { i, p ->
            val x = Remake.stretch(p.pcm, hz, slots[i].tempo)
            println("PUT ${i + 1} at ${slots[i].startMs} tempo ${slots[i].tempo} ${Studio.durationMs(x.size, hz)} ms")
            val at = (slots[i].startMs * hz / 1000).toInt()
            for (k in x.indices) if (at + k < track.size) track[at + k] = x[k]
        }
        val bytes = java.nio.ByteBuffer.allocate(track.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(track) }.array()
        File(wav.parentFile, "dub_app.wav").writeBytes(Studio.wavHeader(bytes.size, hz) + bytes)
        val says = plan.lines.map { it.text }
        val g = VoiceCast.given(ask(VoiceCast.SYSTEM, JSONArray().put(JSONObject().put("text", VoiceCast.givePrompt(STUDIO_PROMPTS.getValue("voice_cast"), says, o.cast, plan.summary))),
            VoiceCast.giveSchema(o.cast)), says.size, o.cast)!!
        println("--- by the text alone")
        show(plan.copy(roles = VoiceCast.voiced(g.roles, o.cast, o.voiceName), lines = plan.lines.mapIndexed { i, l -> l.copy(who = g.who[i], say = g.say[i]) }))
        assertTrue(g.roles.size > 1)
    }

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
