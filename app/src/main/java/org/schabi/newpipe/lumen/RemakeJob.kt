/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.FutureTask

/** Settings of "Create a video from this one", apart from the settings of AI and of the Studio. */
object RemakePrefs {
    private val p get() = Lumen.prefs

    /** The author's own order of models, the best first; empty — the order of Lumen ([Remake.models]). */
    var order: List<String>
        get() = p.getString("remake_models", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(v) = p.edit().putString("remake_models", v.distinct().joinToString("\n")).apply()

    /** The subtitles follow every word found in the voice by [VoiceSync]; off = by the pauses. */
    var voiceSync: Boolean
        get() = p.getBoolean("remake_word_sync", false)
        set(v) = p.edit().putBoolean("remake_word_sync", v).apply()

    /** The author's own order of voice models; empty — [ROptions.voiceModel]. Only these are asked: no weaker voice comes unasked. */
    var voiceOrder: List<String>
        get() = p.getString("remake_voice_models", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(v) = p.edit().putString("remake_voice_models", v.distinct().joinToString("\n")).apply()

    /** The voice model that is wanted first; any other is a spare one. */
    val voiceBest: String get() = voiceOrder.firstOrNull() ?: GeminiVoice.BEST

    /** After the author's own models the spare ones of Lumen are asked too. */
    var spare: Boolean
        get() = p.getBoolean("remake_models_spare", true)
        set(v) = p.edit().putBoolean("remake_models_spare", v).apply()

    /** Models to ask in turn; [own] — [chosen] was picked for this very work and goes before the order. */
    fun models(chosen: String, proof: Boolean, own: Boolean = false): List<String> = Remake.ordered(order, spare, chosen, proof, own)

    /** What was typed last in every variant ([ROptions.mode]): switching between them loses nothing. */
    fun draft(mode: String): String = p.getString(if (mode == Remake.BY_VIDEO) "remake_last_prompt" else "remake_last_$mode", "") ?: ""
    fun setDraft(mode: String, s: String) = p.edit().putString(if (mode == Remake.BY_VIDEO) "remake_last_prompt" else "remake_last_$mode", s).apply()

    /** The choices of the last video: the next one starts from them. */
    var opt: ROptions
        get() {
            val d = ROptions()
            return ROptions(
                p.getString("remake_lang", "") ?: "", p.getInt("remake_quality", d.quality), p.getBoolean("remake_voice", true),
                GeminiVoice.voice(p.getString("remake_voice_name", d.voiceName) ?: d.voiceName).name, GeminiVoice.model(p.getString("remake_voice_model", d.voiceModel) ?: d.voiceModel),
                p.getInt("remake_original", d.original).coerceIn(0, 100), p.getString("remake_subs", d.subs) ?: d.subs, p.getString("remake_style", d.style) ?: d.style,
                p.getFloat("remake_sub_y", d.subY), p.getString("remake_model", d.model)?.ifBlank { null } ?: d.model,
                if (hasClip) p.getString("remake_clip", "end") ?: "end" else "", p.getLong("remake_clip_at", 0),
                p.getBoolean("remake_proofread", true), p.getString("remake_mode", Remake.BY_VIDEO) ?: Remake.BY_VIDEO, p.getBoolean("remake_fit", false),
                p.getInt("remake_proof_sec", Remake.PROOF_SEC), p.getBoolean("remake_by_shot", true), 0L, p.getString("remake_tail", "") ?: "",
                p.getFloat("remake_max_tempo", Remake.TEMPO.toFloat()).toDouble(), p.getBoolean("remake_by_shot_own", false),
                p.getString("remake_clip_trans", d.clipTrans) ?: d.clipTrans, p.getLong("remake_clip_trans_ms", d.clipTransMs),
                p.getString("remake_tone", "") ?: "", p.getString("remake_wish", "") ?: "", CastOpt.from(p.getString("remake_cast", null)),
                music = p.getString("remake_music", "") ?: "", musicVol = p.getInt("remake_music_vol", MusicMix.VOLUME)
            )
        }
        set(v) {
            p.edit().putString("remake_lang", v.lang).putInt("remake_quality", v.quality).putBoolean("remake_voice", v.voice).putString("remake_voice_name", v.voiceName)
                .putString("remake_voice_model", v.voiceModel).putInt("remake_original", v.original).putString("remake_subs", v.subs).putString("remake_style", v.style)
                .putFloat("remake_sub_y", v.subY).putString("remake_model", v.model).putBoolean("remake_proofread", v.proof).putString("remake_mode", v.mode).putBoolean("remake_fit", v.fit).putInt("remake_proof_sec", v.proofSec)
                .putBoolean("remake_by_shot", v.byShot).putString("remake_tail", v.tail)
                .putFloat("remake_max_tempo", v.maxTempo.toFloat()).putBoolean("remake_by_shot_own", v.byShotOwn)
                .putString("remake_clip_trans", v.clipTrans).putLong("remake_clip_trans_ms", v.clipTransMs)
                .putString("remake_tone", v.tone).putString("remake_wish", v.wish).putString("remake_cast", v.cast.json().toString())
                .putString("remake_music", v.tune).putInt("remake_music_vol", v.musicVol)
                .apply { if (hasClip) putString("remake_clip", v.clip).putLong("remake_clip_at", v.clipAtMs) }.apply()
        }

    // ---- the author's own clip, glued into every video ----
    val clipFile: File get() = File(RemakeJob.root, "clip.mp4")
    val hasClip: Boolean get() = clipFile.length() > 0
    val clipName: String get() = p.getString("remake_clip_name", "") ?: ""
    val clipMs: Long get() = if (hasClip) p.getLong("remake_clip_ms", 0) else 0

    /** The author's clip is a picture (made into a still video of [imageSec]). */
    val clipIsImage: Boolean get() = hasClip && p.getString("remake_clip_kind", "") == "image"
    private val imageFile: File get() = File(RemakeJob.root, "clip_image")
    var imageSec: Int
        get() = p.getInt("remake_clip_img_sec", 3)
        private set(v) = p.edit().putInt("remake_clip_img_sec", v).apply()
    val IMAGE_SECS = listOf(2, 3, 4, 5, 7, 10)

    /** The author's picture as a still video of [sec] seconds (worker thread). */
    fun makeImage(sec: Int) {
        val img = decode(imageFile.readBytes()) ?: error(t("Картинка не открывается", "The picture cannot be opened"))
        try {
            val tmp = File(RemakeJob.root, "clip_img.mp4")
            StudioEditRender.still(img, sec * 1000L, tmp)
            clipFile.delete()
            if (!tmp.renameTo(clipFile)) { tmp.copyTo(clipFile, overwrite = true); tmp.delete() }
        } finally {
            img.recycle()
        }
        imageSec = sec
        p.edit().putLong("remake_clip_ms", sec * 1000L).apply()
    }

    private fun decode(bytes: ByteArray): android.graphics.Bitmap? {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var k = 1
        while (maxOf(o.outWidth, o.outHeight) / k > 2160) k *= 2
        val b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = k }) ?: return null
        // a photo turned by its EXIF mark
        val deg = runCatching {
            when (android.media.ExifInterface(bytes.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }.getOrDefault(0)
        if (deg == 0) return b
        val r = android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(deg.toFloat()) }, true)
        if (r !== b) b.recycle()
        return r
    }

