package com.mochyy.mochymusic.module

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shared matcher every source module asks whether a catalog song is the one playing. It is
 * scored on title, artist and length, so a 30-second preview of a full song must not pass.
 */
class TrackMatcherTest {

    private val fullSong = TrackQuery("Blank Space", listOf("Taylor Swift"), durationMs = 231_000)

    private fun song(id: String, title: String, artist: String, durationMs: Long?) =
        CatalogTrack(id = id, title = title, artist = artist, durationMs = durationMs)

    @Test
    fun `a thirty second preview never matches a song it is only a clip of`() {
        val preview = song("1", "Blank Space", "Taylor Swift", 30_000)

        assertEquals(0f, TrackMatcher.score(fullSong, preview))
        assertTrue(TrackMatcher.ranked(fullSong, listOf(preview)).isEmpty())
    }

    @Test
    fun `the whole song matches`() {
        assertTrue(TrackMatcher.score(fullSong, song("2", "Blank Space", "Taylor Swift", 232_000)) > 0.9f)
    }

    @Test
    fun `a length close to the song still matches`() {
        assertTrue(TrackMatcher.score(fullSong, song("3", "Blank Space", "Taylor Swift", 219_000)) >= 0.7f)
    }

    @Test
    fun `a version a minute longer is not taken for a preview`() {
        // an extended take is a version question for the title penalty, not a 30-second clip
        assertTrue(TrackMatcher.score(fullSong, song("4", "Blank Space", "Taylor Swift", 320_000)) > 0.6f)
    }

    @Test
    fun `a source that does not say its length is still matched on title and artist`() {
        assertTrue(TrackMatcher.score(fullSong, song("5", "Blank Space", "Taylor Swift", null)) >= 0.7f)
    }
}
