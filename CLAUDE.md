# Order Desk: context for Claude

## What this is

Order management for small restaurants and food stores where one receptionist takes phone orders (mostly pickup), passes them to the kitchen, answers status calls and serves walk-ins. An AI voice assistant answers the phone and takes orders. A kitchen display queues orders by due time. A receptionist console shows live calls and the order board. Start with [README.md](README.md), then `docs/01` to `docs/06`.

Status (2026-11-28): **phases 0, 1 and 2 (English) built**: sign-in, staff, settings, SQLite with Flyway; menu, cart validator, quotes, order entry, board, kitchen display, live updates; and the phone assistant: a menu parser with llama3.2:3b as fallback, the dialogue, the browser test line with local voice, live calls, handoff and callbacks, call records, and the evaluation page. Phase 3 (Twilio phone line, recording, ready texts) is built and tested against a simulated Twilio (`PhoneLineTest`, and a real-time script in the scratchpad), not yet on a real number. Telugu and Tamil are built (2026-11-28): fine-tuned Whisper small per language, VoxLingua107 language detection, Piper voices (Maya, Rasa male), and `Indic`/`Gloss` reading them as the parser's English; calls open with a language menu (keypad or spoken number) and never switch language after it; the Phone assistant page sets the persona (name, Warm/Professional/Brief tone, voices), the owner's greeting/goodbye/closed texts, opening hours, languages, AI instructions, and today's announcement and specials; evals in `calls-te.json` and `calls-ta.json`. Next: Hindi, Kannada and Spanish. See [docs/04-design.md §11](docs/04-design.md).

Phone assistant design, as built: **parser first, LLM as fallback** (see docs/04 §4). Run the evals after any change to understanding: `mvn test` (parser alone, in the build) and `mvn test -DskipFrontend -Dtest=CallModelEvalTest -Deval.model=llama3.2:3b`. The voice service runs on **8587** (ResolveDesk's is 8485).

The app runs on port **8585** (ResolveDesk uses 8484). For manual or Playwright testing, set `ORDERDESK_DATA_DIR` to a scratch folder, so setup doesn't claim the owner account in the real `~/.orderdesk`.

## Sibling project: ResolveDesk

- Path: `/Users/raghav/claude/resolve-desk`. GitHub: `raghavtech/resolve-desk` (private).
- ResolveDesk is an IT service desk with an AI specialist, RAG search, a voice line ("Call IT") and interaction records. This project **copies and adapts** its code; it does not share a library. [docs/05](docs/05-reuse-from-resolve-desk.md) maps each reusable piece to its file there.
- Keep ResolveDesk untouched while working here. Read it, copy from it, never edit it from this project.
- Pieces copied most:
  - the Python voice service (`voice/voice_service.py`: faster-whisper small.en on MPS, Kokoro af_heart, Piper);
  - call handling (`call/CallService.java`, `CallSession`, `VoiceClient`);
  - the agent pattern (grounded prompt → JSON → policy gate → trace);
  - the Ollama client;
  - Lucene + embeddings hybrid search with RRF;
  - the eval harness;
  - auth, settings, and the Angular shell and dialogs.

## Decisions so far

The open questions in [docs/06](docs/06-open-questions.md) were all decided with the user on 2026-11-27. The design principles below (agent pattern, retrieval, read-back, capacity) are still proposals; confirm with the user before changing them.

Decided 2026-11-27:
- **Standalone order system first**, with a POS adapter (`OrderSink`) later.
- **First pilot: an Indian takeaway.**
- **v1 scope in the shop: counter orders and pickup only.** No waitlist, dine-in or tables.
- **LLM: start local** (llama3.2 3B) **and escalate on evals**: local 8B next, then a hosted model for the action call only, if cart accuracy is under 95 %.
- **Telephony: Twilio media streams.** A browser test line (like Call IT) is used for setup and evals.
- **Pay at pickup in v1; payment links in phase 4.** No card data is ever handled.
- **Single shop, self-hosted for v1, built to become hosted SaaS later.** One shop server on the LAN, so the kitchen and counter work without internet. `locationId` goes on every record.
- **Languages in v1: English, Hindi, Telugu, Tamil, Kannada and Spanish.** This needs STT and TTS models for each language, beyond small.en and Kokoro, plus language detection and evals per language.
- **Call recording on, announced at the start of every call.** Defaults: audio kept 1 week, stored locally on the shop server, playback by the owner only. The owner can change all of these in settings. How a caller opts out is still open.
- **Name: Order Desk.**
- **Storage: SQLite**, with Postgres-compatible SQL and Flyway migrations.

Proposed design principles:
- **LLM proposes, code decides.** The LLM outputs structured cart actions referencing menu ids. A deterministic cart validator checks modifiers and availability and computes all prices. The LLM never states a price or invents an item.
- **Menu candidates are retrieved before the LLM call**, so prompts stay small on big menus.
- Read-back with an explicit yes before placing an order.
- Quote times from **capacity in prep-minutes per 15-minute slot**, not order counts.

## Expected stack

Same as ResolveDesk unless there's a reason:
- Java 17+, Spring Boot 4.1, Jackson 3;
- Angular 22 (signals, standalone components);
- a Python voice service (multilingual: per-language STT and TTS models);
- Ollama: llama3.2:3b-instruct-fp16 and nomic-embed-text;
- Lucene 9.12.

New: SQLite, Twilio Voice and SMS, and SSE or WebSocket for live screens.

## Working conventions (carried over from ResolveDesk)

- Build the frontend with `cd frontend && npx ng build`, then the backend with `mvn -q package`. Run everything through a start/stop/restart script (`orderdesk.sh`, modelled on `resolvedesk.sh`).
- Check UI changes in a real browser with Playwright using the system Chrome (`playwright-core`, `executablePath: '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'`). Keep scripts in the scratchpad, not the repo.
- Keep the README current with each feature: what it does and its API.
- Commit only when asked. The default branch is `main`.
