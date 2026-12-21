/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max

/** An action of the hero; [to] is the place on the road for "walk", 0..100. */
data class BoneAct(val act: String, val to: Int = 0)

/** A card next to the hero: an emoji and a short text. */
data class BoneCard(val icon: String, val text: String)

/** One scene of a bone animation: a line of the voice-over and what happens meanwhile. */
data class BoneScene(
    val say: String, val mood: String = "calm", val acts: List<BoneAct> = emptyList(),
    /** Scenery from this scene on ([StudioBones.SETS]); empty = as before. */
    val set: String = "",
    val cam: String = "mid",
    /** The star: "fall" (drops next to the hero) or "light" (rises and lights the bulb); empty = nothing. */
    val star: String = "",
    val card: BoneCard? = null
)

data class BonePlan(val title: String, val scenes: List<BoneScene>)

/**
 * The Studio "Bones" section (skeletal animation, protocol "lumen.bones v1"): the AI writes only a short plan of scenes from
 * a fixed catalogue; [StudioBonesRig] turns it into a skeleton animation on the phone. Pure logic, no Android here.
 */
object StudioBones {
    val ACTS = listOf("walk", "jump", "wave", "reach", "look", "dance")
    val MOODS = listOf("calm", "happy", "think", "surprise", "sad", "explain")
    val SETS = listOf("night", "dawn")
    val CAMS = listOf("wide", "mid", "close")
    val STARS = listOf("fall", "light")
    const val MAX_SCENES = 12
    const val MAX_ACTS = 3
    const val MAX_SAY = 260
    const val MAX_CARD = 40

    /** Length choices, seconds. */
    val SECONDS = listOf(20, 30, 45, 60)

    /** The road in the scenery, pixels of the stage, for "to" 0..100. */
    const val ROAD = 2000
    /** A full step cycle; distances are rounded to its half so that the hero stops on both feet. */
    const val STEP = 170
    /** Walking speed, px/s. */
    const val SPEED = 225.0
    private const val REST_MS = 2200L

    fun roadX(to: Int): Int = to.coerceIn(0, 100) * ROAD / 100 / (STEP / 2) * (STEP / 2)

    fun actMs(a: BoneAct, fromX: Int): Long = when (a.act) {
        "walk" -> abs(roadX(a.to) - fromX).let { if (it == 0) 0 else (it / SPEED * 1000).toLong() + 350 }
        "jump" -> 1250
        "wave" -> 1900
        "reach" -> 1700
        "look" -> 1500
        "dance" -> 2500
        else -> 0
    }

    fun starMs(star: String): Long = when (star) {
        "fall" -> 2300
        "light" -> 3300
        else -> 0
    }

    /**
     * Length of every scene: as long as its voice ([voiceMs], 0 = silent), but enough for its actions.
     * A long pause without words looks like a mistake, so actions may add at most 3 s to a voiced scene.
     */
    fun durations(plan: BonePlan, voiceMs: List<Long>): List<Long> {
        var x = roadX(START)
        return plan.scenes.mapIndexed { i, s ->
            var need = 200L
            for (a in s.acts) {
                need += actMs(a, x)
                if (a.act == "walk") x = roadX(a.to)
            }
            need = max(need, starMs(s.star))
            val v = voiceMs.getOrElse(i) { 0 }
            if (v > 0) max(v, minOf(need, v + 3000)) else max(REST_MS, need)
        }
    }

    /** Where the hero stands at the beginning, 0..100. */
    const val START = 10

    /** Words with times when there is no voice: read at an even pace. */
    fun silentWords(say: String): List<SWord> {
        var at = 150L
        return Studio.tokens(say).map { w -> SWord(w, at, at + 180 + 25L * w.length).also { at = it.endMs + 60 } }
    }

