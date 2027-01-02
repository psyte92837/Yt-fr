/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Global app state for the Lumen analysis module. All data stays on the device. */
object Lumen {
    lateinit var app: Context
        private set
    lateinit var prefs: SharedPreferences
        private set

    val io: ExecutorService = Executors.newFixedThreadPool(3)
    private val main by lazy { Handler(Looper.getMainLooper()) }



    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        prefs = app.getSharedPreferences("lumen_prefs", Context.MODE_PRIVATE)
        LumenEnv.ready = true
        L.init(app)
        Hang.start(app)
        CrashLog.checkLastExit(app)
        BgTasks.hook(app)
        Nav.hook(app)
    }

    fun ui(block: () -> Unit) {
        main.post(block)
    }

    /** Runs [work] in background and delivers the result (or error) on the main thread. */
    fun <T> async(work: () -> T, onError: (Throwable) -> Unit = {}, onDone: (T) -> Unit) {
        // listed in the task manager (no notification), so a hung load can be stopped
        val task = BgTasks.quiet(t("Фоновая операция", "Background operation"), onError)
        io.execute {
            BgTasks.adopt(task)
            try {
                val r = work()
                ui { if (BgTasks.end(task)) onDone(r) }
            } catch (t: Throwable) {
                // a refused send is the user's choice, not a bug: no stack trace in the error log
                if (t is SendCancelled) L.w("async", t.message.orEmpty())
                else if (!task.cancelled) L.e("async", t.message ?: t.javaClass.simpleName, t)
                ui { if (BgTasks.end(task)) onError(t) }
            } finally {
                BgTasks.adopt(null)
            }
        }
    }
}

/** Settings asked in the first-run wizard and editable later. */
/** Channel name for reports, with a link when the setting is on. Pure with an explicit [on]. */
object ChLink {
    val on: Boolean get() = runCatching { Settings.reportChannelLinks }.getOrDefault(false)

    /** Markdown: "[Name](url)"; just the name when off or without url. */
    fun md(name: String, url: String, on: Boolean = this.on): String {
        val u = url.trim()
        if (!on || !u.startsWith("http")) return name
        return "[" + name.ifBlank { u }.replace("[", "(").replace("]", ")") + "](" + u.replace(" ", "%20").replace(")", "%29") + ")"
    }

    /** Plain text: "Name (url)"; just the name when off or without url. */
    fun plain(name: String, url: String, on: Boolean = this.on): String {
        val u = url.trim()
        if (!on || !u.startsWith("http")) return name
        return if (name.isBlank()) u else "$name ($u)"
    }
}

object Settings {
    private val p get() = Lumen.prefs

    /** Interface language in use: ru, en or a code of [I18n.LANGS] ("auto" resolved to the system one). */
    var lang: String
        get() = langChoice.let { if (it == "auto") I18n.auto() else it }
        set(v) = p.edit().putString("lang", v).apply()

    /** What the user chose: a language code or "auto" (follow the system; the default of Lumen Studio). */
    val langChoice: String
        get() = p.getString("lang", null) ?: if (Flavor.STUDIO) "auto" else "ru"

    /** Minutes without progress after which a task is stopped (0 = never). */
    /** Reports that mention channels also give a link to the channel. */
    var reportChannelLinks: Boolean
        get() = p.getBoolean("report_ch_links", false)
        set(v) = p.edit().putBoolean("report_ch_links", v).apply()

    /** On-device AI agents (Gemini via Android AppFunctions, Android 16+) may read projects. */
    /** Several Gemini keys: switch to the next one on a limit or a rejected key ([GeminiPool]). */
    var geminiRotate: Boolean
        get() = p.getBoolean("gemini_rotate", true)
        set(v) = p.edit().putBoolean("gemini_rotate", v).apply()

    var agentAccess: Boolean
        get() = p.getBoolean("agent_access", true)
        set(v) = p.edit().putBoolean("agent_access", v).apply()

    var taskStuckMin: Int
        get() = p.getInt("task_stuck_min", TaskHealth.DEFAULT_MIN)
        set(v) = p.edit().putInt("task_stuck_min", v).apply()

    /** Heads-up notification when a long task finishes. */
    var notifyDone: Boolean
        get() = p.getBoolean("notify_done", true)
        set(v) = p.edit().putBoolean("notify_done", v).apply()

