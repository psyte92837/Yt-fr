/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import java.io.File

/** Subtitles in the styles of the Studio: blocks for a preview and a video with them drawn in. */
object TransBurn {
    /** [p] with [subs] as captions in style [style] at height [y]. */
    fun blocks(p: EProject, subs: List<TSub>, style: String, y: Float): List<EBlock> {
        val words = TransSubs.words(subs)
        val rest = p.blocks.filterNot { EditCaptions.isSub(it) }
        if (words.isEmpty()) return rest
        val st = TextStyles.of(style) ?: TextStyles.of("pod_clean")!!
        val (fw, fh) = EditCanvas.frame(p.w, p.h, p.ratio)
        return EditCaptions.withSubs(rest, words, st.words, st.look, y.coerceIn(0.1f, 0.92f), st.anim, fw, fh, p.durMs, st.motion, Remake.fontFor(subs.joinToString(" ") { it.text }, style))
    }

    /** Draws [subs] over [src] into [out]; the size of the picture is kept. Worker thread. */
    fun file(ctx: Context, src: File, subs: List<TSub>, style: String, y: Float, out: File, cancelled: () -> Boolean, progress: (String) -> Unit) {
        val p = StudioEditStore.create(ctx, src, TransSubs.words(subs))
        try {
            render(ctx, p.copy(blocks = blocks(p, subs, style, y)), out, cancelled, progress)
        } finally {
            StudioEditStore.delete(ctx, p.id)
        }
    }

    fun render(ctx: Context, p: EProject, out: File, cancelled: () -> Boolean, progress: (String) -> Unit) =
        StudioEditRender.render(p, StudioEditStore.dir(ctx, p.id), StudioEditStore.words(ctx, p.id), StudioPrefs.accent, StudioEditStore.styleDir(ctx), out, maxOf(p.w, p.h), cancelled, progress)
}
