/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject

/** Who speaks in a video: [name] is what the lines carry in "who", [voice] — the Gemini voice that reads the role. */
data class CastRole(val name: String, val gender: String = "", val about: String = "", val voice: String = "")

/** What the author chose about several voices; everything is off by default. */
data class CastOpt(
    /** Every speaker has a voice of their own. */
    val on: Boolean = false,
    /** Gemini gives the voices to the roles by their description; false — [voices] go to the roles in their order. */
    val auto: Boolean = true,
    /** The author's own voices for the 1st, 2nd… role ("" — the voice of the video). */
    val voices: List<String> = emptyList(),
    /** The author's words on who speaks and how. */
    val wish: String = "",
    /** Every line is read with an intonation of its own. */
    val emote: Boolean = false,
    /** Style of the joke: an id of [VoiceCast.COMICS], "" — a serious text. */
    val comic: String = ""
) {
    val used: Boolean get() = on || emote

    fun json(): JSONObject = JSONObject().put("on", on).put("auto", auto).put("voices", JSONArray(voices)).put("wish", wish).put("emote", emote).put("comic", comic)

    companion object {
        fun from(o: JSONObject?): CastOpt = if (o == null) CastOpt() else CastOpt(o.optBoolean("on"), o.optBoolean("auto", true),
            o.optJSONArray("voices")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().take(VoiceCast.MAX),
            o.optString("wish"), o.optBoolean("emote"), o.optString("comic").takeIf { VoiceCast.comic(it) != null }.orEmpty())

        fun from(s: String?): CastOpt = from(s?.let { runCatching { JSONObject(it) }.getOrNull() })
    }
}

/**
 * Several voices and intonations in one voice-over (pure logic): what is asked of the AI, the roles in its answer and the
 * voices they get.
 *
 * Checked live 25.12.2026: 3.1 Flash and even 3.8 Flash Lite follow English marks in brackets before a line
 * ("[whispering, guilty] …") and do not read them aloud, so intonations take no requests of their own. All lines of one voice
 * go in one request: as many requests as there are voices.
 */
object VoiceCast {
    /** Most roles of a video: every voice is a request, and the free tier gives few a day. */
    const val MAX = 6

    data class Comic(val id: String, val emoji: String, val ru: String, val en: String, val rule: String)

    val COMICS = listOf(
        Comic("funny", "🤪", "Смешной", "Funny", "весёлая комедийная озвучка: неожиданные сравнения, самоирония, бытовые шутки, игра слов"),
        Comic("goblin", "👹", "Гоблинский", "Goblin-style", "пародийный «гоблинский» закадровый перевод: герои говорят хлёстко, по-дворовому и невозмутимо, пафос сбивается бытовухой, " +
            "у каждого своя смешная манера речи. Шутки придумай сам, готовые фразы из известных пародий не повторяй"),
        Comic("nineties", "🧥", "Братва из 90-х", "Nineties gang", "пародия на разборки из 90-х: все говорят как комичная братва на стрелке, про любую мелочь — серьёзно и «по понятиям»"),
        Comic("nature", "🦁", "В мире животных", "Nature film", "пародия на фильм о природе: диктор невозмутимо описывает людей и вещи как редких животных в естественной среде"),
        Comic("epic", "⚔️", "Пафосный трейлер", "Epic trailer", "пародия на трейлер блокбастера: о самых обычных вещах — с непомерным пафосом и роковыми паузами"),
        Comic("granny", "👵", "Бабушки у подъезда", "Gossiping grannies", "всё происходящее обсуждают бабушки на лавочке: сплетни, ворчание, «а вот в наше время», доброе ехидство")
    )

    fun comic(id: String): Comic? = COMICS.firstOrNull { it.id == id }

