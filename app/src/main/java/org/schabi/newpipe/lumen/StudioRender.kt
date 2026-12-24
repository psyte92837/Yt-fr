/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Look of the video. DARK: kinetic word groups on a dark screen; LIGHT: headline + one big word at a time
 * on a light screen; VIDEO: the speaker's own video with one word at a time, graphics as light inserts or cards on top.
 */
/** DARK, LIGHT, VIDEO (own video or clips) and EXPLAIN — the explainer «Разбор» (see [StudioExplain]). */
enum class StudioStyle { DARK, LIGHT, VIDEO, EXPLAIN }

/** Everything needed to draw any frame of the video. */
class StudioPlan(
    val script: SScript,
    val words: List<SWord>,
    val times: List<SceneTime>,
    val captions: List<List<IntRange>>,
    val totalMs: Long,
    val style: StudioStyle,
    val accent: Int,
    /** VIDEO style: graphics drawn over the video instead of full-screen light inserts. */
    val overlay: Boolean = false,
    /** VIDEO style: camera zooms and push-ins on the video. */
    val zooms: Boolean = true,
    /** VIDEO style: inserts slide in instead of a plain fade. */
    val transitions: Boolean = true,
    /** Voice loudness per 20 ms (0..1) when the picture pulses with the voice. */
    val pulse: FloatArray? = null,
    /** Folder of animated Noto emoji (Lottie) when emoji are animated; null = still emoji. */
    val emojiDir: File? = null,
    /** Cuts task: scenes that show a YouTube clip; every other scene is a graphic insert. Null = not a cut montage. */
    val clipScenes: Set<Int>? = null,
    /** Cartoon task: the characters on the stage (null = not a cartoon). */
    val cast: List<SChar>? = null,
    /** Saved motion templates by id, for scenes of kind "tpl:id". */
    val templates: Map<String, MotionTpl> = emptyMap(),
    /** What is drawn over the picture: subtitles and/or schemes. */
    val layers: StudioLayers = StudioLayers.ALL,
    /** Size of a scheme over a background (video, clip, photo), fraction of its full-screen size. */
    val overScale: Float = 0.8f,
    /** Look of the info-schemes (null = auto from the palette) and where they go in a montage. */
    val schemeStyle: SchemeStyle? = null,
    val schemePlace: String = "overlay",
    val schemeAnchor: String = "auto",
    /** Animation with characters: how schemes are shown ([StudioLayers.TOON_MODES]). */
    val toonSchemes: String = "board",
    /** Background of the blocks (schemes, tiles, cards): solid, glass or clear ([StudioOverlay.BGS]). */
    val blockBg: String = "solid",
    /** What the scenes show that would cover the video with a full-screen scheme ([StudioOverlay.FULLS]). */
    val fullMode: String = StudioOverlay.FULL,
    /** A built-in caption style ([TextStyles]) for the subtitles of every video style; null = the style's own subtitles. */
    val captionStyle: TextStyle? = null,
    /** "Bones" section: the skeleton animation that is the whole picture (null = the usual graphics). */
    val bones: BonesShow? = null
) {
    val subs get() = layers.subs
    val graphics get() = layers.graphics

    val steps = Studio.stepNumbers(script.scenes)

    /** Time of cue [c] of the scene at [st]: the start of its word. */
    private fun cueMs(st: SceneTime, c: SCue): Long = words.getOrNull(st.words.first + c.at)?.takeIf { st.words.first + c.at in st.words }?.startMs ?: st.startMs

    /** Words highlighted by the AI director (indices into [words]). */
    val emph: Set<Int> = times.flatMap { st ->
        val sc = script.scenes.getOrNull(st.scene)
        if (sc == null || sc.emph.isEmpty()) emptyList() else StudioDirector.emphWords(words.map { it.text }, st.words, sc.emph).toList()
    }.toSet()

    /** Camera punch-ins of every scene, ms. */
    val zoomMs: List<List<Long>> = times.map { st -> script.scenes.getOrNull(st.scene)?.cues.orEmpty().filter { it.type == "zoom" }.map { cueMs(st, it) }.sorted() }

    /** Animated shapes of every scene with the times of their key frames. */
    val shapes: List<List<Pair<SShape, List<Long>>>> = times.map { st ->
        script.scenes.getOrNull(st.scene)?.shapes.orEmpty().map { sh ->
            sh to StudioKeys.times(sh.keys) { k -> words.getOrNull(st.words.first + k)?.takeIf { st.words.first + k in st.words }?.startMs ?: st.startMs }
        }
    }

    /** Shapes of the motion template of every scene ("tpl:id"), with absolute key times; empty when the template is missing. */
    val tplShapes: List<List<Pair<SShape, List<Long>>>> = times.map { st ->
        val sc = script.scenes.getOrNull(st.scene)
        val t = sc?.kind?.takeIf { Studio.isTpl(it) }?.let { templates[it.removePrefix("tpl:")] }
        if (sc == null || t == null) emptyList()
        else runCatching {
            StudioMotionTpl.compile(t, sc, words, st.words, st.startMs, st.endMs, st.words.firstOrNull { it in emph } ?: StudioWords.keyWord(words, st.words))
        }.getOrDefault(emptyList())
    }

    /** Appear times of the info-scheme nodes of every scene (lumen.scheme), ms. */
    val schemeMs: List<List<Long>> = times.map { st ->
        script.scenes.getOrNull(st.scene)?.scheme?.let { StudioScheme.reveal(it, words, st.words, st.startMs, st.endMs) }.orEmpty()
    }

    /** Stickers of every scene with their time. */
    /** EXPLAIN style: scenes that open a numbered chapter. */
    val chapters: List<Int> by lazy { if (style == StudioStyle.EXPLAIN) StudioExplain.chapters(script.scenes, times) else emptyList() }
    val pops: List<List<Pair<Long, SCue>>> = times.map { st -> script.scenes.getOrNull(st.scene)?.cues.orEmpty().filter { it.type == "pop" }.map { cueMs(st, it) to it } }

    companion object {
        /** [ranges] = words of every scene when known exactly (Edge voice per scene); otherwise split by word counts. */
        fun build(
            script: SScript, words: List<SWord>, totalMs: Long, style: StudioStyle, accent: Int,
            ranges: List<IntRange>? = null, overlay: Boolean = false, zooms: Boolean = true, transitions: Boolean = true,
            pulse: FloatArray? = null, emojiDir: File? = null, clipScenes: Set<Int>? = null, cast: List<SChar>? = null,
            templates: Map<String, MotionTpl> = emptyMap(), layers: StudioLayers = StudioLayers.ALL, overScale: Float = 0.8f,
            schemeStyle: SchemeStyle? = null, schemePlace: String = "overlay", schemeAnchor: String = "auto",
            toonSchemes: String = "board", blockBg: String = "solid", fullMode: String = StudioOverlay.FULL, captionStyle: TextStyle? = null
        ): StudioPlan {
            val ranges = ranges?.takeIf { it.size == script.scenes.size }
                ?: Studio.assignScenes(words.size, script.scenes.map { Studio.tokens(it.say).size })
            val times = Studio.sceneTimes(words, ranges, totalMs)
            val single = style != StudioStyle.DARK && style != StudioStyle.EXPLAIN && cast == null
            val caps = ranges.map {
                if (captionStyle != null) Studio.captions(words, it, maxWords = captionStyle.words, maxChars = if (captionStyle.words <= 2) 18 else 30)
                else if (style == StudioStyle.EXPLAIN && cast == null) Studio.captions(words, it, StudioExplain.CAPTION_WORDS, StudioExplain.CAPTION_CHARS)
                else Studio.captions(words, it, maxWords = if (single) 1 else 4)
            }
            return StudioPlan(script, words, times, caps, totalMs, style, accent, overlay, zooms, transitions, pulse, emojiDir, clipScenes, cast?.takeIf { it.isNotEmpty() }, templates, layers, overScale, schemeStyle, schemePlace, schemeAnchor, StudioLayers.toonMode(toonSchemes), blockBg, fullMode, captionStyle)
        }
    }
}

/** Draws frames of a [StudioPlan] on a Canvas (software canvas, so blur and shadows work). */
class StudioPainter(private val w: Int, private val h: Int, private val plan: StudioPlan) {
    private var dark = false
    private var bg = 0
    private var card = 0
    private var stroke = 0
    private var ink = 0
    private var muted = 0

    /** Dark or light colours; the VIDEO style switches between them per scene. */
    private fun palette(isDark: Boolean) {
        dark = isDark
        if (dark && plan.style == StudioStyle.EXPLAIN) {
            // graphite with cool cards (the explainer)
            bg = 0xFF0B0D12.toInt(); card = 0xFF151922.toInt(); stroke = 0xFF2A303C.toInt(); ink = 0xFFF4F6FA.toInt(); muted = 0xFF8C96AA.toInt()
            return
        }
        bg = if (dark) 0xFF131417.toInt() else 0xFFF1F3F8.toInt()
        card = if (dark) 0xFF1D1F24.toInt() else 0xFFFFFFFF.toInt()
        stroke = if (dark) 0xFF2E3138.toInt() else 0xFFE2E5EC.toInt()
        ink = if (dark) 0xFFF3F4F6.toInt() else 0xFF14161B.toInt()
        muted = if (dark) 0xFF9AA0A9.toInt() else 0xFF6B7280.toInt()
    }

    /** Styles drawn on a dark screen. */
    private val darkStyle = plan.style == StudioStyle.DARK || plan.style == StudioStyle.EXPLAIN

    init {
        palette(darkStyle)
    }
    private val green = 0xFF34C759.toInt()
    private val accent = plan.accent
    // 1 % of the width of a vertical frame; on wide frames it follows the height so nothing gets too big
    private val u = min(w.toFloat(), h * 0.8f) / 100f
    private val wide = w > h

