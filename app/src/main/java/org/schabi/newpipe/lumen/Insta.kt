/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/** A public Instagram video: [video] is an MP4 with sound, its address works for a few hours. */
data class InstaPost(val code: String, val video: String, val caption: String, val author: String, val durMs: Long) {
    /** The first line of the caption, else the author. */
    val title: String get() = caption.lines().map { it.trim() }.firstOrNull { it.any(Char::isLetterOrDigit) }?.take(120) ?: "Instagram · $author"
}

/** Instagram links and pages. Pure logic (no Android). */
object InstaLink {
    private val POST = Regex("""https?://(?:www\.|m\.)?instagram\.com/(?:(?!share/)[^/?#\s]+/)?(?:p|tv|reels?)/(?!audio/)([A-Za-z0-9_-]{5,})""", RegexOption.IGNORE_CASE)
    /** "Share" sometimes gives a short link that leads to the post. */
    private val SHARE = Regex("""https?://(?:www\.|m\.)?instagram\.com/share/(?:(?:p|tv|reels?)/)?[A-Za-z0-9_-]{5,}""", RegexOption.IGNORE_CASE)

    /** Code of the post in [text], null for other links. */
    fun code(text: String): String? = POST.find(text)?.groupValues?.get(1)

    /** The link in [text] without tracking (igsh=…), null when there is no link to an Instagram post. */
    fun url(text: String): String? = code(text)?.let { "https://www.instagram.com/reel/$it/" } ?: SHARE.find(text)?.value?.let { "$it/" }

    fun isLink(text: String): Boolean = url(text) != null

    /** The same video under different links has the same key: a YouTube id or an Instagram code. */
    fun key(url: String): String? = code(url)?.let { "ig:$it" } ?: YtQuery.videoIdFromUrl(url)

    /**
     * The post in the [html] of its page as a guest gets it: JSON in the "data-sjs" scripts. Null — the page has no
     * post (deleted, private, for adults, or Instagram asks to log in). [InstaPost.video] is empty for a photo.
     */
    fun parse(html: String): InstaPost? {
        var at = 0
        while (true) {
            val tag = html.indexOf("data-sjs>", at)
            if (tag < 0) return null
            val from = tag + "data-sjs>".length
            val to = html.indexOf("</script>", from)
            if (to < 0) return null
            at = to
            val s = html.substring(from, to)
            if (MEDIA !in s) continue
            val m = runCatching { find(JSONObject(s)) }.getOrNull() ?: continue
            return post(m)
        }
    }

    private const val MEDIA = "if_not_gated_logged_out"

    private fun find(o: Any?): JSONObject? {
        when (o) {
            is JSONObject -> {
                o.optJSONObject(MEDIA)?.let { return it }
                for (k in o.keys()) find(o.opt(k))?.let { return it }
            }
            is JSONArray -> for (i in 0 until o.length()) find(o.opt(i))?.let { return it }
        }
        return null
    }

    private fun post(m: JSONObject): InstaPost {
        // a carousel: its first video
        val slides = m.optJSONArray("carousel_media")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        val v = (listOf(m) + slides).firstOrNull { video(it).isNotEmpty() }
        val user = m.optJSONObject("user")
        return InstaPost(m.str("code"), v?.let { video(it) }.orEmpty(), m.optJSONObject("caption")?.str("text").orEmpty(),
            user?.str("full_name").orEmpty().ifBlank { user?.str("username").orEmpty() }, v?.let { length(it) } ?: 0)
    }

    private fun video(m: JSONObject): String = m.optJSONArray("video_versions")?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.str("url").startsWith("https://") }.maxByOrNull { it.optInt("height") }?.str("url")
    }.orEmpty()

    private fun length(m: JSONObject): Long {
        m.optDouble("video_duration", 0.0).takeIf { it > 0 }?.let { return (it * 1000).toLong() }
        val d = Regex("""mediaPresentationDuration="PT(?:(\d+)H)?(?:(\d+)M)?(?:([\d.]+)S)?"""").find(m.str("video_dash_manifest"))?.groupValues ?: return 0
        return (((d[1].toLongOrNull() ?: 0) * 3600 + (d[2].toLongOrNull() ?: 0) * 60) * 1000) + ((d[3].toDoubleOrNull() ?: 0.0) * 1000).toLong()
    }

    /** org.json on Android turns null into the text "null". */
    private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k)
}

/** Reads and downloads public Instagram videos without an account. Network; worker thread. */
object InstaLoad {
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Safari/537.36"

    /** OkHttp for its HTTP/2: over HttpURLConnection (HTTP/1.1) Instagram answers with an empty page or 429. */
    private val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }

    private fun open(url: String, vararg headers: Pair<String, String>): Response =
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).header("Accept-Language", "en-us,en;q=0.5").apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute()

    private class Page(val code: Int, val url: String, val html: String)

    private fun page(url: String): Page =
        open(url, "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", "Sec-Fetch-Mode" to "navigate").use { r ->
            Page(r.code, r.request.url.toString(), if (r.isSuccessful) r.body.string() else "")
        }

    /** The post behind [link]. */
    fun post(link: String): InstaPost {
        var limited = false
        fun read(url: String): Page = page(url).also {
            if (it.code == 429 || "/accounts/login" in it.url) limited = true
            else if (it.code !in 200..299 && it.code != 404) throw IOException("Instagram: HTTP ${it.code}")
        }
        var code = InstaLink.code(link)
        var got: InstaPost? = null
        if (code == null) {
            // a short link: the address it leads to has the code
            val p = read(InstaLink.url(link) ?: throw IOException(t("Это не ссылка на видео Instagram", "This is not an Instagram video link")))
            code = InstaLink.code(java.net.URLDecoder.decode(p.url, "UTF-8"))
            got = InstaLink.parse(p.html)
        }
        // Instagram may refuse one address of a post and open the other
        if (code != null) for (kind in listOf("reel", "p")) if (got == null) got = InstaLink.parse(read("https://www.instagram.com/$kind/$code/").html)
        val post = got ?: throw IOException(
            if (limited) t("Instagram временно не отдаёт видео без входа (HTTP 429). Подождите несколько минут или смените сеть и нажмите «Продолжить».",
                "Instagram does not give videos without logging in for now (HTTP 429). Wait a few minutes or change the network and tap \"Continue\".")
            else t("Instagram не показал это видео: оно удалено, закрыто или доступно только после входа. Если ролик открытый, нажмите «Продолжить» чуть позже.",
                "Instagram did not show this video: it is deleted, private or needs logging in. If it is public, tap \"Continue\" a little later."))
        if (post.video.isEmpty()) throw IOException(t("В этой публикации Instagram нет видео", "This Instagram post has no video"))
        return post
    }

    /** Downloads [url] into [dst]. */
    fun download(url: String, dst: File, cancelled: () -> Boolean, progress: (Int) -> Unit) {
        val part = File(dst.path + ".part")
        try {
            open(url).use { r ->
                if (!r.isSuccessful) throw IOException("Instagram: HTTP ${r.code}")
                val all = r.body.contentLength()
                var done = 0L
                var shown = -1
                r.body.byteStream().use { i ->
                    part.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (cancelled()) throw CancellationException()
                            val n = i.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            done += n
                            val pc = if (all > 0) (done * 100 / all).toInt() else 0
                            if (pc != shown) { shown = pc; progress(pc) }
                        }
                    }
                }
                if (done == 0L || (all > 0 && done < all)) throw IOException("Instagram: unexpected end of stream")
            }
            if (!part.renameTo(dst)) part.copyTo(dst, overwrite = true)
        } finally {
            part.delete()
        }
    }
}
