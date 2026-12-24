/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortsSearchTest {
    @Test
    fun cardsOfShortsAreFoundAnywhere() {
        val o = JsonParser.`object`().from("""{"contents":[
            {"gridShelfViewModel":{"contents":[
              {"shortsLockupViewModel":{"entityId":"shorts-shelf-item-aaaaaaaaaaa","onTap":{"innertubeCommand":{"reelWatchEndpoint":{"videoId":"aaaaaaaaaaa"}}},
                "overlayMetadata":{"primaryText":{"content":"Ferrari"},"secondaryText":{"content":"1.2M views"}}}},
              {"shortsLockupViewModel":{"entityId":"shorts-shelf-item-bbbbbbbbbbb","accessibilityText":"Drift"}}]}},
            {"reelShelfRenderer":{"items":[{"reelItemRenderer":{"videoId":"ccccccccccc","headline":{"simpleText":"Audi"},"viewCountText":{"simpleText":"15 тыс. просмотров"}}}]}},
            {"videoRenderer":{"videoId":"ddddddddddd","title":{"runs":[{"text":"Long"}]},"navigationEndpoint":{"watchEndpoint":{}}}},
            {"videoRenderer":{"videoId":"eeeeeeeeeee","title":{"runs":[{"text":"Sho"},{"text":"rt"}]},"navigationEndpoint":{"reelWatchEndpoint":{}}}},
            {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"NEXT"}}}}]}""")
        val l = ShortsCards.cards(o)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc", "eeeeeeeeeee"), l.map { it.id })
        assertEquals(listOf("Ferrari", "Drift", "Audi", "Short"), l.map { it.title })
        assertEquals(listOf(1_200_000L, -1L, 15_000L, -1L), l.map { it.views })
        assertEquals("NEXT", ShortsCards.next(o))
        assertNull(ShortsCards.next(JsonParser.`object`().from("{}")))
        assertEquals(2, ShortsCards.kinds(o)["videoRenderer"])
    }

    @Test
    fun viewsAreRead() {
        assertEquals(1_200_000L, ShortsCards.views("1,2 млн просмотров"))
        assertEquals(12_345L, ShortsCards.views("12 345 views"))
        assertEquals(12_345L, ShortsCards.views("12,345 views"))
        assertEquals(3_000_000_000L, ShortsCards.views("3B views"))
        assertEquals(-1L, ShortsCards.views("No views"))
    }
}
