/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.File
import java.util.concurrent.CancellationException

/** How much of the queue of translations is left, for the notification and the screens. */
object DubLeft {
    private val done = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var began = 0L

    /** "Осталось 12 из 30 · примерно 25 мин"; "" — nothing to count (one video or none). */
    fun text(done: Int, left: Int, ms: Long): String {
        if (left <= 0 || done + left < 2) return ""
        // the speed is known after a couple of files: with two lanes the first one says little
        val min = if (done < 2) 0 else (ms / done * left / 60_000.0).let { Math.ceil(it).toLong() }
        return t("Осталось $left из ${done + left}", "$left of ${done + left} left") + when {
            min <= 0 -> ""
            min < 60 -> t(" · примерно $min мин", " · about $min min")
            else -> t(" · примерно ${min / 60} ч ${min % 60} мин", " · about ${min / 60} h ${min % 60} min")
        }
    }

    fun ended(n: Int) { done.addAndGet(n) }

    fun refresh() = Lumen.async({ TransDb.pending() }, { L.w("dub", "left: ${it.message}") }) { left ->
        if (left == 0) { done.set(0); began = 0 } else if (began == 0L) { began = System.currentTimeMillis(); done.set(0) }
        val d = done.get()
        val s = if (left == 0) "" else text(d, left, System.currentTimeMillis() - began)
        BgTasks.left = if (s.isEmpty()) null else s to d.toFloat() / (d + left)
    }
}

/**
 * "Download with a translation" in the background: the voice of Yandex, the video (or its pieces) as YouTube keeps it, both
 * sounds mixed, an MP4 (or M4A) in the gallery. The picture is re-encoded only when subtitles are drawn into it. Translations
 * wait in a queue kept in [TransDb], [LANES] of them go at once.
 */
object DubJob {
    const val PREFIX = "dub:"
    private const val LANES = 2
    private const val VOICES_KEPT = 12
    private const val VOICE_DAYS = 7
    private val seq = java.util.concurrent.atomic.AtomicInteger(0)
    /** The translations going on, by the id of the (first) file. */
    val live = java.util.concurrent.ConcurrentHashMap<Long, BgTasks.Task>()
    private val lanes = java.util.concurrent.atomic.AtomicInteger(0)
    /** "Stop all" is being carried out: nothing new begins. */
    @Volatile private var halted = false
    /** Stopped after being taken off the queue but before their work began. Main thread. */
    private val dropped = HashSet<Long>()

    init { BgTasks.queues += ::halt }

