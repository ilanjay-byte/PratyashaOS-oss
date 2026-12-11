package com.agentos.core.model

// See AgentOS Sensor Layer.dc.html — reliability tiers matter: activityState,
// location, ambientLight, deviceInPocket are RELIABLE; estimatedAltitudeM is
// ESTIMATED (nullable, drifts) — kept nullable specifically to signal that.
enum class ActivityState { STATIONARY, WALKING, RUNNING, IN_VEHICLE }
enum class LightCondition { DARK, INDOOR, BRIGHT_OUTDOOR }
enum class NetworkState { OFFLINE, ONLINE }

data class LocationContext(
    val lat: Double,
    val lng: Double,
    val accuracy: Float,
    val speedKmh: Float,
)

/**
 * Populated by SensorFusionService at 1Hz. The sensor-triggered safety rules that read this
 * (IN_VEHICLE escalation, deviceInPocket blocking camera_ocr, low-battery escalation) belong
 * to SafetyEvaluator (Layer 4) — this layer's job is only producing accurate data. See
 * RuleBasedSafetyEvaluator, wired into TaskGraphExecution's per-node gate check.
 */
data class AgentContext(
    val activityState: ActivityState = ActivityState.STATIONARY,
    val location: LocationContext? = null,
    val ambientLight: LightCondition = LightCondition.INDOOR,
    val deviceInPocket: Boolean = false,
    val estimatedAltitudeM: Float? = null,
    val batteryLevel: Int = 100,
    val networkState: NetworkState = NetworkState.OFFLINE,
)
