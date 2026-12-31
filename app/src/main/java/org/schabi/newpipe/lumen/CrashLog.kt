/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pure text helpers for the crash/freeze log (tested in CrashTextTest). */
object CrashText {
    const val LUMEN_PKG = "org.schabi.newpipe.lumen"

    /**
     * ANR trace digest: the "main" thread block plus up to [maxOther] other thread blocks
     * that run Lumen code or wait on a lock (deadlocks), each cut to [maxLines] lines.
     */
    fun anrDigest(lines: Sequence<String>, maxLines: Int = 80, maxOther: Int = 6): String {
        val blocks = mutableListOf<List<String>>()
        var cur: MutableList<String>? = null
        for (l in lines) {
            if (l.startsWith("\"")) {
                cur?.let { blocks += it }
                cur = mutableListOf(l)
            } else if (cur != null) {
                if (l.isBlank()) {
                    blocks += cur
                    cur = null
                } else {
                    cur.add(l)
                }
            }
        }
        cur?.let { blocks += it }
        val main = blocks.firstOrNull { it.first().startsWith("\"main\"") }
        val others = blocks.filter { it !== main }
            .filter { b -> b.any { it.contains(LUMEN_PKG) || it.contains("waiting to lock") || it.contains("- locked") && it.contains("lumen") } }
            .take(maxOther)
        return (listOfNotNull(main) + others).joinToString("\n\n") { b ->
            b.take(maxLines).joinToString("\n") + if (b.size > maxLines) "\n  … +${b.size - maxLines}" else ""
        }
    }

    /** Stack of one thread as text, Lumen frames marked with ▶. */
    fun stack(name: String, state: String, frames: List<String>, max: Int = 60): String = buildString {
        append('"').append(name).append("\" ").append(state).append('\n')
        frames.take(max).forEach { f -> append(if (f.contains(LUMEN_PKG)) "  ▶ at " else "    at ").append(f).append('\n') }
        if (frames.size > max) append("    … +").append(frames.size - max).append('\n')
    }

    /** Keeps the end of [s] within [max] chars, cutting at a line start. */
    fun tail(s: String, max: Int): String {
        if (s.length <= max) return s
        val cut = s.length - max
        val nl = s.indexOf('\n', cut)
        return "…\n" + s.substring(if (nl in cut until s.length) nl + 1 else cut)
    }

    private val SECRET = Regex("(?i)key|token|secret|pass|auth|cookie|vault|email|account|chat|login")

    /** Settings for the report: switches, numbers and short values; nothing that may be a key, long texts only by length. */
    fun settings(all: Map<String, *>): String = all.toSortedMap().entries.mapNotNull { (k, v) ->
        when {
            SECRET.containsMatchIn(k) -> if (v is String && v.isNotEmpty()) "$k = (set)" else null
            v is Boolean || v is Number -> "$k = $v"
            v is String && v.length <= 60 && '\n' !in v -> "$k = $v"
            v is String -> "$k = (${v.length} letters)"
            v is Set<*> -> "$k = (${v.size} items)"
            else -> null
        }
    }.joinToString("\n")

    fun reasonName(r: Int): String = when (r) {
        1 -> "EXIT_SELF"
        2 -> "SIGNALED"
        3 -> "LOW_MEMORY"
        4 -> "CRASH"
        5 -> "CRASH_NATIVE"
        6 -> "ANR"
        7 -> "INITIALIZATION_FAILURE"
        8 -> "PERMISSION_CHANGE"
        9 -> "EXCESSIVE_RESOURCE_USAGE"
        10 -> "USER_REQUESTED"
        11 -> "USER_STOPPED"
        12 -> "DEPENDENCY_DIED"
        13 -> "OTHER"
        14 -> "FREEZER"
        15 -> "PACKAGE_STATE_CHANGE"
        16 -> "PACKAGE_UPDATED"
        else -> "UNKNOWN($r)"
    }

    /** Reasons worth telling the user about. */
    fun isFailure(r: Int) = r == 4 || r == 5 || r == 6 || r == 7
}

/**
 * Freeze watchdog: pings the main thread; when it does not answer for 5 s the main stack
 * (and Lumen threads) go to lumen_logs/hang.txt, after 10 s a notification offers the log.
 * Works without the main thread, so it catches the "app isn't responding" case.
 */
