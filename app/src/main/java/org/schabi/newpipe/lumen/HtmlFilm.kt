/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Catches the pictures of a virtual display of [w]×([h] + [HtmlShow.STRIP]) pixels on the GPU and puts them on [out] (the input
 * of an encoder) or gives them as bitmaps. Belongs to the thread that made it.
 */
internal class HtmlCam(private val w: Int, private val h: Int, out: Surface?) : java.io.Closeable {
    private companion object {
        const val VS = "attribute vec2 p;uniform vec4 r;uniform mat4 m;varying vec2 c;void main(){gl_Position=vec4(p*2.0-1.0,0.0,1.0);" +
            "vec2 q=r.xy+vec2(p.x,p.y)*r.zw;c=(m*vec4(q,0.0,1.0)).xy;}"
        const val FS = "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying highp vec2 c;uniform samplerExternalOES s;void main(){gl_FragColor=vec4(texture2D(s,c).rgb,1.0);}"
        const val RECORDABLE = 0x3142
        /** A picture with its own alpha (the subtitles) over the frame. */
        const val VS2 = "attribute vec2 p;uniform vec2 r;varying vec2 c;void main(){gl_Position=vec4(p.x*2.0-1.0,(r.x+p.y*r.y)*2.0-1.0,0.0,1.0);c=vec2(p.x,1.0-p.y);}"
        const val FS2 = "precision mediump float;varying vec2 c;uniform sampler2D s;void main(){gl_FragColor=texture2D(s,c);}"
        /** Side of the small print of a picture. */
        const val PRINT = 48
    }

