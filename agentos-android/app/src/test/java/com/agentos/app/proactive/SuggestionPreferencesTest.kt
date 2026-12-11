package com.agentos.app.proactive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionPreferencesTest {

    @Test
    fun `does not auto-mute below the consecutive-dismissal threshold`() {
        assertFalse(SuggestionPreferences.shouldAutoMute(0))
        assertFalse(SuggestionPreferences.shouldAutoMute(1))
        assertFalse(SuggestionPreferences.shouldAutoMute(SuggestionPreferences.AUTO_MUTE_AFTER_CONSECUTIVE_DISMISSALS - 1))
    }

    @Test
    fun `auto-mutes at and beyond the consecutive-dismissal threshold`() {
        assertTrue(SuggestionPreferences.shouldAutoMute(SuggestionPreferences.AUTO_MUTE_AFTER_CONSECUTIVE_DISMISSALS))
        assertTrue(SuggestionPreferences.shouldAutoMute(SuggestionPreferences.AUTO_MUTE_AFTER_CONSECUTIVE_DISMISSALS + 5))
    }
}