    private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }
    private val bigWordP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
        textAlign = Paint.Align.CENTER
    }
    private val headP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val emojiP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val labelP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private fun glowPaint(forDark: Boolean) = Paint().apply {
        shader = RadialGradient(w / 2f, h * 0.56f, w * 0.75f, (accent and 0x00FFFFFF) or (if (forDark) 0x26000000 else 0x14000000), 0, Shader.TileMode.CLAMP)
    }
    private val glowDark = glowPaint(true)
    private val glowLight = glowPaint(false)
    private val shade = Paint()
    private val bottomShade = Paint().apply {
        shader = android.graphics.LinearGradient(0f, h * 0.55f, 0f, h.toFloat(), 0x00000000, 0x8C000000.toInt(), Shader.TileMode.CLAMP)
    }
    private val topShade = Paint().apply {
        shader = android.graphics.LinearGradient(0f, 0f, 0f, h * 0.7f, 0x73000000, 0x00000000, Shader.TileMode.CLAMP)
    }
    private val layouts = HashMap<IntRange, List<Pair<Int, Pair<Float, Float>>>>()

    private fun alphaAt(i: Int, tMs: Long): Float {
        val st = plan.times[i]
        val last = i == plan.times.lastIndex
        val tr = plan.script.scenes[i].transition
        val nextTr = plan.script.scenes.getOrNull(i + 1)?.transition ?: ""
        val fadeIn = if (tr == "none" || tr == "whip") 1f else Studio.appear(tMs, st.startMs - 1, 260)
        val fadeOut = if (last || nextTr == "none" || nextTr == "whip") 1f else 1f - Studio.appear(tMs, st.endMs - 200, 200)
        return fadeIn * fadeOut
    }

    /** VIDEO style: is scene [i] a full-screen insert (instead of the speaker)? Veiled scenes ([veiled]) are not. */
    private fun insert(i: Int): Boolean = fullInsert(i) && !veiled(i)

    /** VIDEO style: would scene [i] be a full-screen insert: a graphic one or a B-roll photo. */
    private fun fullInsert(i: Int): Boolean {
        if (plan.style != StudioStyle.VIDEO) return false
        plan.clipScenes?.let { return i !in it }
        if (placed(i)) return false
        return (!plan.overlay && plan.graphics && plan.script.scenes[i].kind != "text") || brollFull(i)
    }

    private fun brollFull(i: Int): Boolean = plan.script.scenes.getOrNull(i)?.brollMode != "card" && hasMedia(i)

    /** What the full-screen scheme moments show ([StudioPlan.fullMode]). */
    private val veil = StudioOverlay.fullShow(plan.fullMode)

    /** Background of the blocks being drawn: [StudioPlan.blockBg], or clear for a veiled scene ([veiledScene]). */
    private var blockBg = plan.blockBg

    /** The chosen look of the schemes without the plate, for veiled scenes. */
    private val clearLook by lazy { plan.schemeStyle?.let { StudioOverlay.style(it, "clear", it.place) } }

    /**
     * Scene [i] would cover the video with a full-screen scheme, but the video plays on under it: only the blocks
     * on a transparent background, only the subtitles, or nothing ([veil]). B-roll photos stay inserts.
     */
    private fun veiled(i: Int): Boolean = !veil.insert && fullInsert(i) && !brollFull(i)

    /** B-roll photo of scene [i] (null when it has none or it cannot be read). */
    private fun photo(i: Int): Bitmap? {
        val m = plan.script.scenes.getOrNull(i)?.media?.takeIf { it.isNotBlank() } ?: return null
        if (!StudioStock.isVideo(m)) return StudioPhotos.get(m, max(w, h))
        // a stock clip: its picture at the time inside the scene; clips of scenes long gone are closed
        clips.entries.removeAll { (k, v) -> (k < i - 1 || k > i + 1).also { if (it) v.close() } }
        val clip = clips.getOrPut(i) { StudioClipPhoto(File(m), w, h, live) }
        return clip.at(nowMs - (plan.times.getOrNull(i)?.startMs ?: 0))
    }

    /** Does scene [i] have B-roll media on disk (without decoding it)? */
    private fun hasMedia(i: Int): Boolean {
        val m = plan.script.scenes.getOrNull(i)?.media?.takeIf { it.isNotBlank() } ?: return false
        return if (StudioStock.isVideo(m)) File(m).exists() else photo(i) != null
    }

    /** Stock clips being played, by scene. */
    private val clips = HashMap<Int, StudioClipPhoto>()

    /** False for a single still frame (the preview): clips are read as one picture, not decoded frame by frame. */
    var live = true

    /** Closes the decoders of the stock clips. */
    fun close() {
        clips.values.forEach { it.close() }
        clips.clear()
    }

    /** The photo when it fills the whole frame of scene [i]. */
    private fun fullPhoto(i: Int): Bitmap? = if (plan.script.scenes.getOrNull(i)?.brollMode == "card") null else photo(i)

    private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** A photo filling [r] with a slow Ken Burns move: zoom in or out and a small pan, alternating per scene. */
    private fun drawPhoto(c: Canvas, bmp: Bitmap, r: RectF, i: Int, local: Long, sceneMs: Long, alpha: Float, radius: Float = 0f) {
        if (alpha <= 0f) return
        val p = if (sceneMs > 0) (local.toFloat() / sceneMs).coerceIn(0f, 1f) else 0f
        val zoom = if (i % 2 == 0) 1.03f + 0.10f * p else 1.13f - 0.10f * p
        val dir = when (i % 3) {
            0 -> -1f
            1 -> 1f
            else -> 0f
        }
        val k = max(r.width() / bmp.width, r.height() / bmp.height) * zoom
        val m = Matrix()
        m.postTranslate(-bmp.width / 2f, -bmp.height / 2f)
        m.postScale(k, k)
        m.postTranslate(r.centerX() + dir * r.width() * 0.012f * (2 * p - 1), r.centerY())
        c.save()
        if (radius > 0f) c.clipPath(Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }) else c.clipRect(r)
        photoPaint.alpha = (255 * alpha).toInt()
        c.drawBitmap(bmp, m, photoPaint)
        c.restore()
    }

    /** B-roll photo on a card where the visual goes. */
    private fun photoCard(c: Canvas, bmp: Bitmap, i: Int, cx: Float, cy: Float, local: Long, sceneMs: Long, a: Float) {
        val cw = min(w * 0.86f, 86f * u)
        val ch = min(cw * bmp.height / max(1, bmp.width), 64f * u).coerceAtLeast(cw * 0.5f)
        val pa = StudioMotion.at(local, 0, 420) { StudioMotion.backOut(it, 1.2f) }
        c.save()
        val k = 0.85f + 0.15f * pa
        c.scale(k, k, cx, cy)
        val r = RectF(cx - cw / 2, cy - ch / 2, cx + cw / 2, cy + ch / 2)
        roundCard(c, RectF(r.left - 0.8f * u, r.top - 0.8f * u, r.right + 0.8f * u, r.bottom + 0.8f * u), 3.4f * u, a * StudioMotion.clamp(pa))
        drawPhoto(c, bmp, r, i, local, sceneMs, a * StudioMotion.clamp(pa), 2.8f * u)
        c.restore()
    }

    private val shapeLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shapeFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shapeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    /** The first [d] (0..1) of the length of [p], over all its strokes in order. */
    private fun partial(p: Path, d: Float): Path {
        if (d >= 0.999f) return p
        val out = Path()
        if (d <= 0f) return out
        var total = 0f
        val pm = PathMeasure(p, false)
        do {
            total += pm.length
        } while (pm.nextContour())
        var left = total * d
        val pm2 = PathMeasure(p, false)
        do {
            if (left <= 0f) break
            val len = pm2.length
            pm2.getSegment(0f, min(len, left), out, true)
            left -= len
        } while (pm2.nextContour())
        return out
    }

    /** Shapes of the AI director animated on their key frames (arrows draw themselves, rings circle, a spotlight dims the rest). */
    private fun shapes(c: Canvas, i: Int, tMs: Long, a: Float) {
        if (!plan.graphics) return
        drawShapes(c, plan.shapes.getOrNull(i) ?: return, tMs, a)
    }

    /** Shapes with absolute key times: of the AI director or compiled from a motion template. */
    private fun drawShapes(c: Canvas, list: List<Pair<SShape, List<Long>>>, tMs: Long, a: Float, w: Int = this.w) {
        if (a <= 0f || list.isEmpty()) return
        val base = min(w, h).toFloat()
        for ((sh, times) in list) {
            val st = StudioKeys.state(sh, times, tMs) ?: continue
            val al = st.o.coerceIn(0f, 1f) * a
            if (al <= 0.01f) continue
            val d = st.draw.coerceIn(0f, 1f)
            val col = StudioKeys.color(sh.color, accent, ink)
            val pw = sh.w * base
            val ph = sh.h * base
            val stroke = max(2f, 0.013f * base)
            shapeLine.color = col
            shapeLine.alpha = (255 * al).toInt()
            shapeLine.strokeWidth = stroke
            shapeFill.color = col
            shapeFill.alpha = (255 * al).toInt()
            if (sh.el == "spotlight") {
                val cx = st.x * w
                val cy = st.y * h
                val r = max(1f, pw / 2 * st.s)
                shapeFill.color = 0xFF000000.toInt()
                shapeFill.alpha = (170 * al).toInt()
                c.drawPath(Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
                    addCircle(cx, cy, r, Path.Direction.CW)
                }, shapeFill)
                c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 360f * d, false, shapeLine)
                continue
            }
            c.save()
            c.translate(st.x * w, st.y * h)
            c.rotate(st.r)
            if (st.s != 1f) c.scale(st.s, st.s)
            val box = RectF(-pw / 2, -ph / 2, pw / 2, ph / 2)
            when (sh.el) {
                "rect" -> {
                    val rad = min(pw, ph) * 0.18f
                    if (sh.fill) {
                        shapeFill.alpha = (210 * al).toInt()
                        c.drawRoundRect(box, rad, rad, shapeFill)
                    } else c.drawPath(partial(Path().apply { addRoundRect(box, rad, rad, Path.Direction.CW) }, d), shapeLine)
                }
                "circle", "ring" -> if (sh.fill) {
                    shapeFill.alpha = (210 * al).toInt()
                    c.drawOval(box, shapeFill)
                } else c.drawArc(box, -90f, 360f * d, false, shapeLine)
                "line" -> c.drawPath(partial(Path().apply { moveTo(-pw / 2, 0f); lineTo(pw / 2, 0f) }, d), shapeLine)
                "underline" -> {
                    shapeLine.strokeWidth = max(stroke * 2.4f, min(ph, 0.05f * base))
                    shapeLine.alpha = (165 * al).toInt()
                    c.drawPath(partial(Path().apply { moveTo(-pw / 2, stroke * 0.4f); quadTo(0f, -stroke * 0.8f, pw / 2, 0f) }, d), shapeLine)
                }
                "arrow" -> {
                    c.drawPath(partial(Path().apply { moveTo(-pw / 2, 0f); lineTo(pw / 2, 0f) }, d), shapeLine)
                    if (d > 0.05f) {
                        val tip = -pw / 2 + pw * d
                        val hs = max(stroke * 2.6f, pw * 0.11f)
                        c.drawPath(Path().apply {
                            moveTo(tip - hs, -hs * 0.7f)
                            lineTo(tip, 0f)
                            lineTo(tip - hs, hs * 0.7f)
                        }, shapeLine)
                    }
                }
                "check" -> {
                    shapeLine.strokeWidth = stroke * 1.6f
                    c.drawPath(partial(Path().apply {
                        moveTo(-pw * 0.36f, 0f)
                        lineTo(-pw * 0.1f, ph * 0.28f)
                        lineTo(pw * 0.38f, -ph * 0.3f)
                    }, d), shapeLine)
                }
                "cross" -> {
                    shapeLine.strokeWidth = stroke * 1.6f
                    c.drawPath(partial(Path().apply {
                        moveTo(-pw * 0.32f, -ph * 0.32f)
                        lineTo(pw * 0.32f, ph * 0.32f)
                        moveTo(pw * 0.32f, -ph * 0.32f)
                        lineTo(-pw * 0.32f, ph * 0.32f)
                    }, d), shapeLine)
                }
                "text" -> if (sh.fit > 0f) fitText(c, sh.text, sh.text, sh, ph, sh.fit * base, col, al) else {
                    shapeText.textSize = ph
                    while (shapeText.measureText(sh.text) > w * 0.9f / max(0.2f, st.s) && shapeText.textSize > 2 * u) shapeText.textSize *= 0.9f
                    val tw = shapeText.measureText(sh.text)
                    val sz = shapeText.textSize
                    val left = sh.align == "left"
                    shapeText.textAlign = if (left) Paint.Align.LEFT else Paint.Align.CENTER
                    val x0 = if (left) 0f else -tw / 2
                    if (sh.fill) {
                        shapeFill.alpha = (235 * al).toInt()
                        c.drawRoundRect(RectF(x0 - sz * 0.45f, -sz * 0.75f, x0 + tw + sz * 0.45f, sz * 0.45f), sz * 0.3f, sz * 0.3f, shapeFill)
                        shapeText.color = 0xFFFFFFFF.toInt()
                    } else {
                        shapeText.color = col
                        shapeText.setShadowLayer(sz * 0.12f, 0f, sz * 0.04f, 0x99000000.toInt())
                    }
                    shapeText.alpha = (255 * al).toInt()
                    c.drawText(sh.text, 0f, sz * 0.33f, shapeText)
                    shapeText.clearShadowLayer()
                    shapeText.textAlign = Paint.Align.CENTER
                }
                "emoji" -> {
                    emoji(c, sh.text, 0f, ph * 0.35f, ph, al)
                }
                "bar" -> {
                    val rad = min(pw, ph) * 0.18f
                    if (ph >= pw) box.top = box.bottom - ph * d else box.right = box.left + pw * d
                    c.drawRoundRect(box, rad, rad, shapeFill)
                }
                "count" -> fitText(c, StudioFilm.counted(sh.text, d), sh.text, sh, ph, (if (sh.fit > 0f) sh.fit else 0.9f) * base, col, al)
                "art" -> {
                    val bmp = if (sh.text.startsWith("<")) StudioArt.get(sh.text, (pw * max(1f, st.s)).toInt()) else null
                    if (bmp != null) {
                        photoPaint.alpha = (255 * al).toInt()
                        c.drawBitmap(bmp, null, RectF(-pw / 2, -pw / 2, pw / 2, pw / 2), photoPaint)
                    } else if (!sh.text.startsWith("<")) emoji(c, sh.text, 0f, pw * 0.27f, pw * 0.75f, al)
                }
            }
            c.restore()
        }
    }

    /** [s] in at most two lines not wider than [maxW]; the size follows [full] so a counting number does not jump. */
    private fun fitText(c: Canvas, s: String, full: String, sh: SShape, size: Float, maxW: Float, col: Int, al: Float) {
        fun lines(t: String): List<String> {
            if (shapeText.measureText(t) <= maxW || ' ' !in t) return listOf(t)
            // the split with the shortest longest line
            return t.indices.filter { t[it] == ' ' }.map { listOf(t.substring(0, it), t.substring(it + 1)) }
                .minByOrNull { p -> p.maxOf { shapeText.measureText(it) } } ?: listOf(t)
        }
        shapeText.textSize = size
        while (lines(full).any { shapeText.measureText(it) > maxW } && shapeText.textSize > 1.5f * u) shapeText.textSize *= 0.93f
        val ls = lines(s)
        val lh = shapeText.textSize * 1.08f
        val left = sh.align == "left"
        shapeText.textAlign = if (left) Paint.Align.LEFT else Paint.Align.CENTER
        val y0 = shapeText.textSize * 0.35f - lh * (ls.size - 1) / 2
        if (sh.fill) {
            val tw = ls.maxOf { shapeText.measureText(it) }
            val px = shapeText.textSize * 0.5f
            val x0 = if (left) 0f else -tw / 2
            val r = RectF(x0 - px, -lh * ls.size / 2 - px * 0.35f, x0 + tw + px, lh * ls.size / 2 + px * 0.35f)
            shapeFill.alpha = (235 * al).toInt()
            c.drawRoundRect(r, lh / 2, lh / 2, shapeFill)
            shapeText.color = StudioFilm.onColor(col)
        } else shapeText.color = col
        shapeText.alpha = (255 * al).toInt()
        ls.forEachIndexed { i, line -> c.drawText(line, 0f, y0 + i * lh, shapeText) }
        shapeText.textAlign = Paint.Align.CENTER
    }

    /** True when the caller must put the video frame on the canvas before [draw] (hidden under a full insert). */
    fun needsVideo(tMs: Long): Boolean {
        if (plan.style != StudioStyle.VIDEO) return false
        val i = Studio.sceneAt(plan.times, tMs)
        // keep the video under an insert until its slide / fade has finished
        return i < 0 || !insert(i) || alphaAt(i, tMs) < 1f || tMs - plan.times[i].startMs < 400
    }

    /** Zoom of the video at [tMs] (1 = none); the centre is [focusY] of the height, where faces usually are. */
    fun camera(tMs: Long): Float {
        if (plan.style != StudioStyle.VIDEO) return 1f
        val i = Studio.sceneAt(plan.times, tMs)
        if (i < 0) return 1f
        val st = plan.times[i]
        val base = if (plan.zooms) Studio.cameraZoom(i, tMs - st.startMs, st.endMs - st.startMs) else 1f
        return base * StudioMotion.punch(tMs, plan.zoomMs.getOrElse(i) { emptyList() }, 0.14f) * (1f + 0.02f * pulseAt(tMs))
    }

    /** Voice loudness at [tMs] for the pulse (0 when it is off). */
    private fun pulseAt(tMs: Long): Float = plan.pulse?.let { p -> if (p.isEmpty()) 0f else p[(tMs / 20).toInt().coerceIn(0, p.lastIndex)] } ?: 0f

    /** Time of the frame being drawn (animated emoji follow it). */
    private var nowMs = 0L
    private val lottie = HashMap<String, com.airbnb.lottie.LottieDrawable>()

    /** Animated emoji [e] when it is downloaded; null for a still one. */
    private fun live(e: String): com.airbnb.lottie.LottieDrawable? {
        val dir = plan.emojiDir ?: return null
        lottie[e]?.let { return it }
        val comp = StudioLottie.composition(dir, e) ?: return null
        val d = runCatching {
            com.airbnb.lottie.LottieDrawable().apply {
                setAsyncUpdates(com.airbnb.lottie.AsyncUpdates.DISABLED)
                setComposition(comp)
            }
        }.getOrNull() ?: return null
        lottie[e] = d
        return d
    }

    /** Emoji [e] centred at [cx] with its text baseline at [baseline] and size [size]: animated when possible, else text. */
    private fun emoji(c: Canvas, e: String, cx: Float, baseline: Float, size: Float, alpha: Float) {
        if (e.isBlank() || alpha <= 0f) return
        val d = live(e.trim())
        val comp = d?.composition
        if (d != null && comp != null) {
            try {
                val dur = max(1f, comp.duration)
                d.progress = (nowMs % dur.toLong()).toFloat() / dur
                val half = size * 0.58f
                val cy = baseline - size * 0.36f
                d.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
                d.alpha = (255 * alpha).toInt().coerceIn(0, 255)
                d.draw(c)
                return
            } catch (ex: Exception) {
                lottie.remove(e.trim())
            }
        }
        emojiP.textSize = size
        emojiP.alpha = (255 * alpha).toInt()
        c.drawText(e, cx, baseline, emojiP)
    }

    val focusY = 0.38f

    /** Puts a video frame on the canvas with the camera zoom of [tMs]. */
    fun drawVideo(c: Canvas, frame: Bitmap, tMs: Long, paint: Paint) {
        val z = camera(tMs)
        val fit = videoRect(tMs)
        c.save()
        if (fit != null) {
            val (r, p) = fit
            if (plan.schemePlace == "pip") {
                // the scheme takes the frame, the speaker shrinks into a rounded corner picture
                fill.color = sstyle().bg
                fill.alpha = (255 * p).toInt()
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fill)
                c.clipPath(Path().apply { addRoundRect(r, 2.4f * u * p, 2.4f * u * p, Path.Direction.CW) })
            }
            c.translate(r.left, r.top)
            c.scale(r.width() / w, r.height() / h)
        }
        if (z != 1f) c.scale(z, z, w / 2f, h * focusY)
        c.drawBitmap(frame, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
        c.restore()
    }

    private val bones = plan.bones?.let { BonesPainter(w, h, it, plan) }

    fun draw(c: Canvas, tMs: Long) {
        nowMs = tMs
        if (bones != null) return bones.draw(c, tMs)
        val i = Studio.sceneAt(plan.times, tMs)
        if (plan.style == StudioStyle.VIDEO) {
            if (i >= 0) drawOnVideo(c, i, tMs)
            return
        }
        if (plan.style == StudioStyle.EXPLAIN && plan.cast == null) {
            explain(c, i, tMs)
            return
        }
        c.drawColor(bg)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), if (dark) glowDark else glowLight)
        if (plan.cast != null) stage(c)
        if (i < 0) {
            if (plan.cast != null) characters(c, i, tMs)
            return
        }
        c.save()
        val z = StudioMotion.punch(tMs, plan.zoomMs.getOrElse(i) { emptyList() }, 0.07f) * (1f + 0.035f * pulseAt(tMs))
        if (z != 1f) c.scale(z, z, w / 2f, h / 2f)
        val st = plan.times[i]
        enter(c, plan.script.scenes[i].transition, i, tMs - st.startMs)
        val full = fullPhoto(i)
        val a = alphaAt(i, tMs)
        if (full != null) {
            // B-roll on the whole frame: the photo, darkened for the captions, with light text
            drawPhoto(c, full, RectF(0f, 0f, w.toFloat(), h.toFloat()), i, tMs - st.startMs, st.endMs - st.startMs, a)
            shade.color = 0xFF000000.toInt()
            shade.alpha = (105 * a).toInt()
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), shade)
            bottomShade.alpha = (255 * a).toInt()
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bottomShade)
            bottomShade.alpha = 255
            palette(true)
        }
        if (plan.cast != null) cartoonScene(c, i, tMs, full != null) else drawScene(c, i, tMs, full != null)
        if (full != null && plan.cast == null && plan.overlay) overVisual(c, plan.script.scenes[i], i, tMs - st.startMs, st.endMs - st.startMs, a)
        shapes(c, i, tMs, a)
        pops(c, i, tMs, a)
        if (full != null) palette(darkStyle)
        c.restore()
        if (plan.cast != null) characters(c, i, tMs)
    }

    // ---------- explainer («Разбор», StudioStyle.EXPLAIN) ----------

    private val exHeavy = Typeface.create("sans-serif-black", Typeface.NORMAL)
    private val exText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = exHeavy; textAlign = Paint.Align.CENTER }
    private val exLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.16f
    }
    private val exOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = exHeavy; textAlign = Paint.Align.CENTER; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND
    }
    private val exGlow = Paint().apply {
        shader = RadialGradient(w / 2f, h * 0.3f, max(w, h) * 0.6f, (accent and 0x00FFFFFF) or 0x1E000000, 0, Shader.TileMode.CLAMP)
    }
    private val exShade = Paint().apply {
        shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(0xE60B0D12.toInt(), 0x990B0D12.toInt(), 0x990B0D12.toInt(), 0xF20B0D12.toInt()),
            floatArrayOf(0f, 0.25f, 0.65f, 1f), Shader.TileMode.CLAMP)
    }
    private val exBlur = Paint(Paint.FILTER_BITMAP_FLAG)

    /** A frame of the explainer: background, chapter card or scheme of the scene, the chapter tag and short captions. */
    private fun explain(c: Canvas, i: Int, tMs: Long) {
        explainBg(c, i, tMs)
        if (i < 0) return
        val st = plan.times[i]
        val sc = plan.script.scenes[i]
        val local = tMs - st.startMs
        val sceneMs = st.endMs - st.startMs
        val a = alphaAt(i, tMs)
        val chapter = plan.chapters.indexOf(i)
        c.save()
        val z = StudioMotion.punch(tMs, plan.zoomMs.getOrElse(i) { emptyList() }, 0.05f) * (1f + 0.02f * pulseAt(tMs))
        if (z != 1f) c.scale(z, z, w / 2f, h / 2f)
        // everything rises a little into place
        c.translate(0f, (1 - Studio.appear(local, 0, 420)) * 3.5f * u)
        if (chapter >= 0) chapterCard(c, chapter, sc, local, a)
        else {
            val graphic = plan.graphics && StudioLayers.hasScheme(sc.kind, sc.items.size)
            if (plan.graphics && sc.title.isNotBlank() && sc.kind !in listOf("stat", "quote", "big", "scheme") && !StudioFilm.isFilm(sc.kind))
                kicker(c, sc.title.uppercase(), h * (if (wide) 0.12f else 0.2f), muted, a * Studio.appear(local, 0, 300))
            if (graphic) visual(c, sc, i, w / 2f, h * (if (wide) 0.5f else 0.47f), local, sceneMs, a)
            else if (plan.graphics) bigWords(c, StudioExplain.headline(plan.words, st.words), local, a)
            shapes(c, i, tMs, a)
            pops(c, i, tMs, a)
        }
        c.restore()
        chapterTag(c, tMs)
        if (chapter < 0) shortCaption(c, i, tMs, a)
    }

    /** Graphite screen with an accent glow; a B-roll photo or clip of the scene shows through blurred and dark. */
    private fun explainBg(c: Canvas, i: Int, tMs: Long) {
        c.drawColor(bg)
        val bmp = if (i >= 0) photo(i) else null
        if (bmp != null && bmp.width > 0 && bmp.height > 0) {
            // cheap strong blur: shrink a lot, then stretch back with filtering
            val small = Bitmap.createScaledBitmap(bmp, max(4, bmp.width / 28), max(4, bmp.height / 28), true)
            val s = max(w.toFloat() / small.width, h.toFloat() / small.height)
            val dw = small.width * s
            val dh = small.height * s
            exBlur.alpha = (255 * alphaAt(i, tMs)).toInt()
            c.drawBitmap(small, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), exBlur)
            small.recycle()
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), exShade)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), exGlow)
    }

    /** Small tracked capitals above a scheme. */
    private fun kicker(c: Canvas, s: String, y: Float, color: Int, a: Float) {
        if (a <= 0f || s.isBlank()) return
        exLabel.textSize = 3.1f * u
        var txt = s
        while (exLabel.measureText(txt) > w * 0.86f && txt.length > 4) txt = txt.dropLast(2).trimEnd() + "…"
        exLabel.color = color
        exLabel.alpha = (255 * a).toInt()
        c.drawText(txt, w / 2f, y, exLabel)
    }

    /** Chapter card: «ВОПРОС 02 / 04», a big outlined number, an accent bar and the question in capitals. */
    /** Language of the words on screen: the chosen voice language if the script is written in its alphabet. */
    private val textLang by lazy {
        Studio.textLang(StudioPrefs.voiceLang, EdgeTts.detectLang(plan.words.take(400).joinToString(" ") { it.text }))
    }

    private fun chapterCard(c: Canvas, k: Int, sc: SScene, local: Long, a: Float) {
        if (!plan.graphics) return
        val n = plan.chapters.size
        val top = if (wide) 0.14f else 0.22f
        kicker(c, Studio.questionWord(textLang) + " %02d / %02d".format(k + 1, n), h * top, muted, a * Studio.appear(local, 80, 300))
        val p = Studio.appear(local, 0, 520)
        exOutline.textSize = (if (wide) 22f else 30f) * u
        exOutline.strokeWidth = 0.55f * u
        exOutline.color = accent
        exOutline.alpha = (255 * a * p).toInt()
        val ny = h * (top + 0.17f)
        c.save()
        val sz = 1.15f - 0.15f * p
        c.scale(sz, sz, w / 2f, ny)
        c.drawText("%02d".format(k + 1), w / 2f, ny, exOutline)
        c.restore()
        val bw = 16f * u * Studio.appear(local, 200, 400)
        fill.color = accent
        fill.alpha = (255 * a).toInt()
        val by = ny + 4.5f * u
        if (bw > 0f) c.drawRoundRect(RectF(w / 2f - bw / 2, by, w / 2f + bw / 2, by + 1f * u), 0.5f * u, 0.5f * u, fill)
        val lines = StudioExplain.title(sc.say)
        exText.textSize = (if (wide) 6f else 7.6f) * u
        while (lines.any { exText.measureText(it) > w * 0.88f } && exText.textSize > 4f * u) exText.textSize *= 0.92f
        lines.forEachIndexed { li, line ->
            val lp = Studio.appear(local, 250L + li * 100, 450)
            exText.color = ink
            exText.alpha = (255 * a * lp).toInt()
            c.drawText(line, w / 2f, by + 11f * u + li * exText.textSize * 1.15f + (1 - lp) * 4f * u, exText)
        }
    }

    /** A scene without a scheme: its key words big, the key word in the accent colour. */
    private fun bigWords(c: Canvas, head: Pair<List<String>, Int>, local: Long, a: Float) {
        val (lines, keyLine) = head
        if (lines.isEmpty()) return
        exText.textSize = (if (wide) 8f else 11f) * u
        while (lines.any { exText.measureText(it) > w * 0.88f } && exText.textSize > 4f * u) exText.textSize *= 0.92f
        val lh = exText.textSize * 1.12f
        val y0 = h * 0.42f - lh * (lines.size - 1) / 2f
        lines.forEachIndexed { li, line ->
            val lp = Studio.appear(local, 60L + li * 120, 460)
            exText.color = if (li == keyLine) accent else ink
            exText.alpha = (255 * a * lp).toInt()
            c.drawText(line, w / 2f, y0 + li * lh + (1 - lp) * 5f * u, exText)
        }
    }

    /** Progress of the chapters on top: one dash per chapter, the passed ones in the accent, the number and name. */
    private fun chapterTag(c: Canvas, tMs: Long) {
        val n = plan.chapters.size
        if (n == 0 || !plan.graphics) return
        val k = StudioExplain.chapterAt(plan.chapters, plan.times, tMs)
        if (k < 0) return
        val start = plan.times.firstOrNull { it.scene == plan.chapters[k] }?.startMs ?: return
        val a = Studio.appear(tMs, start, 400)
        val x0 = 6f * u
        val y0 = if (wide) 5f * u else h * 0.075f
        for (j in 0 until n) {
            fill.color = if (j <= k) accent else 0x33FFFFFF
            fill.alpha = ((if (j <= k) 255 else 0x33) * a).toInt()
            c.drawRoundRect(RectF(x0 + j * 5f * u, y0, x0 + j * 5f * u + 3.8f * u, y0 + 0.8f * u), 0.4f * u, 0.4f * u, fill)
        }
        exLabel.textAlign = Paint.Align.LEFT
        exLabel.textSize = 2.5f * u
        val num = "%02d".format(k + 1)
        exLabel.color = accent
        exLabel.alpha = (255 * a).toInt()
        c.drawText(num, x0, y0 + 4.4f * u, exLabel)
        exLabel.color = ink
        exLabel.alpha = (255 * a).toInt()
        c.drawText(StudioExplain.label(plan.script.scenes[plan.chapters[k]].say), x0 + exLabel.measureText(num) + 1.6f * u, y0 + 4.4f * u, exLabel)
        exLabel.textAlign = Paint.Align.CENTER
    }

    /** 1–3 words at a time low on the screen; the word being said in the accent colour, a soft shadow under all. */
    private fun shortCaption(c: Canvas, scene: Int, tMs: Long, a: Float) {
        if (styledSub(c, scene, tMs, a)) return
        if (!plan.subs || a <= 0f) return
        val groups = plan.captions.getOrNull(scene) ?: return
        val g = groups.lastOrNull { plan.words[it.first].startMs - 60 <= tMs } ?: return
        if (tMs > plan.words[g.last].endMs + 900) return
        val texts = g.map { plan.words[it].text.trim { ch -> ch == ',' || ch == '.' || ch == ';' || ch == ':' || ch == '—' } }
        val active = g.lastOrNull { plan.words[it].startMs - 30 <= tMs } ?: g.first
        exText.textSize = (if (wide) 5.6f else 7.2f) * u
        val space = exText.measureText(" ")
        fun total() = texts.sumOf { exText.measureText(it).toDouble() }.toFloat() + space * (texts.size - 1)
        while (total() > w * 0.9f && exText.textSize > 3.5f * u) exText.textSize *= 0.92f
        val p = Studio.appear(tMs, plan.words[g.first].startMs - 60, 140)
        val y = h * (if (wide) 0.86f else 0.78f)
        c.save()
        val k = 0.92f + 0.08f * p
        c.scale(k, k, w / 2f, y)
        exText.textAlign = Paint.Align.LEFT
        exText.setShadowLayer(1.8f * u, 0f, 0.5f * u, 0xD0000000.toInt())
        var x = (w - total()) / 2
        g.forEachIndexed { j, wi ->
            exText.color = if (wi == active) accent else 0xFFFFFFFF.toInt()
            exText.alpha = (255 * a * p).toInt()
            c.drawText(texts[j], x, y + (1 - p) * 1.5f * u, exText)
            x += exText.measureText(texts[j]) + space
        }
        exText.clearShadowLayer()
        exText.textAlign = Paint.Align.CENTER
        c.restore()
    }

    // ---------- cartoon ----------

    private val toonArt = StudioToonArt()
    private val castN get() = plan.cast?.size ?: 0
    /** Height of a character and the line its feet stand on. */
    private val toonSize get() = if (wide) h * (if (castN >= 4) 0.36f else if (castN == 3) 0.40f else 0.46f)
    else h * (if (castN >= 4) 0.18f else if (castN == 3) 0.21f else 0.26f)
    private val groundY get() = h * 0.965f

    /** The floor the characters stand on. */
    private fun stage(c: Canvas) {
        val top = groundY - toonSize * 0.06f
        fill.color = if (dark) 0xFF1C1F26.toInt() else 0xFFE2E7F0.toInt()
        fill.alpha = 255
        c.drawRect(0f, top, w.toFloat(), h.toFloat(), fill)
        line.color = if (dark) 0xFF2C3039.toInt() else 0xFFD0D6E2.toInt()
        line.alpha = 255
        line.strokeWidth = max(2f, 0.5f * u)
        c.drawLine(0f, top, w.toFloat(), top, line)
    }

    /** Captions and the visual of a cartoon scene, leaving the bottom (or the sides) to the characters. */
    private fun cartoonScene(c: Canvas, i: Int, tMs: Long, onPhoto: Boolean) {
        val st = plan.times[i]
        val sc = plan.script.scenes[i]
        val a = alphaAt(i, tMs)
        if (a <= 0f) return
        val local = tMs - st.startMs
        val sceneMs = st.endMs - st.startMs
        val card = if (onPhoto) null else photo(i)
        val isScheme = sc.kind == "scheme" && sc.scheme != null
        val hidden = isScheme && plan.toonSchemes == "off"
        val textOnly = onPhoto || hidden || (card == null && (!plan.graphics || !StudioLayers.hasScheme(sc.kind, sc.items.size)))
        val vx = w / 2f
        val big = isScheme && plan.toonSchemes == "big"
        val vy = if (big) (if (wide) h * 0.40f else h * 0.36f) else if (wide) h * 0.42f else h * 0.37f
        if (wide) caption(c, i, tMs, a, if (textOnly) h * 0.30f else h * 0.78f, if (textOnly) 7f * u else 5.2f * u, w * (if (textOnly) 0.56f else 0.5f))
        else caption(c, i, tMs, a, if (textOnly) h * 0.30f else h * 0.065f, if (textOnly) 7.4f * u else 5.6f * u)
        if (textOnly) return
        c.save()
        val k = if (isScheme) StudioLayers.toonSchemeScale(plan.toonSchemes) else 0.8f
        c.scale(k, k, vx, vy)
        if (isScheme && plan.toonSchemes == "board" && card == null) {
            // a board the characters explain: the scheme sits on it
            val r = schemeBox(vx, vy).apply { inset(-3f * u, -3f * u) }
            fill.color = this@StudioPainter.card
            fill.alpha = (235 * a).toInt()
            fill.setShadowLayer(2f * u, 0f, 0.8f * u, 0x44000000)
            c.drawRoundRect(r, 3f * u, 3f * u, fill)
            fill.clearShadowLayer()
            line.color = accent
            line.alpha = (200 * a).toInt()
            line.strokeWidth = max(2f, 0.6f * u)
            c.drawRoundRect(r, 3f * u, 3f * u, line)
        }
        if (card != null) photoCard(c, card, i, vx, vy, local, sceneMs, a) else visual(c, sc, i, vx, vy, local, sceneMs, a)
        c.restore()
    }

    /** Characters shrink (eased) during the scheme scenes in the "big" mode. */
    private fun toonK(tMs: Long): Float {
        if (plan.toonSchemes != "big" || !plan.graphics) return 1f
        val i = Studio.sceneAt(plan.times, tMs)
        fun on(j: Int) = plan.script.scenes.getOrNull(j)?.let { it.kind == "scheme" && it.scheme != null } == true
        if (i < 0 || !on(i)) return 1f
        val st = plan.times[i]
        val inP = if (on(i - 1)) 1f else StudioMotion.inOut(Studio.appear(tMs, st.startMs, 380))
        val outP = if (on(i + 1)) 1f else 1f - StudioMotion.inOut(Studio.appear(tMs, st.endMs - 320, 320))
        val small = StudioLayers.toonScale(plan.toonSchemes, true)
        return 1f - (1f - small) * inP * outP
    }

    /** All characters of the cast: the speaker of scene [i] talks, steps forward and gestures, the others listen. */
    private fun characters(c: Canvas, i: Int, tMs: Long) {
        val cast = plan.cast ?: return
        val xs = StudioToon.slots(cast.size, wide).map { it * w }
        val sc = plan.script.scenes.getOrNull(i)
        val st = plan.times.getOrNull(i)
        val who = sc?.let { StudioToon.find(cast, it.who) } ?: -1
        val prev = plan.script.scenes.getOrNull(i - 1)?.let { StudioToon.find(cast, it.who) } ?: -1
        val size = toonSize * toonK(tMs)
        cast.forEachIndexed { k, ch ->
            val x = xs[k]
            val side = if (x <= w / 2f) 1f else -1f
            val talking = k == who && st != null
            val mouth = if (talking && st != null) StudioToon.mouth(plan.words, st.words, tMs) else 0f
            val target = when {
                who >= 0 && who != k -> if (xs[who] > x) 1f else -1f
                who == k -> side * 0.4f
                else -> side * 0.6f
            }
            val since = if (st != null) Studio.appear(tMs, st.startMs, 260) else 1f
            val grow = when {
                talking -> 1f + 0.06f * since
                k == prev && who != k -> 1.06f - 0.06f * since
                else -> 1f
            }
            val enter = StudioMotion.at(tMs, k * 140L, 620) { StudioMotion.backOut(it, 1.3f) }
            val y = groundY + (1f - enter) * size * 0.9f
            if (talking) {
                fill.color = accent
                fill.alpha = (60 * since).toInt()
                c.drawOval(RectF(x - size * 0.42f, groundY - size * 0.06f, x + size * 0.42f, groundY + size * 0.05f), fill)
            }
            val pose = ToonPose(
                mouth = mouth, blink = StudioToon.blink(tMs, k * 7 + 3),
                mood = if (talking) StudioToon.mood(sc?.mood ?: "") else "calm",
                talking = talking, look = target, side = side, tMs = tMs, seed = k * 3 + 1, accent = accent
            )
            toonArt.draw(c, ch, x, y, size * grow, pose, StudioMotion.clamp(enter * 2f))
            // name tag under the speaker
            if (talking && since > 0f) {
                labelP.textSize = (if (wide) 3.2f else 3.4f) * u
                labelP.color = ink
                labelP.alpha = (220 * since).toInt()
                c.drawText(ch.name.replace('_', ' '), x, min(h - 0.6f * u, groundY + labelP.textSize * 1.05f), labelP)
            }
        }
    }

    /** Entry of a scene set by the AI director: slide, whip (fast push from the side) or zoom; fade is the default. */
    private fun enter(c: Canvas, type: String, i: Int, local: Long) {
        if (i == 0) return
        val dir = if (i % 2 == 0) 1f else -1f
        when (type) {
            "slide" -> c.translate((1 - StudioMotion.at(local, 0, 380) { StudioMotion.backOut(it, 1.2f) }) * w * 0.4f * dir, 0f)
            "whip" -> c.translate((1 - StudioMotion.at(local, 0, 200) { StudioMotion.inOut(it) }) * w * dir, 0f)
            "zoom" -> {
                val k = 1.35f - 0.35f * StudioMotion.at(local, 0, 360) { StudioMotion.backOut(it) }
                c.scale(k, k, w / 2f, h / 2f)
            }
        }
    }

    /** Stickers of the AI director: a tilted pill with an emoji and a few words that springs in on its word. */
    private fun pops(c: Canvas, i: Int, tMs: Long, a: Float) {
        if (!plan.graphics) return
        val list = plan.pops.getOrNull(i) ?: return
        if (a <= 0f) return
        list.forEachIndexed { k, (ms, cue) ->
            if (tMs < ms) return@forEachIndexed
            val text = StudioMotionTpl.vars(cue.text) { "" }
            if (!StudioMotionTpl.readable(text)) return@forEachIndexed
            val label = (cue.icon + " " + text.uppercase()).trim()
            val p = StudioMotion.at(tMs, ms, 460) { StudioMotion.spring(it) }
            val cx = if (wide) w * 0.80f else w / 2f
            val cy = if (wide) h * (0.17f + 0.16f * k) else h * (0.31f + 0.075f * k)
            headP.textAlign = Paint.Align.CENTER
            headP.textSize = 5.4f * u
            while (headP.measureText(label) > (if (wide) w * 0.34f else w * 0.8f) && headP.textSize > 2.5f * u) headP.textSize *= 0.9f
            val tw = headP.measureText(label)
            c.save()
            c.rotate(if (k % 2 == 0) -4f else 4f, cx, cy)
            val sc = 0.3f + 0.7f * p
            c.scale(sc, sc, cx, cy)
            fill.color = accent
            fill.alpha = (255 * a * StudioMotion.clamp(p * 2)).toInt()
            fill.setShadowLayer(1.6f * u, 0f, 0.6f * u, 0x55000000)
            val r = RectF(cx - tw / 2 - 3.2f * u, cy - headP.textSize * 0.95f, cx + tw / 2 + 3.2f * u, cy + headP.textSize * 0.55f)
            c.drawRoundRect(r, 3f * u, 3f * u, fill)
            fill.clearShadowLayer()
            headP.color = 0xFFFFFFFF.toInt()
            headP.alpha = fill.alpha
            c.drawText(label, cx, cy + headP.textSize * 0.1f, headP)
            c.restore()
        }
    }

    /** Captions and the visual of scene [i]; over a full-frame photo ([onPhoto]) only the words. */
    private fun drawScene(c: Canvas, i: Int, tMs: Long, onPhoto: Boolean) {
        val st = plan.times[i]
        val sc = plan.script.scenes[i]
        val a = alphaAt(i, tMs)
        if (a <= 0f) return
        val local = tMs - st.startMs
        val sceneMs = st.endMs - st.startMs
        val card = if (onPhoto) null else photo(i)
        if (plan.style == StudioStyle.DARK) {
            if (StudioFilm.isFilm(sc.kind) && plan.graphics && card == null && !onPhoto) {
                // the template has its own title: the words go under the picture
                visual(c, sc, i, w / 2f, h * 0.48f, local, sceneMs, a)
                caption(c, i, tMs, a, h * 0.79f, 5.6f * u)
                return
            }
            val textOnly = onPhoto || (card == null && (!plan.graphics || !StudioLayers.hasScheme(sc.kind, sc.items.size)))
            caption(c, i, tMs, a, if (onPhoto && plan.overlay && plan.graphics && StudioLayers.hasScheme(sc.kind, sc.items.size)) h * 0.74f else if (onPhoto) h * 0.62f else if (textOnly) h * 0.40f else h * 0.15f, if (textOnly) 7.6f * u else 6.2f * u)
            if (card != null) photoCard(c, card, i, w / 2f, h * 0.57f, local, sceneMs, a)
            else if (!textOnly) visual(c, sc, i, w / 2f, h * 0.57f, local, sceneMs, a)
        } else {
            val head = sc.title.takeIf { it.isNotBlank() && sc.kind in listOf("step", "text", "icons", "list", "flow", "cycle", "chart", "compare") }
            if (head != null) headline(c, head, h * 0.15f, a, local)
            if (card != null) photoCard(c, card, i, w / 2f, h * 0.48f, local, sceneMs, a)
            else if (sc.kind != "text" && !onPhoto) visual(c, sc, i, w / 2f, h * 0.48f, local, sceneMs, a)
            singleWord(c, i, tMs, a, h * 0.80f)
        }
    }

    /** VIDEO style: the frame is already on the canvas. */
    private fun drawOnVideo(c: Canvas, i: Int, tMs: Long) {
        val st = plan.times[i]
        val sc = plan.script.scenes[i]
        val local = tMs - st.startMs
        val sceneMs = st.endMs - st.startMs
        val a = alphaAt(i, tMs)
        palette(false)
        if (insert(i)) {
            // light insert fades in over the speaker, slides or whips in from alternating sides, or zooms in
            val tr = sc.transition
            val slide = plan.transitions && tr !in listOf("fade", "zoom", "none")
            val fade = if (tr == "none") 1f else Studio.appear(tMs, st.startMs - 1, if (tr == "whip") 200 else if (plan.transitions) 320 else 260)
            val dx = if (slide) (1 - fade) * w * (if (i % 2 == 0) 1f else -1f) else 0f
            c.save()
            c.translate(dx, 0f)
            if (tr == "zoom") {
                val k = 1.3f - 0.3f * fade
                c.scale(k, k, w / 2f, h / 2f)
            }
            val full = fullPhoto(i)
            if (full != null) {
                // B-roll photo instead of the speaker, the spoken word below
                drawPhoto(c, full, RectF(0f, 0f, w.toFloat(), h.toFloat()), i, local, sceneMs, if (slide) 1f else fade)
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bottomShade)
                if (a > 0f) {
                    if (plan.overlay) overVisual(c, sc, i, local, sceneMs, a)
                    spokenWord(c, i, tMs, a, h * 0.80f)
                    shapes(c, i, tMs, a)
                    pops(c, i, tMs, a)
                }
                c.restore()
                return
            }
            val styled = sc.kind == "scheme" && plan.schemeStyle != null
            shade.color = if (styled) sstyle().bg or (0xFF shl 24) else bg
            shade.alpha = (255 * (if (slide) 1f else fade)).toInt()
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), shade)
            glowLight.alpha = if (styled) 0 else shade.alpha
            if (!styled) c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), glowLight)
            glowLight.alpha = 255
            if (a > 0f) {
                sc.title.takeIf { it.isNotBlank() && sc.kind !in listOf("big", "stat", "quote", "scheme") && !StudioFilm.isFilm(sc.kind) }?.let { headline(c, it, h * 0.15f, a, local) }
                visual(c, sc, i, w / 2f, h * 0.48f, local, sceneMs, a)
                singleWord(c, i, tMs, a, h * 0.80f)
                shapes(c, i, tMs, a)
                pops(c, i, tMs, a)
            }
            c.restore()
            return
        }
        if (veiled(i)) {
            veiledScene(c, sc, i, tMs, a)
            return
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bottomShade)
        if (placed(i)) {
            if (a > 0f) {
                schemeOnVideo(c, sc, i, tMs, a)
                spokenWord(c, i, tMs, a, h * 0.80f)
                shapes(c, i, tMs, a)
                pops(c, i, tMs, a)
            }
            return
        }
        val graphic = plan.overlay && plan.graphics && StudioLayers.hasScheme(sc.kind, sc.items.size)
        if (graphic || plan.graphics && sc.title.isNotBlank()) {
            // a light shade only: the video stays visible behind the scheme
            topShade.alpha = (255 * a * (if (graphic) 0.35f + 0.5f * plan.overScale else 1f).coerceAtMost(1f)).toInt()
            c.drawRect(0f, 0f, w.toFloat(), h * 0.7f, topShade)
            topShade.alpha = 255
        }
        if (a <= 0f) return
        if (sc.title.isNotBlank() && sc.kind !in listOf("stat", "quote", "scheme")) headline(c, sc.title, h * 0.12f, a, local, 0xFFFFFFFF.toInt())
        val card = photo(i)
        if (card != null) photoCard(c, card, i, w / 2f, h * 0.36f, local, sceneMs, a)
        else if (graphic) overVisual(c, sc, i, local, sceneMs, a)
        spokenWord(c, i, tMs, a, h * 0.80f)
        shapes(c, i, tMs, a)
        pops(c, i, tMs, a)
    }

    /**
     * A scene that would be a full-screen scheme, over the playing video ([veiled]): the blocks of its scheme or
     * visual on a transparent background (text and icons with a soft shadow, the headline in white) and no
     * subtitles; or the subtitles only; or nothing at all.
     */
    private fun veiledScene(c: Canvas, sc: SScene, i: Int, tMs: Long, a: Float) {
        if (veil.subs) c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bottomShade)
        if (a <= 0f) return
        val st = plan.times[i]
        val local = tMs - st.startMs
        if (veil.blocks && plan.graphics) {
            val was = blockBg
            blockBg = "clear"
            try {
                // the headline gets the same soft shadow as the blocks
                if (sc.title.isNotBlank() && sc.kind !in listOf("stat", "quote", "scheme", "big")) onVideo(c) { cv -> headline(cv, sc.title, h * 0.12f, a, local, 0xFFFFFFFF.toInt()) }
                overVisual(c, sc, i, local, st.endMs - st.startMs, a, subs = false)
                shapes(c, i, tMs, a)
                pops(c, i, tMs, a)
            } finally {
                blockBg = was
            }
        }
        if (veil.subs) spokenWord(c, i, tMs, a, h * 0.80f, force = true)
    }

    /** One word on the video: white bold with a shadow and an accent underline; [force] — even with subtitles off. */
    private fun spokenWord(c: Canvas, scene: Int, tMs: Long, a: Float, y: Float, force: Boolean = false) {
        if (styledSub(c, scene, tMs, a, force)) return
        if (!plan.subs && !force) return
        val groups = plan.captions.getOrNull(scene) ?: return
        val g = groups.lastOrNull { plan.words[it.first].startMs - 60 <= tMs } ?: return
        val word = plan.words[g.first]
        val p = Studio.appear(tMs, word.startMs - 60, 160)
        val txt = word.text.trim { !it.isLetterOrDigit() }
        val hot = g.first in plan.emph
        textP.textAlign = Paint.Align.CENTER
        textP.maskFilter = null
        textP.textSize = (if (hot) 8.8f else 7.4f) * u
        while (textP.measureText(txt) > w * 0.9f && textP.textSize > 3 * u) textP.textSize *= 0.9f
        textP.color = if (hot) 0xFFFFE14D.toInt() else 0xFFFFFFFF.toInt()
        textP.alpha = (255 * p * a).toInt()
        textP.setShadowLayer(1.6f * u, 0f, 0.4f * u, 0xB0000000.toInt())
        c.save()
        val k = 1.1f - 0.1f * p
        c.scale(k, k, w / 2f, y)
        c.drawText(txt, w / 2f, y, textP)
        c.restore()
        textP.clearShadowLayer()
        val tw = textP.measureText(txt)
        fill.color = accent
        fill.alpha = (255 * p * a).toInt()
        val lw = tw * Studio.appear(tMs, word.startMs, 220)
        c.drawRoundRect(RectF(w / 2f - lw / 2, y + 2f * u, w / 2f + lw / 2, y + 2.8f * u), 0.4f * u, 0.4f * u, fill)
        textP.textAlign = Paint.Align.LEFT
    }

    // ---------- captions ----------

    private val caps by lazy { CaptionPaint { f -> face(f, true) } }

    /**
     * The subtitles in a built-in style ([StudioPlan.captionStyle]) instead of the style's own ones: the word group being
     * said, its words animated by their times, a bit above the bottom (the interface of Shorts covers the lowest part).
     * False = no built-in style, the caller draws its own subtitles.
     */
    private fun styledSub(c: Canvas, scene: Int, tMs: Long, a: Float, force: Boolean = false): Boolean {
        val st = plan.captionStyle ?: return false
        if (!(plan.subs || force) || a <= 0f) return true
        val groups = plan.captions.getOrNull(scene) ?: return true
        val g = groups.lastOrNull { plan.words[it.first].startMs - 90 <= tMs } ?: return true
        if (tMs > plan.words[g.last].endMs + 900) return true
        val t0 = plan.words[g.first].startMs - 90
        val p = Studio.appear(tMs, t0, if (st.anim == "none") 1L else 180L)
        val alpha = (255 * p * a).toInt().coerceIn(0, 255)
        if (alpha <= 2) return true
        val wide = w > h
        val cy = h * (if (wide) 0.82f else 0.70f)
        val bw = w * (if (wide) 0.80f else 0.88f)
        val bh = h * (if (wide) 0.17f else 0.12f) * (if (g.count() <= 1) 1.2f else 1f)
        val box = RectF(w / 2f - bw / 2, cy - bh / 2, w / 2f + bw / 2, cy + bh / 2)
        val layered = alpha < 253
        if (layered) c.saveLayerAlpha(RectF(0f, box.top - bh, w.toFloat(), box.bottom + bh), alpha) else c.save()
        if (st.anim == "pop" || st.anim == "zoom") {
            val k = 0.86f + 0.14f * p
            c.scale(k, k, box.centerX(), box.centerY())
        } else if (st.anim == "slide") c.translate(-w * 0.06f * (1 - p), 0f)
        caps.styled(c, box, g.joinToString(" ") { plan.words[it].text.trim() }, st, st.hot ?: accent,
            wordMs = g.map { plan.words[it].startMs - t0 }, at = tMs - t0)
        c.restore()
        return true
    }

    /** Word group with each word blurring in when it is spoken (DARK style). */
    private fun caption(c: Canvas, scene: Int, tMs: Long, a: Float, top: Float, size: Float, maxW: Float = w * 0.84f) {
        if (styledSub(c, scene, tMs, a)) return
        if (!plan.subs) return
        val groups = plan.captions.getOrNull(scene) ?: return
        val g = groups.lastOrNull { plan.words[it.first].startMs - 90 <= tMs } ?: return
        textP.textSize = size
        val pos = layouts.getOrPut(g) {
            val ws = g.map { textP.measureText(plan.words[it].text) }
            val space = textP.measureText(" ")
            val lines = Studio.lines(ws, space, maxW)
            val out = mutableListOf<Pair<Int, Pair<Float, Float>>>()
            lines.forEachIndexed { li, r ->
                val lineW = r.sumOf { ws[it].toDouble() }.toFloat() + space * (r.count() - 1)
                var x = (w - lineW) / 2
                for (k in r) {
                    out += (g.first + k) to (x to top + size * 1.25f * li)
                    x += ws[k] + space
                }
            }
            out
        }
        for ((wi, xy) in pos) {
            val wa = Studio.appear(tMs, plan.words[wi].startMs - 90, 240)
            if (wa <= 0f) continue
            textP.color = if (wi in plan.emph) accent else ink
            textP.alpha = (255 * wa * a).toInt()
            textP.maskFilter = if (wa < 0.98f) BlurMaskFilter(max(0.5f, (1 - wa) * size * 0.28f), BlurMaskFilter.Blur.NORMAL) else null
            c.drawText(plan.words[wi].text, xy.first, xy.second + size + (1 - wa) * size * 0.35f, textP)
        }
        textP.maskFilter = null
    }

    /** One big word at a time, italic serif in capitals (LIGHT style). */
    private fun singleWord(c: Canvas, scene: Int, tMs: Long, a: Float, y: Float) {
        if (styledSub(c, scene, tMs, a)) return
        if (!plan.subs) return
        val groups = plan.captions.getOrNull(scene) ?: return
        val g = groups.lastOrNull { plan.words[it.first].startMs - 60 <= tMs } ?: return
        val word = plan.words[g.first]
        val p = Studio.appear(tMs, word.startMs - 60, 160)
        val txt = word.text.trim { !it.isLetterOrDigit() }.uppercase()
        bigWordP.textSize = 8.4f * u
        while (bigWordP.measureText(txt) > w * 0.9f && bigWordP.textSize > 3 * u) bigWordP.textSize *= 0.9f
        val accentWord = if (plan.emph.isNotEmpty()) g.first in plan.emph else Studio.norm(word.text).length >= 7 && (g.first % 3 == 0)
        bigWordP.color = if (accentWord) accent else ink
        bigWordP.alpha = (255 * p * a).toInt()
        c.save()
        val k = 1.12f - 0.12f * p
        c.scale(k, k, w / 2f, y)
        c.drawText(txt, w / 2f, y, bigWordP)
        c.restore()
    }

    /** Condensed capitals; the last word in the accent colour (LIGHT style). */
    private fun headline(c: Canvas, s: String, y: Float, a: Float, local: Long, color: Int = ink) {
        if (!plan.graphics) return
        val words = s.uppercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return
        headP.textSize = 8.6f * u
        val space = headP.measureText(" ")
        val widths = words.map { headP.measureText(it) }
        val lines = Studio.lines(widths, space, w * 0.88f)
        val p = Studio.appear(local, 0, 320)
        lines.forEachIndexed { li, r ->
            val lineW = r.sumOf { widths[it].toDouble() }.toFloat() + space * (r.count() - 1)
            var x = (w - lineW) / 2
            for (k in r) {
                headP.textAlign = Paint.Align.LEFT
                headP.color = if (k == words.lastIndex && words.size > 1) accent else color
                headP.alpha = (255 * a * p).toInt()
                c.drawText(words[k], x, y + headP.textSize * 1.05f * li + (1 - p) * 3 * u, headP)
                x += widths[k] + space
            }
        }
    }

    // ---------- visuals ----------

    /**
     * A scheme over a background (playing video, clip or photo): scaled to [StudioPlan.overScale], no screen behind it,
     * so the background stays visible around it; the subtitles keep the bottom.
     */
    private fun overVisual(c: Canvas, sc: SScene, i: Int, local: Long, sceneMs: Long, a: Float, subs: Boolean = plan.subs) {
        if (!plan.graphics || a <= 0f || !StudioLayers.hasScheme(sc.kind, sc.items.size)) return
        val k = StudioLayers.readable(plan.overScale, sc.kind, sc.items.size)
        val cy = h * StudioLayers.overY(k, subs)
        onVideo(c) { cv ->
            cv.save()
            cv.scale(k, k, w / 2f, cy)
            visual(cv, sc, i, w / 2f, cy, local, sceneMs, a)
            cv.restore()
        }
    }

    /** Blocks are drawn over a live picture (video, clip, photo) right now: glass and clear blocks take light text. */
    private var overVideo = false
    private var layerBmp: Bitmap? = null
    private val shadowTint = Paint(Paint.FILTER_BITMAP_FLAG).apply { color = 0xD0000000.toInt() }
    private val shadowBlur = Paint().apply { maskFilter = android.graphics.BlurMaskFilter(3f, android.graphics.BlurMaskFilter.Blur.NORMAL) }

    /**
     * Draws [draw] over a live picture. Solid blocks as usual; glass and clear blocks switch to light text, and clear
     * blocks (no plate at all) get a soft shadow under everything drawn — text, emoji, lines — taken from a quarter-size
     * copy of the layer, so they stay readable on any video.
     */
    private fun onVideo(c: Canvas, draw: (Canvas) -> Unit) {
        if (blockBg == "solid") return draw(c)
        val wasDark = dark
        val wasOver = overVideo
        palette(true)
        overVideo = true
        try {
            if (blockBg != "clear") return draw(c)
            val b = layerBmp?.takeIf { !it.isRecycled } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { layerBmp = it }
            b.eraseColor(0)
            draw(Canvas(b))
            val q = 4
            val small = Bitmap.createScaledBitmap(b, max(1, w / q), max(1, h / q), true)
            val off = IntArray(2)
            val sh = small.extractAlpha(shadowBlur, off)
            small.recycle()
            val dy = 0.25f * u
            c.drawBitmap(sh, null, RectF(off[0] * q.toFloat(), off[1] * q + dy, (off[0] + sh.width) * q.toFloat(), (off[1] + sh.height) * q + dy), shadowTint)
            sh.recycle()
            c.drawBitmap(b, 0f, 0f, null)
        } finally {
            overVideo = wasOver
            palette(wasDark)
        }
    }

    private fun visual(c: Canvas, sc: SScene, index: Int, cx: Float, cy: Float, local: Long, sceneMs: Long, a: Float) {
        if (!plan.graphics) return
        if (Studio.isTpl(sc.kind)) {
            val list = plan.tplShapes.getOrNull(index).orEmpty()
            if (list.isNotEmpty()) {
                // the ready film templates are drawn for a phone: on wider frames they keep that shape in the middle
                val fw = if (StudioFilm.isFilm(sc.kind)) min(w, h * 9 / 16) else w
                c.save()
                c.translate((w - fw) / 2f, 0f)
                drawShapes(c, list, local + plan.times[index].startMs, a, fw)
                c.restore()
                return
            }
            if (sc.items.isNotEmpty()) grid(c, sc.items, cx, cy, local, sceneMs, a)
            return
        }
        if (sc.kind == "scheme") sc.scheme?.let {
            scheme(c, it, index, cx, cy, local + plan.times[index].startMs, a)
            return
        }
        when (sc.kind) {
            "step" -> step(c, plan.steps[index], if (dark) sc.title else "", cx, cy, local, a)
            "icons" -> grid(c, sc.items, cx, cy, local, sceneMs, a)
            "list" -> list(c, sc, cx, cy, local, sceneMs, a)
            "flow" -> flow(c, sc.items, cx, cy, local, sceneMs, a)
            "cycle" -> cycle(c, sc.items, cx, cy, local, sceneMs, a)
            "big" -> big(c, sc.items.firstOrNull() ?: SItem("💡", sc.title), cx, cy, local, a)
            "stat" -> stat(c, sc, cx, cy, local, a)
            "quote" -> quote(c, sc, cx, cy, local, a)
            "chart" -> chart(c, sc.items, cx, cy, local, sceneMs, a)
            "compare" -> compare(c, sc.items, cx, cy, local, a)
            else -> if (sc.items.isNotEmpty()) grid(c, sc.items, cx, cy, local, sceneMs, a)
        }
    }

    // ---------- info-schemes (lumen.scheme, styled by lumen.schemestyle) ----------

    /** The style of the schemes: the chosen one, or "auto" built from the colours of the current palette. */
    private fun sstyle(): SchemeStyle {
        plan.schemeStyle?.let { st ->
            // the chosen look made for the blocks of the plan; a veiled scene takes it without the plate
            return if (blockBg == plan.blockBg) st else clearLook ?: st
        }
        val base = SchemeStyle(SchemeStyles.AUTO, "", card = card, ink = ink, muted = muted, accent = accent,
            line = stroke, fill = "solid", radius = 0.18f, border = 1f, shadow = true)
        return when {
            blockBg == "solid" -> base
            overVideo -> autoStyles.getOrPut(card xor blockBg.hashCode()) { StudioOverlay.style(base, blockBg) }
            blockBg == "glass" -> base.copy(fill = "glass", card = (card and 0x00FFFFFF) or (0x8C shl 24))
            else -> base.copy(fill = "none", border = 0f)
        }
    }

    private val autoStyles = HashMap<Int, SchemeStyle>()

    private val schP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val faces = HashMap<String, Typeface>()

    private fun face(font: String, bold: Boolean): Typeface = faces.getOrPut("$font$bold") {
        val st = if (bold) Typeface.BOLD else Typeface.NORMAL
        if (LumenFonts.isBuiltIn(font)) return@getOrPut LumenFonts.typeface(font) ?: Typeface.create(Typeface.SANS_SERIF, st)
        when (font) {
            "condensed" -> Typeface.create("sans-serif-condensed", st)
            "serif" -> Typeface.create(Typeface.SERIF, st)
            "mono" -> Typeface.create(Typeface.MONOSPACE, st)
            "rounded" -> Typeface.create("sans-serif-rounded", st)
            else -> Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", st)
        }
    }

    private fun schText(st: SchemeStyle, size: Float, color: Int, alpha: Float, bold: Boolean = false, align: Paint.Align = Paint.Align.CENTER): Paint = schP.apply {
        typeface = face(st.font, bold)
        textSize = size * st.textScale
        this.color = color
        this.alpha = (Color.alpha(color) * alpha).toInt()
        textAlign = align
    }

    private fun cased(st: SchemeStyle, s: String) = if (st.upper) s.uppercase() else s

    /** Box of a scheme drawn in the middle of the frame (no placement given). */
    private fun schemeBox(cx: Float, cy: Float): RectF {
        val bw = if (wide) w * 0.80f else w * 0.92f
        val bh = if (wide) h * 0.60f else h * 0.44f
        return RectF(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2)
    }

    /** An info-scheme in [box]: nodes come in on their words, arrows grow between them, the layout's guides behind. */
    private fun scheme(
        c: Canvas, s: SScheme, index: Int, cx: Float, cy: Float, tMs: Long, a0: Float, box: RectF = schemeBox(cx, cy),
        start: Long = plan.times[index].startMs, nodeMs: List<Long>? = null
    ) {
        val st = sstyle()
        val a = a0 * st.alpha
        val acc = st.accent ?: accent
        val bw = box.width()
        var bh = box.height()
        var top = box.top
        val left = box.left
        if (s.title.isNotBlank()) {
            val p = schText(st, min(4.4f * u, bh * 0.09f), st.ink, a * Studio.appear(tMs, start, 300), bold = true)
            c.drawText(cased(st, s.title), box.centerX(), top + p.textSize, p)
            top += p.textSize * 1.8f
            bh -= p.textSize * 1.8f
        }
        val boxes = StudioScheme.layout(s, bw / bh)
        val times0 = nodeMs ?: plan.schemeMs.getOrNull(index).orEmpty()
        // a cascade: the blocks never come in closer than the style's stagger
        val times = if (st.stagger <= 0) times0 else {
            var last = Long.MIN_VALUE / 2
            s.nodes.indices.map { i -> maxOf(times0.getOrElse(i) { start }, last + st.stagger).also { last = it } }
        }
        val ps = s.nodes.indices.map { Studio.appear(tMs, times.getOrElse(it) { 0L }, st.dur.toLong()) }
        val rects = boxes.map { b -> RectF(left + (b.x - b.w / 2) * bw, top + (b.y - b.h / 2) * bh, left + (b.x + b.w / 2) * bw, top + (b.y + b.h / 2) * bh) }
        val guide = Studio.appear(tMs, start, 400) * a
        line.color = st.muted
        line.strokeWidth = max(1.5f, 0.4f * u)
        line.alpha = (150 * guide).toInt()
        val mx = left + bw / 2
        when (s.layout) {
            "timeline" -> if (bw / bh >= 1.2f) c.drawLine(left, top + bh / 2, left + bw * guide, top + bh / 2, line)
            else c.drawLine(mx, top, mx, top + bh * guide, line)
            "matrix" -> {
                c.drawLine(mx, top, mx, top + bh, line)
                c.drawLine(left, top + bh / 2, left + bw, top + bh / 2, line)
                val p = schText(st, 3f * u, st.muted, guide)
                s.axes.getOrNull(0)?.let { c.drawText(cased(st, it) + " →", left + bw * 0.80f, top + bh / 2 - 1.2f * u, p) }
                s.axes.getOrNull(1)?.let { c.drawText("↑ " + cased(st, it), mx, top - 1.2f * u, p) }
            }
        }
        val ids = s.nodes.map { it.id }
        for (l in StudioScheme.links(s)) {
            val i = ids.indexOf(l.from)
            val j = ids.indexOf(l.to)
            if (i < 0 || j < 0) continue
            val p = min(ps[i], ps[j])
            if (p > 0f && st.link != "none") arrow(c, st, rects[i], boxes[i].shape, rects[j], boxes[j].shape, p, a, l.label)
        }
        if (s.layout == "timeline") {
            val horiz = bw / bh >= 1.2f
            rects.forEachIndexed { i, r ->
                if (ps[i] <= 0f) return@forEachIndexed
                line.color = st.muted
                line.alpha = (150 * ps[i] * a).toInt()
                if (horiz) c.drawLine(r.centerX(), top + bh / 2, r.centerX(), if (r.centerY() < top + bh / 2) r.bottom else r.top, line)
                else c.drawLine(mx, r.centerY(), if (r.centerX() < mx) r.right else r.left, r.centerY(), line)
                fill.color = acc
                fill.alpha = (255 * ps[i] * a).toInt()
                if (horiz) c.drawCircle(r.centerX(), top + bh / 2, 1.1f * u, fill) else c.drawCircle(mx, r.centerY(), 1.1f * u, fill)
            }
        }
        s.nodes.forEachIndexed { i, n -> schemeNode(c, st, acc, n, rects[i], boxes[i].shape, ps[i], a, tMs, i, times.getOrElse(i) { start }) }
        if (s.layout == "venn" && s.center.isNotBlank() && rects.isNotEmpty()) {
            val p = schText(st, 3.4f * u, st.ink, a * Studio.appear(tMs, (times.maxOrNull() ?: start) + 300, 300), bold = true)
            c.drawText(cased(st, s.center), rects.map { it.centerX() }.average().toFloat(), rects.map { it.centerY() }.average().toFloat() + p.textSize * 0.35f, p)
        }
    }

    /**
     * Studio editor: info-scheme [s] in [box] at [tMs]; it shows up at [start], its nodes come in at [nodeMs]
     * (the colours are those of the style this painter was made with).
     */
    fun schemeIn(c: Canvas, s: SScheme, box: RectF, tMs: Long, start: Long, nodeMs: List<Long>, a: Float = 1f) =
        scheme(c, s, -1, box.centerX(), box.centerY(), tMs, a, box, start, nodeMs)

    /** The colours schemes of this painter use (the chosen style, or "auto" from the palette). */
    fun schemeLook(): SchemeStyle = sstyle()

    /** Point on the edge of a node towards ([tx], [ty]). */
    private fun edge(r: RectF, shape: String, tx: Float, ty: Float): Pair<Float, Float> {
        val dx = tx - r.centerX()
        val dy = ty - r.centerY()
        val len = kotlin.math.hypot(dx, dy).coerceAtLeast(0.001f)
        val k = if (shape == "circle") min(r.width(), r.height()) / 2 / len
        else min(if (dx != 0f) r.width() / 2 / kotlin.math.abs(dx) else Float.MAX_VALUE, if (dy != 0f) r.height() / 2 / kotlin.math.abs(dy) else Float.MAX_VALUE)
        return r.centerX() + dx * k to r.centerY() + dy * k
    }

    /** An arrow growing from node [a1] to [b1] with an optional small label in the middle. */
    private fun arrow(c: Canvas, st: SchemeStyle, a1: RectF, sa: String, b1: RectF, sb: String, p: Float, a: Float, label: String) {
        val (x0, y0) = edge(a1, sa, b1.centerX(), b1.centerY())
        val (x1e, y1e) = edge(b1, sb, a1.centerX(), a1.centerY())
        val gap = 1.2f * u
        val len = kotlin.math.hypot(x1e - x0, y1e - y0)
        if (len < gap * 3) return
        val ux = (x1e - x0) / len
        val uy = (y1e - y0) / len
        val sx = x0 + ux * gap
        val sy = y0 + uy * gap
        val ex = sx + (x1e - x0 - 2 * ux * gap) * p
        val ey = sy + (y1e - y0 - 2 * uy * gap) * p
        line.color = st.muted
        line.alpha = (Color.alpha(st.muted) * a * p).toInt()
        line.strokeWidth = max(1.5f, 0.55f * u)
        when (st.link) {
            "dots" -> {
                fill.color = st.muted
                fill.alpha = line.alpha
                val step = 2.4f * u
                val total = kotlin.math.hypot(ex - sx, ey - sy)
                var d = 0f
                while (d <= total) {
                    c.drawCircle(sx + ux * d, sy + uy * d, max(1.2f, 0.45f * u), fill)
                    d += step
                }
            }
            "dash" -> {
                line.pathEffect = android.graphics.DashPathEffect(floatArrayOf(1.6f * u, 1.1f * u), 0f)
                c.drawLine(sx, sy, ex, ey, line)
                line.pathEffect = null
            }
            else -> c.drawLine(sx, sy, ex, ey, line)
        }
        if (st.link == "arrow" || st.link == "dash") {
            val hd = 1.8f * u
            c.drawPath(Path().apply {
                moveTo(ex - ux * hd - uy * hd * 0.6f, ey - uy * hd + ux * hd * 0.6f)
                lineTo(ex, ey)
                lineTo(ex - ux * hd + uy * hd * 0.6f, ey - uy * hd - ux * hd * 0.6f)
            }, line)
        }
        if (label.isNotBlank() && p >= 1f) {
            val tp = schText(st, 2.8f * u, st.muted, a)
            c.drawText(cased(st, label), (sx + ex) / 2 - uy * 2.2f * u, (sy + ey) / 2 + ux * 2.2f * u + tp.textSize * 0.35f, tp)
        }
    }

    /** Background of a block in the style: solid or glass fill, outline, or nothing; soft shadow to lift it off the video. */
    private fun schCard(c: Canvas, st: SchemeStyle, r: RectF, radius: Float, al: Float, border: Int, glow: Float = 0f, glowColor: Int = 0) {
        if (glow > 0f) {
            // a coloured halo that breathes around the block
            line.color = glowColor
            line.alpha = (230 * al).toInt().coerceIn(0, 255)
            line.strokeWidth = max(1.5f, 0.45f * u)
            line.setShadowLayer(3.4f * u * (0.5f + 0.5f * glow), 0f, 0f, (glowColor and 0x00FFFFFF) or ((230 * glow * al).toInt().coerceIn(0, 255) shl 24))
            c.drawRoundRect(r, radius, radius, line)
            line.clearShadowLayer()
        }
        if (st.fill == "solid" || st.fill == "glass") {
            fill.color = st.card
            fill.alpha = (Color.alpha(st.card) * al).toInt()
            if (st.shadow) fill.setShadowLayer(1.6f * u, 0f, 0.5f * u, ((0x55 * al).toInt() shl 24))
            c.drawRoundRect(r, radius, radius, fill)
            fill.clearShadowLayer()
        }
        val bw = if (st.fill == "outline") max(st.border, 0.8f) else st.border
        if (bw > 0f || border != st.line) {
            line.color = border
            line.alpha = (Color.alpha(border) * al).toInt()
            line.strokeWidth = max(1f, 0.3f * u * max(bw, 0.6f))
            c.drawRoundRect(r, radius, radius, line)
        }
    }

    /** Ease-out cubic: fast start, soft landing. */
    private fun easeOut(x: Float): Float = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }

    /** Elastic landing (overshoots and settles). */
    private fun elastic(x: Float): Float {
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        return (Math.pow(2.0, -10.0 * x) * kotlin.math.sin((x * 10 - 0.75) * (2 * Math.PI / 3)) + 1).toFloat()
    }

    /**
     * The entrance of one block (lumen.info motions) at progress [p]: moves the canvas and returns the alpha factor.
     * [i] — index of the block (the glitch differs per block).
     */
    private fun nodeIn(c: Canvas, m: String, r: RectF, p: Float, i: Int, tMs: Long): Float {
        val q = p.coerceIn(0f, 1f)
        val e = easeOut(q)
        val pad = 2f * u
        return when (m) {
            "fade" -> q
            "rise", "slide" -> { c.translate(0f, (1 - e) * 4f * u); q }
            "drop" -> { c.translate(0f, -(1 - StudioMotion.backOut(q, 1.6f)) * 7f * u); min(1f, q * 2f) }
            "left" -> { c.translate(-(1 - e) * 9f * u, 0f); min(1f, q * 1.6f) }
            "right" -> { c.translate((1 - e) * 9f * u, 0f); min(1f, q * 1.6f) }
            "zoom" -> { (0.35f + 0.65f * e).let { k -> c.scale(k, k, r.centerX(), r.centerY()) }; min(1f, q * 1.8f) }
            "stamp" -> { (1f + 0.65f * (1 - e)).let { k -> c.scale(k, k, r.centerX(), r.centerY()) }; min(1f, q * 2.5f) }
            "flip" -> { c.scale(max(0.02f, e), 1f, r.centerX(), r.centerY()); 1f }
            "unfold" -> { c.scale(1f, max(0.02f, e), r.centerX(), r.top); 1f }
            "draw" -> { c.scale(0.6f + 0.4f * q, 1f, r.left, r.centerY()); min(1f, q * 1.6f) }
            "wipe" -> { c.clipRect(r.left - pad, r.top - pad, r.left - pad + (r.width() + 2 * pad) * e, r.bottom + pad); 1f }
            "reveal" -> { c.clipRect(r.left - pad, r.bottom + pad - (r.height() + 2 * pad) * e, r.right + pad, r.bottom + pad); 1f }
            "bounce" -> { StudioMotion.backOut(q, 2.4f).let { k -> c.scale(k, k, r.centerX(), r.bottom) }; min(1f, q * 3f) }
            "elastic" -> { elastic(q).let { k -> c.scale(k, k, r.centerX(), r.centerY()) }; min(1f, q * 3f) }
            "spin" -> {
                c.rotate(-120f * (1 - e), r.centerX(), r.centerY())
                (0.4f + 0.6f * e).let { k -> c.scale(k, k, r.centerX(), r.centerY()) }
                min(1f, q * 2f)
            }
            "swing" -> {
                val k = 1 - q
                c.rotate(32f * k * k * kotlin.math.cos(q * 14f), r.centerX(), r.top)
                min(1f, q * 3f)
            }
            "ghost" -> { (1.18f - 0.18f * e).let { k -> c.scale(k, k, r.centerX(), r.centerY()) }; q * q }
            "glitch" -> {
                if (q < 1f) {
                    val j = kotlin.math.sin(tMs * 0.11 + i * 7.3).toFloat() * 2.8f * u * (1 - q)
                    c.translate(j, 0f)
                    if (((tMs / 55) + i) % 3 == 0L && q < 0.85f) 0.35f else min(1f, q * 2f)
                } else 1f
            }
            "type" -> min(1f, q * 4f)
            else -> { (0.86f + 0.14f * q).let { k -> c.scale(k, k, r.centerX(), r.centerY()) }; q }
        }
    }

    /** How a block lives once it is in ([idle]): moves the canvas and returns the alpha factor; ramps up over 400 ms. */
    private fun nodeIdle(c: Canvas, idle: String, r: RectF, i: Int, tMs: Long, since: Long): Float {
        if (idle == "none" || idle == "shine" || idle == "glow") return 1f
        val k = ((tMs - since) / 400f).coerceIn(0f, 1f)
        if (k <= 0f) return 1f
        val ph = i * 1.3
        return when (idle) {
            "float" -> { c.translate(0f, kotlin.math.sin(tMs / 430.0 + ph).toFloat() * 0.7f * u * k); 1f }
            "pulse" -> { (1f + 0.03f * k * kotlin.math.sin(tMs / 240.0 + ph).toFloat()).let { s -> c.scale(s, s, r.centerX(), r.centerY()) }; 1f }
            "wiggle" -> { c.rotate(1.6f * k * kotlin.math.sin(tMs / 170.0 + ph * 2).toFloat(), r.centerX(), r.centerY()); 1f }
            "breathe" -> 1f - 0.16f * k * (0.5f + 0.5f * kotlin.math.sin(tMs / 620.0 + ph).toFloat())
            else -> 1f
        }
    }

    /** A light streak sweeping over a block every 3.2 s ([idle] shine). */
    private fun shine(c: Canvas, r: RectF, radius: Float, i: Int, tMs: Long, al: Float) {
        val t = ((tMs + i * 260L) % 3200L) / 900f
        if (t >= 1f) return
        c.save()
        c.clipPath(Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) })
        val bw = max(r.width(), r.height()) * 0.22f
        val x = r.left - bw * 2 + (r.width() + bw * 4) * t
        fill.color = Color.WHITE
        fill.alpha = (70 * al).toInt()
        c.rotate(20f, x, r.centerY())
        c.drawRect(x - bw / 2, r.top - r.height(), x + bw / 2, r.bottom + r.height(), fill)
        c.restore()
    }

    /**
     * One block: a card, a band (list, funnel, pyramid), a big number (stat) or a circle (venn) with emoji, label and
     * value. It comes in with the style's motion at progress [p], then lives with its idle motion; [since] — when it
     * started coming in.
     */
    private fun schemeNode(c: Canvas, st: SchemeStyle, acc: Int, n0: SchNode, r: RectF, shape: String, p: Float, a: Float, tMs: Long = 0L, i: Int = 0, since: Long = 0L) {
        if (p <= 0f) return
        c.save()
        val m = st.move
        var al = nodeIn(c, m, r, p, i, tMs) * a
        if (p >= 1f) al *= nodeIdle(c, st.idle, r, i, tMs, since + st.dur)
        // typewriter: the label is typed letter by letter, the value comes when it is done
        val n = if (m == "type" && p < 1f) {
            val q = p.coerceIn(0f, 1f) * 1.25f
            n0.copy(label = n0.label.take(kotlin.math.ceil(n0.label.length * q.coerceAtMost(1f)).toInt()), value = if (q >= 1f) n0.value else "")
        } else n0
        val glow = if (st.idle == "glow" && p >= 1f && (n.accent || i % 2 == 0)) 0.55f + 0.45f * kotlin.math.sin(tMs / 380.0 + i).toFloat() else 0f
        val border = if (n.accent) acc else st.line
        var radius = 0f
        when (shape) {
            "circle" -> {
                val rad = min(r.width(), r.height()) / 2
                fill.color = acc
                fill.alpha = (46 * al).toInt()
                c.drawCircle(r.centerX(), r.centerY(), rad, fill)
                line.color = acc
                line.alpha = (220 * al).toInt()
                line.strokeWidth = max(1.5f, 0.5f * u)
                c.drawCircle(r.centerX(), r.centerY(), rad, line)
                val ty = r.centerY() - rad * 0.45f
                if (n.icon.isNotBlank()) emoji(c, n.icon, r.centerX(), ty, rad * 0.3f, al)
                nodeText(c, st, acc, n.label, n.value, r.centerX(), ty + rad * 0.22f, rad * 1.2f, rad * 0.16f, al, false)
            }
            "band" -> {
                radius = min(r.height() * st.radius * 1.6f, 3f * u)
                schCard(c, st, r, radius, al, border, glow, acc)
                val fs = min(r.height() * 0.34f, 4.2f * u)
                var x = r.left + fs * 0.9f
                if (n.icon.isNotBlank()) {
                    emoji(c, n.icon, x, r.centerY() + fs * 0.38f, fs * 1.1f, al)
                    x += fs * 1.2f
                }
                val tp = schText(st, fs, st.ink, al, align = Paint.Align.LEFT)
                c.drawText(wrap(cased(st, n.label), tp, r.right - x - fs * 4, 1).firstOrNull() ?: "", x, r.centerY() + fs * 0.36f, tp)
                if (n.value.isNotBlank()) {
                    val vp = schText(st, fs, acc, al, bold = true, align = Paint.Align.RIGHT)
                    c.drawText(n.value, r.right - fs * 0.7f, r.centerY() + fs * 0.36f, vp)
                }
            }
            "stat" -> {
                radius = min(r.width(), r.height()) * st.radius
                schCard(c, st, r, radius, al, border, glow, acc)
                val big = n.value.ifBlank { "" }
                val fs = min(r.height() * 0.12f, r.width() * 0.11f).coerceAtMost(4.4f * u)
                if (big.isNotEmpty()) {
                    val vp = schText(st, min(r.height() * 0.36f, r.width() * 0.34f), acc, al, bold = true)
                    val tw = vp.measureText(big)
                    if (tw > r.width() * 0.86f) vp.textSize *= r.width() * 0.86f / tw
                    c.drawText(big, r.centerX(), r.centerY() + vp.textSize * 0.2f, vp)
                    if (n.icon.isNotBlank()) emoji(c, n.icon, r.left + fs * 1.6f, r.top + fs * 2.2f, fs * 1.4f, al)
                } else if (n.icon.isNotBlank()) emoji(c, n.icon, r.centerX(), r.centerY() + r.height() * 0.08f, min(r.height() * 0.32f, r.width() * 0.4f), al)
                nodeText(c, st, acc, n.label, "", r.centerX(), r.centerY() + r.height() * 0.3f, r.width() * 0.88f, fs, al, false)
            }
            else -> {
                radius = min(r.width(), r.height()) * st.radius
                schCard(c, st, r, radius, al, border, glow, acc)
                val fs = min(r.height() * 0.15f, r.width() * 0.13f).coerceAtMost(4.4f * u)
                val hasText = n.label.isNotBlank() || n.value.isNotBlank()
                val icon = min(r.height() * (if (hasText) 0.34f else 0.5f), r.width() * 0.4f)
                val iy = if (hasText) r.top + r.height() * 0.12f + icon * 0.85f else r.centerY() + icon * 0.35f
                if (n.icon.isNotBlank()) emoji(c, n.icon, r.centerX(), iy, icon, al)
                val ty = if (n.icon.isNotBlank()) iy + icon * 0.25f + fs else r.centerY() - fs * 0.2f
                nodeText(c, st, acc, n.label, n.value, r.centerX(), ty, r.width() * 0.9f, fs, al, true)
            }
        }
        if (st.idle == "shine" && p >= 1f && shape != "circle" && (st.fill == "solid" || st.fill == "glass")) shine(c, r, radius, i, tMs, al)
        c.restore()
    }

    /** Label (up to 2 lines) and the value under it in the accent colour. */
    private fun nodeText(c: Canvas, st: SchemeStyle, acc: Int, label: String, value: String, x: Float, y: Float, maxW: Float, fs: Float, al: Float, twoLines: Boolean) {
        val tp = schText(st, fs, st.ink, al)
        val lines = wrap(cased(st, label), tp, maxW, if (twoLines) 2 else 1)
        val step = tp.textSize * 1.15f
        lines.forEachIndexed { li, s -> c.drawText(s, x, y + li * step, tp) }
        if (value.isNotBlank()) {
            val vp = schText(st, fs * 1.15f, acc, al, bold = true)
            c.drawText(value, x, y + lines.size * step + fs * 0.2f, vp)
        }
    }

    // ---------- schemes in a video (placement) ----------

    /** Is scene [i] a scheme that takes part in the placement (montage style, schemes on)? */
    private fun placed(i: Int): Boolean {
        val sc = plan.script.scenes.getOrNull(i) ?: return false
        return plan.style == StudioStyle.VIDEO && plan.overlay && plan.graphics && sc.kind == "scheme" && sc.scheme != null && plan.clipScenes?.let { i in it } != false
    }

    /** 0..1: how far the frame has moved into the placement of the scheme of the scene at [tMs] (eases in and out). */
    private fun fitAt(tMs: Long): Pair<Int, Float> {
        val i = Studio.sceneAt(plan.times, tMs)
        if (i < 0 || !placed(i)) return -1 to 0f
        val st = plan.times[i]
        val inP = if (placed(i - 1)) 1f else StudioMotion.inOut(Studio.appear(tMs, st.startMs, 380))
        val outP = if (placed(i + 1) || i == plan.times.lastIndex) 1f else 1f - StudioMotion.inOut(Studio.appear(tMs, st.endMs - 320, 320))
        return i to inP * outP
    }

    /** Speaker's frame for side and pip: slid aside or shrunk into a rounded corner picture; null = untouched. */
    private fun videoRect(tMs: Long): Pair<RectF, Float>? {
        val place = plan.schemePlace
        if (place != "side" && place != "pip") return null
        val (i, p) = fitAt(tMs)
        if (i < 0 || p <= 0f) return null
        val vb = SchemeStyles.layout(place, plan.schemeAnchor, w.toFloat() / h, plan.subs).second ?: return null
        val full = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val target = if (place == "side") RectF((vb.x - 0.5f) * w, (vb.y - 0.5f) * h, (vb.x + 0.5f) * w, (vb.y + 0.5f) * h)
        else RectF((vb.x - vb.w / 2) * w, (vb.y - vb.h / 2) * h, (vb.x + vb.w / 2) * w, (vb.y + vb.h / 2) * h)
        fun lerp(a0: Float, b0: Float) = a0 + (b0 - a0) * p
        return RectF(lerp(full.left, target.left), lerp(full.top, target.top), lerp(full.right, target.right), lerp(full.bottom, target.bottom)) to p
    }

    /** A scheme over the speaker in the chosen placement: over, on a panel, beside the slid frame or around the corner picture. */
    private fun schemeOnVideo(c: Canvas, sc: SScene, i: Int, tMs: Long, a: Float) {
        val s = sc.scheme ?: return
        val st = sstyle()
        val (_, fp) = fitAt(tMs)
        val place = plan.schemePlace
        val (b, _) = SchemeStyles.layout(place, plan.schemeAnchor, w.toFloat() / h, plan.subs)
        val k = when {
            st.size > 0 -> st.size / 100f
            place == "side" || place == "pip" -> 0.95f
            else -> plan.overScale
        }
        val bw = b.w * w * k
        val bh = b.h * h * k
        val box = RectF(b.x * w - bw / 2, b.y * h - bh / 2, b.x * w + bw / 2, b.y * h + bh / 2)
        val bgA = when (place) {
            "panel" -> st.dim
            "side" -> st.dim
            else -> 0f
        } * fp * a
        if (bgA > 0f) {
            fill.color = st.bg
            fill.alpha = (255 * bgA).toInt()
            if (place == "side") {
                // a strip from the edge of the frame, the speaker stays visible beside it
                val r = if (w > h) {
                    if (b.x < 0.5f) RectF(0f, 0f, box.right + 2f * u, h.toFloat()) else RectF(box.left - 2f * u, 0f, w.toFloat(), h.toFloat())
                } else RectF(0f, 0f, w.toFloat(), box.bottom + 2f * u)
                c.drawRect(r, fill)
            } else {
                val r = RectF(box.left - 2.5f * u, box.top - 2.5f * u, box.right + 2.5f * u, box.bottom + 2.5f * u)
                c.drawRoundRect(r, 3f * u, 3f * u, fill)
            }
        }
        if (place == "pip") videoRect(tMs)?.let { (r, _) ->
            line.color = st.line
            line.alpha = (Color.alpha(st.line) * a).toInt()
            line.strokeWidth = max(1.5f, 0.4f * u)
            c.drawRoundRect(r, 2.4f * u, 2.4f * u, line)
        }
        onVideo(c) { cv -> scheme(cv, s, i, box.centerX(), box.centerY(), tMs, a * (if (place == "side" || place == "pip") fp else 1f), box) }
    }

    /** Alpha of the card fill for the background of the blocks: solid, glass or clear. */
    private val cardK get() = StudioOverlay.cardAlpha(blockBg)

    private fun cardPaint(alpha: Float) = fill.apply {
        color = card
        this.alpha = (255 * alpha * cardK).toInt()
        if (!dark && cardK >= 1f) setShadowLayer(2.4f * u, 0f, 0.8f * u, ((0x22 * alpha).toInt() shl 24)) else clearShadowLayer()
    }

    private fun roundCard(c: Canvas, r: RectF, radius: Float, alpha: Float, border: Int = stroke) {
        if (cardK > 0f) c.drawRoundRect(r, radius, radius, cardPaint(alpha))
        fill.clearShadowLayer()
        // without a plate only an accent frame stays (the highlighted block)
        if (cardK <= 0f && border == stroke) return
        line.color = border
        line.alpha = (255 * alpha).toInt()
        line.strokeWidth = max(1f, 0.25f * u)
        c.drawRoundRect(r, radius, radius, line)
    }

    /** Emoji tile with a label under the emoji; pops in with [p]. */
    private fun tile(c: Canvas, x: Float, y: Float, size: Float, item: SItem, p: Float, a: Float, highlight: Boolean = false) {
        if (p <= 0f) return
        val al = p * a
        c.save()
        val k = 0.86f + 0.14f * p
        c.scale(k, k, x, y)
        val r = RectF(x - size / 2, y - size / 2, x + size / 2, y + size / 2)
        roundCard(c, r, size * 0.2f, al, if (highlight) accent else stroke)
        val hasLabel = item.label.isNotBlank()
        if (item.icon.isNotBlank()) {
            emoji(c, item.icon, x, y + (if (hasLabel) -size * 0.04f else size * 0.17f), size * (if (hasLabel) 0.36f else 0.5f), al)
        }
        if (hasLabel) {
            labelP.color = ink
            labelP.alpha = (255 * al).toInt()
            labelP.textSize = size * 0.12f
            val lines = wrap(item.label, labelP, size * 0.88f, 2)
            val base = if (item.icon.isNotBlank()) y + size * 0.24f else y - (lines.size - 1) * labelP.textSize * 0.6f + labelP.textSize * 0.35f
            lines.forEachIndexed { li, s -> c.drawText(s, x, base + li * labelP.textSize * 1.15f, labelP) }
        }
        c.restore()
    }

    private fun wrap(s: String, p: Paint, maxW: Float, maxLines: Int): List<String> {
        val words = s.split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val ranges = Studio.lines(words.map { p.measureText(it) }, p.measureText(" "), maxW)
        val out = ranges.take(maxLines).map { r -> r.joinToString(" ") { words[it] } }.toMutableList()
        if (ranges.size > maxLines) out[out.lastIndex] = out.last().trimEnd() + "…"
        return out.map { line ->
            var t = line
            while (p.measureText(t) > maxW && t.length > 2) t = t.dropLast(2) + "…"
            t
        }
    }

    private fun itemP(i: Int, n: Int, local: Long, sceneMs: Long) = Studio.appear(local, Studio.itemDelay(i, n, sceneMs), 300)

    private fun grid(c: Canvas, items: List<SItem>, cx: Float, cy: Float, local: Long, sceneMs: Long, a: Float) {
        val n = items.size
        if (n == 0) return
        val cols = if (n <= 3) n else if (n == 4) 2 else 3
        val rows = (n + cols - 1) / cols
        val gap = 3f * u
        val size = min((w * 0.86f - gap * (cols - 1)) / cols, 26f * u)
        val top = cy - (rows * size + (rows - 1) * gap) / 2 + size / 2
        items.forEachIndexed { i, it ->
            val r = i / cols
            val inRow = if (r == rows - 1) n - r * cols else cols
            val left = cx - (inRow * size + (inRow - 1) * gap) / 2 + size / 2
            tile(c, left + (i % cols) * (size + gap), top + r * (size + gap), size, it, itemP(i, n, local, sceneMs), a)
        }
    }

    private fun flow(c: Canvas, items: List<SItem>, cx: Float, cy: Float, local: Long, sceneMs: Long, a: Float) {
        val n = items.size
        if (n == 0) return
        val arrow = 5f * u
        val size = min((w * 0.9f - arrow * (n - 1)) / n, 24f * u)
        val total = n * size + (n - 1) * arrow
        var x = cx - total / 2 + size / 2
        items.forEachIndexed { i, it ->
            val p = itemP(i, n, local, sceneMs)
            tile(c, x, cy, size, it, p, a)
            if (i < n - 1) {
                val pa = Studio.appear(local, Studio.itemDelay(i, n, sceneMs) + 150, 250)
                if (pa > 0) {
                    line.color = muted
                    line.alpha = (255 * pa * a).toInt()
                    line.strokeWidth = 0.6f * u
                    val ax = x + size / 2 + arrow / 2
                    c.drawPath(Path().apply {
                        moveTo(ax - 0.8f * u, cy - 1.4f * u)
                        lineTo(ax + 0.8f * u, cy)
                        lineTo(ax - 0.8f * u, cy + 1.4f * u)
                    }, line)
                }
            }
            x += size + arrow
        }
    }

    private fun cycle(c: Canvas, items: List<SItem>, cx: Float, cy: Float, local: Long, sceneMs: Long, a: Float) {
        val n = items.size
        if (n == 0) return
        val radius = 27f * u
        val size = min(20f * u, radius * 1.9f * sin(PI / max(n, 3)).toFloat() * 0.8f)
        val ring = Studio.appear(local, 100, 600)
        line.color = accent
        line.alpha = (180 * a * ring).toInt()
        line.strokeWidth = 0.5f * u
        val step = 360f / n
        val gapDeg = (size * 0.75f / radius) * (180f / PI.toFloat())
        val oval = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        for (i in 0 until n) {
            val from = -90f + i * step + gapDeg
            val sweep = (step - 2 * gapDeg) * ring
            if (sweep <= 0) continue
            c.drawArc(oval, from, sweep, false, line)
            // arrow head at the end of the arc
            val end = Math.toRadians((from + sweep).toDouble())
            val ex = cx + radius * cos(end).toFloat()
            val ey = cy + radius * sin(end).toFloat()
            val dir = end + PI / 2
            val hx = cos(dir).toFloat()
            val hy = sin(dir).toFloat()
            val nx = -hy
            val ny = hx
            c.drawPath(Path().apply {
                moveTo(ex - hx * 1.6f * u + nx * 1.1f * u, ey - hy * 1.6f * u + ny * 1.1f * u)
                lineTo(ex, ey)
                lineTo(ex - hx * 1.6f * u - nx * 1.1f * u, ey - hy * 1.6f * u - ny * 1.1f * u)
            }, line)
        }
        val active = if (local > 900) ((local - 900) / 700 % n).toInt() else -1
        items.forEachIndexed { i, it ->
            val ang = Math.toRadians((-90.0 + i * step))
            tile(c, cx + radius * cos(ang).toFloat(), cy + radius * sin(ang).toFloat(), size, it, itemP(i, n, local, sceneMs), a, i == active)
        }
    }

    private fun list(c: Canvas, sc: SScene, cx: Float, cy: Float, local: Long, sceneMs: Long, a: Float) {
        val items = sc.items
        val n = items.size
        if (n == 0) return
        val rowH = 9.5f * u
        val head = if (dark && sc.title.isNotBlank()) 8f * u else 0f
        val cw = min(w * 0.84f, 84f * u)
        val ch = head + n * rowH + 3f * u
        val r = RectF(cx - cw / 2, cy - ch / 2, cx + cw / 2, cy + ch / 2)
        val pa = Studio.appear(local, 0, 300)
        roundCard(c, r, 3f * u, pa * a)
        if (head > 0) {
            labelP.textAlign = Paint.Align.LEFT
            labelP.color = muted
            labelP.alpha = (255 * pa * a).toInt()
            labelP.textSize = 3.4f * u
            c.drawText(sc.title, r.left + 4f * u, r.top + 6f * u, labelP)
        }
        items.forEachIndexed { i, it ->
            val p = itemP(i, n, local, sceneMs)
            if (p <= 0f) return@forEachIndexed
            val y = r.top + 1.5f * u + head + rowH * i + rowH / 2
            val al = (255 * p * a).toInt()
            val dx = (1 - p) * 4 * u
            if (it.icon.isNotBlank()) emoji(c, it.icon, r.left + 7f * u + dx, y + 1.6f * u, 4.6f * u, al / 255f)
            labelP.textAlign = Paint.Align.LEFT
            labelP.color = ink
            labelP.alpha = al
            labelP.textSize = 4.1f * u
            val tx = r.left + (if (it.icon.isNotBlank()) 13f else 5f) * u + dx
            val lbl = wrap(it.label, labelP, r.right - 12f * u - tx, 1).firstOrNull().orEmpty()
            c.drawText(lbl, tx, y + 1.4f * u, labelP)
            val pc = Studio.appear(local, Studio.itemDelay(i, n, sceneMs) + 260, 260)
            if (pc > 0) {
                fill.color = green
                fill.alpha = (255 * pc * a).toInt()
                val ccx = r.right - 6f * u
                c.drawCircle(ccx, y, 2.6f * u * (0.6f + 0.4f * pc), fill)
                line.color = 0xFFFFFFFF.toInt()
                line.alpha = (255 * pc * a).toInt()
                line.strokeWidth = 0.6f * u
                c.drawPath(Path().apply {
                    moveTo(ccx - 1.2f * u, y)
                    lineTo(ccx - 0.3f * u, y + 1f * u)
                    lineTo(ccx + 1.3f * u, y - 1f * u)
                }, line)
            }
        }
        labelP.textAlign = Paint.Align.CENTER
    }

    private fun step(c: Canvas, n: Int, title: String, cx: Float, cy: Float, local: Long, a: Float) {
        val p = Studio.appear(local, 0, 380)
        val size = 16f * u
        val y = if (title.isBlank()) cy else cy - 6f * u
        c.save()
        val k = 0.7f + 0.3f * p
        c.scale(k, k, cx, y)
        fill.color = accent
        fill.alpha = (255 * p * a).toInt()
        c.drawRoundRect(RectF(cx - size / 2, y - size / 2, cx + size / 2, y + size / 2), size * 0.22f, size * 0.22f, fill)
        headP.textAlign = Paint.Align.CENTER
        headP.color = 0xFFFFFFFF.toInt()
        headP.alpha = (255 * p * a).toInt()
        headP.textSize = size * 0.62f
        c.drawText(if (n > 0) n.toString() else "•", cx, y + size * 0.22f, headP)
        c.restore()
        if (title.isNotBlank()) {
            textP.maskFilter = null
            textP.textAlign = Paint.Align.CENTER
            textP.color = ink
            textP.alpha = (255 * a * Studio.appear(local, 150, 300)).toInt()
            textP.textSize = 6.4f * u
            wrap(title, textP, w * 0.84f, 2).forEachIndexed { i, s -> c.drawText(s, cx, y + size * 0.5f + 9f * u + i * 7.6f * u, textP) }
            textP.textAlign = Paint.Align.LEFT
        }
    }

    private fun big(c: Canvas, item: SItem, cx: Float, cy: Float, local: Long, a: Float) {
        val p = Studio.appear(local, 0, 420)
        val pulse = 1f + 0.03f * sin(local / 380.0).toFloat()
        fill.color = accent
        fill.alpha = (46 * p * a).toInt()
        c.drawCircle(cx, cy - 4f * u, 22f * u * pulse * (0.7f + 0.3f * p), fill)
        emoji(c, item.icon.ifBlank { "💡" }, cx, cy + 3.5f * u, 22f * u * (0.8f + 0.2f * p), p * a)
        if (item.label.isNotBlank()) {
            labelP.color = ink
            labelP.alpha = (255 * a * Studio.appear(local, 200, 300)).toInt()
            labelP.textSize = 5f * u
            c.drawText(item.label, cx, cy + 27f * u, labelP)
        }
    }

    private fun stat(c: Canvas, sc: SScene, cx: Float, cy: Float, local: Long, a: Float) {
        val p = Studio.appear(local, 0, 300)
        val v = Studio.countUp(sc.title.ifBlank { sc.items.firstOrNull()?.icon ?: "" }, Studio.appear(local, 100, 900))
        headP.textAlign = Paint.Align.CENTER
        headP.color = accent
        headP.alpha = (255 * p * a).toInt()
        headP.textSize = 24f * u
        while (headP.measureText(v) > w * 0.86f && headP.textSize > 8 * u) headP.textSize *= 0.9f
        c.drawText(v, cx, cy + 4f * u, headP)
        val label = sc.items.firstOrNull()?.label.orEmpty()
        if (label.isNotBlank()) {
            labelP.color = muted
            labelP.alpha = (255 * a * Studio.appear(local, 250, 300)).toInt()
            labelP.textSize = 4.6f * u
            wrap(label, labelP, w * 0.8f, 2).forEachIndexed { i, s -> c.drawText(s, cx, cy + 14f * u + i * 5.6f * u, labelP) }
        }
    }

    /** A quote on a card; a marker sweeps over it line by line; the source below. */
    private fun quote(c: Canvas, sc: SScene, cx: Float, cy: Float, local: Long, a: Float) {
        val text = sc.title.ifBlank { sc.say }
        val cw = min(w * 0.86f, 86f * u)
        textP.maskFilter = null
        textP.textAlign = Paint.Align.LEFT
        textP.textSize = 5.4f * u
        val lines = wrap(text, textP, cw - 12f * u, 4)
        val lh = textP.textSize * 1.35f
        val src = sc.items.firstOrNull()?.label.orEmpty()
        val ch = 12f * u + lines.size * lh + (if (src.isNotBlank()) 7f * u else 0f)
        val r = RectF(cx - cw / 2, cy - ch / 2, cx + cw / 2, cy + ch / 2)
        val pa = Studio.appear(local, 0, 300)
        roundCard(c, r, 3f * u, pa * a)
        headP.textAlign = Paint.Align.LEFT
        headP.color = accent
        headP.alpha = (255 * pa * a).toInt()
        headP.textSize = 16f * u
        c.drawText("\u201C", r.left + 2.5f * u, r.top + 11f * u, headP)
        var y = r.top + 8f * u
        lines.forEachIndexed { li, s ->
            val lw = textP.measureText(s)
            val mk = StudioMotion.at(local, 350L + li * 260, 420) { StudioMotion.inOut(it) }
            if (mk > 0f) {
                fill.color = accent
                fill.alpha = (80 * a * mk).toInt()
                c.drawRoundRect(RectF(r.left + 6f * u - 0.8f * u, y + lh * 0.18f, r.left + 6f * u + lw * mk + 0.8f * u, y + lh * 0.98f), 0.8f * u, 0.8f * u, fill)
            }
            textP.color = ink
            textP.alpha = (255 * a * Studio.appear(local, 120L + li * 90, 300)).toInt()
            c.drawText(s, r.left + 6f * u, y + textP.textSize * 1.05f, textP)
            y += lh
        }
        if (src.isNotBlank()) {
            labelP.textAlign = Paint.Align.LEFT
            labelP.color = muted
            labelP.alpha = (255 * a * Studio.appear(local, 500, 300)).toInt()
            labelP.textSize = 3.6f * u
            c.drawText("\u2014 " + src, r.left + 6f * u, y + 5f * u, labelP)
            labelP.textAlign = Paint.Align.CENTER
        }
    }

    /** Bar chart: bars grow one after another, the biggest in full accent, numbers count up. */
    private fun chart(c: Canvas, items: List<SItem>, cx: Float, cy: Float, local: Long, sceneMs: Long, a: Float) {
        val bars = items.mapNotNull { it0 -> StudioDirector.number(it0.value)?.let { v -> it0 to v } }.take(6)
        if (bars.isEmpty()) return
        val top = bars.maxOf { it.second }.coerceAtLeast(0.0001f)
        val cw = min(w * 0.86f, 86f * u)
        val ch = 44f * u
        val n = bars.size
        val gap = 3f * u
        val bw = min((cw - gap * (n - 1)) / n, 16f * u)
        val total = n * bw + (n - 1) * gap
        val base = cy + ch / 2
        line.color = stroke
        line.alpha = (255 * a).toInt()
        line.strokeWidth = max(1f, 0.3f * u)
        c.drawLine(cx - cw / 2, base, cx + cw / 2, base, line)
        bars.forEachIndexed { i, (item, v) ->
            val p = StudioMotion.at(local, Studio.itemDelay(i, n, sceneMs), 560) { StudioMotion.backOut(it, 1.1f) }
            val x = cx - total / 2 + i * (bw + gap)
            val bh = ch * 0.82f * (v / top).coerceIn(0f, 1f) * p
            fill.color = accent
            fill.alpha = (255 * a * (if (v == top) 1f else 0.55f) * StudioMotion.clamp(p * 3)).toInt()
            if (bh > 0.5f) c.drawRoundRect(RectF(x, base - bh, x + bw, base), 1.4f * u, 1.4f * u, fill)
            if (p > 0f) {
                headP.textAlign = Paint.Align.CENTER
                headP.color = ink
                headP.alpha = (255 * a * StudioMotion.clamp(p)).toInt()
                headP.textSize = min(5.2f * u, bw * 0.5f)
                c.drawText(Studio.countUp(item.value, StudioMotion.clamp(p)), x + bw / 2, base - bh - 1.5f * u, headP)
                labelP.color = muted
                labelP.alpha = (255 * a * StudioMotion.clamp(p)).toInt()
                labelP.textSize = 3.3f * u
                val lbl = (item.icon + " " + item.label).trim()
                wrap(lbl, labelP, bw + gap * 0.8f, 1).firstOrNull()?.let { c.drawText(it, x + bw / 2, base + 5f * u, labelP) }
            }
        }
    }

    /** Two sides (before/after, myth/fact): the first card, then "VS", then the second one slides in. */
    private fun compare(c: Canvas, items: List<SItem>, cx: Float, cy: Float, local: Long, a: Float) {
        if (items.size < 2) return
        val cw = min(w * 0.88f, 90f * u)
        val gap = 6f * u
        val bw = (cw - gap) / 2
        val bh = min(bw * 1.1f, 44f * u)
        listOf(items[0], items[1]).forEachIndexed { k, item ->
            val p = StudioMotion.at(local, if (k == 0) 0L else 420L, 420) { StudioMotion.backOut(it, 1.3f) }
            if (p <= 0f) return@forEachIndexed
            val left = cx - cw / 2 + k * (bw + gap)
            val dx = (1 - p) * 8f * u * (if (k == 0) -1 else 1)
            val r = RectF(left + dx, cy - bh / 2, left + bw + dx, cy + bh / 2)
            roundCard(c, r, 3f * u, StudioMotion.clamp(p) * a, if (k == 1) accent else stroke)
            if (item.icon.isNotBlank()) {
                emoji(c, item.icon, r.centerX(), r.top + bh * 0.42f, bh * 0.3f, a * StudioMotion.clamp(p))
            }
            labelP.color = ink
            labelP.alpha = (255 * a * StudioMotion.clamp(p)).toInt()
            labelP.textSize = min(4.4f * u, bw * 0.11f)
            wrap(item.label, labelP, bw * 0.86f, 3).forEachIndexed { li, s ->
                c.drawText(s, r.centerX(), r.top + bh * (if (item.icon.isNotBlank()) 0.66f else 0.42f) + li * labelP.textSize * 1.2f, labelP)
            }
        }
        val pv = StudioMotion.at(local, 260, 360) { StudioMotion.spring(it) }
        if (pv > 0f) {
            val rr = 5.5f * u * pv
            fill.color = accent
            fill.alpha = (255 * a).toInt()
            c.drawCircle(cx, cy, rr, fill)
            headP.textAlign = Paint.Align.CENTER
            headP.color = 0xFFFFFFFF.toInt()
            headP.alpha = (255 * a).toInt()
            headP.textSize = 4.4f * u * pv
            c.drawText("VS", cx, cy + headP.textSize * 0.36f, headP)
        }
    }
}