    private val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var egl = EGL14.EGL_NO_CONTEXT
    private var surf = EGL14.EGL_NO_SURFACE
    private val loop = HandlerThread("lumen-html-cam").apply { start() }
    private val came = Semaphore(0)
    private val quad: ByteBuffer = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).apply { asFloatBuffer().put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)) }
    private val matrix = FloatArray(16)
    private val prog: Int
    private var prog2 = 0
    private val over = IntArray(1)
    private val fbo = IntArray(1)
    private val small = IntArray(1)
    private val mini = IntArray(1)
    private val print = ByteBuffer.allocateDirect(PRINT * PRINT * 4).order(ByteOrder.nativeOrder())
    private val cells = ByteBuffer.allocateDirect(HtmlShow.CELLS * 4).order(ByteOrder.nativeOrder())
    private val st: SurfaceTexture
    val surface: Surface

    init {
        check(EGL14.eglInitialize(dpy, IntArray(2), 0, IntArray(2), 1)) { "EGL init" }
        val cfgs = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(dpy, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, if (out != null) RECORDABLE else EGL14.EGL_SURFACE_TYPE, if (out != null) 1 else EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE),
            0, cfgs, 0, 1, IntArray(1), 0)
        val cfg = cfgs[0] ?: error("no EGL config")
        egl = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        surf = if (out != null) EGL14.eglCreateWindowSurface(dpy, cfg, out, intArrayOf(EGL14.EGL_NONE), 0)
        else EGL14.eglCreatePbufferSurface(dpy, cfg, intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(dpy, surf, surf, egl)) { "EGL make current" }
        fun shader(type: Int, src: String): Int = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src)
            GLES20.glCompileShader(it)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(it, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: " + GLES20.glGetShaderInfoLog(it) }
        }
        prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, VS))
        GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER, FS))
        GLES20.glLinkProgram(prog)
        GLES20.glUseProgram(prog)
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0])
        for ((k, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
            GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, v)
        // the number of the frame is read from a picture of a pixel per cell
        GLES20.glGenTextures(1, small, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, small[0])
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, HtmlShow.CELLS, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glGenTextures(1, mini, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mini[0])
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, PRINT, PRINT, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glGenFramebuffers(1, fbo, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, small[0], 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        st = SurfaceTexture(tex[0])
        st.setDefaultBufferSize(w, h + HtmlShow.STRIP)
        st.setOnFrameAvailableListener({ came.release() }, Handler(loop.looper))
        surface = Surface(st)
    }

    /** Draws the part of the picture (y from its top, 0..1) over a viewport of [vw]×[vh]; [flip] — top row first, as in a bitmap. */
    private fun blit(vw: Int, vh: Int, top: Float, height: Float, flip: Boolean = false) {
        GLES20.glViewport(0, 0, vw, vh)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "m"), 1, false, matrix, 0)
        val low = 1f - top - height
        GLES20.glUniform4f(GLES20.glGetUniformLocation(prog, "r"), 0f, if (flip) low + height else low, 1f, if (flip) -height else height)
        val a = GLES20.glGetAttribLocation(prog, "p")
        GLES20.glEnableVertexAttribArray(a)
        quad.position(0)
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 8, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun marker(): Int {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
        val all = (h + HtmlShow.STRIP).toFloat()
        // a thin line in the middle of the strip
        blit(HtmlShow.CELLS, 1, (h + HtmlShow.STRIP / 2 - 1) / all, 2 / all)
        cells.position(0)
        GLES20.glReadPixels(0, 0, HtmlShow.CELLS, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, cells)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return HtmlShow.marker(IntArray(HtmlShow.CELLS) { cells.get(it * 4 + 1).toInt() and 0xFF })
    }

    /** A small print of the last picture: two of them tell whether anything moved. */
    fun print(): IntArray {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, mini[0], 0)
        blit(PRINT, PRINT, 0f, h / (h + HtmlShow.STRIP).toFloat())
        print.position(0)
        GLES20.glReadPixels(0, 0, PRINT, PRINT, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, print)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, small[0], 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return IntArray(PRINT * PRINT) { k -> ((print.get(k * 4).toInt() and 255) * 2 + (print.get(k * 4 + 1).toInt() and 255) * 5 + (print.get(k * 4 + 2).toInt() and 255)) / 8 }
    }

    /** Waits up to [ms] for the picture with the number [n]. */
    fun await(n: Int, ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (true) {
            val left = end - System.currentTimeMillis()
            if (left <= 0 || !came.tryAcquire(left, TimeUnit.MILLISECONDS)) return false
            st.updateTexImage()
            st.getTransformMatrix(matrix)
            if (marker() == n) return true
        }
    }

    /** The last picture to the encoder at [timeUs], with [top] over it: a band as wide as the frame, [topY] — its top (0..1 from the top). */
    fun put(timeUs: Long, top: Bitmap? = null, topY: Float = 0f) {
        blit(w, h, 0f, h / (h + HtmlShow.STRIP).toFloat())
        if (top != null) overlay(top, topY)
        EGLExt.eglPresentationTimeANDROID(dpy, surf, timeUs * 1000)
        check(EGL14.eglSwapBuffers(dpy, surf)) { "EGL swap" }
    }

    private fun overlay(b: Bitmap, topY: Float) {
        if (prog2 == 0) {
            fun shader(type: Int, src: String): Int = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it, src); GLES20.glCompileShader(it) }
            prog2 = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog2, shader(GLES20.GL_VERTEX_SHADER, VS2))
            GLES20.glAttachShader(prog2, shader(GLES20.GL_FRAGMENT_SHADER, FS2))
            GLES20.glLinkProgram(prog2)
            GLES20.glGenTextures(1, over, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, over[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
        GLES20.glUseProgram(prog2)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, over[0])
        // the bitmap is premultiplied, as the blending wants it
        android.opengl.GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog2, "s"), 1)
        val hh = b.height / h.toFloat()
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog2, "r"), 1f - topY - hh, hh)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        val a = GLES20.glGetAttribLocation(prog2, "p")
        GLES20.glEnableVertexAttribArray(a)
        quad.position(0)
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 8, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUseProgram(prog)
    }

    /** The last picture [k] times smaller. */
    fun shot(k: Int): Bitmap {
        val bw = w / k
        val bh = h / k
        blit(bw, bh, 0f, h / (h + HtmlShow.STRIP).toFloat(), flip = true)
        val b = ByteBuffer.allocateDirect(bw * bh * 4).order(ByteOrder.nativeOrder())
        GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1)
        GLES20.glReadPixels(0, 0, bw, bh, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b)
        return Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { b.position(0); it.copyPixelsFromBuffer(b) }
    }

    override fun close() {
        runCatching { surface.release() }
        runCatching { st.release() }
        // the display is shared with the other cameras and the screen: only what is ours is destroyed
        runCatching { EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
        runCatching { EGL14.eglDestroySurface(dpy, surf) }
        runCatching { EGL14.eglDestroyContext(dpy, egl) }
        EGL14.eglReleaseThread()
        loop.quitSafely()
    }
}

/** Encodes the surface [input] into a raw file of H.264 samples: pieces of a video are encoded side by side and joined later. */
internal class HtmlPiece(private val raw: File, w: Int, h: Int, fps: Int) : java.io.Closeable {
    class Sample(val at: Long, val size: Int, val timeUs: Long, val flags: Int)

    private val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val info = MediaCodec.BufferInfo()
    private val file: RandomAccessFile
    val input: Surface
    val samples = ArrayList<Sample>()
    var format: MediaFormat? = null
        private set

