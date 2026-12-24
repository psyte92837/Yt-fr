/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Test

class GeminiKeysStoreTest {
    private fun old(c: Char) = "AIza" + c.toString().repeat(35)
    private fun new(c: Char) = "AQ.Ab8" + c.toString().repeat(44)
    private val keys = listOf(old('a'), new('b'), old('c'), new('d'), old('e'))

    /** [KeyVault] cleans what it is given like a single key. */
    private fun vault(s: String) = KeyText.clean(s)

    @Test
    fun allKeysComeBackFromTheVault() {
        assertEquals(keys, GeminiKeys.parse(vault(GeminiKeys.pack(keys))))
        val many = ('a'..'z').map { old(it) }
        assertEquals(GeminiKeys.MAX, GeminiKeys.parse(vault(GeminiKeys.pack(many))).size)
    }

    @Test
    fun keysGluedByEarlierBuildsAreParted() {
        assertEquals(keys, GeminiKeys.parse(vault(keys.joinToString("\n"))))
        assertEquals(listOf(old('a')), GeminiKeys.parse(old('a')))
    }

    @Test
    fun aCopiedKeyIsTakenWithWhatCameAlong() {
        assertEquals(listOf(old('a'), new('b')), GeminiKeys.parse("Key 1:\u00A0${old('a')}\u200B\r\n\uFEFF\"${new('b')}\""))
    }
}
