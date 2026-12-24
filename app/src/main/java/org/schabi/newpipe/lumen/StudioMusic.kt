/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Free background music from official catalog APIs: Openverse (no key) and Freesound (free key).
 * Only the search words leave the phone; found tracks are downloaded into the app.
 */
object StudioMusic {
    const val SRC_OPENVERSE = "openverse"
    const val SRC_FREESOUND = "freesound"
    const val FREESOUND_KEY = "FREESOUND"
    const val FREESOUND_KEY_URL = "https://freesound.org/apiv2/apply"

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    /** Search answers are small: a catalog silent for 25 s is retried instead of waiting a minute. */
    private val searchHttp by lazy {
        http.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()
    }

    private const val UA = "Lumen/1.0 (Android; open-source YouTube topic analyser)"

    fun search(source: String, query: String, commercial: Boolean): List<MusicHit> {
        val url = when (source) {
            SRC_FREESOUND -> StudioMusicCatalog.freesoundUrl(query, KeyVault.get(FREESOUND_KEY)
                ?: throw IllegalStateException(t("Нужен ключ Freesound", "A Freesound key is needed")))
            else -> StudioMusicCatalog.openverseUrl(query, commercial)
        }
        val body = StudioMusicCatalog.retrying({ L.w("studio", "music search $source: ${it.javaClass.simpleName} ${it.message}, retry") }) {
            searchHttp.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute()
        }.use { r ->
            if (r.code == 401 || r.code == 403) throw IllegalStateException(t("Каталог отклонил запрос (${r.code}). Проверьте ключ.", "The catalog rejected the request (${r.code}). Check the key."))
            if (r.code == 429) throw IllegalStateException(t("Слишком много запросов, попробуйте через минуту.", "Too many requests, try again in a minute."))
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            r.body?.string() ?: ""
        }
        val hits = if (source == SRC_FREESOUND) StudioMusicCatalog.parseFreesound(body) else StudioMusicCatalog.parseOpenverse(body)
        L.i("studio", "music search $source '${query.take(40)}': ${hits.size}")
        return if (commercial) hits.filter { StudioMusicCatalog.commercialOk(it) } else hits
    }

    /** Downloads the track into [out]; [progress] gets 0..100. */
    fun download(h: MusicHit, out: File, cancelled: () -> Boolean, progress: (Int) -> Unit) {
        val tmp = File(out.parentFile, out.name + ".part")
        http.newCall(Request.Builder().url(h.url).header("User-Agent", UA).build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException(t("Трек не скачался: HTTP ${r.code}", "Download failed: HTTP ${r.code}"))
            val body = r.body ?: throw IllegalStateException("empty body")
            val total = body.contentLength()
            body.byteStream().use { inp ->
                tmp.outputStream().use { o ->
                    val buf = ByteArray(1 shl 15)
                    var done = 0L
                    while (true) {
                        if (cancelled()) throw java.util.concurrent.CancellationException()
                        val n = inp.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) progress((done * 100 / total).toInt())
                    }
                }
            }
        }
        if (!tmp.renameTo(out)) {
            tmp.copyTo(out, overwrite = true)
            tmp.delete()
        }
    }
}

/** B-roll photos: search on Openverse and download, scaled down to the frame. Only the search words leave the phone. */
object StudioBroll {
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    private const val UA = "Lumen/1.0 (Android; open-source YouTube topic analyser)"
    private const val MAX_BYTES = 25L * 1024 * 1024

