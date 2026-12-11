package com.agentos.app.native.sensor

import com.agentos.core.model.LightCondition

/** Pure Kotlin — see ActivityClassifier.kt for the placement rationale. */
object LightClassifier {
    private const val DARK_LUX = 10f
    private const val INDOOR_LUX = 1000f

    fun classify(lux: Float): LightCondition = when {
        lux < DARK_LUX -> LightCondition.DARK
        lux < INDOOR_LUX -> LightCondition.INDOOR
        else -> LightCondition.BRIGHT_OUTDOOR
    }
}
