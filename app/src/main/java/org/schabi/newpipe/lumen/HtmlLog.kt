/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The journal of every HTML5 video, as in "🎬 Clips": a file next to its page, and the report to send to the developer. */
internal object HtmlLog {
    private const val TAG = "html5"
    private const val MAX = 200_000
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val lock = Any()

    fun i(pid: String, eid: String, msg: String) = write(pid, eid, "I", msg, null)
    fun w(pid: String, eid: String, msg: String, e: Throwable? = null) = write(pid, eid, "W", msg, e)

    private fun write(pid: String, eid: String, level: String, msg: String, e: Throwable?) {
        if (level == "W") L.w(TAG, "[$pid/$eid] $msg", e) else L.i(TAG, "[$pid/$eid] $msg")
        val f = HtmlJob.store(Lumen.app).logFile(pid, eid)
        synchronized(lock) {
            runCatching {
                // a deleted project does not come back because of its journal
                if (f.parentFile?.isDirectory != true) return
                if (f.length() > MAX) f.writeText(tail(f.readText(), MAX / 2))
                f.appendText(L.redact(fmt.format(Date()) + " $level " + msg.replace('\n', ' ').take(3000) + "\n" + e?.let { L.stack(it).prependIndent("    ") + "\n" }.orEmpty()))
            }
        }
    }

    /** What of the phone may matter for a build. */
    fun phone(ctx: Context): String {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val m = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val pw = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        val anim = android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        return "memory ${m.availMem / 1_000_000}/${m.totalMem / 1_000_000} MB low ${m.lowMemory} · screen on ${pw.isInteractive} · app visible ${BgTasks.visible} · saver ${pw.isPowerSaveMode} · animations ×$anim · free disk ${ctx.filesDir.usableSpace / 1_000_000} MB"
    }

    /** The end of [s] from the start of a line. */
    fun tail(s: String, max: Int): String = if (s.length <= max) s else "…\n" + s.takeLast(max).substringAfter('\n')

    /** Runs [f] as the step [name]: its start, time and error are written down. */
    fun <T> step(pid: String, eid: String, name: String, f: () -> T): T {
        val t0 = System.currentTimeMillis()
        fun took() = "%.1f s".format(Locale.US, (System.currentTimeMillis() - t0) / 1000.0)
        i(pid, eid, "▶ $name")
        try {
            return f().also { i(pid, eid, "✓ $name · ${took()}") }
        } catch (e: Throwable) {
            if (e is java.util.concurrent.CancellationException || e is InterruptedException) i(pid, eid, "■ $name stopped after ${took()}")
            else w(pid, eid, "✗ $name after ${took()}: ${e.javaClass.simpleName}: ${e.message}", e)
            throw e
        }
    }

    fun report(ctx: Context, pid: String, eid: String): String {
        val st = HtmlJob.store(ctx)
        val p = st.get(pid)
        val e = p?.episodes?.firstOrNull { it.id == eid }
        return L.redact(buildString {
            append("## Lumen — журнал раздела «HTML5»\n\n")
            append("- app: ").append(L.appVersion(ctx)).append('\n')
            append("- android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n")
            append("- webview: ").append(runCatching { if (Build.VERSION.SDK_INT >= 26) android.webkit.WebView.getCurrentWebViewPackage()?.versionName else null }.getOrNull() ?: "?").append('\n')
            append("- gemini key: ").append(if (runCatching { Llm.geminiKey() }.getOrNull() != null) "yes" else "NO").append('\n')
            append("- voice: ${StudioPrefs.geminiVoice} · ${StudioPrefs.geminiModel} ${ClipsKit.voiceOrder} · tone ${StudioPrefs.tone} · rate ${StudioPrefs.rate} · wish «${StudioPrefs.geminiWish}»\n")
            if (p != null) append("- project: ${p.aspect.id} · lang ${p.lang.ifBlank { "auto" }} · cast ${p.cast.json()} · subs ${p.subs.ifBlank { "none" }} · proof ${p.proof}\n")
            if (e != null) {
                val i = HtmlJob.info(st, p, e)
                append("- page: ${st.htmlFile(pid, eid).length()} B · ${i.durationMs} ms · scenes ${i.scenes.size} · live ${i.live} · passport ${i.known} · lang ${VoiceLangs.page(st.html(pid, eid)) ?: "?"}\n")
                append("- voice-over: ${e.voiceMs} ms · by ${e.voiceBy.ifBlank { "—" }} · words ${e.words.size} · marks ${e.marks} · fit ${e.fit}\n")
                append("- roles: ").append(e.given?.roles.orEmpty().joinToString { "${it.name} → ${it.voice}" }.ifBlank { "—" }).append('\n')
                HtmlJob.errors[HtmlJob.id(pid, eid)]?.let { append("- page error: ").append(it).append('\n') }
                val v = st.videoFile(pid, eid)
                append("- video: ").append(if (v.exists()) "${v.length()} B" else "—").append('\n')
                append("\n### Сценарий\n\n").append(e.text.ifBlank { "(пусто)" }).append('\n')
            }
            append("\n### Журнал ролика\n\n```\n").append(runCatching { st.logFile(pid, eid).readText() }.getOrDefault("").ifBlank { "(пусто)\n" }).append("```\n")
            append("\n### Ошибки приложения\n\n```\n").append(L.tail(400, errorsOnly = true).takeLast(60).joinToString("\n")).append("\n```\n")
        })
    }

    fun sheet(a: LumenBase, pid: String, eid: String) = Lumen.async({ report(a, pid, eid) }, { a.toast(it.message ?: "?") }) { text ->
        if (a.isDestroyed) return@async
        a.bottomSheet(t("🐞 Журнал ролика", "🐞 Log of the video")) { dismiss ->
            button(t("📤 Отправить журнал", "📤 Send the log"), primary = true) {
                dismiss()
                val f = File(File(a.externalCacheDir ?: a.cacheDir, "reports").apply { mkdirs() }, "lumen-html5-$eid.txt").apply { writeText(text) }
                ReportKit.share(a, f, false, "Lumen: HTML5", "text/plain")
            }
            button(t("⧉ Скопировать", "⧉ Copy"), style = BtnStyle.TONAL) {
                a.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("Lumen", tail(text, 150_000)))
                a.toast(t("Журнал скопирован", "The log is copied"))
            }
            button(t("🧾 Журнал ИИ: запросы и ответы", "🧾 AI journal: requests and answers"), style = BtnStyle.TEXT) {
                dismiss()
                a.startActivity(android.content.Intent(a, AiJournalActivity::class.java).putExtra("pid", "studio"))
            }
            add(text(ctx, tail(text, 20_000), 12f).apply { setTextIsSelectable(true) }, 8)
        }
    }
}
