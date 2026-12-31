/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The author's music for all the sections: files of the phone, tracks of the free catalogs and songs taken from YouTube.
 * A choice of music anywhere is an id: "" — none, "auto", a tune of [RetellMusic] or a track of this library.
 */
object MusicLib {
    /** [credit] — what the licence asks to write; [web] — a song of YouTube, its rights are not the author's; [fromMs] — it is heard from here. */
    data class Track(val id: String, val name: String, val file: String, val ms: Long, val credit: String = "", val web: Boolean = false, val fromMs: Long = 0) {
        /** The start is kept inside the track. */
        val start: Long get() = if (fromMs in 1..(ms - 1000)) fromMs else 0
    }

    private val dir get() = File(Store.root, "music").also { it.mkdirs() }
    private val index get() = File(dir, "index.json")

    fun json(l: List<Track>): JSONObject = JSONObject().put("tracks", JSONArray().apply {
        l.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("file", it.file).put("ms", it.ms).put("credit", it.credit).put("web", it.web).put("from", it.fromMs)) }
    })

    fun parse(s: String): List<Track> = runCatching { JSONObject(s).getJSONArray("tracks") }.getOrNull()?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
            val id = o.optString("id")
            val f = o.optString("file")
            if (id.isEmpty() || f.isEmpty() || f.contains('/')) null
            else Track(id, o.optString("name"), f, o.optLong("ms"), o.optString("credit"), o.optBoolean("web"), o.optLong("from"))
        }
    }.orEmpty()

    /** Newest first. */
    @Synchronized
    fun all(): List<Track> {
        adopt()
        return if (index.exists()) parse(index.readText()).filter { File(dir, it.file).exists() } else emptyList()
    }

    /** The only file the retelling had before the library becomes its track under the same id. */
    private fun adopt() {
        val old = File(Store.root, "remake/music_own")
        if (!old.exists()) return
        runCatching { put(old, Lumen.prefs.getString("retell_music_name", "").orEmpty(), id = RetellMusic.OWN) }
            .onFailure {
                // kept aside, so that it is not tried on every look into the library
                L.w("music", "own file: ${it.message}")
                old.renameTo(File(old.path + ".bad"))
            }
    }

    fun track(id: String): Track? = if (id.isEmpty()) null else all().firstOrNull { it.id == id }
    fun file(x: Track) = File(dir, x.file)

    fun name(id: String): String = when (id) {
        RetellMusic.NONE -> t("нет", "none")
        RetellMusic.AUTO -> t("✨ авто", "✨ auto")
        else -> RetellMusic.of(id)?.let { it.emoji + " " + t(it.ru, it.en) } ?: track(id)?.let { "🎵 " + it.name } ?: t("трек удалён", "the track was deleted")
    }

    /** Length of the sound in [f]; 0 — there is none. */
    fun soundMs(f: File): Long = MediaMetadataRetriever().let { r ->
        try {
            r.setDataSource(f.path)
            if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != "yes") 0L else r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: RuntimeException) {
            0L
        } finally {
            runCatching { r.release() }
        }
    }

    private fun save(l: List<Track>) {
        val tmp = File(dir, "index.tmp")
        tmp.writeText(json(l).toString())
        if (!tmp.renameTo(index)) {
            tmp.copyTo(index, overwrite = true)
            tmp.delete()
        }
    }

    @Synchronized
    private fun put(src: File, name: String, credit: String = "", web: Boolean = false, id: String): Track {
        val ms = soundMs(src)
        if (ms < 1000) {
            src.delete()
            error(t("В этом файле нет музыки", "There is no music in this file"))
        }
        val x = Track(id, name.ifBlank { t("Музыка", "Music") }.take(80), id, ms, credit, web)
        if (!src.renameTo(file(x))) {
            src.copyTo(file(x), overwrite = true)
            src.delete()
        }
        save(listOf(x) + (if (index.exists()) parse(index.readText()) else emptyList()).filter { it.id != id })
        L.i("music", "added $id: $ms ms, ${file(x).length()} B")
        return x
    }

    /** Moves [src] into the library (worker thread). */
    fun add(src: File, name: String, credit: String = "", web: Boolean = false): Track {
        adoptLock()
        return put(src, name, credit, web, "f_" + System.currentTimeMillis())
    }

    @Synchronized
    private fun adoptLock() = adopt()

    fun temp(): File = File(dir, "in_" + System.nanoTime() + ".part")

    /** A file of the phone (worker thread). */
    fun import(ctx: Context, uri: Uri): Track {
        val name = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { q -> if (q.moveToFirst()) q.getString(0) else null }
        }.getOrNull().orEmpty().substringBeforeLast('.')
        val tmp = temp()
        try {
            (ctx.contentResolver.openInputStream(uri) ?: error(t("Файл не открывается", "The file cannot be opened"))).use { a -> tmp.outputStream().use { a.copyTo(it) } }
            return add(tmp, name)
        } finally {
            tmp.delete()
        }
    }

    @Synchronized
    fun edit(id: String, change: (Track) -> Track) = save(all().map { if (it.id == id) change(it).copy(id = id, file = it.file) else it })

    @Synchronized
    fun remove(id: String) {
        val l = all()
        l.firstOrNull { it.id == id }?.let { file(it).delete() }
        save(l.filter { it.id != id })
    }
}