    /** Keeps a copy of the video or picture [uri] as the author's clip (worker thread); a file without video is refused. */
    fun setClip(ctx: Context, uri: Uri, name: String) {
        if (ctx.contentResolver.getType(uri)?.startsWith("image/") == true || name.lowercase().matches(Regex(".*\\.(jpe?g|png|webp|heic|heif|gif|bmp)$"))) {
            val bytes = (ctx.contentResolver.openInputStream(uri) ?: error(t("Картинка не открывается", "The picture cannot be opened"))).use { it.readBytes() }
            imageFile.writeBytes(bytes)
            makeImage(imageSec)
            p.edit().putString("remake_clip_name", name).putString("remake_clip_kind", "image")
                .apply { if (p.getString("remake_clip", "end").isNullOrEmpty()) putString("remake_clip", "end") }.apply()
            return
        }
        val tmp = File(RemakeJob.root, "clip.tmp")
        try {
            (ctx.contentResolver.openInputStream(uri) ?: error(t("Видео не открывается", "The video cannot be opened"))).use { i -> tmp.outputStream().use { i.copyTo(it) } }
            val pr = StudioEditRender.probe(tmp)
            clipFile.delete()
            if (!tmp.renameTo(clipFile)) tmp.copyTo(clipFile, overwrite = true)
            imageFile.delete()
            p.edit().putString("remake_clip_name", name).putLong("remake_clip_ms", pr.durMs).putString("remake_clip_kind", "video")
                // a clip just picked is meant to be used
                .apply { if (p.getString("remake_clip", "end").isNullOrEmpty()) putString("remake_clip", "end") }.apply()
        } finally {
            tmp.delete()
        }
    }

    fun removeClip() {
        clipFile.delete()
        imageFile.delete()
        p.edit().remove("remake_clip_name").remove("remake_clip_ms").remove("remake_clip_kind").apply()
    }
}

/**
 * Makes a video from another one in the background: Gemini watches the link → the video is downloaded → the lines are
 * voiced → an editor project is put together → export. Every step keeps its result in the history, so after an error
 * or a limit the work goes on from the same place without paying for the finished steps again.
 */
object RemakeJob {
    const val PREFIX = "remake:"
    private const val NOTE_ERR = 8890
    private val lock = Any()
    /** One export at a time: phones have few video encoders. */
    private val renderLock = Any()

    val root: File get() = File(Store.root, "remake").also { it.mkdirs() }
    private val listFile get() = File(root, "history.json")
    fun dir(id: String): File = File(root, id).also { it.mkdirs() }
    private fun source(id: String) = File(root, "$id/source.mp4")
    fun output(i: RItem): File? = i.file.takeIf { it.isNotEmpty() }?.let { File(root, it) }?.takeIf { it.exists() }

    // ---------- history ----------

    fun list(): List<RItem> = synchronized(lock) { if (listFile.exists()) Remake.fromJson(listFile.readText()) else emptyList() }
    fun get(id: String): RItem? = list().firstOrNull { it.id == id }

    private fun write(l: List<RItem>) {
        val tmp = File(root, "history.tmp")
        tmp.writeText(Remake.toJson(l))
        if (!tmp.renameTo(listFile)) tmp.copyTo(listFile, overwrite = true)
    }

    fun put(i: RItem): RItem = synchronized(lock) {
        val l = list().toMutableList()
        val at = l.indexOfFirst { it.id == i.id }
        if (at >= 0) l[at] = i else l.add(0, i)
        write(l)
        i
    }

    /** Removes the video from the history with its files and project; the copy in Movies stays. */
    fun remove(ctx: Context, id: String) {
        // the themes do not offer its source again
        get(id)?.let { i -> YtQuery.videoIdFromUrl(i.url)?.let { v -> runCatching { RemakeTopics.remember(listOf(SeenVideo(v, i.srcTitle, i.url))) } } }
        task(id)?.let { BgTasks.stop(it) }
        val i = get(id)
        synchronized(lock) { write(list().filter { it.id != id }) }
        if (id.isNotEmpty()) File(root, id).deleteRecursively()
        i?.project?.takeIf { it.isNotEmpty() }?.let { StudioEditStore.delete(ctx, it) }
    }

    fun task(id: String): BgTasks.Task? = BgTasks.find(PREFIX + id)

    // ---------- start ----------

    fun create(ctx: Context, url: String, prompt: String, opt: ROptions, durMs: Long = 0, caption: String = "", onEnd: (RItem?, Throwable?) -> Unit): RItem {
        val id = "r" + SimpleDateFormat("yyyyMMddHHmmssSSS", Locale.US).format(Date())
        val i = put(RItem(id, url, System.currentTimeMillis(), prompt, opt, durMs = durMs, caption = caption))
        go(ctx, id, onEnd)
        return i
    }

    private val proofing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val skipped: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Is the text of [id] being proofread now? */
    fun proofing(id: String) = id in proofing

    /** Goes on without the proofreading of [id]. */
    fun skipProof(id: String) { skipped += id }

    /** Goes on with [id] from its first unfinished step. */
    fun go(ctx: Context, id: String, onEnd: (RItem?, Throwable?) -> Unit = { _, _ -> }) {
        if (task(id) != null) return
        val app = ctx.applicationContext
        val key = PREFIX + id
        val label = t("Ролик: ", "Video: ") + (get(id)?.name.orEmpty().take(50))
        get(id)?.let { RemakeLog.i(id, "start · state ${it.state} · mode ${it.opt.mode} · model ${it.opt.model} · ${it.url}") }
        val task = BgTasks.run(app, key, label, RemakeActivity.intent(app, id), { task -> work(app, id, task, key) }, { e ->
            val stopped = e is CancellationException
            if (stopped) RemakeLog.i(id, "stopped") else RemakeLog.e(id, "failed: ${e.javaClass.simpleName}: ${e.message}", e)
            get(id)?.let { put(it.copy(error = if (stopped) t("Остановлено", "Stopped") else (e.message ?: e.javaClass.simpleName).take(500))) }
            if (!stopped) note(app, id, "✗ $label", (e.message ?: e.javaClass.simpleName).take(300), null)
            onEnd(null, e)
            RemakeBatch.ended(app, id, e)
        }) { i ->
            RemakeLog.i(id, "done · ${i.w}×${i.h} · ${i.bytes} B · took ${RemakeLog.took(i.tookMs)} · ${i.saved}")
            note(app, id, "✓ 🎬 " + i.name, (if (i.saved.isNotEmpty()) t("Сохранено: ", "Saved: ") + i.saved else t("Ролик готов", "The video is ready")) +
                (if (soundless(i)) t("\n⚠ Без звука оригинала: YouTube его не отдал", "\n⚠ Without the original sound: YouTube did not give it") else "") + Remake.madeBy(i).joinToString("") { (k, v) -> "\n$k: $v" }, output(i))
            YtQuery.videoIdFromUrl(i.url)?.let { v -> runCatching { RemakeUsed.set(v, true) } }
            onEnd(i, null)
            RemakeBatch.ended(app, id, null)
        }
        task.ownReport = true
    }

