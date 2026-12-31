/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One video of a series: its page is ep_<id>.html, its voice — ep_<id>.wav next to the project. */
data class HtmlEpisode(
    val id: String, val name: String, val topic: String = "",
    /** The voice-over text, a paragraph per scene. */
    val text: String = "",
    /** The text and the words the present voice was made with; "" — there is no voice. */
    val voiced: String = "", val words: List<SWord> = emptyList(), val voiceMs: Long = 0,
    /** Who speaks: "mic", "file" or the name of a Gemini voice. */
    val voiceBy: String = "",
    val fit: HtmlShow.Fit = HtmlShow.Fit.AUTO,
    /** Length of the page set by hand, 0 = by its code. */
    val pageMs: Long = 0,
    val created: Long = 0, val saved: String = "",
    /** Who reads the paragraphs and how, for several voices. */
    val given: CutsCast? = null,
    /** Moments of the page the paragraphs belong to, by the script of the AI. */
    val marks: List<Long> = emptyList(),
    /** Title, description and tags for the post. */
    val post: String = "",
    /** Language the AI wrote the text in, "" — not known. */
    val lang: String = "",
    /** Music under the video ([musicPicker]) and its loudness in percent. */
    val music: String = "", val musicVol: Int = MusicMix.VOLUME
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("music", music).put("musicVol", musicVol).put("topic", topic).put("text", text).put("voiced", voiced)
        .put("words", JSONArray().apply { words.forEach { put(JSONArray().put(it.text).put(it.startMs).put(it.endMs)) } })
        .put("voiceMs", voiceMs).put("voiceBy", voiceBy).put("fit", fit.name).put("pageMs", pageMs).put("created", created).put("saved", saved)
        .put("marks", HtmlScript.marksJson(marks)).put("post", post).put("lang", lang).apply { given?.let { put("given", it.json()) } }

    companion object {
        fun of(o: JSONObject): HtmlEpisode? {
            val id = o.optString("id").ifBlank { return null }
            val w = o.optJSONArray("words") ?: JSONArray()
            return HtmlEpisode(id, o.optString("name"), o.optString("topic"), o.optString("text"), o.optString("voiced"),
                (0 until w.length()).mapNotNull { w.optJSONArray(it) }.map { SWord(it.optString(0), it.optLong(1), it.optLong(2)) },
                o.optLong("voiceMs"), o.optString("voiceBy"), HtmlShow.Fit.entries.firstOrNull { it.name == o.optString("fit") } ?: HtmlShow.Fit.AUTO,
                o.optLong("pageMs"), o.optLong("created"), o.optString("saved"),
                CutsCast.from(o.optJSONObject("given")?.toString()),
                o.optJSONArray("marks")?.let { a -> (0 until a.length()).map { a.optLong(it) } }.orEmpty(), o.optString("post"), o.optString("lang"), o.optString("music"), o.optInt("musicVol", MusicMix.VOLUME).coerceIn(0, 100))
        }
    }
}

/** A series of HTML5 videos with the same heroes; [templateId] — the episode whose page the next ones continue. */
data class HtmlProject(
    val id: String, val name: String, val aspect: StudioAspect, val episodes: List<HtmlEpisode> = emptyList(),
    val templateId: String = "", val updated: Long = 0,
    /** Several voices and intonations of the series. */
    val cast: CastOpt = CastOpt(),
    /** Heroes who already have a voice: it stays the same in every video. */
    val roles: List<CastRole> = emptyList(),
    /** Language of the voice-over ([VoiceLangs]), "" — that of the page. */
    val lang: String = "",
    /** Subtitles drawn over the page: "" or a style of [HtmlSubs]; [subY] — their height in the frame. */
    val subs: String = "", val subY: Double = 0.78,
    /** The author's words at the very end of every script. */
    val tail: String = "",
    /** The script is read once more by an editor. */
    val proof: Boolean = true
) {
    val template: HtmlEpisode? get() = episodes.firstOrNull { it.id == templateId } ?: episodes.firstOrNull()

    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("aspect", aspect.id).put("template", templateId).put("updated", updated)
        .put("lang", lang).put("subs", subs).put("subY", subY).put("tail", tail).put("proof", proof).put("cast", cast.json()).put("roles", CutsCast("", roles, emptyList(), emptyList()).json())
        .put("episodes", JSONArray().apply { episodes.forEach { put(it.json()) } })

    companion object {
        fun of(o: JSONObject): HtmlProject? {
            val id = o.optString("id").ifBlank { return null }
            val e = o.optJSONArray("episodes") ?: JSONArray()
            return HtmlProject(id, o.optString("name"), StudioAspect.entries.firstOrNull { it.id == o.optString("aspect") } ?: StudioAspect.PORTRAIT,
                (0 until e.length()).mapNotNull { e.optJSONObject(it) }.mapNotNull { HtmlEpisode.of(it) }, o.optString("template"), o.optLong("updated"),
                CastOpt.from(o.optJSONObject("cast")), CutsCast.from(o.optJSONObject("roles")?.toString())?.roles.orEmpty(),
                o.optString("lang"), o.optString("subs"), o.optDouble("subY", 0.78), o.optString("tail"), o.optBoolean("proof", true))
        }
    }
}

