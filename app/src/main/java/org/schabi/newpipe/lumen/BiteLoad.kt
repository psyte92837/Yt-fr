/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.ContentValues
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.schabi.newpipe.extractor.MediaFormat as NpFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException

/**
 * Downloads only the part of a YouTube video that covers the piece (DASH fragments through the stream index, like
 * [StudioCutsLoad]) and puts it into a file without re-encoding: the video track with the sound (MP4) or the sound
 * only (AAC in M4A). The video starts at the key frame at or before the start; the sound alone starts on time.
 */
object BiteLoad {
    class Result(val file: File, val title: String, val lenMs: Long, val leadMs: Long)

    /** Original (not dubbed) AAC sound: the best one, or the smallest when [small]. */
    fun pickAudio(streams: List<AudioStream>, small: Boolean = false): AudioStream? {
        val ok = streams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.format == NpFormat.M4A }
        val orig = ok.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { ok }
        val rate = { s: AudioStream -> if (s.averageBitrate > 0) s.averageBitrate else s.bitrate }
        return if (small) orig.minByOrNull(rate) else orig.maxByOrNull(rate)
    }

    /** A small MP4 with picture and sound together: its sound stands in when the separate AAC track is missing or refused. */
    fun pickMuxed(streams: List<VideoStream>): VideoStream? = streams.filter {
        !it.isVideoOnly && it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.format == NpFormat.MPEG_4
    }.minByOrNull { if (it.height > 0) it.height else Int.MAX_VALUE }

    /** Whether [f] has a sound track (true as well when the file cannot be read: nothing to repair then). */
    fun hasSound(f: File): Boolean {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(f.absolutePath)
            (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        } catch (e: Exception) {
            L.w("bite", "sound check: ${e.message}")
            true
        } finally {
            ex.release()
        }
    }

    /**
     * Puts the sound of the whole video [url] into [file], which was downloaded from it without sound; the picture and the
     * length stay. False when YouTube offers no sound for it; throws when the sound could not be downloaded.
     * Network; worker thread.
     */
    fun addSound(url: String, file: File, durMs: Long, cancelled: () -> Boolean, progress: (String) -> Unit): Boolean {
        val info = StreamInfo.getInfo(ServiceList.YouTube, url)
        val srcs = listOfNotNull(
            pickAudio(info.audioStreams)?.let { Src(it.content, it.initStart.toLong(), it.initEnd.toLong(), it.indexStart.toLong(), it.indexEnd.toLong(), it.itagItem?.contentLength ?: -1L) },
            pickMuxed(info.videoStreams)?.let { Src(it.content, -1, -1, -1, -1, it.itagItem?.contentLength ?: -1L) }
        )
        val part = File(file.parentFile, file.name + ".sound")
        val tmp = File(file.parentFile, file.name + ".tmp")
        var failed: Exception? = null
        try {
            for (s in srcs) {
                try {
                    val seg = download(s, 0, durMs * 1000, part, cancelled) { p -> progress(t("Звук оригинала", "Original sound") + " · $p/100") }
                    // the sound ends a little before the picture: the length of the project must not grow
                    mux(listOf(Triple(file, 0L, "video/"), Triple(part, seg, "audio/")), tmp, 0, Long.MAX_VALUE, (durMs * 1000 - 50_000).coerceAtLeast(0))
                    if (cancelled()) throw CancellationException()
                    if (tmp.length() <= 0 || !hasSound(tmp)) error(t("В загрузке нет звука", "The download has no sound"))
                    if (!tmp.renameTo(file)) error(t("Не удалось заменить файл", "Cannot replace the file"))
                    return true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    L.w("bite", "sound: ${e.message}")
                    if (failed == null) failed = e
                }
            }
        } finally {
            part.delete()
            tmp.delete()
        }
        failed?.let { throw it }
        return false
    }

    /** The smallest original (never dubbed) sound of [info], whole and as YouTube keeps it, into [dst]. Network; worker thread. */
    fun sourceSound(info: StreamInfo, dst: File, cancelled: () -> Boolean, progress: (Int) -> Unit) {
        val s = pickAudio(info.audioStreams.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }, small = true)
            ?: error(t("YouTube не отдал звук этого видео", "YouTube gives no sound for this video"))
        val len = s.itagItem?.contentLength ?: -1L
        dst.outputStream().use { StudioCutsLoad.copy(s.content, 0, if (len > 0) len - 1 else -1, it, cancelled, progress) }
    }

    /** Stream bytes to fetch: the whole URL and the init/index ranges of its DASH layout (−1 when not known). */
    private class Src(val url: String, val initStart: Long, val initEnd: Long, val indexStart: Long, val indexEnd: Long, val length: Long)

    /** Downloads the fragments of [s] over [fromUs]..[toUs] into [part]; returns the time of the first fragment, µs. */
    private fun download(s: Src, fromUs: Long, toUs: Long, part: File, cancelled: () -> Boolean, progress: (Int) -> Unit): Long {
        val segs = if (s.initEnd > 0 && s.indexEnd > s.indexStart) {
            runCatching { StudioCuts.parseSidx(StudioCutsLoad.get(s.url, s.indexStart, s.indexEnd), s.indexStart) }
                .onFailure { L.w("bite", "index: ${it.message}") }.getOrNull()
        } else {
            null
        }
        var segStartUs = 0L
        part.outputStream().use { o ->
            if (!segs.isNullOrEmpty()) {
                val pick = StudioCuts.pickSegs(segs, fromUs, toUs)
                if (pick.isEmpty()) error(t("Отрезок за пределами видео", "The piece is outside the video"))
                segStartUs = pick.first().startUs
                o.write(StudioCutsLoad.get(s.url, s.initStart, s.initEnd))
                StudioCutsLoad.copy(s.url, pick.first().offset, pick.last().offset + pick.last().size - 1, o, cancelled, progress)
            } else {
                if (s.length > StudioCuts.MAX_FULL_BYTES) error(t("Видео слишком большое для загрузки целиком", "The video is too big to download whole"))
                StudioCutsLoad.copy(s.url, 0, if (s.length > 0) s.length - 1 else -1, o, cancelled, progress)
            }
        }
        return segStartUs
    }

    /**
     * Cuts [fromMs]..[toMs] of [url]: [audio] — the sound only (M4A), otherwise the video up to [maxHeight] with its
     * sound (MP4). [spare] — for the sound only: when its own stream is refused, it is taken out of a small video.
     * Network; worker thread.
     */
    fun bite(
        url: String, fromMs: Long, toMs: Long, audio: Boolean, maxHeight: Int, audioQ: String, dir: File, cancelled: () -> Boolean,
        spare: Boolean = false, progress: (String) -> Unit
    ): Result {
        progress(t("Ссылка на поток…", "Getting the stream…"))
        val info = StreamInfo.getInfo(ServiceList.YouTube, url)
        if (cancelled()) throw CancellationException()
        val title = info.name.orEmpty()
        val fromUs = fromMs * 1000
        val toUs = toMs * 1000
        dir.mkdirs()
        val a = pickAudio(info.audioStreams, audioQ == Bite.AUDIO_SMALL)
        val v = if (audio) null else StudioCutsLoad.pickStream(info.videoOnlyStreams, maxHeight)
            ?: error(t("Нет видеопотока MP4/H.264 для «$title»", "No MP4/H.264 video stream for \"$title\""))
        val both = if (audio && (a == null || spare)) pickMuxed(info.videoStreams) else null
        if (audio && a == null && both == null) error(t("Нет звуковой дорожки AAC для «$title»", "No AAC sound track for \"$title\""))
        val stamp = System.currentTimeMillis()
        val vPart = File(dir, "v_$stamp.part")
        val aPart = File(dir, "a_$stamp.part")
        val out = File(dir, Bite.fileName(title, fromMs, toMs, audio))
        val tmp = File(dir, out.name + ".tmp")
        try {
            val parts = ArrayList<Triple<File, Long, String>>()
            if (v != null) {
                val s = Src(v.content, v.initStart.toLong(), v.initEnd.toLong(), v.indexStart.toLong(), v.indexEnd.toLong(), v.itagItem?.contentLength ?: -1L)
                val withSound = a != null
                val seg = download(s, fromUs, toUs, vPart, cancelled) { p -> progress(t("Видео ${v.height}p", "Video ${v.height}p") + " · ${Bite.overall(p, false, withSound)}/100") }
                parts += Triple(vPart, seg, "video/")
            }
            val say = { p: Int -> progress(t("Звук", "Sound") + " · ${Bite.overall(p, true, v != null)}/100") }
            if (a != null) {
                val s = Src(a.content, a.initStart.toLong(), a.initEnd.toLong(), a.indexStart.toLong(), a.indexEnd.toLong(), a.itagItem?.contentLength ?: -1L)
                val seg = runCatching { download(s, fromUs, toUs, aPart, cancelled, say) }
                    .onFailure { if (it is CancellationException || audio && both == null) throw it else L.w("bite", "sound: ${it.message}") }.getOrNull()
                if (seg != null) parts += Triple(aPart, seg, "audio/")
            }
            if (both != null && parts.isEmpty()) {
                val seg = download(Src(both.content, -1, -1, -1, -1, both.itagItem?.contentLength ?: -1L), fromUs, toUs, aPart, cancelled, say)
                parts += Triple(aPart, seg, "audio/")
            }
            if (cancelled()) throw CancellationException()
            progress(t("Склейка без пережатия…", "Muxing without re-encoding…"))
            val (lead, len) = mux(parts, tmp, fromUs, toUs)
            if (len <= 0) error(t("В отрезке нет данных", "The piece has no data"))
            out.delete()
            if (!tmp.renameTo(out)) { tmp.copyTo(out, overwrite = true); tmp.delete() }
            return Result(out, title, len / 1000, lead / 1000)
        } finally {
            vPart.delete()
            aPart.delete()
            tmp.delete()
        }
    }

    private class Tr(val ex: MediaExtractor, val shift: Long, val video: Boolean, val fmt: MediaFormat, var out: Int = -1, var done: Boolean = false)

    /**
     * Puts the tracks of [parts] (file, time of its first fragment, mime prefix) into one MP4 [dst] over [fromUs]..[toUs],
     * times from zero. With a video track everything starts at its key frame at or before [fromUs]; the sound ends at
     * [soundToUs]. Returns (lead, length), µs.
     */
    internal fun mux(parts: List<Triple<File, Long, String>>, dst: File, fromUs: Long, toUs: Long, soundToUs: Long = toUs): Pair<Long, Long> {
        val trs = ArrayList<Tr>()
        var mux: MediaMuxer? = null
        try {
            for ((f, seg, prefix) in parts) {
                val ex = MediaExtractor()
                try {
                    ex.setDataSource(f.absolutePath)
                    val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true }
                        ?: error(t("В загрузке нет дорожки $prefix", "The download has no $prefix track"))
                    ex.selectTrack(track)
                    trs += Tr(ex, StudioCuts.shiftUs(ex.sampleTime.coerceAtLeast(0), seg), prefix == "video/", ex.getTrackFormat(track))
                } catch (e: Exception) {
                    ex.release()
                    throw e
                }
            }
            // where the file begins: the key frame of the video, or the start itself for the sound only
            var startUs = fromUs
            trs.firstOrNull { it.video }?.let { vt ->
                vt.ex.seekTo((fromUs - vt.shift).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while (vt.ex.sampleTime >= 0 && vt.ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC == 0) vt.ex.advance()
                if (vt.ex.sampleTime < 0) return 0L to 0L
                startUs = minOf(fromUs, vt.ex.sampleTime + vt.shift)
            }
            for (tr in trs.filter { !it.video }) {
                tr.ex.seekTo((startUs - tr.shift).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while (tr.ex.sampleTime >= 0 && tr.ex.sampleTime + tr.shift < startUs) tr.ex.advance()
            }
            val m = MediaMuxer(dst.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            mux = m
            for (tr in trs) tr.out = m.addTrack(tr.fmt)
            m.start()
            var buf = ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            var lastUs = 0L
            var wrote = false
            while (true) {
                // the track that is behind goes next, so the file is interleaved
                val tr = trs.filter { !it.done }.minByOrNull { it.ex.sampleTime + it.shift } ?: break
                val st = tr.ex.sampleTime
                val abs = st + tr.shift
                if (st < 0 || abs > (if (tr.video) toUs else soundToUs)) {
                    tr.done = true
                    continue
                }
                val size = tr.ex.sampleSize
                if (size > buf.capacity()) buf = ByteBuffer.allocate(size.toInt() + (1 shl 16))
                buf.clear()
                val n = tr.ex.readSampleData(buf, 0)
                if (n < 0) {
                    tr.done = true
                    continue
                }
                val flags = if (tr.ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, n, (abs - startUs).coerceAtLeast(0), flags)
                m.writeSampleData(tr.out, buf, info)
                wrote = true
                lastUs = maxOf(lastUs, abs)
                tr.ex.advance()
            }
            if (!wrote) return 0L to 0L
            val lead = (fromUs - startUs).coerceAtLeast(0)
            return lead to (lastUs - startUs - lead).coerceAtLeast(0)
        } finally {
            runCatching { mux?.stop() }
            runCatching { mux?.release() }
            trs.forEach { runCatching { it.ex.release() } }
        }
    }

    /** Music/Lumen through MediaStore on Android 10+; older versions keep it in the app's Music folder. */
    fun saveToMusic(ctx: Context, f: File): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, f.name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Lumen")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v) ?: error(t("Не удалось создать файл в «Музыке»", "Cannot create the file in Music"))
            ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
            return "Music/Lumen/${f.name}"
        }
        val d = ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: return f.name
        d.mkdirs()
        val copy = File(d, f.name)
        f.copyTo(copy, overwrite = true)
        return copy.absolutePath
    }

    /** Saves a bite where the phone keeps such files: video → Movies/Lumen, sound → Music/Lumen. */
    fun save(ctx: Context, f: File, audio: Boolean): String = if (audio) saveToMusic(ctx, f) else StudioJob.saveToMovies(ctx, f, f.name)
}

