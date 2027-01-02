/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.webkit.CookieManager
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException

/** The Yandex account for the live voices: the token is encrypted in [KeyVault] and never goes to a proxy. */
object YaAccount {
    private const val KEY = "yandex_vot"

    val token: String?
        get() = KeyVault.get(KEY)?.takeIf { it.isNotBlank() && System.currentTimeMillis() < Lumen.prefs.getLong("dub_token_until", Long.MAX_VALUE) }

    /** Ends the sign in with the [code] Yandex gave. Network; worker thread. */
    fun finish(a: YaAuth.Attempt, code: String) {
        val c = URL(YaAuth.TOKEN_URL).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(YaAuth.form(a, code).toByteArray()) }
            val ok = c.responseCode == 200
            val o = runCatching { JSONObject((if (ok) c.inputStream else c.errorStream).bufferedReader().readText()) }.getOrDefault(JSONObject())
            val token = o.optString("access_token")
            if (!ok || token.isBlank()) throw IOException(t("Яндекс не принял вход: ", "Yandex refused the sign-in: ") + o.optString("error_description").ifBlank { "HTTP ${c.responseCode}" })
            KeyVault.put(KEY, token)
            val life = o.optLong("expires_in")
            Lumen.prefs.edit().putLong("dub_token_until", if (life > 0) System.currentTimeMillis() + life * 1000 else Long.MAX_VALUE).apply()
        } finally {
            c.disconnect()
        }
    }

    /** A token got elsewhere and pasted by hand. */
    fun use(token: String) {
        KeyVault.put(KEY, token.trim().removePrefix("OAuth ").trim())
        Lumen.prefs.edit().remove("dub_token_until").apply()
    }

    fun forget() = KeyVault.put(KEY, "")

    /** Forgets the token and the Yandex cookies of the sign-in page. Main thread. */
    fun signOut() {
        forget()
        runCatching {
            val m = CookieManager.getInstance()
            for (host in listOf("yandex.ru", "passport.yandex.ru", "oauth.yandex.ru", "ya.ru")) {
                m.getCookie("https://$host").orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.forEach { n ->
                    m.setCookie("https://$host", "$n=; Max-Age=0; Path=/; Secure")
                    m.setCookie("https://$host", "$n=; Max-Age=0; Path=/; Domain=.${host.split('.').takeLast(2).joinToString(".")}; Secure")
                }
            }
            m.flush()
        }.onFailure { L.w("dub", "cookies: ${it.message}") }
    }
}

/**
 * Gets the translated track of a video from Yandex (see [YaProto]). A video nobody translated before needs its sound
 * sent first: the server waits for it, and without it the translation fails for everybody — so the sound is
 * downloaded before the translation is ordered. Blocking; worker thread.
 */
class DubNet(private val o: Dub.Opt, private val cancelled: () -> Boolean, private val say: (String) -> Unit) {
    class Video(val id: String, val title: String, val durMs: Long, val source: String)
    class Track(val url: String, val live: Boolean)

    class Refused(message: String, val login: Boolean = false, val final: Boolean = false) : IOException(message)
    private class Http(val code: Int, path: String) : IOException("Yandex: HTTP $code $path")

    companion object {
        private const val SUBS_WAIT_MS = 15L * 60_000

        /** The token when live voices can be asked for, otherwise null. */
        fun liveToken(o: Dub.Opt): String? = if (o.liveAllowed()) YaAccount.token else null
    }

    private var uuid = ""
    private var secret = ""
    private var until = 0L

    /** [sound] downloads the original sound of the video (called at most once). [note] tells why the plain voice is used. */
    fun track(v: Video, sound: () -> File, note: (String) -> Unit): Track {
        var file: File? = null
        val src = { file ?: sound().also { file = it } }
        if (o.voice == Dub.VOICE_LIVE && o.target == "ru") {
            val token = liveToken(o)
            if (token == null) {
                note(if (o.proxy.isNotEmpty()) t("через прокси живые голоса не работают, взят обычный", "live voices do not work through a proxy, the plain one is used")
                else t("без входа в Яндекс — обычный голос", "without the Yandex sign-in — the plain voice"))
            } else {
                try {
                    return ask(v, src, true, token)
                } catch (e: Refused) {
                    if (e.final) throw e
                    if (e.login) {
                        YaAccount.forget()
                        note(t("Яндекс просит войти заново, взят обычный голос", "Yandex asks to sign in again, the plain voice is used"))
                    } else note(t("живых голосов для этого видео нет, взят обычный", "no live voices for this video, the plain one is used"))
                    L.w("dub", "live voice: ${e.message}")
                }
            }
        }
        return ask(v, src, false, null)
    }

