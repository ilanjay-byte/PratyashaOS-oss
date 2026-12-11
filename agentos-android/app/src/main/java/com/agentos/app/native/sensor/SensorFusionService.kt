package com.agentos.app.native.sensor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.StepSampleEntity
import com.agentos.app.device.DeviceProfileRepository
import com.agentos.app.proactive.ParkingSpotMemory
import com.agentos.app.proactive.PlaceVisitLog
import com.agentos.core.model.ActivityState
import com.agentos.core.model.LocationContext
import com.agentos.core.model.NetworkState
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Foreground service, 1Hz update loop — populates AgentContextRepository from the
 * device's actual sensor set (accel+gyro, GPS, light, proximity, barometer where
 * present) plus battery/network. See AgentOS Sensor Layer.dc.html. Which of those
 * are actually registered is driven by [DeviceProfileRepository] now, not a fixed
 * list — F34 (SM-E346B) has no barometer (confirmed via AGENTOS_F34_DEVICE_PLAN.md
 * Phase 2's real-hardware sensor audit), so `estimatedAltitudeM` simply never
 * populates on this device rather than that being an implicit runtime discovery.
 * Does NOT implement the sensor-triggered safety rules (IN_VEHICLE escalation etc.)
 * — that's SafetyEvaluator's job in the not-yet-built Orchestration layer.
 *
 * Also registers Sensor.TYPE_STEP_COUNTER for fitness insights, but unlike the
 * other sensors this one persists straight to Room (see StepSampleEntity)
 * rather than AgentContextRepository — a cumulative daily figure needs to
 * survive process death, which the in-memory context snapshot doesn't.
 */
class SensorFusionService : Service(), SensorEventListener {

    companion object {
        private const val NOTIFICATION_CHANNEL_ID = "agentos_sensor_fusion"
        private const val NOTIFICATION_ID = 1001
        private const val TICK_INTERVAL_MS = 1000L
        private const val PROXIMITY_POCKET_THRESHOLD_CM = 5f
        private const val LOCATION_INTERVAL_MS = 30_000L
        private const val LOCATION_MIN_DISPLACEMENT_M = 10f
        // 2x LOCATION_INTERVAL_MS — one missed update cycle is normal (GMS batches/delays
        // delivery under real conditions), two in a row means the fix has genuinely gone stale
        // (most commonly GMS's own stationary throttling), so its speed is no longer trustworthy.
        private const val LOCATION_STALE_THRESHOLD_MS = LOCATION_INTERVAL_MS * 2
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 2 — how long a real IN_VEHICLE ->
        // STATIONARY transition must hold before it's trusted as "actually parked" rather than
        // a momentary dip (stopped at a red light, sitting in traffic) that ActivityClassifier's
        // speed-based thresholds can genuinely produce for a few seconds at a time.
        private const val PARKING_DWELL_MS = 120_000L

        // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 0 — how long any stationary period
        // (not just a post-driving one) must hold before it counts as a real "visit" worth
        // logging, not a brief errand/red-light/queue stop. Longer than PARKING_DWELL_MS on
        // purpose — parking detection only needs to be confident the car has actually stopped,
        // while a "place worth remembering" bar is deliberately higher.
        private const val VISIT_DWELL_MS = 600_000L
        private const val SCREEN_EVENT_RETENTION_MS = 10 * 86_400_000L

        // Match device_profiles/*.json's sensorChannels string values exactly — this
        // is the map between DeviceProfile's config-level channel names and the
        // actual android.hardware.Sensor.TYPE_* constants they mean.
        private const val CHANNEL_ACCELEROMETER = "TYPE_ACCELEROMETER"
        private const val CHANNEL_GYROSCOPE = "TYPE_GYROSCOPE"
        private const val CHANNEL_LIGHT = "TYPE_LIGHT"
        private const val CHANNEL_PROXIMITY = "TYPE_PROXIMITY"
        private const val CHANNEL_PRESSURE = "TYPE_PRESSURE"
        private const val CHANNEL_STEP_COUNTER = "TYPE_STEP_COUNTER"
    }

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Default + serviceJob)
    private var tickJob: Job? = null

    private lateinit var sensorManager: SensorManager
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    // Latest raw readings — written on the sensor-callback thread, read once
    // per tick; AgentContext itself is only ever written from the tick loop.
    @Volatile private var latestAccel: FloatArray = floatArrayOf(0f, 0f, 9.81f)
    @Volatile private var latestGyro: FloatArray = floatArrayOf(0f, 0f, 0f)
    @Volatile private var latestLux: Float? = null
    @Volatile private var latestProximityCm: Float? = null
    @Volatile private var latestPressureHpa: Float? = null
    @Volatile private var latestLocation: LocationContext? = null
    // 2026-09-16 real F34 finding: once GMS detects the device is stationary, it deliberately
    // throttles location delivery to save battery — latestLocation then goes stale and never
    // updates again without real motion, but keeps whatever speedKmh it last carried. A network-
    // provider fix's speed is frequently a noisy artifact from position-delta-over-time, not a
    // real Doppler measurement, and ActivityClassifier trusts speed over accelerometer stillness
    // for IN_VEHICLE — a stale noisy reading can misclassify a genuinely motionless device as
    // IN_VEHICLE indefinitely. Tracked so tick() can ignore speed once it's too old to trust.
    @Volatile private var latestLocationUpdateAtMillis: Long = 0L

    // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 2 — all written/read only from the tick loop
    // (single-threaded, no @Volatile needed, unlike the raw sensor-callback fields above).
    private var previousActivityState: ActivityState = ActivityState.STATIONARY
    private var stationaryCandidateSinceMillis: Long? = null
    private var stationaryCandidateLocation: LocationContext? = null
    private var parkingProposedForThisStop = false

    // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 0 — independent of the parking-only
    // fields above: any continuous STATIONARY streak counts here, not just one preceded by
    // IN_VEHICLE, since a walked-to destination never passes through IN_VEHICLE first.
    private var stationaryVisitCandidateSinceMillis: Long? = null
    private var stationaryVisitCandidateLocation: LocationContext? = null
    private var visitLoggedForThisStop = false

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            latestLocation = LocationContext(
                lat = location.latitude,
                lng = location.longitude,
                accuracy = location.accuracy,
                speedKmh = location.speed * 3.6f,
            )
            latestLocationUpdateAtMillis = System.currentTimeMillis()
        }
    }

    override fun onCreate() {
        super.onCreate()
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        registerSensors()
        registerScreenEvents()
        startLocationUpdates()
        startTickLoop()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // AGENTOS_HEALTH_FITNESS_PLAN.md — screen on/off is the sleep estimator's main signal
    // (com.agentos.core.health.SleepEstimator). SCREEN_ON/OFF can only be received by a
    // runtime-registered receiver, and this always-running foreground service is the one place
    // that's alive overnight. Rows older than SCREEN_EVENT_RETENTION_MS are pruned at each start.
    private var screenReceiverRegistered = false
    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val on = when (intent.action) {
                Intent.ACTION_SCREEN_ON -> true
                Intent.ACTION_SCREEN_OFF -> false
                else -> return
            }
            persistScreenEvent(on)
        }
    }

    private fun registerScreenEvents() {
        if (screenReceiverRegistered) return
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        registerReceiver(screenReceiver, filter)
        screenReceiverRegistered = true
        val interactive = (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
        persistScreenEvent(interactive)
        serviceScope.launch(Dispatchers.IO) {
            AgentDatabase.get(applicationContext).screenEventDao()
                .deleteBefore(System.currentTimeMillis() - SCREEN_EVENT_RETENTION_MS)
        }
    }

    private fun persistScreenEvent(screenOn: Boolean) {
        serviceScope.launch(Dispatchers.IO) {
            AgentDatabase.get(applicationContext).screenEventDao().insert(
                com.agentos.app.data.ScreenEventEntity(timestamp = System.currentTimeMillis(), screenOn = screenOn),
            )
        }
    }

    override fun onDestroy() {
        if (screenReceiverRegistered) runCatching { unregisterReceiver(screenReceiver) }
        tickJob?.cancel()
        serviceScope.cancel()
        sensorManager.unregisterListener(this)
        fusedLocationClient.removeLocationUpdates(locationCallback)
        super.onDestroy()
    }

    // AGENTOS_F34_DEVICE_PLAN.md Phase 3's locked device_profile.json decision, first
    // real consumption point: which sensors to even attempt used to be hardcoded
    // (blindly tried TYPE_PRESSURE on every device, relying on registerIfAvailable's
    // runtime null-check to no-op on F34, which Phase 2's real-hardware audit confirmed
    // has no barometer). Now driven by the device profile's measured sensorChannels
    // list instead — the same fact, but as config data instead of an implicit runtime
    // discovery, and one that generalizes to other devices' real sensor sets instead
    // of assuming F34's.
    private fun registerSensors() {
        val channels = DeviceProfileRepository.get(this).sensorChannels.toSet()
        if (CHANNEL_ACCELEROMETER in channels) registerIfAvailable(Sensor.TYPE_ACCELEROMETER)
        if (CHANNEL_GYROSCOPE in channels) registerIfAvailable(Sensor.TYPE_GYROSCOPE)
        if (CHANNEL_LIGHT in channels) registerIfAvailable(Sensor.TYPE_LIGHT)
        if (CHANNEL_PROXIMITY in channels) registerIfAvailable(Sensor.TYPE_PROXIMITY)
        if (CHANNEL_PRESSURE in channels) registerIfAvailable(Sensor.TYPE_PRESSURE)
        // Fitness insights (see FitnessInsightsExecutor) — requires
        // ACTIVITY_RECOGNITION on API 29+, checked the same way location is below.
        if (CHANNEL_STEP_COUNTER in channels && hasActivityRecognitionPermission()) {
            registerIfAvailable(Sensor.TYPE_STEP_COUNTER)
        }
    }

    private fun hasActivityRecognitionPermission(): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.ACTIVITY_RECOGNITION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    // Not every device (or emulator profile) has every sensor — skip
    // registration when absent rather than crash; the corresponding
    // AgentContext field simply keeps its default/null value.
    private fun registerIfAvailable(sensorType: Int) {
        val sensor = sensorManager.getDefaultSensor(sensorType) ?: return
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    @Suppress("MissingPermission") // caller (SensorFusionService start-site) must have checked ACCESS_FINE_LOCATION
    private fun startLocationUpdates() {
        if (!hasLocationPermission()) return
        val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, LOCATION_INTERVAL_MS)
            .setMinUpdateDistanceMeters(LOCATION_MIN_DISPLACEMENT_M)
            .build()
        fusedLocationClient.requestLocationUpdates(request, locationCallback, mainLooper)
    }

    private fun hasLocationPermission(): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.ACCESS_FINE_LOCATION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun startTickLoop() {
        if (tickJob?.isActive == true) return
        tickJob = serviceScope.launch {
            while (true) {
                tick()
                delay(TICK_INTERVAL_MS)
            }
        }
    }

    private fun tick() {
        val accel = latestAccel
        val gyro = latestGyro
        val accelMagnitude = ActivityClassifier.magnitude(accel[0], accel[1], accel[2], remove = SensorManager.GRAVITY_EARTH)
        val gyroMagnitude = ActivityClassifier.magnitude(gyro[0], gyro[1], gyro[2])
        val location = latestLocation
        // Speed is only trusted for activity classification while the fix is fresh — a stale
        // fix (GMS's own stationary throttling stops delivering updates once it thinks the
        // device isn't moving) can carry a spurious speed reading forever otherwise, see
        // latestLocationUpdateAtMillis's own kdoc.
        val locationIsFresh = System.currentTimeMillis() - latestLocationUpdateAtMillis <= LOCATION_STALE_THRESHOLD_MS
        val speedForClassification = location?.speedKmh?.takeIf { locationIsFresh }
        val newActivityState = ActivityClassifier.classify(accelMagnitude, gyroMagnitude, speedForClassification)

        AgentContextRepository.update { current ->
            current.copy(
                activityState = newActivityState,
                location = location ?: current.location,
                ambientLight = latestLux?.let(LightClassifier::classify) ?: current.ambientLight,
                deviceInPocket = latestProximityCm?.let { it < PROXIMITY_POCKET_THRESHOLD_CM } ?: current.deviceInPocket,
                estimatedAltitudeM = latestPressureHpa?.let {
                    SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, it)
                },
                batteryLevel = readBatteryLevel(),
                networkState = readNetworkState(),
            )
        }

        handleParkingSpotTransition(newActivityState, location)
        handleVisitDetection(newActivityState, location)
        previousActivityState = newActivityState
    }

    /** AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 2 — narrower than the plan's literal
     *  "moving->stationary" wording: only an IN_VEHICLE -> STATIONARY transition counts.
     *  WALKING -> STATIONARY happens every time the user sits down and would make this fire
     *  constantly for a trigger explicitly framed around parking. */
    private fun handleParkingSpotTransition(current: ActivityState, location: LocationContext?) {
        if (previousActivityState == ActivityState.IN_VEHICLE && current == ActivityState.STATIONARY) {
            stationaryCandidateSinceMillis = System.currentTimeMillis()
            stationaryCandidateLocation = location
            parkingProposedForThisStop = false
        } else if (current != ActivityState.STATIONARY) {
            // Moving again — still driving, or the stop was a false one (a red light briefly
            // reading as stationary); either way, the candidate no longer applies.
            stationaryCandidateSinceMillis = null
            stationaryCandidateLocation = null
        }

        val candidateSince = stationaryCandidateSinceMillis ?: return
        if (parkingProposedForThisStop) return
        if (System.currentTimeMillis() - candidateSince < PARKING_DWELL_MS) return
        val fixLocation = stationaryCandidateLocation ?: location ?: return
        parkingProposedForThisStop = true
        serviceScope.launch(Dispatchers.IO) {
            ParkingSpotMemory.proposeSaveParkingSpot(applicationContext, fixLocation)
        }
    }

    /** AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 0 — generalizes
     *  [handleParkingSpotTransition]'s exact debounce shape to any sufficiently long stationary
     *  streak, not just one preceded by IN_VEHICLE. Logs at most one
     *  [com.agentos.app.data.PlaceVisitEntity] row per stop (the "already logged" flag), not a
     *  continuous stream while parked/seated somewhere for hours. */
    private fun handleVisitDetection(current: ActivityState, location: LocationContext?) {
        if (current == ActivityState.STATIONARY) {
            if (stationaryVisitCandidateSinceMillis == null) {
                stationaryVisitCandidateSinceMillis = System.currentTimeMillis()
                stationaryVisitCandidateLocation = location
                visitLoggedForThisStop = false
            }
        } else {
            stationaryVisitCandidateSinceMillis = null
            stationaryVisitCandidateLocation = null
            return
        }

        val candidateSince = stationaryVisitCandidateSinceMillis ?: return
        if (visitLoggedForThisStop) return
        if (System.currentTimeMillis() - candidateSince < VISIT_DWELL_MS) return
        val fixLocation = stationaryVisitCandidateLocation ?: location ?: return
        visitLoggedForThisStop = true
        serviceScope.launch(Dispatchers.IO) {
            PlaceVisitLog.record(applicationContext, fixLocation)
        }
    }

    private fun readBatteryLevel(): Int {
        val batteryManager = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }

    private fun readNetworkState(): NetworkState {
        val connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivityManager.activeNetwork ?: return NetworkState.OFFLINE
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return NetworkState.OFFLINE
        return if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            NetworkState.ONLINE
        } else {
            NetworkState.OFFLINE
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> latestAccel = event.values.copyOf()
            Sensor.TYPE_GYROSCOPE -> latestGyro = event.values.copyOf()
            Sensor.TYPE_LIGHT -> latestLux = event.values.getOrNull(0)
            // proximity value is in cm on virtually all devices; some report
            // a binary "far"/"near" via the sensor's maximumRange instead.
            Sensor.TYPE_PROXIMITY -> latestProximityCm = event.values.getOrNull(0)
            Sensor.TYPE_PRESSURE -> latestPressureHpa = event.values.getOrNull(0)
            // Fires only on real step increments (naturally low-frequency), so
            // persisting every callback (rather than batching on the 1Hz tick) is
            // fine — see StepSampleEntity / FitnessInsightsExecutor#stepsToday.
            Sensor.TYPE_STEP_COUNTER -> event.values.getOrNull(0)?.toLong()?.let(::persistStepSample)
        }
    }

    private fun persistStepSample(cumulativeSteps: Long) {
        serviceScope.launch(Dispatchers.IO) {
            AgentDatabase.get(applicationContext).stepSampleDao().insert(
                StepSampleEntity(timestamp = System.currentTimeMillis(), cumulativeSteps = cumulativeSteps),
            )
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            "AgentOS context sensing",
            NotificationManager.IMPORTANCE_MIN,
        )
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle("AgentOS")
            .setContentText("Sensing context to power on-device intents")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .build()
}
