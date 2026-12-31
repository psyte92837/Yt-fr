/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * "📃 Links of a playlist" (from Share or a playlist link): every video link of the playlist — copy, show,
 * share, save to a file; a second file with the links and the transcripts of all videos.
 */
class PlaylistLinksActivity : LumenBase() {
    companion object {
        private const val REQ_SAVE = 7461
        const val COPY = "copy"
        const val SHOW = "show"
        const val SAVE = "save"
        const val TRANSCRIPTS = "transcripts"
        const val SHARE = "share"
        private const val MAX_PAGES = 200

        fun open(ctx: Context, url: String, action: String = "") = ctx.startActivity(Intent(ctx, PlaylistLinksActivity::class.java)
            .putExtra("url", url).putExtra("action", action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private var url = ""
    private var name = ""
    private var items: List<PlaylistText.Item> = emptyList()
    private val tr = ConcurrentHashMap<String, PlaylistText.Tr>()
    private var busy = ""
    private var error = ""
    private var pending: String? = null
    private var afterLoad = ""

    private val subLang get() = Lumen.prefs.getString("pl_sub_lang", "auto").orEmpty()
    private val timecodes get() = Lumen.prefs.getBoolean("pl_timecodes", false)
    private val md get() = Lumen.prefs.getBoolean("pl_md", false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        url = intent.getStringExtra("url").orEmpty()
        if (url.isBlank()) return finish()
        afterLoad = intent.getStringExtra("action").orEmpty()
        render()
        load()
    }

    private fun render() {
        val c = Col(this)
        if (busy.isNotEmpty()) c.working(busy)
        if (error.isNotEmpty()) c.card {
            p(error, color = Palette.BAD)
            button(t("↻ Повторить", "↻ Retry"), style = BtnStyle.TONAL) { load() }
        }
        if (items.isNotEmpty()) {
            c.card {
                add(text(ctx, name.ifBlank { t("Плейлист", "Playlist") }, Type.TITLE_M, bold = true), 0)
                muted(t("Видео: ${items.size}", "Videos: ${items.size}") + " · " + url)
                row(
                    btn(ctx, t("⧉ Копировать ссылки", "⧉ Copy links"), style = BtnStyle.FILLED) { copyLinks() },
                    btn(ctx, t("↗ Поделиться", "↗ Share"), style = BtnStyle.TONAL) { shareText(name, PlaylistText.links(items)) }
                )
                row(
                    btn(ctx, t("💾 Ссылки в файл", "💾 Links to a file"), style = BtnStyle.TONAL) { saveLinks() },
                    btn(ctx, t("📋 С названиями", "📋 With titles"), style = BtnStyle.TEXT) {
                        showText(name, PlaylistText.list(name, url, items))
                    }
                )
            }
            c.card {
                add(label(ctx, t("📝 Ссылки + расшифровки", "📝 Links + transcripts"), Type.TITLE_M, bold = true), 0)
                muted(t("Один файл: список ссылок, затем расшифровка каждого видео (субтитры YouTube) под его названием.",
                    "One file: the list of links, then each video's transcript (YouTube subtitles) under its title."))
                add(choiceChips(ctx, listOf("auto" to t("Язык видео", "Video's language"), "ru" to "RU", "en" to "EN", "app" to t("Язык приложения", "App language")),
                    subLang) { Lumen.prefs.edit().putString("pl_sub_lang", it).apply() }, 4)
                add(choiceChips(ctx, listOf(false to t("Без таймкодов", "No timecodes"), true to t("С таймкодами", "With timecodes")), timecodes) {
                    Lumen.prefs.edit().putBoolean("pl_timecodes", it).apply()
                    if (tr.isNotEmpty()) { tr.clear(); render() }
                }, 4)
                add(choiceChips(ctx, listOf(false to "TXT", true to "Markdown"), md) { Lumen.prefs.edit().putBoolean("pl_md", it).apply() }, 4)
                val got = tr.values.count { it.text.isNotBlank() }
                if (tr.isNotEmpty()) muted(t("Загружено: ${tr.size}/${items.size}, с текстом: $got", "Loaded: ${tr.size}/${items.size}, with text: $got"))
                button(if (tr.size >= items.size) t("💾 Сохранить файл", "💾 Save the file") else t("📝 Собрать расшифровки и сохранить", "📝 Collect transcripts and save"),
                    style = BtnStyle.FILLED) { transcripts() }
                button(if (tr.size >= items.size) t("↗ Поделиться файлом", "↗ Share the file") else t("↗ Собрать и поделиться файлом", "↗ Collect and share the file"),
                    style = BtnStyle.TONAL) { transcripts(share = true) }
            }
            c.card {
                add(text(ctx, t("Ссылки", "Links"), Type.TITLE_M, bold = true), 0)
                add(text(ctx, PlaylistText.list("", "", items), 13f).apply { setTextIsSelectable(true) }, 4)
            }
        }
        page(t("📃 Ссылки плейлиста", "📃 Playlist links"), c.root, keepScroll = true)
    }

    private fun load() {
        if (busy.isNotEmpty()) return
        error = ""
        busy = t("Читаю плейлист…", "Reading the playlist…")
        render()
        val key = javaClass.simpleName
        bgTask(t("Ссылки плейлиста", "Playlist links"), {
            val yt = ServiceList.YouTube
            val info = PlaylistInfo.getInfo(yt, url)
            val out = LinkedHashMap<String, PlaylistText.Item>()
            fun take(list: List<*>) = list.filterIsInstance<StreamInfoItem>().forEach { s ->
                val id = YtQuery.videoIdFromUrl(s.url) ?: return@forEach
                val u = "https://www.youtube.com/watch?v=$id"
                out.getOrPut(u) { PlaylistText.Item(u, s.name.orEmpty(), s.uploaderName.orEmpty(), s.duration) }
            }
            take(info.relatedItems)
            var next: Page? = info.nextPage
            var pages = 0
            while (next != null && pages < MAX_PAGES) {
                BgTasks.checkpoint()
                BgTasks.progress(key, t("Видео: ${out.size}…", "Videos: ${out.size}…"))
                Par.gate()
                val m = PlaylistInfo.getMoreItems(yt, url, next)
                take(m.items)
                next = if (m.hasNextPage()) m.nextPage else null
                pages++
            }
            (info.name.orEmpty()) to out.values.toList()
        }, {
            busy = ""
            error = YtBlock.message(it)
            render()
        }) { (n, list) ->
            busy = ""
            name = n
            items = list
            if (list.isEmpty()) error = t("В плейлисте нет доступных видео", "The playlist has no available videos")
            render()
            val a = afterLoad
            afterLoad = ""
            if (list.isNotEmpty()) when (a) {
                COPY -> copyLinks()
                SAVE -> saveLinks()
                TRANSCRIPTS -> transcripts()
                SHARE -> transcripts(share = true)
            }
        }
    }

    private fun copyLinks() {
        val s = PlaylistText.links(items)
        runCatching {
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(name.ifBlank { "Lumen" }, s))
        }
        toast(t("Скопировано ссылок: ${items.size}", "Links copied: ${items.size}"))
    }

    private fun saveLinks() = save(PlaylistText.list(name, url, items), PlaylistText.fileName(name, "links", "txt"), "text/plain")

    private fun transcriptText() = PlaylistText.transcripts(name, url, items, tr, md)
    private fun transcriptFile() = PlaylistText.fileName(name, "transcripts", if (md) "md" else "txt")
    private fun mime() = if (md) "text/markdown" else "text/plain"

    private fun shareTranscripts() {
        try {
            val f = ReportKit.shareFile(this, transcriptFile())
            f.writeText(transcriptText())
            ReportKit.share(this, f, false, name.ifBlank { t("Плейлист", "Playlist") }, "text/plain") // text/plain: more apps accept it than text/markdown
        } catch (e: Exception) {
            err(e)
        }
    }

    /** Collects the missing transcripts, then saves the file ([share] = false) or hands it to another app. */
    private fun transcripts(share: Boolean = false) {
        if (busy.isNotEmpty()) return
        val finish = { if (share) shareTranscripts() else save(transcriptText(), transcriptFile(), mime()) }
        if (tr.size >= items.size) return finish()
        val want = TranscriptFetch.want(subLang)
        val stamps = timecodes
        val todo = items.filter { !tr.containsKey(it.url) }
        val done = AtomicInteger(tr.size)
        val key = javaClass.simpleName
        busy = t("Собираю расшифровки…", "Collecting transcripts…")
        render()
        bgTask(t("Расшифровки плейлиста", "Playlist transcripts"), {
            Par.map(todo, threads = Par.threads(todo.size, 3)) { _, v ->
                Par.gate()
                tr[v.url] = runCatching { TranscriptFetch.text(StreamInfo.getInfo(ServiceList.YouTube, v.url), want, stamps) }.getOrElse { PlaylistText.Tr(missing = YtBlock.message(it).take(120)) }
                val n = done.incrementAndGet()
                BgTasks.progress(key, t("Расшифровки: $n/${items.size}", "Transcripts: $n/${items.size}"))
                runOnUiThread { if (busy.isNotEmpty()) { busy = t("Расшифровки: $n/${items.size}", "Transcripts: $n/${items.size}"); render() } }
                true
            }
        }, {
            busy = ""
            render()
            err(it)
        }) {
            busy = ""
            render()
            if (tr.size >= items.size) finish()
        }
    }

    private fun save(text: String, file: String, mime: String) {
        pending = text
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime)
                .putExtra(Intent.EXTRA_TITLE, file), REQ_SAVE)
        } catch (e: Exception) {
            // no file picker: hand the file to Share instead
            val f = ReportKit.shareFile(this, file)
            f.writeText(text)
            ReportKit.share(this, f, false, name, mime)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_SAVE) return
        val text = pending
        pending = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || text == null) return
        Lumen.async({
            contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } ?: error(t("Файл не открылся для записи", "The file cannot be opened for writing"))
        }, { e -> err(e) }) { toast(t("Файл сохранён", "File saved")) }
    }
}

