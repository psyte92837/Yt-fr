/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/** The song of somebody's Short: its name to look for it in the YouTube app and a link to it. */
class SourceSong(val name: String, val url: String) {
    companion object {
        /** From the answer of [ShortsWeb.reel]: the header of the "sound" panel. The panel of an own sound leads to the video itself. */
        fun from(answer: Any?, own: String): SourceSong? {
            val panels = (answer as? Map<*, *>)?.get("engagementPanels") as? List<*> ?: return null
            for (p in panels) {
                val head = at(p, "engagementPanelSectionListRenderer", "content", "richGridRenderer", "header", "pageHeaderViewModel") ?: continue
                val title = at(head, "title", "dynamicTextViewModel") ?: continue
                val name = (at(title, "text", "content") as? String)?.trim().orEmpty()
                val id = at(title, "rendererContext", "commandContext", "onTap", "innertubeCommand", "watchEndpoint", "videoId") as? String
                if (name.isEmpty() || id == null || id == own) continue
                val artist = (at(head, "metadata", "contentMetadataViewModel", "metadataRows", 0, "metadataParts", 0, "avatarStack", "avatarStackViewModel", "text", "content") as? String)
                    ?.removeSuffix(" - Topic")?.trim().orEmpty()
                // "Artist - Song" of an official video needs no name of its channel
                return SourceSong(if (artist.isEmpty() || name.contains(artist, true) || name.contains(" - ")) name else "$name — $artist", "https://www.youtube.com/watch?v=$id")
            }
            return null
        }

        private fun at(o: Any?, vararg path: Any): Any? = path.fold(o) { x, k -> if (k is Int) (x as? List<*>)?.getOrNull(k) else (x as? Map<*, *>)?.get(k) }

        private val LOGGED = Regex("""music: (.+) · \d+% · \d+ ms""")

        /** The music last put into a video, by its log: videos made before its name was kept. */
        fun logged(log: String): String = LOGGED.findAll(log).lastOrNull()?.groupValues?.get(1)?.trim().orEmpty()
    }
}