    /**
     * The queue is moved by its own thread. Not by [Lumen.async]: that one drops the result when it is stopped together with
     * the other tasks, and the lane taken for it would never be free again.
     */
    private val desk = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "lumen-dub-queue").apply { isDaemon = true } }
    private fun <T> desk(f: () -> T, then: (T?) -> Unit) = desk.execute {
        val r = runCatching { f() }.onFailure { L.w("dub", "queue: ${it.message}") }.getOrNull()
        Lumen.ui { then(r) }
    }

    private fun halt() {
        halted = true
        val go = { halted = false; pump(Lumen.app) }
        desk({ TransDb.clearQueue() }) { go() }
    }

    /** Stops the translation of the row [work], also one that is only about to begin. Main thread. */
    fun stop(work: Long) {
        live[work]?.let { return BgTasks.stop(it) }
        dropped += work
        // whatever was taken off the queue before this call has come to [pump] by then; a row nobody works on is let go
        desk({ }) { if (dropped.remove(work)) desk({ TransDb.endBatch(work, TransDb.W_STOPPED, t("Остановлено", "Stopped")) }) { BgTasks.watchers.forEach { f -> runCatching { f() } } } }
    }

    var opt: Dub.Opt
        get() = Dub.optOf(Lumen.prefs.getString("dub_opt", "").orEmpty())
        set(v) = Lumen.prefs.edit().putString("dub_opt", Dub.optJson(v.clean())).apply()

    fun running(): List<BgTasks.Task> = BgTasks.running().filter { it.key.startsWith(PREFIX) }

    /** Puts a video in the queue: the whole one, or its pieces [cuts] — one file or a file each, as the options say. */
    fun start(ctx: Context, url: String, title: String, cuts: List<TCut> = emptyList()) {
        val o = opt
        val files = when {
            cuts.isEmpty() -> listOf(emptyList())
            o.join -> listOf(TransCuts.joined(cuts))
            else -> cuts.map { listOf(it) }
        }
        queue(ctx) { TransDb.addBatch(url, title, files, o) }
    }

    fun again(ctx: Context, w: TransDb.Work) = queue(ctx) { TransDb.again(w) }

    private fun queue(ctx: Context, add: () -> Unit) {
        val app = ctx.applicationContext
        Lumen.async({ add() }, { L.w("dub", "queue: ${it.message}") }) { pump(app); TransJobs.wake(app) }
    }

    /** Starts what waits while there is a free lane. */
    fun pump(app: Context) {
        desk({ if (halted || lanes.get() >= LANES) emptyList() else TransDb.takeBatch().also { if (it.isNotEmpty()) lanes.incrementAndGet() } }) { works ->
            DubLeft.refresh()
            if (works.isNullOrEmpty()) return@desk
            if (halted or dropped.removeAll(works.map { it.id }.toSet())) {
                desk({ TransDb.endBatch(works[0].batch, TransDb.W_STOPPED, t("Остановлено", "Stopped")) }) { }
                lanes.decrementAndGet()
            } else launch(app, works)
            pump(app)
        }
    }

    private fun launch(app: Context, works: List<TransDb.Work>) {
        val w = works[0]
        val key = PREFIX + seq.incrementAndGet()
        val label = t("Перевод: ", "Translation: ") + w.head.take(50)
        val root = File(app.externalCacheDir ?: app.cacheDir, "dub")
        val freed = java.util.concurrent.atomic.AtomicBoolean(false)
        // the lane is free when the work has really ended, not when it was asked to stop
        var mine: BgTasks.Task? = null
        val free = { if (freed.compareAndSet(false, true)) { mine?.let { live.remove(w.id, it) }; lanes.decrementAndGet(); pump(app); BgTasks.watchers.forEach { runCatching { it() } } } }
        // files of a job are not reported one by one
        val job = java.util.concurrent.atomic.AtomicLong(0)
        val task = BgTasks.run(app, key, label, Intent(app, TransActivity::class.java), { task ->
            val dir = File(root, key.removePrefix(PREFIX) + "_" + System.currentTimeMillis()).also { it.mkdirs() }
            var step = ""
            try {
                job.set(TransDb.jobOf(w.id))
                // what a killed app left behind
                val old = root.listFiles().orEmpty().filter { it != dir }
                val alone = BgTasks.running().all { it === task }
                old.filter { it.isDirectory && alone || System.currentTimeMillis() - it.lastModified() > 12 * 3600_000L }.forEach { it.deleteRecursively() }
                make(app, works, dir, { task.cancelled }) { s ->
                    task.beat()
                    BgTasks.progress(key, s)
                    val now = s.replace(Regex("[\\d.,:%/]+"), "#")
                    if (now != step) { step = now; TransDb.log(s.substringBefore(" · "), w.id) }
                }
                    .also { DubLeft.ended(works.size) }
            } catch (e: Throwable) {
                val stopped = e is CancellationException || task.cancelled
                if (!stopped) DubLeft.ended(works.size)
                val msg = if (stopped) t("Остановлено", "Stopped") else NetWait.message(e).take(300)
                if (!stopped) TransDb.endBatch(w.batch, TransDb.W_ERROR, msg)
                TransDb.log(msg, w.id, bad = !stopped)
                if (!stopped) TransDb.log("⚙ " + TransReport.trace(e), w.id)
                throw e
            } finally {
                dir.deleteRecursively()
                Lumen.ui { free() }
            }
        }, { e ->
            // a stopped work may hang on an answer of the network for a minute: the next one does not wait for that
            if (e is CancellationException) {
                // written down here, not by the work: by the time it ends the person may have put the video back in the queue
                desk({ TransDb.endBatch(w.batch, TransDb.W_STOPPED, t("Остановлено", "Stopped")) }) { BgTasks.watchers.forEach { f -> runCatching { f() } } }
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ free() }, 10_000)
            } else { if (job.get() == 0L) failed(app, label, e) else TransJobs.step(app, job.get()) } }) { (done, notes) -> if (job.get() == 0L) done(app, done, notes) else TransJobs.step(app, job.get()) }
        task.ownReport = true
        mine = task
        live[w.id] = task
    }

    /** The voice (and ready subtitles) of a whole video; kept for a while, so the next piece of it does not wait again. */
    private class Voice(val file: File, val live: Boolean, val subs: List<TSub>)

    private fun voice(ctx: Context, net: DubNet, v: DubNet.Video, info: StreamInfo, url: String, o: Dub.Opt, dir: File, cancelled: () -> Boolean, say: (String) -> Unit, note: (String) -> Unit): Voice {
        val store = File(ctx.externalCacheDir ?: ctx.cacheDir, "dubvoice").also { it.mkdirs() }
        val now = System.currentTimeMillis()
        store.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEachIndexed { i, f -> if (i >= VOICES_KEPT * 2 || now - f.lastModified() > VOICE_DAYS * 86_400_000L) f.delete() }
        val name = v.id + "_" + v.source + "_" + o.target + "_"
        val liveFile = File(store, name + "live.mp3")
        val plainFile = File(store, name + "plain.mp3")
        val wantLive = o.voice == Dub.VOICE_LIVE && DubNet.liveToken(o) != null
        // a plain voice kept because there was no live one is asked about again
        val kept = (if (wantLive) liveFile else plainFile).takeIf { it.exists() }
        val live: Boolean
        if (kept == null) {
            val sound = File(dir, "source.m4a")
            val track = net.track(v, {
                StudioCutsLoad.patient(url, cancelled, say) { n ->
                    val i = if (n == 0) info else StreamInfo.getInfo(ServiceList.YouTube, url)
                    BiteLoad.sourceSound(i, sound, cancelled) { p -> say(t("Звук для перевода", "Sound for the translation") + " · $p/100") }
                }
                sound
            }, note)
            live = track.live
            val tmp = File(dir, "voice.mp3")
            net.load(track, tmp)
            sound.delete()
            val to = if (live) liveFile else plainFile
            if (!tmp.renameTo(to)) tmp.copyTo(to, overwrite = true)
        } else {
            live = wantLive
            say(t("Перевод этого видео уже скачан", "The translation of this video is already here"))
        }
        val file = File(dir, "voice_all.mp3")
        (if (live) liveFile else plainFile).copyTo(file, overwrite = true)
        val subFile = File(store, name + "subs.json")
        val subs = if (subFile.exists()) subFile.readText() else try {
            net.subs(v, wait = o.burn).also { if (it.isNotEmpty()) subFile.writeText(it) }
        } catch (e: Exception) {
            if (e is CancellationException || e is InterruptedException || cancelled()) throw e
            TransDb.log(t("Субтитры: ", "Subtitles: ") + e.message, bad = true)
            ""
        }
        return Voice(file, live, TransSubs.fromYandex(subs))
    }

    private fun make(ctx: Context, works: List<TransDb.Work>, dir: File, cancelled: () -> Boolean, say: (String) -> Unit): Pair<List<TransDb.Work>, List<String>> {
        val stopCheck = { if (cancelled()) throw CancellationException() }
        val notes = ArrayList<String>()
        val url = works[0].url
        val o = works[0].opt
        say(t("Открываю видео…", "Opening the video…"))
        val info = StudioCutsLoad.patient(url, cancelled, say) { StreamInfo.getInfo(ServiceList.YouTube, url) }
        val title = info.name.orEmpty().ifBlank { works[0].title }
        val durMs = info.duration * 1000L
        if (info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM || durMs <= 0)
            error(t("Прямой эфир перевести в файл нельзя — дождитесь записи", "A live stream cannot be translated into a file — wait for its recording"))
        runCatching { keepMeta(info) }.onFailure { L.w("dub", "meta: ${it.message}") }
        if (durMs > Dub.MAX_MS) error(t("Яндекс переводит видео до 4 часов", "Yandex translates videos up to 4 hours"))
        val from = Dub.spoken(o.source, speech(info))
        if (from == o.target) error(t("Речь в видео уже на этом языке. Если это не так, укажите язык видео в настройках перевода.",
            "The speech is already in this language. If it is not, set the language of the video in the translation settings."))
        for (w in works) {
            val need = if (w.cuts.isEmpty()) durMs else w.cuts.sumOf { it.lenMs }
            if (Dub.sizeMb(need, o) > Dub.MAX_MB) error(t("Файл выйдет слишком большим — выберите качество ниже", "The file would be too big — choose a lower quality"))
            if (dir.usableSpace / 1_048_576.0 < Dub.needMb(need, o) * (if (o.burn || w.cuts.size > 1) 2 else 1))
                error(t("Мало места: нужно около ${Dub.needMb(need, o).toInt()} МБ", "Not enough space: about ${Dub.needMb(need, o).toInt()} MB needed"))
        }

        // the translation goes first: when there is none, the big download is not needed
        val net = DubNet(o, cancelled, say)
        val voice = voice(ctx, net, DubNet.Video(info.id, title, durMs, from), info, url, o, dir, cancelled, say) { notes += it }
        if (o.burn && voice.subs.isEmpty()) notes += t("субтитров у Яндекса нет, файл без них", "Yandex has no subtitles, the file is without them")
        stopCheck()
        val done = ArrayList<TransDb.Work>()
        for ((n, w) in works.withIndex()) {
            val tell = { s: String -> say(if (works.size > 1) t("Файл ${n + 1} из ${works.size}: ", "File ${n + 1} of ${works.size}: ") + s else s) }
            val part = File(dir, "f$n").also { it.mkdirs() }
            val spans = ArrayList<TSpan>()
            val cuts = w.cuts.ifEmpty { listOf(TCut(0, durMs, "")) }
            // the sounds of hours of video are asked for again only when they are really edited
            val sounds = ArrayList<TransStems.Sounds>().takeIf { cuts.sumOf { it.lenMs } <= TransStems.KEEP_MS }
            val pieces = cuts.map { c -> piece(url, c, w.cuts.isEmpty(), voice, o, part, cancelled, tell, notes, sounds).also { stopCheck() } }
            var out = pieces[0].first
            if (pieces.size > 1) {
                tell(t("Соединяю куски…", "Joining the pieces…"))
                out = File(part, "joined" + if (o.video) ".mp4" else ".m4a")
                DubMix.join(pieces.map { it.first }, out, cancelled).forEachIndexed { i, at -> spans += TSpan(pieces[i].second.fromMs, pieces[i].second.toMs, at) }
                pieces.forEach { it.first.delete() }
            } else spans += pieces[0].second
            val subs = TransSpans.place(voice.subs, spans)
            var clean: File? = null
            val len = spans.last().let { it.atMs + it.toMs - it.fromMs }
            if (o.burn && subs.isNotEmpty()) {
                val burnt = File(part, "subs.mp4")
                TransBurn.file(ctx, out, subs, o.style, o.subY, burnt, cancelled) { p -> tell(t("Рисую субтитры", "Drawing the subtitles") + " · $p") }
                clean = out
                out = burnt
            }
            stopCheck()
            tell(t("Сохранение…", "Saving…"))
            val named = File(part, Dub.fileName(if (w.cuts.isEmpty()) title else w.head, o.target, o.video))
            if (!out.renameTo(named)) error(t("Файл не собрался", "The file could not be built"))
            val bytes = named.length()
            val uri = save(ctx, named, o.video)
            TransDb.workDone(w.id, title, uri, named.name, voice.live, bytes, len, TransSubs.json(subs), spans, notes.joinToString("; "))
            TransDb.log(t("Готово: ", "Done: ") + named.name, w.id)
            // the file is ready: nothing here may spoil it
            runCatching {
                TransStems.drop(ctx, w.id)
                if (sounds != null) TransStems.keepSounds(ctx, w.id, sounds, spans.map { it.atMs }, part, cancelled)
                clean?.let { TransStems.keepPicture(ctx, w.id, it, translated = true) }
                TransStems.prune(ctx, TransDb.bases(), w.id)
            }.onFailure { if (it is CancellationException) throw it else L.w("dub", "stems: ${it.message}") }
            TransDb.work(w.id)?.let { done += it }
            part.deleteRecursively()
        }
        return done to notes.distinct()
    }

    /** Piece [c] with the translation laid over, and what part of the video it really holds (it begins at a key frame). */
    private fun piece(url: String, c: TCut, whole: Boolean, voice: Voice, o: Dub.Opt, dir: File, cancelled: () -> Boolean, say: (String) -> Unit, notes: MutableList<String>, sounds: MutableList<TransStems.Sounds>?): Pair<File, TSpan> {
        val stamp = System.nanoTime()
        var orig: File? = null
        var span = TSpan(c.fromMs, c.toMs, 0)
        if (o.video || o.sound != Dub.SOUND_ONLY) {
            val r = StudioCutsLoad.patient(url, cancelled, say) { n ->
                BiteLoad.bite(url, c.fromMs, c.toMs, !o.video, o.quality, Bite.AUDIO_BEST, dir, cancelled, spare = n > 0, progress = say)
            }
            orig = File(dir, "o$stamp").also { if (!r.file.renameTo(it)) error(t("Файл не собрался", "The file could not be built")) }
            if (!whole) span = TSpan(c.fromMs - r.leadMs, c.fromMs + r.lenMs, 0)
            if (o.sound != Dub.SOUND_ONLY && !BiteLoad.hasSound(orig) && !(whole && BiteLoad.addSound(url, orig, c.toMs, cancelled, say)))
                notes += t("звук оригинала YouTube не отдал, в файле только перевод", "YouTube gave no original sound, the file has the translation only")
        }
        val len = span.toMs - span.fromMs
        val withSound = orig != null && o.sound != Dub.SOUND_ONLY && BiteLoad.hasSound(orig)
        var said = voice.file
        var skip = 0L
        if (!whole) {
            val cut = File(dir, "s$stamp.mp3")
            skip = Mp3Cut.cut(voice.file, cut, span.fromMs, span.toMs) ?: error(t("В этом месте перевода нет: он короче видео", "There is no translation here: it is shorter than the video"))
            said = cut
        }
        val mixed = File(dir, "m$stamp.m4a")
        val stems = sounds?.let { TransStems.Sounds(File(dir, "so$stamp.m4a"), File(dir, "sp$stamp.m4a")).also { x -> it += x } }
        val over = o.sound == Dub.SOUND_OVER
        DubMix.sound(orig.takeIf { withSound && (over || stems != null) }, said, mixed, if (over) o else o.copy(under = 0, duck = false), len, skip, cancelled,
            { p -> say(t("Накладываю перевод", "Laying the translation over") + " · $p/100") }, stems)
        if (said != voice.file) said.delete()
        if (!o.video) {
            orig?.delete()
            return mixed to span
        }
        say(t("Собираю файл без пережатия картинки…", "Building the file without re-encoding the picture…"))
        val out = File(dir, "p$stamp.mp4")
        val parts = ArrayList<Triple<File, Long, String>>()
        parts += Triple(orig!!, 0L, "video/")
        parts += Triple(mixed, 0L, "audio/")
        if (withSound && o.sound == Dub.SOUND_TWO) parts += Triple(orig, 0L, "audio/")
        val (_, made) = BiteLoad.mux(parts, out, 0, Long.MAX_VALUE)
        if (made <= 0) error(t("Файл не собрался", "The file could not be built"))
        orig.delete()
        mixed.delete()
        return out to span
    }

    /**
     * Gets again what the quick editor needs of the finished translation [w] and does not have: the separate sounds (the
     * voice from Yandex, the original from YouTube) and the clean picture. Worker thread.
     */
    fun stems(ctx: Context, w: TransDb.Work, sound: Boolean, picture: Boolean, dir: File, cancelled: () -> Boolean, say: (String) -> Unit) {
        say(t("Открываю видео…", "Opening the video…"))
        val info = StudioCutsLoad.patient(w.url, cancelled, say) { StreamInfo.getInfo(ServiceList.YouTube, w.url) }
        val durMs = info.duration * 1000L
        val spans = w.spans.ifEmpty { listOf(TSpan(0, durMs, 0)) }
        val at = spans.map { it.atMs }
        // the same voice as in the file, and no waiting for subtitles
        val o = w.opt.copy(voice = if (w.live) Dub.VOICE_LIVE else Dub.VOICE_PLAIN, burn = false)
        if (sound) {
            val voice = voice(ctx, DubNet(o, cancelled, say), DubNet.Video(info.id, info.name.orEmpty(), durMs, Dub.spoken(o.source, speech(info))), info, w.url, o, dir, cancelled, say) { TransDb.log(it, w.id) }
            val sounds = spans.mapIndexed { i, s ->
                val orig = StudioCutsLoad.patient(w.url, cancelled, say) { n -> BiteLoad.bite(w.url, s.fromMs, s.toMs, true, o.quality, Bite.AUDIO_BEST, File(dir, "a$i"), cancelled, spare = n > 0, progress = say) }.file
                val cut = File(dir, "v$i.mp3")
                val whole = s.fromMs == 0L && w.cuts.isEmpty()
                val skip = if (whole) 0L else Mp3Cut.cut(voice.file, cut, s.fromMs, s.toMs) ?: error(t("В этом месте перевода нет: он короче видео", "There is no translation here: it is shorter than the video"))
                TransStems.Sounds(File(dir, "so$i.m4a"), File(dir, "sp$i.m4a")).also {
                    DubMix.sound(orig, if (whole) voice.file else cut, null, o, s.toMs - s.fromMs, skip, cancelled, { p -> say(t("Разделяю звук", "Separating the sounds") + " · $p/100") }, it)
                    orig.delete()
                }
            }
            TransStems.keepSounds(ctx, w.id, sounds, at, dir, cancelled)
        }
        if (picture) {
            val files = spans.mapIndexed { i, s ->
                // a little past the key frame the piece begins with, so that rounding does not take the one before it
                val from = if (s.fromMs > 0) s.fromMs + 50 else 0L
                StudioCutsLoad.patient(w.url, cancelled, say) { n -> BiteLoad.bite(w.url, from, s.toMs, false, o.quality, Bite.AUDIO_BEST, File(dir, "p$i"), cancelled, spare = n > 0, progress = say) }.file
            }
            val out = if (files.size == 1) files[0] else File(dir, "clean.mp4").also { DubMix.join(files, it, cancelled, at) }
            TransStems.keepPicture(ctx, w.id, out, translated = false)
        }
        TransStems.prune(ctx, TransDb.bases(), w.id)
    }

    /** Subtitles of Yandex for a finished file (waits until they are made). Worker thread. */
    fun subs(w: TransDb.Work, cancelled: () -> Boolean, say: (String) -> Unit): List<TSub> {
        val info = StudioCutsLoad.patient(w.url, cancelled, say) { StreamInfo.getInfo(ServiceList.YouTube, w.url) }
        val all = TransSubs.fromYandex(DubNet(w.opt, cancelled, say).subs(DubNet.Video(info.id, w.title, info.duration * 1000L, Dub.spoken(w.opt.source, speech(info))), wait = true))
        return TransSpans.place(all, w.spans.ifEmpty { listOf(TSpan(0, info.duration * 1000L, 0)) })
    }

    private fun keepMeta(i: StreamInfo): TMeta {
        val m = TMeta(i.name.orEmpty(), i.uploaderName.orEmpty(), i.uploaderUrl.orEmpty(), i.uploaderSubscriberCount, i.viewCount, i.likeCount,
            i.uploadDate?.instant?.toEpochMilli()?.let { Fmt.date(it) } ?: i.textualUploadDate.orEmpty(), i.duration * 1000L, speech(i), i.category.orEmpty(), i.tags.orEmpty(),
            i.description?.content.orEmpty(), System.currentTimeMillis())
        TransDb.setMeta(i.id, m)
        return m
    }

    /** Asks YouTube about the source of [w] now. Worker thread. */
    fun meta(w: TransDb.Work): TMeta = keepMeta(StreamInfo.getInfo(ServiceList.YouTube, w.url))

    /** Languages YouTube itself names for the speech: of the original track, otherwise of the automatic captions. */
    private fun speech(info: StreamInfo): List<String> =
        info.audioStreams.filter { it.audioTrackType == AudioTrackType.ORIGINAL }.mapNotNull { it.audioLocale?.language }.distinct()
            .ifEmpty { info.subtitles.filter { it.isAutoGenerated }.mapNotNull { it.languageTag } }

    /** Saves to Movies/Lumen or Music/Lumen; returns content:// (a path in the app's folder before Android 10). */
    fun save(ctx: Context, f: File, video: Boolean): String {
        if (Build.VERSION.SDK_INT < 29) {
            val d = ctx.getExternalFilesDir(if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC) ?: error(t("Память телефона недоступна", "The storage is not available"))
            d.mkdirs()
            var to = File(d, f.name)
            if (to.exists()) to = File(d, f.nameWithoutExtension + "_" + System.currentTimeMillis() / 1000 + "." + f.extension)
            f.copyTo(to)
            return to.absolutePath
        }
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime(video))
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/Lumen" else "Music/Lumen")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val cr = ctx.contentResolver
        val uri = cr.insert(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v)
            ?: error(t("Телефон не дал создать файл в галерее", "The phone did not let create a file in the gallery"))
        try {
            (cr.openOutputStream(uri) ?: error(t("Телефон не дал записать файл", "The phone did not let write the file"))).use { out -> f.inputStream().use { it.copyTo(out, 1 shl 16) } }
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            // no half-written video in the gallery
            runCatching { cr.delete(uri, null, null) }
            throw e
        }
        return uri.toString()
    }

    // ---------- open and share ----------

    private fun mime(video: Boolean) = if (video) "video/mp4" else "audio/mp4"

    private fun uri(ctx: Context, d: TransDb.Work): Uri =
        if (d.uri.startsWith("content:")) Uri.parse(d.uri)
        else androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", File(d.uri))

    /** Whether the file is still in the gallery. Worker thread. */
    fun exists(ctx: Context, d: TransDb.Work): Boolean =
        if (d.uri.startsWith("content:")) runCatching { ctx.contentResolver.openAssetFileDescriptor(Uri.parse(d.uri), "r")?.use { true } ?: false }.getOrDefault(false)
        else File(d.uri).exists()

    fun viewIntent(ctx: Context, d: TransDb.Work): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri(ctx, d), mime(d.video))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shareIntent(ctx: Context, d: TransDb.Work): Intent {
        val u = uri(ctx, d)
        val i = Intent(Intent.ACTION_SEND).setType(mime(d.video)).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = android.content.ClipData.newRawUri(d.name, u)
        return Intent.createChooser(i, d.head).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    // ---------- notifications ----------

    /** Shown even while Lumen is open: the person may be on another screen of it. */
    fun done(ctx: Context, l: List<TransDb.Work>, notes: List<String>) {
        val d = l.firstOrNull() ?: return
        val body = (if (l.size > 1) t("Файлов: ${l.size} · ", "Files: ${l.size} · ") else "") + (if (d.live) t("Живой голос", "Live voice") else t("Обычный голос", "Plain voice")) + " · " + "%.1f".format(l.sumOf { it.bytes } / 1_048_576.0) + t(" МБ", " MB") + " · " +
            (if (d.video) "Movies/Lumen" else "Music/Lumen") + notes.joinToString("") { "\n" + it.replaceFirstChar(Char::uppercase) }
        val id = 9900 + 3 * (d.uri.hashCode() and 0xFF)
        val b = Notify.builder(ctx, Notify.doneChannel())
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle((if (d.made.isEmpty()) t("✓ С переводом: ", "✓ Translated: ") else t("✓ Новый файл готов: ", "✓ The new file is ready: ")) + d.head)
            .setContentText(body.substringBefore('\n'))
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
        runCatching {
            val f = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            b.setContentIntent(Nav.pending(ctx, id + 2, TransActivity.intent(ctx, TransActivity.GALLERY)))
            if (l.size > 1) return@runCatching
            val open = PendingIntent.getActivity(ctx, id, viewIntent(ctx, d), f)
            @Suppress("DEPRECATION")
            b.addAction(Notification.Action.Builder(0, t("Открыть", "Open"), open).build())
            @Suppress("DEPRECATION")
            b.addAction(Notification.Action.Builder(0, t("Поделиться", "Share"), PendingIntent.getActivity(ctx, id + 1, shareIntent(ctx, d), f)).build())
        }.onFailure { L.w("dub", "notify intent: ${it.message}") }
        post(ctx, id, b)
    }

    fun failed(ctx: Context, label: String, e: Throwable) {
        L.w("dub", "failed: ${e.message}")
        val body = NetWait.message(e).take(300)
        val id = 9890
        post(ctx, id, Notify.builder(ctx, Notify.doneChannel())
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("✗ $label")
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(Nav.pending(ctx, id, TransActivity.intent(ctx, TransActivity.LOG))))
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