/** Animated Noto emoji read once from their Lottie files. */
object StudioLottie {
    private val cache = HashMap<String, com.airbnb.lottie.LottieComposition>()

    /** File of emoji [e] in [dir] (may not exist yet). */
    fun file(dir: File, e: String) = File(dir, StudioLiveEmoji.code(e) + ".json")

    /** Marker of an emoji that has no animated version. */
    fun missing(dir: File, e: String) = File(dir, StudioLiveEmoji.code(e) + ".none")

    @Synchronized
    fun composition(dir: File, e: String): com.airbnb.lottie.LottieComposition? {
        val code = StudioLiveEmoji.code(e)
        cache[code]?.let { return it }
        val f = file(dir, e)
        if (!f.exists() || f.length() == 0L) return null
        val comp = runCatching { com.airbnb.lottie.LottieCompositionFactory.fromJsonStringSync(f.readText(), "noto_$code").value }.getOrNull() ?: return null
        cache[code] = comp
        return comp
    }
}

/** Pictures drawn by the AI (SVG), kept as bitmaps for the frames that follow. */
object StudioArt {
    private const val KEEP = 24
    private val cache = LinkedHashMap<String, Bitmap?>(8, 0.75f, true)

    /** The cleaned SVG [svg] as a square bitmap about [side] px wide; null when it cannot be drawn. */
    @Synchronized
    fun get(svg: String, side: Int): Bitmap? {
        val px = ((side + 63) / 64 * 64).coerceIn(64, 1024)
        val key = "$px:$svg"
        if (key in cache) return cache[key]
        val b = try {
            val g = com.caverock.androidsvg.SVG.getFromString(svg)
            g.setDocumentWidth(px.toFloat())
            g.setDocumentHeight(px.toFloat())
            Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { g.renderToCanvas(Canvas(it)) }
        } catch (e: Exception) {
            L.w("studio", "film picture: ${e.message}")
            null
        }
        cache[key] = b
        while (cache.size > KEEP) cache.remove(cache.keys.first())
        return b
    }
}

