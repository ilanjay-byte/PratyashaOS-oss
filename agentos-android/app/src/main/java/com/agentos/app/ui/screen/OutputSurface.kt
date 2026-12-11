package com.agentos.app.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.clickable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.data.MedicationScheduleEntity
import com.agentos.app.data.ScheduledIntentEntity
import com.agentos.app.home.HomeSummaryState
import com.agentos.app.home.ReminderAlarm
import com.agentos.app.home.ReminderEvent
import com.agentos.app.proactive.PrescriptionReading
import com.agentos.app.ui.screen.cards.ErrorCard
import com.agentos.app.ui.screen.cards.GenericResultCard
import com.agentos.app.ui.screen.cards.MessageListCard
import com.agentos.app.ui.screen.cards.NoticeCard
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import com.agentos.core.AgentUiState
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun OutputSurface(
    uiState: AgentUiState,
    listState: LazyListState,
    onDismissResult: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenPhoto: (List<String>, Int) -> Unit = { _, _ -> },
    homeSummary: HomeSummaryState = HomeSummaryState(),
    isReminderDismissed: (String) -> Boolean = { false },
    onOpenAlarm: (ReminderAlarm) -> Unit = {},
    onSuspendAlarm: (ReminderAlarm) -> Unit = {},
    onSuspendEvent: (ReminderEvent) -> Unit = {},
    onDeleteEvent: (ReminderEvent) -> Unit = {},
    onExpandMissedCalls: () -> Unit = {},
    onExpandUnreadMessages: () -> Unit = {},
    onDismissMissedCalls: () -> Unit = {},
    onDismissUnreadMessages: () -> Unit = {},
    onClearNotifications: () -> Unit = {},
    onClearMessages: () -> Unit = {},
    onApproveSuggestion: (ScheduledIntentEntity) -> Unit = {},
    onDismissSuggestion: (ScheduledIntentEntity) -> Unit = {},
    onDeleteMedicationSchedule: (MedicationScheduleEntity) -> Unit = {},
    prescriptionReading: PrescriptionReading.Status? = null,
    foodPortion: com.agentos.app.nutrition.PendingFoodPortion.Pending? = null,
    onLogFood: (foodId: String, portion: String?, amount: Double?) -> Unit = { _, _, _ -> },
    onDismissFood: () -> Unit = {},
    manualLabel: com.agentos.app.nutrition.PendingManualLabel.Pending? = null,
    onSaveManualLabel: (Map<String, String>) -> Unit = {},
    onDismissManualLabel: () -> Unit = {},
    mealDraft: com.agentos.app.nutrition.PendingMealDraft.Draft? = null,
    onLogMealDraft: (items: String, names: String, mealType: String?, photoPath: String?) -> Unit = { _, _, _, _ -> },
    onDismissMealDraft: () -> Unit = {},
    onSuggestion: (String) -> Unit = {},
    onCancelRequest: () -> Unit = {},
    onAnswerSuggestion: (ScheduledIntentEntity, com.agentos.app.ui.screen.briefing.BriefingCardModel.Answer) -> Unit = { _, _ -> },
    onAskExample: (String) -> Unit = {},
    onFillExample: (String) -> Unit = {},
) {
    val dashboardVisible = uiState.result == null && uiState.error == null && uiState.notice == null

    var pickingBackground by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (pickingBackground) com.agentos.app.ui.background.BackgroundPickerSheet(onClose = { pickingBackground = false })

    Column(modifier.fillMaxSize()) {
        Header(onChangeBackground = { pickingBackground = true })

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 130.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // A request in flight (typed, or spoken once transcribed): never a silent wait.
            if (uiState.thinking && !uiState.listening) {
                item(key = "processing") {
                    com.agentos.app.ui.screen.cards.ProcessingCard(
                        uiState.transcript, uiState.progress, onCancelRequest,
                        liveText = com.agentos.app.ai.LiveAnswer.text.collectAsState().value,
                    )
                }
            }

            if (prescriptionReading != null) {
                item(key = "prescription_reading") { PrescriptionReadingSummary(prescriptionReading) }
            }
            // Dashboard, idle only — inside the scrollable list (not a fixed-height sibling
            // above it) so it respects the same bottom contentPadding that keeps every other
            // item clear of the bottom-floating IntentBar/SuggestionChips, and scrolls along
            // with everything else instead of overflowing off-screen when there's a lot to show.
            // Look-and-feel pass 2026-12-04, direction A "Briefing". With something pending: a
            // strip of today's essentials, then "Needs you" cards. With nothing pending: a 2×2
            // "Today" grid and example requests, so the screen is never an empty middle.
            if (dashboardVisible) {
                val pending = homeSummary.pendingSuggestions
                val alarm = homeSummary.nextAlarm?.takeIf { !isReminderDismissed("alarm:${it.triggerMillis}") }
                if (pending.isNotEmpty()) {
                    item(key = "today_strip") {
                        com.agentos.app.ui.screen.briefing.TodayStrip(
                            today = homeSummary.today,
                            nextAlarm = alarm,
                            leaveBy = pending.firstNotNullOfOrNull { com.agentos.app.ui.screen.briefing.leaveByLabel(it) },
                            onOpenAlarm = onOpenAlarm,
                        )
                    }
                    item(key = "needs_you") {
                        com.agentos.app.ui.screen.briefing.NeedsYouSection(
                            suggestions = pending,
                            onApprove = onApproveSuggestion,
                            onDismiss = onDismissSuggestion,
                            onAnswer = onAnswerSuggestion,
                        )
                    }
                }
                item(key = "notifications") {
                    NotificationsSummary(
                        missedCallCount = homeSummary.missedCallCount,
                        unreadMessageCount = homeSummary.unreadMessageCount,
                        isDismissed = isReminderDismissed,
                        onExpandMissedCalls = onExpandMissedCalls,
                        onExpandUnreadMessages = onExpandUnreadMessages,
                        onDismissMissedCalls = onDismissMissedCalls,
                        onDismissUnreadMessages = onDismissUnreadMessages,
                    )
                }
                if (pending.isEmpty()) {
                    item(key = "today_grid") {
                        com.agentos.app.ui.screen.briefing.TodayGrid(
                            today = homeSummary.today,
                            nextAlarm = alarm,
                            nextEvent = homeSummary.upcomingEvents.firstOrNull { !isReminderDismissed("event:${it.eventId}") },
                            onOpenAlarm = onOpenAlarm,
                        )
                    }
                }
                // The alarm is a tile now; events keep their rows for snooze and delete.
                item(key = "reminders") {
                    RemindersSummary(
                        nextAlarm = null,
                        events = homeSummary.upcomingEvents,
                        isDismissed = isReminderDismissed,
                        onOpenAlarm = onOpenAlarm,
                        onSuspendAlarm = onSuspendAlarm,
                        onSuspendEvent = onSuspendEvent,
                        onDeleteEvent = onDeleteEvent,
                    )
                }
                item(key = "medications") {
                    MedicationScheduleSummary(
                        schedules = homeSummary.activeMedicationSchedules,
                        onDelete = onDeleteMedicationSchedule,
                    )
                }
            }

            uiState.result?.let { result ->
                item(key = "result") {
                    // message_log_query(filter="unread") gets the real list+clear card; every
                    // other domain/action keeps the single collapsed-summary card. See
                    // MessageListCard's own kdoc.
                    if (result.messageEntries.isNotEmpty()) {
                        MessageListCard(result = result, onDismiss = onDismissResult, onClearAll = onClearMessages)
                    } else {
                        GenericResultCard(
                            result = result,
                            onDismiss = onDismissResult,
                            onOpenPhoto = onOpenPhoto,
                            onClearNotifications = onClearNotifications,
                        )
                    }
                }
            }

            if (uiState.result != null && uiState.suggestions.isNotEmpty()) {
                item(key = "result_follow_ups") {
                    com.agentos.app.ui.screen.cards.FollowUpChips(
                        uiState.suggestions, onSuggestion, Modifier.padding(top = 8.dp, start = 4.dp),
                    )
                }
            }

            // AGENTOS_NUTRITION_PLAN.md Phase 1 — below scan_food's result card, which ends with
            // "tap below"; stays while the user answers, independent of the result card.
            if (foodPortion != null) {
                item(key = "food_portion") { FoodPortionCard(foodPortion, onLog = onLogFood, onDismiss = onDismissFood) }
            }
            if (mealDraft != null) {
                item(key = "meal_draft") { MealDraftCard(mealDraft, onLog = onLogMealDraft, onDismiss = onDismissMealDraft) }
            }
            if (manualLabel != null) {
                item(key = "manual_label") { ManualLabelCard(manualLabel, onSave = onSaveManualLabel, onDismiss = onDismissManualLabel) }
            }

            uiState.error?.let { message ->
                item(key = "error") {
                    ErrorCard(message = message, onDismiss = onDismissResult, suggestions = uiState.suggestions, onSuggestion = onSuggestion)
                }
            }

            uiState.notice?.let { message ->
                item(key = "notice") {
                    NoticeCard(message = message, onDismiss = onDismissResult)
                }
            }

            if (dashboardVisible && homeSummary.pendingSuggestions.isEmpty()) {
                item(key = "you_could_ask") { com.agentos.app.ui.screen.briefing.YouCouldAsk(onTrigger = onAskExample, onFill = onFillExample) }
            }
        }
    }
}

