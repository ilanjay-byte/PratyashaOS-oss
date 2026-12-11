package com.agentos.core.planning

import com.agentos.core.health.FitnessGoal
import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames

fun interface TaskGraphBuilder {
    /** Returns null if the intent's slots aren't enough to build a runnable plan. */
    fun build(intent: ClassifiedIntent): TaskGraph?

    /** Whether [domain]/[action] exists at all — false for an action the LLM invented. Lets a
     *  failed plan be told apart: "missing a detail" vs "no such thing" (IntentRecovery). */
    fun knows(domain: com.agentos.core.model.Domain, action: String): Boolean = true
}

/**
 * Maps a classified intent to the fixed pipeline of tool calls it requires — one plan per
 * domain/action pair currently supported (the trimmed Prototype scope in docs/ARCHITECTURE.md).
 * Most plans here are a single node; `make_call` is one of a few exceptions that chain a
 * resolution node into the real action via [ToolCall.dependsOn].
 */
class RuleBasedTaskGraphBuilder : TaskGraphBuilder {
    override fun knows(domain: Domain, action: String): Boolean = "${domain.name}/$action" in KNOWN_ACTIONS

    companion object {
        /** Every domain/action [build] has a case for (kept in step by RuleBasedTaskGraphBuilderKnownActionsTest). */
        val KNOWN_ACTIONS: Set<String> = setOf(
        "CALENDAR/calendar_read",
        "CALENDAR/calendar_write",
        "CAMERA/camera_capabilities",
        "CAMERA/camera_ocr",
        "CAMERA/open_camera",
        "CAMERA/open_gallery",
        "CAMERA/read_prescription",
        "CAMERA/scan_document",
        "CAMERA/view_photos",
        "CLOCK/cancel_alarm",
        "CLOCK/next_alarm_query",
        "CLOCK/set_alarm",
        "CLOCK/set_timer",
        "CONNECTIVITY/bluetooth_off",
        "CONNECTIVITY/bluetooth_on",
        "CONNECTIVITY/bluetooth_status_query",
        "CONNECTIVITY/wifi_connect",
        "CONNECTIVITY/wifi_off",
        "CONNECTIVITY/wifi_on",
        "CONNECTIVITY/wifi_status_query",
        "CONTACTS/delete_contact",
        "CONTACTS/read_contacts",
        "CONTACTS/save_contact",
        "CONTACTS/update_contact",
        "DEVICE/device_status_query",
        "DEVICE/set_medication_schedule",
        "FITNESS/clear_health_precautions",
        "FITNESS/connect_heart_rate_monitor",
        "FITNESS/fitness_insights",
        "FITNESS/fitness_progress",
        "FITNESS/heart_rate_query",
        "FITNESS/sleep_summary",
        "FITNESS/open_health",
        "LOCATION/open_places",
        "DEVICE/open_profile",
        "FITNESS/log_sleep",
        "FITNESS/log_workout",
        "FITNESS/log_meal",
        "FITNESS/log_food_items",
        "FITNESS/capture_meal_photo",
        "FITNESS/portion_advice",
        "FITNESS/meal_then_dessert",
        "FITNESS/delete_meal",
        "FITNESS/nutrition_today",
        "FITNESS/scan_food",
        "FITNESS/set_body_profile",
        "FITNESS/schedule_workout",
        "FITNESS/set_fitness_goal",
        "FITNESS/sleep_alarm",
        "FITNESS/start_workout",
        "FITNESS/stop_workout",
        "FITNESS/sync_fitness_tracker",
        "FITNESS/workout_recommendation",
        "FITNESS/workout_with_music",
        "LOCATION/get_location",
        "LOCATION/open_navigation",
        "LOCATION/traffic_insights",
        "LOCATION/save_named_place",
        "MEDIA/archive_genre_query",
        "MEDIA/pause_media",
        "MEDIA/play_archive_media",
        "MEDIA/play_local_music",
        "MEDIA/play_iptv_media",
        "ASSISTANT/answer_question",
        "ASSISTANT/list_feature_requests",
        "ASSISTANT/unsupported_request",
        "WEB/browser_control",
        "WEB/clear_browsing_data",
        "WEB/find_in_page",
        "WEB/open_website",
        "WEB/read_web_page",
        "WEB/share_web_page",
        "WEB/summarize_web_page",
        "WEB/web_search",
        "MEDIA/resume_media",
        "MEDIA/set_media_volume",
        "MEDIA/skip_media",
        "MEDIA/stop_media",
        "MEMORY/memory_search",
        "MESSAGING/conversation_query",
        "MESSAGING/delete_message_thread",
        "MESSAGING/message_log_query",
        "MESSAGING/read_message_and_call_back",
        "MESSAGING/reply_to_last_message",
        "MESSAGING/send_location",
        "MESSAGING/send_sms",
        "MESSAGING/send_sms_and_schedule_call",
        "NOTIFICATIONS/clear_notifications",
        "NOTIFICATIONS/list_muted_suggestions",
        "NOTIFICATIONS/mute_suggestions",
        "NOTIFICATIONS/read_notifications",
        "NOTIFICATIONS/unmute_suggestions",
        "TELEPHONY/answer_call",
        "TELEPHONY/block_and_delete_thread",
        "TELEPHONY/block_number",
        "TELEPHONY/callback_last_call",
        "TELEPHONY/caller_id_lookup",
        "TELEPHONY/call_log_query",
        "TELEPHONY/decline_call_with_message",
        "TELEPHONY/hold_call",
        "TELEPHONY/make_call",
        "TELEPHONY/make_call_and_save_contact",
        "TELEPHONY/merge_calls",
        "TELEPHONY/mute_call",
        "TELEPHONY/reject_call",
        "TELEPHONY/resume_call",
        "TELEPHONY/send_dtmf",
        "TELEPHONY/silence_unknown_callers",
        "TELEPHONY/speakerphone_off",
        "TELEPHONY/speakerphone_on",
        "TELEPHONY/stop_silencing_unknown_callers",
        "TELEPHONY/unmute_call",
        "TELEPHONY/who_called_and_texted",
        )
    }

