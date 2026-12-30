/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** A blurred area of the frame (fractions, left-top-right-bottom) from [fromMs] to [toMs]. */
data class RArea(val l: Float, val t: Float, val r: Float, val b: Float, val fromMs: Long, val toMs: Long, val k: Float = 0.7f)

/** Blurred areas of the frame: logos and watermarks hidden in "🎬 Clips" and in the Clips of the Studio. */
object BlurAreas {
    fun json(list: List<RArea>): String = JSONArray().apply {
        list.forEach { a -> put(JSONObject().put("box", JSONArray().put(a.l.toDouble()).put(a.t.toDouble()).put(a.r.toDouble()).put(a.b.toDouble()))
            .put("from", a.fromMs).put("to", a.toMs).put("k", a.k.toDouble())) }
    }.toString()

    fun from(s: String?): List<RArea> = runCatching {
        val arr = JSONArray(s ?: return emptyList())
        (0 until arr.length()).mapNotNull { i ->
            val a = arr.optJSONObject(i) ?: return@mapNotNull null
            val b = a.optJSONArray("box")?.takeIf { it.length() == 4 } ?: return@mapNotNull null
            fun f(k: Int) = b.optDouble(k, 0.0).toFloat()
            RArea(f(0), f(1), f(2), f(3), a.optLong("from"), a.optLong("to"), a.optDouble("k", 0.7).toFloat())
        }
    }.getOrDefault(emptyList())

    /** [a] with its sides in order and inside the frame, its time inside [durMs]. */
    fun clean(a: RArea, durMs: Long): RArea {
        val m = StudioEdit.MIN_W
        val l = min(a.l, a.r).coerceIn(0f, 1f - m)
        val t = min(a.t, a.b).coerceIn(0f, 1f - m)
        val from = a.fromMs.coerceIn(0, max(0L, durMs - StudioEdit.MIN_MS))
        return RArea(l, t, max(a.l, a.r).coerceIn(l + m, 1f), max(a.t, a.b).coerceIn(t + m, 1f), from,
            a.toMs.coerceIn(from + StudioEdit.MIN_MS, max(from + StudioEdit.MIN_MS, durMs)), a.k.coerceIn(0.1f, 1f))
    }

    /** Blurs the areas of [areas] seen at [tMs] in [frame] ([w]×[h]) drawn on [c] over the whole rectangle 0,0–w,h. */
    fun paint(c: Canvas, frame: Bitmap, w: Int, h: Int, areas: List<RArea>, tMs: Long, p: Paint) {
        for (a in areas) {
            if (tMs < a.fromMs || tMs > a.toMs) continue
            val fx = frame.width / w.toFloat()
            val fy = frame.height / h.toFloat()
            val src = Rect((a.l * w * fx).toInt().coerceIn(0, frame.width - 2), (a.t * h * fy).toInt().coerceIn(0, frame.height - 2),
                (a.r * w * fx).toInt().coerceIn(2, frame.width), (a.b * h * fy).toInt().coerceIn(2, frame.height))
            if (src.width() < 2 || src.height() < 2) continue
            // as small as the blur of the Editor: the whole frame would be [StudioEdit.blurWidth] wide
            val k = StudioEdit.blurWidth(a.k) / frame.width.toFloat()
            val sw = max(2, (src.width() * k).toInt())
            val sh = max(2, (src.height() * k).toInt())
            val crop = Bitmap.createBitmap(frame, src.left, src.top, src.width(), src.height())
            val mid = Bitmap.createScaledBitmap(crop, sw * 2, sh * 2, true)
            val tiny = Bitmap.createScaledBitmap(mid, sw, sh, true)
            c.drawBitmap(tiny, null, RectF(a.l * w, a.t * h, a.r * w, a.b * h), p)
            if (tiny !== mid) tiny.recycle()
            if (mid !== crop) mid.recycle()
            crop.recycle()
        }
    }
}

