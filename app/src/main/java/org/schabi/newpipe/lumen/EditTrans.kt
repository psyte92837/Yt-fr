/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 50 transitions between two pictures: the last frame of the piece before ([apply]'s `prev`, frozen) and the playing
 * frame of the next one (`cur`). Three of them ([COLOR]) dip the whole frame to a colour and are drawn by
 * [EditColor.fadeAt]; the others mix the two pictures here, pixel by pixel. Pure, no Android.
 */
object EditTrans {
    data class T(val id: String, val group: String, val ru: String, val en: String)

    data class Group(val id: String, val ru: String, val en: String)

    val GROUPS = listOf(
        Group("basic", "Простые", "Basic"),
        Group("wipe", "Шторки", "Wipes"),
        Group("move", "Сдвиги", "Moves"),
        Group("shape", "Фигуры", "Shapes"),
        Group("pattern", "Узоры", "Patterns"),
        Group("zoom", "Зум и вращение", "Zoom & spin"),
        Group("fx", "Эффекты", "Effects")
    )

    val ALL: List<T> = listOf(
        T("dissolve", "basic", "Растворение", "Dissolve"),
        T("black", "basic", "Через чёрный", "Dip to black"),
        T("white", "basic", "Через белый", "Dip to white"),
        T("flash", "basic", "Вспышка", "Flash"),
        T("luma", "basic", "По яркости", "Luma fade"),
        T("noise", "basic", "Рассыпание", "Noise dissolve"),

        T("wipe_l", "wipe", "Шторка слева", "Wipe from left"),
        T("wipe_r", "wipe", "Шторка справа", "Wipe from right"),
        T("wipe_u", "wipe", "Шторка сверху", "Wipe from top"),
        T("wipe_d", "wipe", "Шторка снизу", "Wipe from bottom"),
        T("soft_l", "wipe", "Мягкая шторка слева", "Soft wipe from left"),
        T("soft_r", "wipe", "Мягкая шторка справа", "Soft wipe from right"),
        T("soft_u", "wipe", "Мягкая шторка сверху", "Soft wipe from top"),
        T("soft_d", "wipe", "Мягкая шторка снизу", "Soft wipe from bottom"),
        T("diag", "wipe", "Диагональ", "Diagonal wipe"),
        T("clock_cw", "wipe", "Часы по стрелке", "Clock wipe"),
        T("clock_ccw", "wipe", "Часы против стрелки", "Clock wipe back"),

        T("slide_l", "move", "Наезд влево", "Slide left"),
        T("slide_r", "move", "Наезд вправо", "Slide right"),
        T("slide_u", "move", "Наезд вверх", "Slide up"),
        T("slide_d", "move", "Наезд вниз", "Slide down"),
        T("push_l", "move", "Толчок влево", "Push left"),
        T("push_r", "move", "Толчок вправо", "Push right"),
        T("push_u", "move", "Толчок вверх", "Push up"),
        T("push_d", "move", "Толчок вниз", "Push down"),
        T("uncover_l", "move", "Уход влево", "Uncover left"),
        T("uncover_r", "move", "Уход вправо", "Uncover right"),
        T("uncover_u", "move", "Уход вверх", "Uncover up"),
        T("uncover_d", "move", "Уход вниз", "Uncover down"),
        T("whip_l", "move", "Свайп влево", "Whip pan left"),
        T("whip_r", "move", "Свайп вправо", "Whip pan right"),

        T("circle_open", "shape", "Круг открывается", "Circle open"),
        T("circle_close", "shape", "Круг закрывается", "Circle close"),
        T("diamond", "shape", "Ромб", "Diamond"),
        T("box", "shape", "Квадрат из центра", "Box out"),
        T("heart", "shape", "Сердце", "Heart"),
        T("star", "shape", "Звезда", "Star"),
        T("doors_h", "shape", "Двери в стороны", "Doors open"),
        T("doors_v", "shape", "Двери вверх-вниз", "Doors open vertical"),

        T("blinds_h", "pattern", "Жалюзи", "Blinds"),
        T("blinds_v", "pattern", "Вертикальные жалюзи", "Vertical blinds"),
        T("checker", "pattern", "Шахматы", "Checkerboard"),

        T("zoom_in", "zoom", "Зум внутрь", "Zoom in"),
        T("zoom_out", "zoom", "Зум наружу", "Zoom out"),
        T("zoom_cross", "zoom", "Встречный зум", "Cross zoom"),
        T("spin", "zoom", "Вращение", "Spin"),

        T("pixelate", "fx", "Пиксели", "Pixelate"),
        T("glitch", "fx", "Глитч", "Glitch"),
        T("burn", "fx", "Плёнка горит", "Film burn"),
        T("leak", "fx", "Засветка", "Light leak")
    )

    val IDS: List<String> = ALL.map { it.id }
    private val byId = ALL.associateBy { it.id }

    /** Drawn as a dip of the whole frame to a colour ([EditColor.fadeAt]), not as a mix of two pictures. */
    val COLOR = setOf("black", "white", "flash")

    fun known(id: String): Boolean = id in byId

    /** The transition mixes the last picture of the piece before with this one ([apply]). */
    fun mixes(id: String): Boolean = id in byId && id !in COLOR

    fun name(id: String, ru: Boolean): String = byId[id]?.let { if (ru) it.ru else it.en } ?: id

    fun inGroup(g: String): List<T> = ALL.filter { it.group == g }

    // ---------- pixels ----------

    private const val BLACK = 0xFF000000.toInt()

    private fun ease(p: Float): Float { val x = p.coerceIn(0f, 1f); return x * x * (3 - 2 * x) }

    private fun mix(a: Int, b: Int, k: Float): Int {
        if (k <= 0f) return a
        if (k >= 1f) return b
        val j = 1f - k
        val r = (((a shr 16) and 0xFF) * j + ((b shr 16) and 0xFF) * k).roundToInt()
        val g = (((a shr 8) and 0xFF) * j + ((b shr 8) and 0xFF) * k).roundToInt()
        val bl = ((a and 0xFF) * j + (b and 0xFF) * k).roundToInt()
        return BLACK or (r shl 16) or (g shl 8) or bl
    }

    /** [c] with [add] of light (r, g, b 0..255) laid on top, screen-like. */
    private fun light(c: Int, r: Float, g: Float, b: Float): Int {
        fun ch(v: Int, a: Float) = (v + (255 - v) * (a / 255f).coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return BLACK or (ch((c shr 16) and 0xFF, r) shl 16) or (ch((c shr 8) and 0xFF, g) shl 8) or ch(c and 0xFF, b)
    }

    private fun lum(c: Int): Float = (((c shr 16) and 0xFF) * 0.299f + ((c shr 8) and 0xFF) * 0.587f + (c and 0xFF) * 0.114f) / 255f

    private fun soft(v: Float, edge: Float): Float = (v / edge + 0.5f).coerceIn(0f, 1f)

    /** A steady random number 0..1 for pixel [i]. */
    private fun hash(i: Int): Float {
        var x = i * 374761393 + 668265263
        x = (x xor (x ushr 13)) * 1274126177
        return ((x xor (x ushr 16)) and 0xFFFFFF) / 16777215f
    }

    /**
     * Transition [id] at [p0] (0 — only [prev] is seen, 1 — only [cur]): the result is written into [cur]. [tmp] is a
     * buffer of the same size. Pictures are [w]×[h] ARGB.
     */
    fun apply(id: String, cur: IntArray, prev: IntArray, p0: Float, w: Int, h: Int, tmp: IntArray) {
        val n = min(w * h, min(cur.size, prev.size))
        if (n <= 0 || w <= 0 || h <= 0) return
        if (p0 >= 1f) return
        if (p0 <= 0f) { System.arraycopy(prev, 0, cur, 0, n); return }
        val p = ease(p0)
        val cx = w / 2f
        val cy = h / 2f
        val diag = hypot(cx, cy)
        /** The new picture where [m] gives 1, the old one where 0. */
        fun mask(m: (Int, Int, Int) -> Float) {
            var i = 0
            for (y in 0 until h) for (x in 0 until w) { cur[i] = mix(prev[i], cur[i], m(x, y, i)); i++ }
        }
        fun at(src: IntArray, x: Int, y: Int): Int = if (x in 0 until w && y in 0 until h) src[y * w + x] else -1
        when (id) {
            "dissolve" -> mask { _, _, _ -> p }
            // the bright parts of the new picture come first
            "luma" -> mask { _, _, i -> ((p * 1.6f - (1f - lum(cur[i])) * 0.6f - 0.1f) / 0.4f).coerceIn(0f, 1f) }
            "noise" -> mask { _, _, i -> if (hash(i) < p) 1f else 0f }
            "wipe_l" -> mask { x, _, _ -> if (x < p * w) 1f else 0f }
            "wipe_r" -> mask { x, _, _ -> if (x >= (1 - p) * w) 1f else 0f }
            "wipe_u" -> mask { _, y, _ -> if (y < p * h) 1f else 0f }
            "wipe_d" -> mask { _, y, _ -> if (y >= (1 - p) * h) 1f else 0f }
            "soft_l" -> mask { x, _, _ -> ((p * 1.3f * w - x) / (0.3f * w)).coerceIn(0f, 1f) }
            "soft_r" -> mask { x, _, _ -> ((p * 1.3f * w - (w - x)) / (0.3f * w)).coerceIn(0f, 1f) }
            "soft_u" -> mask { _, y, _ -> ((p * 1.3f * h - y) / (0.3f * h)).coerceIn(0f, 1f) }
            "soft_d" -> mask { _, y, _ -> ((p * 1.3f * h - (h - y)) / (0.3f * h)).coerceIn(0f, 1f) }
            "diag" -> mask { x, y, _ -> ((p * 1.2f - (x.toFloat() / w + y.toFloat() / h) / 2f) / 0.2f).coerceIn(0f, 1f) }
            "clock_cw", "clock_ccw" -> mask { x, y, _ ->
                var a = ((atan2(x - cx, cy - y) + 2 * PI) % (2 * PI) / (2 * PI)).toFloat()
                if (id == "clock_ccw") a = 1f - a
                soft(p - a, 0.01f)
            }
            "circle_open" -> mask { x, y, _ -> soft(p * diag - hypot(x - cx, y - cy), 4f) }
            "circle_close" -> mask { x, y, _ -> soft(hypot(x - cx, y - cy) - (1 - p) * diag, 4f) }
            "diamond" -> mask { x, y, _ -> soft(p * 2f - (abs(x - cx) / cx + abs(y - cy) / cy), 0.02f) }
            "box" -> mask { x, y, _ -> soft(p - max(abs(x - cx) / cx, abs(y - cy) / cy), 0.01f) }
            "heart" -> {
                val s = p * p * 5f * min(w, h) * 0.5f + 1f
                mask { x, y, _ ->
                    if (p > 0.97f) 1f else {
                        val u = (x - cx) / s
                        val v = -(y - cy) / s + 0.25f
                        val q = u * u + v * v - 1
                        if (q * q * q - u * u * v * v * v <= 0f) 1f else 0f
                    }
                }
            }
            "star" -> {
                val s = p * p * 3f * diag + 1f
                mask { x, y, _ ->
                    if (p > 0.97f) 1f else {
                        val r = hypot(x - cx, y - cy)
                        val th = atan2(y - cy, x - cx) + PI / 2
                        val edge = s * (0.62f + 0.38f * cos(5 * th).toFloat())
                        if (r <= edge) 1f else 0f
                    }
                }
            }
            "blinds_h" -> { val band = max(4, h / 10); mask { _, y, _ -> if ((y % band).toFloat() / band < p) 1f else 0f } }
            "blinds_v" -> { val band = max(4, w / 10); mask { x, _, _ -> if ((x % band).toFloat() / band < p) 1f else 0f } }
            "checker" -> {
                val cell = max(4, w / 8)
                mask { x, y, _ ->
                    val odd = ((x / cell) + (y / cell)) % 2
                    val q = (p * 2f - odd).coerceIn(0f, 1f)
                    if ((x % cell).toFloat() / cell < q) 1f else 0f
                }
            }
            "slide_l", "slide_r", "slide_u", "slide_d", "push_l", "push_r", "push_u", "push_d",
            "uncover_l", "uncover_r", "uncover_u", "uncover_d", "whip_l", "whip_r" -> {
                val dir = id.substringAfterLast('_')
                val dx = when (dir) { "l" -> -1; "r" -> 1; else -> 0 }
                val dy = when (dir) { "u" -> -1; "d" -> 1; else -> 0 }
                val kind = id.substringBefore('_')
                // the new picture comes from the opposite side, the old one leaves the way of the move
                val nx = (-dx * (1 - p) * w).roundToInt()
                val ny = (-dy * (1 - p) * h).roundToInt()
                val ox = (dx * p * w).roundToInt()
                val oy = (dy * p * h).roundToInt()
                var i = 0
                for (y in 0 until h) for (x in 0 until w) {
                    val nw = if (kind == "uncover") -1 else at(cur, x - nx, y - ny)
                    val old = if (kind == "slide") prev[i] else at(prev, x - ox, y - oy)
                    tmp[i] = when (kind) {
                        "uncover" -> if (old != -1) old else cur[i]
                        else -> if (nw != -1) nw else if (old != -1) old else BLACK
                    }
                    i++
                }
                if (kind == "whip") {
                    // a fast pan smears the picture along the move
                    val r = (sin(p * PI).toFloat() * w * 0.06f).roundToInt()
                    if (r > 1) {
                        val taps = 8
                        i = 0
                        for (y in 0 until h) {
                            val row = y * w
                            for (x in 0 until w) {
                                var sr = 0; var sg = 0; var sb = 0
                                for (k in 0 until taps) {
                                    val xx = (x + (k - taps / 2) * r / taps).coerceIn(0, w - 1)
                                    val c = tmp[row + xx]
                                    sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF
                                }
                                cur[i++] = BLACK or ((sr / taps) shl 16) or ((sg / taps) shl 8) or (sb / taps)
                            }
                        }
                        return
                    }
                }
                System.arraycopy(tmp, 0, cur, 0, n)
            }
            "doors_h", "doors_v" -> {
                val horiz = id == "doors_h"
                val off = if (horiz) (p * cx).roundToInt() else (p * cy).roundToInt()
                var i = 0
                for (y in 0 until h) for (x in 0 until w) {
                    val old = if (horiz) {
                        if (x < cx) at(prev, x + off, y).takeIf { x + off < cx } else at(prev, x - off, y).takeIf { x - off >= cx }
                    } else {
                        if (y < cy) at(prev, x, y + off).takeIf { y + off < cy } else at(prev, x, y - off).takeIf { y - off >= cy }
                    }
                    tmp[i] = old ?: cur[i]
                    i++
                }
                System.arraycopy(tmp, 0, cur, 0, n)
            }
            "zoom_in", "zoom_out", "zoom_cross", "spin" -> {
                // the old picture grows (and turns) away, the new one settles from big or small
                val so = 1f + p * (if (id == "zoom_out") 0f else 1.5f)
                val sn = when (id) { "zoom_out" -> 2f - p; "zoom_cross" -> 0.5f + 0.5f * p; else -> 1f }
                val rot = if (id == "spin") p * PI.toFloat() / 2 else 0f
                val cs = cos(-rot)
                val sn2 = sin(-rot)
                var i = 0
                for (y in 0 until h) for (x in 0 until w) {
                    val fx = x - cx
                    val fy = y - cy
                    val rx = (fx * cs - fy * sn2) / so + cx
                    val ry = (fx * sn2 + fy * cs) / so + cy
                    val o = at(prev, rx.toInt(), ry.toInt()).let { if (it == -1) BLACK else it }
                    val nwv = if (sn == 1f) cur[i] else at(cur, (fx / sn + cx).toInt(), (fy / sn + cy).toInt()).let { if (it == -1) BLACK else it }
                    tmp[i] = mix(o, nwv, p)
                    i++
                }
                System.arraycopy(tmp, 0, cur, 0, n)
            }
            "pixelate" -> {
                val src = if (p0 < 0.5f) prev else cur
                val block = max(1, ((1f - abs(2 * p0 - 1)) * min(w, h) / 12f).roundToInt())
                var i = 0
                for (y in 0 until h) for (x in 0 until w) { tmp[i++] = src[(y / block * block) * w + (x / block * block)] }
                System.arraycopy(tmp, 0, cur, 0, n)
            }
            "glitch" -> {
                val src = if (p0 < 0.5f) prev else cur
                val k = sin(p0 * PI).toFloat()
                val shift = (k * w * 0.03f).roundToInt()
                val band = max(2, h / 24)
                val seed = (p0 * 13).toInt()
                var i = 0
                for (y in 0 until h) {
                    val b = y / band
                    val jolt = if (hash(b * 31 + seed) < k * 0.6f) ((hash(b * 17 + seed) - 0.5f) * k * w * 0.25f).roundToInt() else 0
                    for (x in 0 until w) {
                        val xx = (x + jolt).coerceIn(0, w - 1)
                        val r = src[y * w + (xx + shift).coerceIn(0, w - 1)]
                        val g = src[y * w + xx]
                        val bl = src[y * w + (xx - shift).coerceIn(0, w - 1)]
                        tmp[i++] = BLACK or (r and 0xFF0000) or (g and 0x00FF00) or (bl and 0x0000FF)
                    }
                }
                System.arraycopy(tmp, 0, cur, 0, n)
            }
            "burn" -> {
                val k = sin(p0 * PI).toFloat()
                mask { _, _, _ -> p }
                var i = 0
                for (y in 0 until h) for (x in 0 until w) {
                    // hot from the corner: orange to white
                    val d = 1f - (hypot(x.toFloat(), (h - y).toFloat()) / (diag * 2f)).coerceIn(0f, 1f)
                    val a = (k * 1.6f * d * d).coerceIn(0f, 1f) * 255f
                    cur[i] = light(cur[i], a, a * 0.55f, a * 0.15f)
                    i++
                }
            }
            "leak" -> {
                val k = sin(p0 * PI).toFloat()
                val bandX = (p0 * 1.6f - 0.3f) * w
                val width = w * 0.35f
                mask { _, _, _ -> p }
                var i = 0
                for (y in 0 until h) for (x in 0 until w) {
                    val d = (x + y * 0.4f - bandX) / width
                    val a = (k * kotlin.math.exp(-d * d)).toFloat() * 230f
                    cur[i] = light(cur[i], a, a * 0.6f, a * 0.75f)
                    i++
                }
            }
            else -> mask { _, _, _ -> p }
        }
    }
}
