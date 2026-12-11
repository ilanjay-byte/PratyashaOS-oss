# Prompt interpretation on the F34 — Qwen2-VL-2B vs Gemma 3 270M (and Qwen3-0.6B)

Same llama-server build, cached instructions, greedy, each model's app template. Test sets written before any model ran (one author). Part A: the app's classifier prompt and grammar. Part B: a minimal compound variant of it, identical for every model.

## Part A — harder single requests (40)

| Category | Gemma 3 270M: action / full | Qwen3-0.6B: action / full | Qwen2-VL-2B: action / full |
|---|---|---|---|
| Indirect phrasing | 1 / 0 of 10 | 7 / 7 of 10 | 9 / 8 of 10 |
| Exact details | 1 / 1 of 10 | 10 / 7 of 10 | 9 / 5 of 10 |
| Negation / correction | 0 / 0 of 6 | 5 / 4 of 6 | 5 / 5 of 6 |
| Speech-recognition errors | 2 / 2 of 8 | 8 / 7 of 8 | 8 / 7 of 8 |
| Hindi/Tamil–English mix | 2 / 0 of 6 | 5 / 4 of 6 | 6 / 4 of 6 |
| **All 40** | 6 / 3 of 40 | 35 / 29 of 40 | 37 / 29 of 40 |
| Median latency | 1.5 s | 9.4 s | 5.8 s |

## Part B — compound requests (14: 10 two-action, 2 single-action controls, 2 with an unsupported part)

| | Gemma 3 270M | Qwen3-0.6B | Qwen2-VL-2B |
|---|---|---|---|
| Fully right (actions, order, details) | 3/14 | 7/14 | 8/14 |
| Right actions in right order | 3/14 | 8/14 | 9/14 |
| Expected actions found with details | 4/23 | 19/23 | 17/23 |
| Median latency | 1.6 s | 20.0 s | 6.4 s |

### Compound outputs (actions, UNKNOWN dropped)

| Request | Gemma 3 270M | Qwen3-0.6B | Qwen2-VL-2B |
|---|---|---|---|
| call mom and then set an alarm for 6 | ✗ make_call | ✓ make_call + set_alarm | ✓ make_call + set_alarm |
| text Ravi I'm late and play some jazz | ✗ make_call | ✓ send_sms + play_archive_media | ✗ play_archive_media |
| clear my notifications and tell me what's on my calendar | ✗ camera_ocr | ✓ clear_notifications + calendar_read | ✓ clear_notifications + calendar_read |
| where am I and how many steps have I done | ✗ make_call | ✗ get_location + memory_search | ✗ memory_search |
| cancel my alarm and set a new one for 7:30 | ✗ make_call | ✓ cancel_alarm + set_alarm | ✓ cancel_alarm + set_alarm |
| message Priya that I'm on my way, then call Arjun | ✗ make_call | ✓ send_sms + make_call | ✗ make_call |
| read my notifications and then clear them | ✗ camera_ocr | ✗ clear_notifications + read_notifications | ✗ clear_notifications + read_notifications |
| add a meeting called budget review to my calendar and set an alarm at 9 | ✗ make_call | ✗ calendar_add + set_alarm | ✓ calendar_write + set_alarm |
| look up Meena's number and text her happy birthday | ✗ make_call | ✗ read_contacts | ✗ read_contacts |
| play tamil songs and wake me up at 5 | ✗ make_call | ✗ play_archive_media + set_alarm | ✗ play_archive_media + set_alarm |
| call dad | ✓ make_call | ✓ make_call | ✓ make_call |
| what's on my calendar | ✓ calendar_read | ✓ calendar_read | ✓ calendar_read |
| tell me a joke and order a pizza | ✗ make_call | ✗ play_archive_media + play_iptv_media | ✓ (nothing) |
| call mom and order a pizza | ✓ make_call | ✗ make_call + send_sms | ✓ make_call |

### Part A misses for Qwen2-VL-2B

- `I'd like to hear some old Ilayaraja melodies` (indirect): got MEDIA/play_archive_media {"category": "jazz", "mediaType": "music"}; expected MEDIA/play_archive_media composer~ilayaraja
- `how active have I been today` (indirect): got MEMORY/memory_search {"query": "how active have I been today"}; expected FITNESS/fitness_insights 
- `set an alarm for half past seven` (details): got CLOCK/set_alarm {"hour": "3", "minute": "30"}; expected CLOCK/set_alarm hour=7;minute=30
- `alarm for quarter to nine at night` (details): got CLOCK/set_alarm {"hour": "9", "minute": "30"}; expected CLOCK/set_alarm hour=20;minute=45
- `play Hindi devotional songs` (details): got MEDIA/play_archive_media {"category": "devotional", "mediaType": "music"}; expected MEDIA/play_archive_media language~hindi
- `watch BBC on live TV` (details): got MEDIA/play_iptv_media {"category": "news", "mediaType": "video"}; expected MEDIA/play_iptv_media channelName~bbc
- `what did the doctor say about my blood pressure` (details): got MEDIA/archive_genre_query {"language": "english"}; expected MEMORY/memory_search query~blood pressure
- `don't play music, just tell me my steps` (negation): got MEMORY/memory_search {"query": "steps taken today"}; expected FITNESS/fitness_insights 
- `play tamil sons` (asr): got MEDIA/play_archive_media {"category": "tamil", "mediaType": "video"}; expected MEDIA/play_archive_media language~tamil
- `tamil paatu podu` (mixed): got MEDIA/play_archive_media {"category": "cartoons", "mediaType": "video"}; expected MEDIA/play_archive_media language~tamil
- `appa ku phone pannu` (mixed): got TELEPHONY/make_call {"target": "app"}; expected TELEPHONY/make_call target~appa
