package com.agentos.core.classify

import com.agentos.core.model.Domain
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class RuleBasedIntentClassifierTest {

    private val classifier = RuleBasedIntentClassifier()

    @Test
    fun `classifies a call to a raw number`() = runTest {
        val intent = classifier.classify("Call 9876543210")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("make_call", intent.action)
        assertEquals("9876543210", intent.slots["target"])
    }

    @Test
    fun `classifies a call to a contact name the same way, resolved later`() = runTest {
        val intent = classifier.classify("Call Priya")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("make_call", intent.action)
        assertEquals("Priya", intent.slots["target"])
    }

    @Test
    fun `classifies a call with a dual-SIM clause, stripped from the target and normalized to a digit`() = runTest {
        val cases = mapOf(
            "Call Priya on SIM 2" to ("Priya" to "2"),
            "Call Priya using SIM 1" to ("Priya" to "1"),
            "Call Priya via sim two" to ("Priya" to "2"),
            "Call 9876543210 from my SIM one" to ("9876543210" to "1"),
        )
        for ((text, expected) in cases) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("make_call", intent.action, "for \"$text\"")
            assertEquals(expected.first, intent.slots["target"], "for \"$text\"")
            assertEquals(expected.second, intent.slots["sim"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies a plain call with no sim clause, sim slot absent`() = runTest {
        val intent = classifier.classify("Call Priya")
        assertEquals("Priya", intent.slots["target"])
        assertNull(intent.slots["sim"])
    }

    @Test
    fun `classifies mute_call and unmute_call, qualified phrasing only`() = runTest {
        for (text in listOf("Mute the call", "Mute myself", "Mute my mic", "Mute my microphone")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("mute_call", intent.action, "for \"$text\"")
        }
        val unmute = classifier.classify("Unmute the call")
        assertEquals(Domain.TELEPHONY, unmute.domain)
        assertEquals("unmute_call", unmute.action)
    }

    @Test
    fun `a bare 'mute' with no call qualifier still routes to set_media_volume, not mute_call`() = runTest {
        val intent = classifier.classify("Mute")
        assertEquals(Domain.MEDIA, intent.domain)
        assertEquals("set_media_volume", intent.action)
        assertEquals("0", intent.slots["level"])
    }

    @Test
    fun `classifies speakerphone_on and speakerphone_off, several phrasings`() = runTest {
        for (text in listOf("Turn on speakerphone", "Enable speakerphone", "Put it on speaker", "Speaker on")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("speakerphone_on", intent.action, "for \"$text\"")
        }
        for (text in listOf("Turn off speakerphone", "Disable speakerphone", "Take it off speaker", "Speaker off")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("speakerphone_off", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `classifies hold_call and resume_call, several phrasings`() = runTest {
        for (text in listOf("Put the call on hold", "Place the call on hold", "Hold the call")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("hold_call", intent.action, "for \"$text\"")
        }
        for (text in listOf("Take the call off hold", "Bring the call off hold", "Resume the call", "Unhold the call")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("resume_call", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `a bare 'resume' with no call qualifier still routes to resume_media, not resume_call`() = runTest {
        val intent = classifier.classify("Resume")
        assertEquals(Domain.MEDIA, intent.domain)
        assertEquals("resume_media", intent.action)
    }

    @Test
    fun `classifies merge_calls, several phrasings`() = runTest {
        for (text in listOf("Merge the calls", "Merge calls", "Conference the calls in", "Combine the calls")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("merge_calls", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `classifies send_dtmf, digits captured across phrasings`() = runTest {
        val cases = mapOf(
            "Send the tones 1234" to "1234",
            "Send dtmf 1234#" to "1234#",
            "Press 5" to "5",
            "Dial 9876 on the call" to "9876",
        )
        cases.forEach { (text, digits) ->
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("send_dtmf", intent.action, "for \"$text\"")
            assertEquals(digits, intent.slots["digits"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies silence_unknown_callers and stop_silencing_unknown_callers, several phrasings`() = runTest {
        for (text in listOf("Silence unknown callers", "Silence calls from unknown numbers", "Turn on unknown caller silencing")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("silence_unknown_callers", intent.action, "for \"$text\"")
        }
        for (text in listOf("Stop silencing unknown callers", "Turn off unknown caller silencing", "Let unknown callers through")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("stop_silencing_unknown_callers", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `classifies a compound call-and-save instruction, not swallowed by plain make_call`() = runTest {
        val intent = classifier.classify("""Call the number 9876501234 and add to Contact as "Ilan Jio Number"""")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("make_call_and_save_contact", intent.action)
        assertEquals("9876501234", intent.slots["target"])
        assertEquals("Ilan Jio Number", intent.slots["contactName"])
    }

    @Test
    fun `classifies a compound call-and-save instruction without quotes or 'the number'`() = runTest {
        val intent = classifier.classify("Call 9876543210 and save as Priya")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("make_call_and_save_contact", intent.action)
        assertEquals("9876543210", intent.slots["target"])
        assertEquals("Priya", intent.slots["contactName"])
    }

    @Test
    fun `classifies standalone save_contact, distinct from the compound call rule`() = runTest {
        val intent = classifier.classify("Save 9876543210 as Priya")
        assertEquals(Domain.CONTACTS, intent.domain)
        assertEquals("save_contact", intent.action)
        assertEquals("9876543210", intent.slots["number"])
        assertEquals("Priya", intent.slots["name"])
    }

    @Test
    fun `classifies a caller id lookup, not swallowed by make_call's 'call' keyword`() = runTest {
        val intent = classifier.classify("Who is calling from 9876543210")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("caller_id_lookup", intent.action)
        assertEquals("9876543210", intent.slots["number"])
    }

    @Test
    fun `classifies a caller id lookup phrased as 'check caller id for'`() = runTest {
        val intent = classifier.classify("Check caller id for +919876501234")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("caller_id_lookup", intent.action)
        assertEquals("+919876501234", intent.slots["number"])
    }

    @Test
    fun `classifies blocking a number`() = runTest {
        val intent = classifier.classify("Block 9876543210")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("block_number", intent.action)
        assertEquals("9876543210", intent.slots["number"])
    }

    @Test
    fun `classifies blocking a number phrased with 'the number' and 'as spam'`() = runTest {
        val intent = classifier.classify("Block the number 9876543210 as spam")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("block_number", intent.action)
        assertEquals("9876543210", intent.slots["number"])
    }

    @Test
    fun `classifies the block-and-delete-thread compound, not swallowed by plain block_number`() = runTest {
        val intent = classifier.classify("Block Priya and delete our message thread")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("block_and_delete_thread", intent.action)
        assertEquals("Priya", intent.slots["target"])
    }

    @Test
    fun `classifies answering a ringing call, in several phrasings`() = runTest {
        for (text in listOf("Answer the call", "answer call", "Pick up the call", "Take the call")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain)
            assertEquals("answer_call", intent.action)
        }
    }

    @Test
    fun `classifies rejecting a ringing call, in several phrasings`() = runTest {
        for (text in listOf("Reject the call", "Decline the call", "Hang up", "hang up the call")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain)
            assertEquals("reject_call", intent.action)
        }
    }

    @Test
    fun `classifies declining a call with a text message`() = runTest {
        val intent = classifier.classify("Decline the call and text them saying I'm in a meeting")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("decline_call_with_message", intent.action)
        assertEquals("I'm in a meeting", intent.slots["message"])
    }

    @Test
    fun `classifies declining a call with a message, without 'them' or 'saying'`() = runTest {
        val intent = classifier.classify("Reject the call and text I'll call you back")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("decline_call_with_message", intent.action)
        assertEquals("I'll call you back", intent.slots["message"])
    }

    @Test
    fun `plain 'decline the call' without 'and text' still classifies as reject_call, not the compound rule`() = runTest {
        val intent = classifier.classify("Decline the call")
        assertEquals(Domain.TELEPHONY, intent.domain)
        assertEquals("reject_call", intent.action)
    }

    @Test
    fun `classifies call-log queries, filter slot varies by phrasing`() = runTest {
        val cases = mapOf(
            "Who called me" to "last",
            "Who called last" to "last",
            "Any missed calls" to "missed",
            "Did I miss any calls" to "missed",
            "Show my missed calls" to "missed",
            "Call log" to "all",
            "Check my call history" to "all",
            "Recent calls" to "all",
        )
        cases.forEach { (text, filter) ->
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("call_log_query", intent.action, "for \"$text\"")
            assertEquals(filter, intent.slots["filter"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies callback requests, not swallowed by plain make_call`() = runTest {
        for (text in listOf("Call them back", "Call him back", "Call her back", "Return the call", "Return that call", "Call back")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("callback_last_call", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `classifies message-log queries, filter slot varies by phrasing`() = runTest {
        val cases = mapOf(
            "Any new texts" to "unread",
            "Did I get any new messages" to "unread",
            "Who texted me" to "last",
            "Read my last message" to "last",
            "What's my last text" to "last",
            "Read my messages" to "all",
            "Show my texts" to "all",
            "Message log" to "all",
            "Text history" to "all",
            "Recent messages" to "all",
        )
        cases.forEach { (text, filter) ->
            val intent = classifier.classify(text)
            assertEquals(Domain.MESSAGING, intent.domain, "for \"$text\"")
            assertEquals("message_log_query", intent.action, "for \"$text\"")
            assertEquals(filter, intent.slots["filter"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies a conversation query, not swallowed by message_log_query`() = runTest {
        for (text in listOf("Show me my conversation with Priya", "Read my conversation with Priya", "show my full conversation with Priya")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.MESSAGING, intent.domain, "for \"$text\"")
            assertEquals("conversation_query", intent.action, "for \"$text\"")
            assertEquals("Priya", intent.slots["target"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies deleting a message thread, not swallowed by the block-and-delete compound`() = runTest {
        for (text in listOf("Delete my message thread with Priya", "Delete our thread with Priya", "Delete messages with Priya")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.MESSAGING, intent.domain, "for \"$text\"")
            assertEquals("delete_message_thread", intent.action, "for \"$text\"")
            assertEquals("Priya", intent.slots["target"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies reply requests, not swallowed by send_sms`() = runTest {
        val cases = mapOf(
            "Reply saying I'm on my way" to "I'm on my way",
            "Reply to that saying sure" to "sure",
            "Reply to it saying okay" to "okay",
            "Reply to the last text saying I'll be there" to "I'll be there",
            "Reply with sounds good" to "sounds good",
        )
        cases.forEach { (text, message) ->
            val intent = classifier.classify(text)
            assertEquals(Domain.MESSAGING, intent.domain, "for \"$text\"")
            assertEquals("reply_to_last_message", intent.action, "for \"$text\"")
            assertEquals(message, intent.slots["message"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies the read-message-and-call-back cross-service compound, not swallowed by message_log_query`() = runTest {
        val intent = classifier.classify("Read my last message from Priya and call her back")
        assertEquals(Domain.MESSAGING, intent.domain)
        assertEquals("read_message_and_call_back", intent.action)
        assertEquals("Priya", intent.slots["target"])
    }

    @Test
    fun `classifies the who-called-and-texted cross-service compound, not swallowed by call_log_query`() = runTest {
        for (text in listOf("Who called me and did they text too?", "Who called me and did they text?")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.TELEPHONY, intent.domain, "for \"$text\"")
            assertEquals("who_called_and_texted", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `bare 'answer' or 'pick up' without a call-phone reference stays unclassified`() = runTest {
        // Deliberately conservative — see the classifier's own kdoc on this rule.
        assertEquals(Domain.UNKNOWN, classifier.classify("Answer this question for me").domain)
        assertEquals(Domain.UNKNOWN, classifier.classify("Pick up your socks").domain)
    }

    @Test
    fun `classifies a message to a raw number with recipient and body`() = runTest {
        val intent = classifier.classify("Text 9876543210 saying I'm running late")
        assertEquals(Domain.MESSAGING, intent.domain)
        assertEquals("send_sms", intent.action)
        assertEquals("9876543210", intent.slots["target"])
        assertEquals("I'm running late", intent.slots["message"])
    }

    @Test
    fun `classifies the text-and-schedule-a-call compound, not swallowed by plain send_sms`() = runTest {
        // AGENTOS_FEATURE_BACKLOG.md's own named compound demo.
        val intent = classifier.classify("Text Priya saying I'm on my way and call her in 10 minutes")
        assertEquals(Domain.MESSAGING, intent.domain)
        assertEquals("send_sms_and_schedule_call", intent.action)
        assertEquals("Priya", intent.slots["target"])
        assertEquals("I'm on my way", intent.slots["message"])
        assertEquals("10", intent.slots["delayMinutes"])
    }

    @Test
    fun `normalizes hours to minutes in the text-and-schedule-a-call compound`() = runTest {
        val intent = classifier.classify("Text Priya saying I'm on my way and call her in 2 hours")
        assertEquals("send_sms_and_schedule_call", intent.action)
        assertEquals("120", intent.slots["delayMinutes"])
    }

    @Test
    fun `classifies the text-and-schedule-a-call compound with the 'send a message to X' phrasing`() = runTest {
        val intent = classifier.classify("Send a message to Priya saying I'm on my way and call him back in 5 mins")
        assertEquals(Domain.MESSAGING, intent.domain)
        assertEquals("send_sms_and_schedule_call", intent.action)
        assertEquals("Priya", intent.slots["target"])
        assertEquals("I'm on my way", intent.slots["message"])
        assertEquals("5", intent.slots["delayMinutes"])
    }

    @Test
    fun `classifies a message to a contact name the same way, resolved later`() = runTest {
        // Same "target" slot as make_call — see ResolveContactTool, which both task graphs
        // chain into now (2026-08-21: send_sms previously had no resolution step at all).
        val intent = classifier.classify("Text Priya saying I'm running late")
        assertEquals(Domain.MESSAGING, intent.domain)
        assertEquals("send_sms", intent.action)
        assertEquals("Priya", intent.slots["target"])
        assertEquals("I'm running late", intent.slots["message"])
    }

    @Test
    fun `classifies a multi-recipient message, target slot carries the whole raw phrase for the builder to split`() = runTest {
        // Group send (2026-09-01) needed no classifier change at all — the existing rule's
        // non-greedy target capture already stops at "saying", regardless of how many names are
        // in between. RuleBasedTaskGraphBuilder's own parseRecipients does the splitting.
        val intent = classifier.classify("Text Priya and Rahul saying Running 10 min late")
        assertEquals(Domain.MESSAGING, intent.domain)
        assertEquals("send_sms", intent.action)
        assertEquals("Priya and Rahul", intent.slots["target"])
        assertEquals("Running 10 min late", intent.slots["message"])
    }

    @Test
    fun `classifies the send-location cross-service compound, target only, no message slot`() = runTest {
        for (text in listOf("Text Priya my location", "Send Priya my location", "Share my location with Priya", "Send my location to Priya")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.MESSAGING, intent.domain, "for \"$text\"")
            assertEquals("send_location", intent.action, "for \"$text\"")
            assertEquals("Priya", intent.slots["target"], "for \"$text\"")
            assertEquals(null, intent.slots["message"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies setting an alarm, normalizing 12-hour time to 24-hour`() = runTest {
        val intent = classifier.classify("Set an alarm for 7 AM")
        assertEquals(Domain.CLOCK, intent.domain)
        assertEquals("set_alarm", intent.action)
        assertEquals("7", intent.slots["hour"])
        assertEquals("0", intent.slots["minute"])
    }

    @Test
    fun `classifies a pm alarm time correctly`() = runTest {
        val intent = classifier.classify("Set an alarm for 7:30 PM")
        assertEquals("19", intent.slots["hour"])
        assertEquals("30", intent.slots["minute"])
    }

    @Test
    fun `classifies a set_alarm message clause both trailing phrasings`() = runTest {
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 5.
        val saying = classifier.classify("Set an alarm for 7 AM saying good morning")
        assertEquals("7", saying.slots["hour"])
        assertEquals("good morning", saying.slots["message"])

        val withMessage = classifier.classify("Set an alarm for 7:30 PM with the message take your pills")
        assertEquals("19", withMessage.slots["hour"])
        assertEquals("30", withMessage.slots["minute"])
        assertEquals("take your pills", withMessage.slots["message"])
    }

    @Test
    fun `a plain set_alarm with no message clause leaves the slot absent`() = runTest {
        val intent = classifier.classify("Set an alarm for 7 AM")
        assertEquals(null, intent.slots["message"])
    }

    @Test
    fun `classifies cancelling an alarm`() = runTest {
        val intent = classifier.classify("Cancel my alarm")
        assertEquals(Domain.CLOCK, intent.domain)
        assertEquals("cancel_alarm", intent.action)
    }

    @Test
    fun `classifies setting a timer, normalizing every unit to seconds`() = runTest {
        val cases = mapOf(
            "Set a timer for 10 minutes" to "600",
            "Set a timer for 90 seconds" to "90",
            "Set a timer for 1 hour" to "3600",
            "Set timer for 5 mins" to "300",
        )
        cases.forEach { (text, seconds) ->
            val intent = classifier.classify(text)
            assertEquals(Domain.CLOCK, intent.domain, "for \"$text\"")
            assertEquals("set_timer", intent.action, "for \"$text\"")
            assertEquals(seconds, intent.slots["seconds"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies a next-alarm query, in several phrasings`() = runTest {
        for (text in listOf("What alarms do I have", "Do I have any alarms", "When's my next alarm", "What's my next alarm")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.CLOCK, intent.domain, "for \"$text\"")
            assertEquals("next_alarm_query", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `classifies reading contacts`() = runTest {
        val intent = classifier.classify("Find Priya in my contacts")
        assertEquals(Domain.CONTACTS, intent.domain)
        assertEquals("read_contacts", intent.action)
        assertEquals("Priya", intent.slots["query"])
    }

    @Test
    fun `classifies a bare 'list my contacts' as read_contacts with a blank query`() = runTest {
        for (text in listOf("List my contacts", "Show my contacts", "Who's in my contacts")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.CONTACTS, intent.domain, "for \"$text\"")
            assertEquals("read_contacts", intent.action, "for \"$text\"")
            assertEquals("", intent.slots["query"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies deleting a contact`() = runTest {
        for (text in listOf("Delete Priya from my contacts", "Remove Priya from contacts")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.CONTACTS, intent.domain, "for \"$text\"")
            assertEquals("delete_contact", intent.action, "for \"$text\"")
            assertEquals("Priya", intent.slots["target"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies updating a contact's number`() = runTest {
        val intent = classifier.classify("Update Priya's number to 9876543210")
        assertEquals(Domain.CONTACTS, intent.domain)
        assertEquals("update_contact", intent.action)
        assertEquals("Priya", intent.slots["target"])
        assertEquals("9876543210", intent.slots["newNumber"])
        assertNull(intent.slots["newName"])
    }

    @Test
    fun `classifies renaming a contact`() = runTest {
        val intent = classifier.classify("Rename Priya to Priya Menon in my contacts")
        assertEquals(Domain.CONTACTS, intent.domain)
        assertEquals("update_contact", intent.action)
        assertEquals("Priya", intent.slots["target"])
        assertEquals("Priya Menon", intent.slots["newName"])
        assertNull(intent.slots["newNumber"])
    }

    @Test
    fun `classifies reading the calendar`() = runTest {
        val intent = classifier.classify("What's on my calendar")
        assertEquals(Domain.CALENDAR, intent.domain)
        assertEquals("calendar_read", intent.action)
    }

    @Test
    fun `classifies writing to the calendar`() = runTest {
        val intent = classifier.classify("Add Dentist appointment to my calendar")
        assertEquals(Domain.CALENDAR, intent.domain)
        assertEquals("calendar_write", intent.action)
        assertEquals("Dentist appointment", intent.slots["title"])
        assertEquals("", intent.slots["when"])
    }

    @Test
    fun `classifies writing to the calendar with a trailing date-time clause`() = runTest {
        val intent = classifier.classify("Add Dentist appointment to my calendar tomorrow at 3pm")
        assertEquals(Domain.CALENDAR, intent.domain)
        assertEquals("calendar_write", intent.action)
        assertEquals("Dentist appointment", intent.slots["title"])
        assertEquals("tomorrow at 3pm", intent.slots["when"])
    }

    @Test
    fun `classifies writing to the calendar with the date-time clause embedded before 'to my calendar'`() = runTest {
        val intent = classifier.classify("Add Dentist appointment tomorrow at 3pm to my calendar")
        assertEquals(Domain.CALENDAR, intent.domain)
        assertEquals("calendar_write", intent.action)
        assertEquals("Dentist appointment tomorrow at 3pm", intent.slots["title"])
        assertEquals("", intent.slots["when"])
    }

    @Test
    fun `classifies a location request`() = runTest {
        val intent = classifier.classify("Where am I")
        assertEquals(Domain.LOCATION, intent.domain)
        assertEquals("get_location", intent.action)
    }

    @Test
    fun `classifies open_navigation, several phrasings`() = runTest {
        val cases = listOf(
            "Navigate to the gym",
            "Directions to the gym",
            "Direction to the gym",
            "How do I get to the gym",
        )
        for (text in cases) {
            val intent = classifier.classify(text)
            assertEquals(Domain.LOCATION, intent.domain, "for \"$text\"")
            assertEquals("open_navigation", intent.action, "for \"$text\"")
            assertEquals("the gym", intent.slots["target"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies traffic_insights, several phrasings`() = runTest {
        val cases = mapOf(
            "How's the traffic to the office" to "the office",
            "how is the traffic like towards MG Road" to "MG Road",
            "what's the traffic to the airport right now" to "the airport",
            "best time to leave for the office" to "the office",
            "When should I leave for the airport today?" to "the airport",
            "fastest route to Koramangala" to "Koramangala",
            "is there a faster way to the gym" to "the gym",
            "how long will it take to get to Indiranagar" to "Indiranagar",
        )
        for ((text, target) in cases) {
            val intent = classifier.classify(text)
            assertEquals(Domain.LOCATION, intent.domain, "for \"$text\"")
            assertEquals("traffic_insights", intent.action, "for \"$text\"")
            assertEquals(target, intent.slots["target"], "for \"$text\"")
        }
        val deadline = classifier.classify("When should I leave for the airport to reach by 6:30 pm")
        assertEquals("traffic_insights", deadline.action)
        assertEquals("the airport", deadline.slots["target"])
        assertEquals("6:30 pm", deadline.slots["by"])
        // Plain navigation stays navigation.
        assertEquals("open_navigation", classifier.classify("Navigate to the office").action)
    }

    @Test
    fun `classifies save_named_place, several phrasings`() = runTest {
        val cases = listOf(
            "Save this place as the gym",
            "Name this place the gym",
            "Call this place the gym",
        )
        for (text in cases) {
            val intent = classifier.classify(text)
            assertEquals(Domain.LOCATION, intent.domain, "for \"$text\"")
            assertEquals("save_named_place", intent.action, "for \"$text\"")
            assertEquals("the gym", intent.slots["label"], "for \"$text\"")
        }
    }

    @Test
    fun `save_named_place's own verbs don't shadow plain make_call or contact-save`() = runTest {
        val call = classifier.classify("Call Priya")
        assertEquals(Domain.TELEPHONY, call.domain)
        assertEquals("make_call", call.action)

        val saveContact = classifier.classify("Save this number as Priya")
        assertEquals(Domain.CONTACTS, saveContact.domain)
    }

    @Test
    fun `classifies reading notifications`() = runTest {
        val intent = classifier.classify("Read my notifications")
        assertEquals(Domain.NOTIFICATIONS, intent.domain)
        assertEquals("read_notifications", intent.action)
    }

    @Test
    fun `classifies a camera OCR scan`() = runTest {
        val intent = classifier.classify("Scan this text")
        assertEquals(Domain.CAMERA, intent.domain)
        assertEquals("camera_ocr", intent.action)
    }

    @Test
    fun `classifies reading a prescription, distinct from a plain camera OCR scan`() = runTest {
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1.
        for (phrase in listOf("Scan my prescription", "Read this prescription", "Photograph my prescription")) {
            val intent = classifier.classify(phrase)
            assertEquals(Domain.CAMERA, intent.domain, phrase)
            assertEquals("read_prescription", intent.action, phrase)
        }
    }

    @Test
    fun `a bare play request with no archive wording routes to play_archive_media`() = runTest {
        // play_media (Spotify/Jamendo picker) removed 2026-08-24 — only archive.org is a
        // reachable playback provider now, so requiring the word "archive" to disambiguate
        // between providers no longer serves any purpose. Real hardware gap found the same
        // day verifying intent classification: bare "play X" fell through to the small
        // on-device LLM fallback, which hallucinated CAMERA/camera_ocr for "play ilayaraja
        // songs" — see AGENTOS_FEATURE_BACKLOG.md. Routed deterministically here instead.
        val intent = classifier.classify("Play Dangerous by Michael Jackson")
        assertEquals(Domain.MEDIA, intent.domain)
        assertEquals("play_archive_media", intent.action)
        assertEquals("Dangerous", intent.slots["category"])
        assertEquals("Michael Jackson", intent.slots["composer"])
        assertEquals("music", intent.slots["mediaType"])
    }

    @Test
    fun `a bare watch request with no archive wording routes to play_archive_media as video`() = runTest {
        val intent = classifier.classify("Watch some classic cartoons")
        assertEquals(Domain.MEDIA, intent.domain)
        assertEquals("play_archive_media", intent.action)
        assertEquals("classic cartoons", intent.slots["category"])
        assertEquals("video", intent.slots["mediaType"])
    }

    @Test
    fun `a bare play-X-video request with no archive wording routes to play_archive_media as video`() = runTest {
        val intent = classifier.classify("Play a nature video")
        assertEquals(Domain.MEDIA, intent.domain)
        assertEquals("play_archive_media", intent.action)
        assertEquals("nature", intent.slots["category"])
        assertEquals("video", intent.slots["mediaType"])
    }

    @Test
    fun `classifies archive-org music requests, defaulting mediaType to music`() = runTest {
        for (text in listOf("Play jazz from the archive", "Play jazz music from archive.org", "Play some jazz from the archive")) {
            val intent = classifier.classify(text)
            assertEquals(Domain.MEDIA, intent.domain, "for \"$text\"")
            assertEquals("play_archive_media", intent.action, "for \"$text\"")
            assertEquals("jazz", intent.slots["category"], "for \"$text\"")
            assertEquals("music", intent.slots["mediaType"], "for \"$text\"")
        }
    }

    @Test
    fun `classifies archive-org video requests, not swallowed by the music rule`() = runTest {
        val watch = classifier.classify("Watch a documentary from the archive")
        assertEquals(Domain.MEDIA, watch.domain)
        assertEquals("play_archive_media", watch.action)
        assertEquals("documentary", watch.slots["category"])
        assertEquals("video", watch.slots["mediaType"])

        val playVideo = classifier.classify("Play a nature video from archive.org")
        assertEquals("play_archive_media", playVideo.action)
        assertEquals("nature", playVideo.slots["category"])
        assertEquals("video", playVideo.slots["mediaType"])
    }

    @Test
    fun `classifies archive-org requests carrying language, composer, and format facets`() = runTest {
        val flac = classifier.classify("Play tamil music composed by Ilaiyaraja in FLAC format from the archive")
        assertEquals("play_archive_media", flac.action)
        assertEquals("tamil", flac.slots["language"])
        assertEquals("Ilaiyaraja", flac.slots["composer"])
        assertEquals("flac", flac.slots["format"])
        assertEquals(null, flac.slots["category"])

        val composerOnly = classifier.classify("Play Tamil music composed by A R Rahman from the archive")
        assertEquals("play_archive_media", composerOnly.action)
        assertEquals("tamil", composerOnly.slots["language"])
        assertEquals("A R Rahman", composerOnly.slots["composer"])
        assertEquals(null, composerOnly.slots["format"])
    }

    @Test
    fun `classifies an archive genre listing request`() = runTest {
        val intent = classifier.classify("Tell me what genre of the music is available in Tamil")
        assertEquals(Domain.MEDIA, intent.domain)
        assertEquals("archive_genre_query", intent.action)
        assertEquals("tamil", intent.slots["language"])
    }

    @Test
    fun `classifies media transport controls`() = runTest {
        val cases = mapOf(
            "Pause" to "pause_media",
            "Pause the music" to "pause_media",
            "Resume" to "resume_media",
            "Unpause" to "resume_media",
            "Continue" to "resume_media",
            "Stop" to "stop_media",
            "Stop the video" to "stop_media",
            "Skip" to "skip_media",
            "Skip this song" to "skip_media",
            "Next track" to "skip_media",
        )
        cases.forEach { (text, action) ->
            val intent = classifier.classify(text)
            assertEquals(Domain.MEDIA, intent.domain, "for \"$text\"")
            assertEquals(action, intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `classifies volume commands, absolute and relative`() = runTest {
        val setTo = classifier.classify("Set the volume to 7")
        assertEquals("set_media_volume", setTo.action)
        assertEquals("7", setTo.slots["level"])
        assertNull(setTo.slots["direction"])

        val mute = classifier.classify("Mute")
        assertEquals("set_media_volume", mute.action)
        assertEquals("0", mute.slots["level"])

        val up = classifier.classify("Volume up")
        assertEquals("set_media_volume", up.action)
        assertEquals("up", up.slots["direction"])
        assertNull(up.slots["level"])

        val down = classifier.classify("Turn the volume down")
        assertEquals("set_media_volume", down.action)
        assertEquals("down", down.slots["direction"])
    }

    @Test
    fun `a bare 'next' without a media noun stays unclassified as skip_media, so next_alarm_query isn't shadowed`() = runTest {
        // Regression guard: next_alarm_query's own rule is earlier in the list and still
        // wins for this phrase, but skip_media's "next" alternative is deliberately narrow
        // (requires song/track/video) specifically so it could never shadow it even if the
        // list were reordered.
        val intent = classifier.classify("What's my next alarm")
        assertEquals(Domain.CLOCK, intent.domain)
        assertEquals("next_alarm_query", intent.action)
    }

    @Test
    fun `classifies a memory_search request`() = runTest {
        val intent = classifier.classify("What did I say about the dentist appointment?")
        assertEquals(Domain.MEMORY, intent.domain)
        assertEquals("memory_search", intent.action)
        assertEquals("the dentist appointment", intent.slots["query"])
    }

    @Test
    fun `classifies device_status_query phrasings`() = runTest {
        val cases = listOf(
            "What's my battery level",
            "How much battery do I have",
            "Is my phone in my pocket",
            "Am I online",
            "Check network status",
            "What's my phone status",
        )
        cases.forEach { text ->
            val intent = classifier.classify(text)
            assertEquals(Domain.DEVICE, intent.domain, "for \"$text\"")
            assertEquals("device_status_query", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `classifies bluetooth_on and bluetooth_off, order-independent phrasing`() = runTest {
        val onCases = listOf("Turn on bluetooth", "Turn bluetooth on", "Enable bluetooth")
        onCases.forEach { text ->
            val intent = classifier.classify(text)
            assertEquals(Domain.CONNECTIVITY, intent.domain, "for \"$text\"")
            assertEquals("bluetooth_on", intent.action, "for \"$text\"")
        }
        val offCases = listOf("Turn off bluetooth", "Turn bluetooth off", "Disable bluetooth")
        offCases.forEach { text ->
            val intent = classifier.classify(text)
            assertEquals(Domain.CONNECTIVITY, intent.domain, "for \"$text\"")
            assertEquals("bluetooth_off", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `classifies bluetooth_status_query phrasings, never colliding with on-off`() = runTest {
        val cases = listOf(
            "Is bluetooth on",
            "Bluetooth status",
            "Bluetooth devices",
            "What's paired to my bluetooth",
            "What's connected via bluetooth",
            "Paired bluetooth devices",
        )
        cases.forEach { text ->
            val intent = classifier.classify(text)
            assertEquals(Domain.CONNECTIVITY, intent.domain, "for \"$text\"")
            assertEquals("bluetooth_status_query", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `classifies wifi_on and wifi_off, order-independent phrasing`() = runTest {
        val onCases = listOf("Turn on wifi", "Turn wifi on", "Enable wifi")
        onCases.forEach { text ->
            val intent = classifier.classify(text)
            assertEquals(Domain.CONNECTIVITY, intent.domain, "for \"$text\"")
            assertEquals("wifi_on", intent.action, "for \"$text\"")
        }
        val offCases = listOf("Turn off wifi", "Turn wifi off", "Disable wifi")
        offCases.forEach { text ->
            val intent = classifier.classify(text)
            assertEquals(Domain.CONNECTIVITY, intent.domain, "for \"$text\"")
            assertEquals("wifi_off", intent.action, "for \"$text\"")
        }
    }

    @Test
    fun `classifies wifi_status_query phrasings, never colliding with device_status_query`() = runTest {
        val cases = listOf(
            "Is wifi on",
            "WiFi status",
            "WiFi signal",
            "Am I connected to wifi",
            "Am I on wifi",
            "What wifi am I connected to",
            "What network am I on",
        )
        cases.forEach { text ->
            val intent = classifier.classify(text)
            assertEquals(Domain.CONNECTIVITY, intent.domain, "for \"$text\"")
            assertEquals("wifi_status_query", intent.action, "for \"$text\"")
        }
        // Regression guard: the "am i connected" collision that's why wifi/bluetooth's on/off/
        // status rules are ordered before device_status_query in the rule list — its own bare
        // phrasing (naming neither wifi nor bluetooth) must still route correctly.
        val deviceStatus = classifier.classify("Am I connected")
        assertEquals(Domain.DEVICE, deviceStatus.domain)
        assertEquals("device_status_query", deviceStatus.action)
    }

    @Test
    fun `classifies wifi_connect with and without a password`() = runTest {
        val open = classifier.classify("Connect to wifi HomeWiFi")
        assertEquals(Domain.CONNECTIVITY, open.domain)
        assertEquals("wifi_connect", open.action)
        assertEquals("HomeWiFi", open.slots["ssid"])
        assertNull(open.slots["password"])

        val withPassword = classifier.classify("Connect to wifi HomeWiFi with password hunter2")
        assertEquals(Domain.CONNECTIVITY, withPassword.domain)
        assertEquals("wifi_connect", withPassword.action)
        assertEquals("HomeWiFi", withPassword.slots["ssid"])
        assertEquals("hunter2", withPassword.slots["password"])

        val usingVariant = classifier.classify("Connect to the wifi network Office5G using password s3cret")
        assertEquals("wifi_connect", usingVariant.action)
        assertEquals("Office5G", usingVariant.slots["ssid"])
        assertEquals("s3cret", usingVariant.slots["password"])
    }

    @Test
    fun `requests with no real executor are logged as unsupported, not guessed`() = runTest {
        // "Take a photo" used to be the example here; it routes to open_camera since
        // AGENTOS_CAMERA_PLAN.md (see CameraIntentClassifierTest). Since AGENTOS_WEB_AND_ANSWERS_PLAN.md
        // Part B a request nothing can do is an honest unsupported_request (logged), never an action.
        val intent = classifier.classify("Book me a cab to the airport")
        assertEquals(Domain.ASSISTANT, intent.domain)
        assertEquals("unsupported_request", intent.action)
        assertNull(intent.slots["setting"])
    }

    @Test
    fun `unmatched text classifies as unknown`() = runTest {
        val intent = classifier.classify("How stressed am I right now?")
        assertEquals(Domain.UNKNOWN, intent.domain)
    }

    @Test
    fun `call as a noun is not a request to dial`() = runTest {
        // 2026-11-20: "I had a call with Priya" dialled "with Priya".
        for (text in listOf("I had a call with Priya", "I had a call", "my call with the bank went well", "the call dropped",
            "that call took ages", "I got a video call from mom", "the missed call from Rahul", "the call was with Priya")) {
            assertNotEquals("make_call", classifier.classify(text).action, text)
        }
    }

    @Test
    fun `call as a command still dials`() = runTest {
        for ((text, target) in listOf("Call Priya" to "Priya", "please call mom" to "mom", "can you call 9876543210" to "9876543210",
            "dial 100" to "100", "ring Rahul" to "Rahul", "Call Priya on SIM 2" to "Priya")) {
            val intent = classifier.classify(text)
            assertEquals("make_call", intent.action, text)
            assertEquals(target, intent.slots["target"], text)
        }
    }

    @Test
    fun `call target stops at the first linking word`() = runTest {
        // 2026-11-20: "call Priya and tell her I'm late" dialled "Priya and tell her I'm late".
        for ((text, target) in listOf(
            "call Priya and tell her I'm late" to "Priya",
            "Call Priya to tell her I'm running late" to "Priya",
            "call mom, she's waiting" to "mom",
            "call Rahul now" to "Rahul",
            "call 9876543210 please" to "9876543210",
            "call Priya because the meeting moved" to "Priya",
        )) {
            val intent = classifier.classify(text)
            assertEquals("make_call", intent.action, text)
            assertEquals(target, intent.slots["target"], text)
        }
        val sim = classifier.classify("call Priya on SIM 2 and tell her I'm late")
        assertEquals("Priya", sim.slots["target"])
        assertEquals("2", sim.slots["sim"])
    }
}

