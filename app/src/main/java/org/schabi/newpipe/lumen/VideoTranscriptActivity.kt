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
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * "📝 Transcript of a video" (from Share): one file with the title, link, channel, length, date, views,
 * the transcript with or without timecodes and the description — saved, shared to another app or copied.
 */
class VideoTranscriptActivity : LumenBase() {
    companion object {
        private const val REQ_SAVE = 7471
        const val SAVE = "save"
        const val SHARE = "share"

        fun open(ctx: Context, url: String, action: String = "") = ctx.startActivity(Intent(ctx, VideoTranscriptActivity::class.java)
            .putExtra("url", url).putExtra("action", action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private var url = ""
    private var meta: PlaylistText.Meta? = null
    private var tr: PlaylistText.Tr? = null
    private var busy = ""
    private var error = ""
    private var pending: String? = null
    private var afterLoad = ""

    private val subLang get() = Lumen.prefs.getString("pl_sub_lang", "auto").orEmpty()
    private val timecodes get() = Lumen.prefs.getBoolean("vt_timecodes", true)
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
        val m = meta
        val r = tr
        if (m != null && r != null) {
            c.card {
                add(text(ctx, m.item.title.ifBlank { url }, Type.TITLE_M, bold = true), 0)
                muted(listOf(m.item.channel, m.item.durSec.takeIf { it > 0 }?.let { PlaylistText.clock(it) }.orEmpty(), m.date)
                    .filter { it.isNotBlank() }.joinToString(" · "))
                if (r.text.isBlank()) muted(t("Расшифровки нет: ", "No transcript: ") + r.missing)
                else muted(t("Расшифровка: ${r.text.length} симв., субтитры ${r.lang}", "Transcript: ${r.text.length} chars, subtitles ${r.lang}"))
                row(
                    btn(ctx, t("💾 Сохранить файл", "💾 Save the file"), style = BtnStyle.FILLED) { save() },
                    btn(ctx, t("↗ Поделиться файлом", "↗ Share the file"), style = BtnStyle.TONAL) { share() }
                )
                row(
                    btn(ctx, t("⧉ Копировать текст", "⧉ Copy the text"), style = BtnStyle.TEXT) { copy() },
                    btn(ctx, t("📋 Показать", "📋 Show"), style = BtnStyle.TEXT) { showText(m.item.title, fileText()) }
                )
            }
            c.card {
                add(text(ctx, t("Настройки файла", "File settings"), Type.TITLE_M, bold = true), 0)
                add(choiceChips(ctx, listOf("auto" to t("Язык видео", "Video's language"), "ru" to "RU", "en" to "EN", "app" to t("Язык приложения", "App language")),
                    subLang) { Lumen.prefs.edit().putString("pl_sub_lang", it).apply(); load() }, 4)
                add(choiceChips(ctx, listOf(true to t("С таймкодами", "With timecodes"), false to t("Без таймкодов", "No timecodes")), timecodes) {
                    Lumen.prefs.edit().putBoolean("vt_timecodes", it).apply(); load()
                }, 4)
                add(choiceChips(ctx, listOf(false to "TXT", true to "Markdown"), md) { Lumen.prefs.edit().putBoolean("pl_md", it).apply(); render() }, 4)
            }
            if (r.text.isNotBlank()) c.card {
                add(text(ctx, t("Расшифровка", "Transcript"), Type.TITLE_M, bold = true), 0)
                add(text(ctx, r.text.take(20_000), 13f).apply { setTextIsSelectable(true) }, 4)
            }
        }
        page(t("📝 Расшифровка видео", "📝 Video transcript"), c.root, keepScroll = true)
    }

    private fun load() {
        if (busy.isNotEmpty()) return
        error = ""
        busy = t("Загружаю видео и субтитры…", "Loading the video and subtitles…")
        render()
        val want = TranscriptFetch.want(subLang)
        val stamps = timecodes
        bgTask(t("Расшифровка видео", "Video transcript"), {
            val info = StreamInfo.getInfo(ServiceList.YouTube, url)
            val id = YtQuery.videoIdFromUrl(info.url) ?: YtQuery.videoIdFromUrl(url) ?: info.id
            val item = PlaylistText.Item("https://www.youtube.com/watch?v=$id", info.name.orEmpty(), info.uploaderName.orEmpty(), info.duration)
            val date = info.uploadDate?.instant?.toEpochMilli()?.let { Fmt.date(it) } ?: info.textualUploadDate.orEmpty()
            val m = PlaylistText.Meta(item, date, info.viewCount, info.likeCount, info.description?.content().orEmpty())
            m to runCatching { TranscriptFetch.text(info, want, stamps) }.getOrElse { PlaylistText.Tr(missing = YtBlock.message(it).take(160)) }
        }, {
            busy = ""
            error = YtBlock.message(it)
            render()
        }) { (m, r) ->
            busy = ""
            meta = m
            tr = r
            render()
            val a = afterLoad
            afterLoad = ""
            when (a) {
                SAVE -> save()
                SHARE -> share()
            }
        }
    }

    private fun fileText(): String = meta?.let { PlaylistText.video(it, tr ?: PlaylistText.Tr(), md) }.orEmpty()
    private fun fileName() = PlaylistText.fileName(meta?.item?.title.orEmpty(), "transcript", if (md) "md" else "txt")

    private fun copy() {
        runCatching { getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Lumen", fileText())) }
        toast(t("Скопировано", "Copied"))
    }

    private fun share() {
        try {
            val f = ReportKit.shareFile(this, fileName())
            f.writeText(fileText())
            // text/plain: more apps accept it than text/markdown
            ReportKit.share(this, f, false, meta?.item?.title?.ifBlank { null } ?: "Lumen", "text/plain")
        } catch (e: Exception) {
            err(e)
        }
    }

    private fun save() {
        pending = fileText()
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(if (md) "text/markdown" else "text/plain").putExtra(Intent.EXTRA_TITLE, fileName()), REQ_SAVE)
        } catch (e: Exception) {
            share()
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
