/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/*
 * "🎯 Footage by the meaning" of the Cuts: Gemini watches the found videos by their links, lists their shots and
 * names the shots that show what every phrase of the voice-over is about. Pure logic; the requests are in
 * StudioFootageLoad.kt.
 */

/** A shot of a watched video that fits phrase [scene] (0-based) by [fit] of 100. */
data class FPick(val scene: Int, val url: String, val fromMs: Long, val toMs: Long, val fit: Int, val what: String, val text: Boolean = false) {
    val ms: Long get() = toMs - fromMs
}

/** A chosen shot kept with the words it was chosen for, so it finds its scene again after a new layout. */
data class SAim(val say: String, val clip: String, val url: String, val fromMs: Long, val toMs: Long, val fit: Int, val what: String) {
    val ms: Long get() = toMs - fromMs
}

object StudioFootage {
    const val QUERIES = "studio_cuts_queries"
    const val WATCH = "studio_cuts_watch"
    const val SYSTEM = "You are a video editor who picks footage for a voice-over. Judge only by what is seen. Answer with JSON only."

    /** Added to the task of the text: something to say and something to show. */
    const val SCRIPT_RULE = "Каждая сцена — конкретика: факт, цифра, имя, дата, сравнение или история; ни одной фразы без содержания, но и не выдумывай цифры, в которых не уверен. " +
        "Говори о том, что можно показать в кадре: предметы, места, действия, люди."
    const val PROOF_ASK = "- Вычитай текст озвучки (say) как носитель языка: исправь ошибки, кривые обороты и бессмыслицу. Смысл, факты, цифры, число и порядок сцен не меняй."

    /** How many videos one search watches, each is one request to Gemini. */
    val COUNTS = listOf(2, 3, 5, 8, 12)
    const val COUNT = 5
    /** Longest video to watch, seconds. */
    val LENGTHS = listOf(60, 180, 600, 1200)
    const val MAX_SEC = 600
    /** Strictness: the least fit of a shot. */
    val FITS = listOf(30, 50, 70)
    const val FIT = 50
    /** Phrases in one request at most. */
    const val MAX_PHRASES = 60
    /** Shots of one scene at most, and the shortest piece worth a cut. */
    const val MAX_SHOTS = 3
    const val MIN_PIECE_MS = 1_200L

    /** Frames per second Gemini looks at: short videos closely, long ones cheaply. */
    fun fps(durMs: Long): Double = if (durMs in 1..90_000) 2.0 else if (durMs <= 300_000) 1.0 else 0.5

    fun phrases(says: List<String>): String = says.take(MAX_PHRASES).withIndex()
        .joinToString("\n") { (i, s) -> "[${i + 1}] " + s.replace(Regex("\\s+"), " ").trim().take(400) }

    private fun type(t: String) = JSONObject().put("type", t)
    private fun arr(o: JSONObject) = type("ARRAY").put("items", o)
    private fun obj(vararg p: Pair<String, JSONObject>) = type("OBJECT").put("properties", JSONObject().apply { p.forEach { put(it.first, it.second) } })
        .put("required", JSONArray(p.map { it.first })).put("propertyOrdering", JSONArray(p.map { it.first }))

    /** First all shots, then their numbers: a model gives the seconds of a cut better than of a "fitting moment". */
    val WATCH_SCHEMA: String get() = obj(
        "shots" to arr(obj("n" to type("INTEGER"), "from" to type("NUMBER"), "to" to type("NUMBER"), "what" to type("STRING"), "text" to type("BOOLEAN"))),
        "picks" to arr(obj("scene" to type("INTEGER"), "shot" to type("INTEGER"), "fit" to type("INTEGER")))
    ).toString()

    /** The rule of the language of the search queries; "" — none, as the prompt says. */
    fun langRule(lang: String): String {
        val l = VoiceLangs.ALL.firstOrNull { it.first == lang && lang.isNotEmpty() } ?: return ""
        return "\n\nЯЗЫК ПОИСКА (обязательно): все запросы пиши на языке «${l.second}» (${l.third}), даже если фразы озвучки, тема и пожелание написаны на другом языке. " +
            "Переводи смысл, а не слова; точные названия моделей, брендов, мест и имён пиши так, как их ищут на этом языке."
    }

