package com.agentos.app.native

import android.content.Context
import com.agentos.app.connectivity.BluetoothOffExecutor
import com.agentos.app.connectivity.BluetoothOnExecutor
import com.agentos.app.connectivity.BluetoothStatusQueryExecutor
import com.agentos.app.connectivity.WifiConnectExecutor
import com.agentos.app.connectivity.WifiOffExecutor
import com.agentos.app.connectivity.WifiOnExecutor
import com.agentos.app.connectivity.WifiStatusQueryExecutor
import com.agentos.app.media.MediaGenreQueryExecutor
import com.agentos.app.media.PlayArchiveMediaExecutor
import com.agentos.app.media.PlayIptvMediaExecutor
import com.agentos.app.native.executors.CalendarReadExecutor
import com.agentos.app.native.executors.CalendarWriteExecutor
import com.agentos.app.native.executors.CameraCapabilitiesExecutor
import com.agentos.app.native.executors.CameraOcrExecutor
import com.agentos.app.native.executors.CancelAlarmExecutor
import com.agentos.app.native.executors.ClearNotificationsExecutor
import com.agentos.app.native.executors.DeleteCalendarEventExecutor
import com.agentos.app.native.executors.DeleteContactExecutor
import com.agentos.app.native.executors.DeleteMedicationScheduleExecutor
import com.agentos.app.native.executors.NextAlarmQueryExecutor
import com.agentos.app.native.executors.PauseMediaExecutor
import com.agentos.app.native.executors.ResumeMediaExecutor
import com.agentos.app.native.executors.SetMediaVolumeExecutor
import com.agentos.app.native.executors.SkipMediaExecutor
import com.agentos.app.native.executors.StopMediaExecutor
import com.agentos.app.native.executors.UpdateContactExecutor
import com.agentos.app.native.executors.SetTimerExecutor
import com.agentos.app.native.executors.DeviceStatusQueryExecutor
import com.agentos.app.native.executors.FitnessInsightsExecutor
import com.agentos.app.native.executors.GetLocationExecutor
import com.agentos.app.native.executors.MakeCallExecutor
import com.agentos.app.native.executors.MemorySearchExecutor
import com.agentos.app.native.executors.ReadContactsExecutor
import com.agentos.app.native.executors.ReadNotificationsExecutor
import com.agentos.app.native.executors.ReadPrescriptionExecutor
import com.agentos.app.native.executors.SaveContactExecutor
import com.agentos.app.native.executors.SaveParkingSpotExecutor
import com.agentos.app.native.executors.ScheduleDelayedCallExecutor
import com.agentos.app.native.executors.SendSmsExecutor
import com.agentos.app.native.executors.SetMedicationScheduleExecutor
import com.agentos.app.telephony.AnswerCallExecutor
import com.agentos.app.telephony.BlockNumberExecutor
import com.agentos.app.telephony.CallLogQueryExecutor
import com.agentos.app.telephony.CallerIdLookupExecutor
import com.agentos.app.telephony.ConversationQueryExecutor
import com.agentos.app.telephony.DeleteCallLogEntryExecutor
import com.agentos.app.telephony.DeleteMessageThreadExecutor
import com.agentos.app.telephony.MarkMessagesReadExecutor
import com.agentos.app.telephony.MessageLogQueryExecutor
import com.agentos.app.telephony.MuteCallExecutor
import com.agentos.app.telephony.RejectCallExecutor
import com.agentos.app.telephony.incall.HoldCallExecutor
import com.agentos.app.telephony.incall.MergeCallsExecutor
import com.agentos.app.telephony.incall.ResumeCallExecutor
import com.agentos.app.telephony.incall.SendDtmfExecutor
import com.agentos.app.telephony.ResolveLastCallerExecutor
import com.agentos.app.telephony.ResolveLastMessageSenderExecutor
import com.agentos.app.telephony.ResolveRingingNumberExecutor
import com.agentos.app.telephony.SilenceUnknownCallersExecutor
import com.agentos.app.telephony.SpeakerphoneOffExecutor
import com.agentos.app.telephony.SpeakerphoneOnExecutor
import com.agentos.app.telephony.StopSilencingUnknownCallersExecutor
import com.agentos.app.telephony.UnmuteCallExecutor
import com.agentos.app.native.executors.SetAlarmExecutor
import com.agentos.app.photos.ViewPhotosExecutor
import com.agentos.app.travel.OpenNavigationExecutor
import com.agentos.app.travel.ResolvePlaceExecutor
import com.agentos.app.travel.SaveNamedPlaceExecutor
import com.agentos.core.model.ToolCatalog
import com.agentos.core.model.ToolNames

