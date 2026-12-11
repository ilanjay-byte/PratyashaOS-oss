package com.agentos.app.device

import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONObject

private const val TAG = "DeviceProfileRepository"
private const val PROFILES_DIR = "device_profiles"
private const val DEFAULT_PROFILE_ASSET = "$PROFILES_DIR/default.json"

/**
 * Loads the [DeviceProfile] matching the running device, falling back to a
 * conservative default for any device without a specific profile file — "extensible
 * to any future device" (AGENTOS_F34_DEVICE_PLAN.md Phase 3's locked decision) means
 * this must never crash or refuse to return a profile just because it doesn't
 * recognize `Build.MODEL`; an unmatched device is exactly the case the default exists
 * for, not an error.
 */
object DeviceProfileRepository {
    @Volatile private var cached: DeviceProfile? = null

    /** Cached after first load — device model doesn't change at runtime. */
    fun get(context: Context): DeviceProfile {
        cached?.let { return it }
        val profile = load(context)
        cached = profile
        return profile
    }

    private fun load(context: Context): DeviceProfile {
        val assetName = assetNameFor(Build.MODEL)
        return runCatching { parse(context.assets.open(assetName).bufferedReader().use { it.readText() }) }
            .onFailure { Log.w(TAG, "No profile for Build.MODEL=\"${Build.MODEL}\" (looked for $assetName), using default", it) }
            .getOrElse {
                parse(context.assets.open(DEFAULT_PROFILE_ASSET).bufferedReader().use { it.readText() })
            }
    }

    // Samsung's own tooling reports this model as both "SM-E346B" (spec sheets) and
    // "SM_E346B" (Build.MODEL, confirmed via `adb devices -l` during Phase 0/1's real
    // hardware bring-up) — normalize both to the same lowercase-underscore file name
    // rather than assume one form.
    private fun assetNameFor(model: String): String {
        val normalized = model.lowercase().replace('-', '_')
        return "$PROFILES_DIR/$normalized.json"
    }

    private fun parse(json: String): DeviceProfile {
        val obj = JSONObject(json)
        val sensors = obj.getJSONArray("sensorChannels")
        return DeviceProfile(
            version = obj.getInt("version"),
            deviceModel = obj.getString("deviceModel"),
            aiDelegateId = obj.getString("aiDelegateId"),
            sensorChannels = (0 until sensors.length()).map { sensors.getString(it) },
            cameraProfileId = obj.getString("cameraProfileId"),
            ramCeilingMb = obj.getInt("ramCeilingMb"),
        )
    }
}
