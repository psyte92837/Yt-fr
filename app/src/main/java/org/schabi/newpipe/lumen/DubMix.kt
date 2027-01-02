/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.CancellationException

/** Decodes the sound of a file piece by piece as stereo floats at [rate] (0 — the rate of the file): hours of it never sit in memory. */
class SoundReader(f: File, rate: Int = 0) {
    private val ex = MediaExtractor()
    private val dec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var inDone = false
    private var outDone = false
    private var inRate: Int
    private var channels: Int
    private var coding = AudioFormat.ENCODING_PCM_16BIT
    private var fifo = FloatArray(1 shl 15)
    private var from = 0
    private var to = 0
    private var rs: AudioImport.Resampler

    val rate: Int
    val durUs: Long

    init {
        var d: MediaCodec? = null
        try {
            ex.setDataSource(f.absolutePath)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: error(t("В файле нет звука", "The file has no sound"))
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            inRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            this.rate = if (rate > 0) rate else if (inRate == 48_000) 48_000 else 44_100
            rs = resampler()
            d = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            d.configure(fmt, null, null, 0)
            d.start()
            dec = d
        } catch (e: Exception) {
            d?.release()
            ex.release()
            throw e
        }
    }

    private fun resampler() = AudioImport.Resampler(inRate, rate) { l, r ->
        if (to + 2 > fifo.size) {
            if (from > fifo.size / 2) {
                fifo.copyInto(fifo, 0, from, to)
                to -= from
                from = 0
            } else fifo = fifo.copyOf(fifo.size * 2)
        }
        fifo[to++] = l
        fifo[to++] = r
    }

    /** Fills [dst] with up to [frames] frames, the rest with silence; returns how many were there (0 — the end). */
    fun read(dst: FloatArray, frames: Int): Int {
        while (to - from < frames * 2 && !outDone) step()
        val n = minOf(frames * 2, to - from)
        fifo.copyInto(dst, 0, from, from + n)
        dst.fill(0f, n, frames * 2)
        from += n
        if (from == to) { from = 0; to = 0 }
        return n / 2
    }

    private fun step() {
        if (!inDone) {
            val i = dec.dequeueInputBuffer(WAIT)
            if (i >= 0) {
                val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                if (n < 0) {
                    dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inDone = true
                } else {
                    dec.queueInputBuffer(i, 0, n, ex.sampleTime.coerceAtLeast(0), 0)
                    ex.advance()
                }
            }
        }
        val o = dec.dequeueOutputBuffer(info, WAIT)
        if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val of = dec.outputFormat
            channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING)) coding = of.getInteger(MediaFormat.KEY_PCM_ENCODING)
            val r = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            if (r != inRate) { inRate = r; rs = resampler() }
        } else if (o >= 0) {
            if (info.size > 0) {
                val b = dec.getOutputBuffer(o)!!
                b.position(info.offset)
                b.limit(info.offset + info.size)
                val bb = b.slice().order(ByteOrder.nativeOrder())
                val c = channels.coerceAtLeast(1)
                if (coding == AudioFormat.ENCODING_PCM_FLOAT) {
                    val x = bb.asFloatBuffer()
                    for (k in 0 until x.remaining() / c) { val l = x.get(k * c); rs.frame(l, if (c > 1) x.get(k * c + 1) else l) }
                } else {
                    val x = bb.asShortBuffer()
                    for (k in 0 until x.remaining() / c) { val l = x.get(k * c) / 32768f; rs.frame(l, if (c > 1) x.get(k * c + 1) / 32768f else l) }
                }
            }
            dec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
        }
    }

    fun close() {
        runCatching { dec.stop() }
        dec.release()
        ex.release()
    }

    private companion object { const val WAIT = 10_000L }
}

/** Writes stereo floats as AAC into an M4A file. */
class AacWriter(out: File, private val rate: Int, lang: String) {
    private val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val mux = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private val language = lang
    private var track = -1
    private var fed = 0L

