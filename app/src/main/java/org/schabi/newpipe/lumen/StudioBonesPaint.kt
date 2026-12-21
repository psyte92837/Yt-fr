/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.openbone.runtime.DrawItem
import com.openbone.runtime.OpenBoneInstance
import com.openbone.runtime.data.DocumentLoader
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A skeleton animation ready to be drawn: the document and its pictures, shared by the threads that draw the frames. */
class BonesShow(film: BonesFilm, val scenes: List<BoneScene>, val portrait: Boolean, private val open: (String) -> Bitmap?) {
    val doc by lazy { DocumentLoader.load(film.doc.toByteArray()) }
    private val bitmaps = HashMap<String, Bitmap?>()

    /** The picture [id] of the document; loaded once. */
    fun bitmap(id: String): Bitmap? = synchronized(bitmaps) { bitmaps.getOrPut(id) { if (id == DrawItem.PARTICLE_DOT_TEXTURE) dot() else open(id) } }

    private fun dot(): Bitmap {
        val n = DrawItem.PARTICLE_DOT_SIZE
        val px = IntArray(n * n) { i ->
            val r = hypot((i % n + 0.5) / n * 2 - 1, (i / n + 0.5) / n * 2 - 1)
            Color.argb((DrawItem.particleDotAlpha(r) * 255).roundToInt(), 255, 255, 255)
        }
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }

    companion object {
        const val DIR = "lumen_bones"

        /** Pictures of the stage: the parts taken from a pack file ([BonesArt]) in place of the built-in ones. */
        fun pictures(ctx: android.content.Context): (String) -> Bitmap? {
            val am = ctx.applicationContext.assets
            val own = BonesArt.files(ctx)
            return { id ->
                when (val name = StudioBonesPack.pick(id, own.keys)) {
                    null -> runCatching { am.open("$DIR/$id.webp").use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull()
                    "" -> null
                    else -> own[name]?.let { BonesArt.decode(name, it) }
                }
            }
        }

        fun stage(ctx: android.content.Context): org.json.JSONObject =
            org.json.JSONObject(ctx.assets.open("$DIR/stage.json").bufferedReader().use { it.readText() })
    }
}

/**
 * Draws a [BonesShow]. The OpenBone runtime poses the skeleton, this class only paints its draw list on a Canvas: pictures are
 * drawn as whole quads (two triangles leave a seam on translucent pictures). Physics and particles depend on the frames before,
 * so the skeleton goes through every 1/30 s up to the asked moment, whichever frames are painted.
 */
class BonesPainter(private val w: Int, private val h: Int, private val show: BonesShow, private val plan: StudioPlan) {
    private companion object {
        const val FPS = 30
    }

    private var body: OpenBoneInstance? = null
    private var at = -1

    private val paint = Paint()
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val screen = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val multiply = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
    private val view = Matrix()
    private val quad = Matrix()
    private val src = FloatArray(6)
    private val dst = FloatArray(6)
    private val path = Path()
    private var verts = FloatArray(0)
    private var texs = FloatArray(0)
    private var colors = IntArray(0)
    private var index = ShortArray(0)

    private val u = min(w, h) / 100f
    private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val emojiP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        // the artboard fills the frame; the skeleton looks up, the canvas down
        val (bw, bh, ox, oy) = StudioBonesRig.board(show.portrait).toList()
        val s = max(w.toFloat() / bw, h.toFloat() / bh)
        view.setScale(s, -s)
        view.postTranslate((w - bw * s) / 2 + ox * s, (h - bh * s) / 2 + oy * s)
    }

    private fun pose(tMs: Long): OpenBoneInstance {
        val frame = (tMs * FPS / 1000.0).roundToInt()
        var b = body
        if (b == null || frame < at) {
            b = OpenBoneInstance(show.doc, null)
            b.play(StudioBonesRig.ANIM, false)
            b.advance(0.0)
            body = b
            at = 0
        }
        while (at < frame) {
            b.advance(1.0 / FPS)
            at++
        }
        return b
    }

