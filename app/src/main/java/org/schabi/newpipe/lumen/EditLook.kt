/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Colour of a piece of the main track (like Filters and Adjust in CapCut / YouCut): a preset filter with its
 * strength and four sliders, as one 4×5 colour matrix in the layout of android.graphics.ColorMatrix (offsets on
 * the 0..255 scale). The same matrix is used by the preview (a colour filter on the TextureView), the GPU export
 * (a shader) and the CPU export ([applyTo]). Transitions at the seams: a dip to black or white, or a flash.
 * Pure, no Android.
 */
object EditColor {
    /** Filter ids in menu order ("" = none). */
    val FILTERS = listOf("", "vivid", "warm", "cool", "film", "fade", "vintage", "sepia", "bw", "noir", "pink", "teal")

    fun filterName(id: String): String = when (id) {
        "vivid" -> t("Сочный", "Vivid")
        "warm" -> t("Тёплый", "Warm")
        "cool" -> t("Холодный", "Cool")
        "film" -> t("Кино", "Film")
        "fade" -> t("Блёклый", "Faded")
        "vintage" -> t("Винтаж", "Vintage")
        "sepia" -> t("Сепия", "Sepia")
        "bw" -> t("Ч/Б", "B&W")
        "noir" -> t("Нуар", "Noir")
        "pink" -> t("Розовый", "Rose")
        "teal" -> t("Бирюза", "Teal")
        else -> t("Нет", "None")
    }

    /** Transitions into a piece from the one before it ("" = a plain cut). */
    val TRANSITIONS = listOf("") + EditTrans.IDS
    val TRANS_MS = listOf(300L, 500L, 800L, 1200L)
    const val DEFAULT_TRANS_MS = 500L

    fun transName(id: String): String = if (EditTrans.known(id)) EditTrans.name(id, Settings.lang == "ru") else t("Без перехода", "None")