/** Puts the chosen music under a sound, on the timeline of a project or into a ready video. */
object MusicMix {
    const val RATE = 44_100
    const val VOLUME = 25
    private const val MAX_MS = 10 * 60_000L

    /** Samples of the music [id] for at least a loop of it, at [RATE]; null — no music or its file is gone. Worker thread. */
    fun pcm(id: String): ShortArray? {
        RetellMusic.of(id)?.let { return RetellMusic.loop(it, RATE) }
        val x = MusicLib.track(id) ?: return null
        val p = StudioAudio.decode(MusicLib.file(x), x.start + MAX_MS)
        val from = (x.start * p.rate / 1000).toInt().coerceIn(0, p.data.size)
        val cut = if (from == 0) p.data else p.data.copyOfRange(from, p.data.size)
        if (cut.isEmpty()) error(t("В файле нет звука", "No sound in the file"))
        return Studio.normalize(Studio.resample(cut, p.rate, RATE), 0.7)
    }

    /** [base] with [music] at [vol] percent under it, quieter while somebody speaks; both at [RATE]. */
    fun mix(base: ShortArray, music: ShortArray, vol: Int, duck: Boolean = true): ShortArray =
        Studio.mixMusic(base, music, RATE, vol.coerceIn(0, 100) / 100f, if (duck && base.any { it.toInt() != 0 }) Studio.speechSpans(base, RATE) else emptyList())

    fun wav(f: File, pcm: ShortArray, rate: Int) {
        val b = java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(pcm)
        f.outputStream().use { it.write(Studio.wavHeader(pcm.size * 2, rate)); it.write(b.array()) }
    }

    /** Blocks of the music [file] of [ms] from [begin] to [total]: a long one is cut there, a short one goes round, always from [from]; the last one dies away. */
    fun blocks(rest: List<EBlock>, total: Long, ms: Long, from: Long, vol: Int, name: String, file: String, mark: String, begin: Long = 0): List<EBlock> {
        val list = ArrayList<EBlock>()
        var at = begin
        while (at < total && total - at >= StudioEdit.MIN_MS) {
            var len = min(ms - from, total - at)
            // a rest too short for a block of its own would be silent: this block gives it a part of its time
            if (total - at - len in 1 until StudioEdit.MIN_MS) len = total - at - StudioEdit.MIN_MS
            if (len < StudioEdit.MIN_MS) break
            list += EBlock(StudioEdit.nextId(rest + list), EditMusic.KIND, at, len, volume = vol / 100f, animIn = "none",
                animOut = if (at + len >= total) "fade" else "none", text = name, file = file, srcMs = from, ask = mark)
            at += len
        }
        return list
    }

    // ---------- a ready video ----------

    /** The sound of a video before music was put under it: music can then be changed or taken away. */
    fun clean(video: File) = File(video.path + ".clean.wav")

