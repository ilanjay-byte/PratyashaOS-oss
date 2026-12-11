package com.agentos.core.planning

import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import com.agentos.core.model.ToolNames
import java.util.Calendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RuleBasedTaskGraphBuilderTest {

    private val builder = RuleBasedTaskGraphBuilder()

    @Test
    fun `builds a 2-node make_call graph where call depends on resolve_contact`() {
        val graph = builder.build(ClassifiedIntent(Domain.TELEPHONY, "make_call", mapOf("target" to "Priya"), "Call Priya"))
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "call"), graph.nodes.map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_contact" }
        assertEquals(ToolNames.RESOLVE_CONTACT, resolve.toolName)
        assertEquals("Priya", resolve.params["target"])
        assertEquals(emptyList(), resolve.dependsOn)
        val call = graph.nodes.first { it.id == "call" }
        assertEquals(ToolNames.MAKE_CALL, call.toolName)
        // call declares no params of its own — it receives "number" purely via the
        // context-merge from resolve_contact's result, same as resolve_last_message_sender's
        // hand-off into reply_to_last_message below.
        assertEquals(emptyMap(), call.params)
        assertEquals(listOf("resolve_contact"), call.dependsOn)
        // dependsOn is respected: resolve_contact must run before call.
        assertEquals(listOf("resolve_contact", "call"), graph.topologicalOrder().map { it.id })
        // resolve_contact's own result is plumbing, not something to show the user —
        // ResultSynthesizer only ever sees `call`'s result for a plain make_call.
        assertEquals(false, resolve.includeInSummary)
        assertEquals(true, call.includeInSummary)
    }

    @Test
    fun `builds a make_call graph carrying the sim slot through to the call node's own params`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.TELEPHONY, "make_call", mapOf("target" to "Priya", "sim" to "2"), "Call Priya on SIM 2"),
        )
        requireNotNull(graph)
        val call = graph.nodes.first { it.id == "call" }
        // Unlike the no-sim case above, "sim" is call's own declared param — it doesn't come
        // from resolve_contact's result, it's part of the utterance itself.
        assertEquals(mapOf("sim" to "2"), call.params)
    }

    @Test
    fun `builds single-node graphs for mute_call, unmute_call, speakerphone_on, and speakerphone_off`() {
        val cases = listOf(
            Triple("mute_call", "mute", ToolNames.MUTE_CALL),
            Triple("unmute_call", "unmute", ToolNames.UNMUTE_CALL),
            Triple("speakerphone_on", "speaker_on", ToolNames.SPEAKERPHONE_ON),
            Triple("speakerphone_off", "speaker_off", ToolNames.SPEAKERPHONE_OFF),
        )
        for ((action, nodeId, toolName) in cases) {
            val graph = builder.build(ClassifiedIntent(Domain.TELEPHONY, action, emptyMap(), action))
            requireNotNull(graph)
            assertEquals(listOf(nodeId), graph.nodes.map { it.id })
            assertEquals(toolName, graph.nodes.single().toolName)
            assertEquals(emptyMap(), graph.nodes.single().params)
        }
    }

    @Test
    fun `builds single-node graphs for hold_call, resume_call, and merge_calls`() {
        val cases = listOf(
            Triple("hold_call", "hold", ToolNames.HOLD_CALL),
            Triple("resume_call", "resume", ToolNames.RESUME_CALL),
            Triple("merge_calls", "merge", ToolNames.MERGE_CALLS),
        )
        for ((action, nodeId, toolName) in cases) {
            val graph = builder.build(ClassifiedIntent(Domain.TELEPHONY, action, emptyMap(), action))
            requireNotNull(graph)
            assertEquals(listOf(nodeId), graph.nodes.map { it.id })
            assertEquals(toolName, graph.nodes.single().toolName)
            assertEquals(emptyMap(), graph.nodes.single().params)
        }
    }

    @Test
    fun `builds a single send_dtmf node carrying the digits slot through`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.TELEPHONY, "send_dtmf", mapOf("digits" to "1234#"), "Send the tones 1234#"),
        )
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.SEND_DTMF, node.toolName)
        assertEquals("1234#", node.params["digits"])
    }

    @Test
    fun `returns null for send_dtmf when the digits slot is blank`() {
        val graph = builder.build(ClassifiedIntent(Domain.TELEPHONY, "send_dtmf", mapOf("digits" to ""), "..."))
        assertNull(graph)
    }

    @Test
    fun `builds single-node graphs for silence_unknown_callers and stop_silencing_unknown_callers`() {
        val silence = builder.build(ClassifiedIntent(Domain.TELEPHONY, "silence_unknown_callers", emptyMap(), "Silence unknown callers"))
        requireNotNull(silence)
        assertEquals(listOf("silence_unknown"), silence.nodes.map { it.id })
        assertEquals(ToolNames.SILENCE_UNKNOWN_CALLERS, silence.nodes.single().toolName)

        val stop = builder.build(ClassifiedIntent(Domain.TELEPHONY, "stop_silencing_unknown_callers", emptyMap(), "Stop silencing unknown callers"))
        requireNotNull(stop)
        assertEquals(listOf("unsilence_unknown"), stop.nodes.map { it.id })
        assertEquals(ToolNames.STOP_SILENCING_UNKNOWN_CALLERS, stop.nodes.single().toolName)
    }

    @Test
    fun `builds a 3-node send_sms_and_schedule_call graph, send and schedule_call both depending only on resolve_contact`() {
        // AGENTOS_FEATURE_BACKLOG.md's own named compound demo, unblocked by
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0's ScheduledIntent primitive.
        val graph = builder.build(
            ClassifiedIntent(
                Domain.MESSAGING, "send_sms_and_schedule_call",
                mapOf("target" to "Priya", "message" to "I'm on my way", "delayMinutes" to "10"),
                "Text Priya saying I'm on my way and call her in 10 minutes",
            ),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "send", "schedule_call"), graph.nodes.map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_contact" }
        assertEquals(ToolNames.RESOLVE_CONTACT, resolve.toolName)
        assertEquals("Priya", resolve.params["target"])
        assertEquals(false, resolve.includeInSummary)
        val send = graph.nodes.first { it.id == "send" }
        assertEquals(ToolNames.SEND_SMS, send.toolName)
        assertEquals(mapOf("message" to "I'm on my way"), send.params)
        assertEquals(listOf("resolve_contact"), send.dependsOn)
        val scheduleCall = graph.nodes.first { it.id == "schedule_call" }
        assertEquals(ToolNames.SCHEDULE_DELAYED_CALL, scheduleCall.toolName)
        // "number"/"name" flow in purely via the context-merge from resolve_contact, same as
        // "number" already does for send above — schedule_call declares only its own slot.
        assertEquals(mapOf("delayMinutes" to "10"), scheduleCall.params)
        assertEquals(listOf("resolve_contact"), scheduleCall.dependsOn)
    }

    @Test
    fun `returns null for send_sms_and_schedule_call when any required slot is missing`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.MESSAGING, "send_sms_and_schedule_call", mapOf("target" to "Priya", "message" to "I'm on my way"), "..."),
        )
        assertNull(graph)
    }

    @Test
    fun `builds a 2-node send_sms graph where send depends on resolve_contact`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.MESSAGING, "send_sms", mapOf("target" to "Priya", "message" to "I'm running late"), "Text Priya saying I'm running late"),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "send"), graph.nodes.map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_contact" }
        assertEquals(ToolNames.RESOLVE_CONTACT, resolve.toolName)
        assertEquals("Priya", resolve.params["target"])
        assertEquals(false, resolve.includeInSummary)
        val send = graph.nodes.first { it.id == "send" }
        assertEquals(ToolNames.SEND_SMS, send.toolName)
        // send declares only "message" — it receives "number" purely via the context-merge
        // from resolve_contact's result, same as make_call above.
        assertEquals(mapOf("message" to "I'm running late"), send.params)
        assertEquals(listOf("resolve_contact"), send.dependsOn)
        assertEquals(listOf("resolve_contact", "send"), graph.topologicalOrder().map { it.id })
    }

    @Test
    fun `builds an interleaved group-send graph for 2 recipients, each send depending only on its own resolve`() {
        val graph = builder.build(
            ClassifiedIntent(
                Domain.MESSAGING, "send_sms",
                mapOf("target" to "Priya and Rahul", "message" to "Running 10 min late"),
                "Text Priya and Rahul saying Running 10 min late",
            ),
        )
        requireNotNull(graph)
        // Interleaved, not all-resolves-then-all-sends — see the builder's own kdoc for why
        // that ordering is load-bearing, not stylistic.
        assertEquals(listOf("resolve_contact_0", "send_0", "resolve_contact_1", "send_1"), graph.nodes.map { it.id })
        assertEquals(
            listOf("resolve_contact_0", "send_0", "resolve_contact_1", "send_1"),
            graph.topologicalOrder().map { it.id },
        )

        val resolve0 = graph.nodes.first { it.id == "resolve_contact_0" }
        assertEquals(ToolNames.RESOLVE_CONTACT, resolve0.toolName)
        assertEquals("Priya", resolve0.params["target"])
        assertEquals(false, resolve0.includeInSummary)
        val send0 = graph.nodes.first { it.id == "send_0" }
        assertEquals(ToolNames.SEND_SMS, send0.toolName)
        assertEquals(mapOf("message" to "Running 10 min late"), send0.params)
        assertEquals(listOf("resolve_contact_0"), send0.dependsOn)
        assertEquals(true, send0.includeInSummary)

        val resolve1 = graph.nodes.first { it.id == "resolve_contact_1" }
        assertEquals("Rahul", resolve1.params["target"])
        val send1 = graph.nodes.first { it.id == "send_1" }
        assertEquals(mapOf("message" to "Running 10 min late"), send1.params)
        // send_1 depends only on resolve_contact_1, never on resolve_contact_0 — each
        // recipient's resolution is independent of the others'.
        assertEquals(listOf("resolve_contact_1"), send1.dependsOn)
    }

    @Test
    fun `builds a 6-node group-send graph for 3 recipients, Oxford-comma phrasing`() {
        val graph = builder.build(
            ClassifiedIntent(
                Domain.MESSAGING, "send_sms",
                mapOf("target" to "Priya, Rahul, and Karan", "message" to "Team lunch at noon"),
                "Text Priya, Rahul, and Karan saying Team lunch at noon",
            ),
        )
        requireNotNull(graph)
        assertEquals(
            listOf("resolve_contact_0", "send_0", "resolve_contact_1", "send_1", "resolve_contact_2", "send_2"),
            graph.nodes.map { it.id },
        )
        assertEquals("Priya", graph.nodes.first { it.id == "resolve_contact_0" }.params["target"])
        assertEquals("Rahul", graph.nodes.first { it.id == "resolve_contact_1" }.params["target"])
        assertEquals("Karan", graph.nodes.first { it.id == "resolve_contact_2" }.params["target"])
    }

    @Test
    fun `returns null for send_sms when the target slot is blank`() {
        val graph = builder.build(ClassifiedIntent(Domain.MESSAGING, "send_sms", mapOf("target" to "  ", "message" to "hi"), "Text   saying hi"))
        assertNull(graph)
    }

    @Test
    fun `builds a 3-node send_location graph, resolve_contact and location both plumbing, send depends on both`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.MESSAGING, "send_location", mapOf("target" to "Priya"), "Text Priya my location"),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "location", "send"), graph.nodes.map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_contact" }
        assertEquals(ToolNames.RESOLVE_CONTACT, resolve.toolName)
        assertEquals("Priya", resolve.params["target"])
        assertEquals(false, resolve.includeInSummary)
        val location = graph.nodes.first { it.id == "location" }
        assertEquals(ToolNames.GET_LOCATION, location.toolName)
        assertEquals(emptyMap(), location.params)
        assertEquals(false, location.includeInSummary)
        val send = graph.nodes.first { it.id == "send" }
        assertEquals(ToolNames.SEND_SMS, send.toolName)
        // send declares no params of its own — unlike plain send_sms, both "number" and
        // "message" arrive purely via the context-merge, from resolve_contact and location
        // respectively.
        assertEquals(emptyMap(), send.params)
        assertEquals(listOf("resolve_contact", "location"), send.dependsOn)
        assertEquals(listOf("resolve_contact", "location", "send"), graph.topologicalOrder().map { it.id })
    }

    @Test
    fun `returns null for send_location when the target slot is missing`() {
        val graph = builder.build(ClassifiedIntent(Domain.MESSAGING, "send_location", emptyMap(), "Text my location"))
        assertNull(graph)
    }

    @Test
    fun `builds a 2-node open_navigation graph where navigate depends on resolve_place`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.LOCATION, "open_navigation", mapOf("target" to "the gym"), "Navigate to the gym"),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_place", "navigate"), graph.nodes.map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_place" }
        assertEquals(ToolNames.RESOLVE_PLACE, resolve.toolName)
        assertEquals("the gym", resolve.params["target"])
        assertEquals(false, resolve.includeInSummary)
        val navigate = graph.nodes.first { it.id == "navigate" }
        assertEquals(ToolNames.OPEN_NAVIGATION, navigate.toolName)
        // navigate declares no params of its own — "lat"/"lng"/"label" arrive purely via the
        // context-merge from resolve_place's result, same shape resolve_contact -> make_call
        // already uses.
        assertEquals(emptyMap(), navigate.params)
        assertEquals(listOf("resolve_place"), navigate.dependsOn)
        assertEquals(listOf("resolve_place", "navigate"), graph.topologicalOrder().map { it.id })
    }

    @Test
    fun `returns null for open_navigation when the target slot is blank`() {
        val graph = builder.build(ClassifiedIntent(Domain.LOCATION, "open_navigation", mapOf("target" to "  "), "..."))
        assertNull(graph)
    }

    @Test
    fun `builds a 1-node save_named_place graph, lat_lng not a param`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.LOCATION, "save_named_place", mapOf("label" to "the gym"), "Save this place as the gym"),
        )
        requireNotNull(graph)
        assertEquals(listOf("save_named_place"), graph.nodes.map { it.id })
        val node = graph.nodes.first()
        assertEquals(ToolNames.SAVE_NAMED_PLACE, node.toolName)
        assertEquals("the gym", node.params["label"])
        assertEquals(emptyList<String>(), node.dependsOn)
    }

    @Test
    fun `returns null for save_named_place when the label slot is blank`() {
        val graph = builder.build(ClassifiedIntent(Domain.LOCATION, "save_named_place", mapOf("label" to "  "), "..."))
        assertNull(graph)
    }

    @Test
    fun `builds a 3-node compound make_call_and_save_contact graph, call and save both user-facing`() {
        val graph = builder.build(
            ClassifiedIntent(
                Domain.TELEPHONY, "make_call_and_save_contact",
                mapOf("target" to "9876501234", "contactName" to "Ilan Jio Number"),
                "Call the number 9876501234 and add to Contact as \"Ilan Jio Number\"",
            ),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "call", "save_contact"), graph.nodes.map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_contact" }
        assertEquals("9876501234", resolve.params["target"])
        assertEquals(false, resolve.includeInSummary)
        val call = graph.nodes.first { it.id == "call" }
        assertEquals(ToolNames.MAKE_CALL, call.toolName)
        assertEquals(true, call.includeInSummary)
        val save = graph.nodes.first { it.id == "save_contact" }
        assertEquals(ToolNames.SAVE_CONTACT, save.toolName)
        assertEquals("Ilan Jio Number", save.params["name"])
        // save_contact declares no "number" of its own — same context-merge pattern as
        // call's "number", from resolve_contact's result (works whether `target` was a raw
        // number, passed straight through, or a contact name resolved to a real number).
        assertNull(save.params["number"])
        assertEquals(true, save.includeInSummary)
        // Both real dependency (list order + context-merge) and declared dependsOn agree:
        // resolve_contact runs first, then call and save_contact both see its result.
        assertEquals(listOf("resolve_contact", "call", "save_contact"), graph.topologicalOrder().map { it.id })
    }

    @Test
    fun `builds a single save_contact node with no dependency`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.CONTACTS, "save_contact", mapOf("number" to "9876543210", "name" to "Priya"), "Save 9876543210 as Priya"),
        )
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.SAVE_CONTACT, node.toolName)
        assertEquals("9876543210", node.params["number"])
        assertEquals("Priya", node.params["name"])
        assertEquals(emptyList(), node.dependsOn)
    }

    @Test
    fun `builds a 2-node delete_contact graph where delete depends on resolve_contact`() {
        val graph = builder.build(ClassifiedIntent(Domain.CONTACTS, "delete_contact", mapOf("target" to "Priya"), "Delete Priya from my contacts"))
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "delete_contact"), graph.topologicalOrder().map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_contact" }
        assertEquals("Priya", resolve.params["target"])
        assertEquals(false, resolve.includeInSummary)
        val delete = graph.nodes.first { it.id == "delete_contact" }
        assertEquals(ToolNames.DELETE_CONTACT, delete.toolName)
        // delete_contact declares no params of its own — it receives "contactId" purely via
        // the context-merge from resolve_contact's result.
        assertEquals(emptyMap(), delete.params)
        assertEquals(listOf("resolve_contact"), delete.dependsOn)
    }

    @Test
    fun `builds a 2-node update_contact graph carrying newNumber through`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.CONTACTS, "update_contact", mapOf("target" to "Priya", "newNumber" to "9876543210"), "Update Priya's number to 9876543210"),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "update_contact"), graph.topologicalOrder().map { it.id })
        val update = graph.nodes.first { it.id == "update_contact" }
        assertEquals(ToolNames.UPDATE_CONTACT, update.toolName)
        assertEquals("9876543210", update.params["newNumber"])
        assertEquals(null, update.params["newName"])
        assertEquals(listOf("resolve_contact"), update.dependsOn)
    }

    @Test
    fun `builds a 2-node update_contact graph carrying newName through`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.CONTACTS, "update_contact", mapOf("target" to "Priya", "newName" to "Priya Menon"), "Rename Priya to Priya Menon"),
        )
        requireNotNull(graph)
        val update = graph.nodes.first { it.id == "update_contact" }
        assertEquals("Priya Menon", update.params["newName"])
        assertEquals(null, update.params["newNumber"])
    }

    @Test
    fun `returns null for update_contact when neither newNumber nor newName is given`() {
        val graph = builder.build(ClassifiedIntent(Domain.CONTACTS, "update_contact", mapOf("target" to "Priya"), "Update Priya"))
        assertNull(graph)
    }

    @Test
    fun `builds a single caller_id_lookup node`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.TELEPHONY, "caller_id_lookup", mapOf("number" to "9876543210"), "Who is calling from 9876543210"),
        )
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.CALLER_ID_LOOKUP, node.toolName)
        assertEquals("9876543210", node.params["number"])
    }

    @Test
    fun `builds a single block_number node`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.TELEPHONY, "block_number", mapOf("number" to "9876543210"), "Block 9876543210"),
        )
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.BLOCK_NUMBER, node.toolName)
        assertEquals("9876543210", node.params["number"])
    }

    @Test
    fun `builds a 3-node block_and_delete_thread graph, block and delete_thread both depending only on resolve_contact`() {
        // AGENTOS_FEATURE_BACKLOG.md's own named compound demo, unblocked once AgentOS holds
        // the default-SMS-app role — see ToolNames.DELETE_MESSAGE_THREAD.
        val graph = builder.build(
            ClassifiedIntent(Domain.TELEPHONY, "block_and_delete_thread", mapOf("target" to "Priya"), "Block Priya and delete our message thread"),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "block", "delete_thread"), graph.nodes.map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_contact" }
        assertEquals(ToolNames.RESOLVE_CONTACT, resolve.toolName)
        assertEquals("Priya", resolve.params["target"])
        assertEquals(false, resolve.includeInSummary)
        val block = graph.nodes.first { it.id == "block" }
        assertEquals(ToolNames.BLOCK_NUMBER, block.toolName)
        assertEquals(listOf("resolve_contact"), block.dependsOn)
        val deleteThread = graph.nodes.first { it.id == "delete_thread" }
        assertEquals(ToolNames.DELETE_MESSAGE_THREAD, deleteThread.toolName)
        // delete_thread depends only on resolve_contact, never on block — both are
        // independent dependents of the same resolve, same shape as send_sms_and_schedule_call.
        assertEquals(listOf("resolve_contact"), deleteThread.dependsOn)
    }

    @Test
    fun `builds a single answer_call node with no params`() {
        val graph = builder.build(ClassifiedIntent(Domain.TELEPHONY, "answer_call", emptyMap(), "Answer the call"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.ANSWER_CALL, node.toolName)
        assertEquals(emptyMap<String, String>(), node.params)
    }

    @Test
    fun `builds a single reject_call node with no params`() {
        val graph = builder.build(ClassifiedIntent(Domain.TELEPHONY, "reject_call", emptyMap(), "Hang up"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.REJECT_CALL, node.toolName)
        assertEquals(emptyMap<String, String>(), node.params)
    }

    @Test
    fun `builds a 3-node decline_call_with_message graph, in order`() {
        val graph = builder.build(
            ClassifiedIntent(
                Domain.TELEPHONY,
                "decline_call_with_message",
                mapOf("message" to "I'm driving"),
                "Decline the call and text them saying I'm driving",
            ),
        )
        requireNotNull(graph)
        val order = graph.topologicalOrder()
        assertEquals(3, order.size)
        assertEquals(ToolNames.RESOLVE_RINGING_NUMBER, order[0].toolName)
        assertEquals(false, order[0].includeInSummary)
        assertEquals(ToolNames.REJECT_CALL, order[1].toolName)
        assertEquals(ToolNames.SEND_SMS, order[2].toolName)
        assertEquals("I'm driving", order[2].params["message"])
    }

    @Test
    fun `decline_call_with_message falls back to a default message when none was said`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.TELEPHONY, "decline_call_with_message", mapOf("message" to ""), "Decline the call and text them"),
        )
        requireNotNull(graph)
        val sendNode = graph.nodes.single { it.toolName == ToolNames.SEND_SMS }
        assertEquals("Can't talk right now, I'll call you back.", sendNode.params["message"])
    }

    @Test
    fun `builds a single call_log_query node with the filter slot passed through`() {
        val graph = builder.build(ClassifiedIntent(Domain.TELEPHONY, "call_log_query", mapOf("filter" to "missed"), "Any missed calls"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.CALL_LOG_QUERY, node.toolName)
        assertEquals("missed", node.params["filter"])
        assertEquals(emptyList(), node.dependsOn)
    }

    @Test
    fun `call_log_query defaults filter to 'all' when the slot is missing`() {
        val graph = builder.build(ClassifiedIntent(Domain.TELEPHONY, "call_log_query", emptyMap(), "Call log"))
        requireNotNull(graph)
        assertEquals("all", graph.nodes.single().params["filter"])
    }

    @Test
    fun `builds a 2-node callback_last_call graph where call depends on resolve_last_caller`() {
        val graph = builder.build(ClassifiedIntent(Domain.TELEPHONY, "callback_last_call", emptyMap(), "Call them back"))
        requireNotNull(graph)
        assertEquals(listOf("resolve_last_caller", "call"), graph.topologicalOrder().map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_last_caller" }
        assertEquals(ToolNames.RESOLVE_LAST_CALLER, resolve.toolName)
        assertEquals(false, resolve.includeInSummary)
        val call = graph.nodes.first { it.id == "call" }
        assertEquals(ToolNames.MAKE_CALL, call.toolName)
        // call receives "number" purely via the context-merge from resolve_last_caller's
        // result, same as resolve_contact -> call and resolve_ringing -> reject/text.
        assertEquals(emptyMap(), call.params)
        assertEquals(listOf("resolve_last_caller"), call.dependsOn)
    }

    @Test
    fun `builds a single message_log_query node with the filter slot passed through`() {
        val graph = builder.build(ClassifiedIntent(Domain.MESSAGING, "message_log_query", mapOf("filter" to "unread"), "Any new texts"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.MESSAGE_LOG_QUERY, node.toolName)
        assertEquals("unread", node.params["filter"])
        assertEquals(emptyList(), node.dependsOn)
    }

    @Test
    fun `message_log_query defaults filter to 'all' when the slot is missing`() {
        val graph = builder.build(ClassifiedIntent(Domain.MESSAGING, "message_log_query", emptyMap(), "Message log"))
        requireNotNull(graph)
        assertEquals("all", graph.nodes.single().params["filter"])
    }

    @Test
    fun `builds a 2-node conversation_query graph where conversation depends on resolve_contact`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.MESSAGING, "conversation_query", mapOf("target" to "Priya"), "Show me my conversation with Priya"),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "conversation"), graph.nodes.map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_contact" }
        assertEquals(ToolNames.RESOLVE_CONTACT, resolve.toolName)
        assertEquals("Priya", resolve.params["target"])
        assertEquals(false, resolve.includeInSummary)
        val conversation = graph.nodes.first { it.id == "conversation" }
        assertEquals(ToolNames.CONVERSATION_QUERY, conversation.toolName)
        assertEquals(listOf("resolve_contact"), conversation.dependsOn)
    }

    @Test
    fun `builds a 2-node delete_message_thread graph where delete_thread depends on resolve_contact`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.MESSAGING, "delete_message_thread", mapOf("target" to "Priya"), "Delete my message thread with Priya"),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "delete_thread"), graph.nodes.map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_contact" }
        assertEquals(ToolNames.RESOLVE_CONTACT, resolve.toolName)
        assertEquals("Priya", resolve.params["target"])
        assertEquals(false, resolve.includeInSummary)
        val deleteThread = graph.nodes.first { it.id == "delete_thread" }
        assertEquals(ToolNames.DELETE_MESSAGE_THREAD, deleteThread.toolName)
        assertEquals(listOf("resolve_contact"), deleteThread.dependsOn)
    }

    @Test
    fun `builds a 2-node reply_to_last_message graph where send depends on resolve_last_message_sender`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.MESSAGING, "reply_to_last_message", mapOf("message" to "sounds good"), "Reply saying sounds good"),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_last_message_sender", "send"), graph.topologicalOrder().map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_last_message_sender" }
        assertEquals(ToolNames.RESOLVE_LAST_MESSAGE_SENDER, resolve.toolName)
        assertEquals(false, resolve.includeInSummary)
        val send = graph.nodes.first { it.id == "send" }
        assertEquals(ToolNames.SEND_SMS, send.toolName)
        // send receives "number" purely via the context-merge from resolve_last_message_
        // sender's result, same as resolve_last_caller -> call.
        assertEquals(mapOf("message" to "sounds good"), send.params)
        assertEquals(listOf("resolve_last_message_sender"), send.dependsOn)
    }

    @Test
    fun `builds a 2-node who_called_and_texted graph where message_log depends on call_log`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.TELEPHONY, "who_called_and_texted", emptyMap(), "Who called me and did they text too?"),
        )
        requireNotNull(graph)
        assertEquals(listOf("call_log", "message_log"), graph.topologicalOrder().map { it.id })
        val callLog = graph.nodes.first { it.id == "call_log" }
        assertEquals(ToolNames.CALL_LOG_QUERY, callLog.toolName)
        assertEquals("last", callLog.params["filter"])
        // Both nodes are user-facing (no plumbing node here, unlike the resolve_* graphs) —
        // both halves of "who called AND did they text" get reported.
        assertEquals(true, callLog.includeInSummary)
        val messageLog = graph.nodes.first { it.id == "message_log" }
        assertEquals(ToolNames.MESSAGE_LOG_QUERY, messageLog.toolName)
        assertEquals(true, messageLog.includeInSummary)
        // message_log declares no params of its own — it receives "number" purely via the
        // context-merge from call_log's own result, same as resolve_contact -> call.
        assertEquals(emptyMap(), messageLog.params)
        assertEquals(listOf("call_log"), messageLog.dependsOn)
    }

    @Test
    fun `builds a 3-node read_message_and_call_back graph, message_log and call both depend on resolve_contact`() {
        val graph = builder.build(
            ClassifiedIntent(
                Domain.MESSAGING, "read_message_and_call_back", mapOf("target" to "Priya"),
                "Read my last message from Priya and call her back",
            ),
        )
        requireNotNull(graph)
        assertEquals(listOf("resolve_contact", "message_log", "call"), graph.nodes.map { it.id })
        val resolve = graph.nodes.first { it.id == "resolve_contact" }
        assertEquals(ToolNames.RESOLVE_CONTACT, resolve.toolName)
        assertEquals("Priya", resolve.params["target"])
        assertEquals(false, resolve.includeInSummary)
        val messageLog = graph.nodes.first { it.id == "message_log" }
        assertEquals(ToolNames.MESSAGE_LOG_QUERY, messageLog.toolName)
        assertEquals(listOf("resolve_contact"), messageLog.dependsOn)
        val call = graph.nodes.first { it.id == "call" }
        assertEquals(ToolNames.MAKE_CALL, call.toolName)
        assertEquals(listOf("resolve_contact"), call.dependsOn)
        // message_log runs (and its result is available to show) before call's confirm gate.
        assertEquals(listOf("resolve_contact", "message_log", "call"), graph.topologicalOrder().map { it.id })
    }

    @Test
    fun `returns null for read_message_and_call_back when the target slot is missing`() {
        val graph = builder.build(ClassifiedIntent(Domain.MESSAGING, "read_message_and_call_back", emptyMap(), "Read my last message and call her back"))
        assertNull(graph)
    }

    @Test
    fun `builds a single alarm node with no dependency`() {
        val graph = builder.build(ClassifiedIntent(Domain.CLOCK, "set_alarm", mapOf("hour" to "7", "minute" to "0"), "Set an alarm for 7 AM"))
        requireNotNull(graph)
        assertEquals(listOf("alarm"), graph.nodes.map { it.id })
        assertEquals(emptyList(), graph.nodes.single().dependsOn)
    }

    @Test
    fun `an alarm's optional message slot passes through to the node's params when present`() {
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 5.
        val graph = builder.build(
            ClassifiedIntent(Domain.CLOCK, "set_alarm", mapOf("hour" to "7", "minute" to "0", "message" to "good morning"), "Set an alarm for 7 AM saying good morning"),
        )
        requireNotNull(graph)
        assertEquals("good morning", graph.nodes.single().params["message"])
    }

    @Test
    fun `an alarm with no message slot has no message param, not an empty one`() {
        val graph = builder.build(ClassifiedIntent(Domain.CLOCK, "set_alarm", mapOf("hour" to "7", "minute" to "0"), "Set an alarm for 7 AM"))
        requireNotNull(graph)
        assertEquals(false, graph.nodes.single().params.containsKey("message"))
    }

    @Test
    fun `builds a single set_timer node with the seconds slot passed through`() {
        val graph = builder.build(ClassifiedIntent(Domain.CLOCK, "set_timer", mapOf("seconds" to "600"), "Set a timer for 10 minutes"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.SET_TIMER, node.toolName)
        assertEquals("600", node.params["seconds"])
        assertEquals(emptyList(), node.dependsOn)
    }

    @Test
    fun `builds a single next_alarm_query node with no params`() {
        val graph = builder.build(ClassifiedIntent(Domain.CLOCK, "next_alarm_query", emptyMap(), "What alarms do I have"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.NEXT_ALARM_QUERY, node.toolName)
        assertEquals(emptyMap(), node.params)
    }

    @Test
    fun `calendar_write with no date-time expression falls back to starting now, unchanged`() {
        val graph = builder.build(ClassifiedIntent(Domain.CALENDAR, "calendar_write", mapOf("title" to "Dentist", "when" to ""), "Add Dentist to my calendar"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.CALENDAR_WRITE, node.toolName)
        assertEquals("Dentist", node.params["title"])
        val start = node.params.getValue("startMillis").toLong()
        val end = node.params.getValue("endMillis").toLong()
        assertEquals(60 * 60 * 1000L, end - start)
        // "now" is read inside build(), not injectable — just prove it's close to the instant
        // this test ran, not some arbitrary/zero value.
        assertEquals(true, kotlin.math.abs(System.currentTimeMillis() - start) < 60_000)
    }

    @Test
    fun `calendar_write parses an explicit date-time clause instead of ignoring it`() {
        // The bug this fixes (2026-08-21): calendar_write used to always schedule for right
        // now no matter what the user said. "when" holds the trailing "...calendar tomorrow at
        // 3pm" phrasing — see RuleBasedIntentClassifier's calendar_write rule.
        val graph = builder.build(
            ClassifiedIntent(Domain.CALENDAR, "calendar_write", mapOf("title" to "Dentist", "when" to "tomorrow at 3pm"), "Add Dentist to my calendar tomorrow at 3pm"),
        )
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals("Dentist", node.params["title"])
        val start = Calendar.getInstance().apply { timeInMillis = node.params.getValue("startMillis").toLong() }
        val tomorrow = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
        assertEquals(tomorrow.get(Calendar.DAY_OF_YEAR), start.get(Calendar.DAY_OF_YEAR))
        assertEquals(15, start.get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun `calendar_write also parses a date-time clause embedded before 'to my calendar'`() {
        // The other natural phrasing — "when" is blank, the date/time is inside "title" itself.
        val graph = builder.build(
            ClassifiedIntent(Domain.CALENDAR, "calendar_write", mapOf("title" to "Dentist tomorrow at 3pm", "when" to ""), "Add Dentist tomorrow at 3pm to my calendar"),
        )
        requireNotNull(graph)
        val node = graph.nodes.single()
        // The matched date/time words are stripped out — the title is just "Dentist".
        assertEquals("Dentist", node.params["title"])
        val start = Calendar.getInstance().apply { timeInMillis = node.params.getValue("startMillis").toLong() }
        assertEquals(15, start.get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun `play_media and play_video no longer build a graph, removed 2026-08-24`() {
        // Only play_archive_media is a reachable playback option now — see
        // AGENTOS_FEATURE_BACKLOG.md.
        assertNull(builder.build(ClassifiedIntent(Domain.MEDIA, "play_media", mapOf("query" to "Dangerous"), "Play Dangerous")))
        assertNull(builder.build(ClassifiedIntent(Domain.MEDIA, "play_video", mapOf("query" to "cats"), "Watch cats")))
    }

    @Test
    fun `builds a single play_archive_media node, defaulting mediaType to music`() {
        val graph = builder.build(ClassifiedIntent(Domain.MEDIA, "play_archive_media", mapOf("category" to "jazz"), "Play jazz from the archive"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.PLAY_ARCHIVE_MEDIA, node.toolName)
        assertEquals("jazz", node.params["category"])
        assertEquals("music", node.params["mediaType"])
        assertEquals(emptyList(), node.dependsOn)
    }

    @Test
    fun `play_archive_media carries an explicit video mediaType through`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.MEDIA, "play_archive_media", mapOf("category" to "documentary", "mediaType" to "video"), "Watch a documentary from the archive"),
        )
        requireNotNull(graph)
        assertEquals("video", graph.nodes.single().params["mediaType"])
    }

    @Test
    fun `play_archive_media builds a node from language and composer alone, with no category`() {
        val graph = builder.build(
            ClassifiedIntent(Domain.MEDIA, "play_archive_media", mapOf("language" to "tamil", "composer" to "Ilaiyaraja", "format" to "flac"), "..."),
        )
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.PLAY_ARCHIVE_MEDIA, node.toolName)
        assertEquals("tamil", node.params["language"])
        assertEquals("Ilaiyaraja", node.params["composer"])
        assertEquals("flac", node.params["format"])
        assertEquals(null, node.params["category"])
        assertEquals("music", node.params["mediaType"])
    }

    @Test
    fun `play_archive_media with nothing to search by asks what to play (keeping the format)`() {
        // Was: no plan at all, i.e. an error. Now "play a song" asks (2026-11-06).
        val graph = requireNotNull(builder.build(ClassifiedIntent(Domain.MEDIA, "play_archive_media", mapOf("format" to "flac"), "...")))
        assertEquals(listOf(ToolNames.CHOOSE_MUSIC, ToolNames.PLAY_ARCHIVE_MEDIA), graph.nodes.map { it.toolName })
        assertEquals("flac", graph.nodes.last().params["format"])
    }

    @Test
    fun `builds a single archive_genre_query node`() {
        val graph = builder.build(ClassifiedIntent(Domain.MEDIA, "archive_genre_query", mapOf("language" to "tamil"), "..."))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.ARCHIVE_GENRE_QUERY, node.toolName)
        assertEquals("tamil", node.params["language"])
    }

    @Test
    fun `builds single-node, no-param graphs for the 4 media transport controls`() {
        val cases = mapOf(
            "pause_media" to ToolNames.PAUSE_MEDIA,
            "resume_media" to ToolNames.RESUME_MEDIA,
            "stop_media" to ToolNames.STOP_MEDIA,
            "skip_media" to ToolNames.SKIP_MEDIA,
        )
        cases.forEach { (action, toolName) ->
            val graph = builder.build(ClassifiedIntent(Domain.MEDIA, action, emptyMap(), action))
            requireNotNull(graph) { "for $action" }
            val node = graph.nodes.single()
            assertEquals(toolName, node.toolName, "for $action")
            assertEquals(emptyMap(), node.params, "for $action")
            assertEquals(emptyList(), node.dependsOn, "for $action")
        }
    }

    @Test
    fun `builds a set_media_volume node carrying either level or direction`() {
        val level = builder.build(ClassifiedIntent(Domain.MEDIA, "set_media_volume", mapOf("level" to "7"), "Set the volume to 7"))
        requireNotNull(level)
        assertEquals("7", level.nodes.single().params["level"])
        assertEquals(null, level.nodes.single().params["direction"])

        val direction = builder.build(ClassifiedIntent(Domain.MEDIA, "set_media_volume", mapOf("direction" to "up"), "Volume up"))
        requireNotNull(direction)
        assertEquals("up", direction.nodes.single().params["direction"])
        assertEquals(null, direction.nodes.single().params["level"])
    }

    @Test
    fun `returns null for set_media_volume when neither level nor direction is given`() {
        val graph = builder.build(ClassifiedIntent(Domain.MEDIA, "set_media_volume", emptyMap(), "Volume"))
        assertNull(graph)
    }

    @Test
    fun `builds a memory_search node`() {
        val graph = builder.build(ClassifiedIntent(Domain.MEMORY, "memory_search", mapOf("query" to "dentist"), "What did I say about dentist"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.MEMORY_SEARCH, node.toolName)
        assertEquals("dentist", node.params["query"])
    }

    @Test
    fun `builds a device_status_query node`() {
        val graph = builder.build(ClassifiedIntent(Domain.DEVICE, "device_status_query", emptyMap(), "What's my battery level"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.DEVICE_STATUS_QUERY, node.toolName)
    }

    @Test
    fun `builds bluetooth_status_query, bluetooth_on, and bluetooth_off nodes`() {
        val statusGraph = builder.build(ClassifiedIntent(Domain.CONNECTIVITY, "bluetooth_status_query", emptyMap(), "Is bluetooth on"))
        requireNotNull(statusGraph)
        assertEquals(ToolNames.BLUETOOTH_STATUS_QUERY, statusGraph.nodes.single().toolName)

        val onGraph = builder.build(ClassifiedIntent(Domain.CONNECTIVITY, "bluetooth_on", emptyMap(), "Turn on bluetooth"))
        requireNotNull(onGraph)
        assertEquals(ToolNames.BLUETOOTH_ON, onGraph.nodes.single().toolName)

        val offGraph = builder.build(ClassifiedIntent(Domain.CONNECTIVITY, "bluetooth_off", emptyMap(), "Turn off bluetooth"))
        requireNotNull(offGraph)
        assertEquals(ToolNames.BLUETOOTH_OFF, offGraph.nodes.single().toolName)
    }

    @Test
    fun `builds wifi_status_query, wifi_on, and wifi_off nodes`() {
        val statusGraph = builder.build(ClassifiedIntent(Domain.CONNECTIVITY, "wifi_status_query", emptyMap(), "Is wifi on"))
        requireNotNull(statusGraph)
        assertEquals(ToolNames.WIFI_STATUS_QUERY, statusGraph.nodes.single().toolName)

        val onGraph = builder.build(ClassifiedIntent(Domain.CONNECTIVITY, "wifi_on", emptyMap(), "Turn on wifi"))
        requireNotNull(onGraph)
        assertEquals(ToolNames.WIFI_ON, onGraph.nodes.single().toolName)

        val offGraph = builder.build(ClassifiedIntent(Domain.CONNECTIVITY, "wifi_off", emptyMap(), "Turn off wifi"))
        requireNotNull(offGraph)
        assertEquals(ToolNames.WIFI_OFF, offGraph.nodes.single().toolName)
    }

    @Test
    fun `builds a wifi_connect node carrying ssid and optional password`() {
        val open = builder.build(
            ClassifiedIntent(Domain.CONNECTIVITY, "wifi_connect", mapOf("ssid" to "HomeWiFi"), "Connect to wifi HomeWiFi"),
        )
        requireNotNull(open)
        val openNode = open.nodes.single()
        assertEquals(ToolNames.WIFI_CONNECT, openNode.toolName)
        assertEquals("HomeWiFi", openNode.params["ssid"])
        assertEquals(null, openNode.params["password"])

        val secured = builder.build(
            ClassifiedIntent(
                Domain.CONNECTIVITY, "wifi_connect",
                mapOf("ssid" to "HomeWiFi", "password" to "hunter2"),
                "Connect to wifi HomeWiFi with password hunter2",
            ),
        )
        requireNotNull(secured)
        val securedNode = secured.nodes.single()
        assertEquals("HomeWiFi", securedNode.params["ssid"])
        assertEquals("hunter2", securedNode.params["password"])
    }

    @Test
    fun `builds a single read_prescription node with no params`() {
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1.
        val graph = builder.build(ClassifiedIntent(Domain.CAMERA, "read_prescription", emptyMap(), "Scan my prescription"))
        requireNotNull(graph)
        val node = graph.nodes.single()
        assertEquals(ToolNames.READ_PRESCRIPTION, node.toolName)
        assertEquals(emptyMap(), node.params)
    }

    @Test
    fun `returns null for wifi_connect when ssid is missing`() {
        val graph = builder.build(ClassifiedIntent(Domain.CONNECTIVITY, "wifi_connect", emptyMap(), "Connect to wifi"))
        assertNull(graph)
    }

    @Test
    fun `returns null when required slots are missing`() {
        val graph = builder.build(ClassifiedIntent(Domain.TELEPHONY, "make_call", emptyMap(), "Call"))
        assertNull(graph)
    }

    @Test
    fun `returns null for unsupported domain-action pairs`() {
        val graph = builder.build(ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), "??"))
        assertNull(graph)
    }
}