    init {
        enc.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, Studio.bitrate(w, h, fps))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        input = enc.createInputSurface()
        enc.start()
        raw.delete()
        file = RandomAccessFile(raw, "rw")
    }

    /** Takes what the encoder has made; [end] — nothing more is coming, waits for the rest. */
    fun drain(end: Boolean, alive: () -> Unit) {
        if (end) enc.signalEndOfInputStream()
        var idle = 0
        while (true) {
            val o = enc.dequeueOutputBuffer(info, if (end) 100_000L else 0L)
            if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!end) return
                alive()
                if (++idle > 600) error("video encoder stalled")
            } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = enc.outputFormat
            else if (o >= 0) {
                idle = 0
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val b = enc.getOutputBuffer(o)!!
                    b.position(info.offset)
                    b.limit(info.offset + info.size)
                    samples += Sample(file.length(), info.size, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                    file.seek(file.length())
                    file.channel.write(b)
                }
                enc.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
    }

    fun read(s: Sample, into: ByteBuffer) {
        into.clear()
        into.limit(s.size)
        file.channel.position(s.at)
        while (into.hasRemaining() && file.channel.read(into) >= 0) Unit
        into.flip()
    }

    /** The encoder is given back; the samples can still be read. */
    fun stop() {
        runCatching { enc.stop() }
        runCatching { enc.release() }
        runCatching { input.release() }
    }

    override fun close() {
        stop()
        runCatching { file.close() }
        raw.delete()
    }
}

/** Makes videos and preview pictures of the pages of [HtmlShow]; no screen is needed. All calls are for worker threads. */
internal object HtmlFilm {
    /** Pictures of the page at [times] (ms of the page), [k] times smaller than [w]×[h]. */
    fun shots(ctx: Context, html: String, times: List<Double>, w: Int, h: Int, k: Int, alive: () -> Unit, log: (String) -> Unit = {}, moved: (Int) -> Unit = {}, say: (Int) -> Unit): List<Bitmap> = HtmlCam(w, h, null).use { cam ->
        HtmlHost(ctx, w, h, cam, alive).use { host ->
            host.load(html)
            log("page: " + host.info())
            var at = 0.0
            var was = IntArray(0)
            times.mapIndexed { i, to ->
                say(i)
                // the page is led through the time between: some animations count on every step
                host.run(generateSequence(at + STEP_MS) { it + STEP_MS }.takeWhile { it < to }.toList())
                at = to
                host.ask(to)
                host.waitFrame()
                val now = cam.print()
                val m = HtmlShow.moved(was, now)
                if (i > 0) moved(m)
                log("shot ${i + 1} at ${to.toLong()} ms" + if (i == 0) "" else ": $m% of the picture changed")
                was = now
                cam.shot(k)
            }.also { log("page: " + host.info()) }
        }
    }

    private const val STEP_MS = 1000.0 / 30

    /** How many pages draw the video side by side: more when a step of the page is cheap. Pure, tested. */
    fun lanes(frames: Int, stepMs: Double, most: Int): Int = when {
        frames < 150 -> 1
        stepMs <= 8 -> 3
        stepMs <= 25 -> 2
        else -> 1
    }.coerceAtMost(most)

    private fun most(ctx: Context): Int {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val m = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return if (am.isLowRamDevice || m.lowMemory || m.totalMem < 3_500_000_000L) 1 else if (m.totalMem < 7_000_000_000L) 2 else 3
    }

