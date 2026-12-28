/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CancellationException

/** Choices of the section "Retelling of a news", apart from those of the other videos. */
object RetellPrefs {
    private val p get() = Lumen.prefs

    var sec: Int
        get() = p.getInt("retell_sec", Retell.SEC).coerceIn(Retell.MIN_SEC, Retell.MAX_SEC)
        set(v) = p.edit().putInt("retell_sec", v.coerceIn(Retell.MIN_SEC, Retell.MAX_SEC)).apply()

    var wish: String
        get() = p.getString("retell_wish", "") ?: ""
        set(v) = p.edit().putString("retell_wish", v).apply()

    var opt: ROptions
        get() = (p.getString("retell_opt", null)?.let { s -> runCatching { Remake.itemFrom(JSONObject(s).apply {
            // kept before there was motion and music: the new things are on
            if (!has("lively")) put("lively", true).put("music", RetellMusic.AUTO)
        }) }.getOrNull()?.opt } ?: RemakePrefs.opt.copy(lang = "", tail = "", subs = "voice", voice = true))
            .copy(mode = Remake.BY_NEWS, original = 0)
        set(v) = p.edit().putString("retell_opt", Remake.itemJson(RItem("x", "", 0, "", v)).toString()).apply()
}

/** Steps of a retelling that [RemakeJob] does not have: the article with its pictures, the text by it, the pictures on the timeline. */
object RemakeRetell {
    private const val ARTICLE = "article.json"
    private const val MIN_W = 320
    private const val MIN_H = 200
    private const val SIDE = 1600

    fun article(id: String): RtArticle? = File(RemakeJob.root, "$id/$ARTICLE").takeIf { it.exists() }?.let { Retell.from(it.readText()) }

