/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * "Download with a translation": a YouTube video or its pieces saved with the voice-over of Yandex. Pure logic: the options,
 * when to ask the server again, how loud the original sound is under the voice.
 */
object Dub {
    /** Yandex does not take longer videos. */
    const val MAX_MS = 4L * 3600_000
    /** The whole wait for a translation. */
    const val MAX_WAIT_MS = 60L * 60_000
    /** After so many repeated requests for the sound already sent, Yandex is told to do without it. */
    const val DEAF_ASKS = 6
    /** MP4 written by Android keeps to 4 GB; a margin for a wrong guess of the size. */
    const val MAX_MB = 3_600.0

    const val VOICE_LIVE = "live"
    const val VOICE_PLAIN = "plain"

    /** The voice over the quieter original, the voice alone, or both as separate tracks of one file. */
    const val SOUND_OVER = "over"
    const val SOUND_ONLY = "only"
    const val SOUND_TWO = "two"

    /** Yandex translates into these; the live voices speak Russian only. */
    val TARGETS = listOf("ru", "en", "kk")
    const val AUTO = "auto"
    /** Languages Yandex can be told; it recognises any other one itself. */
    val SOURCES = listOf(AUTO, "en", "zh", "ko", "ja", "ar", "fr", "it", "es", "de", "ru")
    val QUALITIES = listOf(360, 480, 720, 1080)

    data class Opt(
        val voice: String = VOICE_LIVE, val target: String = "ru", val source: String = AUTO, val sound: String = SOUND_OVER,
        /** Loudness of the original under the voice and of the voice itself, %. */
        val under: Int = 20, val gain: Int = 150,
        /** The original gets quiet only while the voice speaks; otherwise it is quiet all the time. */
        val duck: Boolean = true,
        /** MP4 with the picture or M4A with the sound only. */
        val video: Boolean = true, val quality: Int = 720,
        /** "" — Yandex itself, otherwise the host of a vot-worker proxy. */
        val proxy: String = "",
        /** Subtitles drawn into the picture (it is encoded again), their look and height. */
        val burn: Boolean = false, val style: String = "pod_clean", val subY: Float = 0.85f,
        /** Several pieces of a video go into one file. */
        val join: Boolean = false
    ) {
        /** What can really be made: a proxy must never get the token of the account, and live voices know one language. */
        fun liveAllowed() = voice == VOICE_LIVE && target == "ru" && proxy.isEmpty()

        fun clean() = copy(
            voice = if (voice == VOICE_PLAIN) VOICE_PLAIN else VOICE_LIVE,
            target = target.takeIf { it in TARGETS } ?: "ru", source = source.takeIf { it in SOURCES } ?: AUTO,
            sound = when {
                sound == SOUND_TWO && !video -> SOUND_OVER
                sound in listOf(SOUND_OVER, SOUND_ONLY, SOUND_TWO) -> sound
                else -> SOUND_OVER
            },
            under = under.coerceIn(0, 100), gain = gain.coerceIn(50, 300),
            quality = quality.takeIf { it in QUALITIES } ?: 720, proxy = host(proxy),
            burn = burn && video, style = style.takeIf { TextStyles.of(it) != null } ?: "pod_clean", subY = if (subY.isNaN()) 0.85f else subY.coerceIn(0.1f, 0.92f)
        )
    }

    fun optJson(o: Opt): String = JSONObject().put("voice", o.voice).put("target", o.target).put("source", o.source).put("sound", o.sound)
        .put("under", o.under).put("gain", o.gain).put("duck", o.duck).put("video", o.video).put("quality", o.quality).put("proxy", o.proxy)
        .put("burn", o.burn).put("style", o.style).put("subY", o.subY.toDouble()).put("join", o.join).toString()

    fun optOf(s: String): Opt = runCatching {
        val o = JSONObject(s)
        val d = Opt()
        Opt(o.optString("voice", d.voice), o.optString("target", d.target), o.optString("source", d.source), o.optString("sound", d.sound),
            o.optInt("under", d.under), o.optInt("gain", d.gain), o.optBoolean("duck", d.duck), o.optBoolean("video", d.video),
            o.optInt("quality", d.quality), o.optString("proxy", d.proxy),
            o.optBoolean("burn", d.burn), o.optString("style", d.style), o.optDouble("subY", d.subY.toDouble()).toFloat(), o.optBoolean("join", d.join)).clean()
    }.getOrDefault(Opt())