    /** Added to the request (and to the proofreading, which would make the jokes serious again). */
    fun comicRule(id: String): String = comic(id)?.let {
        "\n\nСТИЛЬ ШУТКИ (важнее правил о фактах и плотности): ${it.rule}. Смешно должно быть почти в каждой реплике, но ситуация остаётся понятной. " +
            "Слова — как в семейном телеэфире: без мата, брани и туалетной лексики, крепкое словцо замени смешным безобидным. Без оскорблений по национальности, вере, полу и внешности. Выдуманных порочащих фактов о реальных людях не сочиняй."
    }.orEmpty()

    const val SYSTEM = "Ты режиссёр озвучивания: раздаёшь роли, голоса и интонации. Отвечаешь только JSON."

    // ---------- request ----------

    private fun voiceList(): String = GeminiVoice.VOICES.joinToString("; ") { "${it.name} (${if (it.female) "ж" else "м"}, ${it.ru})" }

    /** What a role and an intonation are; [original] — the roles are the people heard in the video. */
    private fun rules(o: CastOpt, original: Boolean): String = buildString {
        if (o.on) {
            append("roles — кто говорит, от 1 до $MAX: name — короткое имя роли (одно-два слова, без двоеточий), gender — m или f, about — возраст, тембр, характер и манера речи в нескольких словах")
            if (o.auto) append(", voice — голос из списка, который лучше всех подходит этому описанию; у разных ролей разные голоса")
            append(". У каждой реплики who — name её роли; один человек — всегда одна роль. ")
            if (original) append("Роли бери с героев видео: слушай, кто говорит, смотри, кто в кадре, и сохрани их пол, возраст и характер. ")
            else append("Раздай реплики по смыслу: кто это сказал бы; если текст — рассказ одного человека, ролей может быть и две-три, например ведущий и его собеседник. ")
        }
        if (o.emote) append("У каждой реплики say — интонация по смыслу сцены: 1–3 английских слова для диктора (angry, whispering, sarcastic, scared, out of breath, laughing…); меняй её вместе с настроением. ")
        if (o.wish.isNotBlank()) append("\nПОЖЕЛАНИЕ АВТОРА О РОЛЯХ (важнее остального): ").append(o.wish.trim().take(600))
        if (o.on && o.auto) append("\nГолоса: ").append(voiceList())
    }

    /** Added to the request that writes the lines. */
    fun rule(o: CastOpt, original: Boolean): String = if (!o.used) "" else "\n\nГОЛОСА И ИНТОНАЦИИ: " + rules(o, original)

    /** [schema] of an answer with "lines" also has the roles, and the lines say who reads them and how. */
    fun withCast(schema: JSONObject, o: CastOpt): JSONObject = schema.apply {
        if (!o.used) return@apply
        fun str() = JSONObject().put("type", "STRING")
        val props = getJSONObject("properties")
        if (o.on) {
            // the roles come before the lines: the lines name them
            props.put("roles", rolesSchema(o.auto))
            getJSONArray("required").put("roles")
            optJSONArray("propertyOrdering")?.let { a ->
                val names = (0 until a.length()).map { a.getString(it) }
                put("propertyOrdering", JSONArray(names.flatMap { if (it == "lines") listOf("roles", it) else listOf(it) }))
            }
        }
        val line = props.getJSONObject("lines").getJSONObject("items")
        for (k in listOfNotNull("who".takeIf { o.on }, "say".takeIf { o.emote })) {
            line.getJSONObject("properties").put(k, str())
            line.getJSONArray("required").put(k)
            line.optJSONArray("propertyOrdering")?.put(k)
        }
    }

