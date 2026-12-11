package com.agentos.core.model

/**
 * Static ToolSpec table — see AgentOS Tool Registry.dc.html. summarize_text is a
 * reserved stub (pure data costs nothing); it has no executor until further Layer 3
 * (AI Runtime) work exists.
 */
object ToolCatalog {
    val specs: Map<String, ToolSpec> = listOf(
        ToolSpec(
            toolName = ToolNames.MAKE_CALL,
            capability = CapabilityTag.Communication.Call,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.THIRD_PARTY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // SILENT: a local Contacts lookup, escalates to a clarification (not a safety
        // gate) only when multiple contacts match — see ResolveContactTool. MAKE_CALL
        // itself keeps its own CONFIRM gate below, unchanged.
        ToolSpec(
            toolName = ToolNames.RESOLVE_CONTACT,
            capability = CapabilityTag.Communication.ResolveContact,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT — scheduling the real deferred call is itself a harmless, local,
        // reversible write (a ScheduledIntentEntity row + an AlarmManager registration); the
        // real, consequential action (MAKE_CALL) still keeps its own CONFIRM gate, gone
        // through separately when the resulting SUGGEST card is approved. See
        // ToolNames.SCHEDULE_DELAYED_CALL.
        ToolSpec(
            toolName = ToolNames.SCHEDULE_DELAYED_CALL,
            capability = CapabilityTag.Communication.ScheduleDelayedCall,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SEND_SMS,
            capability = CapabilityTag.Communication.Sms,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.THIRD_PARTY,
            authLevel = AuthLevel.CONFIRM,
        ),
        ToolSpec(
            toolName = ToolNames.READ_CONTACTS,
            capability = CapabilityTag.Communication.ContactsRead,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // REVERSIBLE — a saved contact can be removed again with delete_contact (2026-12-03: the
        // confirm sheet now shows "Reversible" from this field, so it must be true). SELF_ONLY not
        // THIRD_PARTY — unlike MAKE_CALL/SEND_SMS, saving a local contact doesn't reach or
        // affect anyone else. CONFIRM — "with user prompt" per the product ask.
        ToolSpec(
            toolName = ToolNames.SAVE_CONTACT,
            capability = CapabilityTag.Communication.SaveContact,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // Same tier as SAVE_CONTACT — deleting a contact you can't get back (no external
        // record kept) is at least as irreversible as creating one.
        ToolSpec(
            toolName = ToolNames.DELETE_CONTACT,
            capability = CapabilityTag.Communication.DeleteContact,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // Same tier as SAVE_CONTACT/DELETE_CONTACT — overwrites the old number/name with
        // nothing kept to revert to.
        ToolSpec(
            toolName = ToolNames.UPDATE_CONTACT,
            capability = CapabilityTag.Communication.UpdateContact,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // SILENT: read-only (saved-contact + local block-list check), no side effect. On-device
        // only since the 2026-12-04 security pass removed the plain-HTTP Numverify lookup.
        ToolSpec(
            toolName = ToolNames.CALLER_ID_LOOKUP,
            capability = CapabilityTag.Communication.CallerIdLookup,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // IRREVERSIBLE like SAVE_CONTACT/CALENDAR_WRITE — no unblock_number tool exists yet to
        // undo it. CONFIRM — "with user confirmation" per the product ask.
        ToolSpec(
            toolName = ToolNames.BLOCK_NUMBER,
            capability = CapabilityTag.Communication.BlockNumber,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // SILENT, unlike every other IRREVERSIBLE/THIRD_PARTY tool here (MAKE_CALL/SEND_SMS/
        // BLOCK_NUMBER are all CONFIRM) — deliberately, not an oversight: a ringing call is a
        // live window measured in seconds. A CONFIRM sheet would let it go to voicemail before
        // the user could tap it, defeating the tool entirely. The voice command ("answer the
        // call") already *is* the explicit, deliberate instruction; there's no meaningfully
        // separate second confirmation possible inside that window. THIRD_PARTY because it
        // connects a live call to the caller; IRREVERSIBLE because having answered can't be
        // undone (hanging up right after isn't the same as never having answered).
        ToolSpec(
            toolName = ToolNames.ANSWER_CALL,
            capability = CapabilityTag.Communication.AnswerCall,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.THIRD_PARTY,
            authLevel = AuthLevel.SILENT,
        ),
        // Same time-criticality reasoning as ANSWER_CALL for staying SILENT.
        ToolSpec(
            toolName = ToolNames.REJECT_CALL,
            capability = CapabilityTag.Communication.RejectCall,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.THIRD_PARTY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT/REVERSIBLE/SELF_ONLY — same "live moment, no CONFIRM" reasoning ANSWER_CALL/
        // REJECT_CALL document, and same tier as SET_MEDIA_VOLUME/PAUSE_MEDIA: this controls an
        // already-active call the user is already in (itself already CONFIRMed via MAKE_CALL/
        // ANSWER_CALL), not a new reach to a third party the way starting a call/text is — muting
        // your own mic doesn't connect anyone new. 4 separate specs, not 2 with a param, mirrors
        // PAUSE_MEDIA/RESUME_MEDIA's own discrete-tools shape.
        ToolSpec(
            toolName = ToolNames.MUTE_CALL,
            capability = CapabilityTag.Communication.MuteCall,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.UNMUTE_CALL,
            capability = CapabilityTag.Communication.UnmuteCall,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SPEAKERPHONE_ON,
            capability = CapabilityTag.Communication.SpeakerphoneOn,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SPEAKERPHONE_OFF,
            capability = CapabilityTag.Communication.SpeakerphoneOff,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // CONFIRM, unlike the 4 above — a real, ongoing behavior change (could hide a genuinely
        // important call from an unrecognized number: delivery, a doctor's office, a new
        // contact), same "with user confirmation" tier BLOCK_NUMBER already documents for a
        // comparable incoming-call-handling change. REVERSIBLE (unlike BLOCK_NUMBER) — toggling
        // back off is always available, no missing "unblock" tool gap here.
        ToolSpec(
            toolName = ToolNames.SILENCE_UNKNOWN_CALLERS,
            capability = CapabilityTag.Communication.SilenceUnknownCallers,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // SILENT — reverting to the normal, open default has no comparable downside to weigh,
        // unlike turning silencing on above.
        ToolSpec(
            toolName = ToolNames.STOP_SILENCING_UNKNOWN_CALLERS,
            capability = CapabilityTag.Communication.StopSilencingUnknownCallers,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2, Phase 3 — SILENT/REVERSIBLE/SELF_ONLY,
        // same "live moment, no CONFIRM" reasoning MUTE_CALL/ANSWER_CALL document for
        // themselves: this controls an already-active call the user is already in, doesn't
        // reach a new third party, and a CONFIRM sheet mid-call would cost real time in a live
        // window the same way ANSWER_CALL's kdoc argues for itself. Hold is fully reversible via
        // RESUME_CALL.
        ToolSpec(
            toolName = ToolNames.HOLD_CALL,
            capability = CapabilityTag.Communication.HoldCall,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.RESUME_CALL,
            capability = CapabilityTag.Communication.ResumeCall,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // THIRD_PARTY, not SELF_ONLY like HOLD_CALL/RESUME_CALL above — merging connects two
        // already-answered third parties to each other on the same line, a real change to who
        // can hear whom, closer in kind to ANSWER_CALL's own THIRD_PARTY tag than to MUTE_CALL's
        // SELF_ONLY. Still SILENT: both parties already passed their own ANSWER_CALL/MAKE_CALL
        // gate, so this only combines already-authorized calls, not reaches a new one — same
        // reasoning class ANSWER_CALL uses to justify SILENT despite THIRD_PARTY. IRREVERSIBLE:
        // once merged, there is no un-merge primitive on Call/InCallService (only ending one leg
        // or the whole conference) — same "can't undo, only end" shape ANSWER_CALL's own
        // IRREVERSIBLE tag documents for itself.
        ToolSpec(
            toolName = ToolNames.MERGE_CALLS,
            capability = CapabilityTag.Communication.MergeCalls,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.THIRD_PARTY,
            authLevel = AuthLevel.SILENT,
        ),
        // THIRD_PARTY: a DTMF tone is audible to and acts upon whatever's on the other end of
        // the call (an IVR menu, but also potentially a live human) — a real signal sent to a
        // third party, unlike MUTE_CALL's purely local effect. SILENT despite that, for the same
        // live-moment-urgency reasoning as the rest of this block: DTMF navigation is frequently
        // a rapid multi-step sequence ("press 1, then press 4") where a CONFIRM sheet per
        // digit-string would make the tool useless for its actual purpose (navigating a live,
        // timing-sensitive IVR tree) — the spoken instruction itself is the deliberate, explicit
        // trigger. REVERSIBLE: sending a tone has no undo, but reversibility here tracks whether
        // the underlying phone-call state is undone-able, not the tone signal itself — closer to
        // MUTE_CALL's SELF_ONLY-style framing than to BLOCK_NUMBER's IRREVERSIBLE one, since
        // re-sending a corrective sequence is the normal, expected recovery path IVR systems are
        // built around.
        ToolSpec(
            toolName = ToolNames.SEND_DTMF,
            capability = CapabilityTag.Communication.SendDtmf,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.THIRD_PARTY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT: a local read of in-memory state (CurrentRingingCall), no side effect — same
        // "internal plumbing, not a user-facing gate" role RESOLVE_CONTACT plays for MAKE_CALL.
        ToolSpec(
            toolName = ToolNames.RESOLVE_RINGING_NUMBER,
            capability = CapabilityTag.Communication.ResolveRingingNumber,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT/SELF_ONLY read-only query, same tier as CALLER_ID_LOOKUP/READ_CONTACTS.
        ToolSpec(
            toolName = ToolNames.CALL_LOG_QUERY,
            capability = CapabilityTag.Communication.CallLogQuery,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT: internal plumbing, same role RESOLVE_RINGING_NUMBER plays above.
        ToolSpec(
            toolName = ToolNames.RESOLVE_LAST_CALLER,
            capability = CapabilityTag.Communication.ResolveLastCaller,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT/SELF_ONLY read-only query, same tier as CALL_LOG_QUERY above.
        ToolSpec(
            toolName = ToolNames.MESSAGE_LOG_QUERY,
            capability = CapabilityTag.Communication.MessageLogQuery,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT: internal plumbing, same role RESOLVE_LAST_CALLER plays above.
        ToolSpec(
            toolName = ToolNames.RESOLVE_LAST_MESSAGE_SENDER,
            capability = CapabilityTag.Communication.ResolveLastMessageSender,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // IRREVERSIBLE/CONFIRM like SAVE_CONTACT — the home-screen notifications summary's
        // delete action on a missed-call entry. See DeleteCallLogEntryExecutor.
        ToolSpec(
            toolName = ToolNames.DELETE_CALL_LOG_ENTRY,
            capability = CapabilityTag.Communication.DeleteCallLogEntry,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // SILENT/REVERSIBLE — same tier as READ_NOTIFICATIONS/CLEAR_NOTIFICATIONS: marking a
        // message "seen" doesn't destroy it (still sits in the real inbox either way), and
        // MarkMessagesReadExecutor's local "seen" table can always be re-derived by re-reading
        // content://sms, so nothing here is actually IRREVERSIBLE the way DELETE_* tools are.
        ToolSpec(
            toolName = ToolNames.MARK_MESSAGES_READ,
            capability = CapabilityTag.Communication.MarkMessagesRead,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // IRREVERSIBLE/CONFIRM like SAVE_CONTACT/DELETE_CALENDAR_EVENT — a real message-history
        // deletion, same tier as every other real DELETE_* tool in this catalog.
        ToolSpec(
            toolName = ToolNames.DELETE_MESSAGE_THREAD,
            capability = CapabilityTag.Communication.DeleteMessageThread,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // SILENT/SELF_ONLY read-only query, same tier as MESSAGE_LOG_QUERY/CALL_LOG_QUERY.
        ToolSpec(
            toolName = ToolNames.CONVERSATION_QUERY,
            capability = CapabilityTag.Communication.ConversationQuery,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.CALENDAR_READ,
            capability = CapabilityTag.Calendar.Read,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // REVERSIBLE — a new event can be deleted with delete_calendar_event; it sends no invites.
        ToolSpec(
            toolName = ToolNames.CALENDAR_WRITE,
            capability = CapabilityTag.Calendar.Write,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // IRREVERSIBLE/CONFIRM like SAVE_CONTACT — the home-screen reminders summary's delete
        // action on a calendar event. See DeleteCalendarEventExecutor.
        ToolSpec(
            toolName = ToolNames.DELETE_CALENDAR_EVENT,
            capability = CapabilityTag.Calendar.Delete,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        ToolSpec(
            toolName = ToolNames.SET_ALARM,
            capability = CapabilityTag.Alarm.Set,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.CANCEL_ALARM,
            capability = CapabilityTag.Alarm.Cancel,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SET_TIMER,
            capability = CapabilityTag.Alarm.SetTimer,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT/SELF_ONLY read-only query — same tier as CALL_LOG_QUERY/MESSAGE_LOG_QUERY.
        ToolSpec(
            toolName = ToolNames.NEXT_ALARM_QUERY,
            capability = CapabilityTag.Alarm.Query,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.READ_NOTIFICATIONS,
            capability = CapabilityTag.Device.NotificationsRead,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT/REVERSIBLE, same tier as READ_NOTIFICATIONS — dismissing a status-bar entry
        // doesn't destroy anything in the source app, just clears the shortcut to it.
        ToolSpec(
            toolName = ToolNames.CLEAR_NOTIFICATIONS,
            capability = CapabilityTag.Device.NotificationsClear,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.GET_LOCATION,
            capability = CapabilityTag.Device.Location,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT, not SUGGEST — the SUGGEST-tier card the user already tapped to get here IS
        // the confirmation; a second gate on top of it would be redundant. See
        // ParkingSpotMemory/ScheduledIntentScheduler.approve().
        ToolSpec(
            toolName = ToolNames.SAVE_PARKING_SPOT,
            capability = CapabilityTag.Device.SaveParkingSpot,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 1 — REVERSIBLE/SELF_ONLY/SILENT:
        // opening an app is low-stakes and fully reversible (closing it undoes everything,
        // nothing was sent/said/dialed). When reached via a SUGGEST card the user's own Approve
        // tap is already the real confirmation, same reasoning SAVE_PARKING_SPOT's own SILENT
        // tier documents for itself; when reached by direct voice command, opening a map for
        // directions is no more consequential than GET_LOCATION's own read-only tier.
        ToolSpec(
            toolName = ToolNames.OPEN_NAVIGATION,
            capability = CapabilityTag.Device.OpenNavigation,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT: a real Nominatim geocode of a spoken/stored place name — internal plumbing
        // for OPEN_NAVIGATION, same "resolve first, act second" role RESOLVE_CONTACT plays for
        // MAKE_CALL. requiresNetwork=true here (not on OPEN_NAVIGATION itself, which makes no
        // network call — it only launches an already-resolved geo: intent).
        // SILENT: read-only routing queries (TomTom) plus opening AgentOS's own trip preview;
        // nothing leaves the phone except the coordinates in the routing request.
        ToolSpec(
            toolName = ToolNames.TRAFFIC_INSIGHTS,
            capability = CapabilityTag.Device.TrafficInsights,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
            requiresNetwork = true,
        ),
        ToolSpec(
            toolName = ToolNames.RESOLVE_PLACE,
            capability = CapabilityTag.Device.ResolvePlace,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
            requiresNetwork = true,
        ),
        // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1 — same tier as
        // SAVE_PARKING_SPOT, not SAVE_CONTACT's IRREVERSIBLE/CONFIRM: a private local Room row
        // (re-saving the same label just overwrites it), not a write to a shared system
        // provider like the real Contacts DB.
        ToolSpec(
            toolName = ToolNames.SAVE_NAMED_PLACE,
            capability = CapabilityTag.Device.SaveNamedPlace,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.CAMERA_OCR,
            capability = CapabilityTag.Device.CameraOcr,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM_ONCE,
        ),
        // Same capture + OCR as camera_ocr; its follow-ups are SUGGEST cards, never direct writes.
        ToolSpec(
            toolName = ToolNames.MUTE_SUGGESTIONS,
            capability = CapabilityTag.Proactive.MuteSuggestions,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.UNMUTE_SUGGESTIONS,
            capability = CapabilityTag.Proactive.UnmuteSuggestions,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.LIST_MUTED_SUGGESTIONS,
            capability = CapabilityTag.Proactive.ListMutedSuggestions,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SCAN_DOCUMENT,
            capability = CapabilityTag.Device.ScanDocument,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM_ONCE,
        ),
        // SILENT: metadata-only query, no camera session ever opened — unlike
        // CAMERA_OCR, which actually captures an image, so keeps its own
        // CONFIRM_ONCE gate above unchanged. See CameraCapabilitiesExecutor.
        ToolSpec(
            toolName = ToolNames.CAMERA_CAPABILITIES,
            capability = CapabilityTag.Device.CameraCapabilities,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT: a local Room read of already-persisted files, no camera session opened —
        // unlike CAMERA_OCR, which actually captures. See ViewPhotosExecutor.
        ToolSpec(
            toolName = ToolNames.VIEW_PHOTOS,
            capability = CapabilityTag.Device.ViewPhotos,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.MEMORY_SEARCH,
            capability = CapabilityTag.Device.MemorySearch,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // RESOLVE_MEDIA_PROVIDER/PLAY_MEDIA/PLAY_VIDEO specs removed 2026-08-24 along with the
        // tools themselves — see ToolNames.kt.
        // SILENT: single node, no resolve/clarify — naming "archive"/"archive.org" is already
        // unambiguous. See PlayArchiveMediaExecutor.
        ToolSpec(
            toolName = ToolNames.PLAY_ARCHIVE_MEDIA,
            capability = CapabilityTag.Media.PlayArchive,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
            requiresNetwork = true,
        ),
        // SILENT, on-device: plays the user's own songs, same tier as play_archive_media.
        ToolSpec(
            toolName = ToolNames.PLAY_LOCAL_MUSIC,
            capability = CapabilityTag.Media.PlayLocal,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT/SELF_ONLY read-only query, same tier as CALL_LOG_QUERY/NEXT_ALARM_QUERY —
        // a real network call (the scrape endpoint), but nothing it returns is ever acted on
        // without a separate play_archive_media request.
        ToolSpec(
            toolName = ToolNames.ARCHIVE_GENRE_QUERY,
            capability = CapabilityTag.Media.GenreQuery,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
            requiresNetwork = true,
        ),
        // SILENT, same reasoning as PLAY_ARCHIVE_MEDIA above — single node, no resolve/
        // clarify, naming "iptv"/"live tv" is already unambiguous. See PlayIptvMediaExecutor.
        ToolSpec(
            toolName = ToolNames.PLAY_IPTV_MEDIA,
            capability = CapabilityTag.Media.PlayIptv,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
            requiresNetwork = true,
        ),
        // SILENT, same "live moment, no CONFIRM" reasoning ANSWER_CALL/REJECT_CALL
        // document — a pause/resume/stop/skip command mid-playback can't wait on a tap.
        ToolSpec(
            toolName = ToolNames.PAUSE_MEDIA,
            capability = CapabilityTag.Media.Pause,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.RESUME_MEDIA,
            capability = CapabilityTag.Media.Resume,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.STOP_MEDIA,
            capability = CapabilityTag.Media.Stop,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SKIP_MEDIA,
            capability = CapabilityTag.Media.Skip,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT: universal, routes through AudioManager directly, no NowPlayingRegistry
        // lookup needed. See SetMediaVolumeExecutor.
        ToolSpec(
            toolName = ToolNames.SET_MEDIA_VOLUME,
            capability = CapabilityTag.Media.SetVolume,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.FITNESS_INSIGHTS,
            capability = CapabilityTag.Device.FitnessInsights,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.DEVICE_STATUS_QUERY,
            capability = CapabilityTag.Device.StatusQuery,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.BLUETOOTH_STATUS_QUERY,
            capability = CapabilityTag.Connectivity.BluetoothStatus,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT, same "fire the system UI, don't wait" reasoning SET_TIMER documents.
        ToolSpec(
            toolName = ToolNames.BLUETOOTH_ON,
            capability = CapabilityTag.Connectivity.BluetoothOn,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.BLUETOOTH_OFF,
            capability = CapabilityTag.Connectivity.BluetoothOff,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.WIFI_STATUS_QUERY,
            capability = CapabilityTag.Connectivity.WifiStatus,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // SILENT/REVERSIBLE/SELF_ONLY — same tier as the Bluetooth toggles, even though this
        // one is actually expected to succeed (Device Owner exception, see WIFI_ON's kdoc).
        ToolSpec(
            toolName = ToolNames.WIFI_ON,
            capability = CapabilityTag.Connectivity.WifiOn,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.WIFI_OFF,
            capability = CapabilityTag.Connectivity.WifiOff,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // CONFIRM, unlike the bare toggles above — same tier as SAVE_CONTACT/CALENDAR_WRITE:
        // this persists a new WifiConfiguration (with credentials, when a password is given)
        // and actively switches the device's active network, a more consequential action than
        // flipping a radio on/off. REVERSIBLE — the saved network can be forgotten later.
        ToolSpec(
            toolName = ToolNames.WIFI_CONNECT,
            capability = CapabilityTag.Connectivity.WifiConnect,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // CONFIRM_ONCE, same as CAMERA_OCR — a real camera session opens (via
        // CameraViewfinderScreen, same shutter-tap-is-the-confirmation reasoning), just routed
        // to prescription extraction afterward instead of a plain OCR dump. healthAdvisory:
        // true — this reads a prescription photo, real health-adjacent data (AGENTOS_PROACTIVE_
        // LAYER_PLAN.md Phase 2's own stricter-retention-story requirement).
        ToolSpec(
            toolName = ToolNames.READ_PRESCRIPTION,
            capability = CapabilityTag.Device.ReadPrescription,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM_ONCE,
            healthAdvisory = true,
        ),
        // SILENT, not SUGGEST — same reasoning SAVE_PARKING_SPOT documents: the SUGGEST card's
        // own tap already is the confirmation, a second gate here would be redundant.
        ToolSpec(
            toolName = ToolNames.SET_MEDICATION_SCHEDULE,
            capability = CapabilityTag.Device.SetMedicationSchedule,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
            healthAdvisory = true,
        ),
        // IRREVERSIBLE/CONFIRM like DELETE_CALENDAR_EVENT/DELETE_CALL_LOG_ENTRY — the home-screen
        // medication summary's own explicit delete action, the plan's required "explicit
        // on-device delete control" for this health data.
        ToolSpec(
            toolName = ToolNames.DELETE_MEDICATION_SCHEDULE,
            capability = CapabilityTag.Device.DeleteMedicationSchedule,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
            healthAdvisory = true,
        ),
        // AGENTOS_CAMERA_PLAN.md — opening a surface is SILENT; nothing is captured or deleted by
        // the tool itself (the shutter tap captures; deletes go through Android's own consent dialog).
        ToolSpec(
            toolName = ToolNames.OPEN_CAMERA,
            capability = CapabilityTag.Device.OpenCamera,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.OPEN_GALLERY,
            capability = CapabilityTag.Device.OpenGallery,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // AGENTOS_HEALTH_FITNESS_PLAN.md — all local, self-only. Recommendation/progress carry
        // healthAdvisory (fixed disclaimer). CLEAR_HEALTH_PRECAUTIONS is the one destructive
        // control, CONFIRM-gated like DELETE_MEDICATION_SCHEDULE.
        ToolSpec(
            toolName = ToolNames.START_WORKOUT,
            capability = CapabilityTag.Health.StartWorkout,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.STOP_WORKOUT,
            capability = CapabilityTag.Health.StopWorkout,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.LOG_WORKOUT,
            capability = CapabilityTag.Health.LogWorkout,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.LOG_SLEEP,
            capability = CapabilityTag.Health.LogSleep,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.WORKOUT_RECOMMENDATION,
            capability = CapabilityTag.Health.Recommendation,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
            healthAdvisory = true,
        ),
        ToolSpec(
            toolName = ToolNames.FITNESS_PROGRESS,
            capability = CapabilityTag.Health.Progress,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SET_FITNESS_GOAL,
            capability = CapabilityTag.Health.SetGoal,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.CONNECT_HEART_RATE_MONITOR,
            capability = CapabilityTag.Health.ConnectHeartRateMonitor,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SYNC_FITNESS_TRACKER,
            capability = CapabilityTag.Health.SyncTracker,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.HEART_RATE_QUERY,
            capability = CapabilityTag.Health.HeartRateQuery,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.CHOOSE_MUSIC,
            capability = CapabilityTag.Media.ChooseMusic,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SLEEP_SUMMARY,
            capability = CapabilityTag.Health.SleepSummary,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.OPEN_HEALTH,
            capability = CapabilityTag.Health.OpenHealth,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.OPEN_PROFILE,
            capability = CapabilityTag.Device.OpenProfile,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — open answers: words on screen and a line in the
        // feature-request log, nothing that reaches anyone else.
        ToolSpec(
            toolName = ToolNames.ANSWER_QUESTION,
            capability = CapabilityTag.Assistant.Answer,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.UNSUPPORTED_REQUEST,
            capability = CapabilityTag.Assistant.Unsupported,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.LIST_FEATURE_REQUESTS,
            capability = CapabilityTag.Assistant.ListFeatureRequests,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — the browser. Clearing data signs the person out
        // of every site and can't be undone, so it is the one CONFIRM tool here.
        ToolSpec(
            toolName = ToolNames.OPEN_WEBSITE,
            capability = CapabilityTag.Web.OpenWebsite,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.WEB_SEARCH,
            capability = CapabilityTag.Web.Search,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.BROWSER_CONTROL,
            capability = CapabilityTag.Web.Control,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SUMMARIZE_WEB_PAGE,
            capability = CapabilityTag.Web.SummarizePage,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.SHARE_WEB_PAGE,
            capability = CapabilityTag.Web.SharePage,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.READ_WEB_PAGE,
            capability = CapabilityTag.Web.ReadPage,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.FIND_IN_PAGE,
            capability = CapabilityTag.Web.FindInPage,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.CLEAR_BROWSING_DATA,
            capability = CapabilityTag.Web.ClearData,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        ToolSpec(
            toolName = ToolNames.OPEN_PLACES,
            capability = CapabilityTag.Device.OpenPlaces,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.PLAN_WORKOUT_SLOT,
            capability = CapabilityTag.Health.PlanWorkoutSlot,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.PLAN_WAKE_TIME,
            capability = CapabilityTag.Health.PlanWakeTime,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.PLAY_WORKOUT_MUSIC,
            capability = CapabilityTag.Health.PlayWorkoutMusic,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.CONFIRM_HEALTH_PRECAUTION,
            capability = CapabilityTag.Health.ConfirmPrecaution,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
            healthAdvisory = true,
        ),
        ToolSpec(
            toolName = ToolNames.CLEAR_HEALTH_PRECAUTIONS,
            capability = CapabilityTag.Health.ClearPrecautions,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
            healthAdvisory = true,
        ),
        // AGENTOS_NUTRITION_PLAN.md Phase 0/1. Self-only health data: SILENT except scan_food
        // (CONFIRM_ONCE — the live viewfinder's shutter tap is the confirmation, same as
        // read_prescription) and delete_meal (CONFIRM — explicit delete, same as
        // clear_health_precautions). nutrition_today is healthAdvisory: it states a calorie target.
        ToolSpec(
            toolName = ToolNames.SET_BODY_PROFILE,
            capability = CapabilityTag.Nutrition.SetBodyProfile,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.NUTRITION_TODAY,
            capability = CapabilityTag.Nutrition.Today,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
            healthAdvisory = true,
        ),
        ToolSpec(
            toolName = ToolNames.SCAN_FOOD,
            capability = CapabilityTag.Nutrition.ScanFood,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM_ONCE,
        ),
        ToolSpec(
            toolName = ToolNames.LOG_MEAL,
            capability = CapabilityTag.Nutrition.LogMeal,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.LOG_FOOD_ITEMS,
            capability = CapabilityTag.Nutrition.LogFoodItems,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.PORTION_ADVICE,
            capability = CapabilityTag.Nutrition.PortionAdvice,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
            healthAdvisory = true,
        ),
        // CONFIRM_ONCE like scan_food: the viewfinder's shutter tap is the confirmation.
        ToolSpec(
            toolName = ToolNames.CAPTURE_MEAL_PHOTO,
            capability = CapabilityTag.Nutrition.CaptureMealPhoto,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM_ONCE,
        ),
        ToolSpec(
            toolName = ToolNames.CONFIRM_MEAL,
            capability = CapabilityTag.Nutrition.ConfirmMeal,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.ENTER_FOOD_LABEL,
            capability = CapabilityTag.Nutrition.EnterFoodLabel,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
        ToolSpec(
            toolName = ToolNames.DELETE_MEAL,
            capability = CapabilityTag.Nutrition.DeleteMeal,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.CONFIRM,
        ),
        // Reserved — no executor yet, depends on further Layer 3 (AI Runtime) work.
        ToolSpec(
            toolName = ToolNames.SUMMARIZE_TEXT,
            capability = CapabilityTag.Device.Summarize,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SILENT,
        ),
    ).associateBy { it.toolName }
}