    /**
     * Draws frames 0 until times.size of [html] ([times] — ms of the page for each) into [out] with the sound [audio].
     * The video is cut into parts drawn at once by pages of their own; every page is still led through all the frames before
     * its part, so a page that counts its steps shows the same as in one pass.
     */
    fun film(ctx: Context, html: String, times: List<Double>, w: Int, h: Int, fps: Int, audio: Pair<MediaFormat, List<StudioAudio.Sample>>?, out: File, caps: HtmlCaptions?, alive: () -> Unit, log: (String) -> Unit = {}, progress: (Int) -> Unit) {
        val task = BgTasks.current()
        val done = AtomicInteger(0)
        val live = java.util.concurrent.atomic.AtomicBoolean(false)
        val broken = AtomicReference<Throwable?>(null)
        val pieces = java.util.concurrent.ConcurrentHashMap<Int, HtmlPiece>()
        val ends = java.util.concurrent.ConcurrentHashMap<Int, Int>().apply { put(0, times.size) }
        val threads = mutableListOf<Thread>()
        fun ok() {
            alive()
            if (broken.get() != null) throw CancellationException()
        }

        /** Draws the frames from [from] to the end of part [k]; [trial] is told the cost of a step after the first frames. */
        fun lane(k: Int, from: Int, trial: ((Int, Double) -> Unit)?) {
            val piece = HtmlPiece(File(out.path + ".$k.raw"), w, h, fps)
            pieces[k] = piece
            try {
                HtmlCam(w, h, piece.input).use { cam ->
                    HtmlHost(ctx, w, h, cam, ::ok).use { host ->
                        host.load(html)
                        if (k == 0) log("page: " + host.info())
                        host.run(times.subList(0, from))
                        var was = IntArray(0)
                        var seen = IntArray(0)
                        val moves = StringBuilder()
                        var stuck = 0
                        val paint = caps?.styled?.let { HtmlSubsPaint(it, w, h) }
                        if (caps != null && paint == null) host.subs(caps.data)
                        host.ask(times[from], if (paint == null) caps?.at?.invoke(from) else null)
                        var f = from
                        while (f < ends.getValue(k)) {
                            ok()
                            host.waitFrame()
                            if ((f - from) % fps == 0) {
                                // once a second of the video: does the picture live
                                val now = cam.print()
                                val m = HtmlShow.moved(was, now)
                                if (was.isNotEmpty()) moves.append(m).append(' ')
                                if (seen.isEmpty()) seen = now
                                if (HtmlShow.moved(seen, now) > 0) live.set(true)
                                stuck = if (m > 0) 0 else stuck + 1
                                was = now
                                if (stuck == 6) log("part $k: the picture has stood still for 5 s at frame $f (page time ${times[f].toLong()} ms); page: ${host.info()}")
                            }
                            if (f == from + TRIAL && trial != null) trial(f, host.cost())
                            // the page draws the next frame while this one, already caught, goes to the encoder
                            if (f + 1 < ends.getValue(k)) host.ask(times[f + 1], if (paint == null) caps?.at?.invoke(f + 1) else null)
                            cam.put(Studio.frameTimeUs(f - from, fps), paint?.frame(f), paint?.top ?: 0f)
                            piece.drain(false, ::ok)
                            f++
                            progress(done.incrementAndGet())
                        }
                        log("part $k: frames $from–${f - 1}, page time ${times[from].toLong()}–${times[f - 1].toLong()} ms, changed every second, %: $moves· step ${Math.round(host.cost())} ms · page: ${host.info()}")
                    }
                }
                piece.drain(true, ::ok)
                if (piece.samples.isEmpty()) error("the encoder gave no frames")
            } finally {
                piece.stop()
            }
        }

        try {
            val starts = java.util.concurrent.ConcurrentHashMap<Int, Int>().apply { put(0, 0) }
            try {
                lane(0, 0) { f, cost ->
                    val n = lanes(times.size, cost, most(ctx))
                    log("%d frames %dx%d, a step takes %.1f ms, %d at once".format(java.util.Locale.US, times.size, w, h, cost, n))
                    val cuts = cuts(f + 1, times.size, n)
                    for (k in 1 until n) {
                        starts[k] = cuts[k - 1]
                        ends[k] = cuts[k]
                    }
                    for (k in 1 until n) threads += Thread({
                        BgTasks.adopt(task)
                        try {
                            lane(k, starts.getValue(k), null)
                        } catch (e: Throwable) {
                            broken.compareAndSet(null, e)
                        }
                    }, "lumen-html-$k").apply { isDaemon = true; start() }
                    ends[0] = cuts[0]
                }
            } catch (e: Throwable) {
                broken.compareAndSet(null, e)
            }
            threads.forEach { it.join() }
            broken.get()?.let { throw it }
            if (!live.get() && times.size > fps * 3) throw HtmlHost.PageError(t("картинка в ролике не меняется: анимация страницы не запустилась. Нажмите «🛠 Исправить» или пришлите журнал «🐞»",
                "the picture of the video does not change: the animation of the page did not start. Tap \"🛠 Fix\" or send the log \"🐞\""))
            join(pieces.toSortedMap().map { (k, p) -> p to Studio.frameTimeUs(starts.getValue(k), fps) }, audio, out)
        } finally {
            pieces.values.forEach { it.close() }
        }
    }

    /** Frames of part 0 drawn before its step is timed. */
    private const val TRIAL = 12

    /** Ends of [n] equal parts of the frames from [from] to [frames]. Pure, tested. */
    fun cuts(from: Int, frames: Int, n: Int): List<Int> = (1..n).map { from + ((frames - from).toLong() * it / n).toInt() }