    private fun text(url: String): String? = runCatching {
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
            if (r.code == 429) throw IllegalStateException(t("Слишком много запросов, попробуйте через минуту.", "Too many requests, try again in a minute."))
            if (r.isSuccessful) r.body?.string() else null
        }
    }.getOrElse { e -> if (e is IllegalStateException) throw e else null }

    private fun bytes(url: String): ByteArray? = runCatching {
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
            val b = r.body
            if (!r.isSuccessful || b == null || b.contentLength() > MAX_BYTES) null else b.bytes()
        }
    }.getOrNull()

    /** Animated Noto emoji of [emojis] into [dir] (Lottie JSON); emoji without an animated version get a marker. Returns how many are ready. */
    fun liveEmoji(emojis: Set<String>, dir: File, cancelled: () -> Boolean, progress: (Int, Int) -> Unit): Int {
        dir.mkdirs()
        var ready = 0
        emojis.forEachIndexed { i, e ->
            if (cancelled()) throw java.util.concurrent.CancellationException()
            progress(i, emojis.size)
            val f = StudioLottie.file(dir, e)
            if (f.exists()) {
                ready++
                return@forEachIndexed
            }
            if (StudioLottie.missing(dir, e).exists()) return@forEachIndexed
            val code = runCatching {
                http.newCall(Request.Builder().url(StudioLiveEmoji.url(e)).header("User-Agent", UA).build()).execute().use { r ->
                    val body = r.body?.string()
                    if (r.isSuccessful && body != null && body.trimStart().startsWith("{")) {
                        f.writeText(body)
                        ready++
                    }
                    r.code
                }
            }.getOrDefault(0)
            if (code == 404) StudioLottie.missing(dir, e).writeText("")
        }
        return ready
    }

    /** Bitmap of [data] with its long side at most [maxSide]. */
    private fun decode(data: ByteArray, maxSide: Int): android.graphics.Bitmap? {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val b = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val long = maxOf(b.width, b.height)
        if (long <= maxSide) return b
        val k = maxSide.toFloat() / long
        val s = android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
        if (s !== b) b.recycle()
        return s
    }

    private const val MAX_CLIP_BYTES = 40L * 1024 * 1024

    /** Streams [url] into [out] (at most [max] bytes); false when it failed or was too big. */
    private fun download(url: String, out: File, cancelled: () -> Boolean, max: Long = MAX_CLIP_BYTES): Boolean = runCatching {
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
            val b = r.body
            if (!r.isSuccessful || b == null || b.contentLength() > max) return@use false
            var total = 0L
            out.parentFile?.mkdirs()
            out.outputStream().use { os ->
                val inp = b.byteStream()
                val buf = ByteArray(64 * 1024)
                while (total <= max) {
                    if (cancelled()) throw java.util.concurrent.CancellationException()
                    val n = inp.read(buf)
                    if (n < 0) break
                    total += n
                    os.write(buf, 0, n)
                }
            }
            total in 1..max
        }
    }.getOrElse { e -> if (e is java.util.concurrent.CancellationException) throw e else false }.also { if (!it) out.delete() }

    /** Length of a downloaded clip when Android can play its picture, else 0. */
    fun clipMs(f: File): Long {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(f.absolutePath)
            if (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") 0
            else r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        } catch (e: Exception) {
            0
        } finally {
            runCatching { r.release() }
        }
    }

    /** Stock sources that can be searched now (with their keys): Pexels, Pixabay, then Wikimedia Commons. */
    fun stockSources(): List<String> = listOfNotNull(
        StudioStock.PEXELS.takeIf { KeyVault.has(StudioStock.PEXELS_KEY) },
        StudioStock.PIXABAY.takeIf { KeyVault.has(StudioStock.PIXABAY_KEY) },
        StudioStock.COMMONS
    )

    private fun search(source: String, query: String, aspect: StudioAspect): List<StockClip> = try {
        stock(StockQuery(source, false, query, aspect)).ifEmpty {
            if (source == StudioStock.PEXELS) stock(StockQuery(source, false, query, null)) else emptyList()
        }
    } catch (e: StockException) {
        L.w("studio", "stock ${e.message}")
        emptyList()
    }

    private val turn = java.util.concurrent.atomic.AtomicInteger()

    /**
     * One search in a stock catalog (worker thread). Several keys of a service are taken in turn, and the next one is
     * tried when a key is refused or spent; an answer with results is kept for a day. [StockException] tells why it failed.
     */
    fun stock(q: StockQuery): List<StockClip> {
        val short = 1080
        val (vault, parse) = when (q.source) {
            StudioStock.PEXELS -> StudioStock.PEXELS_KEY to { s: String -> if (q.photo) StudioStock.parsePexelsPhotos(s) else StudioStock.parsePexels(s, short) }
            StudioStock.PIXABAY -> StudioStock.PIXABAY_KEY to { s: String -> if (q.photo) StudioStock.parsePixabayPhotos(s) else StudioStock.parsePixabay(s, short) }
            StudioStock.OPENVERSE -> "" to { s: String -> StudioBrollCatalog.parse(s).map { StudioStock.ofPhoto(it) } }
            else -> "" to { s: String -> StudioStock.parseCommons(s) }
        }
        fun url(key: String) = when (q.source) {
            StudioStock.PEXELS -> StudioStock.pexelsUrl(q.text, q.aspect, q.lang, q.page, q.photo)
            StudioStock.PIXABAY -> StudioStock.pixabayUrl(q.text, key, q.lang, q.page, q.photo, q.aspect)
            StudioStock.OPENVERSE -> StudioBrollCatalog.url(q.text, true, q.aspect) + (if (q.page > 1) "&page=${q.page}" else "")
            else -> StudioStock.commonsUrl(q.text) + (if (q.page > 1) "&gsroffset=${(q.page - 1) * 20}" else "")
        }
        val dir = File(Lumen.app.cacheDir, "stock_search").apply { mkdirs() }
        // the address without a key names the search
        val cache = File(dir, java.security.MessageDigest.getInstance("MD5").digest(url("").toByteArray()).joinToString("") { "%02x".format(it) } + ".json")
        if (cache.exists()) {
            if (System.currentTimeMillis() - cache.lastModified() in 0 until StockTurbo.CACHE_MS) runCatching { parse(cache.readText()) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
            cache.delete()
        }
        val keys = if (vault.isEmpty()) listOf("") else StockTurbo.turn(StockTurbo.keys(KeyVault.get(vault)), turn.getAndIncrement())
        var why = StockFail.NO_KEY
        for (key in keys) {
            val (body, bad) = askStock(q.source, url(key), key)
            if (bad == null) {
                val hits = parse(body)
                // an empty answer is not kept: it may be a passing trouble
                if (hits.isNotEmpty()) runCatching { cache.writeText(body) }
                return hits
            }
            why = bad
            // no key and no address in the log: the address of Pixabay holds the key
            L.w("studio", "stock ${q.source}: $bad")
            if (!StockTurbo.nextKey(bad)) break
        }
        throw StockException(q.source, why)
    }

    private fun askStock(source: String, url: String, key: String): Pair<String, StockFail?> = try {
        val b = Request.Builder().url(url).header("User-Agent", UA)
        if (source == StudioStock.PEXELS) b.header("Authorization", key)
        http.newCall(b.build()).execute().use { r ->
            val s = r.body?.string().orEmpty()
            s to StockTurbo.failure(r.code, r.header("Content-Type").orEmpty(), s)
        }
    } catch (e: Exception) {
        // a key with odd characters cannot be a header: it is a wrong key
        "" to if (e is IllegalArgumentException) StockFail.BAD_KEY else StockFail.FAILED
    }

    /** Asks the service with every one of [keys] (worker thread): what is wrong with each, null = it works. */
    fun checkKeys(source: String, keys: List<String>): List<StockFail?> = keys.map { k ->
        askStock(source, if (source == StudioStock.PEXELS) StudioStock.pexelsUrl("nature", null, photo = true) else StudioStock.pixabayUrl("nature", k, photo = true), k).second
    }

    private const val MAX_STOCK_BYTES = 150L * 1024 * 1024

    /** The file of a found item in [dir]: taken from there or downloaded, checked and only then put in place; null when no address worked. */
    fun fetchStock(c: StockClip, dir: File, cancelled: () -> Boolean): File? {
        dir.mkdirs()
        val name = c.source + "_" + (if (c.photo) "p" else "v") + Integer.toHexString(c.id.hashCode())
        dir.listFiles { f -> f.name.startsWith("$name.") && f.length() > 0 }?.firstOrNull()?.let { return it.also { f -> f.setLastModified(System.currentTimeMillis()) } }
        for (url in c.urls) {
            if (cancelled()) throw java.util.concurrent.CancellationException()
            val tmp = File(dir, "tmp_${name}_${Thread.currentThread().id}")
            if (!download(url, tmp, cancelled, if (c.photo) MAX_BYTES else MAX_STOCK_BYTES)) continue
            val ext = if (c.photo) "jpg" else if (url.substringBefore('?').endsWith(".webm")) "webm" else "mp4"
            val out = File(dir, "$name.$ext")
            val ok = if (c.photo) decode(tmp.readBytes(), 2160)?.let { b ->
                out.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                b.recycle()
                true
            } ?: false else clipMs(tmp) > 0 && tmp.renameTo(out)
            tmp.delete()
            if (ok) return out
        }
        L.w("studio", "stock file ${c.source} ${c.id}: nothing usable")
        return null
    }

    /**
     * Real footage for a B-roll scene: every source is asked with ever wider search words until something fits;
     * the best clips are downloaded until one plays. Returns the clip, its file and length, or null.
     */
    fun fetchClip(query: String, aspect: StudioAspect, needMs: Long, used: Set<String>, dir: File, name: String, cancelled: () -> Boolean): Triple<StockClip, File, Long>? {
        for (source in stockSources()) {
            for (q in StudioStock.ladder(query)) {
                if (cancelled()) throw java.util.concurrent.CancellationException()
                val hits = search(source, q, aspect)
                if (hits.isEmpty()) continue
                for (c in StudioStock.rank(hits, aspect, needMs, used).take(3)) {
                    for (url in c.urls) {
                        if (cancelled()) throw java.util.concurrent.CancellationException()
                        val ext = if (url.substringBefore('?').endsWith(".webm")) "webm" else "mp4"
                        val f = File(dir, "$name.$ext")
                        if (!download(url, f, cancelled)) continue
                        val ms = clipMs(f)
                        if (ms > 0) {
                            L.i("studio", "clip '${query.take(40)}' ($source, '$q'): ${c.width}x${c.height} ${ms / 1000}s")
                            return Triple(c, f, ms)
                        }
                        f.delete()
                    }
                }
                break
            }
        }
        L.i("studio", "clip '${query.take(40)}': nothing")
        return null
    }

    /** Finds a photo for [query] and saves it as [out] (JPEG); null when nothing usable was found. */
    fun fetch(query: String, aspect: StudioAspect, commercial: Boolean, out: File, maxSide: Int, cancelled: () -> Boolean): BrollHit? {
        var hits = text(StudioBrollCatalog.url(query, commercial, aspect))?.let { StudioBrollCatalog.parse(it) }.orEmpty()
        if (hits.isEmpty()) hits = text(StudioBrollCatalog.url(query, commercial, null))?.let { StudioBrollCatalog.parse(it) }.orEmpty()
        for (h in StudioBrollCatalog.rank(hits, aspect).take(4)) {
            if (cancelled()) throw java.util.concurrent.CancellationException()
            val data = bytes(h.url) ?: h.thumb.takeIf { it.startsWith("http") }?.let { bytes(it) } ?: continue
            val bmp = decode(data, maxSide) ?: continue
            out.parentFile?.mkdirs()
            out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
            bmp.recycle()
            L.i("studio", "broll '${query.take(40)}': ${h.width}x${h.height} ${h.license}")
            return h
        }
        L.i("studio", "broll '${query.take(40)}': nothing (${hits.size} hits)")
        return null
    }
}
