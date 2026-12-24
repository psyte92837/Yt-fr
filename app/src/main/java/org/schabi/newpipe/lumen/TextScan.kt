/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A line of text found on a picture; the sides are parts of its width and height. */
data class TextBox(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val score: Float) {
    val w: Float get() = x1 - x0
    val h: Float get() = y1 - y0
}

/**
 * Lines of text on the map of the detector (DB: every point has the probability of being inside a text), pure part.
 * The limits were chosen on 450 frames, a part of them with drawn captions in Russian, Tatar and English (24.12.2026).
 */
object TextBoxes {
    private const val POINT = 0.3f
    private const val BOX = 0.6f

    fun find(p: FloatArray, w: Int, h: Int): List<TextBox> {
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val out = ArrayList<TextBox>()
        for (s in p.indices) {
            if (seen[s] || p[s] <= POINT) continue
            var top = 0
            stack[top++] = s
            seen[s] = true
            var n = 0
            var sum = 0.0
            var x0 = w; var x1 = 0; var y0 = h; var y1 = 0
            while (top > 0) {
                val i = stack[--top]
                val x = i % w
                val y = i / w
                n++
                sum += p[i]
                if (x < x0) x0 = x
                if (x + 1 > x1) x1 = x + 1
                if (y < y0) y0 = y
                if (y + 1 > y1) y1 = y + 1
                fun go(j: Int) { if (!seen[j] && p[j] > POINT) { seen[j] = true; stack[top++] = j } }
                if (x > 0) go(i - 1)
                if (x < w - 1) go(i + 1)
                if (y > 0) go(i - w)
                if (y < h - 1) go(i + w)
            }
            val bw = x1 - x0
            val bh = y1 - y0
            if (n < 8 || sum / n < BOX) continue
            // a line of text is a flat full rectangle; spots of light and slanting edges are not
            if (n.toFloat() / (bw * bh) < 0.55f) continue
            // the detector marks the middle of the letters: grown back as in DB
            val g = n * 1.5f / (2 * (bw + bh))
            val b = TextBox((x0 - g) / w, (y0 - g) / h, (x1 + g) / w, (y1 + g) / h, (sum / n).toFloat())
            if (b.h > 0.16f || b.w * w < b.h * h * 1.1f) continue
            out += b
        }
        return out
    }

    /** 0 — no text, 1 — small (a nick, a logo, letters on a thing), 2 — a caption: large, and in the middle or across the picture. */
    fun level(boxes: List<TextBox>): Int = boxes.maxOfOrNull { b ->
        when {
            b.h >= 0.024f && b.w >= 0.15f && (kotlin.math.abs((b.x0 + b.x1) / 2 - 0.5f) < 0.05f || b.w >= 0.33f) -> 2
            b.w >= 0.08f -> 1
            else -> 0
        }
    } ?: 0
}

/**
 * Finds text on a picture on the phone itself, without the internet: the detector of PP-OCRv6 tiny (PaddleOCR, Apache-2.0)
 * on LiteRT. It does not read the text, so any language will do, Tatar and Russian too.
 */
class TextScan(ctx: Context) : AutoCloseable {
    private val net: Interpreter
    private var size = 0 to 0
    private lateinit var input: ByteBuffer
    private lateinit var output: ByteBuffer

    init {
        val bytes = ctx.assets.open("lumen_ocr/ppocrv6_tiny_det.tflite").use { it.readBytes() }
        val b = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        b.put(bytes).rewind()
        net = Interpreter(b, Interpreter.Options().setNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4)))
    }

    fun boxes(pic: Bitmap): List<TextBox> {
        val (w, h) = if (pic.height >= pic.width) 288 to 512 else 512 to 288
        if (size != w to h) {
            net.resizeInput(0, intArrayOf(1, h, w, 3))
            net.allocateTensors()
            input = ByteBuffer.allocateDirect(w * h * 3 * 4).order(ByteOrder.nativeOrder())
            output = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            size = w to h
        }
        val s = Bitmap.createScaledBitmap(pic, w, h, true)
        val px = IntArray(w * h)
        s.getPixels(px, 0, w, 0, 0, w, h)
        if (s !== pic) s.recycle()
        input.rewind()
        // the model was taught on blue-green-red pictures
        for (c in px) {
            input.putFloat(((c and 255) / 255f - 0.485f) / 0.229f)
            input.putFloat(((c shr 8 and 255) / 255f - 0.456f) / 0.224f)
            input.putFloat(((c shr 16 and 255) / 255f - 0.406f) / 0.225f)
        }
        input.rewind()
        output.rewind()
        net.run(input, output)
        output.rewind()
        return TextBoxes.find(FloatArray(w * h).also { output.asFloatBuffer().get(it) }, w, h)
    }

    override fun close() = net.close()
}