/**
 * The entire contract Layer 4's (not-yet-built) ToolExecutorRegistry needs:
 * this map plus ToolCatalog.specs. Deliberately not building that registry
 * here — routing/dispatch is an Orchestration concern.
 *
 * summarize_text is absent (no executor) — still reserved in ToolCatalog/ToolNames
 * only, depends on further Layer 3 (AI Runtime) work. play_media/play_video/
 * resolve_media_provider are absent too — removed entirely 2026-08-24, see
 * AGENTOS_FEATURE_BACKLOG.md: play_archive_media is the only reachable playback option now.
 */
object NativeToolExecutors {
    fun create(appContext: Context): Map<String, ToolExecutor> = mapOf(
        ToolNames.MAKE_CALL to MakeCallExecutor(appContext),
        ToolNames.SEND_SMS to SendSmsExecutor(appContext),
        ToolNames.READ_CONTACTS to ReadContactsExecutor(appContext),
        ToolNames.SAVE_CONTACT to SaveContactExecutor(appContext),
        ToolNames.DELETE_CONTACT to DeleteContactExecutor(appContext),
        ToolNames.UPDATE_CONTACT to UpdateContactExecutor(appContext),
        ToolNames.CALLER_ID_LOOKUP to CallerIdLookupExecutor(appContext),
        ToolNames.BLOCK_NUMBER to BlockNumberExecutor(appContext),
        ToolNames.ANSWER_CALL to AnswerCallExecutor(appContext),
        ToolNames.REJECT_CALL to RejectCallExecutor(appContext),
        ToolNames.MUTE_CALL to MuteCallExecutor(appContext),
        ToolNames.UNMUTE_CALL to UnmuteCallExecutor(appContext),
        ToolNames.SPEAKERPHONE_ON to SpeakerphoneOnExecutor(appContext),
        ToolNames.SPEAKERPHONE_OFF to SpeakerphoneOffExecutor(appContext),
        ToolNames.HOLD_CALL to HoldCallExecutor(appContext),
        ToolNames.RESUME_CALL to ResumeCallExecutor(appContext),
        ToolNames.MERGE_CALLS to MergeCallsExecutor(appContext),
        ToolNames.SEND_DTMF to SendDtmfExecutor(appContext),
        ToolNames.SILENCE_UNKNOWN_CALLERS to SilenceUnknownCallersExecutor(appContext),
        ToolNames.STOP_SILENCING_UNKNOWN_CALLERS to StopSilencingUnknownCallersExecutor(appContext),
        ToolNames.RESOLVE_RINGING_NUMBER to ResolveRingingNumberExecutor(appContext),
        ToolNames.CALL_LOG_QUERY to CallLogQueryExecutor(appContext),
        ToolNames.RESOLVE_LAST_CALLER to ResolveLastCallerExecutor(appContext),
        ToolNames.MESSAGE_LOG_QUERY to MessageLogQueryExecutor(appContext),
        ToolNames.MARK_MESSAGES_READ to MarkMessagesReadExecutor(appContext),
        ToolNames.DELETE_MESSAGE_THREAD to DeleteMessageThreadExecutor(appContext),
        ToolNames.CONVERSATION_QUERY to ConversationQueryExecutor(appContext),
        ToolNames.RESOLVE_LAST_MESSAGE_SENDER to ResolveLastMessageSenderExecutor(appContext),
        ToolNames.CALENDAR_READ to CalendarReadExecutor(appContext),
        ToolNames.CALENDAR_WRITE to CalendarWriteExecutor(appContext),
        ToolNames.DELETE_CALENDAR_EVENT to DeleteCalendarEventExecutor(appContext),
        ToolNames.DELETE_CALL_LOG_ENTRY to DeleteCallLogEntryExecutor(appContext),
        ToolNames.SET_ALARM to SetAlarmExecutor(appContext),
        ToolNames.CANCEL_ALARM to CancelAlarmExecutor(appContext),
        ToolNames.SET_TIMER to SetTimerExecutor(appContext),
        ToolNames.NEXT_ALARM_QUERY to NextAlarmQueryExecutor(appContext),
        ToolNames.READ_NOTIFICATIONS to ReadNotificationsExecutor(appContext),
        ToolNames.CLEAR_NOTIFICATIONS to ClearNotificationsExecutor(appContext),
        ToolNames.GET_LOCATION to GetLocationExecutor(),
        ToolNames.SAVE_PARKING_SPOT to SaveParkingSpotExecutor(appContext),
        ToolNames.OPEN_NAVIGATION to OpenNavigationExecutor(appContext),
        ToolNames.RESOLVE_PLACE to ResolvePlaceExecutor(appContext),
        ToolNames.TRAFFIC_INSIGHTS to com.agentos.app.travel.TrafficInsightsExecutor(appContext),
        ToolNames.SAVE_NAMED_PLACE to SaveNamedPlaceExecutor(appContext),
        ToolNames.CAMERA_OCR to CameraOcrExecutor(appContext),
        ToolNames.MUTE_SUGGESTIONS to com.agentos.app.proactive.MuteSuggestionsExecutor(appContext),
        ToolNames.UNMUTE_SUGGESTIONS to com.agentos.app.proactive.UnmuteSuggestionsExecutor(appContext),
        ToolNames.LIST_MUTED_SUGGESTIONS to com.agentos.app.proactive.ListMutedSuggestionsExecutor(appContext),
        ToolNames.SCAN_DOCUMENT to com.agentos.app.native.executors.ScanDocumentExecutor(appContext),
        ToolNames.CAMERA_CAPABILITIES to CameraCapabilitiesExecutor(appContext),
        ToolNames.VIEW_PHOTOS to ViewPhotosExecutor(appContext),
        ToolNames.MEMORY_SEARCH to MemorySearchExecutor(appContext),
        ToolNames.PLAY_ARCHIVE_MEDIA to PlayArchiveMediaExecutor(appContext),
        ToolNames.PLAY_LOCAL_MUSIC to com.agentos.app.media.LocalMusicExecutor(appContext),
        ToolNames.ARCHIVE_GENRE_QUERY to MediaGenreQueryExecutor(appContext),
        ToolNames.PLAY_IPTV_MEDIA to PlayIptvMediaExecutor(appContext),
        ToolNames.PAUSE_MEDIA to PauseMediaExecutor(appContext),
        ToolNames.RESUME_MEDIA to ResumeMediaExecutor(appContext),
        ToolNames.STOP_MEDIA to StopMediaExecutor(appContext),
        ToolNames.SKIP_MEDIA to SkipMediaExecutor(appContext),
        ToolNames.SET_MEDIA_VOLUME to SetMediaVolumeExecutor(appContext),
        ToolNames.FITNESS_INSIGHTS to FitnessInsightsExecutor(appContext),
        ToolNames.DEVICE_STATUS_QUERY to DeviceStatusQueryExecutor(),
        ToolNames.BLUETOOTH_STATUS_QUERY to BluetoothStatusQueryExecutor(appContext),
        ToolNames.BLUETOOTH_ON to BluetoothOnExecutor(appContext),
        ToolNames.BLUETOOTH_OFF to BluetoothOffExecutor(appContext),
        ToolNames.WIFI_STATUS_QUERY to WifiStatusQueryExecutor(appContext),
        ToolNames.WIFI_ON to WifiOnExecutor(appContext),
        ToolNames.WIFI_OFF to WifiOffExecutor(appContext),
        ToolNames.WIFI_CONNECT to WifiConnectExecutor(appContext),
        ToolNames.READ_PRESCRIPTION to ReadPrescriptionExecutor(appContext),
        ToolNames.SET_MEDICATION_SCHEDULE to SetMedicationScheduleExecutor(appContext),
        ToolNames.DELETE_MEDICATION_SCHEDULE to DeleteMedicationScheduleExecutor(appContext),
        ToolNames.SCHEDULE_DELAYED_CALL to ScheduleDelayedCallExecutor(appContext),
        // AGENTOS_CAMERA_PLAN.md
        ToolNames.OPEN_CAMERA to com.agentos.app.camera.OpenCameraExecutor(appContext),
        ToolNames.OPEN_GALLERY to com.agentos.app.camera.OpenGalleryExecutor(appContext),
        // AGENTOS_HEALTH_FITNESS_PLAN.md
        ToolNames.START_WORKOUT to com.agentos.app.health.StartWorkoutExecutor(appContext),
        ToolNames.STOP_WORKOUT to com.agentos.app.health.StopWorkoutExecutor(appContext),
        ToolNames.LOG_WORKOUT to com.agentos.app.health.LogWorkoutExecutor(appContext),
        ToolNames.LOG_SLEEP to com.agentos.app.health.LogSleepExecutor(appContext),
        ToolNames.WORKOUT_RECOMMENDATION to com.agentos.app.health.WorkoutRecommendationExecutor(appContext),
        ToolNames.FITNESS_PROGRESS to com.agentos.app.health.FitnessProgressExecutor(appContext),
        ToolNames.SET_FITNESS_GOAL to com.agentos.app.health.SetFitnessGoalExecutor(appContext),
        ToolNames.CONNECT_HEART_RATE_MONITOR to com.agentos.app.health.ConnectHeartRateMonitorExecutor(appContext),
        ToolNames.SYNC_FITNESS_TRACKER to com.agentos.app.health.SyncFitnessTrackerExecutor(appContext),
        ToolNames.HEART_RATE_QUERY to com.agentos.app.health.HeartRateQueryExecutor(appContext),
        ToolNames.SLEEP_SUMMARY to com.agentos.app.health.SleepSummaryExecutor(appContext),
        ToolNames.OPEN_HEALTH to com.agentos.app.health.OpenHealthExecutor(appContext),
        ToolNames.OPEN_PLACES to com.agentos.app.ui.map.OpenPlacesExecutor(appContext),
        ToolNames.ANSWER_QUESTION to com.agentos.app.assistant.AnswerQuestionExecutor(appContext),
        ToolNames.UNSUPPORTED_REQUEST to com.agentos.app.assistant.UnsupportedRequestExecutor(appContext),
        ToolNames.LIST_FEATURE_REQUESTS to com.agentos.app.assistant.ListFeatureRequestsExecutor(appContext),
        ToolNames.OPEN_WEBSITE to com.agentos.app.web.OpenWebsiteExecutor(appContext),
        ToolNames.WEB_SEARCH to com.agentos.app.web.WebSearchExecutor(appContext),
        ToolNames.BROWSER_CONTROL to com.agentos.app.web.BrowserControlExecutor(appContext),
        ToolNames.READ_WEB_PAGE to com.agentos.app.web.ReadWebPageExecutor(appContext),
        ToolNames.SUMMARIZE_WEB_PAGE to com.agentos.app.web.SummarizeWebPageExecutor(appContext),
        ToolNames.SHARE_WEB_PAGE to com.agentos.app.web.ShareWebPageExecutor(appContext),
        ToolNames.FIND_IN_PAGE to com.agentos.app.web.FindInPageExecutor(appContext),
        ToolNames.CLEAR_BROWSING_DATA to com.agentos.app.web.ClearBrowsingDataExecutor(appContext),
        ToolNames.OPEN_PROFILE to com.agentos.app.profile.OpenProfileExecutor(appContext),
        ToolNames.PLAN_WORKOUT_SLOT to com.agentos.app.health.PlanWorkoutSlotExecutor(appContext),
        ToolNames.PLAN_WAKE_TIME to com.agentos.app.health.PlanWakeTimeExecutor(appContext),
        ToolNames.PLAY_WORKOUT_MUSIC to com.agentos.app.health.PlayWorkoutMusicExecutor(appContext),
        ToolNames.CONFIRM_HEALTH_PRECAUTION to com.agentos.app.health.ConfirmHealthPrecautionExecutor(appContext),
        // AGENTOS_NUTRITION_PLAN.md Phase 0/1
        ToolNames.SET_BODY_PROFILE to com.agentos.app.nutrition.SetBodyProfileExecutor(appContext),
        ToolNames.NUTRITION_TODAY to com.agentos.app.nutrition.NutritionTodayExecutor(appContext),
        ToolNames.SCAN_FOOD to com.agentos.app.nutrition.ScanFoodExecutor(appContext),
        ToolNames.LOG_MEAL to com.agentos.app.nutrition.LogMealExecutor(appContext),
        ToolNames.DELETE_MEAL to com.agentos.app.nutrition.DeleteMealExecutor(appContext),
        ToolNames.ENTER_FOOD_LABEL to com.agentos.app.nutrition.EnterFoodLabelExecutor(appContext),
        ToolNames.LOG_FOOD_ITEMS to com.agentos.app.nutrition.LogFoodItemsExecutor(appContext),
        ToolNames.CONFIRM_MEAL to com.agentos.app.nutrition.ConfirmMealExecutor(appContext),
        ToolNames.CAPTURE_MEAL_PHOTO to com.agentos.app.nutrition.CaptureMealPhotoExecutor(appContext),
        ToolNames.PORTION_ADVICE to com.agentos.app.nutrition.PortionAdviceExecutor(appContext),
        ToolNames.CLEAR_HEALTH_PRECAUTIONS to com.agentos.app.health.ClearHealthPrecautionsExecutor(appContext),
    )

    /** Sanity check: every implemented executor has a matching catalog entry. */
    fun verifyAgainstCatalog(appContext: Context): List<String> =
        create(appContext).keys.filterNot { ToolCatalog.specs.containsKey(it) }
}