/** B-roll photos read from disk once and kept for the frames that follow (a few at a time). */
object StudioPhotos {
    private val cache = LinkedHashMap<String, Bitmap>(8, 0.75f, true)

    @Synchronized
    fun get(path: String, maxSide: Int): Bitmap? {
        val key = "$path@$maxSide"
        cache[key]?.let { return it }
        val f = File(path)
        if (!f.exists()) return null
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val b = android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        cache[key] = b
        while (cache.size > 6) cache.remove(cache.keys.first())
        return b
    }
}

/**
 * A stock video clip used as a B-roll "photo": its picture at a time inside the scene. [live] decodes frame by frame
 * (rendering, time only moves forward; a loop or a jump back reopens the decoder); otherwise one still frame is read
 * (the preview on screen). The clip loops when the scene is longer.
 */
class StudioClipPhoto(private val file: File, w0: Int, h0: Int, private val live: Boolean) : java.io.Closeable {
    // the picture is cropped to the frame; the long side is at most 1280 to keep memory low
    private val k = min(1f, 1280f / max(w0, h0))
    private val w = max(2, (w0 * k).toInt() / 2 * 2)
    private val h = max(2, (h0 * k).toInt() / 2 * 2)
    private val lenMs: Long = StudioBroll.clipMs(file)
    private var frames: StudioFrames? = null
    private var lastMs = Long.MAX_VALUE
    private var argb: IntArray? = null
    private var bmp: Bitmap? = null
    private var shown = false
    private var broken = lenMs <= 0