    fun draw(c: Canvas, tMs: Long) {
        c.drawColor(0xFF070B24.toInt())
        val items = pose(tMs).drawList()
        c.save()
        c.concat(view)
        for (it in items) item(c, it)
        c.restore()
        val i = Studio.sceneAt(plan.times, tMs)
        if (i >= 0) {
            show.scenes.getOrNull(plan.times[i].scene)?.card?.let { card(c, it, plan.times[i], tMs) }
            if (plan.subs) subtitles(c, i, tMs)
        }
        // from black and to black
        val dark = max(1 - tMs / 450f, 1 - (plan.totalMs - tMs) / 350f)
        if (dark > 0) {
            fill.shader = null
            fill.color = Color.argb((255 * dark.coerceIn(0f, 1f)).toInt(), 3, 5, 26)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fill)
        }
    }

    private fun argb(a: DoubleArray, i: Int = 0): Int =
        Color.argb((a[i + 3] * 255).roundToInt().coerceIn(0, 255), (a[i] * 255).roundToInt().coerceIn(0, 255), (a[i + 1] * 255).roundToInt().coerceIn(0, 255), (a[i + 2] * 255).roundToInt().coerceIn(0, 255))

    private fun item(c: Canvas, it: DrawItem) {
        paint.reset()
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
        paint.xfermode = when (it.blend) {
            "additive" -> add
            "screen" -> screen
            "multiply" -> multiply
            else -> null
        }
        val bmp = it.texture?.let { t -> show.bitmap(t.id) }
        val own = it.colors
        if (own == null) {
            if (it.color[3] <= 0.002) return
            if (it.attachment.type == "shape") {
                paint.color = argb(it.color)
                path.reset()
                for (k in 0 until it.vertices.size / 2) {
                    val x = it.vertices[k * 2].toFloat()
                    val y = it.vertices[k * 2 + 1].toFloat()
                    if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                c.drawPath(path, paint)
                return
            }
            if (bmp == null) return
            paint.alpha = (it.color[3] * 255).roundToInt().coerceIn(0, 255)
            if (it.color[0] < 0.999 || it.color[1] < 0.999 || it.color[2] < 0.999) {
                paint.colorFilter = ColorMatrixColorFilter(floatArrayOf(
                    it.color[0].toFloat(), 0f, 0f, 0f, 0f, 0f, it.color[1].toFloat(), 0f, 0f, 0f, 0f, 0f, it.color[2].toFloat(), 0f, 0f, 0f, 0f, 0f, 1f, 0f))
            }
            if (it.attachment.type == "region") {
                // corners: top left, top right, bottom right, bottom left
                val v = it.vertices
                src[2] = bmp.width.toFloat()
                src[5] = bmp.height.toFloat()
                for ((k, p) in intArrayOf(0, 1, 3).withIndex()) {
                    dst[k * 2] = v[p * 2].toFloat()
                    dst[k * 2 + 1] = v[p * 2 + 1].toFloat()
                }
                if (quad.setPolyToPoly(src, 0, dst, 0, 3)) c.drawBitmap(bmp, quad, paint)
                return
            }
        }
        if (bmp == null && (it.texture != null || it.particleLook == null)) return
        val n = it.vertices.size / 2
        if (n == 0) return
        if (verts.size < n * 2) {
            verts = FloatArray(n * 2)
            texs = FloatArray(n * 2)
            colors = IntArray(n)
        }
        if (index.size < it.indices.size) index = ShortArray(it.indices.size)
        for (k in 0 until n * 2) verts[k] = it.vertices[k].toFloat()
        for (k in it.indices.indices) index[k] = it.indices[k].toShort()
        if (bmp != null) {
            paint.shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            for (k in 0 until n) {
                texs[k * 2] = it.uvs[k * 2].toFloat() * bmp.width
                texs[k * 2 + 1] = it.uvs[k * 2 + 1].toFloat() * bmp.height
            }
        }
        if (own != null) for (k in 0 until n) colors[k] = argb(own, k * 4)
        c.drawVertices(Canvas.VertexMode.TRIANGLES, n * 2, verts, 0, if (bmp != null) texs else null, 0, if (own != null) colors else null, 0, index, 0, it.indices.size, paint)
    }

    // ---- what is written over the picture ----

    private fun lines(s: String, maxW: Float): List<String> {
        val out = mutableListOf<String>()
        for (word in s.split(' ')) {
            val next = if (out.isEmpty()) word else out.last() + " " + word
            if (out.isEmpty() || textP.measureText(next) > maxW) out += word else out[out.lastIndex] = next
        }
        return out
    }

    private fun card(c: Canvas, card: BoneCard, st: SceneTime, tMs: Long) {
        val k = Studio.appear(tMs, st.startMs + 200, 320) * (1 - Studio.appear(tMs, st.endMs - 180, 180))
        if (k <= 0) return
        val cx = if (show.portrait) w / 2f else w * 0.73f
        val cy = if (show.portrait) h * 0.2f else h * 0.36f
        val maxW = if (show.portrait) w * 0.72f else w * 0.3f
        val icon = card.icon.isNotEmpty()
        textP.textSize = 7.2f * u
        textP.textAlign = Paint.Align.CENTER
        textP.style = Paint.Style.FILL
        val ls = if (card.text.isEmpty()) emptyList() else lines(card.text, maxW)
        // one long word is made smaller rather than cut
        ls.maxOfOrNull { textP.measureText(it) }?.let { if (it > maxW) textP.textSize *= maxW / it }
        val lh = textP.textSize * 1.2f
        val iconH = if (icon) 17f * u else 0f
        val bw = max(ls.maxOfOrNull { textP.measureText(it) } ?: 0f, iconH) + 9f * u
        val bh = iconH + ls.size * lh + 7f * u
        c.save()
        c.translate(cx, cy + (1 - k) * 5f * u)
        val s = 0.86f + 0.14f * k
        c.scale(s, s)
        fill.shader = null
        fill.color = Color.argb((60 * k).toInt(), 0, 0, 30)
        c.drawRoundRect(RectF(-bw / 2, -bh / 2 + u, bw / 2, bh / 2 + 1.4f * u), 5f * u, 5f * u, fill)
        fill.color = Color.argb((242 * k).toInt(), 255, 255, 255)
        c.drawRoundRect(RectF(-bw / 2, -bh / 2, bw / 2, bh / 2), 5f * u, 5f * u, fill)
        var y = -bh / 2 + 3.5f * u
        if (icon) {
            emojiP.textSize = 13f * u
            emojiP.alpha = (255 * k).toInt()
            c.drawText(card.icon, 0f, y + 13f * u, emojiP)
            y += iconH
        }
        textP.color = Color.argb((255 * k).toInt(), 24, 30, 74)
        for (l in ls) {
            c.drawText(l, 0f, y + lh * 0.8f, textP)
            y += lh
        }
        c.restore()
    }

    private val shade = Paint().apply { shader = LinearGradient(0f, h * 0.78f, 0f, h.toFloat(), 0, 0x99000018.toInt(), Shader.TileMode.CLAMP) }

    private fun subtitles(c: Canvas, i: Int, tMs: Long) {
        val part = plan.captions.getOrNull(i)?.lastOrNull { r -> plan.words.getOrNull(r.first)?.let { it.startMs - 80 <= tMs } == true } ?: return
        if (tMs > (plan.words.getOrNull(part.last)?.endMs ?: 0) + 700) return
        c.drawRect(0f, h * 0.78f, w.toFloat(), h.toFloat(), shade)
        textP.textAlign = Paint.Align.LEFT
        textP.textSize = 6.4f * u
        val words = part.map { plan.words[it].text }
        val space = textP.measureText(" ")
        val total = words.sumOf { textP.measureText(it).toDouble() }.toFloat() + space * (words.size - 1)
        if (total > w * 0.92f) textP.textSize *= w * 0.92f / total
        val k = min(1f, w * 0.92f / total)
        var x = (w - total * k) / 2
        val y = h * (if (show.portrait) 0.915f else 0.93f)
        val said = part.lastOrNull { tMs >= plan.words[it].startMs - 40 }
        part.forEachIndexed { n, wi ->
            val word = plan.words[wi]
            textP.style = Paint.Style.STROKE
            textP.strokeJoin = Paint.Join.ROUND
            textP.strokeWidth = 1.5f * u
            textP.color = 0xE6101437.toInt()
            c.drawText(words[n], x, y, textP)
            textP.style = Paint.Style.FILL
            textP.color = if (wi == said && tMs <= word.endMs + 60) 0xFFFFE27A.toInt() else 0xFFFFFFFF.toInt()
            c.drawText(words[n], x, y, textP)
            x += textP.measureText(words[n]) + space * k
        }
    }
}