    override fun build(intent: ClassifiedIntent): TaskGraph? = when (intent.domain to intent.action) {
        // 2 nodes: "resolve_contact" turns a contact name into a real number
        // (clarifying if several match) or passes a raw number straight through; its
        // resolution flows into "call" via the same dependsOn context-merge
        // resolve_last_message_sender -> reply_to_last_message uses below. See ResolveContactTool.
        // "sim" (Telephony Tier 1, 2026-09-01 — "call X on SIM 2") is its own node param, not
        // something resolve_contact could ever produce — it's part of the utterance ("on SIM
        // 2"), not the target's own resolution. See RuleBasedIntentClassifier's make_call rule /
        // MakeCallExecutor's real PhoneAccountHandle resolution.
        Domain.TELEPHONY to "make_call" -> intent.slots["target"]?.let { target ->
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                        params = mapOf("target" to target), includeInSummary = false,
                    ),
                    ToolCall(
                        id = "call", toolName = ToolNames.MAKE_CALL, dependsOn = listOf("resolve_contact"),
                        params = buildMap { intent.slots["sim"]?.let { put("sim", it) } },
                    ),
                ),
            )
        }

        // Compound plan: "call X and add/save it to contacts as Y" — 3 nodes. Same
        // resolve_contact -> call pair as plain make_call above, plus a third, independent
        // save_contact node that still runs after them (list order + the flat, cumulative
        // `context` map in TaskGraphExecution mean it automatically sees resolve_contact's
        // resolved "number", not just its own dependsOn declaration — the dependsOn here is for
        // correctness-of-intent/ordering-safety, not strictly required for the value to flow).
        // This is the first multi-instruction (compound) plan in the builder — see
        // RuleBasedIntentClassifier's matching regex for why "and save/add ... as ..." doesn't
        // get swallowed by send_sms's message-body capture or another domain's rule.
        Domain.TELEPHONY to "make_call_and_save_contact" -> {
            val target = intent.slots["target"]
            val contactName = intent.slots["contactName"]
            if (target != null && contactName != null) {
                TaskGraph(
                    listOf(
                        ToolCall(
                            id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                            params = mapOf("target" to target), includeInSummary = false,
                        ),
                        ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, dependsOn = listOf("resolve_contact")),
                        ToolCall(
                            id = "save_contact", toolName = ToolNames.SAVE_CONTACT,
                            params = mapOf("name" to contactName), dependsOn = listOf("resolve_contact"),
                        ),
                    ),
                )
            } else null
        }

        Domain.TELEPHONY to "caller_id_lookup" -> intent.slots["number"]?.let { number ->
            TaskGraph(listOf(ToolCall(id = "caller_id", toolName = ToolNames.CALLER_ID_LOOKUP, params = mapOf("number" to number))))
        }

        Domain.TELEPHONY to "block_number" -> intent.slots["number"]?.let { number ->
            TaskGraph(listOf(ToolCall(id = "block", toolName = ToolNames.BLOCK_NUMBER, params = mapOf("number" to number))))
        }

        // 3 nodes: "block Priya and delete our message thread" — AGENTOS_FEATURE_BACKLOG.md's
        // own named compound demo. Unlike plain block_number above, "target" may be a contact
        // name here, so both block and delete_thread depend on resolve_contact instead of
        // taking "number" as a static param — same "one resolve, independent dependents" shape
        // who_called_and_texted/send_sms_and_schedule_call use.
        Domain.TELEPHONY to "block_and_delete_thread" -> intent.slots["target"]?.let { target ->
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                        params = mapOf("target" to target), includeInSummary = false,
                    ),
                    ToolCall(id = "block", toolName = ToolNames.BLOCK_NUMBER, dependsOn = listOf("resolve_contact")),
                    ToolCall(id = "delete_thread", toolName = ToolNames.DELETE_MESSAGE_THREAD, dependsOn = listOf("resolve_contact")),
                ),
            )
        }

        // No slots — there's exactly one ringing call these can mean, same "nothing to
        // parameterize" shape as CANCEL_ALARM elsewhere in this builder.
        Domain.TELEPHONY to "answer_call" -> TaskGraph(listOf(ToolCall(id = "answer", toolName = ToolNames.ANSWER_CALL)))
        Domain.TELEPHONY to "reject_call" -> TaskGraph(listOf(ToolCall(id = "reject", toolName = ToolNames.REJECT_CALL)))

        // 4 single-node, no-param graphs — Telephony Tier 1 in-call audio controls (2026-09-01),
        // real AudioManager transport for an active call, same shape as PAUSE_MEDIA/RESUME_MEDIA/
        // STOP_MEDIA/SKIP_MEDIA above. See CallAudioExecutors.kt.
        Domain.TELEPHONY to "mute_call" -> TaskGraph(listOf(ToolCall(id = "mute", toolName = ToolNames.MUTE_CALL)))
        Domain.TELEPHONY to "unmute_call" -> TaskGraph(listOf(ToolCall(id = "unmute", toolName = ToolNames.UNMUTE_CALL)))
        Domain.TELEPHONY to "speakerphone_on" -> TaskGraph(listOf(ToolCall(id = "speaker_on", toolName = ToolNames.SPEAKERPHONE_ON)))
        Domain.TELEPHONY to "speakerphone_off" -> TaskGraph(listOf(ToolCall(id = "speaker_off", toolName = ToolNames.SPEAKERPHONE_OFF)))
        // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2, Phase 3 — same single-node shape as the
        // mute/speakerphone graphs right above.
        Domain.TELEPHONY to "hold_call" -> TaskGraph(listOf(ToolCall(id = "hold", toolName = ToolNames.HOLD_CALL)))
        Domain.TELEPHONY to "resume_call" -> TaskGraph(listOf(ToolCall(id = "resume", toolName = ToolNames.RESUME_CALL)))
        Domain.TELEPHONY to "merge_calls" -> TaskGraph(listOf(ToolCall(id = "merge", toolName = ToolNames.MERGE_CALLS)))
        Domain.TELEPHONY to "send_dtmf" -> intent.slots["digits"]?.takeIf { it.isNotBlank() }?.let { digits ->
            TaskGraph(listOf(ToolCall(id = "dtmf", toolName = ToolNames.SEND_DTMF, params = mapOf("digits" to digits))))
        }
        Domain.TELEPHONY to "silence_unknown_callers" ->
            TaskGraph(listOf(ToolCall(id = "silence_unknown", toolName = ToolNames.SILENCE_UNKNOWN_CALLERS)))
        Domain.TELEPHONY to "stop_silencing_unknown_callers" ->
            TaskGraph(listOf(ToolCall(id = "unsilence_unknown", toolName = ToolNames.STOP_SILENCING_UNKNOWN_CALLERS)))

        // 3 nodes: resolve_ringing_number turns "the call" into a real number (see
        // ResolveRingingNumberExecutor) before either dependent runs. reject_call's dependsOn
        // isn't strictly required for its own value flow (it takes no params) but fixes its
        // position in the topological order — it must fire right after resolving, before
        // send_sms's CONFIRM gate pauses execution, so the decline itself isn't held up behind
        // a sheet the user hasn't tapped yet. send_sms keeps its normal CONFIRM gate: by the
        // time it runs the call is already over, so there's no more urgency working against it,
        // unlike reject_call itself — same reasoning ANSWER_CALL/REJECT_CALL's SILENT gate in
        // ToolCatalog documents for why *those* two can't wait on a sheet.
        Domain.TELEPHONY to "decline_call_with_message" -> {
            val message = intent.slots["message"]?.ifBlank { null } ?: "Can't talk right now, I'll call you back."
            TaskGraph(
                listOf(
                    ToolCall(id = "resolve_ringing", toolName = ToolNames.RESOLVE_RINGING_NUMBER, includeInSummary = false),
                    ToolCall(id = "reject", toolName = ToolNames.REJECT_CALL, dependsOn = listOf("resolve_ringing")),
                    ToolCall(
                        id = "text",
                        toolName = ToolNames.SEND_SMS,
                        params = mapOf("message" to message),
                        dependsOn = listOf("resolve_ringing"),
                    ),
                ),
            )
        }

        // Read-only single node: "filter" slot ("missed"/"last"/"all") from
        // RuleBasedIntentClassifier's 3 call_log_query rules, defaulting to "all" for the
        // (currently unreachable, but harmless) case a caller builds this intent without one.
        Domain.TELEPHONY to "call_log_query" -> TaskGraph(
            listOf(
                ToolCall(
                    id = "call_log", toolName = ToolNames.CALL_LOG_QUERY,
                    params = mapOf("filter" to (intent.slots["filter"] ?: "all")),
                ),
            ),
        )

        // Cross-service compound: "who called me and did they text too?" — 2 nodes, both
        // SILENT/read-only, both shown to the user (ResultSynthesizer joins multiple results
        // with " · "). call_log_query(filter="last") already returns a "number" in its own
        // result, same key resolve_contact/resolve_last_caller emit — message_log_query reads
        // it straight off the usual dependsOn context-merge, no separate resolve node needed.
        Domain.TELEPHONY to "who_called_and_texted" -> TaskGraph(
            listOf(
                ToolCall(id = "call_log", toolName = ToolNames.CALL_LOG_QUERY, params = mapOf("filter" to "last")),
                ToolCall(id = "message_log", toolName = ToolNames.MESSAGE_LOG_QUERY, dependsOn = listOf("call_log")),
            ),
        )

        // 2 nodes: resolve_last_caller turns "them"/"that call" into the most recent call-log
        // entry's number (see ResolveLastCallerExecutor) before make_call runs — same
        // dependsOn context-merge pattern as resolve_contact -> make_call above. Unlike
        // decline_call_with_message's reject_call, make_call keeps its normal CONFIRM gate
        // here: this is a fresh outgoing call like any other, with none of the ringing-window
        // urgency that justified reject_call jumping ahead of its own gate.
        Domain.TELEPHONY to "callback_last_call" -> TaskGraph(
            listOf(
                ToolCall(id = "resolve_last_caller", toolName = ToolNames.RESOLVE_LAST_CALLER, includeInSummary = false),
                ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, dependsOn = listOf("resolve_last_caller")),
            ),
        )

        // 2 nodes: same resolve_contact -> action pattern as make_call above — "target" may be
        // a contact name or a raw number either way. Was a single node straight from the
        // classifier's slot until this review (2026-08-21): unlike make_call, send_sms had no
        // resolution step at all, so "text Priya saying ..." sent "Priya" itself as the
        // destination address and failed. See AGENTOS_FEATURE_BACKLOG.md.
        // Group send (2026-09-01): "text Priya and Rahul saying..." — parseRecipients splits the
        // classifier's single "target" slot (unchanged, still the whole raw recipient phrase)
        // into 2+ names/numbers. 1 recipient keeps the exact same 2-node "resolve_contact"/
        // "send" shape as ever (every other single-target compound in this file depends on those
        // exact ids); 2+ recipients gets one resolve/send PAIR per recipient, laid out
        // INTERLEAVED — [resolve_0, send_0, resolve_1, send_1, ...], each send_i depending only
        // on its own resolve_i, never on any other recipient's resolve node. This ordering is
        // load-bearing, not stylistic: TaskGraphExecution's `context` is one flat, cumulative map
        // across the whole plan (see its own kdoc) — resolve_1's "number" would silently
        // overwrite resolve_0's before send_0 ever read it if all resolves ran before all sends.
        // Interleaving guarantees send_i always consumes its own resolve_i's result before the
        // next recipient's resolve node ever runs and overwrites the shared "number" key. Every
        // send_i keeps its own normal CONFIRM gate (see SEND_SMS's ToolSpec) — a group send taps
        // through one confirm sheet per recipient, in order, same as any other SEND_SMS call;
        // this doesn't add or bypass any gate, just walks it N times.
        // 3 nodes: "text Priya saying I'm on my way and call her in 10 minutes" —
        // AGENTOS_FEATURE_BACKLOG.md's own named compound demo, unblocked by
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0's ScheduledIntent primitive (see
        // ToolNames.SCHEDULE_DELAYED_CALL's own kdoc for why the deferred call becomes a
        // real SUGGEST card rather than auto-executing). resolve_contact is shared plumbing
        // for both dependents, same "one resolve, independent dependents" shape
        // who_called_and_texted uses — send and schedule_call don't depend on each other,
        // only on the shared resolve.
        Domain.MESSAGING to "send_sms_and_schedule_call" -> {
            val target = intent.slots["target"]
            val message = intent.slots["message"]
            val delayMinutes = intent.slots["delayMinutes"]
            if (target != null && message != null && delayMinutes != null) {
                TaskGraph(
                    listOf(
                        ToolCall(
                            id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                            params = mapOf("target" to target), includeInSummary = false,
                        ),
                        ToolCall(
                            id = "send", toolName = ToolNames.SEND_SMS,
                            params = mapOf("message" to message), dependsOn = listOf("resolve_contact"),
                        ),
                        ToolCall(
                            id = "schedule_call", toolName = ToolNames.SCHEDULE_DELAYED_CALL,
                            params = mapOf("delayMinutes" to delayMinutes), dependsOn = listOf("resolve_contact"),
                        ),
                    ),
                )
            } else null
        }

        Domain.MESSAGING to "send_sms" -> {
            val message = intent.slots["message"]
            val recipients = intent.slots["target"]?.let(::parseRecipients).orEmpty()
            if (message == null || recipients.isEmpty()) {
                null
            } else if (recipients.size == 1) {
                TaskGraph(
                    listOf(
                        ToolCall(
                            id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                            params = mapOf("target" to recipients.single()), includeInSummary = false,
                        ),
                        ToolCall(
                            id = "send", toolName = ToolNames.SEND_SMS,
                            params = mapOf("message" to message), dependsOn = listOf("resolve_contact"),
                        ),
                    ),
                )
            } else {
                TaskGraph(
                    recipients.flatMapIndexed { i, recipient ->
                        listOf(
                            ToolCall(
                                id = "resolve_contact_$i", toolName = ToolNames.RESOLVE_CONTACT,
                                params = mapOf("target" to recipient), includeInSummary = false,
                            ),
                            ToolCall(
                                id = "send_$i", toolName = ToolNames.SEND_SMS,
                                params = mapOf("message" to message), dependsOn = listOf("resolve_contact_$i"),
                            ),
                        )
                    },
                )
            }
        }

        // Cross-service compound: "text Priya my location" — LOCATION read -> MESSAGING write, 3
        // nodes. resolve_contact and location are both internal plumbing (includeInSummary=
        // false, same reasoning as every other resolve_contact use above) that run independently
        // in either order; send depends on both and — unlike plain send_sms above — carries no
        // params of its own: "number" comes from resolve_contact, "message" comes straight off
        // get_location's own "message" output (a Maps-link string, see GetLocationExecutor), both
        // via the usual dependsOn context-merge. No new component tool needed — see
        // AGENTOS_FEATURE_BACKLOG.md's "compound-demo opportunity, not a gap in the tool itself".
        Domain.MESSAGING to "send_location" -> intent.slots["target"]?.let { target ->
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                        params = mapOf("target" to target), includeInSummary = false,
                    ),
                    ToolCall(id = "location", toolName = ToolNames.GET_LOCATION, includeInSummary = false),
                    ToolCall(
                        id = "send", toolName = ToolNames.SEND_SMS,
                        dependsOn = listOf("resolve_contact", "location"),
                    ),
                ),
            )
        }

        // Cross-service compound: "read my last message from X and call them back" — 3 nodes.
        // resolve_contact's "number" flows via the usual dependsOn context-merge into both
        // dependents, which don't depend on each other: message_log (read-only, shown to the
        // user) and call (make_call's normal CONFIRM gate — unaffected by being part of a
        // compound plan, same reasoning callback_last_call's own call node documents). Listed
        // in this order so message_log runs — and its result is available to show — before
        // call's CONFIRM sheet appears, not after.
        Domain.MESSAGING to "read_message_and_call_back" -> intent.slots["target"]?.let { target ->
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                        params = mapOf("target" to target), includeInSummary = false,
                    ),
                    ToolCall(id = "message_log", toolName = ToolNames.MESSAGE_LOG_QUERY, dependsOn = listOf("resolve_contact")),
                    ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, dependsOn = listOf("resolve_contact")),
                ),
            )
        }

        // Read-only single node: "filter" slot ("unread"/"last"/"all") from
        // RuleBasedIntentClassifier's 3 message_log_query rules, defaulting to "all" — same
        // shape as call_log_query above.
        Domain.MESSAGING to "message_log_query" -> TaskGraph(
            listOf(
                ToolCall(
                    id = "message_log", toolName = ToolNames.MESSAGE_LOG_QUERY,
                    params = mapOf("filter" to (intent.slots["filter"] ?: "all")),
                ),
            ),
        )

        // 2 nodes: same resolve_contact -> action pattern as message_log_query's own
        // read_message_and_call_back above — AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2.
        Domain.MESSAGING to "conversation_query" -> intent.slots["target"]?.let { target ->
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                        params = mapOf("target" to target), includeInSummary = false,
                    ),
                    ToolCall(id = "conversation", toolName = ToolNames.CONVERSATION_QUERY, dependsOn = listOf("resolve_contact")),
                ),
            )
        }

        // Same 2-node shape — standalone delete, distinct from block_and_delete_thread's own
        // 3-node compound above (which adds block_number as a second dependent of the same
        // resolve).
        Domain.MESSAGING to "delete_message_thread" -> intent.slots["target"]?.let { target ->
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                        params = mapOf("target" to target), includeInSummary = false,
                    ),
                    ToolCall(id = "delete_thread", toolName = ToolNames.DELETE_MESSAGE_THREAD, dependsOn = listOf("resolve_contact")),
                ),
            )
        }

        // mark_messages_read has no TaskGraphBuilder case, deliberately — same
        // button-only/submitDirectAction-only shape as delete_calendar_event/
        // delete_call_log_entry (neither has a builder case or classifier rule either). See
        // MarkMessagesReadExecutor / AgentOSScreen's "Clear all" wiring.

        // 2 nodes: resolve_last_message_sender turns "that"/"the last text" into the most
        // recent inbound SMS's sender address (see ResolveLastMessageSenderExecutor) before
        // send runs — same dependsOn context-merge pattern as resolve_last_caller -> call
        // above. send_sms keeps its normal CONFIRM gate: replying to a text has none of
        // decline_call_with_message's live-ringing-window urgency.
        Domain.MESSAGING to "reply_to_last_message" -> intent.slots["message"]?.let { message ->
            TaskGraph(
                listOf(
                    ToolCall(id = "resolve_last_message_sender", toolName = ToolNames.RESOLVE_LAST_MESSAGE_SENDER, includeInSummary = false),
                    ToolCall(
                        id = "send", toolName = ToolNames.SEND_SMS,
                        params = mapOf("message" to message), dependsOn = listOf("resolve_last_message_sender"),
                    ),
                ),
            )
        }

        Domain.CLOCK to "set_alarm" -> {
            val hour = intent.slots["hour"]
            val minute = intent.slots["minute"]
            if (hour != null && minute != null) {
                val params = buildMap {
                    put("hour", hour)
                    put("minute", minute)
                    intent.slots["message"]?.let { put("message", it) }
                }
                TaskGraph(listOf(ToolCall(id = "alarm", toolName = ToolNames.SET_ALARM, params = params)))
            } else null
        }

        Domain.CLOCK to "cancel_alarm" -> TaskGraph(listOf(ToolCall(id = "alarm", toolName = ToolNames.CANCEL_ALARM)))

        Domain.CLOCK to "set_timer" -> intent.slots["seconds"]?.let { seconds ->
            TaskGraph(listOf(ToolCall(id = "timer", toolName = ToolNames.SET_TIMER, params = mapOf("seconds" to seconds))))
        }

        Domain.CLOCK to "next_alarm_query" -> TaskGraph(listOf(ToolCall(id = "next_alarm", toolName = ToolNames.NEXT_ALARM_QUERY)))

        Domain.CONTACTS to "read_contacts" -> intent.slots["query"]?.let { query ->
            TaskGraph(listOf(ToolCall(id = "contacts", toolName = ToolNames.READ_CONTACTS, params = mapOf("query" to query))))
        }

        Domain.CONTACTS to "save_contact" -> {
            val number = intent.slots["number"]
            val name = intent.slots["name"]
            if (number != null && name != null) {
                TaskGraph(
                    listOf(
                        ToolCall(
                            id = "save_contact", toolName = ToolNames.SAVE_CONTACT,
                            params = mapOf("number" to number, "name" to name),
                        ),
                    ),
                )
            } else null
        }

        // 2 nodes: same resolve_contact -> action pattern as make_call/send_sms above.
        // delete_contact's own params are empty — it receives "contactId" purely via the
        // context-merge from resolve_contact's result.
        Domain.CONTACTS to "delete_contact" -> intent.slots["target"]?.let { target ->
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                        params = mapOf("target" to target), includeInSummary = false,
                    ),
                    ToolCall(id = "delete_contact", toolName = ToolNames.DELETE_CONTACT, dependsOn = listOf("resolve_contact")),
                ),
            )
        }

        // Same 2-node shape as delete_contact — "newNumber"/"newName" are update_contact's own
        // declared params (whichever the classifier rule captured), "contactId" flows in via
        // the usual context-merge. UpdateContactExecutor requires at least one of the two.
        Domain.CONTACTS to "update_contact" -> intent.slots["target"]?.let { target ->
            val newNumber = intent.slots["newNumber"]
            val newName = intent.slots["newName"]
            if (newNumber != null || newName != null) {
                TaskGraph(
                    listOf(
                        ToolCall(
                            id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                            params = mapOf("target" to target), includeInSummary = false,
                        ),
                        ToolCall(
                            id = "update_contact", toolName = ToolNames.UPDATE_CONTACT,
                            params = buildMap {
                                newNumber?.let { put("newNumber", it) }
                                newName?.let { put("newName", it) }
                            },
                            dependsOn = listOf("resolve_contact"),
                        ),
                    ),
                )
            } else null
        }

        Domain.CALENDAR to "calendar_read" -> TaskGraph(listOf(ToolCall(id = "calendar", toolName = ToolNames.CALENDAR_READ)))

        // Parses an explicit date/time when the utterance actually said one, in either natural
        // phrasing — "add dentist to my calendar tomorrow at 3pm" (DateTimePhraseParser finds
        // it in the classifier's "when" slot) or "add dentist tomorrow at 3pm to my calendar"
        // (embedded in "title" itself, so it's tried second and its own remainingText becomes
        // the real title). Falls back to "starting now, 1 hour" only when neither source
        // contains a recognizable date/time — previously that was the *only* behavior, always,
        // silently overriding whatever the user actually said. See AGENTOS_FEATURE_BACKLOG.md.
        Domain.CALENDAR to "calendar_write" -> intent.slots["title"]?.let { rawTitle ->
            val now = System.currentTimeMillis()
            val fromWhen = intent.slots["when"]?.takeIf { it.isNotBlank() }?.let { DateTimePhraseParser.parse(it, now) }
            val parsed = fromWhen ?: DateTimePhraseParser.parse(rawTitle, now)
            // Only swap in the stripped-down title when the date/time was embedded *inside*
            // it (fromWhen null, parsed non-null) — when "when" itself matched, "title" was
            // never touched and stays exactly as captured.
            val title = cleanEventTitle(if (fromWhen == null) parsed?.remainingText ?: rawTitle else rawTitle)
            val startMillis = parsed?.startMillis ?: now
            val endMillis = parsed?.endMillis ?: (now + 60 * 60 * 1000)
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "calendar",
                        toolName = ToolNames.CALENDAR_WRITE,
                        params = mapOf(
                            "title" to title,
                            "startMillis" to startMillis.toString(),
                            "endMillis" to endMillis.toString(),
                        ),
                    ),
                ),
            )
        }

        Domain.LOCATION to "get_location" -> TaskGraph(listOf(ToolCall(id = "location", toolName = ToolNames.GET_LOCATION)))
        // AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 1 — resolve_place -> open_navigation,
        // same 2-node shape resolve_contact -> make_call already uses.
        Domain.LOCATION to "open_navigation" -> intent.slots["target"]?.takeIf { it.isNotBlank() }?.let { target ->
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "resolve_place", toolName = ToolNames.RESOLVE_PLACE,
                        params = mapOf("target" to target), includeInSummary = false,
                    ),
                    ToolCall(id = "navigate", toolName = ToolNames.OPEN_NAVIGATION, dependsOn = listOf("resolve_place")),
                ),
            )
        }

        // resolve_place -> traffic_insights, like open_navigation; "by" rides along.
        Domain.LOCATION to "traffic_insights" -> intent.slots["target"]?.takeIf { it.isNotBlank() }?.let { target ->
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "resolve_place", toolName = ToolNames.RESOLVE_PLACE,
                        params = mapOf("target" to target), includeInSummary = false,
                    ),
                    ToolCall(
                        id = "traffic", toolName = ToolNames.TRAFFIC_INSIGHTS, dependsOn = listOf("resolve_place"),
                        params = intent.slots["by"]?.takeIf { it.isNotBlank() }?.let { mapOf("by" to it) } ?: emptyMap(),
                    ),
                ),
            )
        }

        // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1 — one-node graph; lat/lng come
        // from AgentContext.location at execution time, not a slot, so there's nothing to
        // resolve first (unlike open_navigation's resolve_place -> navigate shape above).
        Domain.LOCATION to "save_named_place" -> intent.slots["label"]?.takeIf { it.isNotBlank() }?.let { label ->
            TaskGraph(listOf(ToolCall(id = "save_named_place", toolName = ToolNames.SAVE_NAMED_PLACE, params = mapOf("label" to label))))
        }

        Domain.NOTIFICATIONS to "read_notifications" ->
            TaskGraph(listOf(ToolCall(id = "notifications", toolName = ToolNames.READ_NOTIFICATIONS)))

        Domain.NOTIFICATIONS to "clear_notifications" ->
            TaskGraph(listOf(ToolCall(id = "clear_notifications", toolName = ToolNames.CLEAR_NOTIFICATIONS)))

        // Item 12 — mute needs a recognised category (an unknown one would silently mute
        // nothing); unmute/list without one still do something real (list what's muted).
        Domain.NOTIFICATIONS to "mute_suggestions" -> intent.slots["category"]?.let {
            single("mute", ToolNames.MUTE_SUGGESTIONS, mapOf("category" to it))
        } ?: single("muted", ToolNames.LIST_MUTED_SUGGESTIONS)
        Domain.NOTIFICATIONS to "unmute_suggestions" -> intent.slots["category"]?.let {
            single("unmute", ToolNames.UNMUTE_SUGGESTIONS, mapOf("category" to it))
        } ?: single("muted", ToolNames.LIST_MUTED_SUGGESTIONS)
        Domain.NOTIFICATIONS to "list_muted_suggestions" -> single("muted", ToolNames.LIST_MUTED_SUGGESTIONS)
        Domain.CAMERA to "scan_document" -> TaskGraph(listOf(ToolCall(id = "scan", toolName = ToolNames.SCAN_DOCUMENT)))
        Domain.CAMERA to "camera_ocr" -> TaskGraph(listOf(ToolCall(id = "ocr", toolName = ToolNames.CAMERA_OCR)))

        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — single node, same shape as
        // camera_ocr above; ReadPrescriptionExecutor does capture+OCR+parse+propose all
        // internally (see its own kdoc for why that's one tool, not a multi-node chain).
        Domain.CAMERA to "read_prescription" ->
            TaskGraph(listOf(ToolCall(id = "read_prescription", toolName = ToolNames.READ_PRESCRIPTION)))

        Domain.CAMERA to "camera_capabilities" ->
            TaskGraph(listOf(ToolCall(id = "camera_caps", toolName = ToolNames.CAMERA_CAPABILITIES)))

        // AGENTOS_CAMERA_PLAN.md
        Domain.CAMERA to "open_camera" -> single("camera", ToolNames.OPEN_CAMERA, intent.slots.filterKeys { it in setOf("mode", "lens", "requestedMode") })
        Domain.CAMERA to "open_gallery" -> single("gallery", ToolNames.OPEN_GALLERY, intent.slots.filterKeys { it == "album" })
        Domain.CAMERA to "view_photos" ->
            TaskGraph(listOf(ToolCall(id = "photos", toolName = ToolNames.VIEW_PHOTOS)))

        // play_media (Spotify/Jamendo picker) and play_video (Pixabay direct) task graphs
        // removed 2026-08-24 along with the tools themselves — see ToolNames.kt.

        // Single node, no resolve/clarify step —
        // naming "archive"/"archive.org" already resolved which provider to use. category
        // alone used to be required; ArchiveFacetParser can now also produce language/
        // composer/format from the same captured phrase (e.g. "tamil music composed by
        // Ilaiyaraaja in FLAC format" has no category at all) — at least one of
        // category/language/composer must be present, or there's nothing to search by.
        Domain.MEDIA to "play_archive_media" -> {
            val category = intent.slots["category"]
            val language = intent.slots["language"]
            val composer = intent.slots["composer"]
            val mediaType = intent.slots["mediaType"] ?: "music"
            // Too vague to search ("play a song", "some music"): ask, don't fail.
            if (language == null && composer == null && com.agentos.core.media.MusicQuery.isGeneric(category)) {
                TaskGraph(
                    listOf(
                        ToolCall(id = "choose", toolName = ToolNames.CHOOSE_MUSIC, includeInSummary = false, params = mapOf("mediaType" to mediaType)),
                        ToolCall(
                            id = "play_archive", toolName = ToolNames.PLAY_ARCHIVE_MEDIA, dependsOn = listOf("choose"),
                            params = buildMap { put("mediaType", mediaType); intent.slots["format"]?.let { put("format", it) } },
                        ),
                    ),
                )
            } else if (category != null || language != null || composer != null) {
                TaskGraph(
                    listOf(
                        ToolCall(
                            id = "play_archive", toolName = ToolNames.PLAY_ARCHIVE_MEDIA,
                            params = buildMap {
                                category?.let { put("category", it) }
                                language?.let { put("language", it) }
                                composer?.let { put("composer", it) }
                                intent.slots["format"]?.let { put("format", it) }
                                put("mediaType", intent.slots["mediaType"] ?: "music")
                            },
                        ),
                    ),
                )
            } else {
                null
            }
        }

        // The user's own songs — optional query; none means the whole library, shuffled.
        Domain.MEDIA to "play_local_music" -> TaskGraph(
            listOf(
                ToolCall(
                    id = "play_local", toolName = ToolNames.PLAY_LOCAL_MUSIC,
                    params = buildMap { intent.slots["query"]?.let { put("query", it) } },
                ),
            ),
        )

        // Single node, read-only — see ToolNames.kt.
        Domain.MEDIA to "archive_genre_query" -> intent.slots["language"]?.let { language ->
            TaskGraph(listOf(ToolCall(id = "genre_query", toolName = ToolNames.ARCHIVE_GENRE_QUERY, params = mapOf("language" to language))))
        }

        // Same shape as play_archive_media above — single node, no resolve/clarify. At least
        // one of category/country/language must be present (IptvConnector#search's own real
        // network fetch is driven by exactly one of those three, see its kdoc); channelName
        // alone isn't enough to pick a source playlist, so it's only ever added as an extra
        // filter param here, never the thing that satisfies this check by itself.
        Domain.MEDIA to "play_iptv_media" -> {
            val category = intent.slots["category"]
            val country = intent.slots["country"]
            val language = intent.slots["language"]
            if (category != null || country != null || language != null) {
                TaskGraph(
                    listOf(
                        ToolCall(
                            id = "play_iptv", toolName = ToolNames.PLAY_IPTV_MEDIA,
                            params = buildMap {
                                category?.let { put("category", it) }
                                country?.let { put("country", it) }
                                language?.let { put("language", it) }
                                intent.slots["channelName"]?.let { put("channelName", it) }
                                put("mediaType", intent.slots["mediaType"] ?: "video")
                            },
                        ),
                    ),
                )
            } else {
                null
            }
        }

        // 4 single-node, no-param graphs — real transport controls, see ToolNames.kt.
        Domain.MEDIA to "pause_media" -> TaskGraph(listOf(ToolCall(id = "pause", toolName = ToolNames.PAUSE_MEDIA)))
        Domain.MEDIA to "resume_media" -> TaskGraph(listOf(ToolCall(id = "resume", toolName = ToolNames.RESUME_MEDIA)))
        Domain.MEDIA to "stop_media" -> TaskGraph(listOf(ToolCall(id = "stop", toolName = ToolNames.STOP_MEDIA)))
        Domain.MEDIA to "skip_media" -> TaskGraph(listOf(ToolCall(id = "skip", toolName = ToolNames.SKIP_MEDIA)))

        // "level" (an absolute 0-10, from "set volume to N"/"mute") or "direction"
        // ("up"/"down", a one-step relative nudge) — RuleBasedIntentClassifier's 4
        // set_media_volume rules always produce exactly one of the two, never both.
        Domain.MEDIA to "set_media_volume" -> {
            val level = intent.slots["level"]
            val direction = intent.slots["direction"]
            if (level != null || direction != null) {
                TaskGraph(
                    listOf(
                        ToolCall(
                            id = "volume", toolName = ToolNames.SET_MEDIA_VOLUME,
                            params = buildMap {
                                level?.let { put("level", it) }
                                direction?.let { put("direction", it) }
                            },
                        ),
                    ),
                )
            } else null
        }

        Domain.MEMORY to "memory_search" -> intent.slots["query"]?.let { query ->
            TaskGraph(listOf(ToolCall(id = "recall", toolName = ToolNames.MEMORY_SEARCH, params = mapOf("query" to query))))
        }

        // AGENTOS_HEALTH_FITNESS_PLAN.md — single-node plans; slots are already normalized by
        // RuleBasedIntentClassifier (WorkoutType/Intensity names, minutes, decimal hours). A plan
        // missing a required slot returns null (clarify) rather than guessing a workout or a goal.
        Domain.FITNESS to "start_workout" -> single("workout", ToolNames.START_WORKOUT,
            buildMap { intent.slots["type"]?.let { put("type", it) } })
        Domain.FITNESS to "stop_workout" -> single("workout", ToolNames.STOP_WORKOUT,
            buildMap { intent.slots["intensity"]?.let { put("intensity", it) } })
        Domain.FITNESS to "log_workout" -> {
            val type = intent.slots["type"]
            val minutes = intent.slots["durationMinutes"]?.toIntOrNull()?.takeIf { it in 1..600 }
            if (type != null && minutes != null) {
                single("log", ToolNames.LOG_WORKOUT, buildMap {
                    put("type", type)
                    put("durationMinutes", minutes.toString())
                    intent.slots["intensity"]?.let { put("intensity", it) }
                })
            } else null
        }
        Domain.FITNESS to "log_sleep" -> intent.slots["hours"]?.toDoubleOrNull()?.takeIf { it > 0.0 && it <= 16.0 }?.let {
            single("sleep", ToolNames.LOG_SLEEP, mapOf("hours" to intent.slots.getValue("hours")))
        }
        Domain.FITNESS to "workout_recommendation" -> single("recommend", ToolNames.WORKOUT_RECOMMENDATION)
        Domain.FITNESS to "fitness_progress" -> single("progress", ToolNames.FITNESS_PROGRESS)
        Domain.FITNESS to "set_fitness_goal" -> FitnessGoal.parse(intent.slots["goal"])?.let { goal ->
            single("goal", ToolNames.SET_FITNESS_GOAL, mapOf("goal" to goal.name))
        }
        // AGENTOS_NUTRITION_PLAN.md Phase 0/1.
        Domain.FITNESS to "set_body_profile" -> single("profile", ToolNames.SET_BODY_PROFILE, mapOf("text" to (intent.slots["text"] ?: intent.rawText)))
        Domain.FITNESS to "nutrition_today" -> single("nutrition", ToolNames.NUTRITION_TODAY)
        Domain.FITNESS to "scan_food" -> single("scan_food", ToolNames.SCAN_FOOD)
        Domain.FITNESS to "log_meal" -> intent.slots["portion"]?.takeIf { it.isNotBlank() }?.let {
            single("meal", ToolNames.LOG_MEAL, mapOf("portion" to it))
        }
        Domain.FITNESS to "delete_meal" -> single("delete_meal", ToolNames.DELETE_MEAL)
        Domain.FITNESS to "portion_advice" -> single("advice", ToolNames.PORTION_ADVICE, intent.slots)
        // Phase 6 compound: draft the meal (card), then answer the dessert question counting it.
        Domain.FITNESS to "meal_then_dessert" -> intent.slots["meal"]?.takeIf { it.isNotBlank() }?.let { meal ->
            TaskGraph(
                listOf(
                    ToolCall(id = "food", toolName = ToolNames.LOG_FOOD_ITEMS, params = mapOf("text" to meal)),
                    ToolCall(id = "dessert", toolName = ToolNames.PORTION_ADVICE, params = mapOf("question" to "dessert", "includeDraft" to "true"), dependsOn = listOf("food")),
                ),
            )
        }
        Domain.FITNESS to "capture_meal_photo" -> single("meal_photo", ToolNames.CAPTURE_MEAL_PHOTO, intent.slots)
        Domain.FITNESS to "log_food_items" -> single("food", ToolNames.LOG_FOOD_ITEMS, mapOf("text" to (intent.slots["text"] ?: intent.rawText)))
        Domain.FITNESS to "connect_heart_rate_monitor" -> single("hrm", ToolNames.CONNECT_HEART_RATE_MONITOR)
        Domain.FITNESS to "sync_fitness_tracker" -> single("sync", ToolNames.SYNC_FITNESS_TRACKER)
        Domain.FITNESS to "heart_rate_query" -> single("hr", ToolNames.HEART_RATE_QUERY)
        Domain.FITNESS to "sleep_summary" -> single("sleep", ToolNames.SLEEP_SUMMARY)
        Domain.FITNESS to "open_health" -> single("health", ToolNames.OPEN_HEALTH, intent.slots)
        // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — open answers. The request as said is the
        // question (the model's own rewording of it is never used).
        Domain.ASSISTANT to "answer_question" -> single("answer", ToolNames.ANSWER_QUESTION, mapOf("question" to intent.rawText.trim()))
        Domain.ASSISTANT to "unsupported_request" -> single(
            "unsupported", ToolNames.UNSUPPORTED_REQUEST,
            buildMap {
                put("request", intent.rawText.trim())
                intent.slots["what"]?.takeIf { it.isNotBlank() }?.let { put("what", it.trim()) }
            },
        )
        Domain.ASSISTANT to "list_feature_requests" -> single("feature_requests", ToolNames.LIST_FEATURE_REQUESTS)
        // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — the browser. A search or find with nothing
        // to look for has no plan (IntentRecovery then asks for the detail).
        Domain.WEB to "open_website" -> single("web", ToolNames.OPEN_WEBSITE, intent.slots.filterKeys { it == "address" })
        Domain.WEB to "web_search" -> intent.slots["query"]?.takeIf { it.isNotBlank() }?.let { single("search", ToolNames.WEB_SEARCH, mapOf("query" to it)) }
        Domain.WEB to "browser_control" -> intent.slots["action"]?.let { single("browser", ToolNames.BROWSER_CONTROL, mapOf("action" to it)) }
        Domain.WEB to "read_web_page" -> single("read_page", ToolNames.READ_WEB_PAGE, intent.slots.filterKeys { it == "action" })
        Domain.WEB to "find_in_page" -> intent.slots["text"]?.takeIf { it.isNotBlank() }?.let { single("find", ToolNames.FIND_IN_PAGE, mapOf("text" to it)) }
        Domain.WEB to "clear_browsing_data" -> single("clear_web", ToolNames.CLEAR_BROWSING_DATA)
        // Phase A3. Alone: summarize and show. With a recipient ("summarize this page and text it
        // to Priya"): the contact is resolved first (an unknown name fails before the slow
        // summary), then the summary's "message" reaches send_sms by context-merge, and the SMS
        // keeps its own CONFIRM sheet showing the exact text.
        Domain.WEB to "summarize_web_page" -> {
            val recipients = intent.slots["target"]?.let(::parseRecipients).orEmpty()
            if (recipients.isEmpty()) single("summarize_page", ToolNames.SUMMARIZE_WEB_PAGE)
            else pageToRecipients(recipients, ToolCall(id = "summarize_page", toolName = ToolNames.SUMMARIZE_WEB_PAGE, params = mapOf("forMessage" to "true")))
        }
        // "send this page to Priya": the page's title and link, then the SMS (CONFIRM).
        Domain.WEB to "share_web_page" -> intent.slots["target"]?.let(::parseRecipients)?.takeIf { it.isNotEmpty() }?.let { recipients ->
            pageToRecipients(recipients, ToolCall(id = "share_page", toolName = ToolNames.SHARE_WEB_PAGE, includeInSummary = false))
        }
        Domain.LOCATION to "open_places" -> single("places", ToolNames.OPEN_PLACES)
        Domain.DEVICE to "open_profile" -> single("profile", ToolNames.OPEN_PROFILE)
        Domain.DEVICE to "set_medication_schedule" -> intent.slots["name"]?.let {
            single("medication", ToolNames.SET_MEDICATION_SCHEDULE, intent.slots)
        }

        // Health compound demos: health → media, health × calendar → calendar, health × calendar
        // → clock. The planning nodes' outputs reach the action node by the usual context-merge.
        Domain.FITNESS to "workout_with_music" -> {
            val type = intent.slots["type"]
            TaskGraph(
                listOf(
                    ToolCall(id = "workout", toolName = ToolNames.START_WORKOUT, params = buildMap { type?.let { put("type", it) } }),
                    // No type param: it reads start_workout's "type" output, so an already-running
                    // workout's real type picks the music, not what this sentence named.
                    ToolCall(id = "music", toolName = ToolNames.PLAY_WORKOUT_MUSIC, dependsOn = listOf("workout")),
                ),
            )
        }
        Domain.FITNESS to "schedule_workout" -> TaskGraph(
            listOf(
                ToolCall(
                    id = "slot", toolName = ToolNames.PLAN_WORKOUT_SLOT,
                    params = buildMap { intent.slots["type"]?.let { put("type", it) }; intent.slots["day"]?.let { put("day", it) } },
                ),
                ToolCall(id = "calendar", toolName = ToolNames.CALENDAR_WRITE, dependsOn = listOf("slot")),
            ),
        )
        Domain.FITNESS to "sleep_alarm" -> TaskGraph(
            listOf(
                ToolCall(id = "wake", toolName = ToolNames.PLAN_WAKE_TIME),
                ToolCall(id = "alarm", toolName = ToolNames.SET_ALARM, dependsOn = listOf("wake")),
            ),
        )
        Domain.FITNESS to "clear_health_precautions" -> single("clear", ToolNames.CLEAR_HEALTH_PRECAUTIONS)

        Domain.FITNESS to "fitness_insights" ->
            TaskGraph(listOf(ToolCall(id = "fitness", toolName = ToolNames.FITNESS_INSIGHTS)))

        Domain.DEVICE to "device_status_query" ->
            TaskGraph(listOf(ToolCall(id = "device_status", toolName = ToolNames.DEVICE_STATUS_QUERY)))

        Domain.CONNECTIVITY to "bluetooth_status_query" ->
            TaskGraph(listOf(ToolCall(id = "bluetooth_status", toolName = ToolNames.BLUETOOTH_STATUS_QUERY)))
        Domain.CONNECTIVITY to "bluetooth_on" ->
            TaskGraph(listOf(ToolCall(id = "bluetooth_on", toolName = ToolNames.BLUETOOTH_ON)))
        Domain.CONNECTIVITY to "bluetooth_off" ->
            TaskGraph(listOf(ToolCall(id = "bluetooth_off", toolName = ToolNames.BLUETOOTH_OFF)))
        Domain.CONNECTIVITY to "wifi_status_query" ->
            TaskGraph(listOf(ToolCall(id = "wifi_status", toolName = ToolNames.WIFI_STATUS_QUERY)))
        Domain.CONNECTIVITY to "wifi_on" ->
            TaskGraph(listOf(ToolCall(id = "wifi_on", toolName = ToolNames.WIFI_ON)))
        Domain.CONNECTIVITY to "wifi_off" ->
            TaskGraph(listOf(ToolCall(id = "wifi_off", toolName = ToolNames.WIFI_OFF)))
        Domain.CONNECTIVITY to "wifi_connect" -> intent.slots["ssid"]?.let { ssid ->
            TaskGraph(
                listOf(
                    ToolCall(
                        id = "wifi_connect", toolName = ToolNames.WIFI_CONNECT,
                        params = buildMap {
                            put("ssid", ssid)
                            intent.slots["password"]?.let { put("password", it) }
                        },
                    ),
                ),
            )
        }

        else -> null
    }

    /**
     * [page] (which outputs "message") and one resolve_contact + send_sms per recipient. Outputs
     * merge into every later node's params, so each send runs straight after its own contact
     * (the group-SMS order); the first contact is resolved before [page], so an unknown name
     * fails before the slow summary.
     */
    private fun pageToRecipients(recipients: List<String>, page: ToolCall): TaskGraph = TaskGraph(
        recipients.flatMapIndexed { i, recipient ->
            val resolve = ToolCall(
                id = "resolve_contact_$i", toolName = ToolNames.RESOLVE_CONTACT,
                params = mapOf("target" to recipient), includeInSummary = false,
            )
            val send = ToolCall(id = "send_$i", toolName = ToolNames.SEND_SMS, dependsOn = listOf("resolve_contact_$i", page.id))
            if (i == 0) listOf(resolve, page, send) else listOf(resolve, send)
        },
    )

    private fun single(id: String, tool: String, params: Map<String, String> = emptyMap()): TaskGraph =
        TaskGraph(listOf(ToolCall(id = id, toolName = tool, params = params)))
}

/**
 * An event title as it should read in the calendar: "add a meeting" → "Meeting", "schedule a
 * call with Ravi" → "Call with Ravi". The on-device model sometimes keeps the command in the
 * title (2026-12-03), and the rules capture "a meeting" with its article. Never returns blank.
 */
internal fun cleanEventTitle(raw: String): String {
    var t = raw.trim().trimEnd('.', '!', ',')
    t = t.replace(Regex("""(?i)^(?:please\s+)?(?:add|schedule|set\s+up|book|create|put\s+in|plan)\s+"""), "")
    t = t.replace(Regex("""(?i)\s+(?:to|in|on)\s+(?:my\s+|the\s+)?calendar\s*$"""), "")
    t = t.replace(Regex("""(?i)^(?:an?|the|my)(?:\s+|$)"""), "").trim()
    // What the date parser leaves behind: "dentist appointment on (Monday)" → "dentist appointment".
    t = t.replace(Regex("""(?i)(?:\s+(?:on|at|for|by|from|this|next|coming))+\s*$"""), "").trim()
    if (t.isEmpty()) return "Event"
    return t.replaceFirstChar { it.uppercaseChar() }
}