    /** The bare host of a typed address ("" when it is not one): a proxy is always asked over https. */
    fun host(s: String): String {
        val h = s.trim().replace(Regex("^https?://", RegexOption.IGNORE_CASE), "").substringBefore('/').lowercase()
        return if (Regex("""[a-z0-9-]+(\.[a-z0-9-]+)+(:\d{1,5})?""").matches(h)) h else ""
    }

    fun langName(l: String): String = when (l) {
        AUTO -> t("Определить самому", "Detect")
        "ru" -> t("Русский", "Russian")
        "en" -> t("Английский", "English")
        "kk" -> t("Казахский", "Kazakh")
        "zh" -> t("Китайский", "Chinese")
        "ko" -> t("Корейский", "Korean")
        "ja" -> t("Японский", "Japanese")
        "ar" -> t("Арабский", "Arabic")
        "fr" -> t("Французский", "French")
        "it" -> t("Итальянский", "Italian")
        "es" -> t("Испанский", "Spanish")
        "de" -> t("Немецкий", "German")
        else -> l
    }

    /** ISO 639-2 code of a track for the player. */
    fun iso3(l: String): String = when (l) { "ru" -> "rus"; "en" -> "eng"; "kk" -> "kaz"; else -> "und" }

    /**
     * The language of the speech: the chosen one, or the one YouTube recognised ([recognised] — languages of the automatic
     * captions). Several of them mean automatic dubs, so nothing is known.
     */
    fun spoken(chosen: String, recognised: List<String>): String {
        if (chosen != AUTO) return chosen
        return recognised.map { it.lowercase().substringBefore('-').substringBefore('_') }.distinct().singleOrNull()?.takeIf { it.isNotBlank() } ?: AUTO
    }

    /** Codes of the speech to order a translation with, in turn. */
    fun sourcesToTry(source: String): List<String> = listOf(source, AUTO).distinct()

    fun fileName(title: String, target: String, video: Boolean): String = "Lumen_${target.uppercase()}_${Bite.safeTitle(title, 60)}" + if (video) ".mp4" else ".m4a"

    /** Seconds until the next question to the server: a little before its own estimate. */
    fun pollSeconds(estimate: Int, attempt: Int): Int =
        if (estimate <= 0) (15 + attempt * 5).coerceAtMost(60) else (estimate * 8 / 10).coerceIn(10, 60)

    fun sizeMb(durMs: Long, o: Opt): Double = Bite.sizeMb(durMs, !o.video, o.quality) + if (o.sound == SOUND_TWO) durMs * 0.16 / 8000 else 0.0

    /** Free space the work takes at its peak: the download, the result and its copy in the gallery. */
    fun needMb(durMs: Long, o: Opt): Double = sizeMb(durMs, o) * 3 + 50

    // ---------- sound ----------

    /**
     * Lays the voice over the original, block by block. With [duck] the original sinks to [under] while the voice speaks and
     * comes back in its pauses; the gate holds over the gaps between words, so the sound does not pump.
     */
    class Mixer(private val rate: Int, @Volatile var under: Float, @Volatile var gain: Float, @Volatile var duck: Boolean) {
        private var level = 1f
        private var quiet = Int.MAX_VALUE / 2

        /** [orig] and [voice] hold [frames] stereo frames (silence where a source has ended); the result goes to [out]. */
        fun mix(orig: FloatArray, voice: FloatArray, out: FloatArray, frames: Int) {
            var at = 0
            val win = max(1, rate / 100)
            while (at < frames) {
                val end = minOf(frames, at + win)
                var peak = 0f
                for (i in at * 2 until end * 2) peak = max(peak, abs(voice[i]))
                quiet = if (peak > GATE) 0 else minOf(quiet + (end - at), Int.MAX_VALUE / 2)
                val down = !duck || quiet < rate * HOLD_MS / 1000
                val goal = if (down) under else 1f
                val k = 1f - exp(-(end - at) / (rate * (if (down) DOWN_MS else UP_MS) / 1000f))
                val from = if (duck) level else under
                level = if (duck) level + (goal - level) * k else under
                for (f in at until end) {
                    val g = from + (level - from) * (f - at + 1) / (end - at)
                    out[2 * f] = EditSound.soft(orig[2 * f] * g + voice[2 * f] * gain)
                    out[2 * f + 1] = EditSound.soft(orig[2 * f + 1] * g + voice[2 * f + 1] * gain)
                }
                at = end
            }
        }