object Hang {
    private const val DUMP_MS = 5_000L
    private const val NOTIFY_MS = 10_000L
    @Volatile private var answered = 0L
    @Volatile private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread({
            var asked = 0L
            var dumped = false
            var notified = false
            while (true) {
                try {
                    if (asked == 0L || answered >= asked) {
                        asked = SystemClock.uptimeMillis()
                        dumped = false
                        notified = false
                        main.post { answered = SystemClock.uptimeMillis() }
                    }
                    Thread.sleep(1000)
                    val wait = SystemClock.uptimeMillis() - asked
                    if (answered < asked) {
                        if (!dumped && wait >= DUMP_MS) {
                            dumped = true
                            dump(app, wait)
                        }
                        if (!notified && wait >= NOTIFY_MS) {
                            notified = true
                            dump(app, wait)
                            CrashLog.notify(app, CrashLog.tr(app, "Lumen не отвечает", "Lumen is not responding"),
                                CrashLog.tr(app, "Нажмите, чтобы отправить лог зависания", "Tap to send the freeze log"))
                        }
                    }
                } catch (e: InterruptedException) {
                    break
                } catch (ignored: Throwable) {
                }
            }
        }, "lumen-hang").apply {
            isDaemon = true
            start()
        }
    }

    private fun dump(ctx: Context, waitMs: Long) {
        val sb = StringBuilder()
        sb.append("=== ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            .append(" · main thread blocked ").append(waitMs / 1000).append(" s ===\n")
        val mainThread = Looper.getMainLooper().thread
        val all = runCatching { Thread.getAllStackTraces() }.getOrDefault(emptyMap())
        val mainFrames = all[mainThread] ?: mainThread.stackTrace
        sb.append(CrashText.stack("main", mainThread.state.name, mainFrames.map { it.toString() }, 80))
        all.entries.filter { (th, fr) -> th !== mainThread && fr.any { it.className.startsWith(CrashText.LUMEN_PKG) } }
            .take(12).forEach { (th, fr) -> sb.append('\n').append(CrashText.stack(th.name, th.state.name, fr.map { it.toString() }, 25)) }
        sb.append('\n')
        CrashLog.appendHang(ctx, sb.toString())
    }
}

object CrashLog {
    private const val CH = "lumen_crash"
    private const val HANG_MAX = 96 * 1024

    fun dir(ctx: Context) = File(ctx.filesDir, "lumen_logs").apply { mkdirs() }

    /** Works in any process: reads the language straight from prefs, no Lumen.init needed. */
    fun tr(ctx: Context, ru: String, en: String): String =
        if (runCatching { ctx.getSharedPreferences("lumen_prefs", Context.MODE_PRIVATE).getString("lang", "ru") }.getOrNull() == "en") en else ru

    @Synchronized
    fun appendHang(ctx: Context, text: String) {
        runCatching {
            val f = File(dir(ctx), "hang.txt")
            val old = if (f.exists()) f.readText() else ""
            f.writeText(CrashText.tail(old + text, HANG_MAX))
        }
    }

