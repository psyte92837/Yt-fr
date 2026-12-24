/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Journal of the "Clips" section: every step of a video, its time, the models asked and their errors go to the app
 * log (tag "remake") and to the video's own file, so that a report can be sent when something fails or hangs.
 * Keys never get in: every line goes through [L.redact].
 */
object RemakeLog {
    const val TAG = "remake"
    private const val FILE = "log.txt"
    private const val MAX_BYTES = 256 * 1024L
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val lock = Any()

    fun file(id: String): File = File(RemakeJob.dir(id), FILE)

    fun i(id: String, msg: String) = write(id, "I", msg, null)
    fun w(id: String, msg: String, t: Throwable? = null) = write(id, "W", msg, t)
    fun e(id: String, msg: String, t: Throwable? = null) = write(id, "E", msg, t)

    private fun write(id: String, level: String, msg: String, t: Throwable?) {
        when (level) {
            "E" -> L.e(TAG, "[$id] $msg", t)
            "W" -> L.w(TAG, "[$id] $msg", t)
            else -> L.i(TAG, "[$id] $msg")
        }
        if (id.isEmpty()) return
        val line = L.redact(line(fmt.format(Date()), level, msg, t?.let { L.stack(it) }))
        synchronized(lock) {
            runCatching {
                val f = file(id)
                if (f.length() > MAX_BYTES) f.writeText(keepTail(f.readText(), MAX_BYTES / 2))
                f.appendText(line)
            }
        }
    }

    /** One line of the journal, a stack trace indented under it. */
    fun line(time: String, level: String, msg: String, stack: String? = null): String = buildString {
        append(time).append(' ').append(level).append(' ').append(msg.replace('\n', ' ').take(3000)).append('\n')
        if (!stack.isNullOrBlank()) append(stack.prependIndent("    ")).append('\n')
    }

    /** The end of [s] not longer than [max] characters, from the start of a line. */
    fun keepTail(s: String, max: Long): String {
        if (s.length <= max) return s
        val cut = s.substring((s.length - max).toInt())
        return "… (начало журнала обрезано)\n" + cut.substringAfter('\n')
    }

    /** "1:05" for a time in ms. */
    fun took(ms: Long): String = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

    /** Runs [f] as step [name] of video [id]: its start, time and error are written down. */
    fun <T> step(id: String, name: String, f: () -> T): T {
        val t0 = System.currentTimeMillis()
        i(id, "▶ $name")
        try {
            return f().also { i(id, "✓ $name · ${took(System.currentTimeMillis() - t0)}") }
        } catch (e: Throwable) {
            val stopped = e is java.util.concurrent.CancellationException || e is InterruptedException
            if (stopped) i(id, "■ $name stopped after ${took(System.currentTimeMillis() - t0)}")
            else w(id, "✗ $name after ${took(System.currentTimeMillis() - t0)}: ${e.javaClass.simpleName}: ${e.message}")
            throw e
        }
    }

    // ---------- report ----------

