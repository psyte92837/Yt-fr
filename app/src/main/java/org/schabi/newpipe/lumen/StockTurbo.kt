/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/** A fragment of the text with its search words and the stock file [picked] for it ([file] once downloaded). */
data class StockFrag(val say: String, val query: String = "", val picked: StockClip? = null, val file: String = "")

/** One search in a stock catalog. */
data class StockQuery(
    val source: String, val photo: Boolean, val text: String, val aspect: StudioAspect?, val lang: String = "", val page: Int = 1
)

/** Why a stock service gave nothing; the user can do something about each. */
enum class StockFail { NO_KEY, BAD_KEY, LIMIT, BLOCKED, FAILED }

class StockException(val source: String, val why: StockFail) : Exception("$source: $why")

/**
 * StockTurbo: stock footage for every fragment of a text. The ways of working with Pexels and Pixabay follow
 * MoneyPrinterTurbo (https://github.com/harry0703/MoneyPrinterTurbo, MIT, © 2024 Harry): search words in the order of
 * the text, several keys taken in turn, a day's cache of the searches, the smallest file that fills the frame, no
 * repeats, the next result when a download fails, the source kept with every file. Pure logic; the network part is in
 * [StudioBroll].
 */
object StockTurbo {
    const val VIDEO = "video"
    const val PHOTO = "photo"
    const val ANY = "any"
    /** A day: the catalogs change slowly, and Pixabay asks to keep the answers that long. */
    const val CACHE_MS = 24 * 3_600_000L
    const val MAX_FRAGS = 40
    /** Results tried for a fragment when a download fails. */
    const val TRIES = 3

    /** Keys typed with commas, spaces or on lines of their own. */
    fun keys(raw: String?): List<String> = raw.orEmpty().split(',', ';', ' ', '\n', '\t').map { it.trim() }.filter { it.length >= 10 }.distinct()

    /** [keys] from number [turn] on: every request starts with the next key, the others are spares. */
    fun turn(keys: List<String>, turn: Int): List<String> {
        if (keys.size < 2) return keys
        val k = Math.floorMod(turn, keys.size)
        return keys.drop(k) + keys.take(k)
    }

    /** What went wrong by the answer; null when it is a normal one. */
    fun failure(code: Int, contentType: String, body: String): StockFail? {
        val html = "html" in contentType.lowercase()
        val low = body.take(4000).lowercase()
        return when {
            html && ("just a moment" in low || "challenge-platform" in low) -> StockFail.BLOCKED
            code == 401 || code == 400 && "api key" in low -> StockFail.BAD_KEY
            code == 429 -> StockFail.LIMIT
            code == 403 -> StockFail.BLOCKED
            code !in 200..299 || html -> StockFail.FAILED
            else -> null
        }
    }

    /** The next key may help. */
    fun nextKey(why: StockFail) = why == StockFail.BAD_KEY || why == StockFail.LIMIT

    private val PEXELS_LANGS = listOf("en-US", "pt-BR", "es-ES", "ca-ES", "de-DE", "it-IT", "fr-FR", "sv-SE", "id-ID", "pl-PL", "ja-JP", "zh-CN", "ko-KR",
        "th-TH", "nl-NL", "hu-HU", "vi-VN", "cs-CZ", "da-DK", "fi-FI", "uk-UA", "el-GR", "ro-RO", "nb-NO", "sk-SK", "tr-TR", "ru-RU")
    private val PIXABAY_LANGS = setOf("cs", "da", "de", "en", "es", "fr", "id", "it", "hu", "nl", "no", "pl", "pt", "ro", "sk", "fi", "sv", "tr", "vi", "th",
        "bg", "ru", "el", "ja", "ko", "zh")

    fun pexelsLang(lang: String): String = PEXELS_LANGS.firstOrNull { it.substringBefore('-') == lang }.orEmpty()
    fun pixabayLang(lang: String): String = lang.takeIf { it in PIXABAY_LANGS }.orEmpty()

