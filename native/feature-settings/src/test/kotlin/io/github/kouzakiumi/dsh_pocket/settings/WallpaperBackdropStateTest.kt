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

    @Test fun playbackRequiresAResumedUncoveredPage() {
        val state = WallpaperBackdropState()
        state.media = video()
        assertFalse(state.canPlay)
        state.resume()
        assertTrue(state.canPlay)
        state.cover()
        assertFalse(state.canPlay)
        state.uncover()
        assertTrue(state.canPlay)
        state.pause()
        assertFalse(state.canPlay)
    }
}
