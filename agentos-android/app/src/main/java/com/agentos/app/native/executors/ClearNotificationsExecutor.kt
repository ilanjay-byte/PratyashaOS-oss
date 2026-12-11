package com.agentos.app.native.executors

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/** Clears the real status-bar notification tray via
 *  [AgentNotificationListenerService.cancelAllActive] — the tray's own "Clear all" action, not
 *  the home-screen missed-calls/unread-messages widget (see NotificationsSummary's separate,
 *  purely local per-row dismiss). Same "NOTIFICATION_LISTENER_NOT_ENABLED" honesty gate
 *  [ReadNotificationsExecutor] already uses — the AppOps toggle is a manual Settings step, not
 *  something this can silently grant itself. */
class ClearNotificationsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.CLEAR_NOTIFICATIONS, appContext) {
        val clearedCount = AgentNotificationListenerService.cancelAllActive()
            ?: error("NOTIFICATION_LISTENER_NOT_ENABLED")
        mapOf("clearedCount" to clearedCount.asParam())
    }
}