    fun fragments(text: String): List<StockFrag> = StudioFilm.cut(text).take(MAX_FRAGS).map { StockFrag(it) }

    /** Search words without AI: the longest words of the fragment, in their order. */
    fun localQuery(say: String): String {
        val words = Studio.tokens(say).map { StudioWords.clean(it).lowercase() }.filter { it.any(Char::isLetter) && !StudioWords.isStop(it) }.distinct()
        val keep = words.sortedByDescending { it.length }.take(2)
        return words.filter { it in keep }.joinToString(" ")
    }

    /** How long a fragment sounds, ms. */
    fun needMs(say: String): Long = max(2000L, StudioFilm.syllables(say) * 200L)

    fun termLines(frags: List<StockFrag>): String = frags.mapIndexed { i, f -> "${i + 1}. ${f.say}" }.joinToString("\n")

    /** Search words of the fragments from {"terms":[{"n":1,"q":"…"}]}; null when there are none. */
    fun parseTerms(reply: String, count: Int): Map<Int, String>? {
        val a = JsonText.firstObject(reply)?.let { runCatching { JSONObject(it).optJSONArray("terms") }.getOrNull() } ?: return null
        val out = HashMap<Int, String>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i)
            val n = (o?.optInt("n", i + 1) ?: (i + 1)) - 1
            val q = (o?.optString("q") ?: a.optString(i)).trim().replace(Regex("\\s+"), " ").take(80)
            if (n in 0 until count && q.isNotEmpty()) out[n] = q
        }
        return out.ifEmpty { null }
    }

    fun id(c: StockClip) = c.source + ":" + (if (c.photo) "p" else "") + c.id

    /** The order to try the results of a fragment: footage before photos, the best shape and length first, repeats last. */
    fun order(hits: List<StockClip>, aspect: StudioAspect, say: String, used: Set<String>): List<StockClip> {
        val ranked = hits.distinctBy { id(it) }.groupBy { it.photo }.toSortedMap()
            .flatMap { (_, l) -> StudioStock.rank(l, aspect, needMs(say)) }
        return ranked.filter { id(it) !in used } + ranked.filter { id(it) in used }
    }

    /** Catalogs to search for [kind] among the chosen [on]: (source, photos). [COMMONS_FREE] stands for both catalogs without a key. */
    fun plan(kind: String, on: Set<String>): List<Pair<String, Boolean>> = buildList {
        if (kind != PHOTO) {
            listOf(StudioStock.PEXELS, StudioStock.PIXABAY).filter { it in on }.forEach { add(it to false) }
            if (COMMONS_FREE in on) add(StudioStock.COMMONS to false)
        }
        if (kind != VIDEO) {
            listOf(StudioStock.PEXELS, StudioStock.PIXABAY).filter { it in on }.forEach { add(it to true) }
            if (COMMONS_FREE in on) add(StudioStock.OPENVERSE to true)
        }
    }

    const val COMMONS_FREE = "free"

    fun keyless(source: String) = source == StudioStock.COMMONS || source == StudioStock.OPENVERSE

    /**
     * [plan] in the order of asking: the catalogs without a key allow few searches (Openverse: 10 a day), so they
     * are asked only when the ones with a key found nothing.
     */
    fun rounds(plan: List<Pair<String, Boolean>>): List<List<Pair<String, Boolean>>> =
        plan.partition { !keyless(it.first) }.toList().filter { it.isNotEmpty() }

    /**
     * The script edited as text has no stock files: they come back from the [saved] one by the words of the scene.
     * [exists] = the file is still on the phone.
     */
    fun attach(s: SScript, saved: SScript?, exists: (String) -> Boolean): SScript {
        val left = saved?.scenes.orEmpty().filter { it.broll.isNotBlank() || it.media.isNotBlank() }.toMutableList()
        if (left.isEmpty()) return s
        return s.copy(scenes = s.scenes.map { sc ->
            val o = left.firstOrNull { Studio.tokens(it.say) == Studio.tokens(sc.say) } ?: return@map sc
            left -= o
            val here = o.media.isNotBlank() && exists(o.media)
            sc.copy(broll = o.broll, brollMode = o.brollMode, media = if (here) o.media else "", credit = if (here) o.credit else "")
        })
    }

    /** The fragments as a Studio script: the stock file is the picture of its scene. */
    fun script(title: String, frags: List<StockFrag>): SScript = SScript(title, frags.map { f ->
        val c = f.picked.takeIf { f.file.isNotBlank() }
        SScene(f.say, broll = f.query, brollMode = "full", media = if (c != null) f.file else "",
            credit = c?.let { StudioStock.credit(it) }.orEmpty())
    })

    fun credits(frags: List<StockFrag>): String = frags.mapNotNull { f -> f.picked?.let { StudioStock.credit(it) } }.distinct().joinToString("\n")

    fun toJson(frags: List<StockFrag>): String = JSONArray().apply {
        frags.forEach { f ->
            put(JSONObject().put("say", f.say).put("query", f.query).put("file", f.file).apply { f.picked?.let { put("picked", clipJson(it)) } })
        }
    }.toString()

    fun fromJson(s: String): List<StockFrag> = runCatching {
        val a = JSONArray(s)
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
            val say = o.optString("say").trim()
            if (say.isEmpty()) null else StockFrag(say, o.optString("query"), o.optJSONObject("picked")?.let { clipOf(it) }, o.optString("file"))
        }
    }.getOrDefault(emptyList())

    private fun clipJson(c: StockClip) = JSONObject().put("source", c.source).put("id", c.id).put("urls", JSONArray(c.urls)).put("thumb", c.thumb)
        .put("w", c.width).put("h", c.height).put("ms", c.durMs).put("title", c.title).put("creator", c.creator).put("license", c.license)
        .put("landing", c.landing).put("photo", c.photo)

    private fun clipOf(o: JSONObject): StockClip? {
        val u = o.optJSONArray("urls") ?: return null
        return StockClip(o.optString("source"), o.optString("id"), (0 until u.length()).map { u.optString(it) }.filter { it.startsWith("https://") }, o.optString("thumb"),
            o.optInt("w"), o.optInt("h"), o.optLong("ms"), o.optString("title"), o.optString("creator"), o.optString("license"), o.optString("landing"),
            o.optBoolean("photo")).takeIf { it.urls.isNotEmpty() && it.id.isNotBlank() }
    }

    const val TEXT_PROMPT = "Write the voice-over of a short video on the subject below in {lang}: about {words} words, 6-9 short sentences. " +
        "The first sentence hooks the viewer, the last one sums up. Say only well-known facts; give no numbers you are not sure of. " +
        "Every sentence must have something that can be shown on camera. No headings, no directions, no emoji.\n" +
        "Return strict JSON: {\"text\":\"…\"}\n\nSubject: {topic}"

    /** The text of the answer to [TEXT_PROMPT]. */
    fun parseText(reply: String): String? =
        JsonText.firstObject(reply)?.let { runCatching { JSONObject(it).optString("text") }.getOrNull() }?.trim()?.ifEmpty { null }

    const val TERMS_PROMPT = "You pick search words for stock footage sites (Pexels, Pixabay). Below are the numbered fragments of a video's text, in order.\n" +
        "For every fragment give one ENGLISH search phrase of 1-3 words naming what the camera can really see at that moment: a person, thing, action or place. " +
        "No abstract ideas, no names of people or brands. Neighbouring fragments must get different shots; keep to the subject of the video.\n" +
        "Subject: {topic}\nReturn strict JSON: {\"terms\":[{\"n\":1,\"q\":\"ocean waves\"}]}\n\nFragments:\n{items}"
}