    /** Vibrate with that notification. */
    var vibrateDone: Boolean
        get() = p.getBoolean("vibrate_done", true)
        set(v) = p.edit().putBoolean("vibrate_done", v).apply()

    /** "new" (default) or "classic": the look and the layout of the screens ([Fresh]). */
    var design: String
        get() = p.getString("design", Fresh.NEW) ?: Fresh.NEW
        set(v) = p.edit().putString("design", v).apply()

    /** "system", "light", "dark" or "black" (AMOLED). */
    var theme: String
        get() = when {
            p.contains("theme_new") && design != Fresh.CLASSIC -> p.getString("theme_new", "system") ?: "system"
            // a dark gradient of the classic look means the user wants it dark
            design != Fresh.CLASSIC && Palette.hasGradient(p.getString("style", "none") ?: "none") -> "dark"
            else -> p.getString("theme", "system") ?: "system"
        }
        set(v) = p.edit().putString(if (design == Fresh.CLASSIC) "theme" else "theme_new", v).apply()

    /** "dynamic" (Material You) or a fixed accent preset name. */
    var accent: String
        get() = if (design == Fresh.CLASSIC) p.getString("accent", "dynamic") ?: "dynamic" else p.getString("accent_new", "lumen") ?: "lumen"
        set(v) = p.edit().putString(if (design == Fresh.CLASSIC) "accent" else "accent_new", v).apply()

    /** "none" or a gradient theme name (overrides theme and accent). */
    var style: String
        get() = if (design != Fresh.CLASSIC) p.getString("style_new", "none") ?: "none" else (p.getString("style", "none") ?: "none").let { v ->
            // the light gradient themes are gone: the plain white theme instead
            if (v in Palette.REMOVED_LIGHT) { p.edit().putString("style", "none").putString("theme", "light").apply(); "none" } else v
        }
        set(v) = p.edit().putString(if (design == Fresh.CLASSIC) "style" else "style_new", v).apply()

    /** Text scale in percent. */
    var textScale: Int
        get() = p.getInt("text_scale", 100)
        set(v) = p.edit().putInt("text_scale", v).apply()

    var wizardDone: Boolean
        get() = p.getBoolean("wizard_done", false)
        set(v) = p.edit().putBoolean("wizard_done", v).apply()

    /** "analytics" = only analysis UI, "player" = analysis + NewPipe player. */
    var mode: String
        get() = p.getString("mode", "analytics") ?: "analytics"
        set(v) = p.edit().putString("mode", v).apply()

    var monitoringAllowed: Boolean
        get() = p.getBoolean("monitoring_allowed", false)
        set(v) = p.edit().putBoolean("monitoring_allowed", v).apply()

    var defaultMonitorHours: Int
        get() = p.getInt("monitor_hours", 24)
        set(v) = p.edit().putInt("monitor_hours", v).apply()

    var aiTranscriptionAllowed: Boolean
        get() = p.getBoolean("ai_transcription", false)
        set(v) = p.edit().putBoolean("ai_transcription", v).apply()

    var backupTreeUri: String?
        get() = p.getString("backup_tree", null)
        set(v) = p.edit().putString("backup_tree", v).apply()

    /** Delay between YouTube requests, protects from rate limiting. */
    var requestDelayMs: Int
        get() = p.getInt("request_delay", 800)
        set(v) = p.edit().putInt("request_delay", v).apply()

    /** How many requests/AI calls run at once (1 = strictly sequential). */
    var parallel: Int
        get() = p.getInt("parallel", 3).coerceIn(1, 8)
        set(v) = p.edit().putInt("parallel", v).apply()

    /** Store comment authors as stable pseudonyms (u_xxxxxxxx) instead of names. */
    var anonymizeAuthors: Boolean
        get() = p.getBoolean("anonymize_authors", true)
        set(v) = p.edit().putBoolean("anonymize_authors", v).apply()

    /** Opt-in: use Google autocomplete for keyword research. */
    var googleSuggest: Boolean
        get() = p.getBoolean("google_suggest", false)
        set(v) = p.edit().putBoolean("google_suggest", v).apply()

    var activeProvider: String
        get() = p.getString("active_provider", "") ?: ""
        set(v) = p.edit().putString("active_provider", v).apply()

    /** Max characters per chunk for map-reduce summarisation. */
    var chunkChars: Int
        get() = p.getInt("chunk_chars", 24000)
        set(v) = p.edit().putInt("chunk_chars", v).apply()