    fun at(localMs: Long): Bitmap? {
        if (broken) return null
        val t = if (lenMs > 0) localMs.mod(lenMs) else 0
        return try {
            if (live) liveAt(t) else stillAt(t)
        } catch (e: Exception) {
            L.w("studio", "clip ${file.name}: ${e.message}")
            broken = true
            close()
            null
        }
    }

    private fun liveAt(t: Long): Bitmap? {
        if (frames == null || t + 50 < lastMs) {
            frames?.close()
            frames = StudioFrames(file, w, h)
            shown = false
        }
        lastMs = t
        val out = argb ?: IntArray(w * h).also { argb = it }
        val b = bmp ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp = it }
        if (frames!!.advance(t * 1000, out, true)) {
            b.setPixels(out, 0, w, 0, 0, w, h)
            shown = true
        }
        return if (shown) b else null
    }

    private fun stillAt(t: Long): Bitmap? {
        if (bmp != null) return bmp
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            val f = r.getFrameAtTime(t * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            val s = min(1f, max(w.toFloat() / f.width, h.toFloat() / f.height))
            bmp = if (s < 1f) Bitmap.createScaledBitmap(f, max(1, (f.width * s).toInt()), max(1, (f.height * s).toInt()), true).also { if (it !== f) f.recycle() } else f
            return bmp
        } finally {
            runCatching { r.release() }
        }
    }

    override fun close() {
        runCatching { frames?.close() }
        frames = null
        lastMs = Long.MAX_VALUE
    }
}

