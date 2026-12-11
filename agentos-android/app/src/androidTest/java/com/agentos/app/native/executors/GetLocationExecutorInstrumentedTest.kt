package com.agentos.app.native.executors

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.agentos.core.model.AgentContext
import com.agentos.core.model.LocationContext
import com.agentos.core.model.ParamValue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** No-permission tier: reads only its AgentContext parameter, no appContext. */
@RunWith(AndroidJUnit4::class)
class GetLocationExecutorInstrumentedTest {

    @Test
    fun noLocationReturnsUnavailable() = runBlocking {
        val result = GetLocationExecutor().execute(emptyMap(), AgentContext(location = null))
        assertFalse(result.success)
        assertEquals("LOCATION_UNAVAILABLE", result.errorReason)
    }

    @Test
    fun withLocationReturnsLatLngFromContext() = runBlocking {
        val location = LocationContext(lat = 12.9352, lng = 77.6146, accuracy = 5f, speedKmh = 0f)
        val result = GetLocationExecutor().execute(emptyMap(), AgentContext(location = location))
        assertTrue(result.success)
        assertEquals(ParamValue.DoubleValue(12.9352), result.output["lat"])
        assertEquals(ParamValue.DoubleValue(77.6146), result.output["lng"])
    }
}