    /** Whether the music of [video] was put by [put] and can be taken away. */
    fun has(video: File): Boolean = clean(video).let { it.exists() && abs(it.lastModified() - video.lastModified()) < 2000 }

    /**
     * Changes the music under [video] to [id] at [vol] percent, "" or 0 — takes it away. The picture is copied as it is, so it
     * takes seconds. [fresh] — the video has just been built and has no music yet. Worker thread.
     */
    fun put(video: File, id: String, vol: Int, fresh: Boolean, cancelled: () -> Boolean, say: (String) -> Unit) {
        val clean = clean(video)
        if (fresh || !has(video)) clean.delete()
        val none = id.isEmpty() || vol <= 0
        if (none && !clean.exists()) return
        val music = if (none) null else {
            say(t("Готовлю музыку…", "Preparing the music…"))
            pcm(id) ?: error(t("Этого трека больше нет в «Моей музыке», выберите другой", "This track is no longer in \"My music\", choose another"))
        }
        if (cancelled()) throw CancellationException()
        say(t("Свожу звук…", "Mixing the sound…"))
        val base = if (clean.exists()) Studio.readWav(clean.readBytes())?.first ?: error("clean sound") else {
            val ms = lengthMs(video)
            if (ms > 15 * 60_000L) error(t("Ролик длиннее 15 минут: добавьте музыку в Редакторе", "The video is longer than 15 minutes: add the music in the Editor"))
            val p = if (MusicLib.soundMs(video) > 0) StudioAudio.decode(video) else StudioAudio.Pcm(ShortArray(0), RATE)
            Studio.fit(Studio.resample(p.data, p.rate, RATE), (ms * RATE / 1000).toInt()).also { wav(clean, it, RATE) }
        }
        if (cancelled()) throw CancellationException()
        val aac = StudioAudio.encodeAac(if (music == null) base else mix(base, music, vol), RATE, cancelled) { }
        val tmp = File(video.path + ".music")
        try {
            mux(video, aac, tmp, cancelled)
            if (!tmp.renameTo(video)) tmp.copyTo(video, overwrite = true)
            clean.setLastModified(video.lastModified())
        } finally {
            tmp.delete()
        }
        L.i("music", "video ${video.name}: ${id.ifEmpty { "none" }} $vol%")
    }

    private fun lengthMs(f: File): Long = MediaMetadataRetriever().let { r ->
        try {
            r.setDataSource(f.path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            runCatching { r.release() }
        }
    }

    /** The picture of [video] as it is and the sound [aac] into [out]. */
    private fun mux(video: File, aac: Pair<MediaFormat, List<StudioAudio.Sample>>, out: File, cancelled: () -> Boolean) {
        val ex = MediaExtractor()
        val mx = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            ex.setDataSource(video.path)
            val n = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?: error(t("В файле нет видео", "No video in the file"))
            ex.selectTrack(n)
            val fmt = ex.getTrackFormat(n)
            if (fmt.containsKey(MediaFormat.KEY_ROTATION)) mx.setOrientationHint(fmt.getInteger(MediaFormat.KEY_ROTATION))
            val v = mx.addTrack(fmt)
            val a = mx.addTrack(aac.first)
            mx.start()
            val buf = java.nio.ByteBuffer.allocate(max(4 shl 20, if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0))
            val info = android.media.MediaCodec.BufferInfo()
            var k = 0
            fun sound(until: Long) {
                while (k < aac.second.size && aac.second[k].ptsUs <= until) {
                    val s = aac.second[k++]
                    info.set(0, s.data.size, s.ptsUs, s.flags)
                    mx.writeSampleData(a, java.nio.ByteBuffer.wrap(s.data), info)
                }
            }
            while (true) {
                if (cancelled()) throw CancellationException()
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                sound(ex.sampleTime)
                info.set(0, size, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mx.writeSampleData(v, buf, info)
                ex.advance()
            }
            sound(Long.MAX_VALUE)
            mx.stop()
        } finally {
            ex.release()
            runCatching { mx.release() }
        }
    }
}
