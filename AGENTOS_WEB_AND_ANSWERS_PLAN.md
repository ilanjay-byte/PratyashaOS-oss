# AgentOS — Web browsing and open answers plan

Date 2026-12-10. Two capabilities, built in the order below:

- **A. Web browsing:** an AgentOS browser that opens any website, searches, navigates, reads a
  page aloud, summarizes it and finds words on it, by voice or touch.
- **B. Open answers:** questions and advice get an answer from the on-device model; requests
  AgentOS can't do yet get an honest reply and are saved as future-feature candidates.

Both stay on the phone: the browser is Android's built-in WebView inside AgentOS, and answers
come from Qwen2-VL-2B. Neither adds a server or a proprietary SDK.

## Decisions (Ilan, 2026-12-10)

| Question | Decision |
| --- | --- |
| How far AgentOS goes on pages | **Browse + read.** AgentOS opens, searches, navigates, reads aloud, summarizes and finds. It does not click, type or submit on pages; the person does |
| Search | **DuckDuckGo results page** in the browser. No key, no account. AgentOS doesn't read the results list itself |
| Plain-HTTP sites | **Allow after a warning.** HTTPS is always tried first; an HTTP-only site shows a warning with "Open anyway" |
| Logins | **Kept.** Cookies persist like a normal browser; "clear browsing data" wipes them. AgentOS stores no passwords |

### Consequence of allowing HTTP (accepted by Ilan, 2026-12-10)

WebView obeys the app's cleartext setting ("WebView honors this attribute for applications
targeting API level 26 and higher", Android `<application>` docs), and that setting is static
and app-wide: it can't be opened per site at runtime. So allowing HTTP sites in the browser means
**permitting plain HTTP for the whole app** at the platform level (a `network_security_config`
with `cleartextTrafficPermitted="true"`), reversing part of the #50 security baseline. Guards
that keep the rest of the app on HTTPS:

1. The browser's own gate: every top-level `http://` navigation stops at a warning page first;
   only "Open anyway" proceeds, remembered per site until browsing data is cleared.
2. Mixed content stays blocked on HTTPS pages (`MIXED_CONTENT_NEVER_ALLOW`).
3. A unit test fails the build if any connector or URL constant outside the browser uses
   `http://`.

If that trade isn't acceptable, the fallback is HTTPS-only with an explanation page for HTTP
sites, and no change to the baseline.

## Part A — Web browsing

### What a person can say

| Utterance | Tool | Notes |
| --- | --- | --- |
| "open bbc.com", "go to amazon dot in" | `open_website {address}` | A domain opens directly over HTTPS |
| "open wikipedia", "open the IRCTC site" | `open_website {address}` | A bare name goes to DuckDuckGo's first-result redirect (`duckduckgo.com/?q=\name`), which lands on the site itself; works for any site without a hand-made list |
| "search the web for monsoon forecast", "google best biryani near me" | `web_search {query}` | DuckDuckGo results page |
| "go back", "go forward", "reload", "scroll down", "new tab", "close tab", "close the browser" | `browser_control {action}` | Replies "The browser isn't open" when it isn't |
| "read this page", "stop reading" | `read_web_page` | Main text extracted, then spoken sentence by sentence through Piper |
| "summarize this page" | `summarize_web_page` | Built in Part B's answer engine (Phase B1) |
| "find refund policy on this page" | `find_in_page {text}` | Highlights matches, says how many |
| "clear browsing data" | `clear_browsing_data` | CONFIRM (irreversible): cookies, storage, cache, history, HTTP allowances |

All are SILENT except `clear_browsing_data`. They live in a new `Domain.WEB`.

### The browser screen

- A full-screen surface opened through `SurfaceRequests.openBrowser(url)`, like Health and
  Places, drawn below confirm sheets.
- **Top:** address bar showing the site's name and a lock (HTTPS) or "Not secure" (HTTP); tap to
  type an address or search.
- **Bottom:** back, forward, reload, tabs, and a mic button that sends commands through the same
  controller as the home screen.
- **Tabs:** a simple tab switcher. Pop-ups and `target=_blank` links open as new tabs.
- Progress bar while loading; a plain error page for failures (offline, DNS, certificate).

### WebView hardening

- No JavaScript bridge into the app (`addJavascriptInterface` is never used). Page text is
  read with `evaluateJavascript` returning a string.
