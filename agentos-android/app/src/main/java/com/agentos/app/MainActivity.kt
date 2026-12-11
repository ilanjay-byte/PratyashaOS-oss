package com.agentos.app

import android.Manifest
import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Telephony
import android.telecom.TelecomManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.agentos.app.deviceowner.DeviceOwnerManager
import com.agentos.app.media.SpotifyConnector
import com.agentos.app.native.sensor.SensorFusionService
import com.agentos.app.proactive.DayAheadSchedulePrompt
import com.agentos.app.proactive.FrequentDestinationDetector
import com.agentos.app.proactive.ScheduledIntentSweepWorker
import com.agentos.app.proactive.WorkoutRecommendation
import com.agentos.app.telephony.IncomingCallListener
import com.agentos.app.telephony.IncomingEvent
import com.agentos.app.telephony.IncomingEventBus
import com.agentos.app.ui.screen.AgentOSScreen
import com.agentos.app.ui.theme.AgentOSTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    companion object {
        private const val TAG = "MainActivity"

        // startLockTask()/stopLockTask() are Activity instance methods, not
        // DevicePolicyManager ones (see DeviceOwnerManager) — this tracks the live
        // instance the same way AgentNotificationListenerService does, so Phase 1
        // Task 5's adb-triggered verification (DeviceOwnerDebugReceiver, debug
        // builds only) has something to call them on.
        @Volatile private var instance: MainActivity? = null

        /**
         * True if lock-task (kiosk) mode was actually entered — false if not currently running.
         *
         * `Activity.startLockTask()` returning doesn't mean enforcement is live yet: it's an
         * async request to ActivityTaskManagerService, and under heavy concurrent load (real
         * app-init work — model loads, Room DB, sensor fusion all starting at once) there's a
         * real window, confirmed on real F34 hardware (AGENTOS_F34_DEVICE_PLAN.md Phase 4),
         * where a Home press within ~1s of this call can transiently reach systemui before the
         * OS finishes engaging the lock. Rather than trust the synchronous return, poll the
         * real confirmation signal (`ActivityManager.getLockTaskModeState`) briefly before
         * reporting success, so callers (and kiosk-containment checks) never race it.
         *
         * Blocks the calling thread up to 2s (both current callers — the debug broadcast
         * receiver and the Phase 4 instrumented test — tolerate that); a future caller from a
         * real UI interaction should dispatch this off the main thread.
         */
        fun startLockTaskOnCurrentInstance(): Boolean {
            // Silently returning false here previously — hit exactly this during Phase 1
            // Task 5 verification (screen had gone to sleep between adb broadcasts,
            // triggering onStop) and it cost real time to diagnose from an unlogged
            // false. Logging it now so "false" is never ambiguous between this and the
            // whitelist failure below.
            val activity = instance ?: run {
                Log.w(TAG, "startLockTask: no live MainActivity instance (backgrounded/screen off?)")
                return false
            }
            try {
                activity.startLockTask()
            } catch (e: IllegalArgumentException) {
                // Thrown if the package isn't lock-task-whitelisted yet — see
                // DeviceOwnerManager.setLockTaskWhitelisted.
                Log.w(TAG, "startLockTask failed — is the package lock-task whitelisted?", e)
                return false
            }
            val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val deadline = android.os.SystemClock.elapsedRealtime() + 2_000L
            while (am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE &&
                android.os.SystemClock.elapsedRealtime() < deadline
            ) {
                Thread.sleep(50)
            }
            val confirmed = am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
            Log.i(TAG, "startLockTask: entered, confirmed=$confirmed (lockTaskModeState=${am.lockTaskModeState})")
            return confirmed
        }

        fun stopLockTaskOnCurrentInstance(): Boolean {
            val activity = instance ?: run {
                Log.w(TAG, "stopLockTask: no live MainActivity instance")
                return false
            }
            activity.stopLockTask()
            Log.i(TAG, "stopLockTask: exited")
            return true
        }


        /**
         * AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — a real, deliberate, user-initiated
         * action (never fired automatically from `onCreate`, unlike the Health Connect
         * permission above): this changes which app actually handles every real SMS on the
         * device, a materially different kind of consequence than a data-read permission.
         * `RoleManager.ROLE_SMS` (API 29+) is the modern path; API 26-28 has no `RoleManager` at
         * all, so falls back to the legacy `Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT` intent
         * (`EXTRA_PACKAGE_NAME`) — this app's own minSdk. Either way the real system consent
         * screen decides, same as every other role/permission grant in this app; AgentOS cannot
         * silently become the default SMS app even as Device Owner (unlike a plain dangerous
         * permission, a Role has no `DevicePolicyManager` silent-grant equivalent).
         */
        fun requestDefaultSmsRoleOnCurrentInstance(): Boolean {
            val activity = instance ?: run {
                Log.w(TAG, "requestDefaultSmsRole: no live MainActivity instance")
                return false
            }
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = activity.getSystemService(RoleManager::class.java)
                roleManager.createRequestRoleIntent(RoleManager.ROLE_SMS)
            } else {
                @Suppress("DEPRECATION")
                Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                    .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, activity.packageName)
            }
            activity.defaultSmsRoleLauncher.launch(intent)
            Log.i(TAG, "requestDefaultSmsRole: launched")
            return true
        }

        /**
         * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — same real, deliberate, user-initiated
         * shape as [requestDefaultSmsRoleOnCurrentInstance] above, and a materially bigger
         * consequence: unlike the SMS role, `RoleManager.ROLE_DIALER` requires AgentOS to fully
         * implement `InCallService` with a real incoming/ongoing-call UI (see
         * AndroidManifest.xml's own note) — from the moment this is granted, AgentOS's own
         * [com.agentos.app.telephony.incall.CallActivity] renders for every real call on the
         * device instead of the stock Phone app's UI, not just a backend capability layered
         * underneath it. `RoleManager.ROLE_DIALER` is API 29+; below that there is no
         * RoleManager for Dialer at all (unlike ROLE_SMS's ACTION_CHANGE_DEFAULT fallback,
         * which is a genuine stable pre-Q API) — the pre-Q path is TelecomManager's own legacy
         * `ACTION_CHANGE_DEFAULT_DIALER` intent, still present on this app's minSdk (26).
         * Either way the real system consent screen decides.
         */
        fun requestDefaultDialerRoleOnCurrentInstance(): Boolean {
            val activity = instance ?: run {
                Log.w(TAG, "requestDefaultDialerRole: no live MainActivity instance")
                return false
            }
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = activity.getSystemService(RoleManager::class.java)
                roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER)
            } else {
                @Suppress("DEPRECATION")
                Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                    .putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, activity.packageName)
            }
            activity.defaultDialerRoleLauncher.launch(intent)
            Log.i(TAG, "requestDefaultDialerRole: launched")
            return true
        }

        /**
         * AGENTOS_FEATURE_BACKLOG.md's "MainActivity has no runtime-prompt fallback" gap — lets
         * the debug harness re-invoke the real, private production function on demand (e.g.
         * after `adb shell pm revoke`'ing one of its permissions), same live-instance-lookup
         * shape as [requestDefaultDialerRoleOnCurrentInstance] above. Deliberately calls the
         * *real* [grantIncomingEventPermissionsSilently] rather than the launcher directly — this
         * exercises the actual production decision (attempt silent grant first, only then fall
         * back to a real prompt for whatever's still missing), not a bypass of it.
         */
        fun retryIncomingEventPermissionsOnCurrentInstance(): Boolean {
            val activity = instance ?: run {
                Log.w(TAG, "retryIncomingEventPermissions: no live MainActivity instance")
                return false
            }
            activity.grantIncomingEventPermissionsSilently()
            return true
        }

        /** Same shape as [retryIncomingEventPermissionsOnCurrentInstance], for
         *  [startSensorFusionServiceIfPermitted]'s own location-permission fallback. */
        fun retrySensorFusionPermissionOnCurrentInstance(): Boolean {
            val activity = instance ?: run {
                Log.w(TAG, "retrySensorFusionPermission: no live MainActivity instance")
                return false
            }
            activity.startSensorFusionServiceIfPermitted()
            return true
        }
    }

    // AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — see requestDefaultSmsRoleOnCurrentInstance's
    // own kdoc for why this is a plain StartActivityForResult rather than a typed contract:
    // RoleManager.createRequestRoleIntent()/the legacy ACTION_CHANGE_DEFAULT intent are both
    // just Intents to start, not their own ActivityResultContract.
    private val defaultSmsRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> Log.i(TAG, "default SMS role request result: resultCode=${result.resultCode}") }

    // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — see requestDefaultDialerRoleOnCurrentInstance's
    // own kdoc; same plain StartActivityForResult shape as defaultSmsRoleLauncher above.
    private val defaultDialerRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> Log.i(TAG, "default Dialer role request result: resultCode=${result.resultCode}") }

    // AGENTOS_FEATURE_BACKLOG.md's "MainActivity has no runtime-prompt fallback" gap —
    // grantIncomingEventPermissionsSilently's own real fallback once a silent grant leaves a
    // permission missing (not Device Owner, or the grant otherwise didn't stick). Every
    // permission it requests is an ordinary android.permission.* string, unlike Health Connect's
    // own permission above — RequestMultiplePermissions is the standard contract, same shape
    // AgentOSScreen's own toolPermissionLauncher already uses for the generic mid-tool-execution
    // recovery flow (see that flow's own kdoc for why this Activity-level launcher is a separate,
    // parallel mechanism rather than reusing it: there's no ToolCall/AgentFlowController in scope
    // at app startup to pause and resume). Re-invoking IncomingCallListener.start() afterward is
    // always safe regardless of the actual result — it's already idempotent and only truly
    // registers once READ_PHONE_STATE is genuinely granted (see its own kdoc); IncomingSmsReceiver
    // needs no explicit call at all, the OS delivers to it automatically once RECEIVE_SMS is
    // granted, whenever that happens.
    private val incomingEventPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        Log.i(TAG, "incoming-event permissions runtime-prompt result: $results")
        IncomingCallListener.start(applicationContext)
    }

    // Same fallback shape as incomingEventPermissionsLauncher above, for
    // startSensorFusionServiceIfPermitted's own silent-grant attempt. The callback deliberately
    // does NOT call startSensorFusionServiceIfPermitted() again — that function's own "still
    // missing -> launch the prompt" branch would otherwise re-fire this exact launcher from
    // inside its own result callback on a denial, a real request-loop risk this avoids by only
    // ever checking-and-starting here, never re-prompting.
    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        Log.i(TAG, "location permission runtime-prompt result: $results")
        if (hasLocationPermission()) {
            startSensorFusionServiceNow()
        } else {
            Log.w(TAG, "Location permission denied — SensorFusionService will not start this session")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleComposeIntent(intent)
        handleDialIntent(intent)
        startSensorFusionServiceIfPermitted()
        grantIncomingEventPermissionsSilently()
        // Idempotent (see IncomingCallListener's own guard) — safe to call from every
        // onCreate, including the second MainActivity instance a Home press against
        // AgentOS's own registered Home-app role spins up (AGENTOS_F34_DEVICE_PLAN.md
        // Phase 4). Registered once for the process's lifetime, never stopped — an
        // incoming call can arrive at any time, not just while an Activity is resumed.
        IncomingCallListener.start(applicationContext)
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0 — idempotent (KEEP policy), same
        // safe-to-call-every-onCreate shape as IncomingCallListener.start() above.
        ScheduledIntentSweepWorker.enqueuePeriodic(applicationContext)
        // Phase 1 Task 1 — "first unlock of the day" is checked, not scheduled; runIfNewDay's
        // own date-guard makes every onCreate after the first one that day a no-op.
        lifecycleScope.launch { DayAheadSchedulePrompt.runIfNewDay(applicationContext) }
        // AGENTOS_HEALTH_FITNESS_PLAN.md — daily next-workout card from AgentOS's own health
        // data (no Health Connect); same date-guard shape as the calls around it.
        lifecycleScope.launch { WorkoutRecommendation.runIfNewDay(applicationContext) }
        // Cancel medication reminders whose schedule no longer exists (see MedicationScheduleSweep).
        lifecycleScope.launch { runCatching { com.agentos.app.proactive.MedicationScheduleSweep.sweepOrphanedAlarms(applicationContext) } }
        // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 2 — same date-guard shape as the
        // two calls above; a daily cadence fits a long-run visit-pattern check.
        lifecycleScope.launch { FrequentDestinationDetector.runIfNewDay(applicationContext) }
        // AgentOS is dark-only: dark system bars always. The default (SystemBarStyle.auto) follows
        // the phone's light/dark setting and drew a light grey band behind the navigation
        // buttons on a light-mode phone (F34, 2026-12-04).
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            AgentOSTheme {
                AgentOSScreen()
            }
        }
    }

    // A real ACTION_SENDTO sms/smsto/mms/mmsto intent arriving while MainActivity is already
    // running (e.g. tapping "Message" on a contact elsewhere on the OS) reaches here, not
    // onCreate — this app has no explicit launchMode forcing a fresh instance, and (a real F34
    // finding elsewhere this session) this Device-Owner-provisioned persistent Home app's
    // process/Activity instance tends to be reused rather than recreated anyway.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleComposeIntent(intent)
        handleDialIntent(intent)
    }

    /**
     * AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — the real "compose" Activity Android requires
     * for default-SMS-app eligibility (one of the 4 components; see AndroidManifest.xml's own
     * note). AgentOS is voice/text-first, not a traditional compose-a-message screen, so rather
     * than building a whole separate UI, this extracts the real recipient (the sms:/smsto:/mms:/
     * mmsto: URI's scheme-specific part) and the OS-supplied "sms_body" extra (often absent —
     * e.g. a bare "message this contact" tap carries no text) and hands both to the same
     * [IncomingEventBus] bridge [IncomingCallListener]/`IncomingSmsReceiver` already use to reach
     * the live Compose UI from a non-Compose Android entry point — see `AgentOSScreen`'s own
     * collector for what happens with it.
     */
    private fun handleComposeIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SENDTO) return
        val uri = intent.data ?: return
        if (uri.scheme !in setOf("sms", "smsto", "mms", "mmsto")) return
        val target = uri.schemeSpecificPart?.substringBefore('?')?.takeIf { it.isNotBlank() } ?: return
        val body = intent.getStringExtra("sms_body")
        Log.i(TAG, "handleComposeIntent: target=$target hasBody=${body != null}")
        IncomingEventBus.emit(IncomingEvent.ComposeMessageRequested(target, body))
    }

    /**
     * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — the real dial-pad entry point
     * `RoleManager.ROLE_DIALER` eligibility requires (`ACTION_DIAL`/`ACTION_VIEW(tel:)`, see
     * AndroidManifest.xml's own note). Same shape as [handleComposeIntent] right above: extract
     * the real target, hand it to the same [IncomingEventBus] bridge rather than building a
     * dedicated Activity. A bare `ACTION_DIAL` with no data carries no number — `uri?.let {}`
     * below leaves [IncomingEvent.DialRequested.number] null in that case, opening the pad blank
     * rather than returning early (unlike [handleComposeIntent], where no target means nothing
     * to do at all).
     */
    private fun handleDialIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_DIAL && intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data
        if (uri != null && uri.scheme != "tel") return
        val number = uri?.schemeSpecificPart?.takeIf { it.isNotBlank() }
        Log.i(TAG, "handleDialIntent: number=$number")
        IncomingEventBus.emit(IncomingEvent.DialRequested(number))
    }

    /**
     * Base capability: real inbound SMS/call awareness (previously nonexistent —
     * `AgentFlowController.receiveCall`/`receiveMessage` existed as the UI-facing half but had
     * no real event source calling them). RECEIVE_SMS lets `IncomingSmsReceiver`'s manifest
     * registration actually fire; READ_PHONE_STATE + READ_CALL_LOG let `IncomingCallListener`
     * see a ringing call's number (see its kdoc for why READ_CALL_LOG is needed too).
     * WRITE_CONTACTS is here too (not its own method — same "silently grant whatever this
     * build needs before first use" purpose) for `save_contact` — see SaveContactExecutor.
     * ANSWER_PHONE_CALLS is here for the same reason, for `answer_call`/`reject_call` — see
     * AnswerCallExecutor/RejectCallExecutor. READ_SMS is here for `message_log_query`/
     * `reply_to_last_message` — see SmsLogLookup; unlike RECEIVE_SMS (which only lets the
     * manifest-registered broadcast receiver fire on a *new* message) this is what actually
     * lets AgentOS read the inbox/sent content provider for message history. WRITE_CALL_LOG is
     * here for `delete_call_log_entry` — the home-screen notifications summary's delete action,
     * see DeleteCallLogEntryExecutor.
     *
     * AGENTOS_FEATURE_BACKLOG.md — previously silent-grant-only with no fallback: outside Device
     * Owner mode (or if a specific grant call simply didn't stick), this left every capability
     * above permanently inert with zero user-visible signal. Now falls back to a real
     * [incomingEventPermissionsLauncher] runtime prompt for exactly whatever's still missing
     * after the silent attempt — the same standard "app asks for the permissions it needs"
     * experience any non-Device-Owner install already has to go through regardless.
     */
    private fun grantIncomingEventPermissionsSilently() {
        val permissions = listOf(
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_SMS,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.WRITE_CALL_LOG,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.ANSWER_PHONE_CALLS,
            // bluetooth_status_query/bluetooth_on/bluetooth_off — see BluetoothExecutors.kt.
            // A no-op setPermissionGrantState call on API<31 (BLUETOOTH_CONNECT isn't a
            // runtime permission there, the legacy BLUETOOTH/BLUETOOTH_ADMIN manifest
            // declarations cover it instead), same safe-on-any-version shape this whole
            // method already relies on.
            Manifest.permission.BLUETOOTH_CONNECT,
            // play_local_music — songs stored on the phone (LocalMusicLibrary).
            Manifest.permission.READ_MEDIA_AUDIO,
        )
        val stillMissing = permissions.filter { permission ->
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                DeviceOwnerManager.grantPermissionSilently(this, permission)
            }
            checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        }
        if (stillMissing.isNotEmpty()) {
            Log.i(TAG, "silent grant left ${stillMissing.size} permission(s) missing — " +
                "falling back to a real runtime prompt: $stillMissing")
            incomingEventPermissionsLauncher.launch(stillMissing.toTypedArray())
        }
    }

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    // Genuine wiring, not test scaffolding — a foreground service can only be started by the
    // app's own foreground-visible component, not injected externally. Split out from
    // startSensorFusionServiceIfPermitted so locationPermissionLauncher's own callback can call
    // just this half without re-running that function's "still missing -> launch the prompt"
    // branch (see that launcher's own kdoc for the request-loop risk this avoids).
    private fun startSensorFusionServiceNow() {
        ContextCompat.startForegroundService(this, Intent(this, SensorFusionService::class.java))
    }

    /**
     * SensorFusionService declares `foregroundServiceType="location"`, which Android
     * refuses to start unless ACCESS_FINE_LOCATION/ACCESS_COARSE_LOCATION is already
     * runtime-granted — a plain `<uses-permission>` manifest declaration isn't enough.
     * Pre-existing gap, surfaced now (Phase 1 Task 5) because this is the first time
     * the app has run on a completely fresh install with nothing pre-granted: it was
     * an unconditional call with no permission check at all, crashing on launch every
     * time. Fixed by using Device Owner's silent-grant capability — exactly the
     * capability Task 5 exists to verify.
     *
     * AGENTOS_FEATURE_BACKLOG.md — now falls back to a real [locationPermissionLauncher]
     * runtime prompt when the silent grant leaves the permission missing, instead of just
     * logging and leaving the service permanently unstarted for the rest of the session.
     */
    private fun startSensorFusionServiceIfPermitted() {
        if (!hasLocationPermission()) {
            DeviceOwnerManager.grantPermissionSilently(this, Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (hasLocationPermission()) {
            startSensorFusionServiceNow()
        } else {
            Log.i(TAG, "Silent grant unavailable for location — falling back to a real runtime prompt")
            locationPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
    }

    override fun onStart() {
        super.onStart()
        instance = this
    }

    /** Give back the ~1.1 GB on-device model as soon as Android is short of memory; its prompt
     *  state is on disk, so the next request reloads in seconds (Qwen2VlEngine). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                runCatching { com.agentos.app.ai.Qwen2VlEngine.release() }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (instance === this) instance = null
    }

    // com.spotify.android:auth's browser-based OAuth flow (real Web API search — see
    // SpotifyConnector.kt) only ever reports its result here; this library exposes no
    // modern ActivityResultContracts equivalent.
    @Deprecated("Deprecated in Java", ReplaceWith("super.onActivityResult(requestCode, resultCode, data)"))
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        SpotifyConnector.get(this).onAuthResult(requestCode, resultCode, data)
    }
}