    /** The name of the music under [i] now, without marks; "" — none or picked by itself. */
    fun musicName(i: RItem): String = i.opt.tune.let { id ->
        if (id.isEmpty() || id == RetellMusic.AUTO || i.opt.musicVol <= 0) "" else MusicLib.track(id)?.name ?: if (RetellMusic.of(id) != null) MusicLib.name(id) else ""
    }

    /** Finds out the song of the source; [i] with it, or as it was when YouTube did not answer. Worker thread. */
    fun withSong(i: RItem): RItem {
        val v = YtQuery.videoIdFromUrl(i.url) ?: return i
        if (i.song.isNotEmpty()) return i
        return try {
            val s = ShortsCharts.songOf(v)
            RemakeLog.i(i.id, "song of the source: ${s?.name ?: "none"}")
            i.copy(song = s?.name ?: "-", songUrl = s?.url.orEmpty())
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            RemakeLog.w(i.id, "song of the source: ${e.message}")
            i
        }
    }

    /** New look, sound level, blurred areas or place of the author's clip for a video already voiced: no request to the AI. */
    fun rebuild(ctx: Context, id: String, opt: ROptions, areas: List<RArea>, onEnd: (RItem?, Throwable?) -> Unit = { _, _ -> }) {
        val i = get(id) ?: return
        val pl = i.plan
        // another reading speed: the voice is laid out again from the kept pieces, no request to Gemini
        val again = pl != null && opt.voice && opt.maxTempo != i.opt.maxTempo && i.project.isNotEmpty() &&
            File(StudioEditStore.dir(ctx, i.project), VOICE_SRC).exists()
        put(i.copy(opt = opt, areas = areas, state = "video", error = "", plan = if (again) Remake.unvoiced(pl) else pl,
            musicWas = if (opt.tune != i.opt.tune) musicName(i).ifEmpty { i.musicWas } else i.musicWas))
        // another motion: the pictures are put anew
        if (i.opt.mode == Remake.BY_NEWS && opt.lively != i.opt.lively && i.project.isNotEmpty())
            StudioEditStore.load(StudioEditStore.dir(ctx, i.project))?.let { p -> StudioEditStore.save(ctx, p.copy(blocks = p.blocks.filter { it.ask != Retell.MARK })) }
        else if (i.opt.mode == Remake.BY_NEWS && i.project.isNotEmpty() && (opt.head != i.opt.head || opt.headStyle != i.opt.headStyle || opt.headSrc != i.opt.headSrc))
            RemakeRetell.rehead(ctx, i, opt)
        go(ctx, id, onEnd)
    }

    /** Voices the video again: other [texts] of its lines, another voice or another reading. */
    fun revoice(ctx: Context, id: String, opt: ROptions, texts: List<String>, plan: RPlan? = null, onEnd: (RItem?, Throwable?) -> Unit = { _, _ -> }) {
        val i = get(id) ?: return
        // [plan] — the same lines with other roles and intonations
        val pl = (plan ?: i.plan ?: return go(ctx, id, onEnd)).let { p ->
            // what was turned off is not read from the earlier plan
            // and voices listed by hand are given to the roles anew
            val relisted = !opt.cast.auto && (i.opt.cast.auto || i.opt.cast.voices != opt.cast.voices)
            p.copy(roles = if (!opt.cast.on) emptyList() else if (relisted) VoiceCast.voiced(p.roles, opt.cast, opt.voiceName) else p.roles, lines = p.lines.map { it.copy(who = if (opt.cast.on) it.who else "", say = if (opt.cast.emote) it.say else "") })
        }
        val lines = pl.lines.mapIndexedNotNull { n, l -> texts.getOrElse(n) { l.text }.trim().takeIf { it.isNotEmpty() }?.let { l.copy(text = it) } }
        if (lines.isEmpty()) return
        if (i.project.isNotEmpty()) StudioEditStore.dir(ctx, i.project).listFiles()?.filter { it.name.startsWith("voice_raw_") || it.name.startsWith("voice_src") }?.forEach { it.delete() }
        put(i.copy(opt = opt, plan = Remake.unvoiced(pl.copy(lines = lines)), state = "plan", error = "", by = i.by - "voice" - "check"))
        go(ctx, id, onEnd)
    }

    private fun work(ctx: Context, id: String, task: BgTasks.Task, key: String): RItem {
        val pulse = RemakePulse(id, key).also { it.start() }
        try {
            return steps(ctx, id, task, pulse)
        } finally {
            pulse.stop()
        }
    }

