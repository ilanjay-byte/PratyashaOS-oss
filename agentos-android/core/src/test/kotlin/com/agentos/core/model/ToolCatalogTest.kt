package com.agentos.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every spec must match the locked table in AgentOS Tool Registry.dc.html. */
class ToolCatalogTest {

    @Test
    fun `catalog has all 95 tools`() {
        // 48 + device_status_query + bluetooth_status_query/bluetooth_on/bluetooth_off +
        // wifi_status_query/wifi_on/wifi_off + wifi_connect + play_iptv_media — see
        // AGENTOS_FEATURE_BACKLOG.md. + save_parking_spot (proactive-only, AGENTOS_PROACTIVE_
        // LAYER_PLAN.md Phase 1 Task 2). + read_prescription/set_medication_schedule/
        // delete_medication_schedule (Phase 2 Task 1). + schedule_delayed_call
        // (AGENTOS_FEATURE_BACKLOG.md's "text + call later" compound demo). +
        // delete_message_thread/conversation_query (Messaging Tier 2, default-SMS-app role). +
        // hold_call/resume_call/merge_calls/send_dtmf (Telephony Tier 2 Phase 3, default-Dialer
        // role). + open_navigation/resolve_place (AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md
        // Phase 1). + save_named_place (AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1).
        // + 10 health tools (AGENTOS_HEALTH_FITNESS_PLAN.md) + sync_fitness_tracker + plan_workout_slot/plan_wake_time/play_workout_music. + scan_document. + mute/unmute/list_muted_suggestions (proactive item 12). + heart_rate_query. + open_health/open_places. + choose_music. + sleep_summary. + open_camera/open_gallery
        // (AGENTOS_CAMERA_PLAN.md). + set_body_profile/nutrition_today/scan_food/log_meal/
        // delete_meal (AGENTOS_NUTRITION_PLAN.md Phase 0/1). + enter_food_label (Phase 2).
        // + log_food_items/confirm_meal (Phase 3). + capture_meal_photo (Phase 4). + portion_advice (Phase 5). + play_local_music. + open_website/web_search/browser_control/read_web_page/find_in_page/clear_browsing_data (AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A). + answer_question/unsupported_request/list_feature_requests (Part B).
        assertEquals(119, ToolCatalog.specs.size)
    }

    @Test
    fun `delete_calendar_event, delete_call_log_entry, delete_contact, and update_contact are irreversible self-only confirm`() {
        for (name in listOf(ToolNames.DELETE_CALENDAR_EVENT, ToolNames.DELETE_CALL_LOG_ENTRY, ToolNames.DELETE_CONTACT, ToolNames.UPDATE_CONTACT)) {
            val spec = ToolCatalog.specs.getValue(name)
            assertEquals(Reversibility.IRREVERSIBLE, spec.reversibility)
            assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
            assertEquals(AuthLevel.CONFIRM, spec.authLevel)
        }
    }