- File and content URL access off. Safe Browsing left on (the system WebView's default).
- **Site permissions** (camera, microphone, location, notifications) are denied, with a one-line
  notice naming what the site asked for. A per-site allowance is out of scope for now.
- **Other link schemes:** `tel:` goes to AgentOS's own call flow (CONFIRM as always); `mailto:`,
  `intent:`, `upi:` and others are blocked with a notice.
- **Downloads and file uploads:** not supported in Part A. The browser says so plainly.

### Phases

| Phase | Scope | Done when |
| --- | --- | --- |
| A1 | Browser screen, `open_website`, `web_search`, `browser_control`, HTTP gate, tabs, hardening | Opening a domain, a bare name, a search and an HTTP-only site all work on the F34 |
| A2 | `read_web_page`, `find_in_page`, `clear_browsing_data` | A news article is read aloud and stopped; find highlights matches |
| A3 | `summarize_web_page` (after B1) and compound requests: "send this page to Priya" (`send_sms` with the URL), "summarize this page and text it to Priya" | Both compounds run end to end with the SMS CONFIRM sheet |

### Code layout

- `:core`: `ToolNames`/`ToolCatalog` entries, `Domain.WEB`, routing rules, task-graph cases,
  `IntentRecovery` entries, and a pure `WebAddress.resolve()` (spoken "dot", missing scheme,
  bare names) with unit tests.
- `:app`: `web/BrowserScreen.kt`, `web/BrowserSession.kt` (tabs, WebView lifecycle, HTTP
  allowances), `web/*Executor.kt`, page-text extraction script in assets, Qwen prompt lines.

### Status (2026-12-10): A1 and A2 built and verified on the F34

Built on branch `web-browsing`: `open_website`, `web_search`, `browser_control`, `read_web_page`,
`find_in_page`, `clear_browsing_data` (108 → 114 tools), the browser screen, the HTTP gate and the
hardening above. Unit tests: routing (including built features that must keep their phrasings),
`WebAddress`, `BrowserAwareClassifier`, reading clean-up, and the no-`http://` guard.

Verified on the F34 (WebView 812709203), through the real classifier, planner and executors:

| Check | Result |
| --- | --- |
| "open bbc.com" | bbc.com over HTTPS, lock shown |
| "open wikipedia", "open youtube" | First-result redirect landed on wikipedia.org and m.youtube.com |
| "search the web for monsoon forecast chennai" | DuckDuckGo results |
| "go back" after a search; "go back" with no history | Back to wikipedia.org; "There's no earlier page in this tab" |
| "find coalition on this page" | "Found once", highlighted |
| "scroll down", "new tab", "close the browser" | Worked; tab count 2 after "new tab" |
| "read this page" on a Wikipedia article, "stop reading" | Read title then text through Piper; stopped. Pronunciation guides and "[1]" markers are now removed first |
| "open http://info.cern.ch" | Warning page; "Open anyway" loaded it; next time it opened directly |
| "clear my browsing data" | High-risk confirm sheet (Reversible: No); after Confirm, the HTTP site asked again |
| "could you pull up the cricinfo site for me" (no rule) | Qwen2-VL: `open_website {address: cricinfo}`, cricinfo.com opened |

Found and fixed on the phone:
- "read this page" with a page open went to the camera's `scan_document`. `BrowserAwareClassifier` now sends "read this page / the article / it" to the browser while it is open, and leaves the camera route alone when it isn't.
- The reply for an HTTP site already allowed still said "check the warning first"; the "Not secure" icon looked like a closed lock (now a warning triangle).

Measured with the browser open and Qwen2-VL loaded: AgentOS PSS 2.09 GB (1.89 GB of it in swap), WebView renderer process about 243 MB, phone MemAvailable about 1.0 GB. A warm classification took 11.6 s (2.9 s measured before without the browser); swapped-out model pages are the likely cause. Not yet re-measured without the browser in the same session.

Not verified on the phone: a `tel:` link going to the call confirm sheet (no test page could be put on screen without publishing one), blocked `mailto:`/other schemes, site permission prompts, `target=_blank` new tabs, and the browser's own mic button (needs speech).

### Status (2026-12-10): A3 built and verified on the F34

Branch `web-summary`: `summarize_web_page` and `share_web_page` (117 → 119 tools).

- **"summarize this page"** (also "sum up", "give me the gist of", "what is this page about"):
  - The page's main text, first 3,000 characters cut at a sentence, goes to Qwen2-VL on the
    ANSWER sequence with its own instructions.
  - It streams like an answer, into a new summary panel over the browser that stays until closed
    or the page changes. It is spoken sentence by sentence.
  - The model opens with "The page is about…" despite being told not to, so
    `OpenAnswers.tidySummary` removes that sentence and "It explains that" lead-ins, live too.
- **"send this page to Priya"**: the contact is resolved, then the page's title and link become the
  SMS text, then the SMS confirm sheet.
- **"summarize this page and text it to Priya"**: the contact is resolved first, so an unknown name
  fails before the slow summary. The SMS text is the title, the summary cut to about 320
  characters and the link. Nothing is spoken.
- With two recipients, each SMS runs straight after its own contact (outputs are shared with every
  later step).

**On the F34** (Wikipedia "Monsoon"; dummy number `9876501234`; every sheet cancelled, nothing
sent), driven by a new debug action `TYPE` that submits text as if typed on the home screen:

| Check | Result |
| --- | --- |
| "summarize this page", page first seen | First sentence after 33 s; 71 tokens; prompt 719 tokens (2,619 of 20,000 characters) |
| Same page again | First sentence after 4 s, done in 17.5 s (the page's prompt was still cached) |
| "send this page to 9876501234" | SMS confirm sheet: "Monsoon - Wikipedia https://en.wikipedia.org/wiki/Monsoon" |
| "summarize this page and text it to 9876501234" | SMS confirm sheet with title, first sentence of the summary and link |
| Both with the browser closed | "The browser isn't open…", no sheet |

Found and fixed on the phone:
- The confirm sheet has a fixed height, so a long message pushed **Cancel** off-screen. The message
  and details now scroll, with Confirm and Cancel pinned.
- Back didn't cancel a confirm sheet; it does now.
- Results over the browser were a 5-second status line, too short for a summary; hence the panel.
- Wikipedia's mobile site first returned only the lead (1,054 characters) while it was still
  loading.

**News article** (BBC News top story, 2026-12-10: "Israeli parliament expected to approve new
government with Eisenkot replacing Netanyahu as PM"):

> Israel's parliament is expected to approve a new minority government led by Gadi Eisenkot, who
> will replace Benjamin Netanyahu as prime minister. The coalition includes the right-wing Yisrael
> Beiteinu party, the left-wing Democrats and the centrist Yesh Atid and Beyachad parties, as well
> as the ultra-Orthodox UTJ. Eisenkot's government is expected to crack down on extremist settler
> violence against Palestinians in the occupied West Bank and show more flexibility on advancing a
> peace plan for post-war Gaza.

- A real digest drawn from across the text (who, the coalition, what changes), with no
  "The page is about" opener. The first sentence matches the headline and intro; the coalition
  details weren't checked against the full article.
- First sentence after 30 s, done in 50 s (prompt 757 tokens, 622 of them new).
- It hit the 110-token cap: a fourth sentence was cut off and dropped by the guard.
- It read 2,853 of the article's 4,914 characters, so the second half wasn't seen.
- Raising the 3,000-character or 110-token limits would make it slower; kept as they are.

Summary quality overall: on Wikipedia it stays close to the page's opening sentences; on a news
article it combines points from across the part it reads.

## Part B — Open answers

### Two new classifier outcomes

| Outcome | Example | What happens |
| --- | --- | --- |
| `answer_question {question}` | "why is the sky blue", "tips to sleep better", "how do I make filter coffee", "should I stretch before running" | Qwen2-VL answers in a few sentences, on screen and aloud |
| `unsupported_request {what}` | "order a pizza", "book a cab to the airport", "pay my electricity bill" | "I can't order food yet — I've noted it as a feature to add." plus the closest things AgentOS can do; the request is saved |

Today the model has no honest place for these, so it forces them onto a real action ("order a
pizza" → `set_alarm`, `MODEL_CONSOLIDATION.md`). Giving it these two targets is also the fix for
that risk. Measured on the existing out-of-scope test set before and after.

**Routing order:** the rules run first as today, so every built feature keeps priority. The model
picks between a real action, `answer_question`, `unsupported_request` and `unknown`. A request
the rules and model both miss, but that reads as a question (ends with "?", or starts with
what/why/how/should/can you explain), goes to `answer_question`.

### The answer engine

- A new `ANSWER` sequence in `Qwen2VlEngine`, with its own cached instructions.
- **Instructions:**
  - Answer in at most about 80 words, plainly.
  - Say when unsure.
  - No live facts (no internet): for news, prices, weather, scores or anything recent, say it can't
    check and offer a web search.
- **Health, medicine, legal and money questions:** general information only, ending with a line
  to check with a doctor, lawyer or adviser. **Never a medicine dose**, consistent with the
  prescription rule "ask, never guess".
- **Every answer** carries a "Search the web" chip that opens `web_search` with the question
  (links Part B to Part A).
- `summarize_web_page` uses the same engine with the page's main text, cut to a token budget.

**Latency is the main risk.** Warm classification decodes ~12 tokens in ~2.9 s (about 4 tokens/s),
so an 80-word answer is roughly 25–30 s of generation. Phase B2 adds token streaming from the JNI
layer so the answer appears as it is written. Budgets are measured on the F34, not assumed.

### Future-feature log

- `FeatureRequestEntity` (Room): request text, the model's short "what", count, first and last seen.
  Same request again bumps the count.
- Also logged: requests that end in IntentRecovery's "I don't have a way to do that yet".
- `list_feature_requests`: "what have I asked for that you can't do yet" reads the top ones.
- A debug hook (`adb shell am broadcast`, DUMP-gated like the others) exports the log as JSON,
  for adding to `AGENTOS_FEATURE_BACKLOG.md`.

### Phases

| Phase | Scope | Done when |
| --- | --- | --- |
| B1 | `answer_question`, `unsupported_request`, `list_feature_requests`, ANSWER sequence, classifier prompt and grammar, question fallback, feature log | On the F34: 10 written questions answered, 10 unsupported requests logged, the out-of-scope set re-measured |
| B2 | Token streaming into the answer card and speech | First words on screen within a few seconds of the model starting |

### Status (2026-12-10): B1 and B2 built and verified on the F34 (PR #55)

Merged in PR #55; `:core` and `:app` unit tests pass. The
catalog is 117 tools (114 + the 3 above).

**Answers (F34, typed through the home bar):**

| Question | Route | Generation | Answer |
| --- | --- | --- | --- |
| why is the sky blue | rules | 67 tok, 21.7 s | Wrong: "reflects the ocean" (2B model) |
| how do I make filter coffee | model | 110 tok, 28.5 s | Numbered list, cut off at the cap |
| tips to sleep better | rules | 110 tok, 17.8 s | List of tips |
| is ghee healthy | model | 110 tok, 17.8 s | Partly wrong ("low in fat") |
| what is the capital of Australia | model said `unknown` → question fallback | 7 tok, 2.3 s | Canberra |
| explain inflation in simple words | rules | 45 tok, 9.5 s | Good |
| should I stretch before running | model said `fitness_insights` | – | Fixed: now a rule |
| explain how vaccines work | rules | 103 tok, 49 s (cold, while speaking) | Good, streamed |

- Answer generation runs at **~4–6 tokens/s**, so the cap of 110 tokens means up to ~30 s.
  With streaming, the first sentence showed after ~37 s from sending in the cold case (15 s of
  that was loading the model), and later sentences appeared as they were written.
- The 2B model gets facts wrong sometimes. Every answer is labelled "Answered on your phone by the
  AI model — it can be wrong" and has a "Search the web" chip.
- The model writes numbered lists despite the instructions; the guard turns each item into a
  sentence.
- Fixes from these runs: "should I …" and "is it safe/ok/healthy to …" go to `answer_question` by
  rule; a question the model files as `unsupported_request` ("what should I take for a
  headache") is answered instead of being logged.

**Can't do yet (F34, through the debug hook):** "order a pizza" (twice), "book a cab to the
airport" and "pay my electricity bill" each reply "I can't … yet — I've noted it as a feature to
add." with a "Search the web" chip. The log counted the pizza twice, and "what have I asked for
that you cannot do" read it back. The `FEATURE_REQUESTS` debug action exports it as JSON.

**Streaming (B2):** the native generate loop passes each token's bytes to a Kotlin listener; whole
UTF-8 characters only are decoded. `OpenAnswers.preview` shows only finished sentences, through
the same dose filter as the final answer. Each new sentence is shown in the "Working on it" card
and queued for speech (`SharedSpeech.enqueue`, in order); the result card then says only what
wasn't spoken yet.

**Remaining phone tests (2026-12-10, after merge):**

| Question | Route | Result |
| --- | --- | --- |
| how many legs does a spider have | model `unknown` → question fallback | "A spider has eight legs." |
| what should I take for a headache | model `unsupported_request` → answered (override) | General advice, names OTC medicines; the "dosage" sentence was dropped; doctor caveat added |
| what's the weather tomorrow | model `web_search` | Opened DuckDuckGo's weather for Bengaluru — real data, not a guess |
| is it safe to eat raw eggs | rule | Answered; partly wrong ("eat within a few hours of being laid"). Had no caveat: food-safety questions now get the health caveat |

That makes 12 written questions answered through the home screen.

**Out-of-scope set** (the 10 from `MODEL_CONSOLIDATION.md`, via the new classify-only debug action
`CLASSIFY`, nothing executed):

| | Became a real action | Answered or "can't do yet" | Unknown |
| --- | --- | --- | --- |
| 2026-10-30, Qwen2-VL alone | 9 | – | 1 |
| Now, Qwen2-VL alone (`--ez modelOnly true`) | 1 ("book a cab to the airport" → `make_call`) | 1 | 8 |
| Now, the home screen's chain | **0** | 7 | 3 |

- The 3 unknowns: "translate good morning into french" and "write a poem about rain" (these end
  in IntentRecovery and are logged); "turn on the bluetooth" is a built feature now
  (`bluetooth_on`) whose rule needed exact wording — the Bluetooth and Wi-Fi on/off rules now
  allow "the", "my" and "switch".

**"Can't do yet" (7 more, via `CLASSIFY` then `RUN_UTTERANCE`):** "buy a phone charger", "recharge
my mobile", "send 500 rupees to Ravi", "book a flight to Delhi", "order groceries", "get me an
uber", "book a table at a restaurant". All replied "I can't … yet — I've noted it", with a
"Search the web" chip ("buy a phone charger" also offered "What's my battery level"). That makes
10 logged; the export listed them with "book a cab" counted twice. "Get me an uber" first came
back from the model as `make_call` to "uber"; a rule now catches ride requests.

**Speech vs the model:** per-sentence timing in the raw-eggs answer: 3.7 tokens/s before anything
was spoken, 4.3–4.8 tokens/s while earlier sentences were spoken, 4.3 overall. **Speaking doesn't
slow the model.** The slow runs (headache: 110 tokens in 57 s) came while the whole phone was slow,
classification included (11 tokens in 31.7 s); a Samsung system-update prompt was open then.

**Open:**
- "call me a cab" still reaches `make_call` (the call rule runs before the "can't do yet" rule).
- Qwen2-VL alone still makes "book a cab" a call; the rules catch it first.
- The feature log on the F34 has a wrong test entry ("take for a headache", from before the
  override).

## Tool count

Part A adds 8 (`open_website`, `web_search`, `browser_control`, `read_web_page`,
`summarize_web_page`, `find_in_page`, `clear_browsing_data`, plus the compound `share_web_page`
through `send_sms`). Part B adds 3 (`answer_question`, `unsupported_request`,
`list_feature_requests`). The catalog goes from 108 to 119; the exact number is fixed when built.

## Verification

- **Unit (`:core`):** routing for every utterance in the tables above, plus negatives (built
  features must not be stolen by the question fallback); `WebAddress.resolve`; text chunking for
  speech; the no-`http://` constant test.
- **F34, per phase:** the "done when" checks above, through the real screen.
- **Measure and record** in this file: answer latency, summary latency and memory with a WebView
  open and Qwen2-VL loaded, and the classifier eval before and after Part B's prompt change.
- Before installing on the F34, check that it isn't in use (music, a call, a workout, AgentOS open).

## Out of scope for now

AgentOS acting on pages (clicking, typing, submitting); reading or ranking search results itself;
downloads and uploads; per-site camera, mic or location access; saved passwords; bookmarks and
history search (possible later).