    /** The user picked the chunk size: it is kept even for big-context models. */
    val chunkUserSet: Boolean get() = p.contains("chunk_chars")

    var priceInPerM: Double
        get() = p.getFloat("price_in", 0f).toDouble()
        set(v) = p.edit().putFloat("price_in", v.toFloat()).apply()

    var priceOutPerM: Double
        get() = p.getFloat("price_out", 0f).toDouble()
        set(v) = p.edit().putFloat("price_out", v.toFloat()).apply()
}

/** Inline RU/EN localisation, switchable inside the app without changing the system locale. */
/** Android-free flag: false in plain JVM unit tests, where no app context exists. */
object LumenEnv {
    @Volatile var ready = false
}

fun t(ru: String, en: String): String = I18n.pick(ru, en)

/** t() with templates: written by the Lumen Studio build for t("… $x", "… $x") (key = English with {N}). */
fun tf(ru: String, key: String, vararg args: Any?): String = I18n.pickF(ru, key, args)

object Fmt {
    fun date(ms: Long): String =
        if (ms <= 0) "—" else SimpleDateFormat("dd.MM.yyyy", Locale.US).format(Date(ms))

    fun dateTime(ms: Long): String =
        if (ms <= 0) "—" else SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(Date(ms))

    fun isoDay(ms: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

    fun parseIsoDay(s: String): Long = try {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(s.trim())?.time ?: -1L
    } catch (e: Exception) {
        -1L
    }

    fun num(n: Long): String = when {
        n < 0 -> "—"
        Fresh.on && Settings.lang == "ru" && n >= 1_000 -> {
            val (d, unit) = if (n >= 1_000_000_000) 1e9 to "млрд" else if (n >= 1_000_000) 1e6 to "млн" else 1e3 to "тыс."
            (if (n / d >= 10 || n % d.toLong() < d / 20) String.format(Locale.US, "%.0f", n / d) else String.format(Locale.US, "%.1f", n / d).replace('.', ',')) + "\u00A0" + unit
        }
        n >= 1_000_000_000 -> String.format(Locale.US, "%.1fB", n / 1e9)
        n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1e6)
        n >= 10_000 -> String.format(Locale.US, "%.0fK", n / 1e3)
        n >= 1_000 -> String.format(Locale.US, "%.1fK", n / 1e3)
        else -> n.toString()
    }

    fun duration(sec: Long): String {
        if (sec <= 0) return "—"
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }
}

fun sha1(s: String): String {
    val d = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
    return d.joinToString("") { String.format("%02x", it) }
}

fun newId(): String = java.lang.Long.toString(System.currentTimeMillis(), 36) +
    java.lang.Integer.toString((Math.random() * 1296).toInt(), 36)

/** Id prefix of sources imported from files (TXT/CSV/JSON), not YouTube videos. */
const val LOCAL_PREFIX = "src_"

fun isLocalSource(id: String) = id.startsWith(LOCAL_PREFIX)


/**
 * Bounded parallelism for network and AI work. Workers run on their own pool (not [Lumen.io]),
 * so a job that waits for them never starves itself.
 */
