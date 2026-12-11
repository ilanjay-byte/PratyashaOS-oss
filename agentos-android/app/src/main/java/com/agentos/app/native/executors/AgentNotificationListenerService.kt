package com.agentos.app.native.executors

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Persistent listener + snapshot pattern, not a per-call live query —
 * notification access is a special AppOps toggle the user grants manually
 * via Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, not a runtime
 * permission dialog. Declared in AndroidManifest.xml with
 * BIND_NOTIFICATION_LISTENER_SERVICE.
 */
class AgentNotificationListenerService : NotificationListenerService() {
    companion object {
        @Volatile private var instance: AgentNotificationListenerService? = null

        fun isConnected(): Boolean = instance != null

        fun snapshot(): List<StatusBarNotification>? =
            instance?.activeNotifications?.toList()

        /** Real NotificationListenerService.cancelAllNotifications() — dismisses every
         *  clearable notification from the status-bar tray, the same real action a user's own
         *  "Clear all" gesture in the system shade performs. Returns the count that were
         *  active right before clearing (null if the listener isn't connected — same honesty
         *  gate [snapshot] already has), not a guess: cancelAllNotifications() itself has no
         *  return value, so this reads [activeNotifications] first. See
         *  ClearNotificationsExecutor. */
        fun cancelAllActive(): Int? {
            val service = instance ?: return null
            val count = service.activeNotifications?.size ?: 0
            service.cancelAllNotifications()
            return count
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }
}
