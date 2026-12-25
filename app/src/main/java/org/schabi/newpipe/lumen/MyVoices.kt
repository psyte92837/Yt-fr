/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject

/** A voice the author made at Google: [id] ("voice_…"), [kind] "design" or "copy", [key] — which Gemini key owns it ([GeminiKeys.id]). */
data class MyVoice(val id: String, val name: String, val kind: String, val about: String, val key: String, val until: String = "")

/**
 * The author's own Gemini voices: invented by a description or copied from the author's recording with a spoken consent.
 * Google keeps the voice itself (a year after its last use), the phone — only its id. The recordings are not kept.
 */
object MyVoices {
    const val DESIGN = "design"
    const val COPY = "copy"
    private const val PREF = "gemini_my_voices"
    /** Length of a sample Google takes, seconds. */
    const val MIN_SEC = 10
    const val MAX_SEC = 30
    /** Rate of the recordings Google takes, Hz. */
    const val RATE = 24_000

    fun toJson(l: List<MyVoice>): String = JSONArray().apply {
        l.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("kind", it.kind).put("about", it.about).put("key", it.key).put("until", it.until)) }
    }.toString()

    fun fromJson(s: String?): List<MyVoice> = runCatching {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            MyVoice(it.optString("id"), it.optString("name"), it.optString("kind"), it.optString("about"), it.optString("key"), it.optString("until"))
        }.filter { GeminiVoice.isOwn(it.id) }
    }.getOrDefault(emptyList())

    var list: List<MyVoice>
        get() = fromJson(Lumen.prefs.getString(PREF, null))
        private set(v) = Lumen.prefs.edit().putString(PREF, toJson(v)).apply()

    fun of(id: String): MyVoice? = if (GeminiVoice.isOwn(id)) list.firstOrNull { it.id == id } else null

    /** Name of any voice to show; the id of a voice that was deleted says nothing to anybody. */
    fun nameOf(voice: String): String = if (!GeminiVoice.isOwn(voice)) voice else of(voice)?.name ?: t("удалённый голос", "deleted voice")

    /** All voices to choose from, the author's own first. */
    fun choices(ru: Boolean): List<Pair<String, String>> = list.map { it.id to (if (it.kind == COPY) "🎤 " else "🪄 ") + it.name } +
        GeminiVoice.VOICES.map { it.name to it.name + " · " + (if (it.female) t("жен.", "f.") else t("муж.", "m.")) + " · " + if (ru) it.ru else it.en }

    /** What the owner of a copied voice reads aloud, in Google's own words: another text is not taken. */
    fun consent(ru: Boolean): String = if (ru) "Я являюсь владельцем этого голоса и даю согласие Google на использование этого голоса для создания модели синтетического голоса."
        else "I am the owner of this voice and I consent to Google using this voice to create a synthetic voice model."

    // ---------- requests ----------

    fun designBody(name: String, about: String): String = JSONObject().put("store", true)
        .put("voice", JSONObject().put("type", "prompted").put("display_name", name).put("prompted", JSONObject().put("input", about))).toString()

    /** [sample] and [consent] are WAV files in base64: 16 bit, mono, [RATE]. */
    fun copyBody(name: String, sample: String, consent: String): String {
        fun wav(s: String) = JSONObject().put("mime_type", "audio/wav").put("data", s)
        return JSONObject().put("store", true).put("voice", JSONObject().put("type", "replicated").put("display_name", name)
            .put("replicated", JSONObject().put("source_audio", wav(sample)).put("consent_audio", wav(consent)))).toString()
    }

    /** Sample of a new voice in Google's answer (base64 WAV), "" — none. */
    fun sampleOf(answer: String): String = runCatching { JSONObject(answer).optJSONObject("sample_audio")?.optString("data") }.getOrNull().orEmpty()

    /** Makes a voice (worker thread) and keeps it; with it comes its sample in base64. */
    fun make(kind: String, name: String, about: String, body: String): Pair<MyVoice, String> {
        val (a, key) = Llm.voiceMake(body)
        val o = JSONObject(a)
        val id = o.optString("id")
        if (!GeminiVoice.isOwn(id)) error(t("Google не вернул новый голос", "Google returned no new voice"))
        val v = MyVoice(id, name, kind, about, GeminiKeys.id(key), o.optString("expire_time"))
        list = listOf(v) + list.filter { it.id != id }
        return v to sampleOf(a)
    }

    /** Deletes the voice at Google and here (worker thread); one that Google does not have any more is only forgotten. */
    fun delete(v: MyVoice) {
        val key = keyOf(v)
        if (key != null) try { Llm.voiceDelete(v.id, key) } catch (e: LlmException) { if (e.code != 404) throw e }
        list = list.filter { it.id != v.id }
    }

    /** The Gemini key a voice belongs to: other keys do not see it. */
    fun keyOf(v: MyVoice): String? = GeminiPool.all(Llm.geminiKey()).firstOrNull { GeminiKeys.id(it) == v.key }
}