    private fun ask(v: Video, sound: () -> File, live: Boolean, token: String?): Track {
        val url = YaProto.videoUrl(v.id)
        val sec = v.durMs / 1000.0
        val end = System.currentTimeMillis() + Dub.MAX_WAIT_MS
        say(t("Яндекс: ищу готовый перевод…", "Yandex: looking for a ready translation…"))
        // no answer about the cache is not a reason to stop: the sound is then downloaded just in case
        val ready = runCatching { YaProto.cached(signed("POST", YaProto.CACHE, YaProto.cache(url, sec, v.source, o.target), null), live) }
            .onFailure { if (it is CancellationException) throw it else L.w("dub", "cache: ${it.message}") }.getOrDefault(false)
        if (!ready) sound()
        var attempt = 0
        var drops = 0
        var sent = false
        while (System.currentTimeMillis() < end) {
            stopCheck()
            val a = try {
                YaProto.answer(signed("POST", YaProto.TRANSLATE, YaProto.translate(url, v.title, sec, v.source, o.target, live, attempt == 0), token))
            } catch (e: IOException) {
                // the phone may lose the network for a moment during these minutes
                if (++drops > 4) throw e
                L.w("dub", "ask again: ${e.message}")
                pause(5 * drops, t("Нет связи с Яндексом, пробую ещё раз", "No connection to Yandex, trying again"))
                continue
            }
            drops = 0
            when (a.state) {
                YaProto.State.READY -> return Track(a.url.ifBlank { throw Refused(t("Яндекс не дал ссылку на перевод", "Yandex gave no link to the translation")) }, a.live)
                // the first minutes are ready: a file needs all of them
                YaProto.State.PART, YaProto.State.WAIT -> pause(Dub.pollSeconds(a.seconds, attempt),
                    t("Яндекс переводит", "Yandex is translating") + if (a.seconds > 0) t(" · ещё около ${StudioCuts.stamp(a.seconds * 1000L)}", " · about ${StudioCuts.stamp(a.seconds * 1000L)} left") else "")
                YaProto.State.NEED_AUDIO -> {
                    if (!sent) {
                        send(url, a.id, sound())
                        sent = true
                    }
                    pause(10, t("Яндекс слушает видео", "Yandex is listening to the video"))
                }
                YaProto.State.NEED_LOGIN -> throw Refused(t("Яндекс требует вход в аккаунт", "Yandex requires a sign-in"), login = true)
                YaProto.State.FAILED -> {
                    val mute = a.message.contains("нет речи", ignoreCase = true)
                    throw Refused(if (mute) t("В видео нет речи", "There is no speech in the video")
                    else t("Яндекс не перевёл видео", "Yandex did not translate the video") + if (a.message.isNotBlank()) ": ${a.message.take(200)}" else "", final = mute)
                }
            }
            attempt++
        }
        throw Refused(t("Яндекс не закончил перевод за час. Попробуйте позже: готовое он помнит.", "Yandex did not finish in an hour. Try later: it remembers what is ready."), final = true)
    }

    private fun send(url: String, translationId: String, f: File) {
        val fileId = java.util.UUID.randomUUID().toString()
        RandomAccessFile(f, "r").use { r ->
            val count = ((r.length() + YaProto.PART - 1) / YaProto.PART).toInt().coerceAtLeast(1)
            for (i in 0 until count) {
                val b = ByteArray(minOf(YaProto.PART.toLong(), r.length() - r.filePointer).toInt())
                r.readFully(b)
                var n = 0
                while (true) {
                    stopCheck()
                    say(t("Отправляю звук Яндексу", "Sending the sound to Yandex") + " · ${i * 100 / count}/100")
                    try {
                        signed("PUT", YaProto.AUDIO, YaProto.audio(url, translationId, fileId, i, count, b), null)
                        break
                    } catch (e: IOException) {
                        if (++n >= 5) throw e
                        L.w("dub", "part $i: ${e.message}")
                        pause(2 * n, t("Отправляю звук Яндексу ещё раз", "Sending the sound to Yandex again"))
                    }
                }
            }
        }
    }

