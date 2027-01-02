/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import java.util.concurrent.CancellationException

/** Background work lives through a lost connection: it waits for the network and goes on from the same step. */
object NetWait {
    /** Pauses between tries while the phone says it is online (a switch of networks, a weak signal), s. */
    val WAITS = listOf(2, 5, 10, 20, 30, 60, 60)
    /** How long a phone without any network is waited for. */
    const val OFFLINE_MS = 30L * 60_000

    private val MARKS = listOf("socket is closed", "socket closed", "connection reset", "connection abort", "broken pipe", "unexpected end", "stream was reset", "connection shutdown",
        "failed to connect", "unable to resolve host", "network is unreachable", "no route to host", "software caused connection", "timeout", "timed out")

    /** The connection broke, as opposed to an answer with a refusal. */
    fun isDrop(e: Throwable?): Boolean {
        var c = e
        var depth = 0
        var drop = false
        while (c != null && depth++ < 8) {
            // a wrong certificate does not get right with time
            if (c is java.security.cert.CertificateException || c is CancellationException || c is InterruptedException) return false
            val m = c.message.orEmpty()
            if (c is java.net.SocketException || c is java.net.SocketTimeoutException || c is java.net.UnknownHostException || c is java.io.EOFException ||
                c is java.io.IOException && MARKS.any { m.contains(it, ignoreCase = true) }) drop = true
            c = c.cause
        }
        return drop
    }

    fun message(e: Throwable): String = if (isDrop(e)) t("Интернет оборвался и долго не возвращался. Нажмите «Повторить» в истории.", "The internet was lost and did not come back for long. Tap \"Retry\" in the history.") else YtBlock.message(e)

    /** The same in short, for a question asked from a screen. */
    fun reason(e: Throwable): String = if (isDrop(e)) t("нет связи", "no connection") else YtBlock.message(e).take(200)

    fun online(): Boolean = try {
        val cm = Lumen.app.getSystemService(android.net.ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: Exception) {
        true
    }

    /** One wait for the network; [tries] and [lost] are kept between the calls of one piece of work. */
    class Patience(private val cancelled: () -> Boolean, private val say: (String) -> Unit, private val online: () -> Boolean = NetWait::online, private val sleep: (Long) -> Unit = Thread::sleep,
                   private val log: (String) -> Unit = { L.w("net", it) }) {
        private var tries = 0
        private var lost = 0L

        /** Waits after the drop [e]; false when there is no point to wait any more. */
        fun again(e: Throwable): Boolean {
            if (cancelled() || !isDrop(e)) return false
            log("dropped: ${e.message}")
            if (!online()) {
                while (!online()) {
                    if (lost >= OFFLINE_MS) return false
                    say(t("Нет интернета, жду…", "No internet, waiting…"))
                    hold(2_000)
                    lost += 2_000
                }
                tries = 0
                // the network has just come up: names may not resolve yet
                hold(1_500)
                return true
            }
            if (tries >= WAITS.size) return false
            val s = WAITS[tries++]
            say(t("Связь оборвалась, пробую ещё раз через $s с…", "The connection dropped, trying again in $s s…"))
            hold(s * 1000L)
            return true
        }

        /** Something came through: the count starts anew. */
        fun moved() {
            tries = 0
        }

        private fun hold(ms: Long) {
            var left = ms
            while (left > 0) {
                if (cancelled()) throw CancellationException()
                sleep(minOf(250, left))
                left -= 250
            }
        }
    }

    /** [f], run again after every lost connection. */
    fun <T> run(cancelled: () -> Boolean, say: (String) -> Unit, f: () -> T): T {
        val p = Patience(cancelled, say)
        while (true) {
            try {
                return f()
            } catch (e: Exception) {
                if (!p.again(e)) throw e
            }
        }
    }

    private val voice = ThreadLocal<(String) -> Unit>()

    /** Waits deep inside downloads started by [f] are told to [say]. */
    fun <T> telling(say: (String) -> Unit, f: () -> T): T {
        val was = voice.get()
        voice.set(say)
        try {
            return f()
        } finally {
            voice.set(was)
        }
    }

    fun tell(s: String) { voice.get()?.invoke(s) }
}