/** A frame of the video with the blurred areas: a drag on an empty place draws a new one. */
@SuppressLint("ViewConstructor")
internal class AreaView(ctx: Context) : View(ctx) {
    var list: MutableList<RArea> = mutableListOf()
    var picked = -1
    var durMs = 0L
    var onPick: (Int) -> Unit = {}
    var frame: Bitmap? = null
        set(v) {
            field = v
            small.clear()
            requestLayout()
            invalidate()
        }
    private val small = HashMap<Int, Bitmap>()
    private val img = Paint(Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dp(2).toFloat() }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    /** 1 = draws, 2 = moves, 3 = resizes. */
    private var mode = 0
    private var x0 = 0f
    private var y0 = 0f
    private var was: RArea? = null

    init { contentDescription = t("Кадр: проведите, чтобы размыть область", "Frame: draw to blur an area") }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val b = frame
        val top = (resources.displayMetrics.heightPixels * 0.55f).toInt()
        setMeasuredDimension(w, if (b == null) context.dp(220) else minOf(top, w * b.height / b.width))
    }

    private fun place(): RectF {
        val b = frame ?: return r.apply { set(0f, 0f, width.toFloat(), height.toFloat()) }
        val k = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
        val w = b.width * k
        val h = b.height * k
        return r.apply { set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2) }
    }

    override fun onDraw(c: Canvas) {
        val p = place()
        val b = frame
        if (b == null) {
            dot.color = 0xFF202020.toInt()
            c.drawRect(p, dot)
            return
        }
        c.drawBitmap(b, null, p, img)
        list.forEachIndexed { n, a ->
            val box = RectF(p.left + a.l * p.width(), p.top + a.t * p.height(), p.left + a.r * p.width(), p.top + a.b * p.height())
            val w = StudioEdit.blurWidth(a.k)
            val s = small.getOrPut(w) { Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(b, w * 2, maxOf(2, w * 2 * b.height / b.width), true), w, maxOf(2, w * b.height / b.width), true) }
            c.save()
            c.clipRect(box)
            c.drawBitmap(s, null, p, img)
            c.restore()
            line.color = if (n == picked) Palette.ACCENT else 0xCCFFFFFF.toInt()
            c.drawRect(box, line)
            if (n == picked) {
                dot.color = Palette.ACCENT
                c.drawCircle(box.right, box.bottom, context.dp(9).toFloat(), dot)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (frame == null) return false
        val p = place()
        val x = ((e.x - p.left) / p.width()).coerceIn(0f, 1f)
        val y = ((e.y - p.top) / p.height()).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                x0 = x
                y0 = y
                val near = context.dp(28)
                val sel = list.getOrNull(picked)
                val corner = sel != null && kotlin.math.hypot((sel.r - x) * p.width(), (sel.b - y) * p.height()) < near
                val hit = list.indices.lastOrNull { n -> list[n].let { x in it.l..it.r && y in it.t..it.b } }
                when {
                    corner -> mode = 3
                    hit != null -> { mode = 2; picked = hit }
                    else -> { mode = 1; picked = -1 }
                }
                was = list.getOrNull(picked)
            }
            MotionEvent.ACTION_MOVE -> {
                val a = was
                if (mode == 1 && a == null) {
                    if (kotlin.math.abs(x - x0) > 0.02f || kotlin.math.abs(y - y0) > 0.02f) {
                        list.add(RArea(x0, y0, x0, y0, 0, durMs))
                        picked = list.lastIndex
                        was = list[picked]
                    }
                }
                if (picked in list.indices && was != null) list[picked] = when (mode) {
                    1 -> list[picked].copy(l = minOf(x0, x), t = minOf(y0, y), r = maxOf(x0, x), b = maxOf(y0, y))
                    3 -> list[picked].copy(r = maxOf(x, was!!.l + StudioEdit.MIN_W), b = maxOf(y, was!!.t + StudioEdit.MIN_W))
                    else -> {
                        val o = was!!
                        val dx = (x - x0).coerceIn(-o.l, 1f - o.r)
                        val dy = (y - y0).coerceIn(-o.t, 1f - o.b)
                        list[picked].copy(l = o.l + dx, t = o.t + dy, r = o.r + dx, b = o.b + dy)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (picked in list.indices) list[picked] = BlurAreas.clean(list[picked], durMs)
                mode = 0
                was = null
                onPick(picked)
            }
        }
        invalidate()
        return true
    }
}
