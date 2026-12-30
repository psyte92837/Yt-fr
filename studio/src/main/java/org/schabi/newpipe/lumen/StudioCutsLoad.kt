/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import java.io.File

/**
 * Lumen Studio has no YouTube: the clips and the Mix search are hidden. This keeps the API of the
 * Lumen file (app/…/lumen/StudioCutsLoad.kt) so the shared screens compile; every call explains itself.
 */
object StudioCutsLoad {
    private fun none(): Nothing = throw UnsupportedOperationException(
        t("В Lumen Studio нет загрузки с YouTube — возьмите видео с телефона.", "Lumen Studio does not load from YouTube — take a video from the phone."))

    class VideoBrief(val title: String, val data: String, val durationSec: Long, val frames: List<Pair<Long, android.graphics.Bitmap>>)

    fun videoBrief(url: String, say: (String) -> Unit): VideoBrief = none()

    fun dataSource(): com.google.android.exoplayer2.upstream.DataSource.Factory =
        com.google.android.exoplayer2.upstream.DefaultHttpDataSource.Factory()

    class Look(val stream: String, val frames: List<Pair<Long, android.graphics.Bitmap>>)

    fun look(url: String, want: Int = 10): Look = none()

    fun durationMs(url: String): Long = none()

    fun fetch(c: SClip, dir: File, maxHeight: Int, cancelled: () -> Boolean, progress: (String) -> Unit): SClip = none()

    fun sound(c: SClip, dir: File, cancelled: () -> Boolean): Pair<ShortArray, Int>? = none()
}

/** The search of shots needs YouTube: see app/…/lumen/StudioFootageLoad.kt. */
class FootageAsk(
    val says: List<String>, val lang: String, val wish: String, val clips: List<SClip>, val search: Boolean,
    val count: Int, val maxSec: Int, val minFit: Int, val noText: Boolean, val portrait: Boolean,
    @Suppress("unused") val searchLang: String = ""
)

class FootageFound(val clips: List<SClip>, val aims: List<SAim>, val by: String, val watched: Int, val errors: List<String>)

object StudioFootageLoad {
    fun find(a: FootageAsk, cancel: java.util.concurrent.atomic.AtomicBoolean, say: (String) -> Unit): FootageFound =
        throw UnsupportedOperationException(t("В Lumen Studio нет поиска YouTube", "Lumen Studio has no YouTube search"))
}

/** The Cuts are not in Lumen Studio: nothing of "🎬 Clips" is needed (app/…/lumen/ClipsKit.kt). */
object ClipsKit {
    val voiceOrder: List<String> get() = emptyList()
    val endingName: String get() = ""
    const val FULL = false
    /** Lumen Studio keeps the models of its settings. */
    fun textModels(): List<String> = emptyList()
    fun voiceModels(a: LumenBase, back: () -> Unit) {}
    fun templates(a: LumenBase, typed: () -> String, onPick: (String) -> Unit) {}
    fun voiceManner(a: LumenBase, c: Col, redo: () -> Unit) {
        c.spinner(t("Манера голоса", "Manner of the voice"), VoiceTone.ALL.map { it.id to VoiceTone.label(it, Settings.lang == "ru") }, VoiceTone.of(StudioPrefs.tone).id) {
            if (it != StudioPrefs.tone) { StudioPrefs.tone = it; redo() }
        }
        c.edit(t("Свои пожелания: паузу перед ценой, в конце с улыбкой", "Your own wishes: a pause before the price, a smile at the end"), StudioPrefs.geminiWish, multiline = true)
            .addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) { StudioPrefs.geminiWish = s?.toString().orEmpty().trim() }
            })
    }
    fun cut(says: List<String>, c: GeminiVoice.Chunk, pcm: ShortArray, rate: Int, spoken: List<String>, sync: VoiceSync.Synced?): List<Pair<ShortArray, List<SWord>>> = emptyList()
    fun <T : Any> limited(sec: Int, call: () -> T): T? = null
    fun setClip(ctx: android.content.Context, uri: android.net.Uri, name: String) {}
    fun ending(ctx: android.content.Context): ((File, (String) -> Unit) -> Pair<Long, Long>)? = null
    fun settings(a: LumenBase, pick: () -> Unit, back: () -> Unit) {}
}

/** Lumen Studio reads a news only through Gemini: the readers of pages are in the full app. */
internal object NewsPage {
    fun follow(link: String): String = link
    fun post(url: String): String? = null
    fun text(url: String, say: (String) -> Unit): String =
        error(t("Сайт не отдал текст новости. Скопируйте текст статьи и вставьте его вместо ссылки.", "The site did not give the text of the news. Copy the text of the article and paste it instead of the link."))
}
