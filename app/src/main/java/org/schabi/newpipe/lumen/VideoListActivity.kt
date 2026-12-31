/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.TextView
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * "📝 Transcripts by a list of links" (home screen button, app search, Share of a text with several links):
 * a file or the clipboard with YouTube links — even broken or mixed with ordinary text — gives one file with
 * every video's title, link, channel, length, date, views, likes, transcript and description. The links are pulled
 * out at once and the collection starts by itself as a background task ([TranscriptsJob]): the screen may be closed,
 * the file lands in Downloads/Lumen and a notification opens or shares it.
 */
class VideoListActivity : LumenBase() {
    companion object {
        private const val REQ_OPEN = 7481
        private const val REQ_SAVE = 7482

        fun open(ctx: Context, text: String = "") = ctx.startActivity(Intent(ctx, VideoListActivity::class.java)
            .putExtra("text", text.take(400_000)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private var input = ""
    private var source = ""
    private var busy = ""
    private var countView: TextView? = null
    private val watch: () -> Unit = { render() }

    private val subLang get() = Lumen.prefs.getString("pl_sub_lang", "auto").orEmpty()
    private val timecodes get() = Lumen.prefs.getBoolean("vt_timecodes", true)
    private val md get() = Lumen.prefs.getBoolean("pl_md", false)
    private val ids get() = LinkList.videoIds(input)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra("text")?.takeIf { it.isNotBlank() }?.let { take(it, t("из «Поделиться»", "from Share")) }
        render()
    }

    override fun onStart() {
        super.onStart()
        BgTasks.watchers += watch
        render()
    }

    override fun onStop() {
        BgTasks.watchers -= watch
        super.onStop()
    }

    /** Puts the found links into the field one per line and starts the background collection at once. */
    private fun take(raw: String, from: String) {
        val found = LinkList.videoIds(raw)
        val lists = LinkList.playlists(raw)
        source = t("Найдено видео: ${found.size} ($from)", "Videos found: ${found.size} ($from)") +
            if (lists > 0) t(". Ссылки на плейлисты ($lists) не раскрываются — поделитесь плейлистом отдельно", ". Playlist links ($lists) are not expanded — share the playlist itself") else ""
        input = found.joinToString("\n") { LinkList.url(it) }
        if (found.isEmpty()) toast(t("Ссылок на видео YouTube не нашлось", "No YouTube video links found"))
        else start()
    }

    private fun start() {
        val list = ids
        if (list.isEmpty()) return toast(t("Сначала загрузите файл или вставьте ссылки", "Load a file or paste links first"))
        if (TranscriptsJob.running) return toast(t("Сбор уже идёт — дождитесь уведомления", "Collection is already running — wait for the notification"))
        TranscriptsJob.start(this, list, TranscriptFetch.want(subLang), timecodes, md)
        toast(t("Собираю в фоне: ${list.size} видео. Экран можно закрыть — придёт уведомление", "Collecting in the background: ${list.size} videos. You may close the screen — a notification will come"))
        render()
    }

    private fun render() {
        val c = Col(this)
        c.card {
            add(label(ctx, t("📝 Расшифровки по списку ссылок", "📝 Transcripts by a list of links"), Type.TITLE_M, bold = true), 0)
            muted(t("Загрузите файл или вставьте из буфера: ссылки на видео YouTube найдутся сами, даже если файл битый или в нём обычный текст, " +
                "и сбор сразу начнётся в фоне. Файл со всеми видео (название, ссылка, канал, длина, дата, просмотры, лайки, расшифровка, описание) " +
                "сохранится в «Загрузки/Lumen».",
                "Load a file or paste from the clipboard: YouTube video links are found automatically, even in a broken file or among ordinary text, " +
                "and collection starts in the background. The file with every video (title, link, channel, length, date, views, likes, transcript, " +
                "description) is saved to Downloads/Lumen."))
            row(
                btn(ctx, t("📂 Загрузить файл", "📂 Load a file"), style = BtnStyle.FILLED) { pickFile() },
                btn(ctx, t("📋 Из буфера", "📋 From clipboard"), style = BtnStyle.TONAL) { paste() }
            )
            if (source.isNotBlank()) muted(source)
            val e = edit(t("…или вставьте сюда ссылки / любой текст со ссылками", "…or paste links / any text with links here"), input.take(100_000), multiline = true) as EditText
            e.maxLines = 10
            e.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    input = s?.toString().orEmpty()
                    countView?.text = countText()
                }
            })
            countView = add(text(ctx, countText(), 14f, bold = true), 6) as TextView
            if (!TranscriptsJob.running) button(t("▶ Собрать по этому списку", "▶ Collect by this list"), style = if (Fresh.on) BtnStyle.FILLED else BtnStyle.TONAL) { start() }
        }
        if (busy.isNotEmpty()) c.working(busy)
        if (TranscriptsJob.running) c.card {
            add(label(ctx, t("⏳ Сбор идёт в фоне", "⏳ Collecting in the background"), Type.TITLE_M, bold = true), 0)
            muted(TranscriptsJob.status.ifBlank { t("Начинаю…", "Starting…") })
            muted(t("Экран можно закрыть: по готовности придёт уведомление.", "You may close the screen: a notification comes when it is ready."))
            button(t("■ Остановить", "■ Stop"), style = BtnStyle.TEXT) { TranscriptsJob.stop() }
        }
        TranscriptsJob.last?.let { r ->
            c.card {
                add(label(ctx, t("✓ Готово: ${r.count} видео, с расшифровкой ${r.withText}", "✓ Done: ${r.count} videos, with transcript ${r.withText}"), Type.TITLE_M, bold = true), 0)
                muted(if (r.savedAs.isNotBlank()) t("Сохранено: ", "Saved: ") + r.savedAs else t("Файл в Lumen (в «Загрузки» не сохранился)", "The file is in Lumen (not saved to Downloads)"))
                row(
                    btn(ctx, t("↗ Поделиться", "↗ Share"), style = BtnStyle.FILLED) { share(r) },
                    btn(ctx, t("💾 Сохранить копию…", "💾 Save a copy…"), style = BtnStyle.TONAL) { saveCopy(r) }
                )
                row(
                    btn(ctx, t("📂 Открыть", "📂 Open"), style = BtnStyle.TEXT) { TranscriptsJob.view(this@VideoListActivity, r.file)?.let { runCatching { startActivity(it) }.onFailure { err(it) } } },
                    btn(ctx, t("📋 Показать", "📋 Show"), style = BtnStyle.TEXT) { showText(r.file.name, runCatching { r.file.readText() }.getOrDefault("")) }
                )
                if (r.failed.isNotEmpty()) {
                    add(text(ctx, t("Без расшифровки: ${r.failed.size}", "Without transcript: ${r.failed.size}"), 14f, bold = true), 8)
                    add(text(ctx, r.failed.take(100).joinToString("\n"), 12f, color = Palette.MUTED).apply { setTextIsSelectable(true) }, 2)
                }
            }
        }
        c.card {
            add(text(ctx, t("Файл", "File"), Type.TITLE_M, bold = true), 0)
            add(choiceChips(ctx, listOf("auto" to t("Язык видео", "Video's language"), "ru" to "RU", "en" to "EN", "app" to t("Язык приложения", "App language")),
                subLang) { Lumen.prefs.edit().putString("pl_sub_lang", it).apply() }, 4)
            add(choiceChips(ctx, listOf(true to t("С таймкодами", "With timecodes"), false to t("Без таймкодов", "No timecodes")), timecodes) {
                Lumen.prefs.edit().putBoolean("vt_timecodes", it).apply()
            }, 4)
            add(choiceChips(ctx, listOf(false to "TXT", true to "Markdown"), md) { Lumen.prefs.edit().putBoolean("pl_md", it).apply() }, 4)
        }
        page(t("📝 Расшифровки по ссылкам", "📝 Transcripts by links"), c.root, keepScroll = true)
    }

    private fun countText(): String = t("Видео в списке: ${ids.size}", "Videos in the list: ${ids.size}") +
        if (ids.size >= LinkList.MAX) t(" (предел)", " (limit)") else ""

    private fun pickFile() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_OPEN)
        } catch (e: Exception) {
            err(e)
        }
    }

    private fun paste() {
        val clip = runCatching { getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
        val s = buildString { for (i in 0 until (clip?.itemCount ?: 0)) append(clip?.getItemAt(i)?.coerceToText(this@VideoListActivity)).append('\n') }
        if (s.isBlank()) return toast(t("Буфер пуст", "The clipboard is empty"))
        take(s, t("из буфера", "from the clipboard"))
        render()
    }

    private fun share(r: TranscriptsJob.Result) {
        try {
            ReportKit.share(this, r.file, false, t("Расшифровки YouTube", "YouTube transcripts"), "text/plain")
        } catch (e: Exception) {
            err(e)
        }
    }

    private var copyOf: File? = null

    private fun saveCopy(r: TranscriptsJob.Result) {
        copyOf = r.file
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE, r.file.name), REQ_SAVE)
        } catch (e: Exception) {
            share(r)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        when (requestCode) {
            REQ_OPEN -> {
                if (resultCode != RESULT_OK || uri == null) return
                busy = t("Читаю файл…", "Reading the file…")
                render()
                Lumen.async({
                    val bytes = contentResolver.openInputStream(uri)?.use { readUpTo(it, 30_000_000) } ?: error(t("Файл не открылся", "The file cannot be opened"))
                    LinkList.readable(bytes)
                }, { e -> busy = ""; render(); err(e) }) { text ->
                    busy = ""
                    take(text, t("из файла", "from the file"))
                    render()
                }
            }
            REQ_SAVE -> {
                val f = copyOf
                copyOf = null
                if (resultCode != RESULT_OK || uri == null || f == null) return
                Lumen.async({
                    contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } ?: error(t("Файл не открылся для записи", "The file cannot be opened for writing"))
                }, { e -> err(e) }) { toast(t("Файл сохранён", "File saved")) }
            }
        }
    }

    private fun readUpTo(s: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (out.size() < max) {
            val n = s.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

/** Background collection of transcripts by a list of video ids: one file in Lumen, a copy in Downloads/Lumen, a notification. */
object TranscriptsJob {
    private const val KEY = "vlist:"
    private const val NOTE = 8870

    class Result(val file: File, val savedAs: String, val count: Int, val withText: Int, val failed: List<String>, val dropped: List<String> = emptyList())

    @Volatile var running = false
        private set
    @Volatile var status = ""
        private set
    @Volatile var last: Result? = null
        private set
    @Volatile private var task: BgTasks.Task? = null
    /** The running/last collection came from a search (its screen, not the list of links). */
    @Volatile var lastFind = false
        private set

    val dir: File get() = File(Store.root, "transcripts").also { it.mkdirs() }

    fun stop() { task?.let { BgTasks.stop(it) } }

    /** A search to run first: query, filters and how many videos; the found ones are then collected. */
    class Find(val query: String, val filter: PFilter, val count: Int)

    fun start(ctx: Context, given: List<String>, want: String, stamps: Boolean, md: Boolean, find: Find? = null) {
        val app = ctx.applicationContext
        val label = if (find != null) t("🔎 Расшифровки: «${find.query.take(30)}»", "🔎 Transcripts: “${find.query.take(30)}”")
            else t("📝 Расшифровки: ${given.size} видео", "📝 Transcripts: ${given.size} videos")
        val key = KEY + System.currentTimeMillis()
        val back = Intent(app, if (find != null) SearchTranscriptsActivity::class.java else VideoListActivity::class.java)
        running = true
        status = ""
        last = null
        lastFind = find != null
        val tk = BgTasks.run(app, key, label, back, { tk ->
            val found = if (find == null) null else search(find, tk, key)
            val ids = found?.ids ?: given
            if (ids.isEmpty()) error(t("По запросу с этими фильтрами видео не нашлось", "No videos for the query with these filters"))
            val got = java.util.concurrent.ConcurrentHashMap<String, Pair<PlaylistText.Meta, PlaylistText.Tr>>()
            val n = AtomicInteger()
            Par.map(ids, threads = Par.threads(ids.size, 3)) { _, id ->
                if (tk.cancelled) return@map false
                Par.gate()
                val url = LinkList.url(id)
                got[id] = runCatching {
                    val info = StreamInfo.getInfo(ServiceList.YouTube, url)
                    TranscriptFetch.meta(info, url) to runCatching { TranscriptFetch.text(info, want, stamps) }.getOrElse { PlaylistText.Tr(missing = YtBlock.message(it).take(160)) }
                }.getOrElse { PlaylistText.Meta(PlaylistText.Item(url)) to PlaylistText.Tr(missing = YtBlock.message(it).take(160)) }
                status = t("Расшифровки: ${n.incrementAndGet()}/${ids.size}", "Transcripts: ${n.get()}/${ids.size}")
                BgTasks.progress(key, status)
                true
            }
            if (tk.cancelled) throw java.util.concurrent.CancellationException()
            val videos = ids.mapNotNull { got[it] }
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm", java.util.Locale.US).format(java.util.Date())
            val f = File(dir, if (find != null) LinkList.searchFile(find.query, stamp, md) else "youtube-transcripts-$stamp." + if (md) "md" else "txt")
            f.writeText(LinkList.collection(videos, md, Fmt.date(System.currentTimeMillis()),
                if (find != null) "YouTube: ${find.query}" else "",
                if (find != null) LinkList.searchAbout(find.query, find.filter, find.count) + listOfNotNull(found?.aiError?.let { "AI filter failed: $it" }) else emptyList(),
                found?.dropped.orEmpty()))
            val saved = runCatching { toDownloads(app, f, if (md) "text/markdown" else "text/plain") }.getOrElse { L.w("vlist", "save: ${it.message}"); "" }
            Result(f, saved, videos.size, videos.count { it.second.text.isNotBlank() },
                videos.filter { it.second.text.isBlank() }.map { it.first.item.url + " — " + it.second.missing }, found?.dropped.orEmpty())
        }, { e ->
            running = false
            task = null
            if (e !is java.util.concurrent.CancellationException) notify(app, null, e)
        }) { r ->
            running = false
            task = null
            last = r
            notify(app, r, null)
        }
        tk.ownReport = true
        task = tk
    }

    private class Found(val ids: List<String>, val dropped: List<String>, val aiError: String?)

    /**
     * YouTube search with the local filters until [Find.count] videos or no more pages; with the AI criteria each new batch
     * is judged ([PlayerAi.judge]) and the dropped ones ("url — title — why") are kept for the end of the file. Then the order.
     */
    private fun search(find: Find, tk: BgTasks.Task, key: String): Found {
        val s = PlayerSearch(find.query, find.filter)
        val cancel = java.util.concurrent.atomic.AtomicBoolean(false)
        val ai = PlayerCore.aiOn(find.filter)
        val out = ArrayList<PItem>()
        val dropped = ArrayList<String>()
        var aiError: String? = null
        var rounds = 0
        fun note(msg: String) {
            if (tk.cancelled) cancel.set(true)
            status = msg
            BgTasks.progress(key, status)
        }
        while (out.size < find.count && s.more && rounds < 15) {
            if (tk.cancelled) throw java.util.concurrent.CancellationException()
            var batch: List<PItem> = s.fetch(find.count - out.size, cancel) { msg: String -> note(t("Поиск: ", "Search: ") + msg) }
            if (ai && aiError == null && batch.isNotEmpty()) {
                try {
                    val verdict: Map<String, String> = PlayerAi.judge(find.query, find.filter, batch, cancel) { msg: String -> note(msg) }
                    batch.filter { it.id in verdict }.forEach { dropped += it.url + " — " + it.title + " — " + verdict[it.id].orEmpty() }
                    batch = batch.filter { it.id !in verdict }
                } catch (e: java.util.concurrent.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // the AI failed: keep the rest unfiltered and say so in the file
                    aiError = (e.message ?: e.javaClass.simpleName).take(200)
                    L.w("vlist", "ai filter: $aiError")
                }
            }
            out += batch
            rounds++
            note(t("Найдено видео: ${out.size}", "Videos found: ${out.size}") + if (dropped.isNotEmpty()) t(", ИИ отбросил ${dropped.size}", ", AI dropped ${dropped.size}") else "")
        }
        return Found(PlayerCore.sort(out.take(find.count), find.filter.sort).map { it.id }, dropped, aiError)
    }

    /** Downloads/Lumen through MediaStore on Android 10+; older versions keep it in the app's Downloads folder. */
    private fun toDownloads(ctx: Context, f: File, mime: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Lumen")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return ""
            ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } ?: return ""
            return Environment.DIRECTORY_DOWNLOADS + "/Lumen/" + f.name
        }
        val d = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return ""
        d.mkdirs()
        return File(d, f.name).also { f.copyTo(it, overwrite = true) }.absolutePath
    }

    fun view(ctx: Context, f: File): Intent? = runCatching {
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", f)
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/plain").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }.getOrNull()

    private fun notify(ctx: Context, r: Result?, e: Throwable?) {
        val open = Nav.pending(ctx, NOTE, Intent(ctx, if (lastFind) SearchTranscriptsActivity::class.java else VideoListActivity::class.java))
        val b = Notify.builder(ctx, Notify.doneChannel()).setAutoCancel(true).setContentIntent(open)
        if (r == null) {
            val body = (e?.message ?: e?.javaClass?.simpleName ?: "").take(300)
            b.setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle(t("✗ Расшифровки не собраны", "✗ Transcripts not collected"))
                .setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
        } else {
            val body = t("${r.count} видео, с расшифровкой ${r.withText}", "${r.count} videos, with transcript ${r.withText}") + "\n" +
                (if (r.savedAs.isNotBlank()) t("Сохранено: ", "Saved: ") + r.savedAs else r.file.name)
            b.setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(t("✓ Расшифровки готовы", "✓ Transcripts are ready"))
                .setContentText(body.substringBefore('\n')).setStyle(Notification.BigTextStyle().bigText(body))
            view(ctx, r.file)?.let { b.setContentIntent(PendingIntent.getActivity(ctx, NOTE + 1, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)) }
            runCatching {
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", r.file)
                val share = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), r.file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                @Suppress("DEPRECATION")
                b.addAction(Notification.Action.Builder(0, t("Поделиться", "Share"),
                    PendingIntent.getActivity(ctx, NOTE + 2, share, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
            }
            @Suppress("DEPRECATION")
            b.addAction(Notification.Action.Builder(0, t("Список", "List"), open).build())
        }
        Notify.channels(ctx)
        try {
            ctx.getSystemService(NotificationManager::class.java).notify(NOTE, b.build())
        } catch (x: SecurityException) {
            L.w("vlist", "notification: ${x.message}")
        }
    }
}