    fun notify(ctx: Context, title: String, text: String) {
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(CH, tr(ctx, "Lumen: сбои и зависания", "Lumen: crashes and freezes"), NotificationManager.IMPORTANCE_HIGH))
            }
            val open = PendingIntent.getActivity(ctx, 7301, Intent(ctx, CrashLogActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            @Suppress("DEPRECATION")
            val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, CH) else android.app.Notification.Builder(ctx)
            b.setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle(title).setContentText(text)
                .setStyle(android.app.Notification.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true)
            nm.notify(7301, b.build())
        }
    }

    /** On start: a crash or freeze since the last check → notification with the log (Android 11+). */
    fun checkLastExit(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        Thread({
            runCatching {
                val p = ctx.getSharedPreferences("lumen_prefs", Context.MODE_PRIVATE)
                val seen = p.getLong("exit_seen", 0)
                val am = ctx.getSystemService(ActivityManager::class.java) ?: return@runCatching
                val list = am.getHistoricalProcessExitReasons(null, 0, 5)
                val newest = list.maxOfOrNull { it.timestamp } ?: return@runCatching
                p.edit().putLong("exit_seen", newest).apply()
                if (seen == 0L) return@runCatching // first run of this feature: do not report old history
                val bad = list.firstOrNull { it.timestamp > seen && CrashText.isFailure(it.reason) } ?: return@runCatching
                val what = if (bad.reason == ApplicationExitInfo.REASON_ANR) tr(ctx, "завис", "froze") else tr(ctx, "закрылся с ошибкой", "crashed")
                L.w("exit", "last exit: ${CrashText.reasonName(bad.reason)} ${bad.description.orEmpty()}")
                notify(ctx, tr(ctx, "В прошлый раз Lumen $what", "Last time Lumen $what"), tr(ctx, "Нажмите, чтобы отправить лог", "Tap to send the log"))
            }
        }, "lumen-exit").apply { isDaemon = true }.start()
    }

    /** Android's record of recent exits, with the ANR trace digest. */
    private fun exits(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 30) return "(Android < 11: нет / not available)\n"
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return ""
        val list = runCatching { am.getHistoricalProcessExitReasons(null, 0, 8) }.getOrDefault(emptyList())
        if (list.isEmpty()) return "(нет записей / none)\n"
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
        var traces = 0
        return buildString {
            for (e in list) {
                append("- ").append(fmt.format(Date(e.timestamp))).append(" · ").append(e.processName).append(" · ")
                    .append(CrashText.reasonName(e.reason)).append(" · importance ").append(e.importance)
                    .append(" · pss ").append(e.pss / 1024).append(" MB")
                if (!e.description.isNullOrBlank()) append(" · ").append(e.description)
                append('\n')
                if (e.reason == ApplicationExitInfo.REASON_ANR && traces < 2) {
                    val d = runCatching { e.traceInputStream?.bufferedReader()?.useLines { CrashText.anrDigest(it) } }.getOrNull()
                    if (!d.isNullOrBlank()) {
                        traces++
                        append("```\n").append(d).append("\n```\n")
                    }
                }
            }
        }
    }

    private fun memory(ctx: Context): String {
        val m = android.app.ActivityManager.MemoryInfo()
        val am = ctx.getSystemService(android.app.ActivityManager::class.java) ?: return "?"
        am.getMemoryInfo(m)
        return "${m.availMem / (1024 * 1024)} of ${m.totalMem / (1024 * 1024)} MB free · for the app ${am.largeMemoryClass} MB" + if (m.lowMemory) " · LOW" else ""
    }

    private fun settings(ctx: Context): String = runCatching {
        CrashText.settings(ctx.getSharedPreferences("lumen_prefs", Context.MODE_PRIVATE).all)
    }.getOrElse { "? $it" }

    private fun logLines(ctx: Context): List<String> {
        val d = dir(ctx)
        return (listOf("lumen.log.2", "lumen.log.1", "lumen.log")).map { File(d, it) }.filter { it.exists() }
            .flatMap { runCatching { it.readLines() }.getOrDefault(emptyList()) }
    }

    private fun errorsOf(lines: List<String>): List<String> {
        val out = mutableListOf<String>()
        var keep = false
        for (l in lines) {
            if (!l.startsWith(" ")) keep = Regex("""^\S+ \S+ [EW]/""").containsMatchIn(l)
            if (keep) out.add(l)
        }
        return out
    }

    /** The whole crash/freeze report; reads files only, so it works in a separate process. */
    fun report(ctx: Context, logChars: Int = 3_500_000): String {
        val ver = runCatching {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            "${ctx.packageName} ${pi.versionName}"
        }.getOrDefault(ctx.packageName)
        val lines = logLines(ctx)
        val hang = File(dir(ctx), "hang.txt").let { if (it.exists()) runCatching { it.readText() }.getOrDefault("") else "" }
        val text = buildString {
            append("## Lumen — лог сбоя / crash log\n\n")
            append("- time: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())).append('\n')
            append("- app: ").append(ver).append('\n')
            append("- android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("- device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("- memory: ").append(memory(ctx)).append('\n')
            append("- free storage: ").append(ctx.filesDir.usableSpace / (1024 * 1024)).append(" MB\n")
            append("\n### Завершения по данным Android / exits\n\n").append(exits(ctx))
            append("\n### Зависания (сторож Lumen) / freezes\n\n")
            append(if (hang.isBlank()) "(нет / none)\n" else "```\n" + CrashText.tail(hang, 40_000) + "```\n")
            append("\n### Ошибки журнала / log errors\n\n```\n").append(CrashText.tail(errorsOf(lines).takeLast(250).joinToString("\n"), 40_000)).append("\n```\n")
            append("\n### Настройки без ключей / settings without keys\n\n```\n").append(settings(ctx)).append("\n```\n")
            append("\n### Весь журнал: экраны, задачи, запросы / the whole log: ${lines.size} lines\n\n```\n").append(CrashText.tail(lines.joinToString("\n"), logChars)).append("\n```\n")
        }
        return L.redact(text)
    }
}

/**
 * "Send the crash log": a plain screen in its own process (:crashlog), so it opens even
 * while the main app is frozen. No Lumen.init, no Lumen UI kit.
 */
class CrashLogActivity : Activity() {
    private var text = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val bg = if (night) Color.rgb(20, 20, 24) else Color.rgb(250, 250, 252)
        val fg = if (night) Color.rgb(230, 230, 235) else Color.rgb(25, 25, 30)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(pad, pad, pad, pad)
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            @Suppress("DEPRECATION")
            v.setPadding(pad + ins.systemWindowInsetLeft, pad + ins.systemWindowInsetTop, pad + ins.systemWindowInsetRight, pad + ins.systemWindowInsetBottom)
            ins
        }
        fun tr(ru: String, en: String) = CrashLog.tr(this, ru, en)
        root.addView(TextView(this).apply {
            text = tr("Полный лог", "Full log")
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(fg)
        })
        root.addView(TextView(this).apply {
            text = tr("Устройство, настройки, закрытия и зависания, ошибки и все шаги приложения: экраны, задачи, запросы к ИИ. Ключи и токены вырезаны. «В файл» сохраняет в Загрузки/Lumen.",
                "Device, settings, exits and freezes, errors and every step of the app: screens, tasks, AI requests. Keys and tokens are removed. \"Save\" puts the file into Downloads/Lumen.")
            setTextColor(fg)
            setPadding(0, pad / 2, 0, pad / 2)
        })
        // two rows of two: four names do not fit one row of a phone
        val rows = List(2) { LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL } }
        var placed = 0
        val fresh = runCatching { getSharedPreferences("lumen_prefs", Context.MODE_PRIVATE).getString("design", "new") }.getOrNull() != "classic"
        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            this.text = label
            isAllCaps = false
            if (fresh) {
                val main = placed == 0
                stateListAnimator = null
                setTextColor(if (main) (if (night) Color.rgb(12, 31, 74) else Color.WHITE) else fg)
                background = android.graphics.drawable.InsetDrawable(android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = pad * 1.5f
                    setColor(if (main) (if (night) Color.rgb(168, 199, 250) else Color.rgb(30, 94, 196)) else if (night) Color.rgb(48, 52, 62) else Color.rgb(217, 230, 255))
                }, pad / 4)
            }
            setOnClickListener { if (this@CrashLogActivity.text.isNotEmpty()) onClick() }
            rows[placed++ / 2].addView(this, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        button(if (fresh) tr("В файл", "Save") else tr("💾 В файл", "💾 Save")) { saveFile() }
        button(tr("Отправить", "Send")) { shareFile() }
        button(tr("Текстом", "As text")) { shareText() }
        button(tr("Копировать", "Copy")) { copy() }
        rows.forEach { root.addView(it) }
        val body = TextView(this).apply {
            text = tr("Собираю…", "Collecting…")
            setTextColor(fg)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        Thread {
            val r = runCatching { CrashLog.report(this) }.getOrElse { "report failed: $it" }
            runOnUiThread {
                text = r
                // the whole log is for the file: a text view of megabytes freezes
                body.text = if (r.length <= SHOWN) r else r.take(SHOWN / 3) + "\n\n… " + tr("середина — в файле", "the middle is in the file") + " …\n\n" + r.takeLast(SHOWN * 2 / 3)
            }
        }.start()
    }

    private fun saveFile() {
        val name = "lumen-log-" + SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US).format(Date()) + ".txt"
        if (Build.VERSION.SDK_INT < 29) return pickPlace(name)
        Thread {
            val ok = runCatching {
                val store = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val uri = contentResolver.insert(store, android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/Lumen")
                })!!
                contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
            }.isSuccess
            runOnUiThread {
                if (ok) Toast.makeText(this, CrashLog.tr(this, "Сохранено: Загрузки/Lumen/", "Saved: Downloads/Lumen/") + name, Toast.LENGTH_LONG).show()
                else pickPlace(name)
            }
        }.start()
    }

    private fun pickPlace(name: String) {
        @Suppress("DEPRECATION")
        runCatching {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, name), 1)
        }.onFailure { shareFile() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        val ok = runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }.isSuccess
        Toast.makeText(this, if (ok) CrashLog.tr(this, "Сохранено", "Saved") else CrashLog.tr(this, "Не удалось сохранить", "Cannot save"), Toast.LENGTH_SHORT).show()
    }

    private fun shareFile() {
        runCatching {
            val dir = File(externalCacheDir ?: cacheDir, "reports").apply { mkdirs() }
            val f = File(dir, "lumen-crash-log.txt").apply { writeText(text) }
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.provider", f)
            val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, "Lumen crash log").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "Lumen crash log"))
        }.onFailure { shareText() }
    }

    private fun shareText() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Lumen crash log")
            .putExtra(Intent.EXTRA_TEXT, CrashText.tail(text, 90_000))
        runCatching { startActivity(Intent.createChooser(i, "Lumen crash log")) }
    }

    private fun copy() {
        runCatching {
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Lumen crash log", CrashText.tail(text, 150_000)))
            Toast.makeText(this, CrashLog.tr(this, "Скопировано", "Copied"), Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        /** Letters shown on the screen. */
        private const val SHOWN = 60_000

        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, CrashLogActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
