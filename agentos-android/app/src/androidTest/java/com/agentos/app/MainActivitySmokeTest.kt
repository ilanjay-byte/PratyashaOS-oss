package com.agentos.app

import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Launches the real app on a device/emulator. This is the proof point that the app
 * installs and starts on a device we don't physically own — run in CI and on Firebase
 * Test Lab, standing in for the M53 hardware verification the design assumed.
 */
@RunWith(AndroidJUnit4::class)
class MainActivitySmokeTest {

    @get:Rule
    val activityRule = ActivityScenarioRule(MainActivity::class.java)

    @Test
    fun appLaunches() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.agentos.app", context.packageName)
    }
}
