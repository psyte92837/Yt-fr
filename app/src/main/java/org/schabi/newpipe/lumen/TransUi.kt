/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.video.VideoSize
import java.io.File

/** Shared pieces of the screens of "Translations". */
object TransUi {
    fun thumb(vid: String) = if (vid.isEmpty()) "" else "https://i.ytimg.com/vi/$vid/mqdefault.jpg"

    fun copy(a: LumenBase, s: String) {
        a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("lumen", s))
        a.toast(t("Скопировано", "Copied"))
    }

    fun pasted(a: LumenBase): String = a.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(a)?.toString().orEmpty()

    /** [s] with the beginnings of words that fit [words] marked. */
    fun marked(s: String, words: List<String>): CharSequence {
        if (words.isEmpty()) return s
        val out = SpannableString(s)
        for (m in Regex("""[\p{L}\p{N}]+""").findAll(s)) {
            val w = words.filter { m.value.startsWith(it, ignoreCase = true) }.maxByOrNull { it.length } ?: continue
            out.setSpan(StyleSpan(android.graphics.Typeface.BOLD), m.range.first, m.range.first + w.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(ForegroundColorSpan(Palette.ACCENT), m.range.first, m.range.first + w.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    fun uri(w: TransDb.Work): Uri = if (w.uri.startsWith("content:")) Uri.parse(w.uri) else Uri.fromFile(File(w.uri))
}

/** One line of a [RowList]; [checked] null — without a check mark. */
class RowItem(val id: Long, val title: CharSequence, val sub: String = "", val thumb: String = "", val checked: Boolean? = null)

/** A long list of uniform rows, shown smoothly with thousands of them. */
class RowList(private val ctx: Context, private val onCheck: (Long, Boolean) -> Unit = { _, _ -> }, private val onClick: (Long) -> Unit) {
    private var items: List<RowItem> = emptyList()

    private class Holder(val row: LinearLayout, val box: CheckBox, val img: ImageView, val title: TextView, val sub: TextView) : RecyclerView.ViewHolder(row)

    private val adapter = object : RecyclerView.Adapter<Holder>() {
        init { setHasStableIds(true) }
        override fun getItemId(position: Int) = items[position].id
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val box = CheckBox(ctx).apply {
                buttonTintList = android.content.res.ColorStateList.valueOf(Palette.ACCENT)
                minimumWidth = ctx.dp(48)
                minimumHeight = ctx.dp(48)
            }
            val img = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = roundBg(Palette.ACCENT_SOFT, 8f, ctx)
                clipToOutline = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val title = text(ctx, "", 15f).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END }
            val sub = text(ctx, "", 13f, color = Palette.MUTED).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = ctx.dp(60)
                setPadding(ctx.dp(8), ctx.dp(6), ctx.dp(16), ctx.dp(6))
                background = ripple(ctx, roundBg(0x00000000, 0f, ctx), Palette.ON_SURFACE)
                addView(box, LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)))
                addView(img, LinearLayout.LayoutParams(ctx.dp(80), ctx.dp(45)).apply { marginEnd = ctx.dp(12) })
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(title)
                    addView(sub)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            return Holder(row, box, img, title, sub)
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val it = items[position]
            h.title.text = it.title
            h.sub.text = it.sub
            h.sub.visibility = if (it.sub.isEmpty()) View.GONE else View.VISIBLE
            h.img.visibility = if (it.thumb.isEmpty()) View.GONE else View.VISIBLE
            Thumbs.load(h.img, it.thumb)
            h.box.setOnCheckedChangeListener(null)
            h.box.visibility = if (it.checked == null) View.GONE else View.VISIBLE
            h.row.setPadding(ctx.dp(if (it.checked == null) 16 else 8), ctx.dp(6), ctx.dp(16), ctx.dp(6))
            h.box.isChecked = it.checked == true
            h.box.contentDescription = it.title
            h.box.setOnCheckedChangeListener { _, on -> onCheck(it.id, on) }
            h.row.setOnClickListener { _ -> onClick(it.id) }
        }
    }

    val view: RecyclerView = RecyclerView(ctx).apply {
        layoutManager = LinearLayoutManager(ctx)
        adapter = this@RowList.adapter
        itemAnimator = null
        setHasFixedSize(true)
    }

    fun show(l: List<RowItem>) {
        items = l
        adapter.notifyDataSetChanged()
    }

    fun scrollTo(position: Int) = (view.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(position, view.height / 3)
}

