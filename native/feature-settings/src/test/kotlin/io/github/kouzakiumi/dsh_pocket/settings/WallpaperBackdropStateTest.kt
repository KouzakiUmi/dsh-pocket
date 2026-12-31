package io.github.kouzakiumi.dsh_pocket.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperBackdropStateTest {
    private fun video(play: Boolean = true) =
        WallpaperMedia(MediaSlot.Wallpaper, File("/tmp/wallpaper.mp4"), 1920, 1080,
            poster = File("/tmp/wallpaper.jpg"), play = play)

    @Test fun failureDowngradesOnlyTheCurrentVisitAndNextEntryRetries() {
        val state = WallpaperBackdropState()
        val item = video()
        state.media = item
        assertTrue(state.moving(reducedMotion = false, lightweight = false))
        state.failure(item)
        assertEquals(item.copy(play = false), state.media)
        assertFalse(state.moving(false, false))
        state.retryFailed()
        assertEquals(item, state.media)
        assertTrue(state.moving(false, false))
    }

    @Test fun syncClearsPendingVideoRetrySoSettingsChangesAreNotReverted() {
        val state = WallpaperBackdropState()
        val item = video()
        state.media = item
        state.failure(item)
        state.sync(item.copy(play = false))
        state.retryFailed()
        assertEquals(item.copy(play = false), state.media)
        assertFalse(state.moving(false, false))

        state.sync(item)
        state.failure(item)
        val dimmed = item.copy(play = false, dim = 0.6f)
        state.sync(dimmed)
        state.retryFailed()
        assertEquals(dimmed, state.media)
    }

    @Test fun playbackTracksActivePagesWithoutNegativeUnderflow() {
        val state = WallpaperBackdropState()
        state.media = video()
        assertFalse(state.canPlay)
        state.pause()
        assertFalse(state.canPlay)
        state.resume()
        assertTrue(state.canPlay)
        state.resume()
        assertTrue(state.canPlay)
        state.pause()
        assertTrue(state.canPlay)
        state.pause()
        assertFalse(state.canPlay)
    }
}
