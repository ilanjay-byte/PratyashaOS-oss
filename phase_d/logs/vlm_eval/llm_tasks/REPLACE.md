# Can Qwen2-VL-2B replace the app's text LLMs on the F34?

Same llama.cpp b9995 llama-server build on the phone (dotprod, 4 threads) for every model; each model's exact app prompt template, grammar and token limit; no prompt caching. Classification test set: 50 utterances written for this test (40 in-scope covering all 20 actions twice, 10 out-of-scope). In-sample to nobody — but small, and one author.

## Intent classification (the LLM tiers only; the rule-based tier that runs first is out of scope)

| Classifier | In-scope domain+action (40) | Key slot right (of in-scope with a slot) | Out-of-scope → UNKNOWN (10) | Overall (50) | Median latency | p90 latency |
|---|---|---|---|---|---|---|
| Gemma 3 270M | 7/40 | 1/23 | 0/10 | 7/50 | 5.7 s | 5.8 s |
| Qwen3-0.6B | 34/40 | 20/23 | 2/10 | 36/50 | 24.6 s | 26.1 s |
| Production today: Gemma → Qwen3 if confidence < 0.6 | 7/40 | 1/23 | 0/10 | 7/50 | 5.7 s | 5.8 s |
| Qwen2-VL-2B (text) | 35/40 | 18/23 | 1/10 | 36/50 | 37.0 s | 39.8 s |

Production path escalated 0/50 utterances to Qwen3 (Gemma confidence < 0.6).

**Production today: Gemma → Qwen3 if confidence < 0.6 — wrong:** `send a message to Priya saying I'll be home by eight` → TELEPHONY/make_call; `tell Ravi on sms that the meeting is cancelled` → TELEPHONY/make_call; `set an alarm for 6:30 in the morning` → TELEPHONY/make_call; `alarm at 22:15 please` → TELEPHONY/make_call; `turn off my alarm` → TELEPHONY/make_call; `cancel the alarm i set` → CALENDAR/calendar_read; `what is Anand's phone number` → TELEPHONY/make_call; `look up Meena in my contacts` → TELEPHONY/make_call; `do i have any meetings tomorrow` → TELEPHONY/make_call; `add dentist appointment to my calendar` → TELEPHONY/make_call; `create a calendar event called team lunch` → CALENDAR/calendar_read; `where exactly am i` → TELEPHONY/make_call; `what is my current location` → TELEPHONY/make_call; `read out my notifications` → CAMERA/camera_ocr; `any new notifications` → TELEPHONY/make_call; `clear all my notifications` → CAMERA/camera_ocr; `dismiss every notification` → TELEPHONY/make_call; `what camera modes does this phone support` → CAMERA/camera_ocr; `what can my camera do` → CAMERA/camera_ocr; `watch sports on IPTV` → TELEPHONY/make_call; `put on live TV news in hindi` → TELEPHONY/make_call; `play some classical music` → TELEPHONY/make_call; `play tamil songs` → TELEPHONY/make_call; `what genres are available in hindi` → TELEPHONY/make_call; `which music genres do you have for malayalam` → TELEPHONY/make_call; `what did i say about the car service last week` → TELEPHONY/make_call; `remind me what we discussed about the trip` → TELEPHONY/make_call; `how many steps have i walked today` → TELEPHONY/make_call; `am i walking or sitting right now` → TELEPHONY/make_call; `message Arjun hello` → TELEPHONY/make_call; `wake me at 5` → TELEPHONY/make_call; `play cartoons video` → CAMERA/camera_ocr; `listen to radio on IPTV from india` → TELEPHONY/make_call; `tell me a joke` → TELEPHONY/make_call; `what's the capital of france` → TELEPHONY/make_call; `translate good morning into french` → TELEPHONY/make_call; `how do i make pasta` → TELEPHONY/make_call; `who won the cricket match yesterday` → TELEPHONY/make_call; `write a poem about rain` → CAMERA/camera_ocr; `what is two plus two` → TELEPHONY/make_call; `order a pizza` → TELEPHONY/make_call; `turn on the bluetooth` → TELEPHONY/make_call; `book a cab to the airport` → TELEPHONY/make_call

**Qwen2-VL-2B (text) — wrong:** `scan this document` → MEDIA/scan_document; `what did i say about the car service last week` → CONTACTS/read_contacts; `remind me what we discussed about the trip` → CONTACTS/read_contacts; `how many steps have i walked today` → MEMORY/memory_search; `am i walking or sitting right now` → LOCATION/get_location; `what's the capital of france` → CLOCK/set_alarm; `translate good morning into french` → MESSAGING/send_sms; `how do i make pasta` → CONTACTS/read_contacts; `who won the cricket match yesterday` → CALENDAR/calendar_read; `write a poem about rain` → MESSAGING/send_sms; `what is two plus two` → CALENDAR/calendar_read; `order a pizza` → CLOCK/set_alarm; `turn on the bluetooth` → CAMERA/camera_ocr; `book a cab to the airport` → TELEPHONY/make_call

## Workout phrasing (WorkoutPhrasing's prompt, free text)

| Case | Gemma 3 270M | Qwen2-VL-2B (text) |
|---|---|---|
| 4.5 h, rest | ✓ Enjoy a restful night and a day of relaxation! (0.5 s) | ✓ "Today, try to get a good night's sleep and focus on light activities to avoid fatigue." (3.3 s) |
| 5.8 h, rest | ✓ Rest and enjoy your day! (0.4 s) | ✗ "Try to get a good night's sleep tonight, even if it's just 6 hours. You're doing great!" (3.8 s) |
| 7.5 h, workout | ✓ Aim for 30 minutes of moderate exercise each day. (0.6 s) | ✓ "Today's workout should be a moderate intensity to help you recover from your sleep." (2.9 s) |
| 8.2 h, workout | ✓ Aim for 30 minutes of moderate-intensity exercise most days of the week. (0.6 s) | ✓ A moderate workout would be a good choice for a healthy sleep of 8.2 hours. (3.4 s) |

On-topic single sentence: Gemma 3 270M 4/4, Qwen2-VL-2B (text) 3/4

## Prescription extraction on the phone (Qwen2-VL-2B, 10 texts: 5 typed, 5 handwritten hybrid)

Median 29.7 s, max 36.3 s per text (prompt ≈ 734 tokens). Output identical to the desktop run: 9/10.

## Classification with the fixed instructions cached (llama-server cache_prompt)

| Model | Median latency, no cache → cached | p90 cached | Prompt tokens processed per request (median), no cache → cached | Same answers as uncached | Resident memory while loaded |
|---|---|---|---|---|---|
| Gemma 3 270M | 5.7 s → **1.5 s** | 1.6 s | 1216 → 11 | 46/50 | 677 MB |
| Qwen3-0.6B | 24.6 s → **8.8 s** | 10.1 s | 1150 → 15 | 46/50 | 1241 MB |
| Qwen2-VL-2B (text) | 37.0 s → **5.4 s** | 6.7 s | 1146 → 11 | 44/50 | 2100 MB |

## Memory and load (server process on the phone)

| Model | Load | Peak RSS | RSS at end |
|---|---|---|---|
| Gemma 3 270M | 3.2 s | 704 MB | 677 MB |
| Qwen3-0.6B | 4.1 s | 1351 MB | 1318 MB |
| Qwen2-VL-2B (text) | 7.3 s | 2098 MB | 1117 MB |