/** Mixes the "pair" of [TransStems] (original left, voice right) while it plays, with the same rules as the finished file. */
class PairMixer : com.google.android.exoplayer2.audio.BaseAudioProcessor() {
    /** The next file is such a pair; set before the player opens it. */
    @Volatile var on = false
    @Volatile private var set = Triple(0.2f, 1.5f, true)
    private var mixer: Dub.Mixer? = null
    private var x = FloatArray(0)
    private var y = FloatArray(0)
    private var z = FloatArray(0)

    fun volumes(e: TEdit) {
        set = Triple(e.under / 100f, e.gain / 100f, e.duck)
    }

    override fun onConfigure(f: com.google.android.exoplayer2.audio.AudioProcessor.AudioFormat): com.google.android.exoplayer2.audio.AudioProcessor.AudioFormat =
        if (on && f.channelCount == 2 && f.encoding == com.google.android.exoplayer2.C.ENCODING_PCM_16BIT) f else com.google.android.exoplayer2.audio.AudioProcessor.AudioFormat.NOT_SET

    override fun onFlush() {
        mixer = null
    }

    override fun queueInput(b: java.nio.ByteBuffer) {
        val n = b.remaining() / 4
        if (n == 0) return
        if (x.size < n * 2) { x = FloatArray(n * 2); y = FloatArray(n * 2); z = FloatArray(n * 2) }
        for (i in 0 until n) {
            val l = b.short / 32768f
            val r = b.short / 32768f
            x[2 * i] = l
            x[2 * i + 1] = l
            y[2 * i] = r
            y[2 * i + 1] = r
        }
        val (under, gain, duck) = set
        val m = mixer ?: Dub.Mixer(inputAudioFormat.sampleRate, under, gain, duck).also { mixer = it }
        m.under = under
        m.gain = gain
        m.duck = duck
        m.mix(x, y, z, n)
        val out = replaceOutputBuffer(n * 4)
        for (i in 0 until n * 2) out.putShort((z[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        out.flip()
    }
}

/**
 * A small player of a file: picture (with an overlay that draws over it), play button and a bar of time. [release] must
 * be called when it is not needed.
 */
class TransPlayer(private val ctx: Context, heightDp: Int = 220) {
    private val mixer = PairMixer()
    private val exo: ExoPlayer = ExoPlayer.Builder(ctx, object : com.google.android.exoplayer2.DefaultRenderersFactory(ctx) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean, enableOffload: Boolean): com.google.android.exoplayer2.audio.AudioSink =
            com.google.android.exoplayer2.audio.DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(mixer)).build()
    }).build()
    private val surface = TextureView(ctx)
    private var released = false
    private var dragging = false
    private var drawer: ((Canvas, Int, Int, Long) -> Unit)? = null

    private val over = object : View(ctx) {
        override fun onDraw(canvas: Canvas) {
            if (width > 0 && height > 0) drawer?.invoke(canvas, width, height, positionMs)
        }
    }
    private val frame = FrameLayout(ctx).apply {
        setBackgroundColor(0xFF000000.toInt())
        addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        addView(over, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        contentDescription = t("Видео: пауза и воспроизведение", "Video: play and pause")
        setOnClickListener { toggle() }
    }
    private val play = btn(ctx, "▶", style = BtnStyle.TEXT) { toggle() }
    private val time = text(ctx, "0:00", 13f, color = Palette.MUTED)
    private val bar = SeekBar(ctx).apply {
        contentDescription = t("Место в видео", "Place in the video")
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { if (user) seek(p.toLong()) }
            override fun onStartTrackingTouch(s: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(s: SeekBar) { dragging = false }
        })
    }

