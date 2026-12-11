package com.agentos.app.native.executors

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import kotlinx.coroutines.suspendCancellableCoroutine

/** SmsManager.sendTextMessage() with a sentIntent — bridges the async
 *  delivery-report broadcast into a suspend fun via a short-lived receiver.
 *  parameters: "number" (String), "message" (String), both required. */
class SendSmsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.SEND_SMS,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.SEND_SMS),
    ) {
        val number = (parameters["number"] as? ParamValue.StringValue)?.value
            ?: error("missing 'number' parameter")
        val message = (parameters["message"] as? ParamValue.StringValue)?.value
            ?: error("missing 'message' parameter")

        val sent = sendAndAwaitResult(number, message)
        if (!sent) error("SMS delivery failed (radio/service error)")
        mapOf("number" to number.asParam(), "message" to message.asParam())
    }

    private suspend fun sendAndAwaitResult(number: String, message: String): Boolean =
        suspendCancellableCoroutine { cont ->
            val action = "${appContext.packageName}.SMS_SENT_${System.nanoTime()}"
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(receiverContext: Context, intent: Intent) {
                    runCatching { appContext.unregisterReceiver(this) }
                    if (cont.isActive) cont.resumeWith(Result.success(resultCode == Activity.RESULT_OK))
                }
            }
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(action),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            cont.invokeOnCancellation { runCatching { appContext.unregisterReceiver(receiver) } }

            val sentIntent = PendingIntent.getBroadcast(
                appContext,
                0,
                Intent(action).setPackage(appContext.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            @Suppress("DEPRECATION")
            SmsManager.getDefault().sendTextMessage(number, null, message, sentIntent, null)
        }
}
