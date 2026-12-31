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
import android.graphics.Bitmap
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** Preview and building of the videos of [HtmlActivity] as background tasks: progress in a notification, no screen is needed. */
internal object HtmlJob {
    const val KEY = "html_"
    const val FPS = 30
    /** Silence after the last word. */
    private const val TAIL_MS = 400L
    private const val NOTE = 7900

    /** What the last preview or build of an episode found wrong with its page. */
    val errors = ConcurrentHashMap<String, String>()
    val previews = ConcurrentHashMap<String, List<Bitmap>>()

    /** Frames of the template of a project, shown next to those of a new video. */
    val templates = ConcurrentHashMap<String, List<Bitmap>>()

    /** Episodes whose frames are nearly the same all along: the page itself hardly moves. */
    val still: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Less than this share of the picture (percent) changes between far moments. */
    private const val STILL = 3

    /** The pages of two videos at once are too much for a phone: the second one waits. */
    private val turn = ReentrantLock(true)

    fun store(ctx: Context) = HtmlStore(File(ctx.filesDir, "lumen/studio/html5"))
    fun key(pid: String) = KEY + pid
    fun id(pid: String, eid: String) = "$pid/$eid"

    fun forget(pid: String, eid: String) {
        errors.remove(id(pid, eid))
        previews.remove(id(pid, eid))
        still.remove(id(pid, eid))
    }

    fun info(st: HtmlStore, p: HtmlProject, e: HtmlEpisode): HtmlShow.Info = HtmlShow.info(st.html(p.id, e.id)).let { if (e.pageMs > 0) it.copy(durationMs = e.pageMs) else it }

    fun hasVoice(st: HtmlStore, p: HtmlProject, e: HtmlEpisode) = e.voiced.isNotBlank() && st.voiceFile(p.id, e.id).length() > 44

    class Plan(val clock: HtmlShow.Clock, val live: Boolean, val lumen: org.json.JSONObject?, val totalMs: Long)

    fun plan(st: HtmlStore, p: HtmlProject, e: HtmlEpisode, i: HtmlShow.Info): Plan {
        val own = i.scenes.map { Span(it.startMs, it.endMs) }
        // without a voice the page plays by its own times
        if (!hasVoice(st, p, e)) return Plan(HtmlShow.clock(i, HtmlShow.Fit.HOLD, own, i.durationMs, false), false, null, i.durationMs)
        val says = HtmlShow.paragraphs(e.voiced)
        val total = e.voiceMs + TAIL_MS
        val marks = e.marks.takeIf { it.size == says.size }
        if (marks != null && !i.live) {
            // the lines hold on to the moments the script gave them
            val all = HtmlShow.sceneTimes(says, e.words, total)
            val k = HtmlScript.ties(marks, all, total, i.durationMs)
            val tied = i.copy(scenes = k.map { n -> HtmlShow.Scene("s${n + 1}", if (n == 0) 0 else marks[n], 0, says[n]) })
            return Plan(HtmlShow.clock(tied, e.fit, k.map { all[it] }, total, false), false, null, total)
        }
        return plan(i, e, if (marks != null && i.scenes.isNotEmpty()) HtmlScript.joined(says, HtmlScript.groups(marks, i.scenes)) else says, total)
    }

    private fun plan(i: HtmlShow.Info, e: HtmlEpisode, says: List<String>, total: Long): Plan {
        val times = HtmlShow.sceneTimes(says, e.words, total)
        val live = i.live && times.size == i.scenes.size
        return Plan(HtmlShow.clock(i, e.fit, times, total, live), live, if (live) HtmlShow.lumen(i, says, times, e.words, total) else null, total)
    }

    private fun <T> inTurn(task: BgTasks.Task, work: () -> T): T {
        while (!turn.tryLock(500, TimeUnit.MILLISECONDS)) {
            BgTasks.checkpoint()
            say(task, t("В очереди: собирается другой ролик…", "In the queue: another video is being built…"))
        }
        try {
            return work()
        } finally {
            turn.unlock()
        }
    }

    private fun say(task: BgTasks.Task, s: String) = BgTasks.progress(task.key, s)

    private fun find(st: HtmlStore, pid: String, eid: String): Pair<HtmlProject, HtmlEpisode> {
        val p = st.get(pid) ?: throw java.util.concurrent.CancellationException()
        return p to (p.episodes.firstOrNull { it.id == eid } ?: throw java.util.concurrent.CancellationException())
    }

    private fun <T> guarded(id: String, work: () -> T): T = try {
        errors.remove(id)
        work()
    } catch (x: HtmlHost.PageError) {
        errors[id] = x.message.orEmpty()
        throw x
    }