    val view = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(frame, LinearLayout.LayoutParams(-1, ctx.dp(heightDp)))
        addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(play, LinearLayout.LayoutParams(ctx.dp(64), ctx.dp(48)))
            addView(bar, LinearLayout.LayoutParams(0, ctx.dp(48), 1f))
            addView(time, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dp(12) })
        })
    }

    /** Called about ten times a second while the player lives. */
    var onTick: (Long) -> Unit = {}

    private val tick = object : Runnable {
        override fun run() {
            if (released) return
            refresh()
            view.postDelayed(this, if (exo.isPlaying) 60 else 250)
        }
    }

    val positionMs: Long get() = if (released) 0 else exo.currentPosition

    init {
        exo.setVideoTextureView(surface)
        exo.setAudioAttributes(com.google.android.exoplayer2.audio.AudioAttributes.Builder().setUsage(com.google.android.exoplayer2.C.USAGE_MEDIA)
            .setContentType(com.google.android.exoplayer2.C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        exo.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) = fit(size)

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                play.text = if (isPlaying) "⏸" else "▶"
                play.contentDescription = if (isPlaying) t("Пауза", "Pause") else t("Играть", "Play")
            }

            override fun onPlayerError(error: PlaybackException) {
                time.text = t("Не играет", "Cannot play")
                L.w("trans", "player: ${error.errorCodeName} ${error.message}")
            }
        })
        // the size may be known before the first layout, and the screen may turn
        frame.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol && !released) frame.post { if (!released) fit(exo.videoSize) } }
        view.post(tick)
    }

    private fun fit(size: VideoSize) {
        val fw = frame.width
        val fh = frame.height
        if (size.width <= 0 || size.height <= 0 || fw <= 0 || fh <= 0) return
        val vh = size.height / size.pixelWidthHeightRatio.coerceAtLeast(0.1f)
        val k = minOf(fw.toFloat() / size.width, fh / vh)
        for (v in listOfNotNull(surface, over, layer)) v.layoutParams = FrameLayout.LayoutParams((size.width * k).toInt(), (vh * k).toInt(), Gravity.CENTER)
    }

    /**
     * [pair] — separate sounds to play instead of the sound of the file, see [volumes]; [picture] false — they alone.
     * [other] — a file whose sound is played when there is no pair.
     */
    fun open(uri: Uri, start: Boolean = false, pair: File? = null, picture: Boolean = true, atMs: Long = 0, other: Uri? = null) {
        mixer.on = pair != null
        if (pair == null && other == null) exo.setMediaItem(MediaItem.fromUri(uri), atMs)
        else {
            val f = com.google.android.exoplayer2.source.ProgressiveMediaSource.Factory(com.google.android.exoplayer2.upstream.DefaultDataSource.Factory(ctx))
            val sound = if (pair != null) f.createMediaSource(MediaItem.fromUri(Uri.fromFile(pair)))
                else com.google.android.exoplayer2.source.FilteringMediaSource(f.createMediaSource(MediaItem.fromUri(other!!)), com.google.android.exoplayer2.C.TRACK_TYPE_AUDIO)
            exo.setMediaSource(if (!picture) sound else com.google.android.exoplayer2.source.MergingMediaSource(
                com.google.android.exoplayer2.source.FilteringMediaSource(f.createMediaSource(MediaItem.fromUri(uri)), com.google.android.exoplayer2.C.TRACK_TYPE_VIDEO), sound), atMs)
        }
        exo.prepare()
        exo.playWhenReady = start
    }

    fun draw(f: (Canvas, Int, Int, Long) -> Unit) {
        drawer = f
        over.invalidate()
    }

    fun redraw() = over.invalidate()

    fun volumes(e: TEdit) = mixer.volumes(e)

    private var small: android.graphics.Bitmap? = null

    /** The picture shown now, small and reused: for the blur drawn over it. Null while there is none. */
    fun still(): android.graphics.Bitmap? {
        if (released || !surface.isAvailable || surface.width <= 0 || surface.height <= 0) return null
        val w = minOf(360, surface.width)
        val h = maxOf(2, w * surface.height / surface.width)
        val b = small?.takeIf { it.width == w && it.height == h } ?: android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).also { small = it }
        return surface.getBitmap(b)
    }

    /** The picture shown now in its full size on the screen. */
    fun shot(): android.graphics.Bitmap? = if (released || !surface.isAvailable || surface.width <= 0 || surface.height <= 0) null else surface.bitmap

    private var layer: View? = null

    /** Puts [v] over the picture, under what [draw] draws; null takes it away. */
    fun layer(v: View?) {
        layer?.let { frame.removeView(it) }
        layer = v
        if (v != null) frame.addView(v, 1, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        if (!released) fit(exo.videoSize)
    }

    fun seek(ms: Long) {
        if (released) return
        exo.seekTo(ms.coerceAtLeast(0))
        refresh()
    }

    fun play() { if (!released) exo.play() }
    fun pause() { if (!released) exo.pause() }

    private fun toggle() {
        if (released) return
        if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0)
        if (exo.isPlaying) exo.pause() else exo.play()
    }

    private fun refresh() {
        val dur = exo.duration.coerceAtLeast(0)
        if (!dragging) {
            bar.max = dur.toInt()
            bar.progress = exo.currentPosition.toInt()
        }
        if (exo.playerError == null) time.text = StudioCuts.stamp(exo.currentPosition / 1000 * 1000) + " / " + StudioCuts.stamp(dur / 1000 * 1000)
        if (drawer != null) over.invalidate()
        onTick(exo.currentPosition)
    }

    fun release() {
        if (released) return
        released = true
        view.removeCallbacks(tick)
        exo.release()
    }
}
