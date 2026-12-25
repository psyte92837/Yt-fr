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
    val count: Int, val maxSec: Int, val minFit: Int, val noText: Boolean, val portrait: Boolean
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
    fun templates(a: LumenBase, typed: () -> String, onPick: (String) -> Unit) {}
    fun voiceManner(a: LumenBase, c: Col, redo: () -> Unit) {}
    fun cut(says: List<String>, c: GeminiVoice.Chunk, pcm: ShortArray, rate: Int, spoken: List<String>, sync: VoiceSync.Synced?): List<Pair<ShortArray, List<SWord>>> = emptyList()
    fun <T : Any> limited(sec: Int, call: () -> T): T? = null
    fun setClip(ctx: android.content.Context, uri: android.net.Uri, name: String) {}
    fun ending(ctx: android.content.Context): ((File, (String) -> Unit) -> Pair<Long, Long>)? = null
    fun settings(a: LumenBase, pick: () -> Unit, back: () -> Unit) {}
}