    /** Six moments of a page that is not saved yet; [HtmlHost.PageError] when it does not work (worker thread of a task). */
    fun frames(app: Context, p: HtmlProject, html: String, say: (String) -> Unit, log: (String) -> Unit): List<Bitmap> {
        val task = BgTasks.current()
        val (w, h) = p.aspect.size(720)
        val ms = HtmlShow.info(html).durationMs
        val draw = {
            HtmlFilm.shots(app, HtmlShow.page(html, null), listOf(0.05, 0.22, 0.4, 0.58, 0.76, 0.94).map { ms * it }, w, h, 3, { BgTasks.checkpoint() }, log) { say(t("Проверяю кадры: ${it + 1} из 6…", "Checking the frames: ${it + 1} of 6…")) }
        }
        return if (task == null) draw() else inTurn(task, draw)
    }

    /** Four moments of the episode for the screen (worker thread of [task]). */
    fun preview(app: Context, pid: String, eid: String, task: BgTasks.Task) = HtmlLog.step(pid, eid, "preview") { guarded(id(pid, eid)) {
        val st = store(app)
        val (p, e) = find(st, pid, eid)
        val pl = plan(st, p, e, info(st, p, e))
        val (w, h) = p.aspect.size(720)
        inTurn(task) {
            var most = 0
            say(task, t("Рисую кадры…", "Drawing the frames…"))
            val shots = HtmlFilm.shots(app, HtmlShow.page(st.html(pid, eid), pl.lumen), listOf(0.08, 0.33, 0.6, 0.86).map { pl.clock.at((pl.totalMs * it).toLong()) }, w, h, 3, { BgTasks.checkpoint() }, { HtmlLog.i(pid, eid, it) }, { most = maxOf(most, it) }) {
                say(task, t("Кадр ${it + 1} из 4…", "Frame ${it + 1} of 4…"))
            }
            previews[id(pid, eid)] = shots
            if (most < STILL) still += id(pid, eid) else still -= id(pid, eid)
        }
    } }

    /** The video of the episode; saved to the gallery and told about in a notification (worker thread of [task]). */
    fun build(app: Context, pid: String, eid: String, side: Int, task: BgTasks.Task) = HtmlLog.step(pid, eid, "build ${side}p") { guarded(id(pid, eid)) {
        val st = store(app)
        val (p, e) = find(st, pid, eid)
        val pl = plan(st, p, e, info(st, p, e))
        val (w, h) = p.aspect.size(side)
        HtmlLog.i(pid, eid, "plan: ${pl.totalMs} ms · live ${pl.live} · speed %.2f–%.2f · voice ${e.voiceMs} ms · subs %s · page %d ms · fit %s · times %s".format(java.util.Locale.US, pl.clock.speeds().first, pl.clock.speeds().second, p.subs.ifBlank { "none" },
            info(st, p, e).durationMs, e.fit, (0..10).joinToString(" ") { "${pl.totalMs * it / 10}→${pl.clock.at(pl.totalMs * it / 10).toLong()}" }))
        HtmlLog.i(pid, eid, "phone: " + HtmlLog.phone(app))
        val out = st.videoFile(pid, eid)
        // the old video stays until the new one is whole
        val tmp = File(out.path + ".tmp")
        inTurn(task) {
            say(task, t("Подготовка звука…", "Preparing the sound…"))
            val audio = st.voiceFile(pid, eid).takeIf { hasVoice(st, p, e) }?.let { f ->
                val (pcm, rate) = Studio.readWav(f.readBytes()) ?: error(t("Озвучка не читается: сделайте её заново", "The voice-over cannot be read: make it again"))
                StudioAudio.encodeAac(Studio.fit(pcm, (pl.totalMs * rate / 1000).toInt()), rate, { task.cancelled }) { BgTasks.checkpoint() }
            }
            val frames = Studio.frameCount(pl.totalMs, FPS)
            say(task, t("Кадры 0/$frames", "Frames 0/$frames"))
            val t0 = System.currentTimeMillis()
            val styled = HtmlSubs.styled(p.subs)
            val caps = if (p.subs.isEmpty() || audio == null || e.words.isEmpty()) null
                else if (styled != null) HtmlCaptions("", { null }, HtmlStyledSubs(e.words, styled, p.subY.toFloat(), FPS))
                else HtmlSubs.groups(e.words).let { g ->
                    HtmlCaptions(HtmlSubs.json(e.words, g, p.subs, p.subY), { f -> HtmlSubs.at(e.words, g, f * 1000L / FPS) })
                }
            HtmlFilm.film(app, HtmlShow.page(st.html(pid, eid), pl.lumen), (0 until frames).map { pl.clock.at(it * 1000L / FPS) }, w, h, FPS, audio, tmp, caps, { BgTasks.checkpoint() }, { HtmlLog.i(pid, eid, it) }) { n ->
                if (n % 10 == 0 || n == frames) {
                    val left = if (n > 60) (System.currentTimeMillis() - t0) * (frames - n) / n else -1
                    say(task, t("Кадры $n/$frames", "Frames $n/$frames") + if (left >= 0) t(" · осталось ~", " · left ~") + Studio.clock(left) else "")
                }
            }
            HtmlLog.i(pid, eid, "$frames frames ${w}x$h in ${(System.currentTimeMillis() - t0) / 1000} s, ${tmp.length() / 1024} KB")
            say(task, t("Сохранение…", "Saving…"))
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            MusicMix.clean(out).delete()
            // the choice of now: it may have been changed while the frames were drawn
            val (_, m) = find(st, pid, eid)
            var bad = ""
            if (m.music.isNotEmpty() && m.musicVol > 0) try {
                MusicMix.put(out, m.music, m.musicVol, true, { task.cancelled }) { say(task, it) }
            } catch (x: Exception) {
                if (x is java.util.concurrent.CancellationException || task.cancelled) throw x
                // the video itself is ready: it is kept without the music
                HtmlLog.i(pid, eid, "music failed: ${x.javaClass.simpleName}: ${x.message}")
                bad = t(" · музыка не добавилась: ", " · the music was not added: ") + (x.message ?: x.javaClass.simpleName)
            }
            keep(app, st, pid, e, out, bad)
        }
    } }