    init {
        try {
            enc.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 160_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 15)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
        } catch (e: Exception) {
            enc.release()
            mux.release()
            throw e
        }
    }

    fun write(x: FloatArray, frames: Int) {
        var off = 0
        while (off < frames * 2) {
            val i = enc.dequeueInputBuffer(WAIT)
            if (i < 0) { drain(false); continue }
            val b = enc.getInputBuffer(i)!!
            b.clear()
            val s = b.order(ByteOrder.nativeOrder()).asShortBuffer()
            val n = minOf(frames * 2 - off, s.capacity()) / 2 * 2
            for (k in 0 until n) s.put((x[off + k] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            enc.queueInputBuffer(i, 0, n * 2, fed * 1_000_000 / rate, 0)
            fed += n / 2
            off += n
            drain(false)
        }
    }

    private fun drain(end: Boolean) {
        while (true) {
            val o = enc.dequeueOutputBuffer(info, if (end) WAIT else 0)
            if (o == MediaCodec.INFO_TRY_AGAIN_LATER) { if (end) continue else return }
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = mux.addTrack(enc.outputFormat.apply { setString(MediaFormat.KEY_LANGUAGE, language) })
                mux.start()
            } else if (o >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && track >= 0) mux.writeSampleData(track, enc.getOutputBuffer(o)!!, info)
                enc.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
    }

    /** Ends the file; throws when it could not be written. */
    fun finish() {
        var i: Int
        do { i = enc.dequeueInputBuffer(WAIT); if (i < 0) drain(false) } while (i < 0)
        enc.queueInputBuffer(i, 0, 0, fed * 1_000_000 / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(true)
        mux.stop()
    }

    fun close() {
        runCatching { enc.stop() }
        enc.release()
        runCatching { mux.release() }
    }

    private companion object { const val WAIT = 10_000L }
}

/** Puts the translated voice into the sound of the video. Worker thread. */
object DubMix {
    private const val BLOCK = 4096

    /**
     * Mixes the sound of [orig] (null — there is none or it is not wanted) with [voice] into [dst] (M4A), at most [durMs]
     * long; progress 0..100.
     */
    fun sound(orig: File?, voice: File, dst: File, o: Dub.Opt, durMs: Long, cancelled: () -> Boolean, progress: (Int) -> Unit) {
        var a: SoundReader? = null
        var v: SoundReader? = null
        var w: AacWriter? = null
        try {
            a = orig?.let { SoundReader(it) }
            v = SoundReader(voice, a?.rate ?: 0)
            // a track cut in the middle must not pass for a whole translation of a long video
            if (v.durUs in 1 until durMs * 1000 / 20) L.w("dub", "the voice is only ${v.durUs / 1_000_000} s of ${durMs / 1000}")
            val out = AacWriter(dst, v.rate, Dub.iso3(o.target)).also { w = it }
            val mix = Dub.Mixer(v.rate, if (a == null) 0f else o.under / 100f, o.gain / 100f, o.duck)
            val x = FloatArray(BLOCK * 2)
            val y = FloatArray(BLOCK * 2)
            val z = FloatArray(BLOCK * 2)
            val total = durMs * v.rate / 1000
            var at = 0L
            var last = -1
            while (at < total) {
                if (cancelled()) throw CancellationException()
                val n = minOf(BLOCK.toLong(), total - at).toInt()
                val k = maxOf(a?.read(x, n) ?: 0, v.read(y, n))
                if (k == 0) break
                mix.mix(x, y, z, n)
                out.write(z, n)
                at += n
                val p = (at * 100 / total).toInt()
                if (p != last) progress(p)
                last = p
            }
            if (at == 0L) error(t("В переводе нет звука", "The translation has no sound"))
            out.finish()
        } finally {
            a?.close()
            v?.close()
            w?.close()
        }
    }
}
