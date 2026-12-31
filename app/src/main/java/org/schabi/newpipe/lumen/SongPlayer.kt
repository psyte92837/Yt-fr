/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.MergingMediaSource
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * A small player at the bottom of a list: the sound of a song or a Short with its picture, without leaving the screen.
 * [view] is the footer of the page and stays the same between redraws.
 */
class SongPlayer(private val a: LumenBase) {
    private class Streams(val video: String?, val audio: String?)

    private val found = HashMap<String, Streams>()
    private var player: ExoPlayer? = null
    private var no = 0
    /** Link of what is open; "" — nothing. */
    var url = ""
        private set
    private var loading = false
    /** Plays as soon as it is loaded. */
    private var want = false
    private var dragging = false

    private val surface = TextureView(a)
    private val frame = FrameLayout(a).apply {
        setBackgroundColor(0xFF000000.toInt())
        visibility = View.GONE
        addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        contentDescription = t("Пауза или продолжить", "Pause or go on")
        setOnClickListener { toggle() }
    }
    private val title = label(a, "", 14f, bold = true).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val state = text(a, "", 12f, color = Palette.MUTED).apply { isSingleLine = true }
    private val play = btn(a, "▶", style = BtnStyle.TONAL) { toggle() }
    private val seek = SeekBar(a).apply {
        max = 1000
        contentDescription = t("Перемотка", "Seek")
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) = Unit
            override fun onStartTrackingTouch(s: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(s: SeekBar) {
                dragging = false
                player?.let { p -> if (p.duration > 0) p.seekTo(p.duration * s.progress / 1000) }
            }
        })
    }
    private val tick = object : Runnable {
        override fun run() {
            val p = player ?: return
            show(p)
            view.postDelayed(this, 300)
        }
    }

    val view: LinearLayout = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        background = roundBg(Palette.CARD, 0f, a)
        setPadding(a.dp(12), a.dp(8), a.dp(4), a.dp(8))
        addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(260)).apply { bottomMargin = a.dp(6); marginEnd = a.dp(8) })
        addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(play)
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(state)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = a.dp(10) })
            addView(iconBtn(a, "✕", Palette.MUTED) { close() }.apply { contentDescription = t("Закрыть плеер", "Close the player") })
        })
        addView(seek)
    }

    private fun show(p: ExoPlayer) {
        play.text = if (p.playWhenReady && p.playbackState != Player.STATE_ENDED) "⏸" else "▶"
        if (p.duration <= 0) return
        state.text = Studio.clock(p.currentPosition) + " / " + Studio.clock(p.duration)
        if (!dragging) seek.progress = (p.currentPosition * 1000 / p.duration).toInt()
    }

    private fun streams(link: String): Streams {
        val i = StreamInfo.getInfo(ServiceList.YouTube, link)
        val sound = BiteLoad.pickAudio(i.audioStreams)?.content
        // one small file with the sound when there is one, else the picture and the sound apart
        val both = BiteLoad.pickMuxed(i.videoStreams)?.content
        return if (both != null) Streams(both, null).let { if (sound == null) it else Streams(both, sound) } else Streams(StudioCutsLoad.pickStream(i.videoOnlyStreams, 480)?.content?.let { "+$it" }, sound)
    }

    /** Opens [link]: the sound alone, or with the [picture]; [start] — plays at once, otherwise only gets ready. A second tap pauses. */
    fun open(link: String, name: String, picture: Boolean, start: Boolean = true) {
        if (link == url && (player != null || loading)) return if (loading) want = want || start else toggle()
        val my = ++no
        player?.release()
        player = null
        url = link
        loading = true
        want = start
        title.text = name
        state.text = t("Загрузка…", "Loading…")
        seek.progress = 0
        play.text = "▶"
        frame.visibility = if (picture) View.VISIBLE else View.GONE
        view.visibility = View.VISIBLE
        Lumen.async({ found[link] ?: streams(link) }, { e ->
            if (my == no) {
                loading = false
                L.e("player", "mini player: no streams for $link", e)
                state.text = YtBlock.message(e).take(160)
            }
        }) { s ->
            found[link] = s
            L.i("player", "mini player: $link picture=$picture video=${s.video != null} apart=${s.video?.startsWith("+") == true} audio=${s.audio != null}")
            if (my != no || a.isDestroyed) return@async
            loading = false
            fun part(u: String): MediaSource = ProgressiveMediaSource.Factory(StudioCutsLoad.dataSource()).createMediaSource(MediaItem.fromUri(u))
            val v = s.video
            val src = when {
                picture && v != null && v.startsWith("+") -> s.audio?.let { MergingMediaSource(part(v.drop(1)), part(it)) } ?: part(v.drop(1))
                picture && v != null -> part(v)
                s.audio != null -> part(s.audio)
                v != null && !v.startsWith("+") -> part(v)
                else -> null
            }
            if (src == null) {
                state.text = t("YouTube не отдал звук этого видео", "YouTube gives no sound for this video")
                return@async
            }
            val p = ExoPlayer.Builder(a).build()
            player = p
            if (picture) p.setVideoTextureView(surface)
            p.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(size: com.google.android.exoplayer2.video.VideoSize) {
                    val fw = frame.width
                    if (size.width <= 0 || size.height <= 0 || fw <= 0) return
                    val k = minOf(fw.toFloat() / size.width, frame.height.toFloat() / size.height)
                    surface.layoutParams = FrameLayout.LayoutParams((size.width * k).toInt(), (size.height * k).toInt(), Gravity.CENTER)
                }

                override fun onPlayerError(error: PlaybackException) {
                    found.remove(link)
                    L.e("player", "mini player: ${error.errorCodeName} $link picture=$picture", error)
                    state.text = t("Не играет: ", "Cannot play: ") + (error.message ?: error.errorCodeName)
                }
            })
            p.setMediaSource(src)
            p.prepare()
            p.playWhenReady = want
            if (!want) state.text = t("Нажмите ▶, чтобы послушать", "Tap ▶ to listen")
            view.removeCallbacks(tick)
            view.post(tick)
        }
    }

    private fun toggle() {
        val p = player
        if (p == null) {
            // a failed load is tried again
            val link = url
            if (loading) want = true
            if (link.isEmpty() || loading) return
            url = ""
            return open(link, title.text.toString(), frame.visibility == View.VISIBLE)
        }
        if (p.playerError != null) p.prepare()
        if (p.playbackState == Player.STATE_ENDED) {
            p.seekTo(0)
            p.playWhenReady = true
        } else p.playWhenReady = !p.playWhenReady
        show(p)
    }

    fun pause() {
        want = false
        player?.playWhenReady = false
    }

    fun close() {
        no++
        loading = false
        url = ""
        view.removeCallbacks(tick)
        player?.release()
        player = null
        view.visibility = View.GONE
    }
}