/** YouTube subtitles of one video as plain text, in the track [PlaylistText.pick] chooses. */
internal object TranscriptFetch {
    /** Facts of a loaded video for its file: canonical link, title, channel, length, date, views, likes, description. */
    fun meta(info: StreamInfo, url: String): PlaylistText.Meta {
        val id = YtQuery.videoIdFromUrl(info.url) ?: YtQuery.videoIdFromUrl(url) ?: info.id
        val item = PlaylistText.Item("https://www.youtube.com/watch?v=$id", info.name.orEmpty(), info.uploaderName.orEmpty(), info.duration)
        val date = info.uploadDate?.instant?.toEpochMilli()?.let { Fmt.date(it) } ?: info.textualUploadDate.orEmpty()
        return PlaylistText.Meta(item, date, info.viewCount, info.likeCount, info.description?.content().orEmpty())
    }

    fun text(info: StreamInfo, want: String, stamps: Boolean): PlaylistText.Tr {
        val subs = info.subtitles.filter { it.format == MediaFormat.VTT }.ifEmpty { info.subtitles }
        val i = PlaylistText.pick(subs.map { PlaylistText.Track(it.languageTag.orEmpty(), it.isAutoGenerated) }, want)
        if (i < 0) return PlaylistText.Tr(missing = "no subtitles")
        val raw = NewPipe.getDownloader().get(subs[i].content).responseBody()
        val text = if (raw.trimStart().startsWith("WEBVTT")) Vtt.toText(raw, stamps) else raw.replace(Regex("<[^>]+>"), " ")
        return if (text.isBlank()) PlaylistText.Tr(missing = "empty subtitles") else PlaylistText.Tr(text, lang = subs[i].languageTag.orEmpty())
    }

    /** "auto" | ru | en | app (= the interface language). */
    fun want(pref: String): String = if (pref == "app") Settings.lang.takeIf { it.length == 2 } ?: "auto" else pref
}