    private fun steps(ctx: Context, id: String, task: BgTasks.Task, pulse: RemakePulse): RItem {
        val started = System.currentTimeMillis()
        fun say(s: String) = pulse.say(s)
        fun save(f: (RItem) -> RItem): RItem = put(f(get(id) ?: throw CancellationException()))
        var i = save { it.copy(error = "") }
        // the download reports only after Gemini has answered
        val seen = java.util.concurrent.atomic.AtomicBoolean(false)
        fun ready() = i.project.isNotEmpty() && StudioEditStore.load(StudioEditStore.dir(ctx, i.project)) != null

        // "Again with this video": the original downloaded before is taken from the earlier video, not from the network
        val src0 = source(id)
        if (!ready() && src0.length() <= 0) RemakeFind.reuse(list(), i)?.let { (from, file) ->
            say(t("Беру видео, скачанное раньше…", "Taking the video downloaded before…"))
            file.copyTo(src0, overwrite = true)
            RemakeLog.i(id, "original from ${from.id}: ${src0.length()} B, no download")
            if (i.durMs <= 0 && from.durMs > 0) i = save { it.copy(srcTitle = from.srcTitle, channel = from.channel, caption = from.caption, durMs = from.durMs) }
        }
        // YouTube now and then answers 403 to a fresh stream link: a new link a few seconds later usually works
        fun patient(what: String, quiet: () -> Boolean = { false }, f: () -> Unit) {
            var attempt = 0
            while (true) {
                try {
                    RemakeLog.step(id, what + if (attempt > 0) " · try ${attempt + 1}" else "") { f() }
                    return
                } catch (e: Exception) {
                    if (e is CancellationException || task.cancelled || attempt >= Remake.LOAD_WAITS.size || !Remake.loadAgain(e.message)) throw e
                    val wait = Remake.LOAD_WAITS[attempt++]
                    val site = if (InstaLink.isLink(i.url)) "Instagram" else "YouTube"
                    if (!quiet()) say(t("$site не отдал видео, пробую ещё раз через ${wait / 1000} с…", "$site refused the video, trying again in ${wait / 1000} s…"))
                    Thread.sleep(wait)
                }
            }
        }
        // a news: its text and pictures are the source, its length was chosen by the author
        val news = i.opt.mode == Remake.BY_NEWS
        if (news) RemakeRetell.read(i, ::say).let { a -> if (i.srcTitle.isBlank()) i = save { it.copy(srcTitle = a.title, channel = a.source) } }
        // Instagram: only downloaded and voiced over, Gemini never gets the video
        if (InstaLink.isLink(i.url) && !ready() && (src0.length() <= 0 || i.durMs <= 0)) {
            say(t("Смотрю, что за видео…", "Reading the video page…"))
            patient("instagram") {
                val post = InstaLoad.post(i.url)
                BgTasks.checkpoint()
                if (post.durMs > Remake.MAX_MS) error(tooLong())
                if (src0.length() <= 0) InstaLoad.download(post.video, src0, { task.cancelled }) { say(t("Качаю видео…", "Downloading the video…") + " $it/100") }
                val ms = StudioEditRender.probe(src0).durMs
                if (ms <= 0) error(t("Не удалось прочитать видео из Instagram", "Cannot read the video from Instagram"))
                if (ms > Remake.MAX_MS) error(tooLong())
                RemakeLog.i(id, "instagram ${post.code}: ${post.title} · ${post.author} · $ms ms · ${src0.length()} B")
                i = save { it.copy(srcTitle = post.title, channel = post.author, caption = post.caption.trim().take(1500), durMs = ms) }
            }
        }
        if (i.durMs <= 0) {
            say(t("Смотрю, что за видео…", "Reading the video page…"))
            val info = RemakeLog.step(id, "video page") { StreamInfo.getInfo(ServiceList.YouTube, i.url) }
            RemakeLog.i(id, "video: ${info.name} · ${info.uploaderName} · ${info.duration} s")
            val ms = info.duration * 1000
            if (ms <= 0) error(t("Прямые эфиры не поддерживаются — нужен обычный ролик", "Live streams are not supported — an ordinary video is needed"))
            if (ms > Remake.MAX_MS) error(tooLong())
            i = save { it.copy(srcTitle = info.name.orEmpty(), channel = info.uploaderName.orEmpty(), durMs = ms) }
        }
        if (!news && i.song.isEmpty()) withSong(i).let { x -> i = save { it.copy(song = x.song, songUrl = x.songUrl) } }
        BgTasks.checkpoint()
        // the download runs while Gemini is watching
        val src = source(id)
        val item = i
        seen.set(i.plan != null)
        fun fetch() = patient("download ${item.opt.quality}p", { !seen.get() }) {
            val r = BiteLoad.bite(item.url, 0, item.durMs, false, item.opt.quality, Bite.AUDIO_BEST, dir(id), { task.cancelled }) { m -> if (seen.get()) say(m) }
            if (!r.file.renameTo(src)) { r.file.copyTo(src, overwrite = true); r.file.delete() }
            RemakeLog.i(id, "downloaded ${src.length()} B")
        }
        val load = if (news || ready() || src.length() > 0) null else FutureTask { fetch() }.also { f -> Thread(f, "lumen-remake-load").apply { isDaemon = true; start() } }

        if (i.plan == null) i = analyse(i, ::save, ::say)
        else RemakeLog.i(id, "lines from before: ${i.plan?.lines?.size}")
        seen.set(true)
        load?.let {
            say(t("Качаю видео…", "Downloading the video…"))
            while (!it.isDone) { BgTasks.checkpoint(); Thread.sleep(200) }
            try { it.get() } catch (e: java.util.concurrent.ExecutionException) {
                val cause = e.cause ?: e
                // it failed while Gemini was still thinking: the link may be fresh again by now
                if (cause is CancellationException || !Remake.loadAgain(cause.message)) throw cause
                RemakeLog.w(id, "download failed while Gemini worked, once more")
                fetch()
            }
        }
        BgTasks.checkpoint()
        if (!ready()) {
            say(t("Собираю проект…", "Putting the project together…"))
            if (news && src.length() <= 0) RemakeLog.step(id, "background") { RemakeRetell.base(i, src) }
            val p = RemakeLog.step(id, "project") { StudioEditStore.create(ctx, src, emptyList()) }
            RemakeLog.i(id, "project ${p.id} · ${p.w}×${p.h} · ${p.durMs} ms")
            src.delete()
            // a new project has no voice files yet
            i = try {
                save { it.copy(project = p.id, w = p.w, h = p.h, durMs = p.durMs, plan = it.plan?.let { pl -> Remake.unvoiced(pl) }) }
            } catch (e: Throwable) {
                StudioEditStore.delete(ctx, p.id)
                throw e
            }
        }
        val pdir = StudioEditStore.dir(ctx, i.project)
        if (i.opt.voice && i.plan!!.lines.none { it.lenMs > 0 } && Remake.needsCast(i.plan!!, i.opt)) i = RemakeLog.step(id, "roles") { giveRoles(i, ::save, ::say) }
        BgTasks.checkpoint()
        if (i.opt.voice && i.plan!!.lines.none { it.lenMs > 0 }) i = RemakeLog.step(id, "voice") { voice(ctx, i, pdir, ::save, ::say) }
        BgTasks.checkpoint()
        // pictures the author changed in the full editor stay until the voice is made anew
        if (news && StudioEditStore.load(pdir)!!.blocks.none { it.ask == Retell.MARK }) RemakeLog.step(id, "pictures") { RemakeRetell.place(ctx, i) }
        if (soundless(i)) fetchSound(i, File(pdir, StudioEditStore.BASE), task, ::say)

        say(t("Монтирую…", "Editing…"))
        val clip = File(pdir, Remake.CLIP_FILE)
        val withClip = i.opt.clip.isNotEmpty() && RemakePrefs.hasClip
        if (withClip) RemakePrefs.clipFile.copyTo(clip, overwrite = true)
        val words = StudioEditStore.words(ctx, i.project)
        val clipMs = if (withClip) StudioEditRender.probe(clip).durMs else 0
        RemakeLog.i(id, "edit · clip ${if (withClip) "${i.opt.clip} $clipMs ms" else "none"} · areas ${i.areas.size} · words ${words.size} · subs ${i.opt.subs} · original ${i.opt.original}%")
        val p = Remake.dress(StudioEditStore.load(pdir)!!, i.opt, i.plan!!.lines, words, i.areas, clipMs).let { RemakeRetell.music(i, it, pdir) }
        StudioEditStore.save(ctx, p)
        if (!withClip) clip.delete()

        val out = File(dir(id), "video_" + SimpleDateFormat("HHmmss", Locale.US).format(Date()) + ".mp4")
        try {
            synchronized(renderLock) {
                BgTasks.checkpoint()
                RemakeLog.step(id, "render ${p.w}×${p.h}") { StudioEditRender.render(p, pdir, words, StudioPrefs.accent, StudioEditStore.styleDir(ctx), out, maxOf(p.w, p.h), { task.cancelled }) { say(t("Сборка ролика: ", "Building the video: ") + it) } }
            }
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
        say(t("Сохраняю в галерею…", "Saving to the gallery…"))
        val name = Studio.fileName(i.name, SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()))
        val saved = runCatching { StudioJob.saveToMovies(ctx, out, name) }.getOrElse { RemakeLog.w(id, "save to gallery: ${it.message}", it); "" }
        val pr = StudioEditRender.probe(out)
        output(i)?.takeIf { it != out }?.delete()
        return save { it.copy(state = "done", error = "", file = id + "/" + out.name, saved = saved, w = pr.w, h = pr.h, bytes = out.length(), tookMs = it.tookMs + System.currentTimeMillis() - started) }
    }

    /** The original should be heard in [i], but its video was downloaded without sound. */
    fun soundless(i: RItem): Boolean {
        // Instagram gives the video together with its sound: a silent one was silent there
        if (i.opt.original <= 0 || i.project.isEmpty() || i.opt.mode == Remake.BY_NEWS || InstaLink.isLink(i.url)) return false
        val base = File(StudioEditStore.dir(Lumen.app, i.project), StudioEditStore.BASE)
        return base.exists() && !BiteLoad.hasSound(base)
    }