    /** A report of the section ([i] — one video, null — the last ones) to send to the developer. */
    fun report(ctx: Context, i: RItem?): String {
        val opt = RemakePrefs.opt
        val head = listOf(
            "time" to SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date()),
            "app" to L.appVersion(ctx) + " · build ${org.schabi.newpipe.BuildConfig.LUMEN_BUILD}",
            "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}",
            "gemini key" to if (runCatching { Llm.geminiKey() }.getOrNull() != null) "yes" else "NO",
            "gemini keys" to runCatching { GeminiPool.status().let { l -> val ks = l.map { it.first }; "${l.size} · switching ${Settings.geminiRotate} · " + l.joinToString(" | ") { (k, s) -> GeminiPool.label(k, ks) + ": " + s } } }.getOrDefault("?"),
            "settings" to "model ${opt.model} · order ${RemakePrefs.order} · voice ${opt.voiceModel} ${RemakePrefs.voiceOrder} ${opt.voiceName} · proofread ${opt.proof} · mode ${opt.mode} · ${opt.quality}p · " +
                "lang ${opt.lang.ifBlank { "prompt" }} · original ${opt.original}% · clip ${if (RemakePrefs.hasClip) opt.clip.ifBlank { "off" } else "none"}",
            "running" to BgTasks.running().filter { it.key.startsWith(RemakeJob.PREFIX) }.joinToString(" | ") { it.key.removePrefix(RemakeJob.PREFIX) + ": " + it.message }.ifBlank { "nothing" }
        )
        val items = if (i != null) listOf(i) else RemakeJob.list().take(3)
        val sections = ArrayList<Pair<String, List<String>>>()
        for (x in items) {
            sections += "Ролик ${x.id}" to describe(x)
            sections += "Журнал ролика ${x.id}" to runCatching { file(x.id).readText() }.getOrDefault("").lines().takeLast(if (i != null) 600 else 150)
        }
        sections += "Общий журнал раздела" to L.tail(3000).filter { "/$TAG:" in it }.takeLast(if (i != null) 120 else 250)
        sections += "Ошибки приложения" to L.tail(400, errorsOnly = true).takeLast(60)
        return compose(head, sections)
    }

    /** What a report says about [i]: the state, the error and the choices, no keys. */
    fun describe(i: RItem): List<String> = listOf(
        "state ${i.state} · error: ${i.error.ifBlank { "—" }}",
        "url ${i.url} · ${i.srcTitle.take(80)} · ${i.durMs} ms",
        "mode ${i.opt.mode} · model ${i.opt.model} → ${i.usedModel.ifBlank { "—" }} · tokens ${i.inTok}/${i.outTok} · proofread ${i.opt.proof}",
        "voice ${i.opt.voice} ${i.opt.voiceName} ${i.opt.voiceModel} · lang ${i.opt.lang.ifBlank { "prompt" }} · ${i.opt.quality}p · original ${i.opt.original}% · subs ${i.opt.subs} · clip ${i.opt.clip.ifBlank { "off" }}",
        "made by: " + Remake.madeBy(i).joinToString(" | ") { (k, v) -> "$k: $v" }.ifBlank { "—" },
        "lines ${i.plan?.lines?.size ?: 0} (voiced ${i.plan?.lines?.count { it.lenMs > 0 } ?: 0}) · shots ${i.plan?.scenes?.size ?: 0} · areas ${i.areas.size}",
        "project ${i.project.ifBlank { "—" }} · file ${i.file.ifBlank { "—" }} · ${i.w}×${i.h} · ${i.bytes} B · took ${took(i.tookMs)}",
        "prompt: " + i.prompt.replace('\n', ' ').take(600)
    )

    /** Plain text of a report: the head as a list, then every section; keys removed. */
    fun compose(head: List<Pair<String, String>>, sections: List<Pair<String, List<String>>>): String = L.redact(buildString {
        append("## Lumen — журнал раздела «Ролики»\n\n")
        head.forEach { (k, v) -> append("- ").append(k).append(": ").append(v).append('\n') }
        for ((title, lines) in sections) {
            append("\n### ").append(title).append("\n\n```\n")
            val body = lines.dropLastWhile { it.isBlank() }
            if (body.isEmpty()) append("(пусто)\n") else body.forEach { append(it).append('\n') }
            append("```\n")
        }
    })

    /** Sends the report as a text file (or as text if the file fails). */
    fun share(host: LumenBase, i: RItem?) {
        Lumen.async({ report(host, i) }, { host.toast(it.message ?: "?") }) { text ->
            runCatching {
                val dir = File(host.externalCacheDir ?: host.cacheDir, "reports").apply { mkdirs() }
                val f = File(dir, "lumen-clips-" + (i?.id ?: "log") + ".txt").apply { writeText(text) }
                val uri = androidx.core.content.FileProvider.getUriForFile(host, "${host.packageName}.provider", f)
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, "Lumen: журнал «Ролики»").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                host.startActivity(Intent.createChooser(send, t("Отправить журнал", "Send the log")))
            }.onFailure {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, keepTail(text, 90_000))
                runCatching { host.startActivity(Intent.createChooser(send, t("Отправить журнал", "Send the log"))) }
            }
        }
    }

    fun copy(host: LumenBase, i: RItem?) {
        Lumen.async({ report(host, i) }, { host.toast(it.message ?: "?") }) { text ->
            host.getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("Lumen clips log", keepTail(text, 150_000)))
            host.toast(t("Журнал скопирован", "The log is copied"))
        }
    }
}

/**
 * Sign of life of a running video: the status shows how long the current step has been going, the journal gets a
 * note every minute it stays the same — a hang is then visible in the report, with the step it hung on.
 */
class RemakePulse(private val id: String, private val key: String) {
    @Volatile private var base = ""
    @Volatile private var since = System.currentTimeMillis()
    @Volatile private var stopped = false
    private var loggedKind = ""

    fun say(s: String) {
        if (s != base) { base = s; since = System.currentTimeMillis() }
        BgTasks.progress(key, s)
        // a new kind of message is written down, not every percent of it
        val kind = s.replace(Regex("[\\d.,:%/]+"), "#")
        if (kind != loggedKind) { loggedKind = kind; RemakeLog.i(id, "status: $s") }
    }

    fun start() {
        Thread({
            var noted = System.currentTimeMillis()
            while (!stopped) {
                runCatching { Thread.sleep(1000) }
                if (stopped) break
                val now = System.currentTimeMillis()
                val long = now - since
                if (long >= 10_000) BgTasks.progress(key, "$base · ${RemakeLog.took(long)}")
                if (long >= 60_000 && now - noted >= 60_000) { noted = now; RemakeLog.w(id, "still: $base · ${RemakeLog.took(long)}") }
            }
        }, "lumen-remake-pulse").apply { isDaemon = true; start() }
    }

    fun stop() { stopped = true }
}
