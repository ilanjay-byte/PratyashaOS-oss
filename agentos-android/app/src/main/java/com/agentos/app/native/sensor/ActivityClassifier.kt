package com.agentos.app.native.sensor

import com.agentos.core.model.ActivityState
import kotlin.math.sqrt

/**
 * Pure Kotlin despite living in `sensor/` (not `native/model/`) — placement
 * follows "what it's used by," not "what it imports"; this file has zero
 * android.* imports and is JVM-unit-testable, it just isn't part of the
 * cross-layer data contract the way `native.model` is.
 *
 * Heuristic, not a trained activity-recognition model: speed (from GPS)
 * takes priority for IN_VEHICLE since a smooth-riding vehicle produces LOW
 * accelerometer/gyroscope variance, not high — accel magnitude alone can't
 * distinguish "in a car" from "sitting still."
 */
object ActivityClassifier {
    private const val STATIONARY_ACCEL = 0.5f
    private const val WALKING_ACCEL = 2.5f
    private const val VEHICLE_SPEED_KMH = 15f

    fun classify(linearAccelMagnitude: Float, gyroMagnitude: Float, speedKmh: Float?): ActivityState {
        if (speedKmh != null && speedKmh >= VEHICLE_SPEED_KMH) return ActivityState.IN_VEHICLE
        return when {
            linearAccelMagnitude < STATIONARY_ACCEL && gyroMagnitude < STATIONARY_ACCEL ->
                ActivityState.STATIONARY
            linearAccelMagnitude < WALKING_ACCEL -> ActivityState.WALKING
            else -> ActivityState.RUNNING
        }
    }

    /** Magnitude of the 3-axis vector with gravity (or a fixed reference) removed. */
    fun magnitude(x: Float, y: Float, z: Float, remove: Float = 0f): Float =
        sqrt(x * x + y * y + z * z) - remove
}