    /** A small picture of the video for the list. */
    fun thumb(id: String): Bitmap? = File(RemakeJob.root, "$id/${Retell.picFile(0)}").takeIf { it.exists() }
        ?.let { f -> runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 4 }) }.getOrNull() }

    /** Starts a retelling of the [link], or of the pasted [text] when there is no link. */
    fun start(ctx: Context, link: String, text: String, onEnd: (RItem?, Throwable?) -> Unit): RItem {
        val now = RemakePrefs.opt
        val o = RetellPrefs.opt.let { it.copy(clip = if (RemakePrefs.hasClip) it.clip else "", voiceModel = now.voiceModel, model = now.model) }
        return RemakeJob.create(ctx, link, RetellPrefs.wish.trim(), o, durMs = RetellPrefs.sec * 1000L, caption = if (link.isEmpty()) text else "", onEnd = onEnd)
    }

    // ---------- the article ----------

    private fun noText(url: String = "") = t("Сайт ${Retell.source(url)} не отдал текст новости. ".replace("  ", " ") + "Скопируйте текст статьи и вставьте его вместо ссылки.", "The site ${Retell.source(url)} did not give the text of the news. ".replace("  ", " ") + "Copy the text of the article and paste it instead of the link.")

    fun read(i: RItem, say: (String) -> Unit): RtArticle {
        article(i.id)?.let { return it }
        val dir = RemakeJob.dir(i.id)
        val a = if (i.url.isBlank()) RtArticle(i.caption.lines().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(150), i.caption.trim().take(12_000), "", "") else {
            say(t("Читаю новость…", "Reading the news…"))
            val link = RetellPage.follow(i.id, i.url)
            post(i, link, dir)?.let { p ->
                File(dir, ARTICLE).writeText(Retell.json(p))
                return p
            }
            val (html, at) = page(i, link, say)
            val (title, text, _) = News.article(html, at)
            RemakeLog.i(i.id, "article $at: ${text.length} chars · $title")
            if (text.length < News.MIN_TEXT) error(noText(at))
            say(t("Беру картинки из статьи…", "Taking the pictures of the article…"))
            RtArticle(title, text, Retell.source(at), at, pictures(i.id, Retell.images(html, at), at, dir))
        }
        File(dir, ARTICLE).writeText(Retell.json(a))
        return a
    }

    /** The page of the article behind every "Share" link and redirect: its HTML and address. */
    private fun page(i: RItem, link: String, say: (String) -> Unit): Pair<String, String> {
        var url = link
        val seen = HashSet<String>()
        while (true) {
            val (html, at) = try {
                RetellPage.load(i.id, RemakeNews.open(url), say) { h, u -> Retell.hop(h, u) != null || News.article(h, u).second.length >= News.MIN_TEXT }
            } catch (e: Exception) {
                if (e is CancellationException || e is InterruptedException) throw e
                RemakeLog.w(i.id, "page ${url.take(150)}: ${e.message}")
                throw IllegalStateException(noText(url) + " (${(e.message ?: e.javaClass.simpleName).take(80)})", e)
            }
            seen += url
            val next = Retell.hop(html, at)?.let { Retell.clean(it) }
            if (next == null || next in seen || seen.size > 5) return html to at
            RemakeLog.i(i.id, "leads to $next")
            url = next
        }
    }

    /** A post of X with its photos, from the service that shows posts inside other sites; null — not given. */
    private fun post(i: RItem, url: String, dir: File): RtArticle? {
        val n = Retell.postId(url) ?: return null
        return try {
            val (bytes, _) = RetellPage.get(Retell.postUrl(n))
            val p = Retell.post(String(bytes, Charsets.UTF_8), url) ?: return null
            RemakeLog.i(i.id, "post $url: ${p.text.length} chars · ${p.pics.size} pictures")
            p.copy(pics = pictures(i.id, p.pics.map { it.file to it.alt }, url, dir))
        } catch (e: Exception) {
            if (e is CancellationException || e is InterruptedException) throw e
            RemakeLog.w(i.id, "post $url: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    private fun pictures(id: String, found: List<Pair<String, String>>, page: String, dir: File): List<RtPic> {
        val got = Par.map(found.take(Retell.MAX_PICS * 2), 4) { _, (u, _) ->
            BgTasks.checkpoint()
            runCatching {
                val bytes = try {
                    Jsoup.connect(u).userAgent(RemakeNews.UA).referrer(page).header("Accept", "image/webp,image/jpeg,image/png,image/*;q=0.8").timeout(10_000).maxBodySize(15_000_000).ignoreContentType(true).execute().bodyAsBytes()
                } catch (e: java.io.IOException) {
                    BgTasks.checkpoint()
                    RetellPage.get(u).first
                }
                decode(bytes)
            }
                .onFailure { if (it is CancellationException) throw it; RemakeLog.w(id, "picture ${u.take(150)}: ${it.message}") }.getOrNull()
        }
        BgTasks.checkpoint()
        val out = ArrayList<RtPic>()
        val prints = ArrayList<Long>()
        got.forEachIndexed { k, b ->
            if (b == null) return@forEachIndexed
            val print = print(b)
            // the same photo in another size
            if (out.size < Retell.MAX_PICS && prints.none { java.lang.Long.bitCount(it xor print) <= 5 }) {
                val n = out.size
                File(dir, Retell.picFile(n)).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                out += RtPic(Retell.picFile(n), found[k].second, b.width, b.height)
                prints += print
            }
            b.recycle()
        }
        RemakeLog.i(id, "pictures: ${out.size} of ${found.size} · " + out.joinToString { "${it.w}×${it.h}" })
        return out
    }

    /** The picture at most [SIDE] px, on white; null — an icon, a strip or not a picture. */
    private fun decode(bytes: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth < MIN_W || o.outHeight < MIN_H || o.outWidth.toFloat() / o.outHeight !in 0.35f..3.2f) return null
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= SIDE) s *= 2
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        val k = minOf(1f, SIDE.toFloat() / maxOf(b.width, b.height))
        val r = Bitmap.createBitmap((b.width * k).toInt(), (b.height * k).toInt(), Bitmap.Config.ARGB_8888)
        Canvas(r).apply { drawColor(Color.WHITE); drawBitmap(b, null, RectF(0f, 0f, r.width.toFloat(), r.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG)) }
        b.recycle()
        return r
    }

    /** 64 bits of the picture: near for the same photo in other sizes. */
    private fun print(b: Bitmap): Long {
        val small = Bitmap.createScaledBitmap(b, 9, 8, true)
        var v = 0L
        fun light(x: Int, y: Int) = small.getPixel(x, y).let { Color.red(it) * 3 + Color.green(it) * 6 + Color.blue(it) }
        for (y in 0 until 8) for (x in 0 until 8) v = (v shl 1) or (if (light(x, y) > light(x + 1, y)) 1L else 0L)
        if (small !== b) small.recycle()
        return v
    }

    // ---------- the text ----------

    /** All pictures on one numbered sheet: Gemini sees what is on each. */
    private fun sheet(id: String, a: RtArticle): String? {
        if (a.pics.isEmpty()) return null
        val cols = if (a.pics.size <= 4) 2 else 3
        val (cw, ch) = 384 to 288
        val b = Bitmap.createBitmap(cw * cols, ch * ((a.pics.size + cols - 1) / cols), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.BLACK)
        val back = Paint().apply { color = 0xE6000000.toInt() }
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.YELLOW; textSize = 40f; isFakeBoldText = true }
        a.pics.forEachIndexed { n, p ->
            val x = (n % cols) * cw.toFloat()
            val y = (n / cols) * ch.toFloat()
            BitmapFactory.decodeFile(File(RemakeJob.dir(id), p.file).path, BitmapFactory.Options().apply { inSampleSize = 2 })?.let { img ->
                val k = minOf(cw.toFloat() / img.width, ch.toFloat() / img.height)
                val (w, h) = img.width * k to img.height * k
                c.drawBitmap(img, null, RectF(x + (cw - w) / 2, y + (ch - h) / 2, x + (cw + w) / 2, y + (ch + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                img.recycle()
            }
            c.drawRect(x, y, x + 48, y + 52, back)
            c.drawText("${n + 1}", x + 12, y + 40, ink)
        }
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 80, out)
        b.recycle()
        return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    fun lines(i: RItem, save: ((RItem) -> RItem) -> RItem, say: (String) -> Unit): RItem {
        val a = article(i.id) ?: error(noText())
        if (Llm.geminiKey() == null) error(t("Нужен ключ Gemini: Настройки → ИИ → Google Gemini.", "A Gemini key is needed: Settings → AI → Google Gemini."))
        say(t("Gemini пересказывает новость…", "Gemini is retelling the news…"))
        val auto = i.opt.voice && i.opt.tone == Remake.TONE_AUTO
        val cast = if (i.opt.voice) i.opt.cast else CastOpt()
        val text = Retell.prompt(Prompts.get("remake_retell"), a, i.durMs, i.opt.lang, i.prompt, i.opt.tail, if (Settings.lang == "ru") "Русский" else "Английский") +
            Retell.lengthRule(i.durMs, i.opt.tail) +
            VoiceCast.comicRule(i.opt.cast.comic) + VoiceCast.rule(cast, false) + (if (auto) Remake.MANNER_RULE else "") +
            (if (i.opt.lively) Retell.EMOJI_RULE else "") + if (i.opt.music == RetellMusic.AUTO) RetellMusic.RULE else ""
        val schema = Retell.schema(i.opt.lively, i.opt.music == RetellMusic.AUTO)
        save { it.copy(sent = text) }
        val pics = sheet(i.id, a)
        var by = ""
        val (r, plan) = RemakeJob.ask(i.id, "lines", RemakePrefs.models(i.opt.model, false), { by = it }) { m ->
            fun ask(text: String) = Llm.complete(Provider.GEMINI, m, "Ты редактор новостных Shorts. Отвечаешь только JSON.", text, json = true, maxTokens = 12_000, task = Retell.TASK, image = pics,
                media = MediaOpts(thinkingLevel = "low"), neighbours = false, schema = VoiceCast.withCast(if (auto) Remake.withManner(schema) else schema, cast))
            var r = ask(text)
            var p = Retell.parse(r.text, i.durMs, i.opt.tail, a.pics.size)
            // far too little for the chosen length, though the article has more to tell: asked once more
            val got = p?.lines?.sumOf { it.text.length } ?: 0
            if (p != null && Retell.poor(got, i.durMs, i.opt.tail, a.text.length)) {
                RemakeLog.i(i.id, "only $got letters, asked for more")
                try {
                    val r2 = ask(text + Retell.more(p.lines.joinToString("\n") { it.text }, i.durMs, i.opt.tail))
                    val p2 = Retell.parse(r2.text, i.durMs, i.opt.tail, a.pics.size)
                    if (p2 != null && p2.lines.sumOf { it.text.length } > got) { r = r2; p = p2 }
                } catch (e: Exception) {
                    if (e !is LlmException && e !is java.io.IOException) throw e
                    RemakeLog.w(i.id, "the longer text did not come: ${e.message}")
                }
            }
            if (p == null) RemakeLog.w(i.id, "no lines in the answer of $m (${r.text.length} chars): ${r.text.take(1500)}")
            r to (p?.let { Remake.cast(it, i.opt) } ?: throw LlmException(t("Gemini не прислал текст. Нажмите «Продолжить».", "Gemini sent no text. Tap \"Continue\"."), code = 500))
        }
        RemakeLog.i(i.id, "retelling · ${plan.lines.size} lines · ${plan.lines.sumOf { it.text.length }} chars · pictures ${plan.lines.map { it.pic + 1 }}")
        return save { it.copy(plan = plan, state = "plan", usedModel = r.model, inTok = r.inTokens, outTok = r.outTokens, by = mapOf("text" to by)) }
    }

    // ---------- the picture ----------

    /** [img] over the whole [w]×[h], blurred and darkened; without it — a calm gradient. */
    private fun back(img: Bitmap?, w: Int, h: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        if (img == null) {
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, w * 0.4f, h.toFloat(), 0xFF1D3557.toInt(), 0xFF0B1320.toInt(), Shader.TileMode.CLAMP) })
            return b
        }
        val soft = Paint(Paint.FILTER_BITMAP_FLAG)
        val cw = minOf(img.width.toFloat(), img.height.toFloat() * w / h)
        val chh = cw * h / w
        val cut = Rect(((img.width - cw) / 2).toInt(), ((img.height - chh) / 2).toInt(), ((img.width + cw) / 2).toInt(), ((img.height + chh) / 2).toInt())
        // down and up in steps: smooth, without squares
        var cur = Bitmap.createBitmap(180, 180 * h / w, Bitmap.Config.ARGB_8888)
        Canvas(cur).drawBitmap(img, cut, Rect(0, 0, cur.width, cur.height), soft)
        for (n in listOf(90, 45, 22, 45, 90, 180)) {
            val x = Bitmap.createScaledBitmap(cur, n, n * h / w, true)
            if (x !== cur) cur.recycle()
            cur = x
        }
        c.drawBitmap(cur, null, Rect(0, 0, w, h), soft)
        c.drawColor(0x66000000)
        cur.recycle()
        return b
    }

    /** The silent vertical video the project stands on: the first picture blurred, as long as was asked. */
    fun base(i: RItem, out: File) {
        val w = (i.opt.quality.coerceIn(360, 1080)) / 2 * 2
        val h = w * 16 / 9 / 2 * 2
        val img = article(i.id)?.pics?.firstOrNull()?.let { BitmapFactory.decodeFile(File(RemakeJob.dir(i.id), it.file).path) }
        val b = back(img, w, h)
        img?.recycle()
        val tmp = File(out.path + ".part")
        try {
            StudioEditRender.still(b, i.durMs, tmp, maxOf(w, h), 30)
            if (!tmp.renameTo(out)) tmp.copyTo(out, overwrite = true)
        } finally {
            b.recycle()
            tmp.delete()
        }
    }

    /** Puts the pictures where the lines are heard, and the headline. */
    fun place(ctx: Context, i: RItem) {
        val a = article(i.id) ?: return
        val plan = i.plan ?: return
        val pdir = StudioEditStore.dir(ctx, i.project)
        var p = Remake.withoutHold(Remake.withoutClip(StudioEditStore.load(pdir)!!))
        a.pics.forEachIndexed { n, x ->
            val f = File(pdir, x.file)
            if (!f.exists()) File(RemakeJob.dir(i.id), x.file).copyTo(f)
            val bf = File(pdir, Retell.backFile(n))
            if (!bf.exists()) BitmapFactory.decodeFile(f.path)?.let { img ->
                val b = back(img, 540, 960)
                bf.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                b.recycle()
                img.recycle()
            }
        }
        val spoken = if (i.opt.voice) plan.lines.maxOfOrNull { it.endMs } ?: 0L else 0L
        // a voice shorter than was asked: the video ends with it instead of standing silent
        val cut = if (spoken > 0 && spoken + END_MS < p.durMs) spoken + END_MS else 0L
        if (p.clips.all { it.src.isEmpty() }) p = p.copy(clips = if (cut > 0) listOf(VClip("c0", 0, cut)) else emptyList())
        val filmed = EditTrack.total(EditTrack.of(p))
        val end = maxOf(filmed, if (spoken > filmed) maxOf(filmed + EditTrack.MIN_MS, spoken + Remake.TAIL_MS) else 0L)
        if (i.opt.lively) File(pdir, RetellMotion.BAR).let { f ->
            if (!f.exists()) Bitmap.createBitmap(200, 10, Bitmap.Config.ARGB_8888).let { b ->
                b.eraseColor(StudioPrefs.accent or 0xFF000000.toInt())
                f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                b.recycle()
            }
        }
        RemakeLog.i(i.id, "pictures: ${if (i.opt.lively) "lively" else "slow"} · voice to $spoken ms · video $end ms")
        StudioEditStore.save(ctx, Retell.dress(p, plan, a, i.opt.head, end, i.opt.lively, i.opt.subY >= 0.5f))
    }
    private const val END_MS = 500L

    // ---------- music ----------

    /** [EBlock.ask] of the music put under the voice. */
    const val MUSIC = "retell_music"
    val ownMusic: File get() = File(RemakeJob.root, "music_own")
    var ownName: String
        get() = Lumen.prefs.getString("retell_music_name", "") ?: ""
        private set(v) = Lumen.prefs.edit().putString("retell_music_name", v).apply()

    private fun soundMs(f: File): Long = MediaMetadataRetriever().let { r ->
        try {
            r.setDataSource(f.path)
            if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != "yes") 0L else r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: RuntimeException) { 0L } finally { r.release() }
    }

    /** Keeps the author's music file (worker thread). */
    fun setMusic(ctx: Context, uri: Uri, name: String) {
        val tmp = File(RemakeJob.root, "music_own.part")
        try {
            (ctx.contentResolver.openInputStream(uri) ?: error(t("Файл не открывается", "The file cannot be opened"))).use { a -> tmp.outputStream().use { a.copyTo(it) } }
            if (soundMs(tmp) < 1000) error(t("В этом файле нет музыки", "There is no music in this file"))
            tmp.copyTo(ownMusic, overwrite = true)
            ownName = name
        } finally {
            tmp.delete()
        }
    }

    fun wav(f: File, pcm: ShortArray, rate: Int) {
        val b = java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(pcm)
        f.outputStream().use { it.write(Studio.wavHeader(pcm.size * 2, rate)); it.write(b.array()) }
    }

    /** [p] with the music of [i] under it, from the beginning to the end; what was put here before is replaced. */
    fun music(i: RItem, p: EProject, pdir: File): EProject {
        val rest = p.blocks.filter { it.ask != MUSIC }
        val out = p.copy(blocks = rest)
        val total = EditTrack.total(EditTrack.of(p))
        if (i.opt.musicVol <= 0 || i.opt.music.isEmpty() || total < 1000) return out
        val f = File(pdir, "retell_music")
        val mood = RetellMusic.pick(i.opt.music, i.plan?.sound.orEmpty(), i.opt.tone)
        val (name, ms) = if (mood != null) {
            wav(f, RetellMusic.render(mood, total), RetellMusic.RATE)
            t(mood.ru, mood.en) + t(" музыка", " music") to total
        } else {
            // the file this video was made with stays when the author's one is gone
            if (i.opt.music == RetellMusic.OWN && ownMusic.exists()) ownMusic.copyTo(f, overwrite = true)
            if (!f.exists()) return out
            ownName.ifEmpty { t("Музыка", "Music") } to soundMs(f)
        }
        RemakeLog.i(i.id, "music: $name · ${i.opt.musicVol}% · $ms ms")
        if (ms < 1000) return out
        // a short track goes round
        val list = ArrayList<EBlock>()
        var at = 0L
        while (at < total && total - at >= StudioEdit.MIN_MS) {
            val len = minOf(ms, total - at)
            list += EBlock(StudioEdit.nextId(rest + list), EditMusic.KIND, at, len, volume = i.opt.musicVol / 100f, animIn = "none",
                animOut = if (at + len >= total) "fade" else "none", text = name, file = f.name, ask = MUSIC)
            at += len
        }
        return p.copy(blocks = rest + list)
    }
}

/** Share target "Retell a news": straight to the section with the shared link or text. */
class RetellShareActivity : LumenBase() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.dataString ?: ""
        L.i("remake", "news shared: ${text.take(200)}")
        if (!Settings.wizardDone) Settings.wizardDone = true
        Nav.show(this, RemakeActivity.retellIntent(this, text))
        finish()
    }
}