object Par {
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "lumen-par").apply { isDaemon = true } }
    private val gateLock = Any()
    private var nextSlot = 0L

    /** Worker count for a task kind: user setting, never more than [items]. */
    fun threads(items: Int, max: Int = Settings.parallel): Int = maxOf(1, minOf(items, max))

    /**
     * Workers for reading YouTube when every request goes through [gate]: that one keeps the rate of the settings, and more
     * workers only fill the time spent on waiting for answers. One by one stays one by one.
     */
    val readers: Int get() = Settings.parallel.let { if (it <= 1) 1 else maxOf(6, it) }

    /**
     * Spaces YouTube request starts by requestDelayMs / parallel across all threads, so latency overlaps
     * while the overall rate stays bounded (with parallel = 1 it is the old fixed pause).
     */
    fun gate(delayMs: Int = Settings.requestDelayMs, workers: Int = Settings.parallel) {
        BgTasks.checkpoint()
        if (workers <= 1) {
            if (delayMs > 0) Thread.sleep(delayMs.toLong())
            return
        }
        val step = maxOf(100L, delayMs.toLong() / workers)
        val wait = synchronized(gateLock) {
            val now = System.currentTimeMillis()
            val slot = maxOf(now, nextSlot)
            nextSlot = slot + step
            slot - now
        }
        if (wait > 0) Thread.sleep(wait)
    }

    /**
     * Applies [f] to every item with at most [threads] running at once; results keep the input order.
     * An item that was skipped (cancelled) or threw is null; failures are logged, not propagated.
     */
    fun <T, R : Any> map(items: List<T>, threads: Int = Settings.parallel, cancel: AtomicBoolean? = null, f: (Int, T) -> R?): List<R?> {
        val out = arrayOfNulls<Any>(items.size)
        if (items.isEmpty()) return emptyList()
        val n = threads(items.size, threads)
        val owner = BgTasks.current()
        if (n == 1) {
            for ((i, x) in items.withIndex()) {
                if (cancel?.get() == true || owner?.cancelled == true) break
                out[i] = try { f(i, x) } catch (e: Exception) { L.w("par", "item $i failed: ${e.message}"); null }
            }
        } else {
            val next = AtomicInteger(0)
            val done = CountDownLatch(n)
            repeat(n) {
                pool.execute {
                    BgTasks.adopt(owner)
                    try {
                        while (cancel?.get() != true && owner?.cancelled != true) {
                            val i = next.getAndIncrement()
                            if (i >= items.size) break
                            out[i] = try { f(i, items[i]) } catch (e: Exception) { L.w("par", "item $i failed: ${e.message}"); null }
                        }
                    } finally {
                        BgTasks.adopt(null)
                        done.countDown()
                    }
                }
            }
            done.await()
        }
        @Suppress("UNCHECKED_CAST")
        return out.toList() as List<R?>
    }

    /** Like [map] but every item must succeed: the first failure is rethrown after the workers stop. */
    fun <T, R : Any> mapAll(items: List<T>, threads: Int = Settings.parallel, cancel: AtomicBoolean? = null, f: (Int, T) -> R): List<R> {
        val failure = java.util.concurrent.atomic.AtomicReference<Exception?>(null)
        val stop = AtomicBoolean(false)
        val res = map(items, threads, cancel) { i, x ->
            if (stop.get()) return@map null
            try {
                f(i, x)
            } catch (e: Exception) {
                failure.compareAndSet(null, e)
                stop.set(true)
                null
            }
        }
        failure.get()?.let { throw it }
        if (cancel?.get() == true && res.any { it == null }) throw java.util.concurrent.CancellationException()
        @Suppress("UNCHECKED_CAST")
        return res as List<R>
    }

    /** Runs [f] on every item in parallel, ignoring results. */
    fun <T> each(items: List<T>, threads: Int = Settings.parallel, cancel: AtomicBoolean? = null, f: (Int, T) -> Unit) {
        map<T, Unit>(items, threads, cancel) { i, x -> f(i, x) }
    }

    /**
     * Worth another try: rate limits and server errors (HTTP 429/5xx) and dropped connections
     * (a stale keep-alive closed by the server gives "unexpected end of stream", resets, refused).
     * Read timeouts are not retried: they already waited minutes.
     */
    fun transient(e: Throwable): Boolean {
        val m = e.message.orEmpty()
        if (Regex("^HTTP (429|500|502|503|504|529)\\b").containsMatchIn(m)) return true
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth++ < 6) {
            if (c is java.net.SocketTimeoutException) return c.message.orEmpty().contains("connect", true)
            if (c is java.io.EOFException || c is java.net.ConnectException || c is java.net.SocketException ||
                c is java.net.UnknownHostException || c is javax.net.ssl.SSLException) return true
            val cm = c.message.orEmpty()
            if (cm.contains("unexpected end of stream", true) || cm.contains("connection reset", true)) return true
            c = c.cause
        }
        return false
    }

    /** Retries [transient] failures with growing pauses; other errors pass through. */
    fun <T> retrying(attempts: Int = 4, again: (Exception) -> Boolean = { transient(it) }, f: () -> T): T {
        var last: Exception? = null
        for (a in 0 until attempts) {
            try {
                return f()
            } catch (e: Exception) {
                last = e
                if (!again(e) || a == attempts - 1) throw e
                BgTasks.checkpoint()
                Thread.sleep(1500L * (a + 1) * (a + 1))
            }
        }
        throw last ?: IllegalStateException()
    }
}
