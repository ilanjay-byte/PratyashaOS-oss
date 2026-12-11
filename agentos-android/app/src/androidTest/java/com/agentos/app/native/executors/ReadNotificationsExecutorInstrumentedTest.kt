package com.agentos.app.native.executors

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.agentos.core.model.AgentContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Special-access tier — no runtime permission exists for this; access is
 * granted via a manual Settings toggle (or, for local dev/CI only, `adb
 * shell settings put secure enabled_notification_listeners ...`). NOT
 * available on Firebase Test Lab, which has no shell access to that
 * setting and no way to click through the Settings UI in an automated
 * run — a known CI-validation gap, documented here rather than solved.
 */
@RunWith(AndroidJUnit4::class)
class ReadNotificationsExecutorInstrumentedTest {
    private val appContext = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun listenerNotEnabledFailsTypedNotCrash() = runBlocking {
        // On a fresh test run (listener access not yet granted via adb),
        // this must be a typed failure, never a crash/NPE.
        val result = ReadNotificationsExecutor(appContext).execute(emptyMap(), AgentContext())
        if (!AgentNotificationListenerService.isConnected()) {
            assertFalse(result.success)
            assert(result.errorReason?.contains("NOTIFICATION_LISTENER_NOT_ENABLED") == true) {
                "expected NOTIFICATION_LISTENER_NOT_ENABLED, got: ${result.errorReason}"
            }
        }
        // If the listener IS connected (enabled via adb before this run),
        // just assert it doesn't crash — content covered by manual adb
        // verification (cmd notification post) documented in the plan.
    }
}
