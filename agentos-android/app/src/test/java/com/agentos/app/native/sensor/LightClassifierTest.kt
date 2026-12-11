package com.agentos.app.native.sensor

import com.agentos.core.model.LightCondition
import org.junit.Assert.assertEquals
import org.junit.Test

class LightClassifierTest {

    @Test
    fun `near-zero lux is dark`() {
        assertEquals(LightCondition.DARK, LightClassifier.classify(2f))
    }

    @Test
    fun `moderate lux is indoor`() {
        assertEquals(LightCondition.INDOOR, LightClassifier.classify(300f))
    }

    @Test
    fun `high lux is bright outdoor`() {
        assertEquals(LightCondition.BRIGHT_OUTDOOR, LightClassifier.classify(5000f))
    }

    @Test
    fun `boundary at dark threshold is indoor not dark`() {
        assertEquals(LightCondition.INDOOR, LightClassifier.classify(10f))
    }
}
