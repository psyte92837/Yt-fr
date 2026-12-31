/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The new design: symbols that are asked for exist, labels lose only their leading emoji, the colours can be read. */
class FreshDesignTest {
    private val sources = File("src/main/java/org/schabi/newpipe/lumen").listFiles { f -> f.name.endsWith(".kt") }!!.toList()

    @Test
    fun everySymbolNamedInTheCodeExists() {
        val calls = Regex("""(?:\.item|\b(?:note|Tile|symBtn|symBadge|SymDrawable|Trail\.Action))\((?:(?:ctx|this|context|act|this@\w+), )?"([a-z][a-z0-9_]+)"""")
        val lists = Regex("""val icons = listOf\(([^)]*)\)""")
        var seen = 0
        for (f in sources) {
            val src = f.readText()
            val names = calls.findAll(src).map { it.groupValues[1] } +
                (if (f.name == "SettingsActivity.kt") lists.findAll(src).flatMap { Regex("\"(\\w+)\"").findAll(it.groupValues[1]).map { m -> m.groupValues[1] } } else emptySequence())
            for (n in names) if (n !in setOf("system", "light", "dark")) {
                seen++
                assertNotNull("${f.name}: no symbol \"$n\" in Sym.kt", Sym.path(n))
            }
        }
        assertTrue("the code names symbols: $seen", seen > 30)
    }

    @Test
    fun everyEmojiMapsToAnExistingSymbol() {
        Sym.EMOJI.forEach { (e, n) -> assertNotNull("$e → $n", Sym.path(n)) }
    }

    @Test
    fun textIsReadableInBothThemes() {
        for (s in listOf(Fresh.LIGHT, Fresh.DARK)) for ((name, fg, bg) in listOf(
            Triple("ink", s.ink, s.bg), Triple("ink on box", s.ink, s.box), Triple("muted", s.muted, s.bg), Triple("muted on box", s.muted, s.box),
            Triple("primary", s.primary, s.bg), Triple("onPrimary", s.onPrimary, s.primary), Triple("onSoft", s.onSoft, s.soft), Triple("bad", s.bad, s.bg)
        )) assertTrue("$name ${contrast(fg, bg)}", contrast(fg, bg) >= 4.5)
        for (night in listOf(false, true)) for (i in 0 until 6) Fresh.tileColors(i, night).let { (bg, fg) -> assertTrue("tile $i $night", contrast(fg, bg) >= 4.5) }
    }

    private fun contrast(a: Int, b: Int): Double {
        fun lum(c: Int) = listOf(16 to 0.2126, 8 to 0.7152, 0 to 0.0722).sumOf { (sh, k) ->
            val v = (c shr sh and 0xFF) / 255.0
            k * if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        val (x, y) = lum(a) to lum(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    @Test
    fun classicIsTheOldLookAndNewIsTheDefault() {
        assertEquals("new", Fresh.NEW)
        assertEquals("classic", Fresh.CLASSIC)
        assertTrue("the choice is in the settings of both apps", listOf(File("src/main/java/org/schabi/newpipe/lumen/SettingsActivity.kt"),
            File("../studio/src/main/java/org/schabi/newpipe/lumen/SettingsActivity.kt")).all { it.readText().contains("Fresh.CLASSIC to t(\"Прежний\"") })
    }
}
