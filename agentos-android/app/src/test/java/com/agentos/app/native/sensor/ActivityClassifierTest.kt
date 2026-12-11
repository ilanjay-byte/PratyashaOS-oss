package com.agentos.app.native.sensor

import com.agentos.core.model.ActivityState
import org.junit.Assert.assertEquals
import org.junit.Test

class ActivityClassifierTest {

    @Test
    fun `low accel and gyro with no speed is stationary`() {
        assertEquals(ActivityState.STATIONARY, ActivityClassifier.classify(0.1f, 0.1f, null))
    }

    @Test
    fun `moderate accel with no speed is walking`() {
        assertEquals(ActivityState.WALKING, ActivityClassifier.classify(1.5f, 1.5f, 0f))
    }

    @Test
    fun `high accel with no speed is running`() {
        assertEquals(ActivityState.RUNNING, ActivityClassifier.classify(8f, 3f, 2f))
    }

    @Test
    fun `high sustained speed is in_vehicle regardless of accel smoothness`() {
        // A smooth-riding vehicle has LOW accel/gyro variance — speed must win.
        assertEquals(ActivityState.IN_VEHICLE, ActivityClassifier.classify(0.2f, 0.1f, 40f))
    }

    @Test
    fun `speed just under the vehicle threshold falls back to accel classification`() {
        assertEquals(ActivityState.STATIONARY, ActivityClassifier.classify(0.1f, 0.1f, 14.9f))
    }

    @Test
    fun `magnitude removes the reference value`() {
        val magnitude = ActivityClassifier.magnitude(0f, 0f, 9.81f, remove = 9.81f)
        assertEquals(0f, magnitude, 0.001f)
    }
}
