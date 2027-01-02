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

/**
 * "Download with a translation" in the background: the voice of Yandex, the video as YouTube keeps it, both sounds mixed,
 * one MP4 (or M4A) in the gallery. The picture is never re-encoded.
 */
object DubJob {
    const val PREFIX = "dub:"
    private val seq = java.util.concurrent.atomic.AtomicInteger(0)
    private val lock = Any()
    private val listFile get() = File(File(Store.root, "dub").also { it.mkdirs() }, "done.json")

    var opt: Dub.Opt
        get() = Dub.optOf(Lumen.prefs.getString("dub_opt", "").orEmpty())
        set(v) = Lumen.prefs.edit().putString("dub_opt", Dub.optJson(v.clean())).apply()

    fun running(): List<BgTasks.Task> = BgTasks.running().filter { it.key.startsWith(PREFIX) }

    fun list(): List<Dub.Done> = synchronized(lock) { if (listFile.exists()) Dub.fromJson(listFile.readText()) else emptyList() }

    /** Takes [d] off the list; the file in the gallery stays. */
    fun forget(d: Dub.Done) = synchronized(lock) { write(list().filter { it.uri != d.uri }) }

    private fun add(d: Dub.Done) = synchronized(lock) { write((listOf(d) + list().filter { it.uri != d.uri }).take(Dub.KEEP)) }

    private fun write(l: List<Dub.Done>) {
        runCatching { listFile.writeText(Dub.toJson(l)) }.onFailure { L.w("dub", "list: ${it.message}") }
    }

    fun start(ctx: Context, url: String, title: String) {
        val app = ctx.applicationContext
        val o = opt
        val key = PREFIX + seq.incrementAndGet()
        val label = t("Перевод: ", "Translation: ") + title.ifBlank { url }.take(50)
        val root = File(app.externalCacheDir ?: app.cacheDir, "dub")
        // what a killed app left behind
        if (running().isEmpty()) root.deleteRecursively()
        val task = BgTasks.run(app, key, label, Intent(app, DubActivity::class.java), { task ->
            val dir = File(root, key.removePrefix(PREFIX) + "_" + System.currentTimeMillis()).also { it.mkdirs() }
            try {
                make(app, url, title, o, dir, { task.cancelled }) { s ->
                    task.beat()
                    BgTasks.progress(key, s)
                }
            } finally {
                dir.deleteRecursively()
            }
        }, { e -> if (e !is CancellationException) failed(app, label, e) }) { (d, notes) -> done(app, d, notes) }
        task.ownReport = true
    }

    private fun make(
        ctx: Context, url: String, given: String, o: Dub.Opt, dir: File, cancelled: () -> Boolean, say: (String) -> Unit
    ): Pair<Dub.Done, List<String>> {
        val stopCheck = { if (cancelled()) throw CancellationException() }
        val notes = ArrayList<String>()
        say(t("Открываю видео…", "Opening the video…"))
        val info = StudioCutsLoad.patient(url, cancelled, say) { StreamInfo.getInfo(ServiceList.YouTube, url) }
        val title = info.name.orEmpty().ifBlank { given }
        val durMs = info.duration * 1000L
        if (info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM || durMs <= 0)
            error(t("Прямой эфир перевести в файл нельзя — дождитесь записи", "A live stream cannot be translated into a file — wait for its recording"))
        if (durMs > Dub.MAX_MS) error(t("Яндекс переводит видео до 4 часов", "Yandex translates videos up to 4 hours"))
        if (Dub.sizeMb(durMs, o) > Dub.MAX_MB) error(t("Файл выйдет слишком большим — выберите качество ниже", "The file would be too big — choose a lower quality"))
        if (dir.usableSpace / 1_048_576.0 < Dub.needMb(durMs, o))
            error(t("Мало места: нужно около ${Dub.needMb(durMs, o).toInt()} МБ", "Not enough space: about ${Dub.needMb(durMs, o).toInt()} MB needed"))
        val from = Dub.spoken(o.source, speech(info))
        if (from == o.target) error(t("Речь в видео уже на этом языке. Если это не так, укажите язык видео в настройках перевода.",
            "The speech is already in this language. If it is not, set the language of the video in the translation settings."))

        // the translation goes first: when there is none, the big download is not needed
        val net = DubNet(o, cancelled, say)
        val sound = File(dir, "source.m4a")
        val track = net.track(DubNet.Video(info.id, title, durMs, from), {
            StudioCutsLoad.patient(url, cancelled, say) { n ->
                val i = if (n == 0) info else StreamInfo.getInfo(ServiceList.YouTube, url)
                BiteLoad.sourceSound(i, sound, cancelled) { p -> say(t("Звук для перевода", "Sound for the translation") + " · $p/100") }
            }
            sound
        }) { notes += it }
        val voice = File(dir, "voice.mp3")
        net.load(track, voice)
        sound.delete()
        stopCheck()

        var orig: File? = null
        if (o.video || o.sound != Dub.SOUND_ONLY) {
            val f = StudioCutsLoad.patient(url, cancelled, say) { n ->
                BiteLoad.bite(url, 0, durMs, !o.video, o.quality, Bite.AUDIO_BEST, dir, cancelled, spare = n > 0, progress = say).file
            }
            if (o.sound != Dub.SOUND_ONLY && !BiteLoad.hasSound(f) && !BiteLoad.addSound(url, f, durMs, cancelled, say))
                notes += t("звук оригинала YouTube не отдал, в файле только перевод", "YouTube gave no original sound, the file has the translation only")
            orig = f
        }
        val withSound = orig != null && o.sound != Dub.SOUND_ONLY && BiteLoad.hasSound(orig)
        val mixed = File(dir, "mixed.m4a")
        DubMix.sound(orig.takeIf { withSound && o.sound == Dub.SOUND_OVER }, voice, mixed, o, durMs, cancelled) { p ->
            say(t("Накладываю перевод", "Laying the translation over") + " · $p/100")
        }
        val out = File(dir, Dub.fileName(title, o.target, o.video))
        if (o.video) {
            say(t("Собираю файл без пережатия картинки…", "Building the file without re-encoding the picture…"))
            val parts = ArrayList<Triple<File, Long, String>>()
            parts += Triple(orig!!, 0L, "video/")
            parts += Triple(mixed, 0L, "audio/")
            if (withSound && o.sound == Dub.SOUND_TWO) parts += Triple(orig, 0L, "audio/")
            val (_, len) = BiteLoad.mux(parts, out, 0, Long.MAX_VALUE)
            if (len <= 0) error(t("Файл не собрался", "The file could not be built"))
            orig.delete()
        } else if (!mixed.renameTo(out)) error(t("Файл не собрался", "The file could not be built"))
        stopCheck()
        say(t("Сохранение…", "Saving…"))
        val d = Dub.Done(save(ctx, out, o.video), out.name, title, url, o.target, track.live, o.video, out.length(), System.currentTimeMillis())
        add(d)
        return d to notes
    }

