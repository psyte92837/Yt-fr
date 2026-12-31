/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import com.grack.nanojson.JsonParser
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.io.File
import java.io.IOException
import java.util.Locale

/** "Top songs on Shorts" charts: names, the built-in list, answers of YouTube, files (pure). */
object ShortsChart {
    const val GLOBAL = "Global"

    /** One playlist of the channel "YouTube Music Global Charts"; [place] is the English country name or [GLOBAL]. */
    data class Chart(val place: String, val weekly: Boolean, val id: String) {
        val url get() = "https://www.youtube.com/playlist?list=$id"
    }

    data class Track(val id: String, val title: String, val artist: String, val durSec: Long) {
        val url get() = "https://www.youtube.com/watch?v=$id"
    }

    private val NAME = Regex("""^(Daily|Weekly) Top Songs on Shorts\s*[-–—:]\s*(.+)$""", RegexOption.IGNORE_CASE)
    private const val PREFIX = "PL4fGSI1pDJn"

    /** Place | daily | weekly, ids without [PREFIX]; as of 31.12.2026. A chart that no longer opens is found again by its name. */
    private const val BUILT_IN = """
        Global|5zxUTEGNA74l6oct9Cqc4R|6H1adzIM6ez64e8bHXKNTj
        Argentina|4mBpt3zG-xnNwOQ0nOCo4U|5zxnspHIXA_iQXOlBSeKYP
        Australia|7kZuekY9f5eZaIie7eEjn8|70EsbDkgcw2r1OjdchJJGy
        Brazil|5ftg9SJcQyto3dS8E5H6Eb|7KfAWJvGlHNnEr61GUvsC6
        Canada|7PEaikb6gn1D7ncX5L07kp|6OY3NoB2694buhpylgrLwq
        Colombia|6EeHInLdHNrAe_qJUgshQR|6CYoNTSIQfGTe5JQ0VMMfg
        Egypt|5mBs8q78UMegXSRS8GH8Dx|5wJU0rruX399BcxR5P0Vmf
        France|5dSb0U60Mucx8YIgc30RLY|7Z0WmKAKubxUYXurWKWerK
        Germany|6KpUp29z7KoZLWXnDgp5aw|6p0dtgsqsuMFfiG2mf5osU
        India|5xvqrIYJwdirv_Eca0TDWd|5EB4BFN_1O3pe5ox2Kufvk
        Indonesia|5hLYQ0p7MA8Q-Ton9hrKvO|6psGUp1t9Htd5FdvvE0jD6
        Japan|5Rog-YRi7TSMg3KfpsDMnI|5r5mDEEb63gTrvZVrbBOck
        Mexico|6eGuqtFWQxwQ4P4xp32wqx|5EXDqT666Ob6Y9b64cEQLG
        Nigeria|72lL9z78Dj3R4oPXTV4oMP|4dzGXaQGR0UgSHIB7JPuYF
        Philippines|5Gu29EjFrnwRVgFGtVAkkZ|6hxgWPrXItmQU9HA_JYCNL
        Saudi Arabia|7Mjhxs6YkpkBRul9LwPJu-|5SwdEKmnCnl1FPCbJERr7U
        South Korea|4oJ3H-ggbThNvEuMVN9whP|4mJcF9T0qw-h-gUobHcNVU
        Thailand|5Ho5rB6yVMecAuRvcTX1ww|7rHBbGax4Ezu3-66w2Tt_M
        Turkey|59hyJwXYE-_65OUiNdtnjO|48eLKe4-ToW1youy18Othb
        United Arab Emirates|7KCj2UUHVqWmOESTE682Z0|7LkmIoJATRNK91fpzw2YFT
        United Kingdom|7wzAaPn5CfWnjPF_Sh0_cW|7fTyzpT2tTU8Eg96v93qLL
        United States|4XZgmK_9TcrUoxgcQK7zwu|4lISEuwIR4tT5JVua7Gyi7
        Vietnam|66oj3wfkUCrj-5IW8hdG6q|5ZX1xC8VHIeVzpIZg6lBpa
    """

    val builtIn: List<Chart> by lazy {
        BUILT_IN.trim().lines().map { it.trim().split('|') }.flatMap { (place, day, week) -> listOf(Chart(place, false, PREFIX + day), Chart(place, true, PREFIX + week)) }
    }

