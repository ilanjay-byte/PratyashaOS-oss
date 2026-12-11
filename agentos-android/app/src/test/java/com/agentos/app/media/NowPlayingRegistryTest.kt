package com.agentos.app.media

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A minimal, controllable [NativeMediaControl] double — [pauseResult]/[resumeResult]/
 *  [stopResult]/[skipResult] let each test dictate exactly what "the connector" reports,
 *  same as a real connector's honest true/false outcomes. [stop] and [skip] mirror what real
 *  connectors actually do around [NowPlayingRegistry] (stop calls clearIfActive on itself;
 *  skip calls setActive on itself with fresh state) — see JamendoConnector/PixabayConnector/
 *  ArchiveOrgConnector for the real equivalents this fake stands in for. */
private class FakeControl(
    var pauseResult: Boolean = true,
    var resumeResult: Boolean = true,
    var stopResult: Boolean = true,
    var skipResult: Boolean = true,
) : NativeMediaControl {
    override suspend fun pause(): Boolean = pauseResult
    override suspend fun resume(): Boolean = resumeResult

    override suspend fun stop(): Boolean {
        if (stopResult) NowPlayingRegistry.clearIfActive(this)
        return stopResult
    }

    override suspend fun skip(): Boolean {
        if (skipResult) NowPlayingRegistry.setActive("Fake", this, title = "Next track", subtitle = "Next artist", mediaType = "music")
        return skipResult
    }
}

class NowPlayingRegistryTest {

    @Test
    fun `setActive publishes a playing state with the given real fields`() {
        val control = FakeControl()
        NowPlayingRegistry.setActive("Jamendo", control, title = "Song", subtitle = "Artist", mediaType = "music")

        val state = NowPlayingRegistry.nowPlaying.value
        assertEquals("Jamendo", state?.providerLabel)
        assertEquals("Song", state?.title)
        assertEquals("Artist", state?.subtitle)
        assertEquals("music", state?.mediaType)
        assertTrue(state?.isPlaying ?: false)
        assertTrue(NowPlayingRegistry.hasActive())
    }

    @Test
    fun `pause flips isPlaying to false only when the control actually succeeds`() = runTest {
        val control = FakeControl(pauseResult = true)
        NowPlayingRegistry.setActive("Jamendo", control, title = "Song", subtitle = "Artist", mediaType = "music")

        assertTrue(NowPlayingRegistry.pause())
        assertFalse(NowPlayingRegistry.nowPlaying.value?.isPlaying ?: true)
    }

    @Test
    fun `a failed pause leaves the displayed state unchanged, not silently marked paused`() = runTest {
        val control = FakeControl(pauseResult = false)
        NowPlayingRegistry.setActive("Jamendo", control, title = "Song", subtitle = "Artist", mediaType = "music")

        assertFalse(NowPlayingRegistry.pause())
        assertTrue(NowPlayingRegistry.nowPlaying.value?.isPlaying ?: false)
    }

    @Test
    fun `resume flips isPlaying back to true only on success`() = runTest {
        val control = FakeControl(resumeResult = true)
        NowPlayingRegistry.setActive("Jamendo", control, title = "Song", subtitle = "Artist", mediaType = "music")
        NowPlayingRegistry.pause()

        assertTrue(NowPlayingRegistry.resume())
        assertTrue(NowPlayingRegistry.nowPlaying.value?.isPlaying ?: false)
    }

    @Test
    fun `stop clears the state via the same clearIfActive real connectors call on themselves`() = runTest {
        val control = FakeControl(stopResult = true)
        NowPlayingRegistry.setActive("Jamendo", control, title = "Song", subtitle = "Artist", mediaType = "music")

        assertTrue(NowPlayingRegistry.stop())
        assertNull(NowPlayingRegistry.nowPlaying.value)
        assertFalse(NowPlayingRegistry.hasActive())
    }

    @Test
    fun `clearIfActive only clears when the exact control instance is still the active one`() {
        val first = FakeControl()
        val second = FakeControl()
        NowPlayingRegistry.setActive("Jamendo", first, title = "First", subtitle = "", mediaType = "music")
        NowPlayingRegistry.setActive("Pixabay", second, title = "Second", subtitle = "", mediaType = "video")

        // `first` already lost the active slot to `second` — its own clearIfActive must not
        // clear `second`'s state out from under it.
        NowPlayingRegistry.clearIfActive(first)
        assertEquals("Second", NowPlayingRegistry.nowPlaying.value?.title)
    }