/**
 * A bite as a background task (from the screen or straight from "Share"): progress in the notification, then its own
 * notification "saved" (a tap opens the file) or "failed". The done bite goes to the list of [BiteActivity].
 */
object BiteJob {
    const val PREFIX = "bite:"
    private val seq = java.util.concurrent.atomic.AtomicInteger(0)
    private val lock = Any()

    val dir: File get() = File(Store.root, "bite").also { it.mkdirs() }
    private val listFile get() = File(dir, "bites.json")

    fun list(): List<Bite.Done> = synchronized(lock) {
        if (listFile.exists()) Bite.fromJson(listFile.readText()).filter { File(dir, it.file).exists() } else emptyList()
    }

    fun remove(file: String) = synchronized(lock) {
        File(dir, file).delete()
        val now = if (listFile.exists()) Bite.fromJson(listFile.readText()) else emptyList()
        runCatching { listFile.writeText(Bite.toJson(now.filter { it.file != file })) }
    }

    private fun add(d: Bite.Done) = synchronized(lock) {
        val (list, drop) = Bite.add(if (listFile.exists()) Bite.fromJson(listFile.readText()) else emptyList(), d)
        drop.forEach { File(dir, it).delete() }
        runCatching { listFile.writeText(Bite.toJson(list)) }
    }