    /** A plan out of an AI answer or a saved file; unknown values are dropped. Null when there is no scene. */
    fun parse(text: String): BonePlan? {
        val o = runCatching { JSONObject(JsonText.firstObject(text) ?: return null) }.getOrNull() ?: return null
        val arr = o.optJSONArray("scenes") ?: return null
        val scenes = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::scene) }.take(MAX_SCENES)
        if (scenes.isEmpty()) return null
        return checked(BonePlan(o.optString("title").trim().take(80), scenes))
    }

    /** The scene out of an AI answer to "rewrite this scene": {"scenes":[{…}]} or the scene itself. The star is checked with the whole plan. */
    fun rewritten(text: String): BoneScene? {
        val o = runCatching { JSONObject(JsonText.firstObject(text) ?: return null) }.getOrNull() ?: return null
        return scene(o.optJSONArray("scenes")?.optJSONObject(0) ?: o)
    }

    /** One scene; null when it has neither words nor actions. */
    fun scene(o: JSONObject): BoneScene? {
        fun pick(key: String, from: List<String>, def: String) = o.optString(key).trim().lowercase().takeIf { it in from } ?: def
        val acts = o.optJSONArray("do")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                // {"act":"walk","to":60}, or just "wave"
                val name = (a.optJSONObject(i)?.optString("act") ?: a.optString(i)).trim().lowercase()
                if (name !in ACTS) null
                else if (name != "walk") BoneAct(name)
                else a.optJSONObject(i)?.takeIf { it.has("to") }?.let { BoneAct(name, it.optInt("to", 50).coerceIn(0, 100)) }
            }
        }.orEmpty().take(MAX_ACTS)
        val say = o.optString("say").replace(Regex("\\s+"), " ").trim().take(MAX_SAY)
        val card = o.optJSONObject("show")?.let { BoneCard(it.optString("icon").trim().take(8), it.optString("text").trim().take(MAX_CARD)) }
            ?.takeIf { it.icon.isNotEmpty() || it.text.isNotEmpty() }
        if (say.isEmpty() && acts.isEmpty() && card == null) return null
        return BoneScene(say, pick("mood", MOODS, "calm"), acts, pick("set", SETS, ""), pick("cam", CAMS, "mid"), pick("star", STARS, ""), card)
    }

    /** The star has to fall before it can light the bulb, and it cannot fall twice in a row. */
    fun checked(plan: BonePlan): BonePlan {
        var down = false
        return plan.copy(scenes = plan.scenes.map { s ->
            val ok = (s.star == "fall" && !down) || (s.star == "light" && down)
            if (ok) down = s.star == "fall"
            if (ok || s.star.isEmpty()) s else s.copy(star = "")
        })
    }

    fun toJson(s: BoneScene): JSONObject = JSONObject().apply {
        put("say", s.say)
        put("mood", s.mood)
        if (s.acts.isNotEmpty()) put("do", JSONArray().apply {
            s.acts.forEach { a -> put(JSONObject().put("act", a.act).apply { if (a.act == "walk") put("to", a.to) }) }
        })
        if (s.set.isNotEmpty()) put("set", s.set)
        put("cam", s.cam)
        if (s.star.isNotEmpty()) put("star", s.star)
        s.card?.let { put("show", JSONObject().put("icon", it.icon).put("text", it.text)) }
    }

    fun toJson(p: BonePlan): JSONObject = JSONObject().put("title", p.title).put("scenes", JSONArray().apply { p.scenes.forEach { put(toJson(it)) } })

    /** The plan as a Studio script: words for subtitles, the editor and the file name. */
    fun script(p: BonePlan): SScript = SScript(p.title, p.scenes.map { SScene(say = it.say, mood = it.mood) })

    /** Words that fit [seconds] of speech with room for the actions. */
    fun wordsFor(seconds: Int): Int = seconds * 2

    fun scenesFor(seconds: Int): Int = (seconds / 5).coerceIn(4, MAX_SCENES)

    /** Values of the catalogue for the prompt. */
    fun vars(topic: String, seconds: Int, lang: String): Map<String, String> = mapOf(
        "topic" to topic, "seconds" to seconds.toString(), "words" to wordsFor(seconds).toString(), "scenes" to scenesFor(seconds).toString(), "lang" to lang)

    /** The plan of the example that works without AI. */
    fun sample(en: Boolean): BonePlan {
        fun s(ru: String, e: String) = if (en) e else ru
        return BonePlan(s("Найди свой свет", "Find your light"), listOf(
            BoneScene(s("Маленький робот шёл через ночной лес.", "A little robot walked through the night forest."), "calm", listOf(BoneAct("walk", 35)), "night", "wide"),
            BoneScene(s("Лампочка у него давно погасла.", "Its bulb went out long ago."), "sad", listOf(BoneAct("look")), cam = "close", card = BoneCard("💡", s("не горит", "no light"))),
            BoneScene(s("Вдруг с неба упала звезда!", "Suddenly a star fell from the sky!"), "surprise", cam = "mid", star = "fall"),
            BoneScene(s("Он протянул к ней руки, и она ожила.", "It reached out, and the star came alive."), "happy", listOf(BoneAct("reach")), "dawn", "mid", "light"),
            BoneScene(s("Свет всегда рядом. Просто иди вперёд!", "Light is always near. Just keep going!"), "happy", listOf(BoneAct("jump"), BoneAct("wave")), cam = "wide", card = BoneCard("🌅", s("Найди свой свет", "Find your light")))
        ))
    }
}

/** Sound and times of a bone animation, joined scene by scene ([build]); pure, so that the joints can be tested. */
class BonesTrack(val pcm: ShortArray, val rate: Int, val words: List<SWord>, val times: List<SceneTime>, val totalMs: Long) {
    companion object {
        const val GAP_MS = 220L

        /** [voiced]: samples and words of every scene (words from the start of the scene); null = the scene is silent. */
        fun build(plan: BonePlan, rate: Int, voiced: List<Pair<ShortArray, List<SWord>>?>): BonesTrack {
            val quiet = plan.scenes.map { StudioBones.silentWords(it.say) }
            val ms = plan.scenes.indices.map { i ->
                voiced.getOrNull(i)?.let { Studio.durationMs(it.first.size, rate) + GAP_MS } ?: quiet[i].lastOrNull()?.let { it.endMs + 400 } ?: 0L
            }
            val words = mutableListOf<SWord>()
            val times = mutableListOf<SceneTime>()
            val pcm = mutableListOf<ShortArray>()
            var at = 0L
            var len = 0
            StudioBones.durations(plan, ms).forEachIndexed { i, d ->
                val first = words.size
                words += (voiced.getOrNull(i)?.second ?: quiet[i]).map { it.copy(startMs = it.startMs + at, endMs = minOf(it.endMs, d) + at) }
                times += SceneTime(i, at, at + d, first until words.size)
                at += d
                // the scene takes exactly its samples, so the voice does not drift from the picture
                val end = (at * rate / 1000).toInt()
                val own = voiced.getOrNull(i)?.first ?: ShortArray(0)
                pcm += own.copyOf(end - len)
                len = end
            }
            return BonesTrack(Studio.concat(pcm), rate, words, times, at)
        }
    }
}
