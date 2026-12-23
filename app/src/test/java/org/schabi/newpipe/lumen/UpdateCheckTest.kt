/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckTest {
    @Test
    fun theNewestLumenApkOfTheReleaseIsFound() {
        val rel = """{"target_commitish":"38c9f95a7130","assets":[
            {"name":"lumen-studio-debug-481.apk","browser_download_url":"https://g/s481","size":1},
            {"name":"lumen-debug-479.apk","browser_download_url":"https://g/a479","size":2},
            {"name":"lumen-debug-481.apk","browser_download_url":"https://g/a481","size":54058249},
            {"name":"lumen-lens-debug-127.apk","browser_download_url":"https://g/l","size":3}]}"""
        assertEquals(Triple(481, "https://g/a481", 54058249L), UpdateLogic.latestApk(rel))
        assertEquals("38c9f95a7130", UpdateLogic.releaseCommit(rel))
        assertNull(UpdateLogic.latestApk("""{"assets":[]}"""))
        assertNull(UpdateLogic.latestApk("not json"))
    }

    @Test
    fun whatIsNewComesFromTheCompare() {
        val cmp = """{"commits":[{"commit":{"message":"Lumen clips: batches\n\nbody"}},{"commit":{"message":"Merge pull request #4"}},
            {"commit":{"message":"Update code graph [skip ci]"}},{"commit":{"message":"Lumen: check for updates"}}]}"""
        assertEquals(listOf("Lumen: check for updates", "Lumen clips: batches"), UpdateLogic.compareSubjects(cmp))
        assertNull(UpdateLogic.compareSubjects("{}"))
    }
}