        private companion object {
            const val GATE = 0.012f
            const val HOLD_MS = 700
            const val DOWN_MS = 90
            const val UP_MS = 500
        }
    }
}

/**
 * The messages of the video translation of Yandex Browser (protobuf) and their signatures. There is no public API: field
 * numbers, the key and the version come from vot.js — https://github.com/FOSWLY/vot.js, MIT License, Copyright (c) 2024
 * FOSWLY. When Yandex changes them, [VERSION] and [USER_AGENT] are the first to update.
 */
object YaProto {
    const val API = "api.browser.yandex.ru"
    const val VERSION = "26.12.1.2556"
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/156.0.0.0 YaBrowser/26.12.0.0 Safari/537.36"
    private const val SIGN_KEY = "bt8xH3VOlb4mqf0nqAibnDOoiPlXsisf"

    const val SESSION = "/session/create"
    const val TRANSLATE = "/video-translation/translate"
    const val CACHE = "/video-translation/cache"
    const val AUDIO = "/video-translation/audio"
    const val SUBS = "/video-subtitles/get-subtitles"
    const val FAIL_AUDIO = "/video-translation/fail-audio-js"
    /** Size of a piece of sound in one request; only the last one may be smaller, otherwise the answer is HTTP 400. */
    const val PART = 5_295_308

    // ---------- protobuf ----------

    class Writer {
        private val o = ByteArrayOutputStream()
        fun bytes(): ByteArray = o.toByteArray()

        private fun varint(v: Long) {
            var x = v
            while (x and 0x7FL.inv() != 0L) {
                o.write((x and 0x7F or 0x80).toInt())
                x = x ushr 7
            }
            o.write(x.toInt())
        }

        fun int(n: Int, v: Int) = apply { if (v != 0) { varint(n.toLong() shl 3); varint(v.toLong()) } }
        fun bool(n: Int, v: Boolean) = int(n, if (v) 1 else 0)
        /** Written even when it is 0, for a field the server insists on. */
        fun must(n: Int, v: Int) = apply { varint(n.toLong() shl 3); varint(v.toLong()) }
        fun raw(n: Int, v: ByteArray) = apply { varint(n.toLong() shl 3 or 2); varint(v.size.toLong()); o.write(v, 0, v.size) }
        fun str(n: Int, v: String) = apply { if (v.isNotEmpty()) raw(n, v.toByteArray()) }
        fun double(n: Int, v: Double) = apply {
            varint(n.toLong() shl 3 or 1)
            val b = java.lang.Double.doubleToLongBits(v)
            for (i in 0 until 8) o.write((b ushr (8 * i)).toInt() and 0xFF)
        }
    }

    /** The fields of one message: numbers as Long, strings and messages as bytes; of a single field the last value wins. */
    class Msg(private val m: Map<Int, List<Any>>) {
        private fun last(n: Int) = m[n]?.lastOrNull()
        fun has(n: Int) = n in m
        fun int(n: Int): Int = (last(n) as? Long)?.toInt() ?: 0
        fun str(n: Int): String = (last(n) as? ByteArray)?.let { String(it) }.orEmpty()
        fun msg(n: Int): Msg? = (last(n) as? ByteArray)?.let { parse(it) }
        fun all(n: Int): List<Msg> = m[n].orEmpty().mapNotNull { (it as? ByteArray)?.let { b -> parse(b) } }
    }