    val QUERY_SCHEMA: String get() = obj("queries" to arr(type("STRING"))).toString()

    private fun root(s: String): JSONObject? = JsonText.firstObject(JsonFix.tidy(s))?.let { runCatching { JSONObject(it) }.getOrNull() }

    /** Seconds as a number or "1:23" → ms. */
    private fun ms(v: Any?): Long? = when (v) {
        is Number -> (v.toDouble() * 1000).toLong()
        is String -> v.trim().toDoubleOrNull()?.let { (it * 1000).toLong() } ?: StudioCuts.parseTime(v)
        else -> null
    }?.takeIf { it >= 0 }

    /**
     * Answer of a watched video: shots that fit the phrases (of [count]). Shots outside the video ([durMs], 0 = not
     * known) or without length are dropped. null — not that JSON; an empty list — nothing in the video fits.
     */
    fun parseWatch(s: String, url: String, count: Int, durMs: Long): List<FPick>? {
        val o = root(s) ?: return null
        val shots = o.optJSONArray("shots") ?: return null
        val by = HashMap<Int, FPick>()
        for (i in 0 until shots.length()) {
            val x = shots.optJSONObject(i) ?: continue
            val a = ms(x.opt("from")) ?: continue
            val b = (ms(x.opt("to")) ?: continue).let { if (durMs > 0) min(it, durMs) else it }
            if (b - a < 300) continue
            by[x.optInt("n", i + 1)] = FPick(-1, url, a, b, 0, x.optString("what").replace('\n', ' ').trim().take(120), x.optBoolean("text"))
        }
        val picks = o.optJSONArray("picks") ?: JSONArray()
        val out = LinkedHashMap<Pair<Int, Int>, FPick>()
        for (i in 0 until picks.length()) {
            val p = picks.optJSONObject(i) ?: continue
            val scene = p.optInt("scene") - 1
            val n = p.optInt("shot", -1)
            val shot = by[n] ?: continue
            if (scene !in 0 until count) continue
            out.putIfAbsent(scene to n, shot.copy(scene = scene, fit = p.optInt("fit").coerceIn(0, 100)))
        }
        return out.values.toList()
    }