    /** The chart a playlist of the channel is, by its English name; null for the channel's other charts. */
    fun of(id: String, title: String): Chart? = NAME.find(title.trim())?.let { Chart(it.groupValues[2].trim(), it.groupValues[1].equals("weekly", true), id) }

    fun find(list: List<Chart>, place: String, weekly: Boolean): Chart? = list.firstOrNull { it.weekly == weekly && it.place.equals(place, true) }

    /** [fresh] charts over the [old] ones: a chart missing from the new list stays. */
    fun merge(old: List<Chart>, fresh: List<Chart>): List<Chart> = (fresh + old).distinctBy { it.place.lowercase() to it.weekly }

    // ---------- countries ----------

    /** Names that Java knows differently in some versions. */
    private val ALIASES = mapOf("turkey" to "TR", "south korea" to "KR", "united arab emirates" to "AE", "hong kong" to "HK", "czech republic" to "CZ", "czechia" to "CZ")
    private val codes by lazy { Locale.getISOCountries().associateBy { Locale("", it).getDisplayCountry(Locale.ENGLISH).lowercase() } + ALIASES }

    /** ISO code of a place; "" for the whole world and unknown names. */
    fun code(place: String): String = codes[place.lowercase()].orEmpty()

    fun flag(code: String): String = if (code.length != 2) "" else code.uppercase().map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

    /** "🇺🇸 США" in [lang]; [world] names the global chart. */
    fun label(place: String, lang: String, world: String): String {
        if (place.equals(GLOBAL, true)) return world
        val c = code(place)
        return if (c.isEmpty()) place else flag(c) + " " + Locale("", c).getDisplayCountry(Locale(lang)).ifBlank { place }
    }

    /** Places in the order of the list: the world, then countries by their [label]. */
    fun places(list: List<Chart>, label: (String) -> String): List<String> =
        list.map { it.place }.distinctBy { it.lowercase() }.sortedWith(compareBy({ !it.equals(GLOBAL, true) }, { label(it).substringAfter(' ').lowercase() }))

    /** The chart shown first: of the phone's [country], else of the world. */
    fun home(list: List<Chart>, country: String): String = list.firstOrNull { country.isNotBlank() && code(it.place).equals(country, true) }?.place ?: GLOBAL

    // ---------- answers of YouTube ----------

    private fun at(o: Any?, vararg path: String): Any? = path.fold(o) { x, k -> (x as? Map<*, *>)?.get(k) }

    /** Every text under a key of [keys], in the order of the page. */
    private fun texts(o: Any?, keys: Set<String>, out: MutableList<String> = ArrayList()): List<String> {
        when (o) {
            is Map<*, *> -> for ((k, v) in o) if (k in keys && v is String) out += v else texts(v, keys, out)
            is List<*> -> o.forEach { texts(it, keys, out) }
        }
        return out
    }

    private fun lockups(answer: Any?) = ShortsCards.all(answer, setOf("lockupViewModel")).map { it.second }
    private fun title(o: Map<*, *>) = at(o, "metadata", "lockupMetadataViewModel", "title", "content")?.toString().orEmpty()

    fun charts(answer: Any?): List<Chart> = lockups(answer).mapNotNull { o -> of(o["contentId"]?.toString() ?: return@mapNotNull null, title(o)) }

    fun hasPlaylists(answer: Any?): Boolean = lockups(answer).isNotEmpty()

    fun tracks(answer: Any?): List<Track> = lockups(answer).mapNotNull { o ->
        val id = o["contentId"]?.toString()?.takeIf { it.length == 11 } ?: return@mapNotNull null
        val by = texts(at(o, "metadata", "lockupMetadataViewModel", "metadata"), setOf("content")).firstOrNull().orEmpty()
        Track(id, title(o), by.removeSuffix(" - Topic"), texts(o["contentImage"], setOf("text")).firstNotNullOfOrNull { seconds(it) } ?: -1)
    }.distinctBy { it.id }

    /** "3:15", "1:02:03"; null — not a length. */
    fun seconds(s: String): Long? = if (!Regex("""\d{1,2}(:\d{2}){1,2}""").matches(s.trim())) null else s.trim().split(':').fold(0L) { a, x -> a * 60 + x.toLong() }