    fun parse(b: ByteArray): Msg {
        val m = HashMap<Int, MutableList<Any>>()
        var i = 0
        fun varint(): Long {
            var r = 0L
            var s = 0
            while (true) {
                require(i < b.size && s < 64) { "broken protobuf" }
                val x = b[i++].toInt()
                r = r or ((x and 0x7F).toLong() shl s)
                if (x and 0x80 == 0) return r
                s += 7
            }
        }
        fun take(n: Long): ByteArray {
            require(n >= 0 && n <= b.size - i) { "broken protobuf" }
            return b.copyOfRange(i, i + n.toInt()).also { i += n.toInt() }
        }
        while (i < b.size) {
            val tag = varint()
            val n = (tag ushr 3).toInt()
            m.getOrPut(n) { ArrayList() } += when ((tag and 7).toInt()) {
                0 -> varint()
                1 -> take(8)
                2 -> take(varint())
                5 -> take(4)
                else -> throw IllegalArgumentException("broken protobuf")
            }
        }
        return Msg(m)
    }

    fun videoUrl(id: String) = "https://youtu.be/$id"

    fun session(uuid: String): ByteArray = Writer().str(1, uuid).str(2, "video-translation").bytes()

    fun cache(url: String, seconds: Double, from: String, to: String): ByteArray = Writer().str(1, url).double(2, seconds).str(3, from).str(4, to).bytes()

    /** [first] has to be sent as 0 too: without the field Yandex answers a repeated question with HTTP 400. */
    fun translate(url: String, title: String, seconds: Double, from: String, to: String, live: Boolean, first: Boolean): ByteArray =
        Writer().str(3, url).must(5, if (first) 1 else 0).double(6, seconds).bool(7, true).str(8, from).str(14, to).bool(15, true).int(16, 2).bool(18, live).str(19, title).bytes()

    fun audio(url: String, translationId: String, fileId: String, index: Int, count: Int, data: ByteArray): ByteArray {
        val piece = Writer().int(1, index).raw(2, data).bytes()
        val part = Writer().raw(1, piece).int(2, count).str(3, fileId).int(4, 1).bytes()
        return Writer().str(1, translationId).str(2, url).raw(4, part).bytes()
    }

    /** An empty sound: the page could not get it. */
    fun noAudio(url: String, translationId: String, videoId: String): ByteArray =
        Writer().str(1, translationId).str(2, url).raw(6, Writer().str(1, "fallback-empty-audio:video-translation:$videoId").bytes()).bytes()

    /** The refusal says that only the plain voice is possible. */
    fun plainOnly(message: String): Boolean = message.contains("обычная озвучка", ignoreCase = true)

    enum class State { FAILED, READY, WAIT, PART, NEED_AUDIO, NEED_LOGIN }

    class Answer(val state: State, val id: String, val url: String, val seconds: Int, val message: String, val live: Boolean)

    fun answer(b: ByteArray): Answer {
        val m = parse(b)
        val s = when (m.int(4)) {
            1 -> State.READY
            2, 3 -> State.WAIT
            5 -> State.PART
            6 -> State.NEED_AUDIO
            7 -> State.NEED_LOGIN
            else -> State.FAILED
        }
        return Answer(s, m.str(7), m.str(1), m.int(5), m.str(9), m.int(10) != 0)
    }

    /** True when somebody already had this translation made, so the server will not ask for the sound. */
    fun cached(b: ByteArray, live: Boolean): Boolean = parse(b).msg(if (live) 2 else 1)?.let { it.int(1) == 0 } ?: false

    fun subs(url: String, from: String): ByteArray = Writer().str(1, url).str(2, from).bytes()

    /** Subtitles in language [to]: (still being made, address of the JSON or ""). */
    fun subsAnswer(b: ByteArray, from: String, to: String): Pair<Boolean, String> {
        val m = parse(b)
        val all = m.all(2)
        val s = all.filter { it.str(4) == to && it.str(5).isNotEmpty() }.let { l -> l.firstOrNull { it.str(1) == from } ?: l.firstOrNull() }
        return (m.int(1) != 0) to s?.str(5).orEmpty()
    }