    /** Other music (or none) under the ready video of the episode; the frames are not drawn again. */
    fun music(app: Context, pid: String, eid: String, task: BgTasks.Task) = HtmlLog.step(pid, eid, "music") { guarded(id(pid, eid)) {
        val st = store(app)
        val (_, e) = find(st, pid, eid)
        inTurn(task) {
            val out = st.videoFile(pid, eid)
            MusicMix.put(out, e.music, e.musicVol, false, { task.cancelled }) { say(task, it) }
            say(task, t("Сохранение…", "Saving…"))
            keep(app, st, pid, e, out, "")
        }
    } }

    /** Into the gallery, with a notification. */
    private fun keep(app: Context, st: HtmlStore, pid: String, e: HtmlEpisode, out: File, bad: String) {
        val eid = e.id
        val now = System.currentTimeMillis()
        val safe = e.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().replace(' ', '_').take(40).ifEmpty { "HTML5" }
        val saved = StudioJob.saveToMovies(app, out, "Lumen_${safe}_" + now / 1000 + ".mp4")
        st.editEpisode(pid, eid, now) { it.copy(saved = saved) }
        note(app, pid, eid, "✓ " + t("Ролик готов: ", "The video is ready: ") + e.name, saved + bad, out)
    }

    fun note(app: Context, pid: String, eid: String, title: String, body: String, file: File?) {
        val n = NOTE + ((pid + eid).hashCode() and 0xFF)
        val b = Notify.builder(app, Notify.doneChannel())
            .setSmallIcon(if (file != null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body)).setAutoCancel(true)
            .setContentIntent(Nav.pending(app, n, HtmlActivity.intent(app, pid, eid)))
        if (file != null) runCatching {
            val uri = StudioJob.uriOf(app, file)
            fun pending(k: Int, i: Intent) = PendingIntent.getActivity(app, n * 4 + k, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            // a tap shows the video in a player of choice; the project is one of the buttons
            val view = Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), t("Посмотреть ролик", "Watch the video"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val share = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            b.setContentIntent(pending(1, view))
            @Suppress("DEPRECATION")
            b.addAction(Notification.Action.Builder(0, t("▶ Смотреть", "▶ Watch"), pending(1, view)).build())
            @Suppress("DEPRECATION")
            b.addAction(Notification.Action.Builder(0, t("Поделиться", "Share"), pending(2, share)).build())
            @Suppress("DEPRECATION")
            b.addAction(Notification.Action.Builder(0, t("Открыть проект", "Open the project"), Nav.pending(app, n * 4 + 3, HtmlActivity.intent(app, pid, eid))).build())
        }
        Notify.channels(app)
        try {
            app.getSystemService(NotificationManager::class.java).notify(n, b.build())
        } catch (x: SecurityException) {
            // notifications permission not granted
        }
    }
}
