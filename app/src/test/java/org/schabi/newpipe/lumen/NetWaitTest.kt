/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketException
import java.util.concurrent.CancellationException

class NetWaitTest {
    private val lost = SocketException("Socket is closed")

    @Test
    fun tellsALostConnectionFromARefusal() {
        assertTrue(NetWait.isDrop(lost))
        assertTrue(NetWait.isDrop(RuntimeException("Could not get the page", IOException("x", lost))))
        assertTrue(NetWait.isDrop(java.net.UnknownHostException("www.youtube.com")))
        assertTrue(NetWait.isDrop(IOException("stream was reset: CANCEL")))
        assertFalse(NetWait.isDrop(IOException("HTTP 403")))
        assertFalse(NetWait.isDrop(IllegalStateException("timeout of the codec")))
        assertFalse(NetWait.isDrop(java.net.SocketException("x").initCause(java.security.cert.CertificateException("bad"))))
        assertFalse(NetWait.isDrop(null))
    }

    @Test
    fun waitsForTheNetworkAndGoesOn() {
        var ms = 0L
        val said = ArrayList<String>()
        val p = NetWait.Patience({ false }, { said += it }, { ms >= 10 * 60_000 }, { ms += it }, {})
        assertTrue(p.again(lost))
        assertTrue(ms in 10 * 60_000L..11 * 60_000L)
        assertEquals(1, said.distinct().size)
    }

    @Test
    fun givesUpInTheEnd() {
        var ms = 0L
        assertFalse(NetWait.Patience({ false }, {}, { false }, { ms += it }, {}).again(lost))
        assertEquals(NetWait.OFFLINE_MS, ms)
        val p = NetWait.Patience({ false }, {}, { true }, {}, {})
        repeat(NetWait.WAITS.size) { assertTrue(p.again(lost)) }
        assertFalse(p.again(lost))
        p.moved()
        assertTrue(p.again(lost))
        assertFalse(p.again(IOException("HTTP 403")))
    }

    @Test
    fun stopsAtOnceWhenCancelled() {
        var n = 0
        val p = NetWait.Patience({ n > 3 }, {}, { false }, { n++ }, {})
        assertThrows(CancellationException::class.java) { p.again(lost) }
    }
}