    /** Languages YouTube itself names for the speech: of the original track, otherwise of the automatic captions. */
    private fun speech(info: StreamInfo): List<String> =
        info.audioStreams.filter { it.audioTrackType == AudioTrackType.ORIGINAL }.mapNotNull { it.audioLocale?.language }.distinct()
            .ifEmpty { info.subtitles.filter { it.isAutoGenerated }.mapNotNull { it.languageTag } }

    /** Saves to Movies/Lumen or Music/Lumen; returns content:// (a path in the app's folder before Android 10). */
    private fun save(ctx: Context, f: File, video: Boolean): String {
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

    private fun uri(ctx: Context, d: Dub.Done): Uri =
        if (d.uri.startsWith("content:")) Uri.parse(d.uri)
        else androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", File(d.uri))

    /** Whether the file is still in the gallery. Worker thread. */
    fun exists(ctx: Context, d: Dub.Done): Boolean =
        if (d.uri.startsWith("content:")) runCatching { ctx.contentResolver.openAssetFileDescriptor(Uri.parse(d.uri), "r")?.use { true } ?: false }.getOrDefault(false)
        else File(d.uri).exists()

    fun viewIntent(ctx: Context, d: Dub.Done): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri(ctx, d), mime(d.video))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shareIntent(ctx: Context, d: Dub.Done): Intent {
        val u = uri(ctx, d)
        val i = Intent(Intent.ACTION_SEND).setType(mime(d.video)).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = android.content.ClipData.newRawUri(d.name, u)
        return Intent.createChooser(i, d.title.ifBlank { d.name }).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    // ---------- notifications ----------

    private fun done(ctx: Context, d: Dub.Done, notes: List<String>) {
        val body = (if (d.live) t("Живой голос", "Live voice") else t("Обычный голос", "Plain voice")) + " · " + "%.1f".format(d.bytes / 1_048_576.0) + t(" МБ", " MB") + " · " +
            (if (d.video) "Movies/Lumen" else "Music/Lumen") + notes.joinToString("") { "\n" + it.replaceFirstChar(Char::uppercase) }
        val id = 9900 + 3 * (d.uri.hashCode() and 0xFF)
        val b = Notify.builder(ctx, Notify.doneChannel())
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(t("✓ С переводом: ", "✓ Translated: ") + d.title.ifBlank { d.name })
            .setContentText(body.substringBefore('\n'))
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
        runCatching {
            val f = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val open = PendingIntent.getActivity(ctx, id, viewIntent(ctx, d), f)
            b.setContentIntent(open)
            @Suppress("DEPRECATION")
            b.addAction(Notification.Action.Builder(0, t("Открыть", "Open"), open).build())
            @Suppress("DEPRECATION")
            b.addAction(Notification.Action.Builder(0, t("Поделиться", "Share"), PendingIntent.getActivity(ctx, id + 1, shareIntent(ctx, d), f)).build())
        }.onFailure { L.w("dub", "notify intent: ${it.message}") }
        post(ctx, id, b)
    }

    private fun failed(ctx: Context, label: String, e: Throwable) {
        L.w("dub", "failed: ${e.message}")
        val body = (e.message ?: e.javaClass.simpleName).take(300)
        val id = 9890
        post(ctx, id, Notify.builder(ctx, Notify.doneChannel())
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("✗ $label")
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(Nav.pending(ctx, id, Intent(ctx, DubActivity::class.java))))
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
