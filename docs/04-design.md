# 4. Design

This is the first design, written before any code. Decisions marked **(proposed)** are waiting on the [open questions](06-open-questions.md).

## 1. System overview

```mermaid
flowchart TB
  caller((Caller)) -- PSTN --> tel[Telephony provider<br/>Twilio / SIP trunk]
  tel -- "Media stream (WebSocket, 8 kHz µ-law)" --> gw

  subgraph shop["Shop server (one machine on the shop LAN)"]
    gw[Voice gateway<br/>Python: VAD, Whisper STT,<br/>Kokoro/Piper TTS, barge-in]
    app[Order Desk app<br/>Spring Boot]
    llm[Ollama<br/>local LLM]
    db[(SQLite<br/>orders, menu, customers)]
    gw <-- "turns: text in / text out (WebSocket)" --> app
    app <--> llm
    app <--> db
  end

  app -- "SSE / WebSocket" --> kds[Kitchen display<br/>tablet / TV]
  app -- "SSE / WebSocket" --> console[Receptionist console<br/>tablet / PC]
  app -- "SSE / WebSocket" --> admin[Owner admin<br/>any browser]
  app -- SMS --> sms[SMS provider]
  app -. "optional adapter" .-> pos[Square / Toast / Clover]
  app -. "payment link" .-> pay[Stripe / Square]
  tel -- "transfer / ring-through" --> deskphone((Receptionist phone))
```

- **One shop server.** It runs the app, the voice gateway and the LLM, as ResolveDesk does. Screens are browsers on the LAN, so the kitchen and counter keep working when the internet drops. Only telephony, SMS and payment links need the internet.

