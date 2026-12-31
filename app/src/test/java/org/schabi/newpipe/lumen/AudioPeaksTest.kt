/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioPeaksTest {
    @Test
    fun theHighestPeakOfARangeInAnyOrder() {
        val p = Peaks(byteArrayOf(10, 0xFF.toByte(), 20, 30))
        val k = AudioStore.PEAK.toLong()
        assertEquals(1f, p.max(0, 3 * k), 0f)
        assertEquals(1f, p.max(3 * k, 0), 0f)
        assertEquals(30 / 255f, p.max(2 * k, 100 * k), 1e-6f)
        assertEquals(0f, Peaks(ByteArray(0)).max(0, k), 0f)
    }
}
