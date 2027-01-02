/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.concurrent.CancellationException

/**
 * What a finished translation was made of, kept beside it for the quick editor: the original sound, the "pair" (the
 * original on the left channel, the voice on the right — one track, so a player keeps them together exactly) and the picture
 * without subtitles when they were drawn in. Anything missing is loaded again.
 */
object TransStems {
    class Sounds(val orig: File, val pair: File)

    /** Longer videos get their separate sounds only when they are edited. */
    const val KEEP_MS = 60L * 60_000
    private const val MAX_BYTES = 2L shl 30

    private fun root(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "transstems")
    private fun dir(ctx: Context, id: Long) = File(root(ctx), id.toString())
    private fun size(d: File) = d.listFiles().orEmpty().sumOf { it.length() }

    /** The original is missing when the video had no sound or YouTube did not give it. */
    fun orig(ctx: Context, id: Long): File? = File(dir(ctx, id), "orig.m4a").takeIf { it.exists() }
    fun pair(ctx: Context, id: Long): File? = File(dir(ctx, id), "pair.m4a").takeIf { it.exists() }
    /** The clean picture with the translation in its sound. */
    fun picture(ctx: Context, id: Long): File? = File(dir(ctx, id), "pic.mp4").takeIf { it.exists() }
    /** The clean picture loaded from YouTube again: its sound is the original ("clean.mp4" of older versions may be one too). */
    fun raw(ctx: Context, id: Long): File? = listOf("raw.mp4", "clean.mp4").map { File(dir(ctx, id), it) }.firstOrNull { it.exists() }

    private fun put(from: File, to: File) {
        to.parentFile?.mkdirs()
        val tmp = File(to.path + ".tmp")
        if (!from.renameTo(tmp)) { from.copyTo(tmp, overwrite = true); from.delete() }
        to.delete()
        if (!tmp.renameTo(to)) error(t("Файл не собрался", "The file could not be built"))
    }

    /** Keeps the sounds of the pieces as two files as long as the video; the pieces begin at [at]. */
    fun keepSounds(ctx: Context, id: Long, l: List<Sounds>, at: List<Long>, tmp: File, cancelled: () -> Boolean) {
        fun one(files: List<File>, name: String) {
            val f = if (files.size == 1) files[0] else File(tmp, "joined_$name").also { DubMix.join(files, it, cancelled, at) }
            put(f, File(dir(ctx, id), name))
        }
        if (l.any { !it.pair.exists() }) return
        File(dir(ctx, id), "orig.m4a").delete()
        if (l.all { it.orig.exists() }) one(l.map { it.orig }, "orig.m4a")
        one(l.map { it.pair }, "pair.m4a")
    }

    fun keepPicture(ctx: Context, id: Long, f: File, translated: Boolean) = put(f, File(dir(ctx, id), if (translated) "pic.mp4" else "raw.mp4"))

    /** Removes what no translation needs and the oldest over the limit; [now] stays. */
    fun prune(ctx: Context, needed: Set<Long>, now: Long) {
        var left = MAX_BYTES
        for (d in root(ctx).listFiles().orEmpty().sortedByDescending { it.lastModified() }) {
            val id = d.name.toLongOrNull()
            left -= size(d)
            if (id != now && (id !in needed || left < 0)) d.deleteRecursively()
        }
    }

    /** A translation made again: nothing of the old one may stay. */
    fun drop(ctx: Context, id: Long) { dir(ctx, id).deleteRecursively() }

    fun total(ctx: Context): Long = root(ctx).listFiles().orEmpty().sumOf { size(it) }
    fun clear(ctx: Context) { root(ctx).deleteRecursively() }
}

/** Makes a new file from a finished translation with the changes of the quick editor. */
object TransEditJob {
    /** The picture without anything drawn in, and the loudness in its sound (null — there may be no translation in it at all). */
    class Picture(val uri: Uri, val sound: TEdit?)

    /** The clean picture of [w] when it is on the phone. Worker thread. */
    fun picture(ctx: Context, w: TransDb.Work): Picture? {
        val id = w.edit.base
        val base = if (id == w.id) w else TransDb.work(id)
        TransStems.picture(ctx, id)?.let { f -> return Picture(Uri.fromFile(f), base?.edit) }
        TransStems.raw(ctx, id)?.let { f -> return Picture(Uri.fromFile(f), null) }
        if (!w.drawn && DubJob.exists(ctx, w)) return Picture(TransUi.uri(w), w.edit)
        if (base != null && base.state == TransDb.W_DONE && !base.drawn && DubJob.exists(ctx, base)) return Picture(TransUi.uri(base), base.edit)
        return null
    }

    /** The translation [w] was made from: its stems are kept under the number of that one, even when its row is gone. */
    private fun base(w: TransDb.Work) = w.edit.base.let { id -> if (id == w.id) w else w.copy(id = id) }