/** Audio: decoding any file Android can read, and encoding the final AAC track. */
object StudioAudio {
    private const val TIMEOUT = 10_000L

    class Pcm(val data: ShortArray, val rate: Int) {
        val ms: Long get() = Studio.durationMs(data.size, rate)
    }

    fun decode(file: File, maxMs: Long = 15 * 60_000L): Pcm = decodeWith(maxMs) { it.setDataSource(file.absolutePath) }

    fun decode(ctx: Context, uri: Uri, maxMs: Long = 15 * 60_000L): Pcm = decodeWith(maxMs) { it.setDataSource(ctx, uri, null) }

    private fun decodeWith(maxMs: Long, open: (MediaExtractor) -> Unit): Pcm {
        val ex = MediaExtractor()
        try {
            open(ex)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: error("no audio track")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            dec.configure(fmt, null, null, 0)
            dec.start()
            val out = ShortBuilder()
            val info = MediaCodec.BufferInfo()
            var inDone = false
            try {
                while (true) {
                    if (!inDone) {
                        val i = dec.dequeueInputBuffer(TIMEOUT)
                        if (i >= 0) {
                            val buf = dec.getInputBuffer(i)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0 || ex.sampleTime > maxMs * 1000) {
                                dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inDone = true
                            } else {
                                dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val o = dec.dequeueOutputBuffer(info, TIMEOUT)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        rate = dec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = dec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    } else if (o >= 0) {
                        if (info.size > 0) {
                            val b = dec.getOutputBuffer(o)!!
                            b.position(info.offset)
                            b.limit(info.offset + info.size)
                            out.add(b.slice().order(ByteOrder.nativeOrder()).asShortBuffer())
                        }
                        dec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            } finally {
                runCatching { dec.stop() }
                dec.release()
            }
            return Pcm(Studio.downmix(out.build(), channels), rate)
        } finally {
            ex.release()
        }
    }

    class Sample(val data: ByteArray, val ptsUs: Long, val flags: Int)

    /** Mono PCM → AAC-LC samples and the track format for the muxer. */
    fun encodeAac(pcm: ShortArray, rate: Int, cancelled: () -> Boolean, progress: (Float) -> Unit): Pair<MediaFormat, List<Sample>> {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        enc.start()
        val out = mutableListOf<Sample>()
        var outFmt: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        var pos = 0
        var inDone = false
        try {
            while (true) {
                if (cancelled()) throw CancellationException()
                if (!inDone) {
                    val i = enc.dequeueInputBuffer(TIMEOUT)
                    if (i >= 0) {
                        val buf = enc.getInputBuffer(i)!!
                        buf.clear()
                        val n = min(buf.capacity() / 2, pcm.size - pos)
                        val pts = pos * 1_000_000L / rate
                        if (n <= 0) {
                            enc.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            buf.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm, pos, n)
                            enc.queueInputBuffer(i, 0, n * 2, pts, 0)
                            pos += n
                            progress(pos.toFloat() / max(1, pcm.size))
                        }
                    }
                }
                val o = enc.dequeueOutputBuffer(info, TIMEOUT)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    outFmt = enc.outputFormat
                } else if (o >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val b = enc.getOutputBuffer(o)!!
                        val bytes = ByteArray(info.size)
                        b.position(info.offset)
                        b.get(bytes)
                        out += Sample(bytes, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                    }
                    enc.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { enc.stop() }
            enc.release()
        }
        return (outFmt ?: error("AAC encoder gave no format")) to out
    }

    /** Growable short array (decoded audio of unknown length). */
    private class ShortBuilder {
        private var a = ShortArray(1 shl 16)
        private var n = 0
        fun add(b: java.nio.ShortBuffer) {
            val k = b.remaining()
            if (n + k > a.size) a = a.copyOf(max(a.size * 2, n + k))
            b.get(a, n, k)
            n += k
        }
        fun build(): ShortArray = a.copyOf(n)
    }
}

/** Renders a [StudioPlan] and a voice track into an MP4 (H.264 + AAC) with the platform encoders. */
object StudioVideo {
    private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
    private const val TIMEOUT = 10_000L

    /** [progress] gets a message with "done/total" (drives the determinate progress bars). */
    fun render(
        plan: StudioPlan, voice: StudioAudio.Pcm, out: File, w: Int, h: Int, fps: Int,
        cancelled: () -> Boolean, background: StudioBg? = null, progress: (String) -> Unit
    ) {
        out.parentFile?.mkdirs()
        progress(t("Звук: кодирование 0/100", "Audio: encoding 0/100"))
        val (audioFmt, audio) = StudioAudio.encodeAac(voice.data, voice.rate, cancelled) { f ->
            progress(t("Звук: кодирование ${(f * 100).toInt()}/100", "Audio: encoding ${(f * 100).toInt()}/100"))
        }
        val frames = Studio.frameCount(plan.totalMs, fps)
        val fmt = MediaFormat.createVideoFormat(MIME, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, Studio.bitrate(w, h, fps))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val enc = MediaCodec.createEncoderByType(MIME)
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        enc.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var ok = false
        var started = false
        var vTrack = -1
        var aTrack = -1
        var aNext = 0
        val info = MediaCodec.BufferInfo()
        val aInfo = MediaCodec.BufferInfo()

        fun writeAudio(untilUs: Long) {
            while (started && aNext < audio.size && audio[aNext].ptsUs <= untilUs) {
                val s = audio[aNext++]
                aInfo.set(0, s.data.size, s.ptsUs, s.flags)
                muxer.writeSampleData(aTrack, ByteBuffer.wrap(s.data), aInfo)
            }
        }

        /** Moves encoded frames to the file; with [end] waits for the end of stream. */
        fun drain(end: Boolean) {
            var idle = 0
            while (true) {
                val o = enc.dequeueOutputBuffer(info, if (end) TIMEOUT else 0)
                when {
                    o == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!end) return
                        if (++idle > 300) error("video encoder stalled")
                    }
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        vTrack = muxer.addTrack(enc.outputFormat)
                        aTrack = muxer.addTrack(audioFmt)
                        muxer.start()
                        started = true
                    }
                    o >= 0 -> {
                        val b = enc.getOutputBuffer(o)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && started) {
                            writeAudio(info.presentationTimeUs)
                            b.position(info.offset)
                            b.limit(info.offset + info.size)
                            muxer.writeSampleData(vTrack, b, info)
                        }
                        enc.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        val video = if (background != null && plan.style == StudioStyle.VIDEO) background.open(w, h) else null
        try {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val painter = StudioPainter(w, h, plan)
            val argb = IntArray(w * h)
            val frameArgb = if (video != null) IntArray(w * h) { 0xFF000000.toInt() } else null
            val videoBmp = if (video != null) Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) else null
            val videoPaint = Paint(Paint.FILTER_BITMAP_FLAG)
            val y = ByteArray(w * h)
            val u = ByteArray(w * h / 4)
            val v = ByteArray(w * h / 4)
            val size = w * h * 3 / 2
            /** Hands one ready frame (YUV planes) to the encoder. */
            fun encode(f: Int, y: ByteArray, u: ByteArray, v: ByteArray) {
                val pts = Studio.frameTimeUs(f, fps)
                var idx: Int
                while (true) {
                    idx = enc.dequeueInputBuffer(TIMEOUT)
                    if (idx >= 0) break
                    drain(false)
                    if (cancelled()) throw CancellationException()
                }
                val img = enc.getInputImage(idx)
                if (img != null) writeImage(img, w, h, y, u, v) else writeNv12(enc.getInputBuffer(idx)!!, w, h, y, u, v)
                enc.queueInputBuffer(idx, 0, size, pts, 0)
                drain(false)
                if (f % 15 == 0 || f == frames - 1) progress(t("Кадры ${f + 1}/$frames", "Frames ${f + 1}/$frames"))
            }
            val workers = if (video == null) Studio.frameWorkers(Runtime.getRuntime().availableProcessors(), w, h, frames) else 1
            if (workers > 1) {
                // graphics only (animation, Shorts…): frames are drawn on several cores while this thread encodes them in order
                FramePipeline.run(plan, w, h, fps, frames, workers, cancelled, ::encode)
            } else for (f in 0 until frames) {
                if (cancelled()) throw CancellationException()
                val pts = Studio.frameTimeUs(f, fps)
                if (video == null && plan.style == StudioStyle.VIDEO) canvas.drawColor(0xFF000000.toInt())
                if (video != null && frameArgb != null && videoBmp != null) {
                    val need = painter.needsVideo(pts / 1000)
                    if (video.advance(pts, frameArgb, need)) videoBmp.setPixels(frameArgb, 0, w, 0, 0, w, h)
                    if (need) {
                        canvas.drawColor(0xFF000000.toInt())
                        painter.drawVideo(canvas, videoBmp, pts / 1000, videoPaint)
                    }
                }
                painter.draw(canvas, pts / 1000)
                bmp.getPixels(argb, 0, w, 0, 0, w, h)
                Studio.argbToYuv420(argb, w, h, y, u, v)
                encode(f, y, u, v)
            }
            while (true) {
                val idx = enc.dequeueInputBuffer(TIMEOUT)
                if (idx >= 0) {
                    enc.queueInputBuffer(idx, 0, 0, Studio.frameTimeUs(frames, fps), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
                drain(false)
            }
            drain(true)
            writeAudio(Long.MAX_VALUE)
            painter.close()
            bmp.recycle()
            ok = true
        } finally {
            video?.let { v -> runCatching { v.close() } }
            runCatching { enc.stop() }
            enc.release()
            if (started) runCatching { muxer.stop() }
            runCatching { muxer.release() }
            if (!ok) out.delete()
        }
    }

    internal fun writeImage(img: Image, w: Int, h: Int, y: ByteArray, u: ByteArray, v: ByteArray) {
        val planes = img.planes
        fun plane(i: Int, src: ByteArray, pw: Int, ph: Int) {
            val p = planes[i]
            val buf = p.buffer
            val rs = p.rowStride
            val ps = p.pixelStride
            for (row in 0 until ph) {
                if (ps == 1) {
                    buf.position(row * rs)
                    buf.put(src, row * pw, pw)
                } else {
                    val base = row * rs
                    val s = row * pw
                    for (col in 0 until pw) buf.put(base + col * ps, src[s + col])
                }
            }
        }
        plane(0, y, w, h)
        plane(1, u, w / 2, h / 2)
        plane(2, v, w / 2, h / 2)
    }

    /** Fallback when the encoder gives no Image: semi-planar NV12, the most common layout. */
    internal fun writeNv12(buf: ByteBuffer, w: Int, h: Int, y: ByteArray, u: ByteArray, v: ByteArray) {
        buf.clear()
        buf.put(y)
        for (i in u.indices) {
            buf.put(u[i])
            buf.put(v[i])
        }
    }

    /** A still frame for the preview on screen; [background] is the speaker's video for the VIDEO style. */
    fun preview(plan: StudioPlan, tMs: Long, w: Int, h: Int, background: StudioBg? = null): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val painter = StudioPainter(w, h, plan)
        painter.live = false
        val at = background?.frameAt(tMs)
        if (plan.style == StudioStyle.VIDEO) c.drawColor(0xFF000000.toInt())
        if (at != null && painter.needsVideo(tMs)) {
            c.drawColor(0xFF000000.toInt())
            val r = android.media.MediaMetadataRetriever()
            try {
                r.setDataSource(at.first.absolutePath)
                r.getFrameAtTime(at.second * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { f ->
                    val crop = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    val s = max(w.toFloat() / f.width, h.toFloat() / f.height)
                    val sw = w / s
                    val sh = h / s
                    val src = android.graphics.Rect(((f.width - sw) / 2).toInt(), ((f.height - sh) / 2).toInt(), ((f.width + sw) / 2).toInt(), ((f.height + sh) / 2).toInt())
                    Canvas(crop).drawBitmap(f, src, android.graphics.Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
                    f.recycle()
                    painter.drawVideo(c, crop, tMs, Paint(Paint.FILTER_BITMAP_FLAG))
                    crop.recycle()
                }
            } catch (e: Exception) {
                L.w("studio", "preview frame: ${e.message}")
            } finally {
                runCatching { r.release() }
            }
        }
        painter.draw(c, tMs)
        return bmp
    }
}

/** Something that fills [out] with the background picture for an output time (frames of one video, clips, cut video). */
interface StudioFrameSource : java.io.Closeable {
    /** Moves to [tUs]; with [need] the picture goes into [out]. Returns true when [out] changed. */
    fun advance(tUs: Long, out: IntArray, need: Boolean): Boolean
}

/**
 * Background of a VIDEO-style video: the speaker's own video (optionally with pauses cut out, [cuts]),
 * or background [clips] that play one after another and repeat for the whole voice-over.
 */
class StudioBg(
    val talking: File?, val cuts: List<Span>?, val clips: List<Pair<File, Long>>,
    /** Cuts task: YouTube clips on their scenes, with their files by clip id. */
    val slots: List<ClipSlot> = emptyList(), val slotFiles: Map<String, File> = emptyMap()
) {
    val empty: Boolean get() = talking == null && clips.isEmpty() && slots.isEmpty()

    /** File and time inside it for output time [tMs] (for the preview). */
    fun frameAt(tMs: Long): Pair<File, Long>? {
        talking?.let { return it to Studio.sourceTime(tMs, cuts) }
        if (slots.isNotEmpty()) {
            val s = slots.getOrNull(StudioCuts.slotAt(slots, tMs)) ?: return null
            return slotFiles[s.id]?.let { it to StudioCuts.fileTime(s, tMs) }
        }
        if (clips.isEmpty()) return null
        val (i, local) = Studio.clipAt(tMs, clips.map { it.second })
        return clips[i].first to local
    }

    fun open(w: Int, h: Int): StudioFrameSource? = when {
        talking != null -> {
            val f = StudioFrames(talking, w, h)
            if (cuts.isNullOrEmpty()) f else object : StudioFrameSource {
                override fun advance(tUs: Long, out: IntArray, need: Boolean) = f.advance(Studio.sourceTime(tUs / 1000, cuts) * 1000, out, need)
                override fun close() = f.close()
            }
        }
        slots.isNotEmpty() -> StudioSlotFrames(slots, slotFiles, w, h)
        clips.isNotEmpty() -> StudioClipFrames(clips, w, h)
        else -> null
    }
}

/**
 * Cuts task: the clip of the scene playing now. Between clips (graphic scenes) the last frame stays;
 * a new decoder opens when another clip starts or the same one starts again.
 */
class StudioSlotFrames(
    private val slots: List<ClipSlot>, private val files: Map<String, File>, private val w: Int, private val h: Int
) : StudioFrameSource {
    private var cur: StudioFrames? = null
    private var curId = ""
    private var lastUs = Long.MAX_VALUE
    private val broken = HashSet<String>()

    override fun advance(tUs: Long, out: IntArray, need: Boolean): Boolean {
        val s = slots.getOrNull(StudioCuts.slotAt(slots, tUs / 1000)) ?: return false
        if (s.id in broken) return false
        val f = files[s.id] ?: return false
        val local = StudioCuts.fileTime(s, tUs / 1000) * 1000
        if (s.id != curId || cur == null || local + 50_000 < lastUs) {
            cur?.close()
            cur = null
            curId = s.id
            cur = try {
                StudioFrames(f, w, h)
            } catch (e: Exception) {
                L.w("studio", "clip ${s.id}: ${e.message}")
                broken += s.id
                null
            }
        }
        lastUs = local
        return cur?.advance(local, out, need) ?: false
    }

    override fun close() {
        cur?.close()
        cur = null
    }
}

/** Background clips in a loop: a new decoder opens when the next clip (or the next round) starts. */
class StudioClipFrames(private val clips: List<Pair<File, Long>>, private val w: Int, private val h: Int) : StudioFrameSource {
    private var cur: StudioFrames? = null
    private var curIdx = -1
    private var lastLocal = Long.MAX_VALUE

    override fun advance(tUs: Long, out: IntArray, need: Boolean): Boolean {
        val (i, localMs) = Studio.clipAt(tUs / 1000, clips.map { it.second })
        val local = localMs * 1000
        if (i != curIdx || local < lastLocal && cur != null && local + 50_000 < lastLocal) {
            cur?.close()
            cur = StudioFrames(clips[i].first, w, h)
            curIdx = i
        }
        lastLocal = local
        return cur?.advance(local, out, need) ?: false
    }

    override fun close() {
        cur?.close()
        cur = null
    }
}

/**
 * Frames of the speaker's video, decoded in order and centre-cropped to the output size
 * (rotation of phone videos is taken into account). Pixels are converted only when they are shown.
 */
class StudioFrames(private val file: File, private val w: Int, private val h: Int) : StudioFrameSource {
    private val ex = MediaExtractor()
    // fallback for decoders that give no YUV image: slower frame-by-frame reading through MediaMetadataRetriever
    private var retriever: android.media.MediaMetadataRetriever? = null
    private var useRetriever = false
    private var lastFetchUs = Long.MIN_VALUE
    private var scratch: Bitmap? = null
    private val dec: MediaCodec
    private val rotation: Int
    private val info = MediaCodec.BufferInfo()
    private var inEos = false
    private var outEos = false
    private var pendIdx = -1
    private var pendPts = 0L
    private var shown = false
    private var yA = ByteArray(0)
    private var uA = ByteArray(0)
    private var vA = ByteArray(0)
    private var axes: Pair<IntArray, IntArray>? = null
    private var axesKey = ""

    init {
        ex.setDataSource(file.absolutePath)
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            ?: throw IllegalStateException(t("В файле нет видео", "The file has no video"))
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        rotation = (if (fmt.containsKey(MediaFormat.KEY_ROTATION)) fmt.getInteger(MediaFormat.KEY_ROTATION) else retrieverRotation(file)).let { ((it % 360) + 360) % 360 }
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        dec.configure(fmt, null, null, 0)
        dec.start()
    }

    private fun retrieverRotation(file: File): Int {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } catch (e: Exception) {
            0
        } finally {
            runCatching { r.release() }
        }
    }

    /** Dequeues the next decoded frame into pendIdx; false at the end of the video. */
    private fun next(): Boolean {
        var idle = 0
        while (true) {
            if (!inEos) {
                val i = dec.dequeueInputBuffer(2000)
                if (i >= 0) {
                    val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inEos = true
                    } else {
                        dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val o = dec.dequeueOutputBuffer(info, 5000)
            if (o >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    dec.releaseOutputBuffer(o, false)
                    outEos = true
                    return false
                }
                pendIdx = o
                pendPts = info.presentationTimeUs
                return true
            }
            if (o == MediaCodec.INFO_TRY_AGAIN_LATER && ++idle > 400) {
                outEos = true
                return false
            }
        }
    }

    /**
     * Moves to the last frame at or before [tUs]; with [need] its pixels go into [out]
     * (after the video ends, the last shown frame stays). Returns true when [out] changed.
     */
    override fun advance(tUs: Long, out: IntArray, need: Boolean): Boolean {
        if (useRetriever) return need && fallback(tUs, out)
        var cand = -1
        while (!outEos) {
            if (pendIdx < 0 && !next()) break
            if (pendPts <= tUs) {
                if (cand >= 0) dec.releaseOutputBuffer(cand, false)
                cand = pendIdx
                pendIdx = -1
            } else break
        }
        if (cand < 0) {
            // the first frame may start a few ms after zero: show it instead of black
            if (need && !shown && pendIdx >= 0) dec.getOutputImage(pendIdx)?.let { convert(it, out); shown = true; return true }
            return false
        }
        var changed = false
        if (need) {
            val img = dec.getOutputImage(cand)
            if (img == null) {
                L.w("studio", "decoder gives no image, falling back to MediaMetadataRetriever")
                dec.releaseOutputBuffer(cand, false)
                useRetriever = true
                return fallback(tUs, out)
            }
            convert(img, out)
            shown = true
            changed = true
        }
        dec.releaseOutputBuffer(cand, false)
        return changed
    }

    /** About 15 new pictures per second from the retriever (each one is a separate seek). */
    private fun fallback(tUs: Long, out: IntArray): Boolean {
        if (lastFetchUs != Long.MIN_VALUE && tUs - lastFetchUs < 66_000) return false
        lastFetchUs = tUs
        val r = retriever ?: android.media.MediaMetadataRetriever().also {
            it.setDataSource(file.absolutePath)
            retriever = it
        }
        val f = r.getFrameAtTime(tUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST) ?: return false
        val bmp = scratch ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { scratch = it }
        val s = max(w.toFloat() / f.width, h.toFloat() / f.height)
        val sw = w / s
        val sh = h / s
        val src = android.graphics.Rect(((f.width - sw) / 2).toInt(), ((f.height - sh) / 2).toInt(), ((f.width + sw) / 2).toInt(), ((f.height + sh) / 2).toInt())
        Canvas(bmp).drawBitmap(f, src, android.graphics.Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        f.recycle()
        bmp.getPixels(out, 0, w, 0, 0, w, h)
        shown = true
        return true
    }

    private fun copy(p: Image.Plane, old: ByteArray): ByteArray {
        val b = p.buffer.duplicate()
        b.rewind()
        val arr = if (old.size == b.remaining()) old else ByteArray(b.remaining())
        b.get(arr)
        return arr
    }

    private fun convert(img: Image, out: IntArray) {
        val crop = img.cropRect
        val rw = crop.width()
        val rh = crop.height()
        val (dw, dh) = Studio.displaySize(rw, rh, rotation)
        val key = "$rw:$rh:$rotation"
        if (key != axesKey) {
            axes = Studio.cropAxes(w, h, dw, dh)
            axesKey = key
        }
        val (xs, ys) = axes!!
        val pl = img.planes
        yA = copy(pl[0], yA)
        uA = copy(pl[1], uA)
        vA = copy(pl[2], vA)
        val rsY = pl[0].rowStride
        val psY = pl[0].pixelStride
        val rsU = pl[1].rowStride
        val psU = pl[1].pixelStride
        val rsV = pl[2].rowStride
        val psV = pl[2].pixelStride
        val ox = crop.left
        val oy = crop.top
        for (y in 0 until h) {
            val v = ys[y]
            val row = y * w
            for (x in 0 until w) {
                val u = xs[x]
                val rx = Studio.rawX(u, v, rotation, rw) + ox
                val ry = Studio.rawY(u, v, rotation, rh) + oy
                val yy = yA.getOrElse(ry * rsY + rx * psY) { 16 }.toInt() and 0xFF
                val cu = uA.getOrElse((ry / 2) * rsU + (rx / 2) * psU) { -128 }.toInt() and 0xFF
                val cv = vA.getOrElse((ry / 2) * rsV + (rx / 2) * psV) { -128 }.toInt() and 0xFF
                out[row + x] = Studio.yuvToArgb(yy, cu, cv)
            }
        }
    }

    override fun close() {
        retriever?.let { r -> runCatching { r.release() } }
        scratch?.recycle()
        if (pendIdx >= 0) runCatching { dec.releaseOutputBuffer(pendIdx, false) }
        runCatching { dec.stop() }
        dec.release()
        ex.release()
    }
}

/** Microphone recording into memory (16-bit mono PCM). */
class StudioRecorder(private val onLevel: (Float, Long) -> Unit) {
    val rate = 44_100
    @Volatile private var running = false
    private var thread: Thread? = null
    private val chunks = mutableListOf<ShortArray>()
    private var samples = 0

    @Volatile var failure: Throwable? = null
        private set

    val recording: Boolean get() = running

    @android.annotation.SuppressLint("MissingPermission")
    fun start() {
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, rate) * 2)
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            throw IllegalStateException(t("Микрофон занят другим приложением", "The microphone is busy"))
        }
        synchronized(chunks) {
            chunks.clear()
            samples = 0
        }
        running = true
        rec.startRecording()
        thread = Thread {
            val buf = ShortArray(rate / 10)
            var last = 0L
            try {
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    synchronized(chunks) {
                        chunks += buf.copyOf(n)
                        samples += n
                    }
                    val now = System.currentTimeMillis()
                    if (now - last > 80) {
                        last = now
                        val lvl = Studio.frameRms(buf.copyOf(n), rate, 100).maxOrNull() ?: 0f
                        val ms = Studio.durationMs(samples, rate)
                        Lumen.ui { onLevel(lvl, ms) }
                    }
                    if (samples > rate * 60 * MAX_MIN) running = false
                }
            } catch (t: Throwable) {
                failure = t
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }.apply { name = "studio-mic"; start() }
    }

    /** Stops and returns the take. */
    fun stop(): ShortArray {
        running = false
        thread?.join(2000)
        thread = null
        return synchronized(chunks) {
            val out = ShortArray(samples)
            var p = 0
            for (c in chunks) {
                c.copyInto(out, p)
                p += c.size
            }
            out
        }
    }

    companion object {
        const val MAX_MIN = 10
    }
}

/** When to stop asking the phone's recogniser and go to the AI transcription (or beats) at once. Pure, tested. */
object RecogGiveUp {
    /** Errors that mean the online recogniser cannot do this language or this app at all. */
    private val HARD = setOf(9, 12, 13) // INSUFFICIENT_PERMISSIONS, LANGUAGE_NOT_SUPPORTED, LANGUAGE_UNAVAILABLE
    /** Silence-like results: not a failure of the recogniser. */
    private val SILENT = setOf(6, 7) // SPEECH_TIMEOUT, NO_MATCH

    /** Next count of failures in a row (silence resets nothing, a text resets to 0). */
    fun fails(prev: Int, gotText: Boolean, error: Int): Int = when {
        gotText -> 0
        error in SILENT -> prev
        else -> prev + 1
    }

    /**
     * True: stop the rest of the pieces. Online "language unavailable" (13) for the first piece, or 3 failures in a row
     * online with nothing recognised yet — the AI transcription does the whole take better than 30 failing pieces.
     */
    fun stop(local: Boolean, error: Int, failsInRow: Int, recognised: Int): Boolean =
        !local && ((error in HARD && recognised == 0) || (failsInRow >= 3 && recognised == 0))
}

/**
 * Speech recognition of a recorded take, piece by piece (Android 13+: the recogniser reads audio from a pipe).
 * Prefers the on-device recogniser. All callbacks come on the main thread.
 */
object StudioRecognizer {
    const val RATE = 16_000
    private const val PIPE_BLOCK = 32 * 1024

    fun available(ctx: Context): Boolean = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isRecognitionAvailable(ctx)

    fun recognize(
        ctx: Context, pcm: ShortArray, rate: Int, pieces: List<Span>, lang: String,
        progress: (Int, Int) -> Unit, cancelled: () -> Boolean, status: (String) -> Unit = {},
        done: (List<Pair<Span, String>>) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < 33) {
            done(emptyList())
            return
        }
        val main = Handler(Looper.getMainLooper())
        val results = mutableListOf<Pair<Span, String>>()
        // the on-device recogniser often lacks the language pack: after its first failure the online one is used
        var onDevice = runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) }.getOrDefault(false)
        // the pack is downloaded at most once per [StudioSpeechPack.AGAIN_MS]: if the phone still says
        // "language unavailable" after that, the online recogniser is used instead of downloading again
        var downloadTried = !StudioSpeechPack.mayDownload(Lumen.prefs.getLong(StudioSpeechPack.key(lang), 0), System.currentTimeMillis())
        var tag = lang
        var failsInRow = 0
        fun langIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
        fun next(i: Int, retry: Boolean = false) {
            if (i >= pieces.size || cancelled()) {
                done(results)
                return
            }
            if (!retry) progress(i, pieces.size)
            val piece = pieces[i]
            val from = (piece.startMs * rate / 1000).toInt().coerceIn(0, pcm.size)
            val to = (piece.endMs * rate / 1000).toInt().coerceIn(from, pcm.size)
            // a little silence around the piece helps the recogniser to start and stop
            val slice = Studio.silence(300, RATE) + Studio.resample(pcm.copyOfRange(from, to), rate, RATE) + Studio.silence(600, RATE)
            val local = onDevice
            val sr = if (local) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) else SpeechRecognizer.createSpeechRecognizer(ctx)
            val pipe = ParcelFileDescriptor.createPipe()
            var finished = false
            fun finish(text: String?, error: Int = 0) {
                if (finished) return
                finished = true
                runCatching { sr.destroy() }
                runCatching { pipe[0].close() }
                if (!text.isNullOrBlank()) results += piece to text
                L.i("studio", "recognised piece ${i + 1}/${pieces.size}: ${text?.length ?: -1} chars")
                // error 13: the language is known but its pack is not on the phone: download it once, then retry
                if (text.isNullOrBlank() && !downloadTried && (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                        (local && error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED))) {
                    downloadTried = true
                    Lumen.prefs.edit().putLong(StudioSpeechPack.key(lang), System.currentTimeMillis()).apply()
                    status(t("Загрузка языкового пакета для распознавания ($lang)…", "Downloading the speech pack ($lang)…"))
                    main.post {
                        downloadPack(ctx, langIntent(), main, cancelled) { ok ->
                            L.w("studio", "speech pack $lang: ${if (ok) "ready" else "not ready, online recogniser"}")
                            onDevice = ok
                            next(i, retry = true)
                        }
                    }
                    return
                }
                // "no match" and "speech timeout" mean silence; any other on-device failure: retry online
                val retryOnline = local && text.isNullOrBlank() && error != SpeechRecognizer.ERROR_NO_MATCH &&
                    error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT && SpeechRecognizer.isRecognitionAvailable(ctx)
                if (retryOnline) onDevice = false
                failsInRow = RecogGiveUp.fails(failsInRow, !text.isNullOrBlank(), error)
                if (!retryOnline && RecogGiveUp.stop(local, error, failsInRow, results.size)) {
                    L.w("studio", "recogniser gives up after piece ${i + 1} (error $error, $failsInRow in a row): AI transcription or beats")
                    status(t("Распознавание телефоном недоступно — дальше расшифровка через AI или по ритму", "The phone cannot recognise this — AI transcription or beats next"))
                    main.post { done(results) }
                    return
                }
                main.post { if (retryOnline) next(i, retry = true) else next(i + 1) }
            }
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: android.os.Bundle?) =
                    finish(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
                override fun onError(error: Int) {
                    L.w("studio", "recogniser error $error on piece ${i + 1} (on device: $local)")
                    finish(null, error)
                }
                override fun onReadyForSpeech(params: android.os.Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: android.os.Bundle?) {}
                override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
            })
            val intent = langIntent()
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
            try {
                sr.startListening(intent)
            } catch (e: Exception) {
                L.w("studio", "recogniser start: ${e.message}")
                runCatching { pipe[1].close() }
                finish(null, -1)
                return
            }
            Thread {
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { os ->
                        val bytes = ByteBuffer.allocate(slice.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                        bytes.asShortBuffer().put(slice)
                        val all = bytes.array()
                        // in small blocks: once the recogniser is done (result or error) the rest is not needed
                        var off = 0
                        while (off < all.size && !finished) {
                            val n = minOf(PIPE_BLOCK, all.size - off)
                            os.write(all, off, n)
                            off += n
                        }
                    }
                } catch (e: Exception) {
                    // EPIPE: the recogniser closed its end (it finished or failed); only worth a note otherwise
                    if (finished || e.message?.contains("EPIPE") == true) L.d("studio", "pipe closed: ${e.message}")
                    else L.w("studio", "pipe: ${e.message}")
                }
            }.start()
            main.postDelayed({ finish(null, -2) }, 15_000 + piece.ms * 2)
        }
        if (!onDevice) return next(0)
        // ask the phone which packs it has: the exact installed tag (ru-RU vs ru) avoids a false "unavailable"
        support(ctx, langIntent(), main) { installed, supported ->
            val pick = StudioSpeechPack.pick(lang, installed, supported)
            L.i("studio", "speech packs: installed=${installed.take(8)} pick=$pick")
            if (pick != null) {
                tag = pick.first
                // installed: nothing to download, also not on a later "unavailable"
                if (pick.second) downloadTried = true
            }
            next(0)
        }
    }

    /** Installed and supported on-device languages (Android 13+); empty lists when the phone can't tell (3 s). */
    @androidx.annotation.RequiresApi(33)
    private fun support(ctx: Context, intent: Intent, main: Handler, done: (List<String>, List<String>) -> Unit) {
        var over = false
        val sr = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) }.getOrNull()
        fun end(a: List<String>, b: List<String>) {
            if (over) return
            over = true
            runCatching { sr?.destroy() }
            done(a, b)
        }
        if (sr == null) return end(emptyList(), emptyList())
        try {
            sr.checkRecognitionSupport(intent, ctx.mainExecutor, object : android.speech.RecognitionSupportCallback {
                override fun onSupportResult(r: android.speech.RecognitionSupport) =
                    end(r.installedOnDeviceLanguages, r.supportedOnDeviceLanguages + r.pendingOnDeviceLanguages)
                override fun onError(error: Int) {
                    L.w("studio", "speech support error $error")
                    end(emptyList(), emptyList())
                }
            })
        } catch (e: Exception) {
            L.w("studio", "speech support: ${e.message}")
            return end(emptyList(), emptyList())
        }
        main.postDelayed({ end(emptyList(), emptyList()) }, 3000)
    }

    /**
     * Asks the on-device recogniser to download the language pack of [intent]. On Android 14+ waits for it
     * (up to 2 minutes); [done] gets true when the pack is ready. Android 13 only starts the download.
     */
    private fun downloadPack(ctx: Context, intent: Intent, main: Handler, cancelled: () -> Boolean, done: (Boolean) -> Unit) {
        val sr = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) }.getOrNull() ?: return done(false)
        var over = false
        fun end(ok: Boolean) {
            if (over) return
            over = true
            runCatching { sr.destroy() }
            done(ok)
        }
        if (Build.VERSION.SDK_INT < 34) {
            runCatching { sr.triggerModelDownload(intent) }.onFailure { L.w("studio", "pack download: ${it.message}") }
            return end(false)
        }
        try {
            sr.triggerModelDownload(intent, ctx.mainExecutor, object : android.speech.ModelDownloadListener {
                override fun onProgress(completedPercent: Int) {}
                override fun onSuccess() = end(true)
                override fun onScheduled() = end(false) // e.g. waits for Wi-Fi
                override fun onError(error: Int) {
                    L.w("studio", "pack download error $error")
                    end(false)
                }
            })
        } catch (e: Exception) {
            L.w("studio", "pack download: ${e.message}")
            return end(false)
        }
        val started = System.currentTimeMillis()
        fun watch() {
            if (over) return
            if (cancelled() || System.currentTimeMillis() - started > 120_000) return end(false)
            main.postDelayed({ watch() }, 500)
        }
        watch()
    }
}

