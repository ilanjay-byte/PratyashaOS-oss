package com.agentos.app.native.executors

import android.app.Notification
import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/** Reads AgentNotificationListenerService's current snapshot — see that
 *  file for why this is a persistent-listener pattern, not a live query. */
class ReadNotificationsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.READ_NOTIFICATIONS, appContext) {
        if (!AgentNotificationListenerService.isConnected()) {
            error("NOTIFICATION_LISTENER_NOT_ENABLED")
        }
        val notifications = AgentNotificationListenerService.snapshot().orEmpty()
        mapOf(
            "notifications" to ParamValue.ListValue(
                notifications.map { sbn ->
                    val extras = sbn.notification.extras
                    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
                    val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
                    ParamValue.StructValue(
                        mapOf(
                            "packageName" to sbn.packageName.asParam(),
                            "title" to title.asParam(),
                            "text" to text.asParam(),
                            "postTime" to sbn.postTime.asParam(),
                        ),
                    )
                },
            ),
            "count" to notifications.size.asParam(),
        )
    }
}