    /**
     * The sound comes from YouTube as a stream of its own, and a refusal of it alone leaves the video silent: it is asked
     * for again here with fresh links. Without it the video is still made, and the screen says so ([soundless]).
     */
    private fun fetchSound(i: RItem, base: File, task: BgTasks.Task, say: (String) -> Unit) {
        var attempt = 0
        while (true) {
            BgTasks.checkpoint()
            say(t("Качаю звук оригинала…", "Downloading the original sound…"))
            try {
                val got = RemakeLog.step(i.id, "original sound · try ${attempt + 1}") {
                    BiteLoad.addSound(i.url, base, StudioEditRender.probe(base).durMs, { task.cancelled }) { say(it) }
                }
                if (got) RemakeLog.i(i.id, "original sound added: ${base.length()} B")
                else RemakeLog.w(i.id, "YouTube offers no sound for this video")
                return
            } catch (e: Exception) {
                if (e is CancellationException || e is InterruptedException || task.cancelled) throw e
                RemakeLog.w(i.id, "original sound failed: ${e.javaClass.simpleName}: ${e.message}")
                if (attempt >= Remake.LOAD_WAITS.size || !Remake.loadAgain(e.message)) return
                Thread.sleep(Remake.LOAD_WAITS[attempt++])
            }
        }
    }

    private fun tooLong() = t("Видео длиннее 10 минут. Откусите нужный кусок или возьмите ролик короче.", "The video is longer than 10 minutes. Take a shorter one.")