    private val ID = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )

    fun identity(): FloatArray = ID.copyOf()

    fun isIdentity(m: FloatArray): Boolean = m.indices.all { abs(m[it] - ID[it]) < 1e-4f }

    /** [a] after [b]: the colour goes through [b] first. */
    fun concat(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(20)
        for (i in 0 until 4) {
            for (j in 0 until 5) {
                var s = 0f
                for (k in 0 until 4) s += a[i * 5 + k] * b[k * 5 + j]
                if (j == 4) s += a[i * 5 + 4]
                r[i * 5 + j] = s
            }
        }
        return r
    }

    /** Between no change (k = 0) and [m] (k = 1). */
    fun mix(m: FloatArray, k: Float): FloatArray = FloatArray(20) { ID[it] + (m[it] - ID[it]) * k }

    private fun scale(r: Float, g: Float, b: Float, off: Float = 0f, offR: Float = off, offG: Float = off, offB: Float = off) = floatArrayOf(
        r, 0f, 0f, 0f, offR,
        0f, g, 0f, 0f, offG,
        0f, 0f, b, 0f, offB,
        0f, 0f, 0f, 1f, 0f
    )

    /** Saturation: 0 = grey, 1 = as is, 2 = twice as colourful. */
    fun saturation(s: Float): FloatArray {
        val lr = 0.2126f
        val lg = 0.7152f
        val lb = 0.0722f
        val k = 1 - s
        return floatArrayOf(
            lr * k + s, lg * k, lb * k, 0f, 0f,
            lr * k, lg * k + s, lb * k, 0f, 0f,
            lr * k, lg * k, lb * k + s, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    }

    /** Contrast around the middle grey: 1 = as is. */
    fun contrast(c: Float): FloatArray = scale(c, c, c, 128f * (1 - c))

    fun brightness(b: Float): FloatArray = scale(1f, 1f, 1f, b)

    /** Warmer (> 0, towards orange) or cooler (< 0, towards blue). */
    fun warmth(w: Float): FloatArray = scale(1f + 0.12f * w, 1f + 0.02f * w, 1f - 0.12f * w, 0f, 12f * w, 2f * w, -12f * w)

    private fun sepia(): FloatArray = floatArrayOf(
        0.393f, 0.769f, 0.189f, 0f, 0f,
        0.349f, 0.686f, 0.168f, 0f, 0f,
        0.272f, 0.534f, 0.131f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )

    /** The full-strength matrix of filter [id]. */
    fun filter(id: String): FloatArray = when (id) {
        "vivid" -> concat(contrast(1.08f), saturation(1.4f))
        "warm" -> concat(warmth(0.8f), saturation(1.1f))
        "cool" -> concat(warmth(-0.8f), saturation(1.05f))
        "film" -> concat(scale(1.02f, 1f, 0.96f, 0f, 6f, 0f, 10f), concat(contrast(1.15f), saturation(0.85f)))
        "fade" -> concat(scale(1f, 1f, 1f, 22f), concat(contrast(0.8f), saturation(0.8f)))
        "vintage" -> concat(scale(1f, 1f, 1f, 0f, 18f, 8f, -6f), concat(contrast(0.9f), mix(sepia(), 0.55f)))
        "sepia" -> sepia()
        "bw" -> concat(contrast(1.1f), saturation(0f))
        "noir" -> concat(contrast(1.45f), saturation(0f))
        "pink" -> concat(scale(1.06f, 0.97f, 1.04f, 0f, 10f, 0f, 8f), saturation(1.1f))
        "teal" -> concat(scale(0.94f, 1.02f, 1.06f, 0f, -6f, 4f, 10f), concat(contrast(1.1f), saturation(1.1f)))
        else -> identity()
    }

    /** The colour of piece [c]: its filter at its strength, then the sliders; null when the picture is unchanged. */
    fun matrix(c: VClip): FloatArray? {
        if (!c.hasColor) return null
        var m = mix(filter(c.filter), c.filterK.coerceIn(0f, 1f))
        if (c.contrast != 0f) m = concat(contrast(1f + c.contrast * 0.6f), m)
        if (c.sat != 0f) m = concat(saturation(1f + c.sat), m)
        if (c.warm != 0f) m = concat(warmth(c.warm), m)
        if (c.bright != 0f) m = concat(brightness(c.bright * 70f), m)
        return m.takeIf { !isIdentity(it) }
    }

    /** For a GLSL shader: the 3×3 part column by column and the offsets on the 0..1 scale. */
    fun gl(m: FloatArray): Pair<FloatArray, FloatArray> {
        val mat = FloatArray(9)
        for (col in 0 until 3) for (row in 0 until 3) mat[col * 3 + row] = m[row * 5 + col]
        return mat to floatArrayOf(m[4] / 255f, m[9] / 255f, m[14] / 255f)
    }

    /** The matrix applied to the first [n] ARGB pixels of [pix] in place (the CPU export). */
    fun applyTo(pix: IntArray, m: FloatArray, n: Int = pix.size) {
        for (i in 0 until n) {
            val p = pix[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val nr = (m[0] * r + m[1] * g + m[2] * b + m[4]).roundToInt().coerceIn(0, 255)
            val ng = (m[5] * r + m[6] * g + m[7] * b + m[9]).roundToInt().coerceIn(0, 255)
            val nb = (m[10] * r + m[11] * g + m[12] * b + m[14]).roundToInt().coerceIn(0, 255)
            pix[i] = (p and 0xFF000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
        }
    }

    /** A colour laid over the picture at a moment of a transition. */
    data class Fade(val color: Int, val alpha: Float)

    /**
     * The transition seen at output time [tMs]: around the seam before each piece with a transition the picture goes
     * to the colour and back; on the first piece it comes in from the colour at the very start. Null between them.
     */
    fun fadeAt(clips: List<VClip>, tMs: Long): Fade? {
        if (clips.isEmpty()) return null
        val st = EditTrack.starts(clips)
        var best: Fade? = null
        for (k in clips.indices) {
            val c = clips[k]
            // a mix of two pictures is drawn by [dissolveAt]; at the very start there is no picture before: from black
            if (c.trans.isEmpty() || (EditTrans.mixes(c.trans) && k > 0)) continue
            val half = max(1L, c.transMs / 2)
            val seam = st[k]
            val d = abs(tMs - seam)
            if (k == 0) {
                // the start of the video: from the colour into the picture over the whole length
                if (tMs >= c.transMs) continue
                val a = 1f - tMs.toFloat() / c.transMs
                if (best == null || a > best.alpha) best = Fade(color(c.trans), shape(c.trans, a))
                continue
            }
            if (d >= half) continue
            val a = 1f - d.toFloat() / half
            if (best == null || a > best.alpha) best = Fade(color(c.trans), shape(c.trans, a))
        }
        return best?.takeIf { it.alpha > 0.002f }
    }

    private fun color(trans: String): Int = if (trans == "white" || trans == "flash") 0xFFFFFFFF.toInt() else 0xFF000000.toInt()

    /**
     * A dissolve into piece k: over its first [VClip.transMs] the last picture of the piece before fades out over it.
     * Returns the opacity of that picture at [tMs] (null outside a dissolve) and the index of the piece it ends.
     */
    fun dissolveAt(clips: List<VClip>, tMs: Long): Pair<Float, Int>? {
        if (clips.size < 2) return null
        val st = EditTrack.starts(clips)
        for (k in 1 until clips.size) {
            val c = clips[k]
            if (!EditTrans.mixes(c.trans)) continue
            val d = tMs - st[k]
            val len = min(c.transMs, c.outMs)
            if (d in 0 until len) return (1f - d.toFloat() / max(1L, len)) to k - 1
        }
        return null
    }

    /** The piece [k] ends in a dissolve: its last pictures are kept for the next one. */
    fun dissolvesAfter(clips: List<VClip>, k: Int): Boolean = clips.getOrNull(k + 1)?.trans?.let { EditTrans.mixes(it) } == true

    /** [still] laid over the first [n] pixels of [pix] at opacity [a], in place. */
    fun mixInto(pix: IntArray, still: IntArray, a: Float, n: Int = pix.size) {
        val k = a.coerceIn(0f, 1f)
        val j = 1f - k
        for (i in 0 until n) {
            val p = pix[i]
            val q = still[i]
            val r = (((p shr 16) and 0xFF) * j + ((q shr 16) and 0xFF) * k).roundToInt()
            val g = (((p shr 8) and 0xFF) * j + ((q shr 8) and 0xFF) * k).roundToInt()
            val b = ((p and 0xFF) * j + (q and 0xFF) * k).roundToInt()
            pix[i] = (p and 0xFF000000.toInt()) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
        }
    }

    /** A flash is short and bright: it peaks harder and falls away faster than a dip. */
    private fun shape(trans: String, a: Float): Float = if (trans == "flash") min(1f, a * a * 1.2f) else a

    /** [fade] laid over the first [n] ARGB pixels of [pix] in place. */
    fun blend(pix: IntArray, fade: Fade, n: Int = pix.size) {
        val a = fade.alpha.coerceIn(0f, 1f)
        val k = 1f - a
        val cr = ((fade.color shr 16) and 0xFF) * a
        val cg = ((fade.color shr 8) and 0xFF) * a
        val cb = (fade.color and 0xFF) * a
        for (i in 0 until n) {
            val p = pix[i]
            val r = (((p shr 16) and 0xFF) * k + cr).roundToInt().coerceIn(0, 255)
            val g = (((p shr 8) and 0xFF) * k + cg).roundToInt().coerceIn(0, 255)
            val b = ((p and 0xFF) * k + cb).roundToInt().coerceIn(0, 255)
            pix[i] = (p and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
    }
}

/**
 * The canvas of the editor (like "Format" in CapCut, "Canvas" in YouCut): the shape of the exported frame
 * ([EProject.ratio], "" = the shape of the video), whether the video fits into it with a background colour or
 * fills it (the edges cut off). Pure, no Android.
 */
object EditCanvas {
    val RATIOS = listOf("", "9:16", "16:9", "1:1", "4:5", "3:4", "4:3")
    val BACKGROUNDS = listOf(
        0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF1F2024.toInt(), 0xFFF3E9DC.toInt(), 0xFF0B2545.toInt(),
        0xFF1B5E20.toInt(), 0xFF880E4F.toInt(), 0xFFFFD60A.toInt(), 0xFF6750A4.toInt(), 0xFFFF7043.toInt()
    )

    fun ratioName(r: String): String = when (r) {
        "9:16" -> t("9:16 · Shorts, Reels, TikTok", "9:16 · Shorts, Reels, TikTok")
        "16:9" -> t("16:9 · YouTube", "16:9 · YouTube")
        "1:1" -> t("1:1 · квадрат", "1:1 · square")
        "4:5" -> t("4:5 · лента Instagram", "4:5 · Instagram feed")
        "3:4" -> "3:4"
        "4:3" -> "4:3"
        else -> t("Как у видео", "Original")
    }

    /** "9:16" → 9/16 (width / height); null for the shape of the video or nonsense. */
    fun aspect(r: String): Float? {
        val a = r.substringBefore(':').toFloatOrNull() ?: return null
        val b = r.substringAfter(':', "").toFloatOrNull() ?: return null
        return if (a > 0f && b > 0f) a / b else null
    }

    /** The frame for a [vw]×[vh] video in shape [ratio]: the video fits in it whole, one of its sides kept. */
    fun frame(vw: Int, vh: Int, ratio: String): Pair<Int, Int> {
        val a = aspect(ratio) ?: return vw to vh
        if (vw <= 0 || vh <= 0) return vw to vh
        val va = vw.toFloat() / vh
        return if (a > va) (vh * a).roundToInt() to vh else vw to (vw / a).roundToInt()
    }

    fun frame(p: EProject): Pair<Int, Int> = frame(p.w, p.h, p.ratio)

    /** The size of the exported video: the frame, even, its long side at most [maxSide]. */
    fun outSize(vw: Int, vh: Int, ratio: String, maxSide: Int): Pair<Int, Int> {
        val (fw, fh) = frame(vw, vh, ratio)
        return StudioEdit.outSize(fw, fh, maxSide)
    }

    /** Where a [vw]×[vh] video goes in a [fw]×[fh] frame (pixels, centred): whole inside it, or covering it when [fill]. */
    fun videoRect(vw: Float, vh: Float, fw: Float, fh: Float, fill: Boolean): FRect {
        if (vw <= 0f || vh <= 0f) return FRect(0f, 0f, fw, fh)
        val k = if (fill) max(fw / vw, fh / vh) else min(fw / vw, fh / vh)
        val w = vw * k
        val h = vh * k
        return FRect((fw - w) / 2, (fh - h) / 2, (fw + w) / 2, (fh + h) / 2)
    }

    /** The size a [w]×[h] video shows at when turned by [rot] degrees. */
    fun turned(w: Int, h: Int, rot: Int): Pair<Int, Int> = if ((rot / 90) % 2 != 0) h to w else w to h

    /**
     * The corners of the video quad for OpenGL (x, y of bottom-left, bottom-right, top-left, top-right, matching
     * texture corners (0,0) (1,0) (0,1) (1,1)): mirrored, enlarged by [zoom] and turned clockwise by [rot].
     */
    fun quad(mirror: Boolean, zoom: Float, rot: Int): FloatArray {
        val sx = if (mirror) -zoom else zoom
        val q = floatArrayOf(-sx, -zoom, sx, -zoom, -sx, zoom, sx, zoom)
        val turns = ((rot / 90) % 4 + 4) % 4
        repeat(turns) {
            for (i in 0 until 4) {
                val x = q[i * 2]
                val y = q[i * 2 + 1]
                // clockwise: (x, y) -> (y, -x)
                q[i * 2] = y
                q[i * 2 + 1] = -x
            }
        }
        return q
    }

    /** The project's frame differs from its video: the export draws the video into a rectangle on the background. */
    fun reshaped(p: EProject): Boolean = aspect(p.ratio) != null && frame(p) != (p.w to p.h)
}

/**
 * Music and sounds over the video (block kind "audio", like the audio track in CapCut): a file in the project
 * folder ([EBlock.file]) heard from its moment [EBlock.srcMs] over the time of the block, at [EBlock.volume], fading in
 * and out when [EBlock.animIn] / [EBlock.animOut] is "fade"; the video itself at [EBlock.mainVolume] meanwhile.
 * Pure, no Android.
 */
object EditMusic {
    const val KIND = "audio"
    const val FADE_MS = 1500L

    fun isSound(b: EBlock): Boolean = b.kind == KIND && b.file.isNotEmpty()

    /** The sound blocks heard at [tMs] (several can overlap). */
    fun active(blocks: List<EBlock>, tMs: Long): List<EBlock> = blocks.filter { isSound(it) && tMs >= it.startMs && tMs < it.endMs }

    /** Loudness of [b] at output time [tMs], with its fades (0 outside the block). */
    fun gain(b: EBlock, tMs: Long): Float {
        if (tMs < b.startMs || tMs >= b.endMs) return 0f
        val fade = min(FADE_MS, b.durMs / 2).coerceAtLeast(1)
        var g = b.volume
        if (b.animIn == "fade") g *= ((tMs - b.startMs).toFloat() / fade).coerceIn(0f, 1f)
        if (b.animOut == "fade") g *= ((b.endMs - tMs).toFloat() / fade).coerceIn(0f, 1f)
        return g
    }

    /** A sound effect of an insert (added by the wizard): music ducks under it. */
    fun isSfx(b: EBlock): Boolean = b.kind == KIND && b.text.startsWith("✨")

    /** Music [b] at [tMs] ducks to 55 % while a sound of an insert plays (80 ms ramps). */
    fun duck(blocks: List<EBlock>, b: EBlock, tMs: Long): Float {
        if (isSfx(b)) return 1f
        var k = 1f
        for (s in blocks) {
            if (!isSfx(s) || tMs < s.startMs - 80 || tMs > s.endMs + 80) continue
            val edge = min(tMs - (s.startMs - 80), (s.endMs + 80) - tMs).coerceAtLeast(0)
            k = min(k, 1f - 0.45f * (edge / 80f).coerceIn(0f, 1f))
        }
        return k
    }

    /** Loudness of the video itself at [tMs]: quieter under music that asks for it. */
    fun mainVolume(blocks: List<EBlock>, tMs: Long): Float = active(blocks, tMs).fold(1f) { v, b -> v * b.mainVolume }

    /** Sounds that change the export. */
    fun mixes(blocks: List<EBlock>): Boolean = blocks.any { isSound(it) && (it.volume > 0f || it.mainVolume != 1f) }
}

/**
 * Auto subtitles (like "Auto captions" in CapCut): the words of the voice grouped into short captions — a few words,
 * not across a long pause or the end of a sentence, not longer than a few seconds. They become ordinary caption
 * blocks marked with [TAG], so all of them can be restyled or removed at once. Pure, no Android.
 */
object EditCaptions {
    const val TAG = "subs"
    /** Words in one caption: one word (TikTok style), a short line, a long line. */
    val SIZES = listOf(1, 3, 6)
    /** Height of the caption centre in the frame: low, middle, high. */
    val PLACES = listOf(0.8f, 0.5f, 0.2f)

    /** A caption: its text, time and when each of its words is said (absolute ms). */
    data class Cue(val text: String, val startMs: Long, val endMs: Long, val wordStarts: List<Long> = emptyList())

    /**
     * Motion of a caption by the spoken words: karaoke (said words in the accent), word (words appear as said),
     * bounce (the word being said jumps up larger), box (a plate of the accent under the word being said),
     * wave (each word rises into place as it is said); pop (a word pops in larger as said), stamp (it slams in from
     * big), marker (a highlighter runs behind the said words), type (letters typed as said), slide (words slide in from
     * the left), glow (the word being said glows), shake (it shakes), underline (a bar grows under it), focus (it is
     * larger, the rest dimmed).
     * Entrances as each word is said: drop (falls from above and bounces), rise (springs up from below), zoom (grows
     * from nothing), blur (swims in from a motion blur), flip (turns over like a card), spin (spins in), swing (swings
     * down from its top edge), elastic (jelly wobble), squash (lands with squash and stretch), skew (whooshes in from
     * the right, leaning), scramble (random letters decode into the word), flicker (lights up like a neon tube),
     * glitch (jitters in and settles), unfold (opens from its middle), roll (rolls in from the left).
     */
    val MOTIONS = listOf("", "karaoke", "word", "bounce", "box", "wave", "pop", "stamp", "marker", "type", "slide", "glow", "shake", "underline", "focus",
        "drop", "rise", "zoom", "blur", "flip", "spin", "swing", "elastic", "squash", "skew", "scramble", "flicker", "glitch", "unfold", "roll")

    /** The entrances added after the first 15 motions (each word comes in on its own). */
    val ENTRANCES = MOTIONS.drop(15)

    /** Motions that make sense with one word a caption. */
    val SINGLE = setOf("bounce", "pop", "stamp", "type", "slide", "glow", "shake") + ENTRANCES

    /** How long a word's entrance lasts with [motion], ms (the longer ones bounce or wobble). */
    fun inMs(motion: String): Long = when (motion) {
        "drop", "squash", "swing" -> 420
        "elastic", "scramble", "flicker" -> 520
        "spin", "roll", "rise", "flip", "glitch" -> 380
        "blur", "unfold", "skew", "zoom" -> 300
        else -> 220
    }

    /**
     * How one word of a caption looks now: opacity, shift ([dx], [dy] in letter sizes), scale, turn (degrees), in the
     * accent ([hot]), on an accent plate ([box]), how far the highlighter ([marker]) and the bar under it ([underline])
     * have run (0..1), glowing, the share of its letters shown ([chars]) and whether it is still to be said ([pending]).
     */
    data class WordFx(
        val alpha: Float = 1f, val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f, val rot: Float = 0f,
        val hot: Boolean = false, val box: Boolean = false, val marker: Float = 0f, val underline: Float = 0f,
        val glow: Boolean = false, val chars: Float = 1f, val pending: Boolean = false,
        /** Horizontal and vertical scale on top of [scale] (flip, squash, unfold). */
        val sx: Float = 1f, val sy: Float = 1f,
        /** Lean of the letters (tangent, negative = to the right). */
        val skew: Float = 0f,
        /** Motion-blur ghosts left and right, 0..1 (their spread and strength). */
        val ghost: Float = 0f,
        /** Share of the letters still shown as random ones (0 = the word), and the step that picks them. */
        val scramble: Float = 0f, val tick: Int = 0
    )

    private const val SCRAMBLE = "#%&@$*+=?!<>/\\0123456789ABCDEFXYZЖЩЮЯ"

    /**
     * [word] with the first letters real and the rest random ones while [fx] scrambles (spaces and punctuation kept);
     * the same [i] and tick give the same letters.
     */
    fun scrambled(word: String, fx: WordFx, i: Int): String {
        if (fx.scramble <= 0.001f || word.isEmpty()) return word
        val real = ((1f - fx.scramble) * word.length).toInt()
        val sb = StringBuilder(word.length)
        for ((j, ch) in word.withIndex()) {
            sb.append(if (j < real || !ch.isLetterOrDigit()) ch
            else SCRAMBLE[((i * 131 + j * 31 + fx.tick * 17) and 0x7FFFFFFF) % SCRAMBLE.length])
        }
        return sb.toString()
    }

    private fun backOut(p: Float): Float {
        val c1 = 1.70158f
        val q = p - 1f
        return 1f + (c1 + 1f) * q * q * q + c1 * q * q
    }

    private fun easeOut(p: Float): Float = 1f - (1f - p) * (1f - p)

    private fun bounceOut(p: Float): Float {
        val n = 7.5625f
        val d = 2.75f
        return when {
            p < 1f / d -> n * p * p
            p < 2f / d -> (p - 1.5f / d).let { n * it * it + 0.75f }
            p < 2.5f / d -> (p - 2.25f / d).let { n * it * it + 0.9375f }
            else -> (p - 2.625f / d).let { n * it * it + 0.984375f }
        }
    }

    /** 0 → 1 overshooting and settling with a few damped wobbles. */
    private fun elasticOut(p: Float): Float =
        if (p <= 0f) 0f else if (p >= 1f) 1f
        else (Math.pow(2.0, -10.0 * p) * kotlin.math.sin((p * 10 - 0.75) * (2 * Math.PI / 3)) + 1).toFloat()

    /** Damped wobble around 0 (starts at 0, ends at 0). */
    private fun wobble(p: Float, times: Int = 3): Float = (kotlin.math.sin(p * Math.PI * 2 * times) * (1f - p)).toFloat()

    /**
     * The look of word [i] with [motion] when word [cur] is being said (−1 = none yet) and [p] (0..1) is how far word
     * [i] is into its entrance. "" (or an unknown motion) = every word as it is.
     */
    fun fx(motion: String, i: Int, cur: Int, p: Float): WordFx {
        val said = cur >= 0 && i <= cur
        val now = i == cur
        val hidden = WordFx(alpha = 0f, pending = true)
        return when (motion) {
            "karaoke" -> WordFx(hot = said, pending = !said)
            "word" -> if (said) WordFx(alpha = 0.25f + 0.75f * p) else hidden
            "wave" -> if (said) WordFx(alpha = p, dy = 0.4f * (1f - p)) else hidden
            "bounce" -> if (now) {
                val s = kotlin.math.sin(Math.PI * p).toFloat()
                WordFx(dy = -0.16f * s, scale = 1.12f + 0.12f * s, hot = true)
            } else WordFx()
            "box" -> WordFx(box = now)
            "pop" -> if (said) WordFx(alpha = (p * 2.5f).coerceAtMost(1f), scale = 0.45f + 0.55f * backOut(p), hot = now) else hidden
            "stamp" -> if (said) WordFx(alpha = (p * 3f).coerceAtMost(1f), scale = 1f + 0.7f * (1f - p) * (1f - p), hot = now) else hidden
            "marker" -> WordFx(marker = if (said) easeOut(p) else 0f, pending = !said)
            "type" -> if (said) WordFx(chars = p) else hidden
            "slide" -> if (said) WordFx(alpha = p, dx = -0.6f * (1f - easeOut(p))) else hidden
            "glow" -> WordFx(glow = now, hot = now, alpha = if (said) 1f else 0.55f, pending = !said)
            "shake" -> if (now) WordFx(rot = 8f * kotlin.math.sin(p * Math.PI * 4).toFloat() * (1f - p), hot = true) else WordFx()
            "underline" -> WordFx(underline = if (now) easeOut(p) else 0f)
            "focus" -> if (now) WordFx(scale = 1f + 0.1f * easeOut(p), hot = true) else WordFx(alpha = 0.4f)
            "drop" -> if (said) WordFx(alpha = (p * 4f).coerceAtMost(1f), dy = -1.1f * (1f - bounceOut(p)), hot = now) else hidden
            "rise" -> if (said) WordFx(alpha = (p * 2f).coerceAtMost(1f), dy = 0.9f * (1f - backOut(p)), hot = now) else hidden
            "zoom" -> if (said) WordFx(alpha = (p * 2f).coerceAtMost(1f), scale = easeOut(p).coerceAtLeast(0.02f), hot = now) else hidden
            "blur" -> if (said) WordFx(alpha = p, scale = 1.18f - 0.18f * easeOut(p), ghost = 1f - easeOut(p), hot = now) else hidden
            "flip" -> if (said) WordFx(alpha = (p * 3f).coerceAtMost(1f), sy = backOut(p).coerceAtLeast(0.02f), hot = now) else hidden
            "spin" -> if (said) WordFx(alpha = (p * 2.5f).coerceAtMost(1f), rot = -200f * (1f - easeOut(p)), scale = 0.3f + 0.7f * backOut(p), hot = now)
                else hidden
            "swing" -> if (said) WordFx(alpha = (p * 3f).coerceAtMost(1f), rot = -70f * (1f - p) * kotlin.math.cos(p * Math.PI * 2.5).toFloat(),
                dy = -0.25f * (1f - easeOut(p)), hot = now) else hidden
            "elastic" -> if (said) {
                val e = elasticOut(p)
                WordFx(alpha = (p * 4f).coerceAtMost(1f), sx = e.coerceAtLeast(0.02f), sy = (2f - e).coerceIn(0.6f, 1.4f), hot = now)
            } else hidden
            "squash" -> if (said) {
                // falls (stretched tall), lands flat, springs back
                if (p < 0.4f) {
                    val q = p / 0.4f
                    WordFx(alpha = (q * 3f).coerceAtMost(1f), dy = -0.9f * (1f - q * q), sx = 0.8f, sy = 1.25f, hot = now)
                } else {
                    val w = wobble((p - 0.4f) / 0.6f, 2)
                    WordFx(sx = 1f + 0.3f * w, sy = 1f - 0.3f * w, hot = now)
                }
            } else hidden
            "skew" -> if (said) WordFx(alpha = (p * 2f).coerceAtMost(1f), dx = 0.9f * (1f - easeOut(p)), skew = -0.45f * (1f - easeOut(p)),
                ghost = 0.6f * (1f - p), hot = now) else hidden
            "scramble" -> if (said) WordFx(scramble = (1f - p).coerceIn(0f, 1f), tick = (p * 14).toInt(), hot = now) else hidden
            "flicker" -> if (said) {
                // off-on blinks that settle: lit share of the pattern grows
                val lit = when {
                    p >= 0.8f -> true
                    else -> ((p * 20).toInt() * 7 + 3) % 10 < (3 + p * 8).toInt()
                }
                WordFx(alpha = if (lit) 1f else 0.12f, glow = lit && p < 0.8f, hot = now)
            } else hidden
            "glitch" -> if (said) {
                val k = (p * 12).toInt()
                val j = if (p >= 0.85f) 0f else (((i * 37 + k * 53) % 9) - 4) / 4f * (1f - p)
                WordFx(alpha = if (p < 0.85f && k % 3 == 1) 0.35f else 1f, dx = 0.22f * j, dy = 0.06f * j, skew = 0.25f * j,
                    sx = 1f + 0.15f * kotlin.math.abs(j), hot = now)
            } else hidden
            "unfold" -> if (said) WordFx(alpha = (p * 2f).coerceAtMost(1f), sx = backOut(p).coerceAtLeast(0.02f), hot = now) else hidden
            "roll" -> if (said) WordFx(alpha = (p * 2f).coerceAtMost(1f), dx = -1.4f * (1f - easeOut(p)), rot = -360f * (1f - easeOut(p)), hot = now)
                else hidden
            else -> WordFx()
        }
    }

    /** Index of the word said at [tMs] of block [b] (−1 before the first one); −1 without word times. */
    fun wordAt(b: EBlock, tMs: Long): Int {
        if (b.wordMs.isEmpty()) return -1
        val at = tMs - b.startMs
        return b.wordMs.indexOfLast { it <= at }
    }

    /** How far word [i] of [b] is into its entrance at [tMs] (0..1 over [ms], by default as long as its motion's). */
    fun wordIn(b: EBlock, i: Int, tMs: Long, ms: Long = inMs(b.motion)): Float {
        val s = b.wordMs.getOrNull(i) ?: return 1f
        return ((tMs - b.startMs - s).toFloat() / ms).coerceIn(0f, 1f)
    }

    fun isSub(b: EBlock): Boolean = b.kind == "text" && b.ask == TAG

    /**
     * [blocks] with the subtitles made again from [words]: [size] words a caption (one word in capitals), caption
     * look [look], height [y] (fraction), entrance [anim], on a [fw]×[fh] frame of a [totalMs] long video.
     */
    fun withSubs(blocks: List<EBlock>, words: List<SWord>, size: Int, look: String, y: Float, anim: String, fw: Int, fh: Int, totalMs: Long,
                 motion: String = "", font: String = ""): List<EBlock> {
        val list = blocks.filterNot { isSub(it) }.toMutableList()
        var next = (list.mapNotNull { it.id.removePrefix("b").toIntOrNull() }.maxOrNull() ?: 0) + 1
        // never two captions at once: what starts past the end is not pressed onto the last one, and the last one ends with the video
        for (c in cues(words, size).filter { it.startMs <= totalMs - StudioEdit.MIN_MS }) {
            val text = if (size == 1) c.text.uppercase() else c.text
            val ratio = StudioEdit.textRatio(text)
            val w = StudioEdit.fitWidth(StudioEdit.defaultWidth("text", fh >= fw), ratio, fw, fh)
            list += StudioEdit.clampTime(EBlock("b" + next++, "text", c.startMs, maxOf(StudioEdit.MIN_MS, c.endMs - c.startMs), x = 0.5f, y = y, w = w,
                ratio = ratio, animIn = if (motion.isNotEmpty() && size > 1) "fade" else anim, animOut = "none", look = look, text = text, ask = TAG,
                over = if (font.isNotEmpty()) BlockLook(font = font) else null,
                motion = if (size > 1 || motion in SINGLE) motion else "", wordMs = c.wordStarts.map { it - c.startMs }), totalMs)
        }
        return list
    }

    private fun endsSentence(w: String) = w.trimEnd().lastOrNull()?.let { it in ".!?…" } == true

    /** Captions of at most [maxWords] words and [maxMs]; a pause over [gapMs] or a sentence end starts a new one. */
    fun cues(words: List<SWord>, maxWords: Int, maxMs: Long = 3000, gapMs: Long = 700, minMs: Long = 400): List<Cue> {
        val n = maxWords.coerceAtLeast(1)
        val groups = ArrayList<List<SWord>>()
        var cur = ArrayList<SWord>()
        for (w in words.filter { it.text.isNotBlank() }.sortedBy { it.startMs }) {
            val last = cur.lastOrNull()
            val cut = last != null && (cur.size >= n || w.startMs - last.endMs > gapMs || w.endMs - cur.first().startMs > maxMs || endsSentence(last.text))
            if (cut) {
                groups += cur
                cur = ArrayList()
            }
            cur += w
        }
        if (cur.isNotEmpty()) groups += cur
        val out = ArrayList<Cue>()
        groups.forEachIndexed { i, g ->
            val start = g.first().startMs
            val next = groups.getOrNull(i + 1)?.first()?.startMs ?: Long.MAX_VALUE
            val end = max(g.last().endMs, start + minMs).coerceAtMost(next).coerceAtLeast(start + 1)
            out += Cue(g.joinToString(" ") { it.text.trim() }, start, end, g.map { it.startMs })
        }
        return out
    }
}

/**
 * Keyframes of a block (like CapCut's ◆): at chosen moments the block has its own place, width, turn and opacity,
 * and in between it moves smoothly (ease in-out); before the first and after the last key it stays. Pure, no Android.
 */
object EditKeys {
    /** Two keys closer than this are one. */
    const val NEAR_MS = 120L

    fun keyOf(b: EBlock, atMs: Long): EKey = EKey(atMs, b.x, b.y, b.w, b.rot, b.opacity)

    private fun ease(k: Float): Float = k * k * (3 - 2 * k)

    private fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k

    /** [b] as it is at output time [tMs]. */
    fun at(b: EBlock, tMs: Long): EBlock {
        val keys = b.keys
        if (keys.isEmpty()) return b
        val rel = tMs - b.startMs
        val k = when {
            rel <= keys.first().atMs -> keys.first()
            rel >= keys.last().atMs -> keys.last()
            else -> {
                val i = keys.indexOfLast { it.atMs <= rel }
                val a = keys[i]
                val c = keys[i + 1]
                val f = ease(((rel - a.atMs).toFloat() / max(1L, c.atMs - a.atMs)).coerceIn(0f, 1f))
                EKey(rel, lerp(a.x, c.x, f), lerp(a.y, c.y, f), lerp(a.w, c.w, f), lerp(a.rot, c.rot, f), lerp(a.opacity, c.opacity, f))
            }
        }
        return b.copy(x = k.x, y = k.y, w = k.w, rot = k.rot, opacity = k.opacity)
    }

    /** The key of [b] near output time [tMs], if any. */
    fun near(b: EBlock, tMs: Long): EKey? = b.keys.firstOrNull { abs(it.atMs - (tMs - b.startMs)) <= NEAR_MS }

    /** A key at [tMs] with the look of [pose] (replacing one that is near); the first key also keeps the look. */
    fun set(b: EBlock, tMs: Long, pose: EBlock): EBlock {
        val rel = (tMs - b.startMs).coerceIn(0, b.durMs)
        val k = keyOf(pose, rel)
        val keys = b.keys.filter { abs(it.atMs - rel) > NEAR_MS } + k
        return b.copy(keys = keys.sortedBy { it.atMs }, x = pose.x, y = pose.y, w = pose.w, rot = pose.rot, opacity = pose.opacity)
    }

    /** Without the key near [tMs]. */
    fun remove(b: EBlock, tMs: Long): EBlock = b.copy(keys = b.keys.filter { abs(it.atMs - (tMs - b.startMs)) > NEAR_MS })

    fun json(keys: List<EKey>): org.json.JSONArray = org.json.JSONArray().apply {
        keys.forEach { k ->
            put(org.json.JSONObject().put("t", k.atMs).put("x", k.x.toDouble()).put("y", k.y.toDouble()).put("w", k.w.toDouble())
                .put("rot", k.rot.toDouble()).put("op", k.opacity.toDouble()))
        }
    }

    fun from(a: org.json.JSONArray?): List<EKey> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        fun f(k: String, d: Double) = o.optDouble(k, d).toFloat().takeIf { !it.isNaN() } ?: d.toFloat()
        EKey(max(0L, o.optLong("t")), f("x", 0.5), f("y", 0.5), f("w", 0.6).coerceIn(StudioEdit.MIN_W, StudioEdit.MAX_W), f("rot", 0.0), f("op", 1.0).coerceIn(0f, 1f))
    }.sortedBy { it.atMs }
}