    fun parseQueries(s: String): List<String>? {
        val a = root(s)?.optJSONArray("queries") ?: return null
        return (0 until a.length()).map { a.optString(it).replace(Regex("\\s+"), " ").trim().take(100) }.filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }.take(6).ifEmpty { null }
    }

    private fun over(a: FPick, b: FPick) = a.url == b.url && min(a.toMs, b.toMs) - max(a.fromMs, b.fromMs) > 200

    /**
     * Shots of every phrase, the best first, at most [MAX_SHOTS]. The best pairs are taken first; a shot shown
     * already goes to another phrase only when that one has nothing else. [noText] — shots with big text on them are out.
     */
    fun assign(count: Int, picks: List<FPick>, minFit: Int, noText: Boolean): List<List<FPick>> {
        val ok = picks.filter { it.scene in 0 until count && it.fit >= minFit && !(noText && it.text) }.sortedByDescending { it.fit }
        val out = List(count) { ArrayList<FPick>() }
        val taken = ArrayList<FPick>()
        fun take(p: FPick) { out[p.scene] += p; taken += p }
        // one shot for everyone first, then the second and the third ones
        for (round in 1..MAX_SHOTS) for (p in ok) if (out[p.scene].size < round && taken.none { over(it, p) }) take(p)
        for (p in ok) if (out[p.scene].isEmpty()) take(p)
        return out
    }

    // ---------- kept shots ----------

    fun toJson(aims: List<SAim>): String = JSONArray().apply {
        aims.forEach { put(JSONObject().put("say", it.say).put("clip", it.clip).put("url", it.url).put("from", it.fromMs).put("to", it.toMs).put("fit", it.fit).put("what", it.what)) }
    }.toString()

    fun fromJson(s: String): List<SAim> = runCatching {
        val a = JSONArray(s)
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { SAim(it.optString("say"), it.optString("clip"), it.optString("url"), it.optLong("from"), it.optLong("to"), it.optInt("fit"), it.optString("what")) }
            .filter { it.clip.isNotEmpty() && it.url.isNotEmpty() && it.ms > 0 }
    }.getOrDefault(emptyList())

    private fun bag(s: String): List<String> = Studio.tokens(s).map { Studio.norm(it) }.filter { it.isNotEmpty() }

    /**
     * Shots of every scene of [says]: found by the words they were chosen for, also when the director has split or
     * joined the phrases since. Parts of one split phrase start from different shots of it.
     */
    fun aimsFor(says: List<String>, aims: List<SAim>): List<List<SAim>> {
        if (aims.isEmpty()) return says.map { emptyList() }
        val groups = aims.groupBy { it.say }.map { (say, l) -> bag(say) to l }
        val used = HashMap<Int, Int>()
        return says.map { say ->
            val words = bag(say)
            if (words.isEmpty()) return@map emptyList()
            val set = words.toSet()
            val best = groups.indices.map { g ->
                val other = groups[g].first.toSet()
                val common = set.count { it in other }
                // the scene lies in the phrase, or the phrase in the scene
                g to if (common == 0) 0.0 else common.toDouble() / min(set.size, other.size)
            }.filter { it.second >= 0.6 }
            val top = best.maxOfOrNull { it.second } ?: return@map emptyList()
            val g = best.filter { it.second >= top - 0.01 }.maxByOrNull { (g, _) -> groups[g].first.count { it in set } }!!.first
            val l = groups[g].second
            val k = used.merge(g, 1, Int::plus)!! - 1
            l.indices.map { l[(it + k) % l.size] }
        }
    }

    /**
     * Pieces of a scene [totalMs] long from its [shots]: the fewest best ones that are long enough for their even
     * share; when none are, all of them (a piece then runs over the end of its shot). [pieces] > 0 — the author's
     * own number of pieces. Returns shot and the start of the piece in the video.
     */
    fun cut(shots: List<SAim>, totalMs: Long, pieces: Int = 0): List<Pair<SAim, Long>> {
        if (shots.isEmpty()) return emptyList()
        val most = max(1, min(shots.size.toLong(), totalMs / MIN_PIECE_MS).toInt())
        val n = if (pieces > 1) pieces else (1..most).firstOrNull { k -> shots.take(k).all { it.ms + 250 >= totalMs / k } } ?: most
        val each = totalMs / n
        val at = HashMap<Int, Long>()
        return (0 until n).map { i ->
            val k = i % shots.size
            val a = shots[k]
            val from = at[k] ?: a.fromMs
            at[k] = if (from + 2 * each <= a.toMs + 250) from + each else a.fromMs
            a to from
        }
    }
}

/** Choices of the Cuts kept between visits (those of a video in the look of "🎬 Clips"). */
/** Roles and intonations of a text of the Cuts: made once for a text ([of]) and kept while it is the same. */
data class CutsCast(val of: String, val roles: List<CastRole>, val who: List<String>, val say: List<String>) {
    fun json(): JSONObject = JSONObject().put("of", of).put("who", JSONArray(who)).put("say", JSONArray(say))
        .put("roles", JSONArray().apply { roles.forEach { put(JSONObject().put("name", it.name).put("gender", it.gender).put("about", it.about).put("voice", it.voice)) } })

    companion object {
        /** What the roles depend on: the text and the choices, but not the voices changed by hand. */
        fun key(says: List<String>, who: List<String>, o: CastOpt, narrator: String): String =
            (says + who + o.copy(comic = "").json().toString() + narrator).joinToString("\n").hashCode().toString()

        fun from(s: String?): CutsCast? = s?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { o ->
            fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            val r = o.optJSONArray("roles")
            CutsCast(o.optString("of"), if (r == null) emptyList() else (0 until r.length()).mapNotNull { r.optJSONObject(it) }
                .map { CastRole(it.optString("name"), it.optString("gender"), it.optString("about"), it.optString("voice")) }, list("who"), list("say"))
        }
    }
}