    /** Page tokens in the order of the page: the first belongs to the list, a later one may be the channel's header. */
    fun tokens(answer: Any?): List<String> = ShortsCards.all(answer, setOf("continuationItemRenderer"))
        .mapNotNull { (_, o) -> at(o, "continuationEndpoint", "continuationCommand", "token")?.toString() }

    fun visitor(answer: Any?): String = at(answer, "responseContext", "visitorData")?.toString().orEmpty()

    /** Why YouTube shows no page ("The playlist does not exist."); "" — no reason given. */
    fun alert(answer: Any?): String = texts(at(answer, "alerts"), setOf("text", "simpleText")).firstOrNull().orEmpty()

    /** "569K Shorts" in the header of a sound: how many use it; −1 — not told. */
    fun soundUses(answer: Any?): Long = texts(at(answer, "header"), setOf("content"))
        .firstOrNull { Regex("""[\d.,]+\s*[KMB]?\s+Shorts?""").matches(it.trim()) }?.let { ShortsCards.views(it) } ?: -1

    /** Parameter of the page "Shorts with the sound of the video [id]". */
    fun soundBytes(id: String): ByteArray {
        val v = id.toByteArray(Charsets.US_ASCII)
        require(v.size == 11) { "not a video id: $id" }
        fun field(tag: Int, b: ByteArray) = byteArrayOf(tag.toByte(), b.size.toByte()) + b
        val ids = field(0x0A, v) + field(0x12, v) + field(0x1A, v)
        return byteArrayOf(0xF2.toByte(), 0x05) + field(0x0A, field(0x12, ids)).let { byteArrayOf(it.size.toByte()) + it }
    }

