/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** A ready skeleton animation: the OpenBone document and the moments of its sounds (ms, [StudioSfx] name, loud or quiet). */
class BonesFilm(val doc: String, val sfx: List<Triple<Long, String, Boolean>>)

/**
 * Turns a [BonePlan] into an OpenBone document: takes the stage (assets/lumen_bones/stage.json, made by tools/bones/rig.mjs)
 * and adds the animation [ANIM]: steps planted on the ground, poses by mood, lips by the words, the camera and the light.
 * Pure logic: the same document can be checked and rendered on a computer with the OpenBone CLI.
 */
class StudioBonesRig(
    private val stage: JSONObject, private val plan: BonePlan, private val times: List<SceneTime>, private val words: List<SWord>,
    totalMs: Long, private val portrait: Boolean
) {
    companion object {
        const val ANIM = "film"
        private const val FPS = 30
        private const val STEP = StudioBones.STEP.toDouble()
        private const val PIVOT = 250.0
        private const val STAR_Y = 52.0
        private const val BULB_Y = 575.0
        private const val JUMP_MS = 1250.0

        /** Slots of the hero, lit by the scenery; those of the far side are darker. */
        private val BODY = listOf("pack", "scarf", "torso", "ant1", "ant2", "ant3", "head", "collar") +
            listOf("upper", "fore", "hand", "thigh", "foot", "shin").flatMap { listOf("front-$it", "back-$it") }

        /** Artboard for the frame: the size and where the ground point (0, 0) is. */
        fun board(portrait: Boolean): IntArray = if (portrait) intArrayOf(1080, 1920, 540, 1480) else intArrayOf(1920, 1080, 960, 880)

        fun ss(v: Double): Double = v.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

        /**
         * Keys that repeat [v] within [eps] with straight lines between them (Douglas–Peucker): walking needs many keys,
         * standing still needs two.
         */
        fun thin(v: DoubleArray, eps: Double): List<Int> {
            if (v.isEmpty()) return emptyList()
            val keep = BooleanArray(v.size)
            keep[0] = true
            keep[v.lastIndex] = true
            val todo = ArrayDeque<IntArray>()
            todo.add(intArrayOf(0, v.lastIndex))
            while (todo.isNotEmpty()) {
                val (a, b) = todo.removeLast()
                var worst = eps
                var at = -1
                for (i in a + 1 until b) {
                    val d = abs(v[i] - (v[a] + (v[b] - v[a]) * (i - a) / (b - a)))
                    if (d > worst) {
                        worst = d
                        at = i
                    }
                }
                if (at > 0) {
                    keep[at] = true
                    todo.add(intArrayOf(a, at))
                    todo.add(intArrayOf(at, b))
                }
            }
            return v.indices.filter { keep[it] }
        }
    }

    private class Move(val from: Double, val to: Double, val x0: Double, val x1: Double)
    private class Act(val name: String, val from: Double, val to: Double)

    private val dur = totalMs / 1000.0
    private val frames = (dur * FPS).toInt() + 1
    private val lines = JSONArray()
    private val sfx = mutableListOf<Triple<Long, String, Boolean>>()

    private val moves = mutableListOf<Move>()
    private val acts = mutableListOf<Act>()
    /** Falls of the star: the moment it touches the ground and where. */
    private val falls = mutableListOf<Pair<Double, Double>>()
    /** Moments the star lights the bulb. */
    private val lights = mutableListOf<Double>()
    /** Changes of the scenery: the moment and whether it becomes day. */
    private val sets = mutableListOf<Pair<Double, Boolean>>()

    private fun start(i: Int) = times[i].startMs / 1000.0
    private fun end(i: Int) = times[i].endMs / 1000.0

    init {
        var x = StudioBones.roadX(StudioBones.START)
        plan.scenes.forEachIndexed { i, s ->
            if (i >= times.size) return@forEachIndexed
            val a = start(i)
            val b = end(i)
            var t = a + 0.1
            for (act in s.acts) {
                val ms = StudioBones.actMs(act, x)
                val left = b - t
                if (ms <= 0 || left < 0.7) continue
                if (act.act == "walk") {
                    // too far for the time left: only as far as the hero can walk (in half steps)
                    val far = abs(StudioBones.roadX(act.to) - x)
                    val can = if (ms / 1000.0 <= left) far else min(far.toDouble(), (left - 0.3) * StudioBones.SPEED * 1.25).toInt() / (StudioBones.STEP / 2) * (StudioBones.STEP / 2)
                    if (can <= 0) continue
                    val to = x + if (StudioBones.roadX(act.to) > x) can else -can
                    val e = min(b, t + ms / 1000.0)
                    moves += Move(t, e, x.toDouble(), to.toDouble())
                    x = to
                    t = e
                } else {
                    val e = if (act.act == "dance") max(b, t + 1) else t + ms / 1000.0
                    acts += Act(act.act, t, e)
                    t = e
                }
            }
            if (s.star == "fall") falls += (a + 1.45) to 0.0
            if (s.star == "light") lights += a + 2.9
            if (s.set.isNotEmpty()) sets += (if (s.star == "light") a + 2.9 else a) to (s.set == "dawn")
        }
    }

    // ---- the hero on the road ----

    private fun moveAt(t: Double) = moves.lastOrNull { t >= it.from }

    /** Part of a walk done: speeds up, goes evenly, slows down. */
    private fun along(m: Move, t: Double): Double {
        val u = ((t - m.from) / (m.to - m.from)).coerceIn(0.0, 1.0)
        val a = min(0.3, 0.35 / (m.to - m.from))
        val v = 1 / (1 - a)
        return if (u < a) v * u * u / (2 * a) else if (u > 1 - a) 1 - v * (1 - u) * (1 - u) / (2 * a) else v * (u - a / 2)
    }

    private fun x(t: Double): Double = moveAt(t)?.let { it.x0 + (it.x1 - it.x0) * along(it, t) } ?: StudioBones.roadX(StudioBones.START).toDouble()

    /** Way walked in all, whatever the direction: the phase of the steps. */
    private fun way(t: Double): Double = moves.sumOf { m -> if (t < m.from) 0.0 else abs(m.x1 - m.x0) * along(m, t) }

    private fun moving(t: Double): Double = min(1.0, abs(way(t + 0.02) - way(t - 0.02)) / 0.04 / StudioBones.SPEED)

    /** Side the hero looks at: 1 right, -1 left; turns around the start of a walk back. */
    private fun side(t: Double): Double {
        var d = 1.0
        for (m in moves) {
            val n = if (m.x1 >= m.x0) 1.0 else -1.0
            if (t < m.from - 0.1) break
            d = if (n == d) d else d + (n - d) * ss((t - m.from + 0.1) / 0.2)
        }
        // the skeleton cannot be exactly flat
        return if (abs(d) < 0.12) (if (d < 0) -0.12 else 0.12) else d
    }

    /** A foot relative to the hero: x, height, tilt. */
    private fun foot(t: Double, o: Double): Triple<Double, Double, Double> {
        val s = way(t)
        val u = s / STEP + o
        val n = floor(u + 1e-6)
        val f = max(0.0, u - n)
        val m = moving(t)
        if (f < 0.5 || (m < 1e-3 && f < 0.5001)) {
            return Triple((n - o + 0.25) * STEP - s, 0.0, if (f < 0.08) 10 * (1 - f / 0.08) * m else if (f > 0.4) -16 * (f - 0.4) / 0.1 * m else 0.0)
        }
        val g = (f - 0.5) * 2
        return Triple((n - o + 0.25 + ss(g)) * STEP - s, 32 * max(0.0, sin(PI * g)).pow(0.9), -16 + 26 * g)
    }

    private fun hop(a: Act) = Triple(a.from + 0.3, a.from + 0.3 + 0.55, 120.0)
    private val hops by lazy {
        acts.filter { it.name == "jump" }.map(::hop) + falls.map { Triple(it.first + 0.04, it.first + 0.42, 34.0) }
    }

    private fun jump(t: Double): Double = hops.firstOrNull { t > it.first && t < it.second }?.let { (a, b, h) -> ((t - a) / (b - a)).let { 4 * h * it * (1 - it) } } ?: 0.0

    private fun squat(t: Double): Double = hops.sumOf { (a, b, h) ->
        (16 + h * 0.14) * (ss((t - a + 0.2) / 0.15) - ss((t - a + 0.05) / 0.05) + ss((t - b) / 0.07) - ss((t - b - 0.07) / 0.22))
    }

    // ---- poses ----

    private enum class P { TORSO, HEAD, FX, FY, FRONT_X, FRONT_Y, BACK_X, BACK_Y, CROUCH, WAVE, DANCE, WALK, TALK }

    private fun wordAt(t: Double): Boolean = words.any { t * 1000 >= it.startMs - 60 && t * 1000 <= it.endMs + 120 }

    /** The pose the hero wants at [t]; the drawn pose follows it smoothly. */
    private fun wish(t: Double): DoubleArray {
        val p = DoubleArray(P.entries.size)
        fun set(vararg v: Pair<P, Number>) = v.forEach { p[it.first.ordinal] = it.second.toDouble() }
        set(P.FX to 14, P.FY to 82)
        val i = Studio.sceneAt(times, (t * 1000).toLong())
        val mood = plan.scenes.getOrNull(i)?.mood ?: "calm"
        val talk = wordAt(t)
        when (mood) {
            "happy" -> set(P.TORSO to -2, P.HEAD to 5, P.FY to 86, P.FRONT_X to -12, P.FRONT_Y to 22, P.BACK_X to 14, P.BACK_Y to 22)
            "think" -> set(P.TORSO to 2, P.HEAD to -8, P.FX to 20, P.FY to 90, P.BACK_X to -14, P.BACK_Y to 108, P.FRONT_X to 26, P.FRONT_Y to 34)
            "surprise" -> set(P.TORSO to 5, P.HEAD to 8, P.FY to 88, P.FRONT_X to -22, P.FRONT_Y to 62, P.BACK_X to 22, P.BACK_Y to 62)
            "sad" -> set(P.TORSO to -5, P.HEAD to -11, P.FX to 16, P.FY to 72, P.CROUCH to 7)
            "explain" -> set(P.TORSO to -1, P.HEAD to 2, P.FX to 18, P.BACK_X to 44, P.BACK_Y to if (talk) 84 else 40)
        }
        p[P.TALK.ordinal] = if (talk) 1.0 else 0.0
        // the star: looks up at it, then down, then follows it to the bulb
        falls.lastOrNull { t > it.first - 1.3 }?.let { (hit, _) ->
            val gone = lights.firstOrNull { it > hit } ?: (hit + 2.5)
            if (t < hit) set(P.HEAD to 18, P.FY to 92, P.FX to 18) else if (t < min(gone, hit + 2.5)) set(P.HEAD to -10, P.FY to 74, P.FX to 20)
        }
        lights.firstOrNull { t < it + 0.2 && t > it - 2.8 }?.let { l ->
            val u = (t - l + 2.8) / 2.8
            if (u < 0.3) set(P.TORSO to -13, P.HEAD to -10, P.FY to 74, P.FRONT_X to 60, P.FRONT_Y to 24, P.BACK_X to 78, P.BACK_Y to 38, P.CROUCH to 28)
            else set(P.TORSO to 5, P.HEAD to 18, P.FX to 8, P.FY to 91, P.FRONT_X to -20, P.FRONT_Y to 52, P.BACK_X to 34, P.BACK_Y to 120, P.CROUCH to 0)
        }
        when (acts.firstOrNull { t >= it.from && t < it.to }?.name) {
            "wave" -> set(P.BACK_X to 80, P.BACK_Y to 168, P.WAVE to 1, P.TORSO to 1, P.HEAD to 4, P.FX to 8)
            "reach" -> set(P.TORSO to -9, P.FRONT_X to 70, P.FRONT_Y to 78, P.BACK_X to 80, P.BACK_Y to 96, P.FX to 20)
            "look" -> set(P.HEAD to 19, P.FY to 93, P.TORSO to 4)
            "dance" -> set(P.DANCE to 1, P.FX to 6)
            "jump" -> if (hops.any { t > it.first - 0.05 && t < it.second }) set(P.FRONT_X to -34, P.FRONT_Y to 168, P.BACK_X to 38, P.BACK_Y to 168, P.HEAD to 8)
        }
        if (moving(t) > 0.05) set(P.WALK to 1, P.TORSO to -5, P.FRONT_X to 0, P.FRONT_Y to 0, P.BACK_X to 0, P.BACK_Y to 0)
        return p
    }

    /** A value that follows its target, per frame. */
    private fun follow(speed: Double, target: (Double) -> DoubleArray): Array<DoubleArray> {
        val k = 1 - exp(-speed / FPS)
        var now = target(0.0)
        // two passes give a soft start of a movement as well as a soft stop
        var mid = now
        return Array(frames) { i ->
            val w = target(i.toDouble() / FPS)
            mid = DoubleArray(w.size) { j -> mid[j] + (w[j] - mid[j]) * k }
            now = DoubleArray(w.size) { j -> now[j] + (mid[j] - now[j]) * k }
            now
        }
    }

    // ---- keys ----

    private fun put(target: String, id: String, property: String, keys: JSONArray) {
        lines.put(JSONObject().put("target", target).put("id", id).put("property", property).put("keys", keys))
    }

    private fun key(t: Double, v: Any, curve: String = "linear") = JSONObject().put("time", (t * 10000).roundToInt() / 10000.0).put("value", v).put("curve", curve)

    private fun bake(id: String, property: String, eps: Double, target: String = "bone", fn: (Int, Double) -> Double) {
        val v = DoubleArray(frames) { fn(it, it.toDouble() / FPS) }
        put(target, id, property, JSONArray().apply { thin(v, eps).forEach { put(key(it.toDouble() / FPS, (v[it] * 1000).roundToInt() / 1000.0)) } })
    }

    private fun steps(target: String, id: String, property: String, list: List<Pair<Double, Any>>) =
        put(target, id, property, JSONArray().apply { list.sortedBy { it.first }.forEach { put(key(max(0.0, it.first), it.second, "stepped")) } })

    private fun hex(v: Double) = v.coerceIn(0.0, 255.0).roundToInt().toString(16).padStart(2, '0')

    /** Opacity of a slot over time. */
    private fun fade(id: String, fn: (Double) -> Double) {
        val v = DoubleArray(frames) { fn(it.toDouble() / FPS) * 255 }
        put("slot", id, "color", JSONArray().apply { thin(v, 1.5).forEach { put(key(it.toDouble() / FPS, "#ffffff" + hex(v[it]))) } })
    }

    // ---- light ----

    private val day = DoubleArray(frames).also { d ->
        var now = if (sets.firstOrNull()?.let { it.first < 0.2 && it.second } == true) 1.0 else 0.0
        for (i in d.indices) {
            val want = sets.lastOrNull { i.toDouble() / FPS >= it.first }?.second
            if (want != null) now = (now + (if (want) 1 else -1) / (1.9 * FPS)).coerceIn(0.0, 1.0)
            d[i] = now
        }
    }

    private fun dayAt(t: Double) = ss(day[(t * FPS).roundToInt().coerceIn(0, day.lastIndex)])

    /** Bulb: on from the first "light" to the next fall. */
    private fun lit(t: Double): Boolean = lights.any { l -> t >= l && falls.none { it.first > l && it.first <= t } }

    // ---- the star ----

    /** Where the fallen star of [fall] lies: on the free side of the hero. */
    private fun restX(hit: Double): Double = x(hit) + 150 * (if (side(hit) >= 0) 1 else -1)

    private fun star(t: Double): DoubleArray? {
        val (hit, _) = falls.lastOrNull { t >= it.first - 1.25 } ?: return null
        val gone = lights.firstOrNull { it > hit }
        if (gone != null && t >= gone) return null
        val sx = restX(hit)
        val d = if (sx >= x(hit)) 1 else -1
        if (t < hit) {
            val u = (t - hit + 1.25) / 1.25
            val top = if (portrait) 1300.0 else 1000.0
            return doubleArrayOf(sx + d * (if (portrait) 420 - 330 * u.pow(1.15) else 870 - 760 * u.pow(1.15)), top - (top - STAR_Y) * u.pow(1.5))
        }
        val s = t - hit
        for ((a, b, h) in listOf(Triple(0.0, 0.45, 130.0), Triple(0.45, 0.75, 48.0), Triple(0.75, 0.93, 14.0))) if (s < b) {
            val u = (s - a) / (b - a)
            val from = if (portrait) 90.0 else 110.0
            val x0 = from * (1 - a / 0.93)
            val x1 = from * (1 - b / 0.93)
            return doubleArrayOf(sx + d * (x0 + (x1 - x0) * u), STAR_Y + 4 * h * u * (1 - u))
        }
        val u = if (gone == null) 0.0 else ((t - gone + 2.4) / 2.4).coerceIn(0.0, 1.0)
        val rest = STAR_Y + 2 * sin(t * 5)
        if (u <= 0) return doubleArrayOf(sx, rest)
        // up in circles around the hero into the bulb
        val hx = x(t)
        val q = ss(u)
        val r = 175 * (1 - u.pow(2.2))
        val an = -0.1 + u * PI * 3
        val w = ss(u / 0.12)
        val ox = hx + 6 * q + r * cos(an) * d
        val oy = STAR_Y + (BULB_Y - STAR_Y) * (1 - (1 - u).pow(1.7)) + 42 * (1 - u) * sin(an)
        return doubleArrayOf(sx + (ox - sx) * w, rest + (oy - rest) * w)
    }

    // ---- everything together ----

    fun build(): BonesFilm {
        val (bw, bh, ox, oy) = board(portrait).toList()
        val doc = JSONObject(stage.toString())
        doc.put("width", bw).put("height", bh).put("originX", ox).put("originY", oy)
        val bones = doc.getJSONObject("skeleton").getJSONArray("bones")
        val byName = (0 until bones.length()).map { bones.getJSONObject(it) }.associateBy { it.getString("name") }
        if (portrait) {
            byName.getValue("sky").put("y", 520).put("scaleX", 1.45).put("scaleY", 1.45)
            byName.getValue("vig").put("y", 520).put("scaleX", 0.5625).put("scaleY", 1.7778)
            byName.getValue("moon").put("x", 330).put("y", 1190)
            byName.getValue("sun").put("x", -330)
        }
        scenery(byName)
        hero()
        starAndLight()
        val anim = JSONObject().put("id", ANIM).put("name", ANIM).put("duration", dur).put("loop", false).put("timelines", lines).put("events", JSONArray())
        doc.put("animations", JSONArray().put(anim))
        return BonesFilm(doc.toString(), sfx.sortedBy { it.first })
    }

    private fun scenery(bones: Map<String, JSONObject>) {
        for (n in listOf("sky", "far", "mid", "ground")) fade("$n-d") { dayAt(it) }
        fade("fore-d") { dayAt(it) }
        fade("moon") { 1 - dayAt(it) }
        fade("sun") { ss(dayAt(it) * 2) }
        fade("vignette") { 1 - 0.85 * dayAt(it) }
        val sunTop = if (portrait) 900.0 else 540.0
        val up = follow(1.4) { doubleArrayOf(120 + (sunTop - 120) * dayAt(it)) }
        bake("sun", "y", 0.3) { i, _ -> up[i][0] }

        // the camera: runs after the hero, closer or wider, and lets the card in
        val base = if (portrait) 1.3 else 1.0
        val cam = follow(4.5) { t ->
            val s = plan.scenes.getOrNull(Studio.sceneAt(times, (t * 1000).toLong()))
            val zoom = when (s?.cam) {
                "wide" -> 1.0
                "close" -> 1.28
                else -> 1.12
            } * base
            // the hero leaves the place for the card at the right; in a tall frame the card is above
            val off = if (portrait) 20.0 else if (s?.card != null) 330.0 else (if (falls.any { t > it.first - 1.4 && t < it.first + 1.5 }) 280.0 else 200.0) * side(t)
            // the scenery ends a little to the left of the road
            doubleArrayOf(max(-100.0, x(t) + off), zoom, if (s?.cam == "close") -45.0 else 0.0)
        }
        for ((n, f) in listOf("far" to 0.15, "mid" to 0.4, "ground" to 1.0, "fore" to 1.5)) bake("L-$n", "x", 0.08) { i, _ -> -cam[i][0] * f }
        for (p in listOf("scaleX", "scaleY")) bake("cam", p, 0.0008) { i, _ -> cam[i][1] }
        val hits = falls.map { it.first to 16.0 } + lights.map { it to 12.0 }
        bake("cam", "y", 0.1) { i, t ->
            PIVOT + cam[i][2] + hits.sumOf { (h, p) -> if (t < h) 0.0 else p * exp(-(t - h) * 7) * sin((t - h) * 48) }
        }
        val dawn = sets.firstOrNull { it.second }?.first
        steps("particles", "fireflies", "emitting", listOf(0.0 to (dawn == null || dawn > 0.1)) + sets.map { it.first to !it.second })
        steps("particles", "petals", "emitting", listOf(0.0 to false) + sets.map { it.first + 0.6 to it.second })

        // flowers come up at dawn, the nearest to the hero first
        val seed = java.util.Random(7)
        bones.filter { it.key.startsWith("flower") && !it.key.endsWith("-h") }.forEach { (n, b) ->
            val t0 = if (dawn == null) 1e9 else dawn + 0.2 + abs(b.getDouble("x") - x(dawn)) / 800 + seed.nextDouble() * 0.15
            val grow = { t: Double ->
                val u = t - t0
                if (u <= 0) 0.001 else if (u < 0.28) 0.001 + 1.18 * ss(u / 0.28) else if (u < 0.45) 1.18 - 0.24 * ss((u - 0.28) / 0.17) else 0.94 + 0.06 * ss((u - 0.45) / 0.17)
            }
            for (p in listOf("scaleX", "scaleY")) bake(n, p, 0.01) { _, t -> grow(t) }
            if (dawn != null) {
                val phase = seed.nextDouble() * 6
                bake(n, "rotation", 0.4) { _, t -> 6 * sin(t * 2.4 + phase) }
                bake("$n-h", "rotation", 1.0) { _, t -> -120 * (1 - ss((t - t0) / 0.7)) }
            }
        }
    }

    private fun hero() {
        val pose = follow(16.0, ::wish)
        fun at(i: Int, p: P) = pose[i][p.ordinal]
        val beat = 0.55
        val cycle = { t: Double -> 2 * PI * way(t) / STEP }
        bake("bot", "x", 0.08) { _, t -> x(t) }
        bake("bot", "scaleX", 0.004) { _, t -> side(t) }
        bake("hip", "y", 0.1) { i, t ->
            val m = moving(t)
            136 - m * 7 * cos(2 * cycle(t)) + (1 - m) * 2.5 * sin(t * 2.6) - at(i, P.DANCE) * 9 * abs(cos(PI * t / beat)) + jump(t) - squat(t) - at(i, P.CROUCH)
        }
        for ((s, o, x0) in listOf(Triple("front", 0.5, -20.0), Triple("back", 0.0, 22.0))) {
            // standing still the feet come a little closer together
            bake("$s-foot", "x", 0.12) { i, t -> x0 + foot(t, o).first * (0.45 + 0.55 * at(i, P.WALK).coerceIn(0.0, 1.0)) }
            bake("$s-foot", "y", 0.12) { _, t -> 24 + foot(t, o).second + jump(t) * (if (s == "front") 1.0 else 0.93) + min(14.0, jump(t) * 0.12) }
            bake("$s-foot", "rotation", 0.2) { _, t -> foot(t, o).third - min(22.0, jump(t) * 0.25) }
        }
        bake("torso", "rotation", 0.06) { i, t -> at(i, P.TORSO) + moving(t) * 2 * sin(2 * cycle(t)) + at(i, P.DANCE) * 4.5 * sin(PI * t / beat) }
        bake("torso", "scaleY", 0.0015) { _, t -> 1 - squat(t) * 0.0028 + min(0.07, jump(t) * 0.0006) + 0.008 * sin(t * 2.6) }
        bake("torso", "scaleX", 0.0015) { _, t -> 1 + squat(t) * 0.0028 - min(0.05, jump(t) * 0.0005) }
        bake("head", "rotation", 0.08) { i, t ->
            at(i, P.HEAD) + at(i, P.DANCE) * 7 * sin(PI * t / beat - 0.7) + moving(t) * 2 * sin(2 * cycle(t) - 1) + at(i, P.TALK) * 2.2 * sin(t * 5.3)
        }
        bake("face", "x", 0.1) { i, _ -> at(i, P.FX) }
        bake("face", "y", 0.1) { i, t -> at(i, P.FY) + at(i, P.TALK) * 1.5 * sin(t * 7.1) }
        for (s in listOf("front", "back")) {
            val g = if (s == "front") 1 else -1
            val px = if (s == "front") P.FRONT_X else P.BACK_X
            val py = if (s == "front") P.FRONT_Y else P.BACK_Y
            val rest = if (s == "front") -66.0 else 76.0
            val wave = { i: Int -> if (s == "back") at(i, P.WAVE) else 0.0 }
            bake("$s-reach", "x", 0.15) { i, t ->
                rest + at(i, px) + moving(t) * (38 * g * sin(cycle(t) + 1.2) + (if (g > 0) 8 else -14)) + wave(i) * 24 * sin(t * 2 * PI / 0.6) +
                    at(i, P.DANCE) * 10 * sin(PI * t / beat) + at(i, P.TALK) * 5 * sin(t * 4.1 + g)
            }
            bake("$s-reach", "y", 0.15) { i, t ->
                16 + at(i, py) + moving(t) * 10 * abs(sin(cycle(t) + 1.2)) + at(i, P.DANCE) * (30 + 26 * g * sin(PI * t / beat)) + at(i, P.TALK) * 6 * sin(t * 3.7 + g * 2)
            }
        }
        // the scarf blows back: the wind of the walk against its side
        val gust = follow(5.0) { t -> doubleArrayOf(-(130 + 330 * moving(t)) * side(t)) }
        for (k in 1..4) bake("sc$k-phys", "wind", 4.0, "physics") { i, t -> gust[i][0] + 60 * sin(t * 5) }
        face()
        // steps
        var n = floor(way(0.0) / STEP * 2 + 0.02).toInt()
        for (i in 0 until frames) {
            val q = floor(way(i.toDouble() / FPS) / STEP * 2 + 0.001).toInt()
            if (q > n) {
                n = q
                sfx += Triple(i * 1000L / FPS, "click", false)
            }
        }
        acts.filter { it.name == "jump" }.map(::hop).forEach { (a, b, _) ->
            sfx += Triple((a * 1000).toLong(), "pop", true)
            sfx += Triple((b * 1000).toLong(), "click", true)
        }
    }

    private fun face() {
        fun mood(t: Double) = plan.scenes.getOrNull(Studio.sceneAt(times, (t * 1000).toLong()))?.mood ?: "calm"
        fun wide(t: Double) = falls.any { t > it.first - 1.2 && t < it.first + 1 } || lights.any { t > it - 2.6 && t < it } || mood(t) == "surprise"
        val eyes = mutableListOf<Pair<Double, Any>>()
        val lips = mutableListOf<Pair<Double, Any>>()
        val open = DoubleArray(frames) { StudioToon.mouth(words, words.indices, it * 1000L / FPS).toDouble() }
        for (i in 0 until frames) {
            val t = i.toDouble() / FPS
            val m = mood(t)
            val e = if (wide(t)) "eye-wide" else if (m == "happy") "eye-happy" else "eye"
            if (eyes.lastOrNull()?.second != e) eyes += t to e
            val talking = open[i] > 0.05
            val l = if (talking || (wide(t) && m != "happy")) "m-o" else if (m == "happy" || m == "explain") "m-smile" else "m-flat"
            if (lips.lastOrNull()?.second != l) lips += t to l
        }
        for (e in listOf("eyeL", "eyeR")) {
            steps("slot", e, "attachment", eyes)
            // smiling eyes are closed already
            bake(e, "scaleY", 0.02) { _, t -> if (mood(t) == "happy" && !wide(t)) 1.0 else max(0.08, (1.0 - StudioToon.blink((t * 1000).toLong(), 3)) * (if (mood(t) == "sad") 0.72 else 1.0)) }
        }
        steps("slot", "mouth", "attachment", lips)
        bake("mouth", "scaleY", 0.02) { i, _ -> if (open[i] > 0.05) 0.45 + 0.8 * open[i] else 1.0 }
        bake("mouth", "scaleX", 0.02) { i, _ -> if (open[i] > 0.05) 1.25 - 0.25 * open[i] else 1.0 }
    }

    private fun starAndLight() {
        val pos = Array(frames) { star(it.toDouble() / FPS) }
        val seen = DoubleArray(frames) { if (pos[it] != null) 1.0 else 0.0 }
        bake("star", "x", 0.1) { i, _ -> pos[i]?.get(0) ?: pos.take(i).lastOrNull { it != null }?.get(0) ?: 0.0 }
        bake("star", "y", 0.1) { i, _ -> pos[i]?.get(1) ?: 1500.0 }
        fun gone(hit: Double) = lights.firstOrNull { it > hit }
        fun last(t: Double) = falls.lastOrNull { t >= it.first - 1.25 }?.first
        bake("star-spin", "rotation", 0.3) { _, t ->
            val hit = last(t) ?: return@bake 0.0
            val s = t - hit
            val g = gone(hit)
            (if (s < 0) -720 * (s + 1.25) else -900 - 180 * (1 - (1 - (s / 0.93).coerceIn(0.0, 1.0)).pow(2))) - (if (g != null) 720 * ((t - g + 2.4) / 2.4).coerceIn(0.0, 1.0) else 0.0)
        }
        val size = { t: Double ->
            val g = last(t)?.let(::gone)
            if (g != null && t > g - 0.9) 1 - 0.55 * ss((t - g + 0.9) / 0.9) else 1.0
        }
        for (p in listOf("scaleX", "scaleY")) {
            bake("star-spin", p, 0.01) { _, t -> size(t) }
            bake("star-gl", p, 0.02) { _, t -> 0.95 + 0.12 * sin(t * 9) + (last(t)?.takeIf { t > it }?.let { 2.4 * exp(-(t - it) * 6) } ?: 0.0) }
        }
        for (s in listOf("star", "star-glow")) steps("slot", s, "color", seen.indices.filter { it == 0 || seen[it] != seen[it - 1] }.map { it.toDouble() / FPS to (if (seen[it] > 0) "#ffffffff" else "#ffffff00") })
        steps("particles", "trail", "emitting", listOf(0.0 to false) + falls.flatMap { listOf(it.first - 1.25 to true, it.first + 0.1 to false) } + lights.flatMap { listOf(it - 2.35 to true, it - 0.05 to false) })

        // sparks: the emitter stands where they start
        val sparks = (falls.map { Triple(it.first, "b1", (star(it.first) ?: doubleArrayOf(0.0, STAR_Y))) } +
            lights.map { Triple(it, "b2", doubleArrayOf(x(it) + 6, BULB_Y)) }).sortedBy { it.first }
        for (n in listOf("b1", "b2")) {
            val own = sparks.filter { it.second == n }
            val rate = if (n == "b1") 700 else 1500
            steps("particles", n, "rate", listOf<Pair<Double, Any>>(0.0 to 0) + own.flatMap { listOf(it.first to rate, it.first + 0.1 to 0) })
            steps("particles", n, "emitting", listOf<Pair<Double, Any>>(0.0 to false) + own.flatMap { listOf(it.first to true, it.first + 0.1 to false) })
        }
        if (sparks.isNotEmpty()) for ((k, p) in listOf("x", "y").withIndex()) {
            steps("bone", "burst", p, sparks.mapIndexed { i, s -> (if (i == 0) 0.0 else s.first - 0.02) to (s.third[k] * 10).roundToInt() / 10.0 })
        }

        // the bulb and what it lights
        steps("slot", "bulb", "attachment", listOf(0.0 to "bulb-off") + lights.map { it to "bulb-on" } + falls.filter { f -> lights.any { it < f.first } }.map { it.first to "bulb-off" })
        val on = follow(14.0) { t -> doubleArrayOf(if (lit(t)) 1.0 else 0.0) }
        fade("bulb-glow") { t -> on[(t * FPS).roundToInt().coerceIn(0, frames - 1)][0] * 0.75 }
        for (p in listOf("scaleX", "scaleY")) bake("gl", p, 0.02) { _, t ->
            val l = lights.lastOrNull { t >= it }
            if (l == null) 0.3 else 0.85 + 0.1 * sin(t * 5) + 3.4 * exp(-(t - l) * 4) * ss((t - l) / 0.12)
        }
        fade("pool") { t ->
            val i = (t * FPS).roundToInt().coerceIn(0, frames - 1)
            (on[i][0] * 0.8 * (1 - 0.8 * dayAt(t))).coerceIn(0.0, 1.0)
        }
        fade("flash") { t -> lights.sumOf { l -> if (t < l - 0.06) 0.0 else if (t < l) 0.85 * (t - l + 0.06) / 0.06 else 0.85 * max(0.0, 1 - (t - l) / 0.8).pow(2) } }
        val tint = DoubleArray(frames) { i -> max(dayAt(i.toDouble() / FPS), on[i][0] * 0.65) }
        val keys = thin(tint, 0.02)
        for (s in BODY) {
            val k = if (s.startsWith("back-")) 0.78 else 1.0
            put("slot", s, "color", JSONArray().apply {
                keys.forEach { i -> put(key(i.toDouble() / FPS, "#" + listOf(0x8d, 0x9b, 0xd6).joinToString("") { hex((it + (255 - it) * tint[i]) * k) })) }
            })
        }
        falls.forEach {
            sfx += Triple(((it.first - 1.2) * 1000).toLong(), "whoosh", true)
            sfx += Triple((it.first * 1000).toLong(), "boom", true)
        }
        lights.forEach {
            sfx += Triple((it * 1000).toLong(), "riser", true)
            sfx += Triple((it * 1000).toLong(), "ding", true)
        }
        plan.scenes.forEachIndexed { i, s -> if (s.card != null && i < times.size) sfx += Triple(times[i].startMs + 250, "pop", true) }
    }
}