@Composable
private fun Header(onChangeBackground: () -> Unit) {
    val dateLabel = remember { todayLabel() }
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { com.agentos.app.profile.UserProfileStore.load(context) }
    val name by com.agentos.app.profile.UserProfileStore.name.collectAsState()
    val greetingLabel = remember(name) { greetingLabel(name) }
    // Tapping the greeting opens Your profile (the phone owner's details, user level); the
    // button on the right changes the home background.
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 30.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            Modifier
                .weight(1f)
                // No ripple: its pressed/focused highlight stayed drawn behind the greeting after
                // returning from the profile, a lighter box the width of the text (F34, 2026-12-04).
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClickLabel = "Open your profile",
                ) { com.agentos.app.camera.SurfaceRequests.openProfile() }
                .padding(top = 4.dp),
        ) {
            Text(dateLabel, style = com.agentos.app.ui.theme.AgentType.Kicker, color = AgentColors.TextMuted)
            Text(
                greetingLabel,
                style = com.agentos.app.ui.theme.AgentType.Display,
                color = AgentColors.TextPrimary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        androidx.compose.material3.IconButton(onClick = onChangeBackground) {
            androidx.compose.material3.Icon(
                androidx.compose.material.icons.Icons.Outlined.Wallpaper,
                contentDescription = "Change home background",
                tint = AgentColors.TextMuted,
            )
        }
    }
}

private fun todayLabel(): String {
    val today = LocalDate.now()
    val weekday = today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    val month = today.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    return "$weekday, ${today.dayOfMonth} $month".uppercase(Locale.ENGLISH)
}

// Same "computed once per composition, not a live clock" simplification todayLabel() already
// makes — fine for a date label, and fine here too: a kiosk session crossing a boundary (e.g.
// still open at noon) just keeps that composition's greeting until the next natural recompose
// (any state change re-enters Header), not a ticking clock. Boundaries: 00:00-11:59 morning,
// 12:00-16:59 afternoon, 17:00-23:59 evening.
private fun greetingLabel(name: String?): String {
    val timeOfDay = when (LocalTime.now().hour) {
        in 0..11 -> "morning"
        in 12..16 -> "afternoon"
        else -> "evening"
    }
    return "Good $timeOfDay" + (name?.let { ", $it" } ?: "")
}