/** Pictures of the hero and the place brought by a pack file, kept on the phone by part name. */
object BonesArt {
    private val parts = (StudioBonesPack.HERO + StudioBonesPack.SCENE).associateBy { it.name }

    private fun dir(ctx: android.content.Context) = File(ctx.filesDir, "lumen/studio/bones/art").apply { mkdirs() }

    fun files(ctx: android.content.Context): Map<String, File> = dir(ctx).listFiles().orEmpty().associateBy { it.name.substringBeforeLast('.') }

    /** Takes the pictures of a pack; a new hero replaces the whole old one, a new place the old place. */
    fun save(ctx: android.content.Context, art: Map<String, BoneArt>) {
        val hero = StudioBonesPack.HERO.map { it.name }.toSet()
        val newHero = art.keys.any { it in hero }
        val newPlace = art.keys.any { it !in hero }
        files(ctx).forEach { (n, f) -> if (if (n in hero) newHero else newPlace) f.delete() }
        art.forEach { (n, a) -> File(dir(ctx), "$n.${a.ext}").writeBytes(a.bytes) }
    }

    fun clear(ctx: android.content.Context) = files(ctx).values.forEach { it.delete() }

    /** The picture [f] of the part [name]; big ones are made smaller, an unreadable one is null. */
    fun decode(name: String, f: File): Bitmap? = try {
        val part = parts[name] ?: parts[name.substringBeforeLast('-')]
        if (f.extension == "svg") {
            val w = part?.w ?: 260
            val h = part?.h ?: 260
            // small parts are drawn at double size for close-ups, the layers of the place smaller than the frame
            val k = min(2f, 2200f / w)
            svg(f, (w * k).roundToInt(), (h * k).roundToInt())
        } else {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            val limit = if (part != null && part.w < 1000) 700 else 2600
            o.inSampleSize = 1
            while (max(o.outWidth, o.outHeight) / o.inSampleSize > limit) o.inSampleSize *= 2
            o.inJustDecodeBounds = false
            android.graphics.BitmapFactory.decodeFile(f.path, o)
        }
    } catch (e: Exception) {
        L.w("studio", "bones art $name: ${e.message}")
        null
    }

    private fun svg(f: File, w: Int, h: Int): Bitmap {
        val g = f.inputStream().use { com.caverock.androidsvg.SVG.getFromInputStream(it) }
        if (g.documentViewBox == null && g.documentWidth > 0 && g.documentHeight > 0) g.setDocumentViewBox(0f, 0f, g.documentWidth, g.documentHeight)
        g.setDocumentWidth(w.toFloat())
        g.setDocumentHeight(h.toFloat())
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { g.renderToCanvas(Canvas(it)) }
    }
}
