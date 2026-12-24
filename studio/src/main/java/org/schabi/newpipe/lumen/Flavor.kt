/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/** Lumen Studio build: Studio and editor only, without NewPipe and YouTube (see app/…/lumen/Flavor.kt). */
object Flavor {
    const val STUDIO = true

    /** An answer of the AI: the function, the model that was wanted and the one that answered. */
    fun answered(task: String, wanted: String, used: String) = Unit
}