    // ---------- signatures ----------

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun sign(data: ByteArray): String = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(SIGN_KEY.toByteArray(), "HmacSHA256"))
        hex(doFinal(data))
    }

    fun uuid(rnd: SecureRandom = SecureRandom()): String = hex(ByteArray(16).also { rnd.nextBytes(it) }).uppercase()

    /** Headers of a request; [secret] is empty for the one that opens the session. [token] — of the Yandex account. */
    fun headers(body: ByteArray, path: String, uuid: String, secret: String, token: String? = null, kind: String = "Vtrans"): Map<String, String> = LinkedHashMap<String, String>().apply {
        put("User-Agent", USER_AGENT)
        put("Accept", "application/x-protobuf")
        put("Content-Type", "application/x-protobuf")
        put("$kind-Signature", sign(body))
        if (secret.isNotEmpty()) {
            val t = "$uuid:$path:$VERSION"
            put("Sec-$kind-Sk", secret)
            put("Sec-$kind-Token", sign(t.toByteArray()) + ":" + t)
        }
        if (token != null) put("Authorization", "OAuth $token")
    }

    private const val TRACKS = "https://vtrans.s3-private.mds.yandex.net/tts/prod/"

    /** Address of a finished track: the proxy gives the tracks of Yandex under its own path. */
    fun trackUrl(url: String, proxy: String): String =
        if (proxy.isEmpty() || !url.startsWith(TRACKS)) url else "https://$proxy/video-translation/audio-proxy/" + url.removePrefix(TRACKS)

    /** Base64 (android.util.Base64 is not there in unit tests, java.util.Base64 — on Android before 8). */
    fun base64(b: ByteArray, url: Boolean = false): String {
        val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789" + if (url) "-_" else "+/"
        val s = StringBuilder((b.size + 2) / 3 * 4)
        for (i in b.indices step 3) {
            val left = b.size - i
            val x = (b[i].toInt() and 0xFF shl 16) or (if (left > 1) b[i + 1].toInt() and 0xFF shl 8 else 0) or if (left > 2) b[i + 2].toInt() and 0xFF else 0
            s.append(abc[x shr 18]).append(abc[x shr 12 and 63])
            if (left > 1) s.append(abc[x shr 6 and 63]) else if (!url) s.append('=')
            if (left > 2) s.append(abc[x and 63]) else if (!url) s.append('=')
        }
        return s.toString()
    }
}

/**
 * Sign in to Yandex (OAuth with PKCE) for the live voices. The application is the one of the "Voice Over Translation"
 * browser extension: the server takes its tokens, and the page of Yandex shows its name.
 */
object YaAuth {
    private const val CLIENT = "1666fbe22f3749c581002a4f97b2592d"
    private const val BACK = "https://oauth.yandex.ru/verification_code"
    const val TOKEN_URL = "https://oauth.yandex.ru/token"

    class Attempt(val state: String, val verifier: String)

    fun attempt(rnd: SecureRandom = SecureRandom()): Attempt {
        fun text() = YaProto.base64(ByteArray(32).also { rnd.nextBytes(it) }, url = true)
        return Attempt(text(), text())
    }

    fun challenge(verifier: String): String = YaProto.base64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()), url = true)

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    fun pageUrl(a: Attempt): String = "https://oauth.yandex.ru/authorize?response_type=code&client_id=$CLIENT&redirect_uri=${enc(BACK)}" +
        "&force_confirm=1&state=${enc(a.state)}&code_challenge=${challenge(a.verifier)}&code_challenge_method=S256"

    fun form(a: Attempt, code: String): String = "grant_type=authorization_code&client_id=$CLIENT&redirect_uri=${enc(BACK)}&code=${enc(code)}&code_verifier=${enc(a.verifier)}"

    fun isBack(url: String) = url.startsWith("$BACK?")

    /** The code of the address Yandex came back with; null when it is a refusal or the answer to another attempt. */
    fun code(a: Attempt, url: String): String? {
        if (!isBack(url)) return null
        val q = url.substringAfter('?').substringBefore('#').split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        return if (q["state"] == a.state) q["code"]?.takeIf { it.isNotBlank() } else null
    }

    /** Pages of the sign in; anything else opens in the browser. */
    fun isYandex(host: String): Boolean = Regex("""(^|\.)(yandex\.(ru|com|kz|by|uz|net|com\.tr)|ya\.ru)$""").containsMatchIn(host.lowercase())
}