    fun running(): Boolean = BgTasks.has(PREFIX)

    /** Chosen qualities, shared by the screen and the Share sheet. */
    var audio: Boolean
        get() = Lumen.prefs.getBoolean("bite_audio", false)
        set(v) = Lumen.prefs.edit().putBoolean("bite_audio", v).apply()
    var quality: Int
        get() = Lumen.prefs.getInt("bite_q", 720).let { q -> Bite.QUALITIES.firstOrNull { it == q } ?: 720 }
        set(v) = Lumen.prefs.edit().putInt("bite_q", v).apply()
    var audioQ: String
        get() = Lumen.prefs.getString("bite_aq", Bite.AUDIO_BEST).takeIf { it in Bite.AUDIO_QUALITIES } ?: Bite.AUDIO_BEST
        set(v) = Lumen.prefs.edit().putString("bite_aq", v).apply()

    /** Starts the bite [fromMs]..[toMs] of [url]; [onEnd] (main thread) gets the done bite or the error. */
    fun start(
        ctx: Context, url: String, title: String, fromMs: Long, toMs: Long, audio: Boolean, quality: Int, audioQ: String,
        onEnd: (Bite.Done?, Throwable?) -> Unit = { _, _ -> }
    ) {
        val app = ctx.applicationContext
        val key = PREFIX + seq.incrementAndGet()
        val label = (if (audio) "🎵 " else "🎬 ") + t("Откусить: ", "Bite: ") + title.ifBlank { url }.take(40) +
            " (" + StudioCuts.stamp(fromMs) + "–" + StudioCuts.stamp(toMs) + ")"
        val task = BgTasks.run(app, key, label, Intent(app, BiteActivity::class.java), { task ->
            val say = { s: String -> BgTasks.progress(key, s) }
            val res = StudioCutsLoad.patient(url, { task.cancelled }, say) { n ->
                BiteLoad.bite(url, fromMs, toMs, audio, quality, audioQ, dir, { task.cancelled }, spare = n > 0, progress = say)
            }
            BgTasks.progress(key, t("Сохранение…", "Saving…"))
            val saved = runCatching { BiteLoad.save(app, res.file, audio) }.getOrElse { L.w("bite", "save: ${it.message}"); "" }
            val d = Bite.Done(res.file.name, res.title.ifBlank { title }, url, fromMs, toMs, audio, saved, System.currentTimeMillis())
            add(d)
            d
        }, { e ->
            if (e !is java.util.concurrent.CancellationException) notifyFailed(app, label, e)
            onEnd(null, e)
        }) { d ->
            notifyDone(app, d)
            onEnd(d, null)
        }
        task.ownReport = true
    }

