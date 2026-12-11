package com.agentos.app.native

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolResult
import kotlinx.coroutines.CancellationException

/** Permission-gate decision logic — split so the branching is JVM-testable
 *  with a fake `isGranted`, independent of any real Android permission query. */
object PermissionGate {
    internal fun evaluateMissing(
        required: List<String>,
        isGranted: (String) -> Boolean,
    ): List<String> = required.filterNot(isGranted)

    fun missing(appContext: Context, required: List<String>): List<String> =
        evaluateMissing(required) { permission ->
            ContextCompat.checkSelfPermission(appContext, permission) ==
                PackageManager.PERMISSION_GRANTED
        }
}

/**
 * The single catch-site every executor routes through: turns a missing
 * permission or any thrown exception into ToolResult(success = false,
 * errorReason = ...) rather than letting it crash or bubble as an exception.
 * "ToolResult(success=false) is an expected, handled outcome" — see
 * AgentOS Tool Registry.dc.html.
 */
suspend fun executeGuarded(
    toolName: String,
    appContext: Context,
    requiredPermissions: List<String> = emptyList(),
    block: suspend () -> Map<String, ParamValue>,
): ToolResult {
    val start = SystemClock.elapsedRealtime()
    val missing = PermissionGate.missing(appContext, requiredPermissions)
    if (missing.isNotEmpty()) {
        return ToolResult(
            toolName = toolName,
            success = false,
            errorReason = "PERMISSION_DENIED:${missing.joinToString(",")}",
            latencyMs = SystemClock.elapsedRealtime() - start,
        )
    }
    return try {
        ToolResult(
            toolName = toolName,
            success = true,
            output = block(),
            latencyMs = SystemClock.elapsedRealtime() - start,
        )
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (e: Exception) {
        ToolResult(
            toolName = toolName,
            success = false,
            errorReason = "EXCEPTION:${e::class.simpleName}:${e.message}",
            latencyMs = SystemClock.elapsedRealtime() - start,
        )
    }
}