/**
 * Draws the frames of a graphics-only video on [workers] threads (each with its own painter; frame f goes to
 * worker f % workers) and gives them to [encode] in order on the calling thread. Every worker keeps two
 * YUV buffers, so memory stays bounded and the encoder never waits long.
 */
object FramePipeline {
    private class Yuv(val y: ByteArray, val u: ByteArray, val v: ByteArray)

    fun run(
        plan: StudioPlan, w: Int, h: Int, fps: Int, frames: Int, workers: Int, cancelled: () -> Boolean,
        encode: (Int, ByteArray, ByteArray, ByteArray) -> Unit
    ) {
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val ready = Array(workers) { java.util.concurrent.ArrayBlockingQueue<Any>(3) }
        val free = Array(workers) {
            java.util.concurrent.ArrayBlockingQueue<Yuv>(2).apply { repeat(2) { add(Yuv(ByteArray(w * h), ByteArray(w * h / 4), ByteArray(w * h / 4))) } }
        }
        val ms = java.util.concurrent.TimeUnit.MILLISECONDS
        val threads = (0 until workers).map { k ->
            Thread {
                try {
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    val painter = StudioPainter(w, h, plan)
                    val argb = IntArray(w * h)
                    var f = k
                    while (f < frames && !stop.get()) {
                        val pts = Studio.frameTimeUs(f, fps)
                        if (plan.style == StudioStyle.VIDEO) canvas.drawColor(0xFF000000.toInt())
                        painter.draw(canvas, pts / 1000)
                        bmp.getPixels(argb, 0, w, 0, 0, w, h)
                        var buf: Yuv? = null
                        while (buf == null && !stop.get()) buf = free[k].poll(200, ms)
                        if (buf == null) break
                        Studio.argbToYuv420(argb, w, h, buf.y, buf.u, buf.v)
                        while (!stop.get() && !ready[k].offer(buf, 200, ms)) Unit
                        f += workers
                    }
                    painter.close()
                    bmp.recycle()
                } catch (e: Throwable) {
                    while (!stop.get() && !ready[k].offer(e, 200, ms)) Unit
                }
            }.apply { name = "studio-frames-$k"; isDaemon = true; start() }
        }
        try {
            for (f in 0 until frames) {
                val k = f % workers
                var item: Any? = null
                while (item == null) {
                    if (cancelled()) throw CancellationException()
                    item = ready[k].poll(200, ms)
                    if (item == null && !threads[k].isAlive && ready[k].isEmpty()) error("frame worker stopped")
                }
                if (item is Throwable) throw item
                val buf = item as Yuv
                encode(f, buf.y, buf.u, buf.v)
                free[k].offer(buf)
            }
        } finally {
            stop.set(true)
            threads.forEach { runCatching { it.join(2000) } }
        }
    }
}