    /** Words to look for a song by: no "(Official Video)" and the like. */
    fun searchName(t: Track): String {
        val name = t.title.replace(Regex("""[(\[][^)\]]*(official|video|audio|lyric|visuali[sz]er|clip)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), " ").replace(Regex("""\s+"""), " ").trim()
        return if (t.artist.isBlank() || name.contains(t.artist, true)) name else "$name ${t.artist}"
    }

    /** The chart as a text to copy or send. */
    fun text(head: String, tracks: List<Track>): String = head + "\n\n" +
        tracks.mapIndexed { i, t -> "${i + 1}. ${t.title}" + (if (t.artist.isBlank()) "" else " — ${t.artist}") + "\n${t.url}" }.joinToString("\n")

    // ---------- files ----------

    fun chartsJson(l: List<Chart>): JSONArray = JSONArray().also { a -> l.forEach { a.put(JSONObject().put("place", it.place).put("weekly", it.weekly).put("id", it.id)) } }

    fun chartsFrom(a: JSONArray): List<Chart> = (0 until a.length()).map { a.getJSONObject(it) }.map { Chart(it.getString("place"), it.getBoolean("weekly"), it.getString("id")) }

    fun tracksJson(l: List<Track>): JSONArray = JSONArray().also { a -> l.forEach { a.put(JSONObject().put("id", it.id).put("title", it.title).put("artist", it.artist).put("dur", it.durSec)) } }

    fun tracksFrom(a: JSONArray): List<Track> = (0 until a.length()).map { a.getJSONObject(it) }.map { Track(it.getString("id"), it.getString("title"), it.optString("artist"), it.optLong("dur", -1)) }
}

/** YouTube has no such page (not a network failure). */
internal class NoPage(m: String) : Exception(m)

/** Requests for pages of YouTube, without the app around them: the live test sends the same ones. */
internal object ShortsWeb {
    private const val CHANNEL = "UCrKZcyOJVWnJ60zM1XWllNw"
    private const val PLAYLISTS_TAB = "EglwbGF5bGlzdHPyBgQKAkIA"

    private const val VERSION = "2.20261220.00.00"
    /** The same service under two names: a phone that cannot find one often finds the other. */
    private val HOSTS = listOf("www.youtube.com", "youtubei.googleapis.com", "www.youtube.com", "youtubei.googleapis.com")

    /** [call] with the next host after a failure of the network, with a short pause between the rounds. */
    fun <T> retrying(pauseMs: Long = 1500, note: (String) -> Unit = {}, call: (String) -> T): T {
        for ((n, h) in HOSTS.withIndex()) {
            try {
                return call(h)
            } catch (e: IOException) {
                note("$h: ${e.javaClass.simpleName}: ${e.message}")
                if (e is java.io.InterruptedIOException && e !is java.net.SocketTimeoutException || n == HOSTS.lastIndex) throw e
                if (n == 1) Thread.sleep(pauseMs)
            }
        }
        error("no hosts")
    }

    fun channel(): JSONObject.() -> Unit = { put("browseId", CHANNEL).put("params", PLAYLISTS_TAB) }
    fun playlist(id: String): JSONObject.() -> Unit = { put("browseId", "VL$id") }
    fun sound(id: String): JSONObject.() -> Unit = { put("browseId", "FEsfv_audio_pivot").put("params", ShortsChart.soundBytes(id).toByteString().base64()) }
    fun next(token: String): JSONObject.() -> Unit = { put("continuation", token) }

    /** The page of a Short: it names the song that is heard in it. */
    fun reel(country: String, id: String): Any? = post("reel/reel_item_watch", country, "") {
        put("playerRequest", JSONObject().put("videoId", id)).put("disablePlayerResponse", true)
    }

    /**
     * One page, always in English: the names of the charts are translated otherwise. [visitor] of the first
     * page goes with the next ones — without it YouTube answers with an empty page.
     */
    fun browse(country: String, visitor: String, put: JSONObject.() -> Unit): Any? = post("browse", country, visitor, put)

    private fun post(what: String, country: String, visitor: String, put: JSONObject.() -> Unit): Any? {
        // the version is read from www.youtube.com: when the phone does not find that server, a known one will do
        val version = runCatching { YoutubeParsingHelper.getClientVersion() }.getOrDefault(VERSION)
        val client = JSONObject().put("clientName", "WEB").put("clientVersion", version).put("hl", "en").put("gl", country)
        if (visitor.isNotEmpty()) client.put("visitorData", visitor)
        val body = JSONObject().put("context", JSONObject().put("client", client)).apply(put).toString().toByteArray()
        val headers = mapOf("Content-Type" to listOf("application/json"), "Origin" to listOf("https://www.youtube.com"), "Referer" to listOf("https://www.youtube.com"),
            "X-YouTube-Client-Name" to listOf("1"), "X-YouTube-Client-Version" to listOf(version))
        val r = retrying(note = { L.w("charts", it) }) { host -> NewPipe.getDownloader().post("https://$host/youtubei/v1/$what?prettyPrint=false", headers, body) }
        val code = r.responseCode()
        if (code == 400 || code == 404) throw NoPage("HTTP $code")
        if (code != 200) throw IOException("YouTube: HTTP $code")
        return JsonParser.`object`().from(r.responseBody())
    }
}

/** Loads the charts and the Shorts of a sound; the last loaded charts stay on the phone. */
object ShortsCharts {
    private const val PAGES = 40
    private const val LIST_DAYS = 7
    /** A chart changes once a day: a younger copy is shown without asking again. */
    const val FRESH_MS = 3 * 3_600_000L

    class Saved(val at: Long, val tracks: List<ShortsChart.Track>)

    class Sound(val cards: List<ShortsCards.Card>, val uses: Long, val next: String?, val visitor: String)

    private val dir get() = File(Lumen.app.filesDir, "lumen_charts").also { it.mkdirs() }
    private val listFile get() = File(dir, "charts.json")

    /** A failure in plain words. */
    fun message(e: Throwable): String = if (generateSequence(e) { it.cause }.take(6).any { it is java.net.UnknownHostException })
        t("Телефон не находит сервер YouTube: пропал интернет или мешает VPN либо частный DNS. Проверьте связь и нажмите «Повторить».",
            "The phone cannot find YouTube's server: no internet, or a VPN or private DNS is in the way. Check the connection and tap \"Retry\".") else YtBlock.message(e)

    private fun browse(visitor: String = "", put: JSONObject.() -> Unit): Any? {
        Par.gate()
        return ShortsWeb.browse(ServiceList.YouTube.contentCountry.countryCode, visitor, put)
    }

    /** The song YouTube names in the video [id]; null — its own sound. Worker thread. */
    fun songOf(id: String): SourceSong? {
        Par.gate()
        return SourceSong.from(ShortsWeb.reel(ServiceList.YouTube.contentCountry.countryCode, id), id)
    }

    // ---------- the list of charts ----------

    fun list(): List<ShortsChart.Chart> {
        val saved = runCatching { ShortsChart.chartsFrom(JSONObject(listFile.readText()).getJSONArray("charts")) }.getOrDefault(emptyList())
        return ShortsChart.merge(ShortsChart.builtIn, saved)
    }

    fun listIsOld(): Boolean = System.currentTimeMillis() - listFile.lastModified() > LIST_DAYS * 86_400_000L

    /** Reads all playlists of the channel: new countries and changed links. */
    fun refreshList(): List<ShortsChart.Chart> {
        var o = browse(put = ShortsWeb.channel())
        val visitor = ShortsChart.visitor(o)
        val found = ArrayList<ShortsChart.Chart>()
        var pages = 0
        while (ShortsChart.hasPlaylists(o) && ++pages <= PAGES) {
            BgTasks.checkpoint()
            found += ShortsChart.charts(o)
            val next = ShortsChart.tokens(o).firstOrNull() ?: break
            o = browse(visitor, ShortsWeb.next(next))
        }
        L.i("charts", "channel: ${found.size} charts of Shorts on $pages pages")
        if (found.isEmpty()) throw IOException(t("Список чартов на канале YouTube не прочитан", "The list of charts on the YouTube channel could not be read"))
        val all = ShortsChart.merge(list(), found)
        listFile.writeText(JSONObject().put("charts", ShortsChart.chartsJson(all)).toString())
        return all
    }

    // ---------- one chart ----------

    private fun file(place: String, weekly: Boolean) = File(dir, sha1(place.lowercase()).take(12) + if (weekly) "_week.json" else "_day.json")

    fun saved(place: String, weekly: Boolean): Saved? = runCatching {
        val o = JSONObject(file(place, weekly).readText())
        Saved(o.getLong("at"), ShortsChart.tracksFrom(o.getJSONArray("tracks")))
    }.getOrNull()?.takeIf { it.tracks.isNotEmpty() }

    private fun read(c: ShortsChart.Chart): List<ShortsChart.Track> {
        val o = browse(put = ShortsWeb.playlist(c.id))
        return ShortsChart.tracks(o).ifEmpty { throw NoPage(ShortsChart.alert(o).ifBlank { "empty chart" }) }
    }

    /** The chart from YouTube; when its link does not open, the channel is searched for the chart by name. */
    fun load(place: String, weekly: Boolean): Saved {
        val c = ShortsChart.find(list(), place, weekly) ?: throw IOException(t("Такого чарта нет", "There is no such chart"))
        val tracks = try {
            read(c)
        } catch (e: NoPage) {
            L.w("charts", "$place weekly=$weekly ${c.id}: ${e.message}, looking on the channel")
            val now = ShortsChart.find(refreshList(), place, weekly)
            if (now == null || now.id == c.id) throw IOException(t("YouTube сейчас не показывает этот чарт", "YouTube does not show this chart now") + " (${e.message})")
            read(now)
        }
        return Saved(System.currentTimeMillis(), tracks).also {
            file(place, weekly).writeText(JSONObject().put("at", it.at).put("tracks", ShortsChart.tracksJson(tracks)).toString())
        }
    }

    // ---------- Shorts with a sound ----------

    fun sound(id: String): Sound {
        val o = browse(put = ShortsWeb.sound(id))
        return Sound(ShortsCards.cards(o).filter { it.id != id }, ShortsChart.soundUses(o), ShortsChart.tokens(o).lastOrNull(), ShortsChart.visitor(o))
    }

    fun more(s: Sound): Sound {
        val token = s.next ?: return s
        val o = browse(s.visitor, ShortsWeb.next(token))
        val new = ShortsCards.cards(o)
        return Sound((s.cards + new).distinctBy { it.id }, s.uses, ShortsChart.tokens(o).lastOrNull()?.takeIf { new.isNotEmpty() }, s.visitor)
    }
}