    @Test
    fun `play_archive_media, play_iptv_media, pause_media, resume_media, stop_media, skip_media, set_media_volume, and archive_genre_query are silent`() {
        // Same "live moment, no CONFIRM" reasoning ANSWER_CALL/REJECT_CALL document.
        for (name in listOf(
            ToolNames.PLAY_ARCHIVE_MEDIA, ToolNames.PLAY_IPTV_MEDIA, ToolNames.PAUSE_MEDIA, ToolNames.RESUME_MEDIA,
            ToolNames.STOP_MEDIA, ToolNames.SKIP_MEDIA, ToolNames.SET_MEDIA_VOLUME,
            ToolNames.ARCHIVE_GENRE_QUERY,
        )) {
            val spec = ToolCatalog.specs.getValue(name)
            assertEquals(AuthLevel.SILENT, spec.authLevel, "$name should be SILENT")
            assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius, "$name should be SELF_ONLY")
        }
    }

    @Test
    fun `answer_call and reject_call are irreversible third-party silent`() {
        // SILENT, not CONFIRM like every other IRREVERSIBLE/THIRD_PARTY tool here — see
        // ToolCatalog's kdoc on these two entries for why.
        for (name in listOf(ToolNames.ANSWER_CALL, ToolNames.REJECT_CALL)) {
            val spec = ToolCatalog.specs.getValue(name)
            assertEquals(Reversibility.IRREVERSIBLE, spec.reversibility)
            assertEquals(BlastRadius.THIRD_PARTY, spec.blastRadius)
            assertEquals(AuthLevel.SILENT, spec.authLevel)
        }
    }

    @Test
    fun `hold_call and resume_call are reversible self-only silent`() {
        // Same "live moment, no CONFIRM" reasoning MUTE_CALL/ANSWER_CALL document.
        for (name in listOf(ToolNames.HOLD_CALL, ToolNames.RESUME_CALL)) {
            val spec = ToolCatalog.specs.getValue(name)
            assertEquals(Reversibility.REVERSIBLE, spec.reversibility)
            assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
            assertEquals(AuthLevel.SILENT, spec.authLevel)
        }
    }

    @Test
    fun `merge_calls is irreversible third-party silent`() {
        // IRREVERSIBLE like ANSWER_CALL/REJECT_CALL (no un-merge primitive), but THIRD_PARTY
        // (unlike HOLD_CALL/RESUME_CALL's SELF_ONLY) since it connects two already-live third
        // parties to each other.
        val spec = ToolCatalog.specs.getValue(ToolNames.MERGE_CALLS)
        assertEquals(Reversibility.IRREVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.THIRD_PARTY, spec.blastRadius)
        assertEquals(AuthLevel.SILENT, spec.authLevel)
    }

    @Test
    fun `send_dtmf is reversible third-party silent`() {
        // THIRD_PARTY: a tone acts on whatever's on the other end of the call. SILENT despite
        // that — DTMF navigation is a rapid multi-step sequence a CONFIRM sheet would break.
        val spec = ToolCatalog.specs.getValue(ToolNames.SEND_DTMF)
        assertEquals(Reversibility.REVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.THIRD_PARTY, spec.blastRadius)
        assertEquals(AuthLevel.SILENT, spec.authLevel)
    }

    @Test
    fun `save_contact is reversible self-only confirm`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.SAVE_CONTACT)
        assertEquals(Reversibility.REVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
        assertEquals(AuthLevel.CONFIRM, spec.authLevel)
    }

    @Test
    fun `caller_id_lookup is reversible self-only silent and on-device only`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.CALLER_ID_LOOKUP)
        assertEquals(Reversibility.REVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
        assertEquals(AuthLevel.SILENT, spec.authLevel)
        assertEquals(false, spec.requiresNetwork)
    }

    @Test
    fun `block_number is irreversible self-only confirm`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.BLOCK_NUMBER)
        assertEquals(Reversibility.IRREVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
        assertEquals(AuthLevel.CONFIRM, spec.authLevel)
    }

    @Test
    fun `make_call is irreversible third-party confirm`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.MAKE_CALL)
        assertEquals(Reversibility.IRREVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.THIRD_PARTY, spec.blastRadius)
        assertEquals(AuthLevel.CONFIRM, spec.authLevel)
    }

    @Test
    fun `send_sms is irreversible third-party confirm`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.SEND_SMS)
        assertEquals(Reversibility.IRREVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.THIRD_PARTY, spec.blastRadius)
        assertEquals(AuthLevel.CONFIRM, spec.authLevel)
    }

    @Test
    fun `calendar_write is reversible self-only confirm`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.CALENDAR_WRITE)
        assertEquals(Reversibility.REVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
        assertEquals(AuthLevel.CONFIRM, spec.authLevel)
    }

    @Test
    fun `camera_ocr is reversible self-only confirm-once`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.CAMERA_OCR)
        assertEquals(Reversibility.REVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
        assertEquals(AuthLevel.CONFIRM_ONCE, spec.authLevel)
    }

    @Test
    fun `silent tools are read-only and self-only`() {
        val silentTools = listOf(
            ToolNames.READ_CONTACTS,
            ToolNames.RESOLVE_CONTACT,
            ToolNames.CALENDAR_READ,
            ToolNames.SET_ALARM,
            ToolNames.CANCEL_ALARM,
            ToolNames.READ_NOTIFICATIONS,
            ToolNames.GET_LOCATION,
            ToolNames.FITNESS_INSIGHTS,
            ToolNames.CAMERA_CAPABILITIES,
            ToolNames.VIEW_PHOTOS,
            ToolNames.CALLER_ID_LOOKUP,
            ToolNames.RESOLVE_RINGING_NUMBER,
            ToolNames.CALL_LOG_QUERY,
            ToolNames.RESOLVE_LAST_CALLER,
            ToolNames.MESSAGE_LOG_QUERY,
            ToolNames.RESOLVE_LAST_MESSAGE_SENDER,
            ToolNames.SET_TIMER,
            ToolNames.NEXT_ALARM_QUERY,
            ToolNames.CLEAR_NOTIFICATIONS,
            ToolNames.MARK_MESSAGES_READ,
        )
        silentTools.forEach { name ->
            val spec = ToolCatalog.specs.getValue(name)
            assertEquals(AuthLevel.SILENT, spec.authLevel, "$name should be SILENT")
            assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius, "$name should be SELF_ONLY")
        }
    }

    @Test
    fun `read_prescription is reversible self-only confirm-once and health advisory`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.READ_PRESCRIPTION)
        assertEquals(Reversibility.REVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
        assertEquals(AuthLevel.CONFIRM_ONCE, spec.authLevel)
        assertTrue(spec.healthAdvisory)
    }

    @Test
    fun `set_medication_schedule is silent — the SUGGEST card tap is the confirmation`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.SET_MEDICATION_SCHEDULE)
        assertEquals(AuthLevel.SILENT, spec.authLevel)
        assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
        assertTrue(spec.healthAdvisory)
    }

    @Test
    fun `delete_medication_schedule is irreversible self-only confirm`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.DELETE_MEDICATION_SCHEDULE)
        assertEquals(Reversibility.IRREVERSIBLE, spec.reversibility)
        assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
        assertEquals(AuthLevel.CONFIRM, spec.authLevel)
        assertTrue(spec.healthAdvisory)
    }

    @Test
    fun `summarize_text is reserved with no executor yet`() {
        assertTrue(ToolCatalog.specs.containsKey(ToolNames.SUMMARIZE_TEXT))
    }

    @Test
    fun `memory_search is a real silent self-only tool`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.MEMORY_SEARCH)
        assertEquals(AuthLevel.SILENT, spec.authLevel)
        assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius)
        assertEquals(false, spec.requiresNetwork)
    }

    @Test
    fun `play_archive_media, play_iptv_media, archive_genre_query, resolve_place and traffic_insights are the only tools allowed to require network`() {
        // The real external connectors (archive.org, iptv-org) — see
        // PlayArchiveMediaExecutor/MediaGenreQueryExecutor/ArchiveOrgConnector,
        // PlayIptvMediaExecutor/IptvConnector. caller_id_lookup left 2026-12-04: its
        // plain-HTTP Numverify half was removed in the security pass; it's local-only now.
        // play_media/play_video (Spotify/Jamendo/Pixabay) used to be here too — removed
        // 2026-08-24, see AGENTOS_FEATURE_BACKLOG.md. resolve_place added for the real
        // Nominatim geocode (AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md) — open_navigation
        // itself is NOT here, it makes no network call of its own, only launches an
        // already-resolved geo: intent.
        val networkTools = setOf(
            ToolNames.PLAY_ARCHIVE_MEDIA, ToolNames.PLAY_IPTV_MEDIA, ToolNames.ARCHIVE_GENRE_QUERY,
            ToolNames.RESOLVE_PLACE, ToolNames.TRAFFIC_INSIGHTS,
        )
        ToolCatalog.specs.values.forEach { spec ->
            val expected = spec.toolName in networkTools
            assertEquals(expected, spec.requiresNetwork, "${spec.toolName}.requiresNetwork")
        }
    }

    @Test
    fun `health tools are self-only and only clear_health_precautions needs confirmation`() {
        val health = ToolCatalog.specs.values.filter { it.capability is CapabilityTag.Health }
        assertEquals(17, health.size)
        for (spec in health) {
            assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius, spec.toolName)
            val expected = if (spec.toolName == ToolNames.CLEAR_HEALTH_PRECAUTIONS) AuthLevel.CONFIRM else AuthLevel.SILENT
            assertEquals(expected, spec.authLevel, spec.toolName)
        }
        assertTrue(ToolCatalog.specs.getValue(ToolNames.WORKOUT_RECOMMENDATION).healthAdvisory)
    }

    @Test
    fun `nutrition tools are self-only, scan_food uses the viewfinder and delete_meal confirms`() {
        val nutrition = ToolCatalog.specs.values.filter { it.capability is CapabilityTag.Nutrition }
        assertEquals(10, nutrition.size)
        for (spec in nutrition) {
            assertEquals(BlastRadius.SELF_ONLY, spec.blastRadius, spec.toolName)
            val expected = when (spec.toolName) {
                ToolNames.SCAN_FOOD, ToolNames.CAPTURE_MEAL_PHOTO -> AuthLevel.CONFIRM_ONCE
                ToolNames.DELETE_MEAL -> AuthLevel.CONFIRM
                else -> AuthLevel.SILENT
            }
            assertEquals(expected, spec.authLevel, spec.toolName)
            assertEquals(false, spec.requiresNetwork, spec.toolName)
        }
        assertTrue(ToolCatalog.specs.getValue(ToolNames.NUTRITION_TODAY).healthAdvisory)
        assertTrue(ToolCatalog.specs.getValue(ToolNames.PORTION_ADVICE).healthAdvisory)
    }
}
