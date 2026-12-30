/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Mono 16-bit sound as WAV: the one place that writes it, for every section. */
object PcmWav {
    fun bytes(pcm: ShortArray, rate: Int): ByteArray {
        val b = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(pcm)
        return Studio.wavHeader(pcm.size * 2, rate) + b.array()
    }

    fun write(f: File, pcm: ShortArray, rate: Int) {
        f.parentFile?.mkdirs()
        val b = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(pcm)
        f.outputStream().use {
            it.write(Studio.wavHeader(pcm.size * 2, rate))
            it.write(b.array())
        }
    }

    /** The sound resampled to [to] as an AI takes it: a WAV file in base64. */
    fun base64(pcm: ShortArray, rate: Int, to: Int = 16_000): String =
        android.util.Base64.encodeToString(bytes(Studio.resample(pcm, rate, to), to), android.util.Base64.NO_WRAP)
}

/** Puts a finished [tmp] in place of this file: nobody ever sees a half-written one. */
fun File.takeOver(tmp: File) {
    if (!tmp.renameTo(this)) {
        tmp.copyTo(this, overwrite = true)
        tmp.delete()
    }
}

/** Writes [text] through a temporary file next to this one. */
fun File.writeWhole(text: String) {
    parentFile?.mkdirs()
    val tmp = File(parentFile, "$name.tmp")
    tmp.writeText(text)
    takeOver(tmp)
}
