# Order Desk: context for Claude

## What this is

Order management for small restaurants and food stores where one receptionist takes phone orders (mostly pickup), passes them to the kitchen, answers status calls and serves walk-ins. An AI voice assistant answers the phone and takes orders. A kitchen display queues orders by due time. A receptionist console shows live calls and the order board. Start with [README.md](README.md), then `docs/01` to `docs/06`.

Status (2026-11-27): **design only, no code.** The next step is phase 0 (skeleton), then phase 1 (menu, orders, KDS, console without AI). See [docs/04-design.md §11](docs/04-design.md).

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

These are proposed; confirm with the user. See [docs/06](docs/06-open-questions.md).

- **Standalone order system first**, with a POS adapter (`OrderSink`) later.
- **LLM proposes, code decides.** The LLM outputs structured cart actions referencing menu ids. A deterministic cart validator checks modifiers and availability and computes all prices. The LLM never states a price or invents an item.
- **Menu candidates are retrieved before the LLM call**, so prompts stay small on big menus.
- Read-back with an explicit yes before placing an order.
- Quote times from **capacity in prep-minutes per 15-minute slot**, not order counts.
- Storage: **SQLite** for orders, menu and customers (ResolveDesk uses JSON files; orders need transactions and queries).
- One shop server on the LAN. Kitchen and counter work without internet.
- Telephony: Twilio media streams. A browser test line (like Call IT) is used for setup and evals.
- Pay at pickup in v1; payment links later. No card data is ever handled.

## Expected stack

Same as ResolveDesk unless there's a reason:
- Java 17+, Spring Boot 4.1, Jackson 3;
- Angular 22 (signals, standalone components);
- a Python voice service;
- Ollama: llama3.2:3b-instruct-fp16 and nomic-embed-text;
- Lucene 9.12.

New: SQLite, Twilio Voice and SMS, and SSE or WebSocket for live screens.

## Working conventions (carried over from ResolveDesk)

- Build the frontend with `cd frontend && npx ng build`, then the backend with `mvn -q package`. Run everything through a start/stop/restart script (`orderdesk.sh`, modelled on `resolvedesk.sh`).
- Check UI changes in a real browser with Playwright using the system Chrome (`playwright-core`, `executablePath: '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'`). Keep scripts in the scratchpad, not the repo.
- Keep the README current with each feature: what it does and its API.
- Commit only when asked. The default branch is `main`.