    private fun csd(f: MediaFormat): List<ByteArray> = listOf("csd-0", "csd-1").mapNotNull { k -> f.getByteBuffer(k)?.duplicate()?.let { b -> b.rewind(); ByteArray(b.remaining()).also { b.get(it) } } }

    /** The parts one after another, each from its time, with the sound between the samples. */
    private fun join(parts: List<Pair<HtmlPiece, Long>>, audio: Pair<MediaFormat, List<StudioAudio.Sample>>?, out: File) {
        val first = parts.first().first.format ?: error("the encoder gave no format")
        val mux = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var ok = false
        try {
            val v = mux.addTrack(first)
            val a = audio?.let { mux.addTrack(it.first) } ?: -1
            mux.start()
            val info = MediaCodec.BufferInfo()
            val head = csd(first)
            val buf = ByteBuffer.allocateDirect(parts.maxOf { (p, _) -> p.samples.maxOf { it.size } } + 4096)
            var next = 0
            fun sound(until: Long) {
                while (audio != null && next < audio.second.size && audio.second[next].ptsUs <= until) {
                    val s = audio.second[next++]
                    info.set(0, s.data.size, s.ptsUs, s.flags)
                    mux.writeSampleData(a, ByteBuffer.wrap(s.data), info)
                }
            }
            for ((p, shift) in parts) {
                val own = p.format?.let { csd(it) }.orEmpty()
                // the same encoder gives the same header; another one travels with the key frames
                val extra = if (own.size == head.size && own.indices.all { own[it].contentEquals(head[it]) }) ByteArray(0) else own.fold(ByteArray(0)) { x, y -> x + y }
                for (s in p.samples) {
                    p.read(s, buf)
                    var data = buf
                    if (extra.isNotEmpty() && s.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) data = ByteBuffer.allocateDirect(extra.size + s.size).also { it.put(extra); it.put(buf); it.flip() }
                    sound(s.timeUs + shift)
                    info.set(0, data.remaining(), s.timeUs + shift, s.flags)
                    mux.writeSampleData(v, data, info)
                }
            }
            sound(Long.MAX_VALUE)
            mux.stop()
            ok = true
        } finally {
            runCatching { mux.release() }
            if (!ok) out.delete()
        }
    }
}

/** Paints [subs] for one part of a video: a band as wide as the frame, as in the Clips ([CaptionPaint]). Belongs to one thread. */
internal class HtmlSubsPaint(private val subs: HtmlStyledSubs, private val w: Int, private val h: Int) {
    private val faces = HashMap<String, android.graphics.Typeface>()
    private val caps = CaptionPaint { f -> faces.getOrPut(f) { LumenFonts.typeface(f) ?: android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL) } }
    private val wide = w > h
    private val bandH = (h * (if (wide) 0.34f else 0.24f)).toInt()
    /** The top of the band, 0..1 from the top of the frame. */
    val top: Float = ((subs.y * h - bandH / 2f).coerceIn(0f, (h - bandH).toFloat())) / h
    private val band = Bitmap.createBitmap(w, bandH, Bitmap.Config.ARGB_8888)
    private val canvas = android.graphics.Canvas(band)

    /** The band of frame [f], or null when no words are said. */
    fun frame(f: Int): Bitmap? {
        val ms = f * 1000L / subs.fps
        val g = subs.at(ms) ?: return null
        val st = subs.style
        val t0 = subs.words[g.first].startMs - 90
        val p = Studio.appear(ms, t0, if (st.anim == "none") 1L else 180L)
        band.eraseColor(0)
        val alpha = (255 * p).toInt().coerceIn(0, 255)
        if (alpha <= 2) return null
        val bw = w * (if (wide) 0.80f else 0.88f)
        val bh = h * (if (wide) 0.17f else 0.12f) * (if (g.count() <= 1) 1.2f else 1f)
        val cy = bandH / 2f
        val box = android.graphics.RectF(w / 2f - bw / 2, cy - bh / 2, w / 2f + bw / 2, cy + bh / 2)
        if (alpha < 253) canvas.saveLayerAlpha(0f, 0f, w.toFloat(), bandH.toFloat(), alpha) else canvas.save()
        if (st.anim == "pop" || st.anim == "zoom") {
            val k = 0.86f + 0.14f * p
            canvas.scale(k, k, box.centerX(), box.centerY())
        } else if (st.anim == "slide") canvas.translate(-w * 0.06f * (1 - p), 0f)
        caps.styled(canvas, box, g.joinToString(" ") { subs.words[it].text.trim() }, st, st.hot ?: 0xFFFFD400.toInt(),
            wordMs = g.map { subs.words[it].startMs - t0 }, at = ms - t0)
        canvas.restore()
        return band
    }
}