    private fun <T> inDir(ctx: Context, name: String, f: (File) -> T): T {
        val dir = File(File(ctx.externalCacheDir ?: ctx.cacheDir, "dub"), name + "_" + System.currentTimeMillis()).also { it.mkdirs() }
        try {
            return f(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Loads what the editor lacks for [w]: the sounds, and the picture when it is drawn over. */
    fun prepare(ctx: Context, w: TransDb.Work, cancelled: () -> Boolean, say: (String) -> Unit) = inDir(ctx, "stems_${w.id}") { dir ->
        val b = base(w)
        val sound = TransStems.pair(ctx, b.id) == null
        val picture = w.video && picture(ctx, w) == null
        if (sound || picture) DubJob.stems(ctx, b, sound, picture, dir, cancelled, say)
    }

    /** Returns the new file as a finished translation. Worker thread. */
    fun make(ctx: Context, w: TransDb.Work, e: TEdit, subs: List<TSub>, cancelled: () -> Boolean, say: (String) -> Unit): TransDb.Work = inDir(ctx, "edit_${w.id}") { dir ->
        val stop = { if (cancelled()) throw CancellationException() }
        val b = base(w)
        if (dir.usableSpace < w.bytes * 4) error(t("Мало места: нужно около ${w.bytes * 4 shr 20} МБ", "Not enough space: about ${w.bytes * 4 shr 20} MB needed"))
        if (w.video && picture(ctx, w) == null) DubJob.stems(ctx, b, false, true, dir, cancelled, say)
        val pic = if (w.video) picture(ctx, w) ?: error(t("Видео не открывается", "The video cannot be opened")) else Picture(TransUi.uri(w), w.edit)
        val mix = pic.sound?.sameSound(e) != true
        if (mix && TransStems.pair(ctx, b.id) == null) DubJob.stems(ctx, b, true, false, dir, cancelled, say)
        stop()
        TransDb.log(t("Редактор: ", "Editor: ") + (if (mix) t("звук сводится заново, оригинал ${e.under}%, перевод ${e.gain}%", "the sound is mixed again, original ${e.under}%, translation ${e.gain}%") else t("звук прежний, с переводом", "the sound stays, with the translation")) +
            t(", субтитры: ", ", subtitles: ") + (if (e.subs) e.look.style else t("нет", "none")) + t(", размытие: ", ", blur: ") + e.areas.size, w.id)
        say(t("Открываю видео…", "Opening the video…"))
        val ext = if (w.video) ".mp4" else ".m4a"
        var out = File(dir, "src$ext")
        if (w.video || !mix) (ctx.contentResolver.openInputStream(pic.uri) ?: error(t("Видео не открывается", "The video cannot be opened"))).use { i -> out.outputStream().use { i.copyTo(it, 1 shl 16) } }
        val draws = w.video && (e.areas.isNotEmpty() || (e.subs && subs.isNotEmpty()))
        if (draws) {
            val f = File(dir, "drawn.mp4")
            TransBurn.file(ctx, out, subs, e, f, cancelled) { p -> say(t("Рисую субтитры и размытие", "Drawing the subtitles and the blur") + " · $p") }
            out.delete()
            out = f
        }
        stop()
        if (mix) {
            val sound = File(dir, "mixed.m4a")
            val orig = TransStems.orig(ctx, b.id)
            DubMix.sound(orig, TransStems.pair(ctx, b.id)!!, sound, w.opt.copy(under = e.under, gain = e.gain, duck = e.duck), w.durMs.takeIf { it > 0 } ?: Dub.MAX_MS, 0, cancelled,
                { p -> say(t("Свожу звук", "Mixing the sound") + " · $p/100") }, pair = true)
            if (w.video) {
                say(t("Собираю файл…", "Building the file…"))
                val f = File(dir, "full.mp4")
                val parts = mutableListOf(Triple(out, 0L, "video/"), Triple(sound, 0L, "audio/"))
                if (w.opt.sound == Dub.SOUND_TWO && orig != null) parts += Triple(orig, 0L, "audio/")
                if (BiteLoad.mux(parts, f, 0, Long.MAX_VALUE).second <= 0) error(t("Файл не собрался", "The file could not be built"))
                out = f
            } else out = sound
        }
        stop()
        say(t("Сохранение…", "Saving…"))
        val named = File(dir, w.name.substringBeforeLast('.').replace(Regex("(_sub|_edit)+$"), "") + "_edit" + ext)
        if (!out.renameTo(named)) error(t("Файл не собрался", "The file could not be built"))
        val made = TransDb.addDone(w, DubJob.save(ctx, named, w.video), named.name, named.length(), TransSubs.json(subs), e.copy(base = b.id))
        TransDb.log(t("Готово: ", "Done: ") + named.name, w.id)
        TransDb.work(made) ?: error(t("Файл не собрался", "The file could not be built"))
    }
}