    @Test
    fun `markEndedIfActive flips isPlaying false and ended true but leaves the state (and control) up`() = runTest {
        val control = FakeControl()
        NowPlayingRegistry.setActive("Jamendo", control, title = "Song", subtitle = "Artist", mediaType = "music")

        NowPlayingRegistry.markEndedIfActive(control)
        val state = NowPlayingRegistry.nowPlaying.value
        assertEquals("Song", state?.title) // still shown, not cleared
        assertFalse(state?.isPlaying ?: true)
        assertTrue(state?.ended ?: false)

        // The control is deliberately still "active" — a later explicit stop() must still
        // identity-match and fully clear, same as it would have before any natural end.
        assertTrue(NowPlayingRegistry.stop())
        assertNull(NowPlayingRegistry.nowPlaying.value)
    }

    @Test
    fun `markEndedIfActive only affects the current active control, same identity safety as clearIfActive`() {
        val first = FakeControl()
        val second = FakeControl()
        NowPlayingRegistry.setActive("Jamendo", first, title = "First", subtitle = "", mediaType = "music")
        NowPlayingRegistry.setActive("Pixabay", second, title = "Second", subtitle = "", mediaType = "video")

        NowPlayingRegistry.markEndedIfActive(first)
        val state = NowPlayingRegistry.nowPlaying.value
        assertEquals("Second", state?.title)
        assertFalse(state?.ended ?: true)
    }

    @Test
    fun `markErroredIfActive flips isPlaying false and errored true but leaves the state (and control) up`() = runTest {
        // Same "stays visible until closed" contract as markEndedIfActive, for a genuine
        // playback failure instead of a graceful end (e.g. a dead IPTV stream) — see
        // AGENTOS_FEATURE_BACKLOG.md.
        val control = FakeControl()
        NowPlayingRegistry.setActive("IPTV", control, title = "Dead Channel", subtitle = "News", mediaType = "video")

        NowPlayingRegistry.markErroredIfActive(control)
        val state = NowPlayingRegistry.nowPlaying.value
        assertEquals("Dead Channel", state?.title) // still shown, not cleared
        assertFalse(state?.isPlaying ?: true)
        assertTrue(state?.errored ?: false)
        assertFalse(state?.ended ?: true) // distinct from a graceful end

        assertTrue(NowPlayingRegistry.stop())
        assertNull(NowPlayingRegistry.nowPlaying.value)
    }

    @Test
    fun `markErroredIfActive only affects the current active control, same identity safety as markEndedIfActive`() {
        val first = FakeControl()
        val second = FakeControl()
        NowPlayingRegistry.setActive("Jamendo", first, title = "First", subtitle = "", mediaType = "music")
        NowPlayingRegistry.setActive("Pixabay", second, title = "Second", subtitle = "", mediaType = "video")

        NowPlayingRegistry.markErroredIfActive(first)
        val state = NowPlayingRegistry.nowPlaying.value
        assertEquals("Second", state?.title)
        assertFalse(state?.errored ?: true)
    }

    @Test
    fun `skip picks up the new track's real title through the connector's own re-registration`() = runTest {
        val control = FakeControl(skipResult = true)
        NowPlayingRegistry.setActive("Fake", control, title = "First track", subtitle = "First artist", mediaType = "music")

        assertTrue(NowPlayingRegistry.skip())
        assertEquals("Next track", NowPlayingRegistry.nowPlaying.value?.title)
        assertEquals("Next artist", NowPlayingRegistry.nowPlaying.value?.subtitle)
        assertTrue(NowPlayingRegistry.nowPlaying.value?.isPlaying ?: false)
    }

    @Test
    fun `skip with no next candidate reports false and leaves the current state untouched`() = runTest {
        val control = FakeControl(skipResult = false)
        NowPlayingRegistry.setActive("Fake", control, title = "Only track", subtitle = "Only artist", mediaType = "music")

        assertFalse(NowPlayingRegistry.skip())
        assertEquals("Only track", NowPlayingRegistry.nowPlaying.value?.title)
    }
}