    /**
     * Asks the [models] in turn. A model that answers with an error of its own (limit, overload), drops the connection
     * or keeps silent longer than [Remake.askLimitMs] gives way to the next one: an overloaded Gemini used to hold a
     * video for 5 minutes and then fail it.
     */
    fun <T> ask(id: String, what: String, models: List<String>, by: (String) -> Unit = {}, call: (String) -> T): T {
        var first: Exception? = null
        val limit = Remake.askLimitMs(what)
        for ((k, m) in models.withIndex()) {
            BgTasks.checkpoint()
            val t0 = System.currentTimeMillis()
            RemakeLog.i(id, "→ $what · $m")
            val owner = BgTasks.current()
            // the key that answered is known in the thread that asked
            val f = FutureTask { BgTasks.adopt(owner); Llm.wanting(models.first()) { call(m) } to GeminiPool.used }
            Thread(f, "lumen-remake-ask").apply { isDaemon = true; start() }
            try {
                while (!f.isDone) {
                    if (owner?.cancelled == true) { f.cancel(true); throw CancellationException() }
                    if (k < models.lastIndex && System.currentTimeMillis() - t0 > limit) {
                        f.cancel(true)
                        throw java.util.concurrent.TimeoutException(t("нет ответа ${limit / 1000} с", "no answer in ${limit / 1000} s"))
                    }
                    Thread.sleep(200)
                }
                val (r, key) = try { f.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
                by(Remake.by(m, key))
                RemakeLog.i(id, "← $what · $m · $key · ${RemakeLog.took(System.currentTimeMillis() - t0)}")
                return r
            } catch (e: LlmException) {
                RemakeLog.w(id, "✗ $what · $m · ${RemakeLog.took(System.currentTimeMillis() - t0)} · HTTP ${e.code}: ${e.message?.take(300)}")
                if (!Remake.nextModel(e.code)) throw e
                if (first == null) first = e
            } catch (e: CancellationException) {
                throw e
            } catch (e: java.util.concurrent.TimeoutException) {
                RemakeLog.w(id, "✗ $what · $m · ${RemakeLog.took(System.currentTimeMillis() - t0)} · ${e.message}, next model")
                if (first == null) first = e
            } catch (e: java.io.IOException) {
                RemakeLog.w(id, "✗ $what · $m · ${RemakeLog.took(System.currentTimeMillis() - t0)} · ${e.javaClass.simpleName}: ${e.message}, next model")
                if (first == null) first = e
            }
        }
        throw first ?: LlmException("?")
    }

    /** Gemini's lines, proofread, with the author's ending at the end (said as typed, never proofread). */
    private fun analyse(i: RItem, save: ((RItem) -> RItem) -> RItem, say: (String) -> Unit): RItem {
        val made = analyseLines(i, save, say)
        if (i.opt.tail.isBlank() || i.opt.mode == Remake.BY_TEXT) return made
        val p = made.plan ?: return made
        RemakeLog.i(i.id, "author's ending at ${Remake.tailMs(i.opt.tail, i.durMs)} ms before the end: ${i.opt.tail.take(80)}")
        return save { it.copy(plan = Remake.withTail(p, i.opt.tail, i.durMs)) }
    }

    private fun analyseLines(i: RItem, save: ((RItem) -> RItem) -> RItem, say: (String) -> Unit): RItem {
        if (i.opt.mode == Remake.BY_NEWS) return RemakeRetell.lines(i, save, say)
        // Instagram: Gemini does not see the video (its file would cost many tokens), a request has only text in it
        val blind = InstaLink.isLink(i.url)
        if (blind && i.opt.mode == Remake.BY_DUB) error(Remake.noDub())
        if (blind && Remake.asTyped(i.prompt, i.opt, i.durMs)) {
            RemakeLog.i(i.id, "the ready text is laid out on the phone, no request")
            return save { it.copy(plan = Remake.layOut(Remake.phrases(i.prompt), i.durMs), state = "plan") }
        }
        if (blind && i.opt.mode == Remake.BY_VIDEO && i.prompt == Remake.PLAIN && i.caption.none { it.isLetterOrDigit() })
            error(t("У этого ролика Instagram нет подписи, а само видео Gemini не смотрит. Напишите, о чём рассказать, или вставьте готовый текст.",
                "This Instagram video has no caption, and Gemini does not watch it. Write what to tell about or paste a ready text."))
        val shots = i.opt.shots && !blind
        if (Llm.geminiKey() == null) error(t("Нужен ключ Gemini: Настройки → ИИ → Google Gemini.", "A Gemini key is needed: Settings → AI → Google Gemini."))
        val ui = if (Settings.lang == "ru") "Русский" else "Английский"
        val own = i.opt.mode == Remake.BY_TEXT
        val phrases = if (own) Remake.phrases(i.prompt) else emptyList()
        val shorten = own && Remake.tooLong(i.prompt, i.durMs)
        if (shorten && !i.opt.fit) error(t("Ваш текст — примерно на ${Remake.speechMs(i.prompt) / 1000} с речи, а видео длится ${i.durMs / 1000} с. Сократите текст, возьмите видео длиннее или разрешите сократить.",
            "Your text takes about ${Remake.speechMs(i.prompt) / 1000} s to say, the video lasts ${i.durMs / 1000} s. Shorten the text, take a longer video or allow shortening."))
        say(if (blind) t("Готовлю текст, видео в Gemini не отправляется…", "Preparing the text, the video does not go to Gemini…")
        else if (own) t("Gemini смотрит видео и раскладывает ваш текст по кадрам…", "Gemini is watching the video and laying your text over the shots…")
        else t("Gemini смотрит видео и пишет реплики…", "Gemini is watching the video and writing the lines…"))
        val auto = i.opt.voice && i.opt.tone == Remake.TONE_AUTO
        val dub = i.opt.mode == Remake.BY_DUB
        val cast = if (i.opt.voice) i.opt.cast else CastOpt()
        val comic = if (own) "" else VoiceCast.comicRule(i.opt.cast.comic)
        val text = (if (own) Remake.placePrompt(Prompts.get(Remake.promptKey(i.opt.mode)), phrases, i.srcTitle, i.durMs, i.opt.lang, shorten, ui)
        else Remake.prompt(Prompts.get(Remake.promptKey(i.opt.mode)), i.prompt, i.srcTitle, i.channel, i.durMs, i.opt.lang, ui) +
            Remake.langRule(i.opt.lang) + (if (shots) Remake.SHOT_RULE else "") + Remake.tailRule(i.opt.tail, i.durMs)) + comic + VoiceCast.rule(cast, original = !blind && (dub || i.opt.mode == Remake.BY_VIDEO)) +
            (if (auto) Remake.MANNER_RULE else "") + if (blind) Remake.blindRule(i.caption) else ""
        save { it.copy(sent = text) }
        val url = YtQuery.videoIdFromUrl(i.url)?.let { "https://www.youtube.com/watch?v=$it" } ?: i.url.takeIf { !blind }
        val none = if (dub) t("Gemini не услышал в этом видео речи, переводить нечего. Попробуйте вариант «По смыслу видео».", "Gemini heard no speech in this video, there is nothing to translate. Try \"By the video\".")
        else t("Gemini не прислал реплики. Нажмите «Продолжить» или измените промпт.", "Gemini sent no lines. Tap \"Continue\" or change the prompt.")
        var textBy = ""
        val (r, plan) = ask(i.id, "lines", RemakePrefs.models(Remake.hearing(i.opt.mode, i.opt.model), false), { textBy = it }) { m ->
            val a = Llm.complete(Provider.GEMINI, m, if (blind) Remake.BLIND_SYSTEM else Remake.SYSTEM, text, json = true, fileUri = url, maxTokens = 32_000, task = Remake.TASK,
                media = MediaOpts(fps = Remake.fps(i.durMs), thinkingLevel = "low"), neighbours = false,
                schema = (if (own) Remake.placeSchema(i.opt.lang.isBlank() && !shorten, if (shorten) 1 else phrases.size) else if (shots) Remake.SHOT_SCHEMA else Remake.SCHEMA)
                    .let { s -> VoiceCast.withCast(if (auto) Remake.withManner(s) else s, cast) })
            // an answer without lines is as good as none: the next model is asked
            val got = if (own) Remake.parsePlaced(a.text, phrases, i.durMs, i.opt.lang, shorten) else Remake.parse(a.text, i.durMs, shots)
            if (got == null) RemakeLog.w(i.id, "no lines in the answer of $m (${a.text.length} chars): ${a.text.take(1500)}")
            a to (got?.let { Remake.cast(it, i.opt) } ?: throw LlmException(none, code = 500))
        }
        RemakeLog.i(i.id, "plan · ${plan.lines.size} lines · ${plan.scenes.size} shots · lang ${plan.lang} · tokens ${r.inTokens}/${r.outTokens}")
        val made = save { it.copy(plan = plan, state = "plan", usedModel = r.model, inTok = r.inTokens, outTok = r.outTokens, by = mapOf("text" to textBy)) }
        // the author's own words are not corrected
        // the switch of the section decides, whatever the video was started with
        if (!RemakePrefs.opt.proof || (own && !shorten && plan.lines.map { it.text } == phrases)) {
            if (!RemakePrefs.opt.proof) RemakeLog.i(i.id, "proofreading off in the settings")
            return made
        }
        say(t("Вычитываю текст…", "Proofreading the text…"))
        // the author's own content is not about the video: its description would only lead the text astray
        val about = if (i.opt.mode == Remake.BY_VIDEO || dub) plan else plan.copy(summary = "видео — только картинка под текст, говорить о нём не нужно")
        val task = Remake.proofPrompt(Prompts.get("remake_proof"), if (own) "авторский текст: смысл, имена, цифры и порядок мыслей не менять"
            else i.prompt + (if (dub) "\nЭто перевод чужой речи: реплики разных людей не сглаживай в один текст, смысл сказанного не меняй." else "") + comic, about, ui)
        // optional: an overloaded Gemini may keep a request for minutes, the draft is good enough to go on
        val proofBy = java.util.concurrent.atomic.AtomicReference("")
        val job = FutureTask {
            ask(i.id, "proofread", RemakePrefs.models(i.opt.model, true), { proofBy.set(it) }) { m -> Llm.complete(Provider.GEMINI, m, Remake.PROOF_SYSTEM, task, json = true, maxTokens = 16_000, task = "remake_proof",
                media = MediaOpts(thinkingLevel = "medium"), schema = Remake.PROOF_SCHEMA, neighbours = false) }
        }
        proofing += i.id
        skipped -= i.id
        val t0 = System.currentTimeMillis()
        Thread(job, "lumen-remake-proof").apply { isDaemon = true; start() }
        try {
            while (!job.isDone) {
                BgTasks.checkpoint()
                val long = System.currentTimeMillis() - t0
                val off = !RemakePrefs.opt.proof
                if (off || i.id in skipped || (i.opt.proofSec > 0 && long > i.opt.proofSec * 1000L)) {
                    RemakeLog.w(i.id, "proofreading " + (if (off) "turned off in the settings" else if (i.id in skipped) "skipped by the author" else "took too long") + " after ${RemakeLog.took(long)}: the draft goes on")
                    return made
                }
                Thread.sleep(250)
            }
            val a = try { job.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
            val fixed = Remake.proofread(plan, a.text)
            RemakeLog.i(i.id, "proofread · ${plan.lines.zip(fixed.lines).count { (x, y) -> x.text != y.text }} of ${plan.lines.size} lines changed")
            return save { it.copy(plan = fixed, sent = text + "\n\n— — —\n" + task, inTok = r.inTokens + a.inTokens, outTok = r.outTokens + a.outTokens, by = it.by + ("proof" to proofBy.get())) }
        } catch (e: Exception) {
            if (e is CancellationException || e is InterruptedException) throw e
            RemakeLog.w(i.id, "proofreading failed, the draft goes on: ${e.javaClass.simpleName}: ${e.message}")
            return made
        } finally {
            job.cancel(true)
            proofing -= i.id
            skipped -= i.id
        }
    }

    /** Roles, voices and intonations for a text that has none yet: a request without the video. */
    private fun giveRoles(i: RItem, save: ((RItem) -> RItem) -> RItem, say: (String) -> Unit): RItem {
        val p = i.plan!!
        val at = p.lines.indices.filter { p.lines[it].detail != Remake.TAIL }
        say(t("Gemini раздаёт роли и интонации…", "Gemini is giving out the roles and intonations…"))
        // roles that are there already are kept, only the intonations are missing
        val who = at.map { p.lines[it].who }
        val o = i.opt.cast
        val text = VoiceCast.givePrompt(Prompts.get("voice_cast"), at.map { k -> p.lines[k].let { l -> l.text + if (l.detail.isBlank()) "" else " (в кадре: ${l.detail})" } }, o, p.summary, who)
        var by = ""
        val g = ask(i.id, "roles", RemakePrefs.models(i.opt.model, true), { by = it }) { m ->
            val a = Llm.complete(Provider.GEMINI, m, VoiceCast.SYSTEM, text, json = true, maxTokens = 16_000, task = "remake_cast",
                media = MediaOpts(thinkingLevel = "low"), schema = VoiceCast.giveSchema(o), neighbours = false)
            VoiceCast.given(a.text, at.size, o, who) ?: throw LlmException(t("Gemini не раздал роли. Нажмите «Продолжить» или выключите многоголосый режим.", "Gemini gave out no roles. Tap \"Continue\" or turn off several voices."), code = 500)
        }
        val lines = p.lines.toMutableList()
        at.forEachIndexed { n, k -> lines[k] = lines[k].copy(who = g.who[n], say = g.say[n].ifEmpty { lines[k].say }) }
        val roles = g.roles.map { r -> VoiceCast.roleOf(p.roles, r.name) ?: r }
        val done = if (p.roles.isNotEmpty()) p.copy(lines = lines) else Remake.cast(p.copy(lines = lines, roles = roles), i.opt)
        RemakeLog.i(i.id, "roles: " + done.roles.joinToString { "${it.name} → ${it.voice}" })
        return save { it.copy(plan = done, by = it.by + ("cast" to by)) }
    }

    /** Voices the lines, usually with one request, and puts every line on its shot. */
    private fun voice(ctx: Context, i: RItem, pdir: File, save: ((RItem) -> RItem) -> RItem, say: (String) -> Unit): RItem {
        val lines = i.plan!!.lines
        val texts = lines.map { it.text }
        val lang = i.opt.lang.ifBlank { i.plan!!.lang }
        val spoken = texts.map { Remake.spoken(it, lang) }
        val chunks = Remake.chunks(i.plan!!, i.opt.voiceName)
        // intonations stand before the lines and are never spoken
        val marked = spoken.mapIndexed { n, s -> VoiceCast.marked(s, lines[n].say) }
        val marks = lines.map { it.say }.filter { it.isNotEmpty() }.distinct().joinToString(", ")
        if (i.plan!!.roles.isNotEmpty()) RemakeLog.i(i.id, "voices: " + i.plan!!.roles.joinToString { "${it.name} → ${it.voice}" })
        fun sent(c: GeminiVoice.Chunk, plain: Boolean) = GeminiVoice.text(if (plain) spoken else marked, c)
        val style = Remake.voiceStyle(i.opt, i.plan!!.manner, lang)
        if (style.isNotEmpty()) RemakeLog.i(i.id, "wishes for the voice: ${style.trim()}")
        var used = i.voiceUsed
        var off = i.wishOff
        // what read each part, and what listened to it
        var voiceBy = ""
        var checkBy = ""
        fun ask(c: GeminiVoice.Chunk, st: String, head: String, plain: Boolean = false): Pair<ShortArray, Int> = GeminiVoice.audio(
            Llm.speech(sent(c, plain), c.voice, i.opt.voiceModel, st, "remake_voice", careful = true, order = RemakePrefs.voiceOrder) { m ->
                // only "Auto" slips to a weaker model by itself
                if (m != RemakePrefs.voiceBest && (i.opt.voiceModel == GeminiVoice.AUTO || RemakePrefs.voiceOrder.isNotEmpty())) {
                    say("⚠ " + t("Озвучивает запасная модель ", "A spare voice model is reading: ") + GeminiVoice.shortName(m) + "…")
                    RemakeLog.w(i.id, "spare voice model: $m")
                } else say(head)
            }).also { used = Llm.speechUsed; voiceBy = Remake.by(used, GeminiPool.used); off = st.isNotEmpty() && !GeminiVoice.obeys(used) }
        val pieces = arrayOfNulls<Remake.Piece>(lines.size)
        var rate = 24_000
        // the lines voiced before, unstretched: only laid out again (another reading speed)
        val kept = keptVoice(pdir, texts)
        if (kept != null) {
            rate = kept.first
            kept.second.forEachIndexed { n, p -> pieces[n] = p }
            RemakeLog.i(i.id, "voice laid out again from the kept pieces · max tempo ${i.opt.maxTempo}")
        } else chunks.forEachIndexed { k, c ->
            val head = t("Озвучиваю ", "Voicing ") + "${k + 1}/${chunks.size}…"
            say(head)
            // a chunk voiced before an error is not asked for again
            val f = File(pdir, "voice_raw_$k.wav")
            val t0 = System.currentTimeMillis()
            voiceBy = ""
            val (raw, r) = f.takeIf { it.length() > 44 }?.let { Studio.readWav(it.readBytes()) }
                ?: try { ask(c, style, head) } catch (e: LlmException) {
                    if (e.code != GeminiVoice.NO_AUDIO || style.isEmpty() && marks.isEmpty()) throw e
                    RemakeLog.w(i.id, "${e.message}: once more without the wishes for the voice")
                    ask(c, "", head, plain = true).also { off = true }
                }.let { a ->
                    val ms = Studio.durationMs(a.first.size, a.second)
                    if (off && marks.isEmpty() || style.isEmpty() && marks.isEmpty()) return@let a
                    // wishes read before the text are cut off below; what is left is listened to
                    val clean = (if (RemakePrefs.voiceSync) VoiceSync.chunk(texts, c, a.first, a.second, lang, style) else null)?.pcm
                    val said = GeminiVoice.text(spoken, c)
                    val long = clean == null && Remake.wishHeard(ms, said)
                    if (!long) say(t("Проверяю озвучку…", "Checking the voice…"))
                    if (!long && !wishRead(i.id, clean ?: a.first, a.second, "$style $marks", said) { checkBy = it }) a else {
                        RemakeLog.w(i.id, if (long) "$ms ms is too long for this text: the wishes were probably read aloud, once more without them" else "the wishes were read aloud, once more without them")
                        ask(c, "", head, plain = true).also { off = true }
                    }
                }.also { (d, dr) -> wav(f, d, dr) }
            // kept at once: after an error the finished parts are not asked for again
            if (voiceBy.isNotEmpty()) save { x ->
                val before = if (k == 0) emptyList() else x.by["voice"].orEmpty().split("; ").filter { it.isNotBlank() }
                x.copy(by = x.by + ("voice" to (before + voiceBy).distinct().joinToString("; ")) + (if (checkBy.isEmpty()) emptyMap() else mapOf("check" to checkBy)))
            }
            RemakeLog.i(i.id, "voice ${k + 1}/${chunks.size} · ${voiceBy.ifEmpty { "voiced before" }} · ${c.voice} · ${c.scenes.size} lines · ${Studio.durationMs(raw.size, r)} ms of speech · ${RemakeLog.took(System.currentTimeMillis() - t0)}")
            if (k == 0) rate = r
            val pcm = if (r == rate) raw else Studio.resample(raw, r, rate)
            val t1 = System.currentTimeMillis()
            val sync = if (RemakePrefs.voiceSync) VoiceSync.chunk(texts, c, pcm, rate, lang, style) else null
            if (RemakePrefs.voiceSync) RemakeLog.i(i.id, (if (sync == null) "words not found in the voice, placed by the pauses" else "words found in the voice" +
                if (sync.lead > 0) ", the wishes were read aloud: ${sync.lead} ms cut off" else "") + " · ${System.currentTimeMillis() - t1} ms of work")
            (if (sync != null) Remake.cut(sync, rate) else Remake.cut(texts, c, pcm, rate, spoken)).forEachIndexed { j, p -> pieces[c.scenes[j]] = p }
        }
        val idx = lines.indices.filter { (pieces[it]?.pcm?.size ?: 0) > 0 }
        val news = i.opt.mode == Remake.BY_NEWS
        if (idx.isEmpty()) error(t("Gemini не вернул речь. Попробуйте другой голос.", "Gemini returned no speech. Try another voice."))
        if (kept == null) keepVoice(pdir, texts, pieces, rate)
        val total = i.durMs
        // a retelling has no shots to wait for: no long pauses inside the lines or between them
        if (news) idx.forEach { pieces[it] = RetellMotion.tight(pieces[it]!!, rate) }
        val lens = idx.map { Studio.durationMs(pieces[it]!!.pcm.size, rate) }
        val slots = if (news) RetellMotion.pack(lens, total, i.opt.maxTempo) else Remake.place(idx.map { lines[it] }, lens, total, i.opt.maxTempo)
        lines.forEachIndexed { n, l -> RemakeLog.i(i.id, "line ${n + 1}: ${l.text}" + if (spoken[n] != l.text) " ⇒ said as: ${spoken[n]}" else "") }
        slots.lastOrNull()?.let { if (it.startMs + it.lenMs > total) RemakeLog.w(i.id, "the voice is ${it.startMs + it.lenMs - total} ms longer than the video: its last picture stands still") }
        if (idx.size < lines.size) RemakeLog.w(i.id, "no speech for lines ${lines.indices.filter { it !in idx }.map { it + 1 }}")
        RemakeLog.i(i.id, "placed: " + slots.joinToString(" ") { "${it.startMs}+${it.lenMs}×" + "%.2f".format(Locale.US, it.tempo) })
        var p = Remake.withoutClip(StudioEditStore.load(pdir)!!)
        // the pictures of a news follow the voice: they are placed again after it
        p = p.copy(blocks = p.blocks.filterNot { Remake.isVoice(it) || it.ask == Retell.MARK })
        val words = ArrayList<SWord>()
        val done = lines.toMutableList()
        idx.forEachIndexed { n, li ->
            val pc = pieces[li]!!
            val s = slots[n]
            val name = "voice_$li.wav"
            wav(File(pdir, name), Studio.normalize(Remake.stretch(pc.pcm, rate, s.tempo)), rate)
            p = p.copy(blocks = p.blocks + EBlock(StudioEdit.nextId(p.blocks), EditMusic.KIND, s.startMs, maxOf(StudioEdit.MIN_MS, s.lenMs),
                animIn = "none", animOut = "none", text = "🎙 " + lines[li].text.take(40), file = name, ask = Remake.VOICE))
            words += Remake.wordsAt(pc, s)
            done[li] = lines[li].copy(atMs = s.startMs, lenMs = s.lenMs)
        }
        File(pdir, StudioEditStore.WORDS).writeText(StudioMix.wordsJson(words))
        StudioEditStore.save(ctx, p)
        pdir.listFiles()?.filter { it.name.startsWith("voice_raw_") }?.forEach { it.delete() }
        if (off) RemakeLog.w(i.id, "the wishes for the voice were not applied by $used")
        return save { it.copy(state = "voice", plan = it.plan!!.copy(lines = done), voiceUsed = used, wishOff = off) }
    }

    /** Index of the unstretched voice pieces: texts, rate and the words of every line. */
    const val VOICE_SRC = "voice_src.json"

    private fun keepVoice(pdir: File, texts: List<String>, pieces: Array<Remake.Piece?>, rate: Int) = runCatching {
        val a = org.json.JSONArray()
        texts.forEachIndexed { n, t ->
            val p = pieces[n]
            if (p != null && p.pcm.isNotEmpty()) wav(File(pdir, "voice_src_$n.wav"), p.pcm, rate)
            a.put(org.json.JSONObject().put("text", t).put("words", if (p == null) "[]" else StudioMix.wordsJson(p.words)).put("has", p != null && p.pcm.isNotEmpty()))
        }
        File(pdir, VOICE_SRC).writeText(org.json.JSONObject().put("rate", rate).put("lines", a).toString())
    }

    /** The kept pieces when they were voiced from exactly [texts]; null — voice again. */
    private fun keptVoice(pdir: File, texts: List<String>): Pair<Int, List<Remake.Piece?>>? = runCatching {
        val o = org.json.JSONObject(File(pdir, VOICE_SRC).readText())
        val a = o.getJSONArray("lines")
        if (a.length() != texts.size) return null
        val out = texts.indices.map { n ->
            val l = a.getJSONObject(n)
            if (l.optString("text") != texts[n]) return null
            if (!l.optBoolean("has")) null else {
                val f = File(pdir, "voice_src_$n.wav")
                val (pcm, _) = Studio.readWav(f.readBytes()) ?: return null
                Remake.Piece(pcm, StudioMix.wordsFromJson(l.optString("words")))
            }
        }
        o.getInt("rate") to out
    }.getOrNull()

    /** Listens to the speech: are the wishes for the voice in it? Nobody to listen — the speech is taken as it is. */
    private fun wishRead(id: String, pcm: ShortArray, rate: Int, style: String, text: String, by: (String) -> Unit): Boolean {
        val heard = VoiceEar.listen(pcm, rate, Remake.VOICE_CHECK) { RemakeLog.w(id, it) } ?: return false
        by(Remake.by(heard.model, GeminiPool.used))
        val bad = GeminiVoice.leaked(heard.text, style, text)
        RemakeLog.i(id, "voice checked by ear · ${heard.model} · " + (if (bad) "wishes heard" else "clean") + " · " + heard.text.replace(Regex("\\s+"), " ").take(2000))
        return bad
    }

    private fun wav(f: File, pcm: ShortArray, rate: Int) {
        val b = java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(pcm)
        f.outputStream().use { it.write(Studio.wavHeader(pcm.size * 2, rate)); it.write(b.array()) }
    }

    // ---------- notification ----------

    private fun note(ctx: Context, id: String, title: String, body: String, file: File?) {
        val n = NOTE_ERR + 1 + (id.hashCode() and 0x3FF)
        val b = Notify.builder(ctx, Notify.doneChannel())
            .setSmallIcon(if (file != null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body)).setAutoCancel(true)
            .setContentIntent(Nav.pending(ctx, n, RemakeActivity.intent(ctx, id)))
        if (file != null) runCatching {
            val uri = StudioJob.uriOf(ctx, file)
            val share = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            @Suppress("DEPRECATION")
            b.addAction(Notification.Action.Builder(0, t("Поделиться", "Share"),
                PendingIntent.getActivity(ctx, n, share, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
        }
        Notify.channels(ctx)
        try {
            ctx.getSystemService(NotificationManager::class.java).notify(n, b.build())
        } catch (x: SecurityException) {
            // notifications permission not granted
        }
    }
}