> **Decided 2026-11-27 ([06 #7](06-open-questions.md)):** single shop for v1, built to become hosted multi-shop SaaS later. Every record carries `locationId`, and SQL stays Postgres-compatible.
- **The app is the system of record** for the menu, orders and customers. A POS adapter can push orders out to an existing POS later.

## 2. Components

| Component | Responsibility | Built from |
|---|---|---|
| **Voice gateway** (Python) | Receive the call's audio stream. Detect speech start and end (VAD). Transcribe with Whisper. Synthesize replies with Kokoro or Piper, streamed back. Stop speaking when the caller barges in. Relay DTMF keypad digits. Holds no business logic. | ResolveDesk `voice/voice_service.py`, plus a telephony media-stream front end (new). |

> **Decided 2026-11-27 ([06 #8](06-open-questions.md)):** v1 supports English, Hindi, Telugu, Tamil, Kannada and Spanish. The voice gateway needs STT and TTS models for each language (small.en and Kokoro cover only part of this) and language detection at the greeting. This row needs redesigning.
| **Call service** | One state machine per call (§4). Calls the order agent for each turn. Decides on handoff. Writes the interaction record. | ResolveDesk `call/CallService`, `CallSession`, `VoiceClient`, with a new state machine. |
| **Order agent** | Turns each caller utterance plus the current cart into a structured **action** (add item, set modifier, remove, ask, confirm, question, handoff…). Reads only the menu, FAQ and the caller's history. | New. It follows ResolveDesk's agent pattern: grounded prompt, structured JSON output, policy gate, trace. |
| **Cart validator** | Applies actions to the cart deterministically. Checks required modifiers, min/max, availability and allergens. Prices everything and computes tax. Produces the list of what is still missing. | New, pure code, fully unit-tested. |
| **Order service** | Creates and moves orders through their states. Enforces the rules (no edits after start without flagging). Writes history. Publishes events. | New. |
| **Quote and capacity service** | Works out the pickup time from kitchen load (§6). Fires scheduled orders. | New. |
| **Menu service** | Menu CRUD, 86 status, aliases, menu import (OCR + LLM draft), and the menu search index for matching. | New. Matching reuses ResolveDesk's Lucene and embedding hybrid search, with reciprocal rank fusion (RRF). |
| **Customer service** | Customers by phone number, history, allergies, consent, erasure. | New, modelled on ResolveDesk's directory. |
| **Notification service** | SMS: confirmation, ready, payment link, callback. Templates, STOP handling. | New. |
| **Event hub** | Pushes order, call and menu events to the screens over SSE or WebSocket. | New. |
| **Web app** (Angular) | KDS, receptionist console, admin (menu, settings, users, insight, eval). | ResolveDesk's Angular shell, auth, settings page, dialogs, comboboxes, interactions and eval pages. |

## 3. Data model

```mermaid
erDiagram
  MENU_CATEGORY ||--o{ MENU_ITEM : contains
  MENU_ITEM }o--o{ MODIFIER_GROUP : uses
  MODIFIER_GROUP ||--o{ MODIFIER : offers
  MENU_ITEM }o--|| STATION : "prepared at"
  CUSTOMER ||--o{ ORDER : places
  ORDER ||--|{ ORDER_LINE : has
  ORDER_LINE ||--o{ LINE_MODIFIER : has
  ORDER ||--o{ ORDER_EVENT : history
  CALL ||--o| ORDER : "may create"
  CALL ||--o{ CALL_TURN : transcript
```

| Entity | Key fields |
|---|---|
| **MenuItem** | id, name, description, category, price, prepMinutes, station, allergens[], dietary tags, aliases[], available (86), availableHours, sort |
| **ModifierGroup** | id, name ("Spice level"), required, min, max, modifiers[] (id, name, priceDelta, aliases[], allergens[], available) |
| **Order** | id, number (3 digits, resets daily), channel (`ai_phone`, `staff_phone`, `counter`, `web`), state, customerId, name, phone, lines[], allergyNote, notes, requestedTime (ASAP or a time), promisedAt, fireAt, startedAt, readyAt, pickedUpAt, subtotal, tax, total, paymentState (`unpaid`, `link_sent`, `paid`, `paid_at_counter`), callId |
| **OrderLine** | itemId, name snapshot, qty, unitPrice snapshot, modifiers[] (id, name, priceDelta snapshot), note, station, state |
| **Customer** | phone (E.164), name, allergies[], smsConsent, notes, firstSeen, lastOrderAt, orderCount |
| **Call** | id, from, startedAt, endedAt, outcome (`order`, `status`, `question`, `handoff`, `abandoned`, `missed`), handoffReason, recording ref, turns[] (who, text, at, action, cart snapshot) |

Names and prices are **copied onto the order** when it is placed, so later menu edits never change past orders.

**Storage (proposed): SQLite**, a single file in the data folder. ResolveDesk keeps records as JSON files. Orders are different: they are written concurrently by several calls and screens, need queries by state and time for the board, and drive reports. SQLite gives transactions and indexes, with zero setup and backup by copying one file. The repository layer is kept narrow, so moving to PostgreSQL for a hosted, multi-shop version stays straightforward.

> **Decided 2026-11-27 ([06 #11](06-open-questions.md)):** SQLite, with Postgres-compatible SQL and Flyway migrations.

## 4. The phone call

### Call state machine

```mermaid
stateDiagram-v2
  [*] --> Greeting
  Greeting --> Intent
  Intent --> Ordering: wants to order
  Intent --> Status: "is my order ready?"
  Intent --> Answering: question
  Intent --> Handoff: asks for a person
  Answering --> Intent: anything else?
  Status --> Intent
  Ordering --> Ordering: add / change / remove / ask missing choice
  Ordering --> Details: "that's all"
  Details --> Quote: name + number confirmed
  Quote --> ReadBack: pickup time agreed
  ReadBack --> Ordering: "no, change…"
  ReadBack --> Placed: "yes"
  Placed --> Closing: number + time said, SMS offered
  Closing --> [*]
  Ordering --> Handoff: 2 failures / low confidence / big order / complaint
  Handoff --> [*]: receptionist takes over
  Handoff --> Callback: nobody answers in N s
  Callback --> [*]
```

### One turn, end to end

```mermaid
sequenceDiagram
  participant C as Caller
  participant G as Voice gateway
  participant S as Call service
  participant A as Order agent (LLM)
  participant V as Cart validator
  C->>G: "two chicken tikka, one mild one hot, and a garlic naan"
  G->>G: VAD end of speech → Whisper
  G->>S: text + confidence
  S->>A: utterance + cart + state + menu candidates
  A-->>S: actions [add tikka×1 spice=mild, add tikka×1 spice=hot, add garlic naan×1]
  S->>V: apply actions
  V-->>S: cart, missing: [rice choice for tikka ×2]
  S->>S: choose next prompt from state + missing
  S->>G: "Got it. Would you like plain or pilau rice with the tikkas?"
  G->>C: TTS (streamed)
```

### How the agent understands the order

> **Built 2026-11-28, and changed from the plan below after measuring.** On this machine (M3 Pro), llama3.2 3B generates about 50 tokens/s (4-bit) and qwen2.5 14B about 15. A JSON reply listing cart changes is 25 to 100 tokens, so the LLM alone would take 0.5 to 7 s per turn, against a budget of about 1 s to first audio. So understanding is now **parser first, LLM as fallback**:
>
> 1. A **menu parser** built from the menu's names, aliases and choices (with number words, plurals, near-misses from speech recognition, "make that two", "no lassi", "swap X for Y", "one hot and one mild", and the line just asked about) handles each utterance in 1 to 2 ms.
> 2. Only when it can't account for meaningful words is the **LLM** asked, with the menu in short ids. Its additions must be things the caller named (a word of the item's or choice's name), since a small model sometimes adds real menu items nobody asked for. Its reading is merged with the parser's, so an item it dropped isn't lost.
> 3. Both go through the same **cart validator**, and code decides every reply.
>
> **Evaluation** (30 scripted English calls, `resources/eval/calls-en.json`): parser alone, 97 % of calls end with exactly the right order; with llama3.2:3b as fallback, 97 to 100 % across runs, with the model needed on 2 to 3 of about 205 turns (about 0.5 to 3 s each). qwen2.5:14b was no more accurate and was slower. Candidate retrieval (step 1 below) isn't needed at the sample menu's size, since the whole menu fits in a cached prompt prefix. It will matter for menus of hundreds of items.

The LLM is never trusted with the menu or prices. Its job is narrow:

1. **Candidate retrieval.** Before the LLM call, the utterance is matched against the menu index: item and modifier names, aliases and descriptions, via BM25 plus embeddings with RRF, as in ResolveDesk. Only the top candidates (about 15 items with their modifier groups) go into the prompt. This keeps prompts short and fast, and handles large menus.
2. **Structured actions.** The LLM returns JSON constrained by a schema (Ollama `format`):
   `{"actions":[{"op":"add","item":"M12","qty":1,"mods":["S2"],"note":null}, …], "intent":"order", "confidence":0.86}`.
   The ops are `add`, `update`, `remove`, `set_qty`, `set_name`, `set_phone`, `set_time`, `question`, `confirm`, `deny`, `done`, `handoff`.
3. **Validation in code.**
   - Unknown ids are dropped. A modifier that doesn't belong to the item, or an item that is 86'd, becomes a clarifying question.
   - A missing required modifier becomes the next question.
   - The total is always computed in code.
4. **Prompts are chosen in code.** The next thing to say comes from templates driven by the state and the validator's "missing" list. The LLM may phrase it more naturally (a second, optional LLM call), but it cannot change the facts in it.
5. **Confidence and repair.** Low ASR confidence, low agent confidence, or an empty action list leads to "Sorry, was that …?" using the top candidate. Two failures in a row go to handoff.

This is ResolveDesk's **"LLM proposes, code decides"** pattern (its policy gate), applied to carts.

> **Measured 2026-11-28** over a simulated phone line with real speech (8 kHz μ-law, real time): end of speech is detected after 550 ms of silence, and Whisper takes about 0.35 s on a short utterance. Fixed phrases are synthesised ahead of time, so they start **0.7 to 0.8 s** after the caller stops. Replies made for the moment start in **about 2 to 2.3 s**, most of it Kokoro making the first sentence. Next steps if pilots find it slow: a short cached acknowledgement ("Okay.") played while the reply is made, and splitting the first sentence shorter.

### Read-back

Read back every line with its modifiers, then the allergy note, then the total and the pickup time: "That's two chicken tikka, one mild, one hot, both with pilau rice, and one garlic naan. You mentioned a peanut allergy. That's $38.40, ready at 6:45. Shall I place it?" Only a clear yes places the order.

### Handoff

1. When a handoff trigger fires, the assistant says "Let me get someone for you", and the call appears flashing on the console with its transcript and cart.
2. **Take over** bridges the receptionist into the call: in the browser over WebRTC, or by transferring to the desk phone. The cart opens in the order entry screen, pre-filled.
3. If nobody takes it within N seconds (default 30), the assistant apologises, confirms the callback number and creates a callback task.

### Latency budget (90th percentile)

| Step | Budget |
|---|---|
| End-of-speech detection (VAD silence) | 300 ms |
| Whisper on the utterance (small.en, GPU / Apple MPS) | 250 ms |
| Retrieval + LLM action JSON | 400 ms |
| Validation, prompt choice | 10 ms |
| TTS first audio chunk | 150 ms |
| **Total to first audio** | **≈ 1.1 s**. The target is under 1.0 s; see the note below. |

**Note:** the 3B local model used in ResolveDesk is fast enough, but it may be weak at multi-item extraction. The [eval suite](#9-evaluation) decides between a larger local model, a hosted model for the action call only, or a fine-tuned small model. A filler phrase ("Okay…") covers longer turns.

> **Decided 2026-11-27 ([06 #4, #8](06-open-questions.md)):** start local and escalate on evals (3B → local 8B → hosted for the action call only). With six languages, the Whisper small.en row and the 3B assumption no longer hold. Re-measure this budget with the per-language STT, TTS and LLM choices. Retrieval also needs menu aliases in each language and script.

## 5. Order lifecycle

```mermaid
stateDiagram-v2
  [*] --> Draft: call or counter entry begins
  Draft --> Scheduled: placed, due later than now + prep + buffer
  Draft --> Placed: placed, ASAP
  Scheduled --> Placed: fireAt reached
  Placed --> InProgress: kitchen starts
  InProgress --> Ready: kitchen bumps
  Ready --> PickedUp: handed over
  Ready --> NoShow: not collected by close or +60 min
  Placed --> Cancelled
  Scheduled --> Cancelled
  InProgress --> Cancelled: with reason, kitchen alerted
  PickedUp --> [*]
```

- Every transition is an `ORDER_EVENT` with who (a user, the AI or the system), when and why.
- **Ready** sends the "ready" SMS and moves the order to the Ready column on the console.
- Item-level states (for station screens) roll up to the order: it is ready when all its items are ready.

## 6. Quote times and capacity

The goal is honest pickup times, which matters most at peak.

- Each item has `prepMinutes`. An order's **work** is the sum over lines, using the longest item per station when stations cook in parallel, plus a fixed packing time.
- The day is cut into **15-minute slots**, each with a **capacity in work-minutes** (setting, by hour of day). For example, 3 cooks × 15 min × 0.8 efficiency = 36 work-minutes.
- **ASAP quote:** find the earliest slot at or after *now + this order's prep time* with room for the order's work. Book it, and promise the end of that slot rounded to 5 minutes.
- **Requested time:** book the slot containing it if it has room. Otherwise offer the nearest free time ("7:00 is full. I can do 7:15.").
- **Pause / slammed** (R6) multiplies capacity by a factor, or stops AI orders.
- The quote is recalculated at read-back, so a long call doesn't promise a stale time.
- **Learning (later):** compare promised and ready times (I4) to tune prep minutes and capacity automatically.

## 7. Screens

### Kitchen display

```
┌──────────────── KITCHEN ─────────────── 18:42 ── 7 open ─┐
│ #214  6:45  ●4:10   │ #215  6:50  ●2:05  │ #216  7:00  sched │
│ Sam  📞AI           │ Lee   🧍counter    │ Ana   📞AI        │
│ 2× Chicken tikka    │ 1× Lamb rogan josh │ 3× Veg samosa     │
│   · 1 mild · 1 HOT  │   · extra spicy    │ 1× Butter chicken │
│   · pilau rice      │ 1× Plain naan      │   · no cream      │
│ 1× Garlic naan      │                    │                   │
│ ⚠ PEANUT ALLERGY    │                    │                   │
│ [ START ] [ READY ] │ [ READY ]          │ fires 6:35        │
└─────────────────────┴────────────────────┴───────────────────┘
        [Recall]                                    [Expo ▾]
```

Tickets are sorted by due time. Timer colours are green, amber (under 3 minutes to due) and red (late). Modified tickets flash once with a "CHANGED" tag.

### Receptionist console

```
┌ LIVE CALLS ───────────────┐┌ ORDERS ─────────────────────────────────────┐
│ ● (555) 201-3344  1:12    ││ NEW (2)     IN PROGRESS (3)  READY (2)  DONE │
│   "…and a mango lassi"    ││ #217 Kim    #214 Sam  4:10   #212 Raj  ✓SMS  │
│   cart: 3 items $31.50    ││ #218 Joe    #215 Lee  2:05   #213 Mia  ✓SMS  │
│   [Listen] [Take over]    ││             #216 Ana  sched                  │
│ ● (555) 870-1102  0:20    ││                                              │
│   ⚠ handoff: asks person  ││ [+ New order]   search: name / # / phone     │
│   [Pick up]               ││                                              │
├ CALLBACKS (1) ────────────┤└──────────────────────────────────────────────┘
│ (555) 334-9000 catering   │  86: Lamb rogan josh [back in stock]
└───────────────────────────┘
```

## 8. Integrations

| Integration | First version | Later |
|---|---|---|
| **Telephony** | Twilio number with Media Streams (bidirectional audio over WebSocket), forwarded from the shop's existing number. On gateway failure, Twilio falls back to ringing the desk phone (configured in Twilio). | SIP trunk to the gateway (cheaper at volume). Our own transfer and conference handling. |
| **Browser test line** | As in ResolveDesk's "Call IT": a browser mic call to the same assistant, for setup and evals without a phone bill. | |
| **SMS** | Twilio Messaging. | Others behind the same interface. |
| **Payments** | Pay at pickup (default). | Stripe or Square payment links by SMS (V15); the webhook marks the order paid. |
| **POS** | None: Order Desk is the order system. | An `OrderSink` adapter interface that pushes placed orders to Square, Toast or Clover. Menu import from them. |
| **Printing** | None. | ESC/POS thermal printer for tickets and bag labels (K8). |

## 9. Evaluation

This reuses ResolveDesk's approach: an eval page, saved runs, and a comparison between runs.

- **Scripted calls:** JSON files, each a list of caller utterances (with optional noise and ASR-error variants) plus the **expected final cart**, intent and outcome.
- Runs text-only (skipping STT and TTS) for speed, and through the full audio path with TTS-generated caller audio for realism.
- **Scores:**
  - exact-cart match;
  - per-line item, modifier and quantity accuracy;
  - turns to complete;
  - handoff precision (handed off when it should, and not otherwise);
  - latency per turn.
- **Gates:** a prompt or model change ships only if cart accuracy doesn't drop.
- **Real calls:** a sample of real calls is reviewed weekly in the interaction records, and failures become new eval cases.

> **Decided 2026-11-27 ([06 #8](06-open-questions.md)):** scripted calls and the 95 % gate apply per language, including mixed speech such as Hinglish.

## 10. Security and privacy

- Staff sign in with roles: owner, receptionist, kitchen. Kitchen devices are paired once and keep a long-lived device session. Auth and sessions come from ResolveDesk.
- The Twilio webhook signature is verified, and the media-stream WebSocket requires a per-call token.
- Recording is **on**, and the greeting announces it (decided 2026-11-27, [06 #9](06-open-questions.md)). Recording settings, which only the owner can change:
  - recording on or off (default on);
  - audio retention (default **7 days**); a nightly job deletes older audio files and clears the call's `recording ref`, and the transcript follows its own retention;
  - storage folder (default the data folder on the shop server; audio never leaves the machine);
  - roles allowed to play audio back (default owner only). Playback goes through the app with a role check, never a direct file URL, and each playback is logged.
- Customers can be erased, including their recordings. Still open: how a caller opts out of recording.
- No card data is ever handled. Payment is by link only.
- The shop server is not exposed to the internet, except the telephony endpoint, which sits behind a tunnel or reverse proxy with only that path open.

## 11. Delivery plan

| Phase | Scope | Proves |
|---|---|---|
| **0. Skeleton** ✅ 2026-11-27 | Repo, Spring Boot + Angular shell copied from ResolveDesk; auth, settings, SQLite. | Build and run. |
| **1. Menu + orders + KDS + console** ✅ 2026-11-28 (without the ready SMS and callback tasks, which need phases 2 and 3) | Menu editor, counter order entry, order states, KDS, order board, 86, quote and capacity. No AI yet. | Usable as a plain order system. |
| **2. Voice assistant in the browser** ✅ English, 2026-11-28; ✅ Telugu and Tamil, 2026-11-28 (parser evals on text; voices picked by a native speaker; not yet tested with real callers). Hindi, Kannada and Spanish still to do | Call service, order agent, cart validator, read-back, status lookup, handoff to the console; browser test line; eval suite. | Cart accuracy ≥ 95 % on evals. |
| **3. Real phone line** ✅ 2026-11-28, tested against a simulated Twilio (signed webhooks, media stream, real speech); not yet on a real Twilio number | Twilio media streams, concurrency, barge-in, ring-through fallback, SMS confirm and ready. | A pilot shop takes real calls. |
| **4. Polish** | Returning customers, upsell, payment links, menu import from PDF, insight reports, printing. | Pilot metrics hit [targets](01-problem-statement.md#success-measures). |