/** Projects of [HtmlActivity], a folder each in [root]. Every change reads the project from disk first: a background task and the screen do not undo each other. */
class HtmlStore(private val root: File) {
    private fun dir(pid: String) = File(root, pid)
    private fun meta(pid: String) = File(dir(pid), "project.json")
    fun htmlFile(pid: String, eid: String) = File(dir(pid), "ep_$eid.html")
    fun voiceFile(pid: String, eid: String) = File(dir(pid), "ep_$eid.wav")
    fun videoFile(pid: String, eid: String) = File(dir(pid), "ep_$eid.mp4")

    /** The page before its last change. */
    fun prevFile(pid: String, eid: String) = File(dir(pid), "ep_$eid.prev.html")
    fun logFile(pid: String, eid: String) = File(dir(pid), "ep_$eid.log")

    fun list(): List<HtmlProject> = root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { get(it.name) }.sortedByDescending { it.updated }

    fun get(pid: String): HtmlProject? = runCatching { HtmlProject.of(JSONObject(meta(pid).readText())) }.getOrNull()

    fun html(pid: String, eid: String): String = htmlFile(pid, eid).takeIf { it.exists() }?.readText().orEmpty()

    private fun freeId(now: Long, taken: (String) -> Boolean): String {
        var n = now
        while (taken(n.toString(36))) n++
        return n.toString(36)
    }

    private fun put(p: HtmlProject): HtmlProject = synchronized(LOCK) {
        dir(p.id).mkdirs()
        // a half-written file would lose the whole project
        val tmp = File(dir(p.id), "project.tmp")
        tmp.writeText(p.json().toString())
        if (!tmp.renameTo(meta(p.id))) {
            tmp.copyTo(meta(p.id), overwrite = true)
            tmp.delete()
        }
        p
    }

    fun create(name: String, aspect: StudioAspect, now: Long): HtmlProject =
        put(HtmlProject(freeId(now) { dir(it).exists() }, name.trim().ifEmpty { "HTML5" }, aspect, updated = now, cast = HtmlScript.CAST))

    fun edit(pid: String, now: Long, change: (HtmlProject) -> HtmlProject): HtmlProject? = synchronized(LOCK) { get(pid)?.let { put(change(it).copy(id = pid, updated = now)) } }

    fun editEpisode(pid: String, eid: String, now: Long, change: (HtmlEpisode) -> HtmlEpisode): HtmlProject? =
        edit(pid, now) { p -> p.copy(episodes = p.episodes.map { if (it.id == eid) change(it).copy(id = eid) else it }) }

    /** A new episode with [html] at the end of the series; its text comes from the passport of the page. */
    fun add(pid: String, html: String, topic: String, now: Long, name: String = ""): HtmlEpisode? = synchronized(LOCK) {
        val p = get(pid) ?: return null
        val i = HtmlShow.info(html)
        val e = HtmlEpisode(freeId(now) { id -> p.episodes.any { it.id == id } }, name.ifBlank { i.title }.ifBlank { topic }.ifBlank { "№${p.episodes.size + 1}" }.trim().take(60),
            topic, HtmlShow.textOf(i), created = now)
        htmlFile(pid, e.id).writeText(html)
        put(p.copy(episodes = p.episodes + e, templateId = p.templateId.ifBlank { e.id }, updated = now))
        e
    }

    /** New code for the same episode. A text the author did not touch follows the page; the voice stays with its own text. */
    fun replace(pid: String, eid: String, html: String, now: Long): HtmlProject? {
        val old = HtmlShow.textOf(HtmlShow.info(html(pid, eid)))
        if (htmlFile(pid, eid).exists()) htmlFile(pid, eid).copyTo(prevFile(pid, eid), overwrite = true)
        htmlFile(pid, eid).writeText(html)
        val new = HtmlShow.textOf(HtmlShow.info(html))
        return editEpisode(pid, eid, now) { e ->
            // the moments belonged to the old page
            val x = e.copy(marks = emptyList())
            if (new.isNotBlank() && (e.text.isBlank() || e.text.trim() == old.trim())) x.copy(text = new, given = null, lang = "") else x
        }
    }

    fun removeEpisode(pid: String, eid: String, now: Long): HtmlProject? = edit(pid, now) { p ->
        listOf(htmlFile(pid, eid), voiceFile(pid, eid), videoFile(pid, eid), logFile(pid, eid), prevFile(pid, eid), MusicMix.clean(videoFile(pid, eid))).forEach { it.delete() }
        val left = p.episodes.filter { it.id != eid }
        p.copy(episodes = left, templateId = if (p.templateId == eid) left.firstOrNull()?.id.orEmpty() else p.templateId)
    }

    fun duplicate(pid: String, name: String, now: Long): HtmlProject? {
        val p = get(pid) ?: return null
        val id = freeId(now) { dir(it).exists() }
        dir(pid).copyRecursively(dir(id), overwrite = true)
        return put(p.copy(id = id, name = name, updated = now))
    }

    fun delete(pid: String) {
        if (meta(pid).exists()) dir(pid).deleteRecursively()
    }

    private companion object { val LOCK = Any() }
}