object CutsPrefs {
    private val p get() = Lumen.prefs
    /** The text is written by the author's prompt (false — the author's ready text). */
    var byPrompt: Boolean
        get() = p.getBoolean("cuts_by_prompt", true)
        set(v) = p.edit().putBoolean("cuts_by_prompt", v).apply()
    /** Said last, in the language of the script. */
    var tail: String
        get() = p.getString("cuts_tail", "") ?: ""
        set(v) = p.edit().putString("cuts_tail", v).apply()
    /** [tail] as it stands in the last written text. */
    var tailSaid: String
        get() = p.getString("cuts_tail_said", "") ?: ""
        set(v) = p.edit().putString("cuts_tail_said", v).apply()
    var proof: Boolean
        get() = p.getBoolean("cuts_proof", false)
        set(v) = p.edit().putBoolean("cuts_proof", v).apply()
    var proofSec: Int
        get() = p.getInt("cuts_proof_sec", 90)
        set(v) = p.edit().putInt("cuts_proof_sec", v).apply()
    /** "🎬 Make the video" finds the footage by itself. */
    var auto: Boolean
        get() = p.getBoolean("cuts_foot_auto", true)
        set(v) = p.edit().putBoolean("cuts_foot_auto", v).apply()
    /** New videos are searched on YouTube (false — only the author's ones are watched). */
    var search: Boolean
        get() = p.getBoolean("cuts_foot_search", true)
        set(v) = p.edit().putBoolean("cuts_foot_search", v).apply()
    var count: Int
        get() = p.getInt("cuts_foot_count", StudioFootage.COUNT)
        set(v) = p.edit().putInt("cuts_foot_count", v).apply()
    var maxSec: Int
        get() = p.getInt("cuts_foot_sec", StudioFootage.MAX_SEC)
        set(v) = p.edit().putInt("cuts_foot_sec", v).apply()
    var fit: Int
        get() = p.getInt("cuts_foot_fit", StudioFootage.FIT)
        set(v) = p.edit().putInt("cuts_foot_fit", v).apply()
    var noText: Boolean
        get() = p.getBoolean("cuts_foot_no_text", true)
        set(v) = p.edit().putBoolean("cuts_foot_no_text", v).apply()
    var wish: String
        get() = p.getString("cuts_foot_wish", "") ?: ""
        set(v) = p.edit().putString("cuts_foot_wish", v).apply()
    /** Language of the YouTube search for the footage, "" — Gemini chooses (half in English). */
    var searchLang: String
        get() = p.getString("cuts_foot_lang", "") ?: ""
        set(v) = p.edit().putString("cuts_foot_lang", v).apply()
    /** Model that watches the videos, "" — the one of "Clips". */
    var model: String
        get() = p.getString("cuts_foot_model", "") ?: ""
        set(v) = p.edit().putString("cuts_foot_model", v).apply()
    /** Blurred areas of the frame of the video (logos, watermarks). */
    var areas: List<RArea>
        get() = BlurAreas.from(p.getString("cuts_areas", null))
        set(v) = p.edit().putString("cuts_areas", BlurAreas.json(v)).apply()
    /** Sound of the clips under the voice, percent; 0 — silent. */
    var original: Int
        get() = p.getInt("cuts_original", 0).coerceIn(0, 100)
        set(v) = p.edit().putInt("cuts_original", v).apply()
    /** Several voices, intonations and a joking style. */
    var cast: CastOpt
        get() = CastOpt.from(p.getString("cuts_cast", null))
        set(v) = p.edit().putString("cuts_cast", v.json().toString()).apply()
    /** The roles given to the last text, with their voices ([CutsCast]). */
    var given: CutsCast?
        get() = CutsCast.from(p.getString("cuts_cast_given", null))
        set(v) = p.edit().putString("cuts_cast_given", v?.json()?.toString()).apply()
    /** Where the author's clip is glued in: "end", "start", "at" or "" (not at all). */
    var ending: String
        get() = p.getString("cuts_ending", "end") ?: "end"
        set(v) = p.edit().putString("cuts_ending", v).apply()
    var endingAt: Long
        get() = p.getLong("cuts_ending_at", 0)
        set(v) = p.edit().putLong("cuts_ending_at", v).apply()
}