    private fun mime(audio: Boolean) = if (audio) "audio/mp4" else "video/mp4"

    private fun notifyDone(ctx: Context, d: Bite.Done) {
        val f = File(dir, d.file)
        val body = (if (d.savedAs.isNotEmpty()) t("Сохранено: ", "Saved: ") + d.savedAs else t("Готово (копия в Lumen; в общую папку не сохранилось)", "Done (a copy in Lumen; not saved to the shared folder)")) +
            "\n" + StudioCuts.stamp(d.fromMs) + "–" + StudioCuts.stamp(d.toMs) + " · " + "%.1f".format(f.length() / 1_048_576.0) + t(" МБ", " MB")
        val id = 8800 + (d.file.hashCode() and 0x3FF)
        val b = Notify.builder(ctx, Notify.doneChannel())
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle((if (d.audio) "✓ 🎵 " else "✓ 🎬 ") + d.title.ifBlank { d.file })
            .setContentText(body.substringBefore('\n'))
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", f)
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime(d.audio))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            b.setContentIntent(PendingIntent.getActivity(ctx, id, view, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            val share = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime(d.audio)).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), d.file).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            @Suppress("DEPRECATION")
            b.addAction(Notification.Action.Builder(0, t("Поделиться", "Share"),
                PendingIntent.getActivity(ctx, id + 1, share, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
        }.onFailure { L.w("bite", "notify intent: ${it.message}") }
        @Suppress("DEPRECATION")
        b.addAction(Notification.Action.Builder(0, t("Все куски", "All bites"), Nav.pending(ctx, id + 2, Intent(ctx, BiteActivity::class.java))).build())
        post(ctx, id, b)
    }

    private fun notifyFailed(ctx: Context, label: String, e: Throwable) {
        val body = (e.message ?: e.javaClass.simpleName).take(300)
        val b = Notify.builder(ctx, Notify.doneChannel())
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("✗ $label")
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(Nav.pending(ctx, 8790, Intent(ctx, BiteActivity::class.java)))
        post(ctx, 8790, b)
    }

    private fun post(ctx: Context, id: Int, b: Notification.Builder) {
        Notify.channels(ctx)
        try {
            ctx.getSystemService(NotificationManager::class.java).notify(id, b.build())
        } catch (x: SecurityException) {
            // notifications permission not granted
        }
    }
}