    /**
     * Translated subtitles of a video whose translation is ready (JSON of Yandex); "" when there are none. [wait] — stay until
     * the server makes them, otherwise only ready ones are taken.
     */
    fun subs(v: Video, wait: Boolean): String {
        val end = System.currentTimeMillis() + SUBS_WAIT_MS
        while (true) {
            stopCheck()
            val body = YaProto.subs(YaProto.videoUrl(v.id), v.source)
            val (waiting, url) = YaProto.subsAnswer(signed("POST", YaProto.SUBS, body, null, "Vsubs"), v.source, o.target)
            if (url.isNotEmpty()) {
                val f = File.createTempFile("subs", ".json", Lumen.app.cacheDir)
                try {
                    fetch(url, f, t("Скачиваю субтитры", "Downloading the subtitles"))
                    return f.readText()
                } finally {
                    f.delete()
                }
            }
            if (!waiting || !wait || System.currentTimeMillis() > end) return ""
            pause(15, t("Яндекс готовит субтитры", "Yandex is making the subtitles"))
        }
    }

    /** Downloads the finished track (MP3) into [dst]. */
    fun load(t0: Track, dst: File) {
        var n = 0
        while (true) {
            try {
                return fetch(YaProto.trackUrl(t0.url, o.proxy), dst, t("Скачиваю перевод", "Downloading the translation"))
            } catch (e: IOException) {
                if (++n >= 4) throw e
                L.w("dub", "track: ${e.message}")
                pause(3 * n, t("Скачиваю перевод ещё раз", "Downloading the translation again"))
            }
        }
    }

    private fun fetch(url: String, dst: File, what: String) {
        if (!url.startsWith("https://")) throw IOException("Yandex: bad track address")
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", YaProto.USER_AGENT)
            if (c.responseCode != 200) throw Http(c.responseCode, "track")
            val total = c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
            var done = 0L
            var last = -1L
            val buf = ByteArray(1 shl 15)
            c.inputStream.use { i ->
                dst.outputStream().use { out ->
                    while (true) {
                        stopCheck()
                        val k = i.read(buf)
                        if (k < 0) break
                        out.write(buf, 0, k)
                        done += k
                        val p = if (total > 0) done * 100 / total else 0
                        if (p != last) say("$what · $p/100")
                        last = p
                    }
                }
            }
            if (done == 0L || total in (done + 1)..Long.MAX_VALUE) throw IOException(t("Перевод скачался не целиком", "The translation was not downloaded whole"))
        } finally {
            c.disconnect()
        }
    }

    // ---------- requests ----------

    private fun signed(method: String, path: String, body: ByteArray, token: String?, kind: String = "Vtrans"): ByteArray {
        open()
        return try {
            http(method, path, body, YaProto.headers(body, path, uuid, secret, token, kind))
        } catch (e: Http) {
            if (e.code != 401 && e.code != 403) throw e
            // the server may forget a session before its time
            until = 0
            open()
            http(method, path, body, YaProto.headers(body, path, uuid, secret, token, kind))
        }
    }

    private fun open() {
        if (System.currentTimeMillis() < until) return
        val id = YaProto.uuid()
        val body = YaProto.session(id)
        val m = YaProto.parse(http("POST", YaProto.SESSION, body, YaProto.headers(body, YaProto.SESSION, id, "")))
        if (m.str(1).isBlank()) throw IOException(t("Яндекс не открыл сессию", "Yandex did not open a session"))
        uuid = id
        secret = m.str(1)
        until = System.currentTimeMillis() + (m.int(2) - 60).coerceAtLeast(30) * 1000L
    }

    private fun http(method: String, path: String, body: ByteArray, headers: Map<String, String>): ByteArray {
        stopCheck()
        val c = URL("https://" + o.proxy.ifEmpty { YaProto.API } + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = false
            c.doOutput = true
            if (o.proxy.isEmpty()) headers.forEach { (k, v) -> c.setRequestProperty(k, v) } else {
                // a vot-worker passes these on to Yandex instead of the headers of the request itself
                c.setRequestProperty("User-Agent", YaProto.USER_AGENT)
                c.setRequestProperty("Content-Type", "application/x-protobuf")
                c.setRequestProperty("X-VOT-Headers", YaProto.base64(JSONObject(headers).toString().toByteArray()))
            }
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            if (c.responseCode != 200) throw Http(c.responseCode, path)
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    private fun stopCheck() {
        if (cancelled()) throw CancellationException()
    }

    private fun pause(seconds: Int, what: String) {
        say("$what…")
        val end = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < end) {
            stopCheck()
            Thread.sleep(200)
        }
    }
}
