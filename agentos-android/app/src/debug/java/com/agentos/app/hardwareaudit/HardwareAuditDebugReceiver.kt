package com.agentos.app.hardwareaudit

import android.Manifest
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.SystemClock
import android.telecom.TelecomManager
import android.util.Log
import com.agentos.app.MainActivity
import com.agentos.app.ai.PiperSpeaker
import com.agentos.app.ai.Qwen2VlEngine
import com.agentos.app.ai.Qwen2VlIntentClassifier
import com.agentos.app.ai.WhisperTranscriber
import com.agentos.app.alarm.AlarmRingingService
import com.agentos.app.alarm.AlarmScheduler
import com.agentos.app.device.DeviceProfileRepository
import com.agentos.app.media.ArchiveOrgConnector
import com.agentos.app.media.IptvChannel
import com.agentos.app.media.IptvConnector
import com.agentos.app.media.JamendoConnector
import com.agentos.app.media.JamendoPlaybackService
import com.agentos.app.media.NowPlayingRegistry
import com.agentos.app.media.PixabayConnector
import com.agentos.app.native.NativeToolExecutors
import com.agentos.app.native.executors.CameraOcrExecutor
import com.agentos.app.native.executors.CameraXStillCapture
import com.agentos.app.native.executors.CancelAlarmExecutor
import com.agentos.app.native.executors.ContactsLookup
import com.agentos.app.native.executors.SaveContactExecutor
import com.agentos.app.native.executors.SetAlarmExecutor
import com.agentos.app.native.sensor.AgentContextRepository
import com.agentos.app.orchestration.NativeToolRegistry
import com.agentos.app.photos.PhotoStore
import com.agentos.app.photos.ViewPhotosExecutor
import com.agentos.app.telephony.AnswerCallExecutor
import com.agentos.app.telephony.BlockNumberExecutor
import com.agentos.app.telephony.CallerIdLookupExecutor
import com.agentos.app.telephony.EmergencyNumbers
import com.agentos.app.telephony.IncomingEvent
import com.agentos.app.telephony.IncomingEventBus
import com.agentos.app.telephony.MissedCallAutoResponder
import com.agentos.app.telephony.MuteCallExecutor
import com.agentos.app.telephony.RejectCallExecutor
import com.agentos.app.telephony.ResolveContactTool
import com.agentos.app.telephony.SilenceUnknownCallersExecutor
import com.agentos.app.telephony.SpamListStore
import com.agentos.app.telephony.SpeakerphoneOffExecutor
import com.agentos.app.telephony.SpeakerphoneOnExecutor
import com.agentos.app.telephony.StopSilencingUnknownCallersExecutor
import com.agentos.app.telephony.UnknownCallerPolicy
import com.agentos.app.telephony.UnmuteCallExecutor
import com.agentos.app.telephony.incall.HoldCallExecutor
import com.agentos.app.telephony.incall.MergeCallsExecutor
import com.agentos.app.telephony.incall.ResumeCallExecutor
import com.agentos.app.telephony.incall.SendDtmfExecutor
import com.agentos.core.classify.RuleBasedIntentClassifier
import com.agentos.core.execution.ExecutionOutcome
import com.agentos.core.execution.TaskGraphExecution
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolCatalog
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolOutcome
import com.agentos.core.model.asParam
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import com.agentos.core.safety.RuleBasedSafetyEvaluator
import com.agentos.core.synthesis.ResultSynthesizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * adb-triggerable harness for AGENTOS_F34_DEVICE_PLAN.md Phase 2 (Hardware Capability
 * Audit) — debug builds only, same pattern as DeviceOwnerDebugReceiver. Exists because
 * the Phase 2 test matrix needs to run against real hardware (Samsung NPU/sensors/
 * camera/mic), not a build-time check.
 *
 * Originally scoped to the 5 Phase 2 capability rows; AUDIT_ALL_TOOLS (added for
 * Phase 3 Task 3) extends this to all 17 registered orchestration tools. NNAPI
 * delegate resolution and the biometric confirm gate are logged as follow-up build
 * items, not audited here, since neither exists in code (confirmed, not assumed —
 * see device_profile.json's aiDelegateId="cpu" and docs/ARCHITECTURE.md §4).
 *
 * TEST_QWEN/TEST_SMOLLM2/TEST_LLAMA3 (Qwen 2.5, SmolLM2, Llama 3.2 1B) were removed
 * once Phase 2's model comparison concluded and Qwen3 was wired in as the production
 * escalation-tier classifier — those three classifiers/models no longer exist in the
 * repo. See AGENTOS_F34_DEVICE_PLAN.md Phase 2 for the full comparison that led here.
 *
 * Trigger via (always with -p, see DEVICE_OWNER_SETUP.md's broadcast-targeting gotcha):
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.audit.LIST_SENSORS
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.audit.TEST_CAMERA_OCR
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.audit.SAVE_CAMERA_FRAME
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.audit.TEST_LLM_CLASSIFY --es text "call mom"
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.audit.EVAL_LLM_CLASSIFY
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.audit.TEST_TTS_STT_ROUNDTRIP --es text "testing one two three"
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.audit.AUDIT_ALL_TOOLS
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.audit.TEST_VIEW_PHOTOS
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.audit.TEST_INCOMING_SMS_EVENT --es text "hi"
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.audit.TEST_INCOMING_CALL_EVENT
 * Results land in logcat under tag "HardwareAudit" (plus each component's own tag).
 */
class HardwareAuditDebugReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "HardwareAudit"

        const val ACTION_LIST_SENSORS = "com.agentos.app.audit.LIST_SENSORS"
        const val ACTION_TEST_CAMERA_OCR = "com.agentos.app.audit.TEST_CAMERA_OCR"
        const val ACTION_SAVE_CAMERA_FRAME = "com.agentos.app.audit.SAVE_CAMERA_FRAME"
        const val ACTION_LOAD_DEVICE_PROFILE = "com.agentos.app.audit.LOAD_DEVICE_PROFILE"
        const val ACTION_TEST_LLM_CLASSIFY = "com.agentos.app.audit.TEST_LLM_CLASSIFY"

        // Runs every utterance in files/llm_eval/classify_eval.tsv (phase_d/vlm_eval/llm_tasks's
        // format: id, utterance, domain, action, slot_key, slot_value) through the production LLM
        // classifier and logs each result with its latency and Qwen2VlEngine cache stats.
        const val ACTION_EVAL_LLM_CLASSIFY = "com.agentos.app.audit.EVAL_LLM_CLASSIFY"
        const val ACTION_TEST_TTS_STT_ROUNDTRIP = "com.agentos.app.audit.TEST_TTS_STT_ROUNDTRIP"
        const val ACTION_AUDIT_ALL_TOOLS = "com.agentos.app.audit.AUDIT_ALL_TOOLS"
        const val ACTION_LOAD_AGENT_CONTEXT = "com.agentos.app.audit.LOAD_AGENT_CONTEXT"
        const val ACTION_RETEST_ALARM_TOOLS = "com.agentos.app.audit.RETEST_ALARM_TOOLS"
        // New-capabilities batch (2026-08-20): incoming SMS/call awareness + view_photos.
        const val ACTION_TEST_VIEW_PHOTOS = "com.agentos.app.audit.TEST_VIEW_PHOTOS"
        const val ACTION_TEST_INCOMING_SMS_EVENT = "com.agentos.app.audit.TEST_INCOMING_SMS_EVENT"
        const val ACTION_TEST_INCOMING_CALL_EVENT = "com.agentos.app.audit.TEST_INCOMING_CALL_EVENT"
        // Multi-instruction capability batch (2026-08-20): save_contact + compound
        // make_call_and_save_contact.
        const val ACTION_TEST_SAVE_CONTACT = "com.agentos.app.audit.TEST_SAVE_CONTACT"
        // Real make_call + real save_contact, user-authorized 2026-08-20 — reuses the same
        // number Phase 3/4 were authorized against. See testCompoundCallAndSaveContact.
        const val ACTION_TEST_COMPOUND_CALL_AND_SAVE = "com.agentos.app.audit.TEST_COMPOUND_CALL_AND_SAVE"
        // Caller ID / spam-block batch (2026-08-20).
        const val ACTION_TEST_CALLER_ID_AND_BLOCK = "com.agentos.app.audit.TEST_CALLER_ID_AND_BLOCK"
        // Real-number variant of the above, for live AgentOsCallScreeningService hardware
        // verification (2026-08-21) — testCallerIdAndBlock's own number is a fixed synthetic
        // constant, not a real caller AgentOS can actually be called from. Same direct-executor
        // call (real Room write via BlockNumberExecutor/SpamListStore), just parameterized.
        const val ACTION_BLOCK_NUMBER = "com.agentos.app.audit.BLOCK_NUMBER"
        // Debug-only reset for a test number between real-hardware verification runs — see
        // SpamNumberDao.delete's kdoc. Not a real product capability (no unblock_number tool).
        const val ACTION_DEBUG_UNBLOCK_NUMBER = "com.agentos.app.audit.DEBUG_UNBLOCK_NUMBER"
        // #5 of the call-capability ask (2026-08-21) — see AnswerCallExecutor/RejectCallExecutor.
        // Callable with nothing actually ringing (confirms permission grant + wiring didn't
        // regress — acceptRingingCall()/endCall() are documented no-ops/false in that case, not
        // a crash); a real ringing-call test still needs real hardware, tracked separately.
        const val ACTION_TEST_ANSWER_CALL = "com.agentos.app.audit.TEST_ANSWER_CALL"
        const val ACTION_TEST_REJECT_CALL = "com.agentos.app.audit.TEST_REJECT_CALL"
        // Compound decline_call_with_message — same real classify->plan->execute pipeline as
        // TEST_COMPOUND_CALL_AND_SAVE, run against whatever's actually ringing (real, via
        // CurrentRingingCall — no injection). Must be fired while a real call is ringing.
        const val ACTION_TEST_DECLINE_WITH_MESSAGE = "com.agentos.app.audit.TEST_DECLINE_WITH_MESSAGE"
        // Real classify->plan->execute run of call_log_query against the phone's actual call
        // log — no injection needed, works against whatever history is already on the device.
        const val ACTION_TEST_CALL_LOG_QUERY = "com.agentos.app.audit.TEST_CALL_LOG_QUERY"
        // Same for callback_last_call — resolves + really calls the most recent number in the
        // call log, so (like TEST_COMPOUND_CALL_AND_SAVE) this places a real outgoing call.
        const val ACTION_TEST_CALLBACK_LAST_CALL = "com.agentos.app.audit.TEST_CALLBACK_LAST_CALL"
        // Verifies the emergency-number CONFIRM bypass WITHOUT ever placing a real call — see
        // testEmergencyBypass's kdoc for why a full end-to-end run (which would really dial)
        // is deliberately not what this does.
        const val ACTION_TEST_EMERGENCY_BYPASS = "com.agentos.app.audit.TEST_EMERGENCY_BYPASS"
        // Real classify->plan->execute run of send_sms's new resolve_contact step (2026-08-21
        // messaging gap review) — resolves a saved contact *by name*, not a raw number, then
        // really sends. Uses the "Ilan Jio Number" contact already saved on-device by
        // testCompoundCallAndSaveContact, so this really texts AUDIT_TEST_PHONE_NUMBER — needs
        // its own fresh authorization, same as every other real-side-effect test here.
        const val ACTION_TEST_SEND_SMS_CONTACT_RESOLUTION = "com.agentos.app.audit.TEST_SEND_SMS_CONTACT_RESOLUTION"
        // Real classify->plan->execute run of message_log_query against the phone's actual SMS
        // inbox — read-only, no injection, works against whatever's already on the device.
        const val ACTION_TEST_MESSAGE_LOG_QUERY = "com.agentos.app.audit.TEST_MESSAGE_LOG_QUERY"
        // Same for reply_to_last_message — resolves + really sends a reply to the most recent
        // inbound SMS's sender, so this really texts whoever that is.
        const val ACTION_TEST_REPLY_TO_LAST_MESSAGE = "com.agentos.app.audit.TEST_REPLY_TO_LAST_MESSAGE"
        // Cross-service compound (2026-08-21): telephony read -> messaging read, both SILENT —
        // auto-executes straight through, no CONFIRM gate on either half, safe to run freely.
        const val ACTION_TEST_WHO_CALLED_AND_TEXTED = "com.agentos.app.audit.TEST_WHO_CALLED_AND_TEXTED"
        // Cross-service compound: messaging read -> telephony write. Places a real outgoing
        // call to whoever's resolved, same as TEST_CALLBACK_LAST_CALL.
        const val ACTION_TEST_READ_MESSAGE_AND_CALL_BACK = "com.agentos.app.audit.TEST_READ_MESSAGE_AND_CALL_BACK"
        // Cross-service compound (2026-09-01): LOCATION read (get_location) -> MESSAGING write
        // (send_sms) — "text Priya my location". Really sends a text carrying a real Maps link
        // built from the device's own current fix, same as TEST_SEND_SMS_CONTACT_RESOLUTION.
        const val ACTION_TEST_SEND_LOCATION = "com.agentos.app.audit.TEST_SEND_LOCATION"
        // AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 1 — real classify->plan->execute
        // run of "navigate to X", genuinely launches a real maps app on-device via a real
        // Nominatim geocode. --es text "<a real, nearby, geocodable place or address>"
        const val ACTION_TEST_OPEN_NAVIGATION = "com.agentos.app.audit.TEST_OPEN_NAVIGATION"
        // AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 2 — creates a real test calendar
        // event 45 min out with a real location, then runs TravelRoutingPrompt's own check
        // directly. --es text "<a real, nearby, geocodable place or address>"
        const val ACTION_TEST_TRAVEL_ROUTING_PROMPT = "com.agentos.app.audit.TEST_TRAVEL_ROUTING_PROMPT"
        // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1 — real classify->plan->execute
        // of "save this place as <text>" followed by "navigate to <text>", confirming the
        // second command resolves via NamedPlaceDao (not a fresh Nominatim geocode).
        // --es text "<a short test nickname, e.g. AgentOSTestSpot>"
        const val ACTION_TEST_SAVE_AND_NAVIGATE_NAMED_PLACE = "com.agentos.app.audit.TEST_SAVE_AND_NAVIGATE_NAMED_PLACE"
        // Cross-service compound (AGENTOS_FEATURE_BACKLOG.md's own named demo, unblocked by
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0's ScheduledIntent primitive): "text Priya
        // saying I'm on my way and call her in 10 minutes" — MESSAGING write (real send_sms,
        // same CONFIRM gate as every other send_sms audit here) + a real
        // ScheduledIntentScheduler.schedule() call (SILENT, no gate) that surfaces as a real
        // SUGGEST card 10 minutes later. This audit only exercises the immediate half (a real
        // classify->plan->execute run through the send_sms node); confirming the deferred
        // SUGGEST card itself needs either waiting 10 real minutes or the proactive layer's own
        // debug hooks (ProactiveLayerDebugReceiver's LIST action).
        const val ACTION_TEST_SEND_AND_SCHEDULE_CALL = "com.agentos.app.audit.TEST_SEND_AND_SCHEDULE_CALL"
        // AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — fires the real RoleManager/legacy
        // ACTION_CHANGE_DEFAULT system consent screen (see MainActivity.
        // requestDefaultSmsRoleOnCurrentInstance's own kdoc). A real, deliberate, one-time
        // action — never fired automatically — that changes which app handles every real SMS
        // on this device; only trigger this when actually ready to test it for real.
        const val ACTION_REQUEST_DEFAULT_SMS_ROLE = "com.agentos.app.audit.REQUEST_DEFAULT_SMS_ROLE"
        // "Show me my conversation with X" — real, both directions.
        const val ACTION_TEST_CONVERSATION_QUERY = "com.agentos.app.audit.TEST_CONVERSATION_QUERY"
        // "Delete my message thread with X" — real ContentResolver.delete, only actually
        // removes anything once AgentOS holds the default-SMS-app role.
        const val ACTION_TEST_DELETE_MESSAGE_THREAD = "com.agentos.app.audit.TEST_DELETE_MESSAGE_THREAD"
        // "Block X and delete our message thread" — AGENTOS_FEATURE_BACKLOG.md's own named
        // compound demo, the one item that was blocked on the default-SMS-app role. Uses its
        // own disposable contact, not AUDIT_TEST_CONTACT_NAME — see testBlockAndDeleteThread's
        // own kdoc for why (BLOCK_NUMBER is IRREVERSIBLE).
        const val ACTION_TEST_BLOCK_AND_DELETE_THREAD = "com.agentos.app.audit.TEST_BLOCK_AND_DELETE_THREAD"
        // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2, Phase 0 — fires the real RoleManager/
        // legacy ACTION_CHANGE_DEFAULT_DIALER system consent screen (see MainActivity.
        // requestDefaultDialerRoleOnCurrentInstance's own kdoc). Bigger consequence than the SMS
        // role: from this grant onward, AgentOS's own CallActivity (once built) renders for
        // every real call on this device instead of the stock Phone app's UI. Only trigger this
        // when actually ready to test it for real.
        const val ACTION_REQUEST_DIALER_ROLE = "com.agentos.app.audit.REQUEST_DIALER_ROLE"
        // Read-only status check — RoleManager.isRoleHeld(ROLE_DIALER) plus the current default
        // dialer package, no side effects. Safe to fire any time.
        const val ACTION_STATUS_DIALER_ROLE = "com.agentos.app.audit.STATUS_DIALER_ROLE"
        // AGENTOS_FEATURE_BACKLOG.md's "MainActivity has no runtime-prompt fallback" gap — real,
        // production re-invocations (not a bypass) of the two now-self-healing functions.
        // Combine with `adb shell pm revoke com.agentos.app <permission>` beforehand to force a
        // real missing-permission condition worth retrying.
        const val ACTION_RETRY_INCOMING_EVENT_PERMISSIONS = "com.agentos.app.audit.RETRY_INCOMING_EVENT_PERMISSIONS"
        const val ACTION_RETRY_SENSOR_FUSION_PERMISSION = "com.agentos.app.audit.RETRY_SENSOR_FUSION_PERMISSION"
        // Read-only status check — real checkSelfPermission for every permission either
        // function above cares about, no side effects.
        const val ACTION_STATUS_PERMISSION_RECOVERY = "com.agentos.app.audit.STATUS_PERMISSION_RECOVERY"
        // Missed-call-from-unknown-number auto-text compound (2026-09-01) — calls
        // MissedCallAutoResponder.onMissedCall directly with a synthetic number (`--es text
        // <number>`, defaults to a fixed synthetic constant if omitted), rather than through
        // IncomingCallListener's real RINGING->IDLE detection — that half needs an actual
        // ringing, unanswered call from another device to verify end to end. See
        // testMissedCallAutoText.
        const val ACTION_TEST_MISSED_CALL_AUTO_TEXT = "com.agentos.app.audit.TEST_MISSED_CALL_AUTO_TEXT"
        // Telephony Tier 1 batch (2026-09-01): in-call audio controls, callable with nothing
        // actually in a call — same "no crash, real API's own documented no-op" tolerance
        // ACTION_TEST_ANSWER_CALL/ACTION_TEST_REJECT_CALL already have; a real active-call
        // verification (audible mute/speaker change) still needs real hardware, tracked
        // separately, same gap those two document for themselves.
        const val ACTION_TEST_CALL_AUDIO_CONTROLS = "com.agentos.app.audit.TEST_CALL_AUDIO_CONTROLS"
        // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2, Phase 3 — both need a real active call
        // already in progress (place one first, e.g. via ACTION_TEST_DUAL_SIM_CALL below).
        const val ACTION_TEST_HOLD_RESUME_CALL = "com.agentos.app.audit.TEST_HOLD_RESUME_CALL"
        // --es text "1234#"
        const val ACTION_TEST_SEND_DTMF = "com.agentos.app.audit.TEST_SEND_DTMF"
        // Needs TWO simultaneous real calls (a second phone calling in while a first call is
        // already active) — the hardest precondition to satisfy in this entire file; logs a
        // clear "skipped" rather than a false pass if only one call is active.
        const val ACTION_TEST_MERGE_CALLS = "com.agentos.app.audit.TEST_MERGE_CALLS"
        // Dual-SIM make_call — real classify->plan->execute run of "call X on SIM <n>" against
        // AUDIT_TEST_CONTACT_NAME (`--es text <1|2>`, defaults to "1"), places a real outgoing
        // call. Verifies the "sim" slot survives classify->plan and that MakeCallExecutor's own
        // resolvePhoneAccountHandle actually finds a real PhoneAccountHandle on this dual-SIM
        // device (simResolved=true in the result) — needs real hardware either way, same
        // "auto-approve every CONFIRM gate" convention as the other write-tests here.
        const val ACTION_TEST_DUAL_SIM_CALL = "com.agentos.app.audit.TEST_DUAL_SIM_CALL"
        // Silence-unknown-callers policy — toggles UnknownCallerPolicy via the real executors,
        // then re-derives the exact decision AgentOsCallScreeningService.onScreenCall makes
        // (isContact + the toggle) against a synthetic non-contact number, confirming it flips
        // with the toggle. Can't call onScreenCall itself — it needs a real telecom-framework
        // Call.Details, only obtainable from an actual incoming call from another device, same
        // real-hardware-only gap ACTION_TEST_CALLER_ID_AND_BLOCK's own kdoc documents.
        const val ACTION_TEST_SILENCE_UNKNOWN_CALLERS = "com.agentos.app.audit.TEST_SILENCE_UNKNOWN_CALLERS"
        // Group send (2026-09-01): "text X and Y saying...". Real classify->plan->execute run,
        // 2 recipients — AUDIT_TEST_CONTACT_NAME (contact-name resolution) and
        // AUDIT_TEST_PHONE_NUMBER itself as a raw-number target (the other resolution path),
        // deliberately the SAME real safe destination both ways since only one real test number
        // exists here — this really sends 2 texts to it in a row. The property that matters most
        // (recipient N's own resolved number never gets clobbered by recipient N+1's, before
        // send N reads it) is already proven rigorously and deterministically by
        // TaskGraphExecutionTest's "group send interleaving" test, with 2 genuinely distinct
        // fake numbers — this hook's job is different: confirming the real classifier captures a
        // real multi-recipient utterance, and that 2 real sends with 2 real CONFIRM gates
        // actually fire in sequence on hardware.
        const val ACTION_TEST_GROUP_SEND = "com.agentos.app.audit.TEST_GROUP_SEND"
        // Real classify->plan->execute run of calendar_write's new DateTimePhraseParser step
        // (2026-08-21 Tier 0 fix) — proves an explicit "tomorrow at 3pm" actually lands on the
        // real Calendar Provider at that time, not silently "right now" like before. Local-only
        // write, no external reach — same "harmless test event" tier as auditAllTools' own
        // CALENDAR_WRITE case, safe to run freely.
        const val ACTION_TEST_CALENDAR_DATETIME_PARSING = "com.agentos.app.audit.TEST_CALENDAR_DATETIME_PARSING"
        // Real classify->plan->execute run of set_timer — dispatches ACTION_SET_TIMER to
        // whatever app handles it (the Clock app); starts a real, visible countdown.
        const val ACTION_TEST_SET_TIMER = "com.agentos.app.audit.TEST_SET_TIMER"
        // Real classify->plan->execute run of next_alarm_query — read-only, safe to run freely.
        const val ACTION_TEST_NEXT_ALARM_QUERY = "com.agentos.app.audit.TEST_NEXT_ALARM_QUERY"
        // Real classify->plan->execute run of the bare "list my contacts" read_contacts
        // rule — read-only, safe to run freely against whatever's already on the device.
        const val ACTION_TEST_LIST_CONTACTS = "com.agentos.app.audit.TEST_LIST_CONTACTS"
        // Creates a fresh throwaway contact, then real classify->plan->execute runs of
        // delete_contact/update_contact against it — see testDeleteAndUpdateContact.
        const val ACTION_TEST_DELETE_AND_UPDATE_CONTACT = "com.agentos.app.audit.TEST_DELETE_AND_UPDATE_CONTACT"
        // Real classify->plan->execute run of play_archive_media (a real archive.org search +
        // native playback) followed by pause/resume/skip/set_media_volume/stop against the
        // *same* NowPlayingRegistry-routed tools — proves the shared control surface actually
        // controls what archive.org started, not just Jamendo/Pixabay's own direct playback.
        const val ACTION_TEST_ARCHIVE_MEDIA_AND_CONTROLS = "com.agentos.app.audit.TEST_ARCHIVE_MEDIA_AND_CONTROLS"
        // Real classify->plan->execute runs covering the 3 real user-requested phrasings the
        // faceted archive.org search was built for: language+composer, category+format, and
        // the genre-listing query — see ArchiveFacetParser / ArchiveOrgConnector#queryGenres.
        const val ACTION_TEST_ARCHIVE_FACETED_SEARCH = "com.agentos.app.audit.TEST_ARCHIVE_FACETED_SEARCH"
        // IPTV media source (2026-08-31, github.com/iptv-org/iptv) — same shape as
        // ACTION_TEST_ARCHIVE_MEDIA_AND_CONTROLS, real classify->plan->execute of
        // play_iptv_media + pause/resume/skip/stop.
        const val ACTION_TEST_IPTV_MEDIA_AND_CONTROLS = "com.agentos.app.audit.TEST_IPTV_MEDIA_AND_CONTROLS"
        // Deterministic (not classifier-driven) forced-error verification of the same-day
        // onPlayerError fix — see testIptvPlaybackError's own kdoc.
        const val ACTION_TEST_IPTV_PLAYBACK_ERROR = "com.agentos.app.audit.TEST_IPTV_PLAYBACK_ERROR"
        // Real classify->plan->execute play, then a real (not simulated) Player.STATE_ENDED
        // via JamendoPlaybackService#seekNearEndForTesting / a direct ExoPlayer seek —
        // verifies NowPlayingRegistry actually clears itself when a track/video ends
        // naturally, not just on explicit pause/skip/stop. See AGENTOS_FEATURE_BACKLOG.md.
        const val ACTION_TEST_NATURAL_PLAYBACK_END = "com.agentos.app.audit.TEST_NATURAL_PLAYBACK_END"
        const val ACTION_TEST_ALARM_RING_DISMISS_SNOOZE = "com.agentos.app.audit.TEST_ALARM_RING_DISMISS_SNOOZE"
        // Cleanup for leftover test alarms (e.g. from ACTION_RETEST_ALARM_TOOLS, which
        // schedules a real one but only cancels it if it happens to be actively ringing at the
        // time) — `--ei requestCode <n>` (see AlarmScheduler.allPending's real requestCode).
        const val ACTION_DEBUG_CANCEL_ALARM_BY_REQUEST_CODE = "com.agentos.app.audit.DEBUG_CANCEL_ALARM_BY_REQUEST_CODE"
        // Real classify->plan->execute run of device_status_query (Connectivity & Sensors gap
        // review, 2026-09-02) — read-only, safe to run freely.
        const val ACTION_TEST_DEVICE_STATUS_QUERY = "com.agentos.app.audit.TEST_DEVICE_STATUS_QUERY"
        // Real classify->plan->execute runs of bluetooth_status_query/bluetooth_on/
        // bluetooth_off (Connectivity & Sensors gap review, 2026-09-02) — bluetooth_on
        // launches a real system consent dialog if Bluetooth is off; bluetooth_off is a real
        // disable() attempt. Real F34 hardware verification confirmed both actually work end
        // to end on this device — see testBluetoothControls's own kdoc.
        const val ACTION_TEST_BLUETOOTH_CONTROLS = "com.agentos.app.audit.TEST_BLUETOOTH_CONTROLS"
        // Real classify->plan->execute runs of wifi_status_query/wifi_on/wifi_off
        // (Connectivity & Sensors gap review, 2026-09-02) — wifi_on/wifi_off call
        // setWifiEnabled() directly (no system dialog involved, unlike Bluetooth), expected
        // to actually succeed on this device via the Device Owner exception — see
        // testWifiControls's own kdoc.
        const val ACTION_TEST_WIFI_CONTROLS = "com.agentos.app.audit.TEST_WIFI_CONTROLS"
        // Real classify->plan->execute run of "scan text" (camera_ocr) through the actual
        // RuleBasedSafetyEvaluator gate, using AgentContextRepository's live sensor snapshot —
        // unlike ACTION_TEST_CAMERA_OCR, which calls CameraOcrExecutor directly with a
        // hardcoded default AgentContext() and never touches the safety gate at all. See
        // testCameraOcrSafetyGate's own kdoc.
        const val ACTION_TEST_CAMERA_OCR_SAFETY_GATE = "com.agentos.app.audit.TEST_CAMERA_OCR_SAFETY_GATE"
        // Real classify->plan->execute run of wifi_connect (WiFi connect-to-a-specific-network
        // follow-up, 2026-09-02) — pass `--es text "Connect to wifi <real SSID> with password
        // <real password>"` (or without a password clause for an open network); no hardcoded
        // default makes sense here since it depends entirely on a real nearby network. Will
        // disconnect this session's own wireless-debugging ADB connection if the target network
        // differs from the one it's currently on — same reconnect-to-a-new-mDNS-port dance
        // ACTION_TEST_WIFI_CONTROLS's wifi_off leg already causes.
        const val ACTION_TEST_WIFI_CONNECT = "com.agentos.app.audit.TEST_WIFI_CONNECT"
        const val EXTRA_TEXT = "text"

        // Phase 3 Task 3 tool audit (AGENTOS_F34_DEVICE_PLAN.md) — user-authorized,
        // explicit "use my own number" for this one-shot MAKE_CALL/SEND_SMS real-hardware
        // test, given 2026-08-19. Not a general-purpose test contact — don't reuse for
        // anything else without asking again.
        // From local.properties (AUDIT_TEST_PHONE_NUMBER), not the repo, since 2026-12-04.
        private val AUDIT_TEST_PHONE_NUMBER: String = com.agentos.app.BuildConfig.AUDIT_TEST_PHONE_NUMBER
        // A contact *name* to resolve AUDIT_TEST_PHONE_NUMBER through — see
        // testSendSmsContactResolution, which creates this contact on-device itself if it isn't
        // already there (checked, not assumed: an earlier session's commit message referenced a
        // same-named contact from testCompoundCallAndSaveContact, but this session found no such
        // contact actually on this device — reset or never landed, not investigated further).
        private const val AUDIT_TEST_CONTACT_NAME = "Ilan Jio Number"

        // AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2's block_and_delete_thread audit —
        // deliberately a disposable, never-reused-elsewhere number, not AUDIT_TEST_PHONE_NUMBER
        // above (BLOCK_NUMBER is IRREVERSIBLE — see testBlockAndDeleteThread's own kdoc for why
        // blocking the shared test number would break every other audit in this file).
        private const val BLOCK_TEST_PHONE_NUMBER = "+15551230199"
        private const val BLOCK_TEST_CONTACT_NAME = "AgentOS Block Test Contact"

        // AgentContext depends on these — matches SensorFusionService.registerSensors,
        // not just "whatever the chip happens to expose".
        private val REQUIRED_SENSORS = listOf(
            Sensor.TYPE_ACCELEROMETER to "TYPE_ACCELEROMETER",
            Sensor.TYPE_GYROSCOPE to "TYPE_GYROSCOPE",
            Sensor.TYPE_LIGHT to "TYPE_LIGHT",
            Sensor.TYPE_PROXIMITY to "TYPE_PROXIMITY",
            Sensor.TYPE_PRESSURE to "TYPE_PRESSURE",
            Sensor.TYPE_STEP_COUNTER to "TYPE_STEP_COUNTER",
        )
    }

    // BroadcastReceiver.onReceive must return synchronously; the goroutine-ish coroutine
    // work below outlives that, so this uses a plain unscoped launch on Dispatchers.IO
    // rather than goAsync()+a real scope — acceptable for a one-shot debug harness that
    // isn't part of the production app, not something to justify for real app code.
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        when (intent.action) {
            ACTION_LIST_SENSORS -> listSensors(appContext)
            ACTION_TEST_CAMERA_OCR -> CoroutineScope(Dispatchers.IO).launch { testCameraOcr(appContext) }
            ACTION_SAVE_CAMERA_FRAME -> CoroutineScope(Dispatchers.IO).launch { saveCameraFrame(appContext) }
            ACTION_LOAD_DEVICE_PROFILE -> {
                val profile = DeviceProfileRepository.get(appContext)
                Log.i(TAG, "=== device_profile ===")
                Log.i(TAG, "Build.MODEL=\"${android.os.Build.MODEL}\" -> $profile")
            }
            ACTION_TEST_LLM_CLASSIFY -> {
                val text = intent.getStringExtra(EXTRA_TEXT) ?: "call mom"
                CoroutineScope(Dispatchers.IO).launch { testClassifier("Qwen2-VL-2B", Qwen2VlIntentClassifier(appContext), text) }
            }
            ACTION_EVAL_LLM_CLASSIFY -> {
                com.agentos.app.proactive.applyEngineDebugExtras(intent)
                CoroutineScope(Dispatchers.IO).launch { evalLlmClassify(appContext, intent.getBooleanExtra("compact", true)) }
            }
            ACTION_TEST_TTS_STT_ROUNDTRIP -> {
                val text = intent.getStringExtra(EXTRA_TEXT) ?: "testing one two three"
                CoroutineScope(Dispatchers.IO).launch { testTtsSttRoundtrip(appContext, text) }
            }
            ACTION_AUDIT_ALL_TOOLS -> CoroutineScope(Dispatchers.IO).launch { auditAllTools(appContext) }
            ACTION_LOAD_AGENT_CONTEXT -> {
                Log.i(TAG, "=== AgentContext snapshot === ${AgentContextRepository.current()}")
            }
            ACTION_RETEST_ALARM_TOOLS -> CoroutineScope(Dispatchers.IO).launch { retestAlarmTools(appContext) }
            ACTION_TEST_VIEW_PHOTOS -> CoroutineScope(Dispatchers.IO).launch { testViewPhotos(appContext) }
            ACTION_TEST_INCOMING_SMS_EVENT -> {
                val text = intent.getStringExtra(EXTRA_TEXT) ?: "Test message from the debug harness"
                IncomingEventBus.emit(IncomingEvent.Message("Debug Harness", text))
                Log.i(TAG, "Emitted synthetic IncomingEvent.Message")
            }
            ACTION_TEST_INCOMING_CALL_EVENT -> {
                IncomingEventBus.emit(IncomingEvent.Call("Debug Harness", "+15550101"))
                Log.i(TAG, "Emitted synthetic IncomingEvent.Call")
            }
            ACTION_TEST_SAVE_CONTACT -> CoroutineScope(Dispatchers.IO).launch { testSaveContact(appContext) }
            ACTION_TEST_COMPOUND_CALL_AND_SAVE -> CoroutineScope(Dispatchers.IO).launch { testCompoundCallAndSaveContact(appContext) }
            ACTION_TEST_CALLER_ID_AND_BLOCK -> CoroutineScope(Dispatchers.IO).launch { testCallerIdAndBlock(appContext) }
            ACTION_BLOCK_NUMBER -> {
                val number = intent.getStringExtra(EXTRA_TEXT)
                if (number.isNullOrBlank()) {
                    Log.w(TAG, "BLOCK_NUMBER needs --es text <number>")
                } else {
                    CoroutineScope(Dispatchers.IO).launch { blockNumberAdhoc(appContext, number) }
                }
            }
            ACTION_DEBUG_UNBLOCK_NUMBER -> {
                val number = intent.getStringExtra(EXTRA_TEXT)
                if (number.isNullOrBlank()) {
                    Log.w(TAG, "DEBUG_UNBLOCK_NUMBER needs --es text <number>")
                } else {
                    CoroutineScope(Dispatchers.IO).launch {
                        SpamListStore.debugUnblock(appContext, number)
                        Log.i(TAG, "debug-unblocked $number, isBlocked now = ${SpamListStore.isBlocked(appContext, number)}")
                    }
                }
            }
            ACTION_TEST_ANSWER_CALL -> CoroutineScope(Dispatchers.IO).launch {
                val result = AnswerCallExecutor(appContext).execute(emptyMap(), AgentContext())
                Log.i(TAG, "answer_call result: success=${result.success} errorReason=${result.errorReason}")
            }
            ACTION_TEST_REJECT_CALL -> CoroutineScope(Dispatchers.IO).launch {
                val result = RejectCallExecutor(appContext).execute(emptyMap(), AgentContext())
                Log.i(TAG, "reject_call result: success=${result.success} errorReason=${result.errorReason}")
            }
            ACTION_TEST_DECLINE_WITH_MESSAGE -> CoroutineScope(Dispatchers.IO).launch { testDeclineCallWithMessage(appContext) }
            ACTION_TEST_CALL_LOG_QUERY -> CoroutineScope(Dispatchers.IO).launch { testCallLogQuery(appContext) }
            ACTION_TEST_CALLBACK_LAST_CALL -> CoroutineScope(Dispatchers.IO).launch { testCallbackLastCall(appContext) }
            ACTION_TEST_EMERGENCY_BYPASS -> CoroutineScope(Dispatchers.IO).launch { testEmergencyBypass(appContext) }
            ACTION_TEST_SEND_SMS_CONTACT_RESOLUTION -> CoroutineScope(Dispatchers.IO).launch { testSendSmsContactResolution(appContext) }
            ACTION_TEST_MESSAGE_LOG_QUERY -> CoroutineScope(Dispatchers.IO).launch { testMessageLogQuery(appContext) }
            ACTION_TEST_REPLY_TO_LAST_MESSAGE -> CoroutineScope(Dispatchers.IO).launch { testReplyToLastMessage(appContext) }
            ACTION_TEST_WHO_CALLED_AND_TEXTED -> CoroutineScope(Dispatchers.IO).launch { testWhoCalledAndTexted(appContext) }
            ACTION_TEST_READ_MESSAGE_AND_CALL_BACK -> CoroutineScope(Dispatchers.IO).launch { testReadMessageAndCallBack(appContext) }
            ACTION_TEST_SEND_LOCATION -> CoroutineScope(Dispatchers.IO).launch { testSendLocation(appContext) }
            ACTION_TEST_OPEN_NAVIGATION -> {
                val place = intent.getStringExtra(EXTRA_TEXT)
                if (place.isNullOrBlank()) {
                    Log.w(TAG, "TEST_OPEN_NAVIGATION needs --es text <a real place/address>")
                } else {
                    CoroutineScope(Dispatchers.IO).launch { testOpenNavigation(appContext, place) }
                }
            }
            ACTION_TEST_TRAVEL_ROUTING_PROMPT -> {
                val address = intent.getStringExtra(EXTRA_TEXT)
                if (address.isNullOrBlank()) {
                    Log.w(TAG, "TEST_TRAVEL_ROUTING_PROMPT needs --es text <a real, nearby place/address>")
                } else {
                    CoroutineScope(Dispatchers.IO).launch { testTravelRoutingPrompt(appContext, address, intent.getIntExtra("minutes", 45)) }
                }
            }
            ACTION_TEST_SAVE_AND_NAVIGATE_NAMED_PLACE -> {
                val label = intent.getStringExtra(EXTRA_TEXT)
                if (label.isNullOrBlank()) {
                    Log.w(TAG, "TEST_SAVE_AND_NAVIGATE_NAMED_PLACE needs --es text <a short test nickname>")
                } else {
                    CoroutineScope(Dispatchers.IO).launch { testSaveAndNavigateNamedPlace(appContext, label) }
                }
            }
            ACTION_TEST_SEND_AND_SCHEDULE_CALL -> CoroutineScope(Dispatchers.IO).launch { testSendAndScheduleCall(appContext) }
            ACTION_REQUEST_DEFAULT_SMS_ROLE -> {
                val launched = MainActivity.requestDefaultSmsRoleOnCurrentInstance()
                Log.i(TAG, "requestDefaultSmsRoleOnCurrentInstance launched=$launched (needs MainActivity in foreground)")
            }
            ACTION_REQUEST_DIALER_ROLE -> {
                val launched = MainActivity.requestDefaultDialerRoleOnCurrentInstance()
                Log.i(TAG, "requestDefaultDialerRoleOnCurrentInstance launched=$launched (needs MainActivity in foreground)")
            }
            ACTION_STATUS_DIALER_ROLE -> {
                val roleManager = appContext.getSystemService(RoleManager::class.java)
                val held = roleManager?.isRoleHeld(RoleManager.ROLE_DIALER) ?: false
                val telecomManager = appContext.getSystemService(TelecomManager::class.java)
                Log.i(TAG, "ROLE_DIALER held=$held defaultDialerPackage=${telecomManager?.defaultDialerPackage}")
            }
            ACTION_RETRY_INCOMING_EVENT_PERMISSIONS -> {
                val ran = MainActivity.retryIncomingEventPermissionsOnCurrentInstance()
                Log.i(TAG, "retryIncomingEventPermissionsOnCurrentInstance ran=$ran (needs MainActivity in foreground)")
            }
            ACTION_RETRY_SENSOR_FUSION_PERMISSION -> {
                val ran = MainActivity.retrySensorFusionPermissionOnCurrentInstance()
                Log.i(TAG, "retrySensorFusionPermissionOnCurrentInstance ran=$ran (needs MainActivity in foreground)")
            }
            ACTION_STATUS_PERMISSION_RECOVERY -> {
                val permissions = listOf(
                    Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS,
                    Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG,
                    Manifest.permission.WRITE_CALL_LOG, Manifest.permission.WRITE_CONTACTS,
                    Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
                )
                permissions.forEach { permission ->
                    val granted = appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
                    Log.i(TAG, "$permission granted=$granted")
                }
            }
            ACTION_TEST_CONVERSATION_QUERY -> CoroutineScope(Dispatchers.IO).launch { testConversationQuery(appContext) }
            ACTION_TEST_DELETE_MESSAGE_THREAD -> CoroutineScope(Dispatchers.IO).launch { testDeleteMessageThread(appContext) }
            ACTION_TEST_BLOCK_AND_DELETE_THREAD -> CoroutineScope(Dispatchers.IO).launch { testBlockAndDeleteThread(appContext) }
            ACTION_TEST_MISSED_CALL_AUTO_TEXT -> {
                val number = intent.getStringExtra(EXTRA_TEXT)?.ifBlank { null } ?: "5551234567"
                CoroutineScope(Dispatchers.IO).launch { testMissedCallAutoText(appContext, number) }
            }
            ACTION_TEST_CALL_AUDIO_CONTROLS -> CoroutineScope(Dispatchers.IO).launch { testCallAudioControls(appContext) }
            ACTION_TEST_HOLD_RESUME_CALL -> CoroutineScope(Dispatchers.IO).launch { testHoldResumeCall(appContext) }
            ACTION_TEST_SEND_DTMF -> {
                val digits = intent.getStringExtra(EXTRA_TEXT)
                if (digits.isNullOrBlank()) {
                    Log.w(TAG, "TEST_SEND_DTMF needs --es text <digits>")
                } else {
                    CoroutineScope(Dispatchers.IO).launch { testSendDtmf(appContext, digits) }
                }
            }
            ACTION_TEST_MERGE_CALLS -> CoroutineScope(Dispatchers.IO).launch { testMergeCalls(appContext) }
            ACTION_TEST_DUAL_SIM_CALL -> {
                val sim = intent.getStringExtra(EXTRA_TEXT)?.ifBlank { null } ?: "1"
                CoroutineScope(Dispatchers.IO).launch { testDualSimCall(appContext, sim) }
            }
            ACTION_TEST_SILENCE_UNKNOWN_CALLERS -> CoroutineScope(Dispatchers.IO).launch { testSilenceUnknownCallers(appContext) }
            ACTION_TEST_GROUP_SEND -> CoroutineScope(Dispatchers.IO).launch { testGroupSend(appContext) }
            ACTION_TEST_CALENDAR_DATETIME_PARSING -> CoroutineScope(Dispatchers.IO).launch { testCalendarDateTimeParsing(appContext) }
            ACTION_TEST_SET_TIMER -> CoroutineScope(Dispatchers.IO).launch { testSetTimer(appContext) }
            ACTION_TEST_NEXT_ALARM_QUERY -> CoroutineScope(Dispatchers.IO).launch { testNextAlarmQuery(appContext) }
            ACTION_TEST_DEVICE_STATUS_QUERY -> CoroutineScope(Dispatchers.IO).launch { testDeviceStatusQuery(appContext) }
            ACTION_TEST_BLUETOOTH_CONTROLS -> CoroutineScope(Dispatchers.IO).launch { testBluetoothControls(appContext) }
            ACTION_TEST_WIFI_CONTROLS -> CoroutineScope(Dispatchers.IO).launch { testWifiControls(appContext) }
            ACTION_TEST_CAMERA_OCR_SAFETY_GATE -> CoroutineScope(Dispatchers.IO).launch { testCameraOcrSafetyGate(appContext) }
            ACTION_TEST_WIFI_CONNECT -> CoroutineScope(Dispatchers.IO).launch { testWifiConnect(appContext, intent.getStringExtra(EXTRA_TEXT)) }
            ACTION_TEST_LIST_CONTACTS -> CoroutineScope(Dispatchers.IO).launch { testListContacts(appContext) }
            ACTION_TEST_DELETE_AND_UPDATE_CONTACT -> CoroutineScope(Dispatchers.IO).launch { testDeleteAndUpdateContact(appContext) }
            ACTION_TEST_ARCHIVE_MEDIA_AND_CONTROLS -> CoroutineScope(Dispatchers.IO).launch { testArchiveMediaAndControls(appContext, intent.getStringExtra(EXTRA_TEXT)) }
            ACTION_TEST_ARCHIVE_FACETED_SEARCH -> CoroutineScope(Dispatchers.IO).launch { testArchiveFacetedSearch(appContext) }
            ACTION_TEST_IPTV_MEDIA_AND_CONTROLS -> CoroutineScope(Dispatchers.IO).launch { testIptvMediaAndControls(appContext, intent.getStringExtra(EXTRA_TEXT)) }
            ACTION_TEST_IPTV_PLAYBACK_ERROR -> CoroutineScope(Dispatchers.IO).launch { testIptvPlaybackError(appContext) }
            ACTION_TEST_NATURAL_PLAYBACK_END -> CoroutineScope(Dispatchers.IO).launch { testNaturalPlaybackEnd(appContext) }
            ACTION_TEST_ALARM_RING_DISMISS_SNOOZE -> CoroutineScope(Dispatchers.IO).launch { testAlarmRingDismissSnooze(appContext) }
            ACTION_DEBUG_CANCEL_ALARM_BY_REQUEST_CODE -> {
                val requestCode = intent.getIntExtra("requestCode", -1)
                if (requestCode == -1) {
                    Log.w(TAG, "DEBUG_CANCEL_ALARM_BY_REQUEST_CODE needs --ei requestCode <n>")
                } else {
                    AlarmScheduler.cancel(appContext, requestCode)
                    Log.i(TAG, "cancelled requestCode=$requestCode — allPending now: ${AlarmScheduler.allPending(appContext)}")
                }
            }
            else -> Log.w(TAG, "Unhandled action: ${intent.action}")
        }
    }

    private fun listSensors(context: Context) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        Log.i(TAG, "=== Sensor audit (F34) ===")
        var allPresent = true
        for ((type, name) in REQUIRED_SENSORS) {
            val sensor = sensorManager.getDefaultSensor(type)
            Log.i(TAG, "$name: ${if (sensor != null) "PRESENT (${sensor.name})" else "MISSING"}")
            if (sensor == null) allPresent = false
        }
        Log.i(TAG, "All required sensors present: $allPresent")
    }

    /** Real ContactsContract.RawContacts/Data insert via SaveContactExecutor, then verified
     *  independently (same "don't trust the executor's own report" pattern
     *  CalendarWriteExecutorInstrumentedTest uses) via a fresh ContactsContract.Data query. */
    private suspend fun testSaveContact(context: Context) {
        Log.i(TAG, "=== save_contact audit ===")
        val testName = "AgentOS audit test contact ${System.nanoTime()}"
        val testNumber = "5550001111"
        val result = SaveContactExecutor(context).execute(
            mapOf("name" to testName.asParam(), "number" to testNumber.asParam()),
            AgentContext(),
        )
        Log.i(TAG, "save_contact result: success=${result.success} latencyMs=${result.latencyMs} " +
            "errorReason=${result.errorReason} output=${result.output}")

        val found = context.contentResolver.query(
            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ?",
            arrayOf(testName),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0)
                val number = cursor.getString(1)
                Log.i(TAG, "independent verification: found contact name=\"$name\" number=\"$number\"")
                true
            } else {
                Log.e(TAG, "independent verification FAILED: no contact found with name \"$testName\"")
                false
            }
        } ?: false
        Log.i(TAG, "save_contact independently verified on device: $found")

        // Closes the loop on capability #1 (call an existing contact by name) for real: Phase
        // 2's "phone Sarah please" test proved the classifier/resolution *code path* works, but
        // had no real matching contact to complete against (this device's only real contacts
        // were carrier/emergency entries). Now there is one — resolve it by name and confirm it
        // comes back to the exact number just saved, not just "the code runs".
        val resolveOutcome = ResolveContactTool(context).execute(mapOf("target" to testName))
        Log.i(TAG, "resolve_contact by name \"$testName\" -> $resolveOutcome")
        val resolvedNumber = (resolveOutcome as? com.agentos.core.model.ToolOutcome.Success)?.result?.details?.get("number")
        Log.i(TAG, "capability #1 (call existing contact by name) end-to-end: " +
            "resolvedNumber=\"$resolvedNumber\" matchesSaved=${resolvedNumber == testNumber}")

        // Cleanup — this is a repeatable debug audit action, not a one-shot; don't leave a new
        // real contact behind on every run.
        val contactId = (result.output["contactId"] as? com.agentos.core.model.ParamValue.LongValue)?.value
        if (contactId != null) {
            val deleted = context.contentResolver.delete(
                android.provider.ContactsContract.RawContacts.CONTENT_URI,
                "${android.provider.ContactsContract.RawContacts._ID} = ?",
                arrayOf(contactId.toString()),
            )
            Log.i(TAG, "cleanup: deleted $deleted raw contact row(s) for id=$contactId")
        }
    }

    /**
     * The multi-instruction capability's real end-to-end proof: drives the actual
     * classify -> plan -> execute pipeline (same classifier/builder/safety-evaluator/registry
     * `AgentOSScreen` wires, not a stand-in) against Ilan's own literal example utterance,
     * approving both sequential CONFIRM gates (call, then save_contact) programmatically the
     * way a real user tapping "Confirm" twice would. Real call + real contact save,
     * user-authorized 2026-08-20 (same number as Phase 3/4's audits).
     */
    private suspend fun testCompoundCallAndSaveContact(context: Context) {
        Log.i(TAG, "=== compound make_call_and_save_contact audit ===")
        val utterance = "Call the number $AUDIT_TEST_PHONE_NUMBER and add to Contact as \"Ilan Jio Number\""
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, includeInSummary=${it.includeInSummary})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across ${confirmCount} confirm gate(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
                val userFacing = outcome.nodes.zip(outcome.results).filter { (n, _) -> n.includeInSummary }.map { it.second }
                val synthesized = ResultSynthesizer.synthesize(execution.domain, userFacing)
                Log.i(TAG, "synthesized result card: title=\"${synthesized.title}\" subtitle=\"${synthesized.subtitle}\"")
                Log.i(TAG, "compound capability verified: bothNodesRanAndJoined=${userFacing.size == 2 && synthesized.title.contains("·")}")
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }

        // Cleanup: this real-hardware proof run creates a real contact — remove it afterward
        // rather than leave it permanently, same convention as testSaveContact above.
        context.contentResolver.query(
            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.RAW_CONTACT_ID),
            "${android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ?",
            arrayOf("Ilan Jio Number"),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val rawContactId = cursor.getLong(0)
                val deleted = context.contentResolver.delete(
                    android.provider.ContactsContract.RawContacts.CONTENT_URI,
                    "${android.provider.ContactsContract.RawContacts._ID} = ?",
                    arrayOf(rawContactId.toString()),
                )
                Log.i(TAG, "cleanup: deleted $deleted raw contact row(s) for \"Ilan Jio Number\"")
            }
        }
    }

    /**
     * Real caller_id_lookup + block_number audit. Uses a 555-prefixed test number (reserved for
     * fictional/test use in North American numbering, same convention SaveContactExecutor's own
     * audit uses) — no real person is looked up or blocked. Confirms the graceful-degradation
     * path (no NUMVERIFY_API_KEY configured on this machine — expected, same "genuinely missing
     * dev credential" situation as Pixabay/Jamendo) alongside the local block-list, which needs
     * no key at all.
     */
    /** Real classify->plan->execute run of decline_call_with_message against whatever's
     *  actually ringing (CurrentRingingCall — no injection) — must be fired while a real call
     *  is ringing. Same "auto-approve every CONFIRM gate the harness hits" convention as
     *  testCompoundCallAndSaveContact — this really ends the ringing call and really sends the
     *  SMS. */
    private suspend fun testDeclineCallWithMessage(context: Context) {
        Log.i(TAG, "=== compound decline_call_with_message audit ===")
        val utterance = "Decline the call and text them saying Testing AgentOS decline-with-message"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, includeInSummary=${it.includeInSummary})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Real classify->plan->execute run of call_log_query against the phone's actual call
     *  history — read-only, no injection, works on whatever's already on the device (including
     *  an empty log, which CallLogQueryExecutor handles gracefully via count=0). */
    private suspend fun testCallLogQuery(context: Context) {
        Log.i(TAG, "=== call_log_query audit ===")
        val utterance = "Who called me"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        when (val outcome = execution.run()) {
            is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Real classify->plan->execute run of callback_last_call — same "auto-approve every
     *  CONFIRM gate the harness hits" convention as testCompoundCallAndSaveContact; this
     *  really places an outgoing call to whatever number is most recent in the call log. */
    private suspend fun testCallbackLastCall(context: Context) {
        Log.i(TAG, "=== callback_last_call audit ===")
        val utterance = "Call them back"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, includeInSummary=${it.includeInSummary})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /**
     * Verifies the emergency-number CONFIRM bypass at every real layer — EmergencyNumbers'
     * actual TelephonyManager/PhoneNumberUtils call, ResolveContactTool flagging it in its
     * result, RuleBasedSafetyEvaluator reading that flag — deliberately WITHOUT ever running a
     * full TaskGraphExecution for "112". A SILENT gate auto-executes immediately (that's the
     * entire point of the feature), and a real MakeCallExecutor.execute() genuinely dials
     * TelecomManager.placeCall() — actually reaching India's real emergency-services line as a
     * "test" would be a live misuse of an emergency responder, not a safe hardware check, so
     * this stops one step short: resolve_contact and the safety-gate computation run for real,
     * make_call itself never does. AUDIT_TEST_PHONE_NUMBER (an ordinary number) is the negative
     * control, proving the bypass is genuinely conditional, not a no-op that always returns
     * SILENT.
     */
    private suspend fun testEmergencyBypass(context: Context) {
        Log.i(TAG, "=== emergency-call CONFIRM bypass audit (no real call placed) ===")
        val emergencyNumber = "112"
        Log.i(TAG, "EmergencyNumbers.isEmergency($emergencyNumber) = ${EmergencyNumbers.isEmergency(context, emergencyNumber)}")
        Log.i(TAG, "EmergencyNumbers.isEmergency($AUDIT_TEST_PHONE_NUMBER) = ${EmergencyNumbers.isEmergency(context, AUDIT_TEST_PHONE_NUMBER)}")

        val makeCallSpec = ToolCatalog.specs.getValue(ToolNames.MAKE_CALL)
        val safety = RuleBasedSafetyEvaluator()
        val agentContext = AgentContextRepository.current()

        for (target in listOf(emergencyNumber, AUDIT_TEST_PHONE_NUMBER)) {
            val outcome = ResolveContactTool(context).execute(mapOf("target" to target))
            if (outcome !is ToolOutcome.Success) {
                Log.e(TAG, "resolve_contact($target) did not succeed: $outcome")
                continue
            }
            val gate = safety.evaluate(makeCallSpec, agentContext, outcome.result.details)
            Log.i(TAG, "target=$target resolve_contact.details=${outcome.result.details} -> gate=$gate")
        }
    }

    /** Real classify->plan->execute run of send_sms's new resolve_contact step —
     *  AUDIT_TEST_CONTACT_NAME is a contact *name*, not a number; the whole point is proving
     *  resolve_contact (not the raw text) supplies send_sms's destination. Ensures the contact
     *  actually exists first (real ContactsLookup check, ContactsContract insert if missing) —
     *  see AUDIT_TEST_CONTACT_NAME's kdoc for why this doesn't just assume it's already there.
     *  Same "auto-approve every CONFIRM gate" convention as testCompoundCallAndSaveContact —
     *  this really sends the SMS. */
    private suspend fun testSendSmsContactResolution(context: Context) {
        Log.i(TAG, "=== send_sms contact-resolution audit ===")
        val existing = ContactsLookup.query(context, AUDIT_TEST_CONTACT_NAME)
        if (existing.none { it.name == AUDIT_TEST_CONTACT_NAME }) {
            val saveResult = SaveContactExecutor(context).execute(
                mapOf("name" to AUDIT_TEST_CONTACT_NAME.asParam(), "number" to AUDIT_TEST_PHONE_NUMBER.asParam()),
                AgentContext(),
            )
            Log.i(TAG, "created prerequisite contact: success=${saveResult.success} errorReason=${saveResult.errorReason}")
            if (!saveResult.success) {
                Log.e(TAG, "cannot proceed without the prerequisite contact")
                return
            }
        } else {
            Log.i(TAG, "prerequisite contact already exists: $existing")
        }

        val utterance = "Text $AUDIT_TEST_CONTACT_NAME saying Testing AgentOS send_sms contact resolution"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, includeInSummary=${it.includeInSummary})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Real classify->plan->execute run of message_log_query against the phone's actual SMS
     *  inbox — read-only, no injection, works on whatever's already on the device (including
     *  an empty inbox, which MessageLogQueryExecutor handles gracefully via count=0). */
    private suspend fun testMessageLogQuery(context: Context) {
        Log.i(TAG, "=== message_log_query audit ===")
        val utterance = "Who texted me"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        when (val outcome = execution.run()) {
            is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Real classify->plan->execute run of reply_to_last_message — same "auto-approve every
     *  CONFIRM gate the harness hits" convention as testCompoundCallAndSaveContact; this
     *  really sends an SMS reply to whoever most recently texted this device. */
    private suspend fun testReplyToLastMessage(context: Context) {
        Log.i(TAG, "=== reply_to_last_message audit ===")
        val utterance = "Reply saying Testing AgentOS reply_to_last_message"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, includeInSummary=${it.includeInSummary})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Cross-service compound (2026-08-21): real classify->plan->execute run of
     *  who_called_and_texted — telephony read (call_log_query) -> messaging read
     *  (message_log_query, reusing call_log's own resolved number). Both SILENT, no CONFIRM
     *  gate on either half — read-only throughout, safe to run against whatever's already on
     *  the device. */
    private suspend fun testWhoCalledAndTexted(context: Context) {
        Log.i(TAG, "=== who_called_and_texted (cross-service compound) audit ===")
        val utterance = "Who called me and did they text too?"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, includeInSummary=${it.includeInSummary})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        when (val outcome = execution.run()) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s), no confirm gate hit (both SILENT)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Cross-service compound: real classify->plan->execute run of
     *  read_message_and_call_back — messaging read (message_log_query) -> telephony write
     *  (make_call), both depending on the same resolve_contact. Uses AUDIT_TEST_CONTACT_NAME
     *  (created if missing, same as testSendSmsContactResolution) — this really places an
     *  outgoing call, same "auto-approve every CONFIRM gate" convention as
     *  testCompoundCallAndSaveContact/testCallbackLastCall. */
    private suspend fun testReadMessageAndCallBack(context: Context) {
        Log.i(TAG, "=== read_message_and_call_back (cross-service compound) audit ===")
        val existing = ContactsLookup.query(context, AUDIT_TEST_CONTACT_NAME)
        if (existing.none { it.name == AUDIT_TEST_CONTACT_NAME }) {
            val saveResult = SaveContactExecutor(context).execute(
                mapOf("name" to AUDIT_TEST_CONTACT_NAME.asParam(), "number" to AUDIT_TEST_PHONE_NUMBER.asParam()),
                AgentContext(),
            )
            Log.i(TAG, "created prerequisite contact: success=${saveResult.success} errorReason=${saveResult.errorReason}")
            if (!saveResult.success) {
                Log.e(TAG, "cannot proceed without the prerequisite contact")
                return
            }
        } else {
            Log.i(TAG, "prerequisite contact already exists: $existing")
        }

        val utterance = "Read my last message from $AUDIT_TEST_CONTACT_NAME and call them back"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, includeInSummary=${it.includeInSummary})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Cross-service compound: real classify->plan->execute run of send_location — LOCATION
     *  read (get_location) -> MESSAGING write (send_sms), both depending on the same
     *  resolve_contact/location pair (see RuleBasedTaskGraphBuilder's send_location graph).
     *  Uses AUDIT_TEST_CONTACT_NAME (created if missing, same as testSendSmsContactResolution)
     *  — this really sends a text carrying a real Maps link built from AgentContextRepository's
     *  current fix, same "auto-approve every CONFIRM gate" convention as the other write-tests
     *  here. Requires a location fix to actually be present (SensorFusionService running,
     *  location permission granted) — logs and bails cleanly via the normal Failed path
     *  (LOCATION_UNAVAILABLE) otherwise, no special-casing needed here. */
    private suspend fun testSendLocation(context: Context) {
        Log.i(TAG, "=== send_location (cross-service compound) audit ===")
        val existing = ContactsLookup.query(context, AUDIT_TEST_CONTACT_NAME)
        if (existing.none { it.name == AUDIT_TEST_CONTACT_NAME }) {
            val saveResult = SaveContactExecutor(context).execute(
                mapOf("name" to AUDIT_TEST_CONTACT_NAME.asParam(), "number" to AUDIT_TEST_PHONE_NUMBER.asParam()),
                AgentContext(),
            )
            Log.i(TAG, "created prerequisite contact: success=${saveResult.success} errorReason=${saveResult.errorReason}")
            if (!saveResult.success) {
                Log.e(TAG, "cannot proceed without the prerequisite contact")
                return
            }
        } else {
            Log.i(TAG, "prerequisite contact already exists: $existing")
        }

        val utterance = "Text $AUDIT_TEST_CONTACT_NAME my location"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, includeInSummary=${it.includeInSummary})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 1 — real classify->plan->execute run
     *  of "navigate to X": a real Nominatim geocode (ResolvePlaceExecutor), then a real geo:
     *  ACTION_VIEW intent genuinely launching whatever maps app is installed
     *  (OpenNavigationExecutor). Both nodes are SILENT — no CONFIRM gate expected. */
    private suspend fun testOpenNavigation(context: Context, place: String) {
        Log.i(TAG, "=== open_navigation audit (place=\"$place\") ===")
        val utterance = "Navigate to $place"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, dependsOn=${it.dependsOn})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        val outcome = execution.run()
        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1 — two real classify->plan->execute
     *  runs back to back: "save this place as [label]" (SILENT, no gate), then "navigate to
     *  [label]" — confirming the second command's own resolve_place node finds the just-saved
     *  NamedPlaceEntity rather than falling through to a real Nominatim geocode of a nonsense
     *  test nickname (which would legitimately fail to resolve, catching a real regression if
     *  the named-place lookup were ever accidentally skipped). */
    private suspend fun testSaveAndNavigateNamedPlace(context: Context, label: String) {
        Log.i(TAG, "=== save_named_place + open_navigation audit (label=\"$label\") ===")
        val classifier = RuleBasedIntentClassifier()
        val builder = RuleBasedTaskGraphBuilder()
        val registry = NativeToolRegistry.build(context)

        val saveIntent = classifier.classify("Save this place as $label")
        Log.i(TAG, "classified(save): domain=${saveIntent.domain} action=${saveIntent.action} slots=${saveIntent.slots}")
        val saveGraph = builder.build(saveIntent)
        if (saveGraph == null) {
            Log.e(TAG, "planner returned null for save step — cannot proceed")
            return
        }
        val saveOutcome = TaskGraphExecution(saveGraph, registry, RuleBasedSafetyEvaluator(), saveIntent.domain, AgentContextRepository.current()).run()
        if (saveOutcome !is ExecutionOutcome.Completed) {
            Log.e(TAG, "save step did not complete: $saveOutcome")
            return
        }
        Log.i(TAG, "save step completed: ${saveOutcome.results}")

        val navigateIntent = classifier.classify("Navigate to $label")
        Log.i(TAG, "classified(navigate): domain=${navigateIntent.domain} action=${navigateIntent.action} slots=${navigateIntent.slots}")
        val navigateGraph = builder.build(navigateIntent)
        if (navigateGraph == null) {
            Log.e(TAG, "planner returned null for navigate step — cannot proceed")
            return
        }
        val navigateOutcome = TaskGraphExecution(navigateGraph, registry, RuleBasedSafetyEvaluator(), navigateIntent.domain, AgentContextRepository.current()).run()
        when (navigateOutcome) {
            is ExecutionOutcome.Completed -> Log.i(TAG, "navigate step completed: ${navigateOutcome.results}")
            is ExecutionOutcome.Failed -> Log.e(TAG, "navigate step FAILED: ${navigateOutcome.reason}")
            else -> Log.e(TAG, "unexpected navigate outcome: $navigateOutcome")
        }
    }

    /** Real classify->plan->execute run of AGENTOS_FEATURE_BACKLOG.md's own named compound
     *  demo — same prerequisite-contact/CONFIRM-auto-approve pattern [testSendLocation] uses
     *  right above. Confirms the immediate half for real (a real SMS actually sent); the
     *  deferred half (schedule_delayed_call, SILENT — no gate to approve here) is confirmed
     *  indirectly via its own successSummary log line, not by waiting for the real 10-minute
     *  SUGGEST card — see ACTION_TEST_SEND_AND_SCHEDULE_CALL's own kdoc for how to confirm
     *  that part. */
    private suspend fun testSendAndScheduleCall(context: Context) {
        Log.i(TAG, "=== send_sms_and_schedule_call (cross-service compound) audit ===")
        val existing = ContactsLookup.query(context, AUDIT_TEST_CONTACT_NAME)
        if (existing.none { it.name == AUDIT_TEST_CONTACT_NAME }) {
            val saveResult = SaveContactExecutor(context).execute(
                mapOf("name" to AUDIT_TEST_CONTACT_NAME.asParam(), "number" to AUDIT_TEST_PHONE_NUMBER.asParam()),
                AgentContext(),
            )
            Log.i(TAG, "created prerequisite contact: success=${saveResult.success} errorReason=${saveResult.errorReason}")
            if (!saveResult.success) {
                Log.e(TAG, "cannot proceed without the prerequisite contact")
                return
            }
        } else {
            Log.i(TAG, "prerequisite contact already exists: $existing")
        }

        val utterance = "Text $AUDIT_TEST_CONTACT_NAME saying I'm on my way and call her in 10 minutes"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, dependsOn=${it.dependsOn})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
                Log.i(TAG, "check ProactiveLayerDebugReceiver's LIST action in ~10 minutes for the real deferred SUGGEST card")
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Shared by the 3 Messaging Tier 2 audits below (AGENTOS_FEATURE_BACKLOG.md) — creates
     *  AUDIT_TEST_CONTACT_NAME if it doesn't already exist (the same prerequisite
     *  testSendLocation/testSendAndScheduleCall each set up inline for themselves; factored out
     *  here only for these 3 new call sites, not retrofitted onto the existing two). */
    private suspend fun ensureAuditContact(context: Context): Boolean {
        val existing = ContactsLookup.query(context, AUDIT_TEST_CONTACT_NAME)
        if (existing.any { it.name == AUDIT_TEST_CONTACT_NAME }) return true
        val saveResult = SaveContactExecutor(context).execute(
            mapOf("name" to AUDIT_TEST_CONTACT_NAME.asParam(), "number" to AUDIT_TEST_PHONE_NUMBER.asParam()),
            AgentContext(),
        )
        Log.i(TAG, "created prerequisite contact: success=${saveResult.success} errorReason=${saveResult.errorReason}")
        return saveResult.success
    }

    /** Shared by the 3 Messaging Tier 2 audits below — real classify->plan->execute run, same
     *  CONFIRM-gate auto-approve loop every audit in this file already uses. */
    private suspend fun runMessagingAudit(context: Context, label: String, utterance: String) {
        Log.i(TAG, "=== $label audit ===")
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")
        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, dependsOn=${it.dependsOn})" }}")
        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }
        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** "Show me my conversation with Priya" — real, both directions, needs real message
     *  history to produce non-empty results (same honest "may be empty on this device" caveat
     *  read-only audits elsewhere in this file already carry). */
    private suspend fun testConversationQuery(context: Context) {
        if (!ensureAuditContact(context)) return
        runMessagingAudit(context, "conversation_query", "Show me my conversation with $AUDIT_TEST_CONTACT_NAME")
    }

    /** "Delete my message thread with Priya" — real ContentResolver.delete, only expected to
     *  actually remove anything once AgentOS holds the default-SMS-app role (see
     *  DeleteMessageThreadExecutor's own kdoc); reports 0 deleted honestly otherwise, same
     *  MARK_MESSAGES_READ-style degradation, not a crash. */
    private suspend fun testDeleteMessageThread(context: Context) {
        if (!ensureAuditContact(context)) return
        runMessagingAudit(context, "delete_message_thread", "Delete my message thread with $AUDIT_TEST_CONTACT_NAME")
    }

    /** "Block X and delete our message thread" — AGENTOS_FEATURE_BACKLOG.md's own named
     *  compound demo, the one item that was blocked on the default-SMS-app role. Real
     *  block_number (CONFIRM-gated) + delete_message_thread, both off one resolve_contact.
     *
     *  Deliberately does NOT reuse AUDIT_TEST_CONTACT_NAME/AUDIT_TEST_PHONE_NUMBER, unlike
     *  every other audit in this file: BLOCK_NUMBER is IRREVERSIBLE (no `unblock_number` tool
     *  exists — see ToolCatalog's own comment on it), and that shared contact's real number is
     *  what every *other* telephony/messaging audit here depends on for real calls/texts —
     *  blocking it would silently break every one of those for the rest of this device's life.
     *  Uses its own disposable synthetic contact instead. */
    private suspend fun testBlockAndDeleteThread(context: Context) {
        val existing = ContactsLookup.query(context, BLOCK_TEST_CONTACT_NAME)
        if (existing.none { it.name == BLOCK_TEST_CONTACT_NAME }) {
            val saveResult = SaveContactExecutor(context).execute(
                mapOf("name" to BLOCK_TEST_CONTACT_NAME.asParam(), "number" to BLOCK_TEST_PHONE_NUMBER.asParam()),
                AgentContext(),
            )
            Log.i(TAG, "created disposable block-test contact: success=${saveResult.success} errorReason=${saveResult.errorReason}")
            if (!saveResult.success) {
                Log.e(TAG, "cannot proceed without the prerequisite contact")
                return
            }
        }
        runMessagingAudit(context, "block_and_delete_thread", "Block $BLOCK_TEST_CONTACT_NAME and delete our message thread")
    }

    /** Deterministic verification of MissedCallAutoResponder's own decision logic — calls
     *  onMissedCall directly with a synthetic number, bypassing IncomingCallListener's real
     *  RINGING->IDLE detection (that half needs an actual ringing, unanswered call from another
     *  device; not simulated here, same real-hardware-only gap ACTION_TEST_DECLINE_WITH_MESSAGE
     *  documents for itself). Verifies the number is neither a saved contact nor already
     *  spam-blocked (the default "5551234567" is neither, unless a prior test run left it
     *  blocked — logged either way, not assumed), then confirms a real SMS actually sent by
     *  checking IncomingEventBus for the MissedCallAutoTexted trace. Re-running against the same
     *  number a second time is expected to log "already texted" and send nothing — see
     *  MissedCallAutoResponder's own per-process dedupe. */
    private suspend fun testMissedCallAutoText(context: Context, number: String) {
        Log.i(TAG, "=== missed-call auto-text audit (number=$number) ===")
        val isContact = ContactsLookup.queryByNumber(context, number) != null
        val isSpam = SpamListStore.isBlocked(context, number)
        Log.i(TAG, "pre-check: isContact=$isContact isSpam=$isSpam (auto-text only fires when both are false)")

        val events = mutableListOf<IncomingEvent>()
        val collectJob = CoroutineScope(Dispatchers.IO).launch {
            IncomingEventBus.events.collect { events += it }
        }
        MissedCallAutoResponder.onMissedCall(context, number)
        delay(2_000)
        collectJob.cancel()

        val texted = events.filterIsInstance<IncomingEvent.MissedCallAutoTexted>().any { it.number == number }
        Log.i(TAG, "MissedCallAutoTexted observed for $number: $texted (expected iff isContact=false and isSpam=false)")
    }

    /** Telephony Tier 1 batch: real AudioManager mute/speakerphone control, direct executor
     *  calls (no classify->plan->execute needed — these are single, no-param tools). Same
     *  "callable with nothing actually in a call" tolerance ACTION_TEST_ANSWER_CALL/
     *  ACTION_TEST_REJECT_CALL already have — setMicrophoneMute()/setSpeakerphoneOn() are
     *  documented to just set AudioManager state regardless of call state, not to throw. Only
     *  real hardware (a live call, with someone on the other end to confirm the audible effect)
     *  can verify these actually work, not just "didn't crash" — logged clearly either way. */
    private suspend fun testCallAudioControls(context: Context) {
        Log.i(TAG, "=== call audio controls audit (mute/unmute/speakerphone) ===")
        val mute = MuteCallExecutor(context).execute(emptyMap(), AgentContext())
        Log.i(TAG, "mute_call: success=${mute.success} output=${mute.output}")
        val unmute = UnmuteCallExecutor(context).execute(emptyMap(), AgentContext())
        Log.i(TAG, "unmute_call: success=${unmute.success} output=${unmute.output}")
        val speakerOn = SpeakerphoneOnExecutor(context).execute(emptyMap(), AgentContext())
        Log.i(TAG, "speakerphone_on: success=${speakerOn.success} output=${speakerOn.output}")
        val speakerOff = SpeakerphoneOffExecutor(context).execute(emptyMap(), AgentContext())
        Log.i(TAG, "speakerphone_off: success=${speakerOff.success} output=${speakerOff.output}")
    }

    /** AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2, Phase 3 — needs a real active call already
     *  in progress (place one first, e.g. ACTION_TEST_DUAL_SIM_CALL) since, unlike mute/
     *  speakerphone above, hold/resume act on InCallState's live Call reference, which only
     *  exists once AgentOsInCallService has a real call bound to it. */
    private suspend fun testHoldResumeCall(context: Context) {
        Log.i(TAG, "=== hold/resume call audit (needs a real active call already in progress) ===")
        val hold = HoldCallExecutor(context).execute(emptyMap(), AgentContext())
        Log.i(TAG, "hold_call: success=${hold.success} errorReason=${hold.errorReason}")
        delay(2_000)
        val resume = ResumeCallExecutor(context).execute(emptyMap(), AgentContext())
        Log.i(TAG, "resume_call: success=${resume.success} errorReason=${resume.errorReason}")
    }

    /** Same real active-call precondition as [testHoldResumeCall] — a real DTMF tone against a
     *  live IVR (bank/carrier support line) is the most realistic single-call verification. */
    private suspend fun testSendDtmf(context: Context, digits: String) {
        Log.i(TAG, "=== send_dtmf audit (needs a real active call already in progress), digits=$digits ===")
        val result = SendDtmfExecutor(context).execute(mapOf("digits" to digits.asParam()), AgentContext())
        Log.i(TAG, "send_dtmf: success=${result.success} errorReason=${result.errorReason} output=${result.output}")
    }

    /** Genuinely the hardest real-hardware precondition in this entire file: needs TWO
     *  simultaneous real calls (a second phone calling in while a first call from a third phone
     *  is already active), not achievable from a single other test device the way every other
     *  audit here manages with one. Logs a clear "skipped" rather than a false pass when that
     *  precondition isn't met — same honest-skip convention [testMissedCallAutoText] already
     *  sets for its own real-hardware-only gap. */
    private suspend fun testMergeCalls(context: Context) {
        Log.i(TAG, "=== merge_calls audit (needs TWO simultaneous real active calls) ===")
        val result = MergeCallsExecutor(context).execute(emptyMap(), AgentContext())
        if (!result.success && result.errorReason?.contains("need two active calls") == true) {
            Log.w(TAG, "skipped — only one (or zero) real calls active right now, precondition not met")
        } else {
            Log.i(TAG, "merge_calls: success=${result.success} errorReason=${result.errorReason}")
        }
    }

    /** Telephony Tier 1 batch: real classify->plan->execute run of "call X on SIM <n>" —
     *  verifies the "sim" slot survives classify->plan (RuleBasedIntentClassifier ->
     *  RuleBasedTaskGraphBuilder) and that MakeCallExecutor's own resolvePhoneAccountHandle
     *  actually resolves a real PhoneAccountHandle on this dual-SIM device (the result's
     *  "simResolved" output — see MakeCallExecutor's kdoc). Places a real outgoing call to
     *  AUDIT_TEST_CONTACT_NAME, same "auto-approve every CONFIRM gate" convention as the other
     *  write-tests here. */
    private suspend fun testDualSimCall(context: Context, sim: String) {
        Log.i(TAG, "=== dual-SIM make_call audit (sim=$sim) ===")
        val existing = ContactsLookup.query(context, AUDIT_TEST_CONTACT_NAME)
        if (existing.none { it.name == AUDIT_TEST_CONTACT_NAME }) {
            val saveResult = SaveContactExecutor(context).execute(
                mapOf("name" to AUDIT_TEST_CONTACT_NAME.asParam(), "number" to AUDIT_TEST_PHONE_NUMBER.asParam()),
                AgentContext(),
            )
            Log.i(TAG, "created prerequisite contact: success=${saveResult.success} errorReason=${saveResult.errorReason}")
            if (!saveResult.success) {
                Log.e(TAG, "cannot proceed without the prerequisite contact")
                return
            }
        } else {
            Log.i(TAG, "prerequisite contact already exists: $existing")
        }

        val utterance = "Call $AUDIT_TEST_CONTACT_NAME on SIM $sim"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, params=${it.params})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Telephony Tier 1 batch: real UnknownCallerPolicy toggle via the real executors, then
     *  re-derives AgentOsCallScreeningService.onScreenCall's own decision (isContact + the
     *  toggle) against a synthetic non-contact number — confirms the decision actually flips
     *  with the toggle. Doesn't call onScreenCall itself (needs a real telecom Call.Details, see
     *  ACTION_TEST_SILENCE_UNKNOWN_CALLERS's own kdoc); a real silently-rejected call from
     *  another device is the only way to verify the live end-to-end path. Leaves the toggle off
     *  when done, regardless of where it started — a debug run shouldn't leave a real behavior
     *  change in place afterward. */
    private suspend fun testSilenceUnknownCallers(context: Context) {
        Log.i(TAG, "=== silence-unknown-callers policy audit ===")
        val testNumber = "5557778899"
        val isContact = ContactsLookup.queryByNumber(context, testNumber) != null
        Log.i(TAG, "test number $testNumber isContact=$isContact (expect false — a real contact would never be silenced)")

        Log.i(TAG, "before: isSilencingUnknownCallers=${UnknownCallerPolicy.isSilencingUnknownCallers(context)}")

        val onResult = SilenceUnknownCallersExecutor(context).execute(emptyMap(), AgentContext())
        Log.i(TAG, "silence_unknown_callers: success=${onResult.success} output=${onResult.output}")
        val silencingOn = UnknownCallerPolicy.isSilencingUnknownCallers(context)
        val nowSilencedOrRejected = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) "SILENCED (setSilenceCall)" else "REJECTED (pre-API 31 fallback)"
        Log.i(TAG, "after enabling: isSilencingUnknownCallers=$silencingOn — a call from $testNumber would now be ${if (silencingOn && !isContact) nowSilencedOrRejected else "allowed to ring"}")

        val offResult = StopSilencingUnknownCallersExecutor(context).execute(emptyMap(), AgentContext())
        Log.i(TAG, "stop_silencing_unknown_callers: success=${offResult.success} output=${offResult.output}")
        val silencingOff = UnknownCallerPolicy.isSilencingUnknownCallers(context)
        Log.i(TAG, "after disabling: isSilencingUnknownCallers=$silencingOff — a call from $testNumber would now be allowed to ring")
    }

    /** Group send: real classify->plan->execute run of "text X and Y saying...", 2 recipients —
     *  see ACTION_TEST_GROUP_SEND's own kdoc for why both resolve to the same real number here,
     *  and why that's still a meaningful hardware check even though it can't exercise the
     *  cross-recipient-clobbering property (TaskGraphExecutionTest's own JVM test already proves
     *  that deterministically). Auto-approves both CONFIRM gates in turn, same convention as
     *  every other write-test here — this really sends 2 texts. */
    private suspend fun testGroupSend(context: Context) {
        Log.i(TAG, "=== group send (2 recipients) audit ===")
        val existing = ContactsLookup.query(context, AUDIT_TEST_CONTACT_NAME)
        if (existing.none { it.name == AUDIT_TEST_CONTACT_NAME }) {
            val saveResult = SaveContactExecutor(context).execute(
                mapOf("name" to AUDIT_TEST_CONTACT_NAME.asParam(), "number" to AUDIT_TEST_PHONE_NUMBER.asParam()),
                AgentContext(),
            )
            Log.i(TAG, "created prerequisite contact: success=${saveResult.success} errorReason=${saveResult.errorReason}")
            if (!saveResult.success) {
                Log.e(TAG, "cannot proceed without the prerequisite contact")
                return
            }
        } else {
            Log.i(TAG, "prerequisite contact already exists: $existing")
        }

        val utterance = "Text $AUDIT_TEST_CONTACT_NAME and $AUDIT_TEST_PHONE_NUMBER saying Group send hardware test"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, dependsOn=${it.dependsOn})" }}")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s) (expect 2 confirm gates, one per recipient)")
                outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Real classify->plan->execute run of calendar_write against an explicit "tomorrow at
     *  3pm" utterance, then reads the real Calendar Provider row back by the eventId the tool
     *  itself returned — ground truth, not just trusting the tool's own echoed startMillis.
     *  Same "auto-approve every CONFIRM gate" convention as the other write-tests here; a local
     *  calendar write has no reach outside the device, left in place afterward (harmless test
     *  data, same as every other test contact/event this session has created). */
    private suspend fun testCalendarDateTimeParsing(context: Context) {
        Log.i(TAG, "=== calendar_write date-time parsing audit ===")
        val utterance = "Add AgentOS date-time parsing test to my calendar tomorrow at 3pm"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        val plannedStart = graph.nodes.single().params["startMillis"]?.toLongOrNull()
        Log.i(TAG, "planned startMillis=$plannedStart (${plannedStart?.let { java.util.Date(it) }})")

        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())

        var outcome = execution.run()
        var confirmCount = 0
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            confirmCount++
            Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }

        when (outcome) {
            is ExecutionOutcome.Completed -> {
                Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                outcome.results.forEach { Log.i(TAG, "  result: $it") }
                val eventId = outcome.results.last().details["eventId"]?.toLongOrNull()
                if (eventId == null) {
                    Log.e(TAG, "no eventId in result — cannot verify against the real Calendar Provider")
                    return
                }
                context.contentResolver.query(
                    android.content.ContentUris.withAppendedId(android.provider.CalendarContract.Events.CONTENT_URI, eventId),
                    arrayOf(android.provider.CalendarContract.Events.TITLE, android.provider.CalendarContract.Events.DTSTART),
                    null, null, null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val title = cursor.getString(0)
                        val dtstart = cursor.getLong(1)
                        Log.i(TAG, "real Calendar Provider row: eventId=$eventId title=\"$title\" DTSTART=$dtstart (${java.util.Date(dtstart)})")
                    } else {
                        Log.e(TAG, "eventId=$eventId not found in the real Calendar Provider")
                    }
                }
            }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 2 — creates a real test calendar
     *  event 45 minutes from now (via the real calendar_write tool, same real-hardware path
     *  [testCalendarDateTimeParsing] above uses) and, since CalendarWriteExecutor has no
     *  `location` param yet (that plan doc's own "explicitly not building this pass" note),
     *  patches a real EVENT_LOCATION directly onto it for this debug-only test event. Then runs
     *  TravelRoutingPrompt's real check directly (bypassing the 15-minute worker cadence) and
     *  confirms a real ScheduledIntentEntity row was proposed for it. `--es text` is a real,
     *  geocodable place/address near the device's current real location — a place too far away
     *  will legitimately produce a "too close to make it" skip instead of a proposal, which is
     *  itself correct behavior, not a test failure. */
    private suspend fun testTravelRoutingPrompt(context: Context, address: String, minutesAhead: Int = 45) {
        Log.i(TAG, "=== travel_routing_prompt audit (address=\"$address\") ===")
        // DateTimePhraseParser only supports absolute "at H:MM am/pm" phrasing, not relative
        // "in N minutes" — compute the real absolute clock time 45 minutes from now instead of
        // guessing the parser supports something it doesn't.
        val targetTimeLabel = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
            .format(System.currentTimeMillis() + minutesAhead * 60_000L)
        val utterance = "Add AgentOS travel routing test to my calendar at $targetTimeLabel"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")
        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        var outcome = execution.run()
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            Log.i(TAG, "confirm gate: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
            execution.approveCurrent()
            outcome = execution.run()
        }
        val eventId = (outcome as? ExecutionOutcome.Completed)?.results?.last()?.details?.get("eventId")?.toLongOrNull()
        if (eventId == null) {
            Log.e(TAG, "couldn't create test calendar event: $outcome")
            return
        }
        val values = android.content.ContentValues().apply {
            put(android.provider.CalendarContract.Events.EVENT_LOCATION, address)
        }
        val updated = context.contentResolver.update(
            android.content.ContentUris.withAppendedId(android.provider.CalendarContract.Events.CONTENT_URI, eventId),
            values, null, null,
        )
        Log.i(TAG, "set EVENT_LOCATION on real event id=$eventId: rows updated=$updated")

        com.agentos.app.proactive.TravelRoutingPrompt.checkForUpcomingTrips(context)

        val category = "travel_routing:$eventId"
        val dao = com.agentos.app.data.AgentDatabase.get(context).scheduledIntentDao()
        val pending = dao.allWithCategory(category)
        Log.i(TAG, "pending suggestion(s) for category=$category: $pending")
        pending.forEach { Log.i(TAG, "card: ${it.description}\ngraph: ${it.taskGraphJson}") }
    }

    /** Real classify->plan->execute run of set_timer — SILENT, no CONFIRM gate, dispatches
     *  ACTION_SET_TIMER to whatever app handles it (the Clock app) and really starts a visible
     *  countdown, same "dispatch only, can't confirm it was saved" caveat SetAlarmExecutor's
     *  own kdoc documents. */
    private suspend fun testSetTimer(context: Context) {
        Log.i(TAG, "=== set_timer audit ===")
        val utterance = "Set a timer for 1 minute"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        when (val outcome = execution.run()) {
            is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Real classify->plan->execute run of next_alarm_query — real AlarmManager.
     *  getNextAlarmClock() read, no injection, works against whatever's actually scheduled on
     *  the device (including "no alarm set", which NextAlarmQueryExecutor handles gracefully
     *  via hasAlarm=false). */
    private suspend fun testNextAlarmQuery(context: Context) {
        Log.i(TAG, "=== next_alarm_query audit ===")
        val utterance = "What alarms do I have"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        when (val outcome = execution.run()) {
            is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Real classify->plan->execute run of device_status_query — read-only, verifies battery/
     *  network/deviceInPocket are actually flowing from AgentContextRepository's live snapshot,
     *  not just present in the model as dead fields. */
    private suspend fun testDeviceStatusQuery(context: Context) {
        Log.i(TAG, "=== device_status_query audit ===")
        val utterance = "What's my battery level"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        when (val outcome = execution.run()) {
            is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /**
     * Real classify->plan->execute runs of bluetooth_status_query, bluetooth_on, and
     * bluetooth_off in sequence — status first (whatever the real starting state is), then
     * on (only actually dispatches the system consent dialog if Bluetooth was off; watch the
     * screen for a real prompt), then off (a genuine `disable()` attempt). **Confirmed on real
     * F34 hardware (2026-09-02)**: both directions work end to end — `disable()` did not throw
     * `SecurityException` as originally expected from `BLUETOOTH_PRIVILEGED` gating; the radio
     * genuinely powered off (verified via `settings get global bluetooth_on`).
     */
    private suspend fun testBluetoothControls(context: Context) {
        Log.i(TAG, "=== bluetooth_status_query / bluetooth_on / bluetooth_off audit ===")
        val classifier = RuleBasedIntentClassifier()
        val registry = NativeToolRegistry.build(context)

        suspend fun runUtterance(utterance: String) {
            val intent = classifier.classify(utterance)
            Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")
            val graph = RuleBasedTaskGraphBuilder().build(intent)
            if (graph == null) {
                Log.e(TAG, "planner returned null for \"$utterance\" — cannot proceed")
                return
            }
            val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
            when (val outcome = execution.run()) {
                is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
                is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
                else -> Log.e(TAG, "unexpected outcome: $outcome")
            }
        }

        runUtterance("Bluetooth status")
        runUtterance("Turn on bluetooth")
        delay(3_000L)
        runUtterance("Turn off bluetooth")
        runUtterance("Bluetooth status")
        Log.i(TAG, "=== bluetooth controls audit complete ===")
    }

    /**
     * Real classify->plan->execute runs of wifi_status_query, wifi_on, and wifi_off in
     * sequence. Unlike Bluetooth's `ACTION_REQUEST_ENABLE` dialog, `setWifiEnabled()` is a
     * direct, no-UI call — Android's documented Device Owner/Profile Owner exception to the
     * API 29+ "regular apps get a no-op" restriction means this is expected to actually turn
     * WiFi off and back on for real, not just log a refusal. If it *does* fail on this
     * device, that's a genuine, useful finding (means the exception doesn't apply the way
     * assumed) — logged either way, not silently treated as success.
     */
    private suspend fun testWifiControls(context: Context) {
        Log.i(TAG, "=== wifi_status_query / wifi_on / wifi_off audit ===")
        val classifier = RuleBasedIntentClassifier()
        val registry = NativeToolRegistry.build(context)

        suspend fun runUtterance(utterance: String) {
            val intent = classifier.classify(utterance)
            Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")
            val graph = RuleBasedTaskGraphBuilder().build(intent)
            if (graph == null) {
                Log.e(TAG, "planner returned null for \"$utterance\" — cannot proceed")
                return
            }
            val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
            when (val outcome = execution.run()) {
                is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
                is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
                else -> Log.e(TAG, "unexpected outcome: $outcome")
            }
        }

        runUtterance("WiFi status")
        runUtterance("Turn off wifi")
        delay(3_000L)
        runUtterance("WiFi status")
        runUtterance("Turn on wifi")
        delay(3_000L)
        runUtterance("WiFi status")
        Log.i(TAG, "=== wifi controls audit complete ===")
    }

    /**
     * Real classify->plan->execute run of "scan text" (camera_ocr) through the actual
     * RuleBasedSafetyEvaluator gate, reading AgentContextRepository's live sensor snapshot —
     * unlike ACTION_TEST_CAMERA_OCR, which calls CameraOcrExecutor directly with a hardcoded
     * default AgentContext() and never touches the safety gate at all. Baseline (device not
     * in pocket) should come back AwaitingConfirmation(gate=CONFIRM_ONCE) — camera_ocr's own
     * ungated tier. With the proximity sensor covered (device in a pocket, or face-down on a
     * surface pressing it) at the moment this fires, RuleBasedSafetyEvaluator's
     * deviceInPocket-blocks-camera_ocr rule should instead produce Failed("Blocked: ...").
     */
    private suspend fun testCameraOcrSafetyGate(context: Context) {
        Log.i(TAG, "=== camera_ocr safety-gate audit ===")
        val utterance = "Scan text"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        val liveContext = AgentContextRepository.current()
        Log.i(TAG, "live AgentContext at fire time: deviceInPocket=${liveContext.deviceInPocket}, " +
            "activityState=${liveContext.activityState}, batteryLevel=${liveContext.batteryLevel}")
        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, liveContext)
        when (val outcome = execution.run()) {
            is ExecutionOutcome.AwaitingConfirmation -> Log.i(TAG, "gate=${outcome.gate} (not blocked) — ${outcome.description}")
            is ExecutionOutcome.Failed -> Log.i(TAG, "FAILED (expected if deviceInPocket=true): ${outcome.reason}")
            is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
        Log.i(TAG, "=== camera_ocr safety-gate audit complete ===")
    }

    /**
     * Real classify->plan->execute run of wifi_connect against a real nearby network —
     * requires `textOverride` naming a real SSID (see ACTION_TEST_WIFI_CONNECT's own kdoc for
     * the exact `--es text` shape), since there's no hardcoded default that could possibly be
     * correct across devices/environments. Uses addNetworkPrivileged (API 30+, a real Device
     * Owner privilege) — see WifiConnectExecutor's kdoc.
     */
    private suspend fun testWifiConnect(context: Context, textOverride: String?) {
        Log.i(TAG, "=== wifi_connect audit ===")
        val utterance = textOverride
        if (utterance.isNullOrBlank()) {
            Log.e(TAG, "no --es text given — need a real utterance naming a real nearby SSID, " +
                "e.g. \"Connect to wifi <SSID> with password <password>\". Cannot proceed.")
            return
        }
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        var outcome = execution.run()
        if (outcome is ExecutionOutcome.AwaitingConfirmation) {
            Log.i(TAG, "confirm gate: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\" — auto-approving")
            execution.approveCurrent()
            outcome = execution.run()
        }
        when (val finalOutcome = outcome) {
            is ExecutionOutcome.Completed -> finalOutcome.results.forEach { Log.i(TAG, "result: $it") }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${finalOutcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $finalOutcome")
        }
        Log.i(TAG, "=== wifi_connect audit complete ===")
    }

    /** Real classify->plan->execute run of the bare "list my contacts" rule — read-only, no
     *  injection, works against whatever's already saved on the device. */
    private suspend fun testListContacts(context: Context) {
        Log.i(TAG, "=== list my contacts audit ===")
        val utterance = "List my contacts"
        val classifier = RuleBasedIntentClassifier()
        val intent = classifier.classify(utterance)
        Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")

        val graph = RuleBasedTaskGraphBuilder().build(intent)
        if (graph == null) {
            Log.e(TAG, "planner returned null — cannot proceed")
            return
        }
        val registry = NativeToolRegistry.build(context)
        val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        when (val outcome = execution.run()) {
            is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
            is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "unexpected outcome: $outcome")
        }
    }

    /** Creates a fresh throwaway contact (own name/number, not AUDIT_TEST_CONTACT_NAME/
     *  AUDIT_TEST_PHONE_NUMBER — those are Ilan's real, authorized number, not something to
     *  update/delete), then real classify->plan->execute runs of update_contact then
     *  delete_contact against it by name — resolve_contact's own fuzzy match, same as any real
     *  voice command, not a direct id lookup. Same "auto-approve every CONFIRM gate" convention
     *  as the other write-tests here. */
    private suspend fun testDeleteAndUpdateContact(context: Context) {
        Log.i(TAG, "=== delete_contact + update_contact audit ===")
        val testName = "AgentOS contact audit ${System.nanoTime()}"
        val originalNumber = "5550001234"
        val updatedNumber = "5550005678"

        val saveResult = SaveContactExecutor(context).execute(
            mapOf("name" to testName.asParam(), "number" to originalNumber.asParam()),
            AgentContext(),
        )
        Log.i(TAG, "created throwaway contact: success=${saveResult.success} output=${saveResult.output}")
        if (!saveResult.success) {
            Log.e(TAG, "cannot proceed without the throwaway contact")
            return
        }

        val classifier = RuleBasedIntentClassifier()
        val registry = NativeToolRegistry.build(context)

        suspend fun runUtterance(utterance: String) {
            val intent = classifier.classify(utterance)
            Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")
            val graph = RuleBasedTaskGraphBuilder().build(intent)
            if (graph == null) {
                Log.e(TAG, "planner returned null — cannot proceed")
                return
            }
            Log.i(TAG, "plan: ${graph.nodes.map { "${it.id}(${it.toolName}, includeInSummary=${it.includeInSummary})" }}")
            val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
            var outcome = execution.run()
            var confirmCount = 0
            while (outcome is ExecutionOutcome.AwaitingConfirmation) {
                confirmCount++
                Log.i(TAG, "confirm gate #$confirmCount: node=${outcome.node.id} gate=${outcome.gate} description=\"${outcome.description}\"")
                execution.approveCurrent()
                outcome = execution.run()
            }
            when (outcome) {
                is ExecutionOutcome.Completed -> {
                    Log.i(TAG, "completed: ${outcome.results.size} result(s) across $confirmCount confirm gate(s)")
                    outcome.results.forEachIndexed { i, r -> Log.i(TAG, "  result[$i] (node=${outcome.nodes.getOrNull(i)?.id}): $r") }
                }
                is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
                else -> Log.e(TAG, "unexpected outcome: $outcome")
            }
        }

        runUtterance("Update $testName's number to $updatedNumber")
        runUtterance("Delete $testName from my contacts")
    }

    /** Real classify->plan->execute run of play_archive_media (a real archive.org search hit,
     *  real native playback start), then pause/resume/skip/set_media_volume/stop against the
     *  *same* NowPlayingRegistry-routed tools with real delays in between so each state change
     *  is genuinely observable on the device, not just logged. [EXTRA_TEXT] optionally
     *  overrides the play utterance (default: a music category) — pass e.g. "watch a movie
     *  from the archive" to cover the video path instead. */
    private suspend fun testArchiveMediaAndControls(context: Context, playUtteranceOverride: String?) {
        Log.i(TAG, "=== play_archive_media + pause/resume/skip/set_media_volume/stop audit ===")
        val classifier = RuleBasedIntentClassifier()
        val registry = NativeToolRegistry.build(context)

        suspend fun runUtterance(utterance: String) {
            val intent = classifier.classify(utterance)
            Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")
            val graph = RuleBasedTaskGraphBuilder().build(intent)
            if (graph == null) {
                Log.e(TAG, "planner returned null for \"$utterance\" — cannot proceed")
                return
            }
            val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
            when (val outcome = execution.run()) {
                is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
                is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
                else -> Log.e(TAG, "unexpected outcome: $outcome")
            }
        }

        runUtterance(playUtteranceOverride ?: "play some jazz music from the archive")
        delay(6_000L)
        runUtterance("pause")
        delay(2_000L)
        runUtterance("resume")
        delay(2_000L)
        runUtterance("set the volume to 5")
        delay(2_000L)
        runUtterance("skip")
        delay(4_000L)
        runUtterance("stop")
        Log.i(TAG, "=== archive.org media + controls audit complete — check for real audible/state changes above ===")
    }

    /** Real classify->plan->execute runs of the 3 phrasings the faceted archive.org search
     *  was built for: language+composer (no category at all), category+format (may or may not
     *  actually land on the requested format — that's the honest, expected behavior, not a
     *  bug), and the genre-listing query. Each play is stopped before the next starts so they
     *  don't pile up on the shared NowPlayingRegistry. */
    private suspend fun testArchiveFacetedSearch(context: Context) {
        Log.i(TAG, "=== archive.org faceted search (language/composer/format/genre) audit ===")
        val classifier = RuleBasedIntentClassifier()
        val registry = NativeToolRegistry.build(context)

        suspend fun runUtterance(utterance: String) {
            val intent = classifier.classify(utterance)
            Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")
            val graph = RuleBasedTaskGraphBuilder().build(intent)
            if (graph == null) {
                Log.e(TAG, "planner returned null for \"$utterance\" — cannot proceed")
                return
            }
            val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
            when (val outcome = execution.run()) {
                is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
                is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
                else -> Log.e(TAG, "unexpected outcome: $outcome")
            }
        }

        // "Ilayaraja" (not "Ilaiyaraja"/"Ilaiyaraaja" — real spellings vary across items;
        // composer matching is real-token, not fuzzy-edit-distance, see ArchiveOrgConnector's
        // kdoc) verified live 2026-08-21 to combine with subject:Tamil for 1 real result.
        // 15s (not 6s) — long enough for a human/screenshot check of the real on-screen
        // NowPlayingBar between play and stop, not just log-only verification.
        runUtterance("Play tamil music composed by Ilayaraja from the archive")
        delay(15_000L)
        runUtterance("stop")
        delay(1_000L)

        runUtterance("Play jazz music in FLAC format from the archive")
        delay(15_000L)
        runUtterance("stop")
        delay(1_000L)

        runUtterance("Tell me what genre of the music is available in Tamil")
        Log.i(TAG, "=== archive.org faceted search audit complete ===")
    }

    /** Real classify->plan->execute run of play_iptv_media (a real iptv-org.github.io/iptv
     *  playlist fetch + native playback, github.com/iptv-org/iptv) followed by pause/resume/
     *  skip/stop against the *same* NowPlayingRegistry-routed tools — same shape as
     *  testArchiveMediaAndControls, proving IPTV is reachable through the real
     *  classifier/planner/executor pipeline on real hardware, not just JVM unit tests
     *  (IptvFacetParserTest/IptvConnectorTest). Default utterance explicitly says "iptv" (see
     *  RuleBasedIntentClassifier's play_iptv_media rules) so it doesn't fall through to
     *  play_archive_media's own bare "watch X" catch-all. */
    private suspend fun testIptvMediaAndControls(context: Context, playUtteranceOverride: String?) {
        Log.i(TAG, "=== play_iptv_media + pause/resume/skip/stop audit ===")
        val classifier = RuleBasedIntentClassifier()
        val registry = NativeToolRegistry.build(context)

        suspend fun runUtterance(utterance: String) {
            val intent = classifier.classify(utterance)
            Log.i(TAG, "classified: domain=${intent.domain} action=${intent.action} slots=${intent.slots}")
            val graph = RuleBasedTaskGraphBuilder().build(intent)
            if (graph == null) {
                Log.e(TAG, "planner returned null for \"$utterance\" — cannot proceed")
                return
            }
            val execution = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
            when (val outcome = execution.run()) {
                is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "result: $it") }
                is ExecutionOutcome.Failed -> Log.e(TAG, "FAILED: ${outcome.reason}")
                else -> Log.e(TAG, "unexpected outcome: $outcome")
            }
            Log.i(TAG, "nowPlaying after \"$utterance\": ${NowPlayingRegistry.nowPlaying.value}")
        }

        runUtterance(playUtteranceOverride ?: "watch news on iptv")
        delay(8_000L)
        runUtterance("pause")
        delay(2_000L)
        runUtterance("resume")
        delay(2_000L)
        runUtterance("skip")
        delay(6_000L)
        runUtterance("stop")
        Log.i(TAG, "=== IPTV media + controls audit complete — check for real on-screen video/audible changes above ===")
    }

    /**
     * Deliberately deterministic, not classifier-driven: constructs a real [IptvChannel]
     * pointing at a genuinely nonexistent file on a real, fast-responding host
     * (`iptv-org.github.io`, already confirmed reachable this session) and plays it directly
     * through [IptvConnector] — a 404 makes ExoPlayer raise a real `onPlayerError` quickly and
     * deterministically, unlike an unroutable IP (which would just time out slowly). Verifies
     * the 2026-08-31 error-handling fix (see AGENTOS_FEATURE_BACKLOG.md) actually flips
     * [NowPlayingRegistry] to `isPlaying=false, errored=true` — not stuck reporting
     * `isPlaying=true` on a stream that's actually dead — for both the video (Pixabay) and
     * audio (Jamendo) playback paths, plus that `pause()` becomes an honest no-op afterward.
     */
    private suspend fun testIptvPlaybackError(context: Context) {
        Log.i(TAG, "=== IPTV playback error-handling audit (forced, deterministic) ===")
        val jamendo = JamendoConnector.get(context)
        val pixabay = PixabayConnector.get(context)
        val iptv = IptvConnector.get(jamendo, pixabay)
        val deadChannel = IptvChannel(
            name = "AgentOS audit dead channel",
            streamUrl = "https://iptv-org.github.io/iptv/does-not-exist-agentos-audit-test.m3u8",
            groupTitle = "Test",
            countryCode = null,
        )

        Log.i(TAG, "--- video path ---")
        iptv.play(deadChannel, "video")
        Log.i(TAG, "immediately after play (video) — nowPlaying: ${NowPlayingRegistry.nowPlaying.value}")
        delay(10_000L)
        Log.i(TAG, "after wait — nowPlaying: ${NowPlayingRegistry.nowPlaying.value} (expect isPlaying=false, errored=true, NOT null)")
        Log.i(TAG, "pixabay.errored: ${pixabay.errored.value} (expect true)")
        Log.i(TAG, "pause() while errored result: ${iptv.pause()} (expect false, honest no-op)")
        Log.i(TAG, "close() (stop) result: ${iptv.stop()} — nowPlaying: ${NowPlayingRegistry.nowPlaying.value} (expect null)")

        Log.i(TAG, "--- audio path ---")
        iptv.play(deadChannel, "music")
        Log.i(TAG, "immediately after play (music) — nowPlaying: ${NowPlayingRegistry.nowPlaying.value}")
        delay(10_000L)
        Log.i(TAG, "after wait — nowPlaying: ${NowPlayingRegistry.nowPlaying.value} (expect isPlaying=false, errored=true, NOT null)")
        Log.i(TAG, "close() (stop) result: ${iptv.stop()} — nowPlaying: ${NowPlayingRegistry.nowPlaying.value} (expect null)")
        Log.i(TAG, "=== IPTV playback error-handling audit complete ===")
    }

    /** Verifies natural-end handling (see AGENTOS_FEATURE_BACKLOG.md) is correct at both of its
     *  stages: a real Player.STATE_ENDED must (1) flip NowPlayingRegistry to
     *  isPlaying=false/ended=true WITHOUT clearing it — the mini player/video overlay must
     *  stay visible until the user closes it (2026-08-24 change, superseding the original
     *  2026-08-21 "must clear" behavior this harness used to check for) — and (2) still fully
     *  clear once the user's own close/stop actually runs afterward. Plays forward at high
     *  speed (not a seek — real hardware 2026-08-21 found archive.org's progressive streams
     *  can hang in STATE_BUFFERING forever on a seek past the actual never-reported end) so it
     *  reaches a genuine end within a bounded real-time window regardless of whether the
     *  stream ever reports a queryable duration. */
    private suspend fun testNaturalPlaybackEnd(context: Context) {
        Log.i(TAG, "=== natural playback end (audio) audit ===")
        val jamendoForAudio = JamendoConnector.get(context)
        // Prefers a direct Jamendo track when JAMENDO_CLIENT_ID is configured (its CDN serves
        // clean Content-Length/duration, so a real track could finish fast even without
        // speeding it up) — falls back to a short archive.org category, sped up, when it
        // isn't (this device's local.properties has no Jamendo key).
        val track = jamendoForAudio.searchTrack("acoustic")
        if (track != null) {
            jamendoForAudio.play(track)
            Log.i(TAG, "before speed-up — nowPlaying: ${NowPlayingRegistry.nowPlaying.value}")
            val spedUp = JamendoPlaybackService.setPlaybackSpeedForTesting(8f)
            Log.i(TAG, "setPlaybackSpeedForTesting returned $spedUp")
            if (spedUp) {
                delay(60_000L)
                Log.i(TAG, "after natural end — nowPlaying: ${NowPlayingRegistry.nowPlaying.value} (expect isPlaying=false, ended=true, NOT null)")
                Log.i(TAG, "close() (stop) result: ${jamendoForAudio.stop()} — nowPlaying: ${NowPlayingRegistry.nowPlaying.value} (expect null)")
            }
        } else {
            Log.i(TAG, "no Jamendo track found (JAMENDO_CLIENT_ID not configured on this device) — using archive.org instead")
            val pixabayForAudioFallback = PixabayConnector.get(context)
            val archiveForAudio = ArchiveOrgConnector.get(jamendoForAudio, pixabayForAudioFallback)
            // "classical" (not "old time radio" — real hardware 2026-08-21: its top result
            // was a multi-episode compilation still well short of finished after 16 real
            // minutes at 8x, confirmed via real, steadily advancing playback position, not
            // stuck). Individual classical pieces are typically a few minutes, much likelier
            // to actually finish within the wait window below.
            val audioItem = archiveForAudio.search(category = "classical", language = null, composer = null, format = null, mediaType = "music")
            if (audioItem == null) {
                Log.e(TAG, "no archive.org audio result — bailing audio leg")
            } else {
                archiveForAudio.play(audioItem, "music")
                Log.i(TAG, "before speed-up — nowPlaying: ${NowPlayingRegistry.nowPlaying.value}")
                val spedUp = JamendoPlaybackService.setPlaybackSpeedForTesting(8f)
                Log.i(TAG, "setPlaybackSpeedForTesting returned $spedUp")
                if (spedUp) {
                    delay(120_000L)
                    Log.i(TAG, "after natural end — nowPlaying: ${NowPlayingRegistry.nowPlaying.value} (expect isPlaying=false, ended=true, NOT null)")
                    Log.i(TAG, "close() (stop) result: ${archiveForAudio.stop()} — nowPlaying: ${NowPlayingRegistry.nowPlaying.value} (expect null)")
                }
            }
        }
        Log.i(TAG, "=== natural playback end (audio) audit complete ===")

        Log.i(TAG, "=== natural playback end (video) audit ===")
        val pixabay = PixabayConnector.get(context)
        val archive = ArchiveOrgConnector.get(jamendoForAudio, pixabay)
        // "classic cartoons" (not "nature") — real cartoon shorts run a few minutes, much
        // more likely to actually finish within a bounded real-time test window (even sped
        // up) than a nature documentary that could run 30-60+ real minutes.
        val item = archive.search(category = "classic cartoons", language = null, composer = null, format = null, mediaType = "video")
        if (item == null) {
            Log.e(TAG, "no archive.org video result — bailing")
            return
        }
        archive.play(item, "video")
        Log.i(TAG, "before speed-up — nowPlaying: ${NowPlayingRegistry.nowPlaying.value}")
        // Real hardware 2026-08-21: seeking this stream to a huge future position just hangs
        // in STATE_BUFFERING forever instead of reaching STATE_ENDED — archive.org's
        // progressive video never reports a real duration/Content-Length here, so ExoPlayer
        // has nothing to clamp the seek to. Playing forward at high speed instead reaches
        // the *real* end through genuine, if fast, playback — sidesteps the unknown-duration
        // problem entirely rather than depending on a seek target. ExoPlayer enforces
        // single-thread access from whichever thread built it (see PixabayConnector's own
        // kdoc), so this hops to Main first.
        val spedUp = withContext(Dispatchers.Main) {
            val videoPlayer = pixabay.player ?: return@withContext false
            videoPlayer.setPlaybackParameters(androidx.media3.common.PlaybackParameters(8f))
            true
        }
        if (!spedUp) {
            Log.e(TAG, "no video player available — bailing")
            return
        }
        delay(120_000L)
        Log.i(TAG, "after natural end — nowPlaying: ${NowPlayingRegistry.nowPlaying.value} (expect isPlaying=false, ended=true, NOT null)")
        Log.i(TAG, "pixabay.ended: ${pixabay.ended.value} (expect true) — overlay should still be showing on-device")
        Log.i(TAG, "close() (stop) result: ${archive.stop()} — nowPlaying: ${NowPlayingRegistry.nowPlaying.value} (expect null)")
        Log.i(TAG, "=== natural playback end (video) audit complete ===")
    }

    /**
     * Real end-to-end verification of the native alarm system (see AGENTOS_FEATURE_BACKLOG.md
     * 2026-08-24): schedules a real alarm ~70s out via [SetAlarmExecutor] (the same real path
     * "set an alarm for 7:30" goes through), waits for it to actually ring
     * ([AlarmRingingService.isRinging] backed by AlarmManager/AlarmRingReceiver/the real
     * foreground service — not simulated), snoozes it with a short 1-minute window (not the
     * real default — just to keep this test's total real-time bounded) and confirms it rings
     * again for real after that, then dismisses it and confirms both the ringing session AND
     * the underlying AlarmManager registration are actually gone
     * ([AlarmScheduler.allPending] no longer lists it) — not just that the ringing stopped.
     */
    private suspend fun testAlarmRingDismissSnooze(context: Context) {
        Log.i(TAG, "=== alarm ring/snooze/dismiss audit ===")
        val target = java.util.Calendar.getInstance().apply { add(java.util.Calendar.SECOND, 70) }
        val setResult = SetAlarmExecutor(context).execute(
            mapOf(
                "hour" to ParamValue.IntValue(target.get(java.util.Calendar.HOUR_OF_DAY)),
                "minute" to ParamValue.IntValue(target.get(java.util.Calendar.MINUTE)),
                "label" to "AgentOS audit ring test".asParam(),
            ),
            AgentContext(),
        )
        Log.i(TAG, "set_alarm result: success=${setResult.success} errorReason=${setResult.errorReason} output=${setResult.output}")
        Log.i(TAG, "allPending after schedule: ${AlarmScheduler.allPending(context)}")

        delay(80_000L)
        Log.i(TAG, "isRinging after real trigger time (expect true): ${AlarmRingingService.isRinging()}")

        val snoozed = AlarmRingingService.snooze(minutes = 1)
        // stopSelf() is async (posts to the main Looper, doesn't tear the service down
        // synchronously) — a real, benign race, not a bug: isRinging() right at this instant
        // can still read the not-yet-destroyed instance. A short real delay lets the actual
        // onDestroy() (and AlarmRingingActivity's own auto-finish() via
        // AlarmRingingService.setOnStoppedListener) genuinely complete before checking again.
        delay(500L)
        Log.i(TAG, "snooze(1) returned $snoozed — isRinging shortly after (expect false): ${AlarmRingingService.isRinging()}")
        Log.i(TAG, "allPending after snooze: ${AlarmScheduler.allPending(context)}")

        delay(75_000L)
        Log.i(TAG, "isRinging after snooze's real re-trigger (expect true): ${AlarmRingingService.isRinging()}")

        val dismissed = AlarmRingingService.dismiss()
        delay(500L) // same async-stopSelf() reasoning as the snooze check above
        Log.i(TAG, "dismiss() returned $dismissed — isRinging shortly after (expect false): ${AlarmRingingService.isRinging()}")
        Log.i(TAG, "allPending after dismiss (expect the test alarm gone): ${AlarmScheduler.allPending(context)}")
        Log.i(TAG, "=== alarm ring/snooze/dismiss audit complete ===")
    }

    private suspend fun testCallerIdAndBlock(context: Context) {
        Log.i(TAG, "=== caller_id_lookup + block_number audit ===")
        val testNumber = "5559998888"

        val beforeResult = CallerIdLookupExecutor(context).execute(mapOf("number" to testNumber.asParam()), AgentContext())
        Log.i(TAG, "caller_id_lookup (before block): success=${beforeResult.success} output=${beforeResult.output}")

        val blockResult = BlockNumberExecutor(context).execute(mapOf("number" to testNumber.asParam()), AgentContext())
        Log.i(TAG, "block_number result: success=${blockResult.success} errorReason=${blockResult.errorReason} output=${blockResult.output}")
        val independentlyBlocked = SpamListStore.isBlocked(context, testNumber)
        Log.i(TAG, "independent verification: SpamListStore.isBlocked(\"$testNumber\") = $independentlyBlocked")

        val afterResult = CallerIdLookupExecutor(context).execute(mapOf("number" to testNumber.asParam()), AgentContext())
        Log.i(TAG, "caller_id_lookup (after block): success=${afterResult.success} output=${afterResult.output}")

        val isKnownSpamAfter = (afterResult.output["isKnownSpam"] as? ParamValue.BooleanValue)?.value
        Log.i(TAG, "caller_id_lookup + block_number capability verified: " +
            "wasUnblocked=${(beforeResult.output["isKnownSpam"] as? ParamValue.BooleanValue)?.value == false} " +
            "isBlockedAfter=$isKnownSpamAfter")
    }

    /** Real BlockNumberExecutor call against a real, adb-supplied number — see ACTION_BLOCK_NUMBER. */
    private suspend fun blockNumberAdhoc(context: Context, number: String) {
        Log.i(TAG, "=== block_number (adhoc, real number) ===")
        val result = BlockNumberExecutor(context).execute(mapOf("number" to number.asParam()), AgentContext())
        Log.i(TAG, "block_number result: number=$number success=${result.success} errorReason=${result.errorReason}")
        Log.i(TAG, "independent verification: SpamListStore.isBlocked(\"$number\") = ${SpamListStore.isBlocked(context, number)}")
    }

    // Debug-only visual diagnostic: saves the exact frame CameraOcrExecutor would OCR,
    // to app-specific external storage (no root/run-as needed to pull it) — for
    // inspecting *why* recognition is inaccurate (focus, framing, lighting) rather than
    // guessing blind. Not part of any production or audited capability.
    private suspend fun saveCameraFrame(context: Context) {
        Log.i(TAG, "=== saving camera frame ===")
        val jpegBytes = CameraXStillCapture(context).captureJpeg()
        val outFile = File(context.getExternalFilesDir(null), "debug_capture.jpg")
        outFile.writeBytes(jpegBytes)
        Log.i(TAG, "Saved ${jpegBytes.size} bytes to ${outFile.absolutePath}")
    }

    /** Real Room read of whatever camera_ocr captures PhotoStore has already persisted —
     *  run TEST_CAMERA_OCR first to have something real to find. */
    private suspend fun testViewPhotos(context: Context) {
        Log.i(TAG, "=== view_photos audit ===")
        val result = ViewPhotosExecutor(context).execute(emptyMap(), AgentContext())
        Log.i(TAG, "view_photos result: success=${result.success} latencyMs=${result.latencyMs} " +
            "errorReason=${result.errorReason} output=${result.output}")
        val recent = PhotoStore.recent(context)
        recent.forEach { photo ->
            val exists = java.io.File(photo.filePath).exists()
            Log.i(TAG, "  photo id=${photo.id} filePath=${photo.filePath} existsOnDisk=$exists " +
                "capturedAt=${photo.capturedAt} ocrPreview=\"${photo.ocrPreview}\"")
        }
    }

    private suspend fun testCameraOcr(context: Context) {
        Log.i(TAG, "=== camera_ocr audit ===")
        val result = CameraOcrExecutor(context).execute(emptyMap(), AgentContext())
        Log.i(TAG, "camera_ocr result: success=${result.success} latencyMs=${result.latencyMs} " +
            "errorReason=${result.errorReason} output=${result.output}")
    }

    private suspend fun testClassifier(label: String, classifier: com.agentos.core.classify.IntentClassifier, text: String) {
        Log.i(TAG, "=== $label classify audit (\"$text\") ===")
        // Two calls: first includes model load (cold), second is steady-state — the
        // plan's 1.2s budget is a steady-state target, not a cold-load one.
        val coldStart = SystemClock.elapsedRealtime()
        val coldResult = runCatching { classifier.classify(text) }
        val coldLatency = SystemClock.elapsedRealtime() - coldStart
        Log.i(TAG, "$label cold: latencyMs=$coldLatency result=$coldResult")

        val warmStart = SystemClock.elapsedRealtime()
        val warmResult = runCatching { classifier.classify(text) }
        val warmLatency = SystemClock.elapsedRealtime() - warmStart
        Log.i(TAG, "$label warm (steady-state): latencyMs=$warmLatency " +
            "withinBudget(1200ms)=${warmLatency <= 1200} result=$warmResult")
    }

    private suspend fun evalLlmClassify(context: Context, compact: Boolean = true) {
        val file = java.io.File(context.filesDir, "llm_eval/classify_eval.tsv")
        if (!file.exists()) {
            Log.e(TAG, "EVAL_LLM_CLASSIFY: ${file.path} missing")
            return
        }
        val rows = file.readLines().drop(1).filter { it.isNotBlank() }.map { it.split("\t") }
        val classifier = Qwen2VlIntentClassifier(context, compact = compact)
        Log.i(TAG, "=== EVAL_LLM_CLASSIFY start n=${rows.size} compact=$compact ===")
        var correct = 0
        for (r in rows) {
            val start = SystemClock.elapsedRealtime()
            val result = classifier.classify(r[1])
            val ms = SystemClock.elapsedRealtime() - start
            val ok = result.domain.name == r[2] && result.action == r[3]
            if (ok) correct++
            val st = Qwen2VlEngine.lastStats
            Log.i(TAG, "EVAL ${r[0]} ok=$ok ms=$ms prompt=${st?.promptTokens} reused=${st?.reusedTokens} " +
                "generated=${st?.generatedTokens} loadMs=${st?.loadMs} got=${result.domain}/${result.action} slots=${result.slots}")
        }
        val rss = runCatching {
            java.io.File("/proc/self/status").readLines().first { it.startsWith("VmRSS:") }.split(Regex("\\s+"))[1]
        }.getOrDefault("?")
        Log.i(TAG, "=== EVAL_LLM_CLASSIFY done correct=$correct/${rows.size} VmRSS_kB=$rss ===")
    }

    private fun resampleLinear(input: FloatArray, fromHz: Int, toHz: Int): FloatArray {
        if (input.isEmpty()) return input
        val outSize = (input.size.toLong() * toHz / fromHz).toInt()
        val step = fromHz.toDouble() / toHz
        return FloatArray(outSize) { i ->
            val pos = i * step
            val j = pos.toInt().coerceAtMost(input.size - 1)
            val k = (j + 1).coerceAtMost(input.size - 1)
            val frac = (pos - j).toFloat()
            input[j] * (1 - frac) + input[k] * frac
        }
    }

    private suspend fun testTtsSttRoundtrip(context: Context, text: String) {
        Log.i(TAG, "=== Piper->Whisper round-trip audit (\"$text\") ===")
        val piper = PiperSpeaker(context)
        val ttsStart = SystemClock.elapsedRealtime()
        val (samples, sampleRate) = piper.generateSamples(text)
        val ttsLatency = SystemClock.elapsedRealtime() - ttsStart
        Log.i(TAG, "Piper TTS: latencyMs=$ttsLatency samples=${samples.size} sampleRate=${sampleRate}Hz " +
            "matchesWhisperExpectedRate(16000)=${sampleRate == 16000}")
        // WhisperTranscriber.transcribe() expects 16000Hz; the Piper voice may use another
        // rate (en_US-ljspeech-medium is 22050Hz), so resample linearly first.
        val whisperSamples = if (sampleRate == 16000) samples else resampleLinear(samples, sampleRate, 16000)

        val whisper = WhisperTranscriber(context)
        val sttStart = SystemClock.elapsedRealtime()
        val transcript = whisper.transcribe(whisperSamples)
        val sttLatency = SystemClock.elapsedRealtime() - sttStart
        val normalizedOriginal = text.lowercase().trim()
        val normalizedTranscript = transcript.lowercase().trim()
        Log.i(TAG, "Whisper STT: latencyMs=$sttLatency transcript=\"$transcript\" " +
            "exactMatch=${normalizedTranscript == normalizedOriginal}")
    }

    /**
     * AGENTOS_F34_DEVICE_PLAN.md Phase 3 Task 3 — real on-device audit of the
     * registered ToolExecutor-backed tools (count drifts as tools are added/removed —
     * see NativeToolExecutors for the current real list). Invokes each directly
     * (bypassing classify/plan/safety, which are audited separately) with
     * representative parameters so every executor's real Android-API call path runs
     * on actual F34 hardware at least once.
     *
     * make_call/send_sms are the two with a real-world side effect if given a live
     * number — user explicitly authorized testing to their own number for this audit
     * (2026-08-19); see AUDIT_TEST_PHONE_NUMBER. Every other tool here is read-only,
     * a local write (calendar/alarm — both undone immediately after), or an in-app
     * side effect (Pixabay video overlay) with no reach outside the device.
     */
    private suspend fun auditAllTools(context: Context) {
        Log.i(TAG, "=== full tool audit ===")
        val agentContext = AgentContextRepository.current()
        Log.i(TAG, "AgentContext snapshot for this audit: $agentContext")

        val executors = NativeToolExecutors.create(context)
        val paramsByTool = mapOf(
            ToolNames.MAKE_CALL to mapOf("number" to AUDIT_TEST_PHONE_NUMBER.asParam()),
            ToolNames.SEND_SMS to mapOf(
                "number" to AUDIT_TEST_PHONE_NUMBER.asParam(),
                "message" to "AgentOS Phase 3 tool audit — 2026-08-19".asParam(),
            ),
            ToolNames.READ_CONTACTS to mapOf("query" to "".asParam()),
            ToolNames.CALENDAR_READ to emptyMap(),
            ToolNames.CALENDAR_WRITE to run {
                val start = System.currentTimeMillis() + 3_600_000L
                mapOf(
                    "title" to "AgentOS audit test event".asParam(),
                    "startMillis" to start.asParam(),
                    "endMillis" to (start + 3_600_000L).asParam(),
                )
            },
            ToolNames.SET_ALARM to mapOf(
                "hour" to ParamValue.IntValue(7),
                "minute" to ParamValue.IntValue(30),
                "label" to "AgentOS audit test alarm".asParam(),
            ),
            ToolNames.CANCEL_ALARM to emptyMap(),
            ToolNames.READ_NOTIFICATIONS to emptyMap(),
            ToolNames.GET_LOCATION to emptyMap(),
            ToolNames.CAMERA_CAPABILITIES to emptyMap(),
            ToolNames.MEMORY_SEARCH to mapOf("query" to "test".asParam()),
            ToolNames.FITNESS_INSIGHTS to emptyMap(),
            ToolNames.CLEAR_NOTIFICATIONS to emptyMap(),
            ToolNames.MARK_MESSAGES_READ to emptyMap(),
            // camera_ocr deliberately skipped here — already extensively audited on
            // real hardware in Phase 2 (resolution/downscale/warmup/hang fixes, real
            // captured-frame inspection); re-running it in this generic sweep would
            // just add a 15s camera-pointing step with nothing new to learn.
        )

        for ((toolName, executor) in executors) {
            val params = paramsByTool[toolName]
            if (params == null) {
                Log.i(TAG, "[$toolName] SKIPPED — already audited separately (see camera_ocr note)")
                continue
            }
            runCatching { executor.execute(params, agentContext) }
                .onSuccess { result ->
                    Log.i(TAG, "[$toolName] success=${result.success} latencyMs=${result.latencyMs} " +
                        "errorReason=${result.errorReason} output=${result.output}")
                }
                .onFailure { e ->
                    Log.e(TAG, "[$toolName] THREW: ${e::class.simpleName}: ${e.message}", e)
                }
        }

        auditToolInterfaceTools(context)
        Log.i(TAG, "=== full tool audit complete ===")
    }

    /**
     * resolve_contact implements `Tool` directly (Map<String,String> params,
     * ToolOutcome return) rather than `ToolExecutor` — see NativeToolRegistry's kdoc
     * — so it needs a separate invocation shape from the loop above.
     * resolve_media_provider/play_media used to be audited here too — removed
     * 2026-08-24 along with the tools themselves, see AGENTOS_FEATURE_BACKLOG.md.
     */
    private suspend fun auditToolInterfaceTools(context: Context) {
        val resolveContact = ResolveContactTool(context)
        val contactOutcome = runCatching { resolveContact.execute(mapOf("target" to AUDIT_TEST_PHONE_NUMBER)) }
        Log.i(TAG, "[resolve_contact] $contactOutcome")
    }

    /**
     * Narrow re-test of just set_alarm/cancel_alarm — split out from auditAllTools()
     * so re-running it after sideloading a clock app (Phase 3 Task 3 follow-up,
     * 2026-08-19) doesn't repeat AUDIT_ALL_TOOLS's real make_call/send_sms/
     * calendar_write side effects.
     */
    private suspend fun retestAlarmTools(context: Context) {
        Log.i(TAG, "=== alarm tools re-test ===")
        val setResult = SetAlarmExecutor(context).execute(
            mapOf(
                "hour" to ParamValue.IntValue(7),
                "minute" to ParamValue.IntValue(45),
                "label" to "AgentOS audit re-test alarm".asParam(),
            ),
            AgentContextRepository.current(),
        )
        Log.i(TAG, "[set_alarm] success=${setResult.success} errorReason=${setResult.errorReason} output=${setResult.output}")

        val cancelResult = CancelAlarmExecutor(context).execute(emptyMap(), AgentContextRepository.current())
        Log.i(TAG, "[cancel_alarm] success=${cancelResult.success} errorReason=${cancelResult.errorReason} output=${cancelResult.output}")
    }
}