    private fun rolesSchema(auto: Boolean): JSONObject {
        val keys = listOf("name", "gender", "about") + if (auto) listOf("voice") else emptyList()
        return JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "OBJECT")
            .put("properties", JSONObject().apply { keys.forEach { put(it, JSONObject().put("type", "STRING")) } })
            .put("required", JSONArray(keys)).put("propertyOrdering", JSONArray(keys)))
    }

    // ---------- roles for a text that is ready ----------

    /** Roles and intonations of a ready text; [who] and [say] go by its lines. */
    class Given(val roles: List<CastRole>, val who: List<String>, val say: List<String>)

    /** Fills [template] (the prompt "voice_cast") for ready [lines]; [who] — speakers already named by the author, "" — unknown. */
    fun givePrompt(template: String, lines: List<String>, o: CastOpt, about: String = "", who: List<String> = emptyList()): String =
        template.replace("{rules}", rules(o, false)).replace("{about}", about.trim().ifEmpty { "—" })
            .replace("{lines}", lines.withIndex().joinToString("\n") { (i, s) -> "${i + 1}. " + who.getOrNull(i)?.takeIf { it.isNotBlank() }?.let { "[говорит $it] " }.orEmpty() + s.trim() })

    fun giveSchema(o: CastOpt): JSONObject = withCast(JSONObject("""{"type":"OBJECT","properties":{"lines":{"type":"ARRAY","items":{"type":"OBJECT",
        "properties":{"n":{"type":"INTEGER"}},"required":["n"],"propertyOrdering":["n"]}}},"required":["lines"],"propertyOrdering":["lines"]}"""), o)

    /** Answer to [givePrompt] for [count] lines; the author's own [who] stays. Null when there is nothing to use. */
    fun given(answer: String, count: Int, o: CastOpt, who: List<String> = emptyList()): Given? {
        val x = JsonText.firstObject(JsonFix.tidy(answer))?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val by = objects(x.optJSONArray("lines")).associateBy { it.optInt("n") - 1 }
        if ((0 until count).none { it in by }) return null
        val said = (0 until count).map { i -> who.getOrNull(i)?.takeIf { it.isNotBlank() } ?: by[i]?.optString("who").orEmpty().trim() }
        val roles = if (o.on) roles(x.optJSONArray("roles"), said) else emptyList()
        if (o.on && roles.isEmpty()) return null
        return Given(roles, said.map { roleOf(roles, it)?.name.orEmpty() }, (0 until count).map { if (o.emote) mark(by[it]?.optString("say").orEmpty()) else "" })
    }

    // ---------- answer ----------

    private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    private fun clean(s: String) = s.replace(Regex("[\\[\\]:\\r\\n]"), " ").replace(Regex("\\s+"), " ").trim().take(40)

    /** The roles of an answer; one that only the lines ([who]) name is added, one that says nothing is left out. */
    fun roles(a: JSONArray?, who: List<String>): List<CastRole> {
        val said = who.map { clean(it) }.filter { it.isNotEmpty() }
        val told = objects(a).map { CastRole(clean(it.optString("name")), gender(it.optString("gender")), it.optString("about").trim().take(200), it.optString("voice").trim()) }
            .filter { it.name.isNotEmpty() }.distinctBy { it.name.lowercase() }
        val all = told.filter { r -> said.any { it.equals(r.name, true) } } +
            said.distinctBy { it.lowercase() }.filter { s -> told.none { it.name.equals(s, true) } }.map { CastRole(it) }
        // the ones with the most lines stay, in the order they came
        val keep = all.sortedByDescending { r -> said.count { it.equals(r.name, true) } }.take(MAX).toSet()
        return all.filter { it in keep }
    }

    private fun gender(s: String): String = when (s.trim().lowercase().take(1)) { "m", "м" -> "m"; "f", "ж" -> "f"; else -> "" }

    fun roleOf(roles: List<CastRole>, who: String): CastRole? = clean(who).let { w -> if (w.isEmpty()) null else roles.firstOrNull { it.name.equals(w, true) } }

    /**
     * Voices for [roles]: Gemini's choice ([CastOpt.auto]) when it is a real voice of the right gender and still free, else a free
     * one of that gender; or the author's own list by order. The first role without a choice gets [narrator] when it fits.
     */
    fun voiced(roles: List<CastRole>, o: CastOpt, narrator: String): List<CastRole> {
        val used = HashSet<String>()
        val picked = roles.mapIndexed { i, r ->
            if (!o.auto) o.voices.getOrNull(i)?.takeIf { it.isNotBlank() }
                ?: narrator.takeIf { i == 0 }
            else GeminiVoice.VOICES.firstOrNull { it.name.equals(r.voice, true) && fits(it, r) && it.name !in used }?.name
        }.onEach { it?.let { v -> used += v } }
        return roles.mapIndexed { i, r ->
            val v = picked[i] ?: free(r, narrator, used)
            used += v
            r.copy(voice = v)
        }
    }

    private fun fits(v: GeminiVoice.Voice, r: CastRole) = r.gender.isEmpty() || v.female == (r.gender == "f")

    private fun free(r: CastRole, narrator: String, used: Set<String>): String {
        if (narrator !in used && (GeminiVoice.isOwn(narrator) || fits(GeminiVoice.voice(narrator), r))) return narrator
        val pool = GeminiVoice.VOICES.filter { fits(it, r) }
        return (pool.firstOrNull { it.name !in used } ?: pool.first()).name
    }

    /** Voice of a line said by [who]. */
    fun voiceOf(roles: List<CastRole>, who: String, narrator: String): String = roleOf(roles, who)?.voice?.ifBlank { null } ?: narrator

    // ---------- intonations ----------

    /** An intonation as it may stand before a line: a few English words; anything else could be read aloud. */
    fun mark(s: String): String {
        val x = s.lowercase().replace(Regex("[\\[\\]().]"), " ").replace(Regex("\\s+"), " ").trim()
        return if (x.length in 3..48 && Regex("[a-z][a-z ,'-]*").matches(x)) x.trimEnd(',', ' ', '-') else ""
    }

    fun marked(text: String, say: String): String = mark(say).let { if (it.isEmpty()) text else "[$it] $text" }

    /** Intonations offered by hand: the mark and its names. */
    val MARKS = listOf(
        Triple("", "Без указаний", "None"), Triple("cheerful", "Весело", "Cheerful"), Triple("laughing", "Со смехом", "Laughing"), Triple("sarcastic", "С сарказмом", "Sarcastic"),
        Triple("deadpan", "Невозмутимо", "Deadpan"), Triple("angry", "Сердито", "Angry"), Triple("furious, shouting", "В ярости, крича", "Furious, shouting"),
        Triple("scared", "Испуганно", "Scared"), Triple("whispering", "Шёпотом", "Whispering"), Triple("surprised", "Удивлённо", "Surprised"), Triple("sad", "Грустно", "Sad"),
        Triple("crying", "Плача", "Crying"), Triple("tired", "Устало", "Tired"), Triple("tender", "Нежно", "Tender"), Triple("pompous", "С пафосом", "Pompous"),
        Triple("excited", "Восторженно", "Excited"), Triple("mysterious", "Загадочно", "Mysterious"), Triple("out of breath", "Запыхавшись", "Out of breath")
    )

    fun markName(say: String, ru: Boolean): String = MARKS.firstOrNull { it.first == say }?.let { if (ru) it.second else it.third } ?: say

    // ---------- requests ----------

    /**
     * Lines of one voice in one request wherever they stand (a dialogue would otherwise take a request for every turn), at most
     * [maxChars] letters each. The scenes of a chunk go in order, but not next to each other.
     */
    fun chunks(says: List<String>, voices: List<String>, maxChars: Int = GeminiVoice.CHUNK_CHARS): List<GeminiVoice.Chunk> =
        says.indices.filter { says[it].isNotBlank() }.groupBy { voices[it] }.flatMap { (v, at) ->
            val out = mutableListOf<MutableList<Int>>()
            var len = 0
            for (i in at) {
                if (out.isEmpty() || len + says[i].length > maxChars) { out += mutableListOf<Int>(); len = 0 }
                out.last() += i
                len += says[i].length + 1
            }
            out.map { GeminiVoice.Chunk(v, it) }
        }
}
