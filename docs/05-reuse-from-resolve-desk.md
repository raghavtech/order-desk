# 5. What we reuse from ResolveDesk

ResolveDesk (`../resolve-desk`, private repo `raghavtech/resolve-desk`) is an IT service desk with an AI specialist and a voice line ("Call IT"). Much of its plumbing fits Order Desk directly. **We copy code, we don't share a library.** The two products will diverge, and a shared module would slow both down. Copy a file, then adapt it.

| ResolveDesk piece | Where | Use in Order Desk | Change needed |
|---|---|---|---|
| Voice service: faster-whisper STT (small.en on Apple MPS), Kokoro (af_heart) and Piper TTS, ffmpeg | `voice/voice_service.py`, `voice/voice.sh` | Voice gateway core. | Add a telephony front end: 8 kHz µ-law ⇄ 16 kHz PCM, streaming TTS, barge-in, DTMF, many concurrent calls. |
| Voice activity detection thresholds, call state machine, verification by PIN | `call/CallService.java`, `CallSession.java` | Call service skeleton: turn loop, timeouts, "didn't catch that", hang-up, per-call records. | New states (§4 of the design). Caller ID replaces PIN verification. |
| Java client for the voice service | `call/VoiceClient.java` | As is. | Point it at the gateway's new endpoints. |
| Browser call page (mic, VAD, playback) | `frontend/src/app/call-page.ts`, `voice.ts` | Browser test line for setup and evals. | Restyle; show the live cart. |
| Voice assistant settings page | `frontend/src/app/voice-assistant-page.ts`, `settings-schema.ts` | Greeting, voice, speed, handoff rules, upsell. | New fields. |
| Interaction records (transcript, summary, related records) | `interactions-page.ts`, `interaction-page.ts`, CallService summary | Call records with cart snapshots and handoff reasons. | Link to orders instead of tickets. |
| AI specialist pattern: grounded prompt → structured JSON → **policy gate** → trace | `agent/` package, `trace-panel.ts` | Order agent: actions validated by the cart validator; trace per turn. | New prompt, action schema, validator. |
| Ollama client (chat, JSON format, embeddings) | `ollama/` | As is. | None. |
| Hybrid search: Lucene BM25 + embeddings + RRF, MiniLM cross-encoder rerank (ONNX) | `index/`, `search/`, `rerank/`, `rag/` | Menu candidate retrieval (item and alias matching) and FAQ answers. | Index menu items and aliases instead of documents. The reranker is probably unnecessary for small menus. |
| Evaluation harness and page | `eval/`, `eval-page.ts` | Scripted-call evals with expected carts. | New case format and scores. |
| Settings service (data dir, typed settings, admin page) | `config/`, `settings-page.ts` | Business settings. | New schema. |
| Auth: login, sessions, roles, auth filter | `auth/`, `login-page.ts`, `reset-page.ts` | Staff sign-in. | Roles: owner, receptionist, kitchen. Device pairing for KDS. |
| Directory: users and groups CRUD, pickers, comboboxes, avatars | `org/`, `directory-page.ts`, `org-forms.ts`, `picker-dialog.ts`, `person-combobox.ts`, `confirm-dialog.ts`, `AvatarStore` | Staff management, customer lookup combobox, confirm dialogs. | Customers are a new entity; reuse the search-as-you-type picker for them. |
| Angular shell: sidebar, light/dark/system theme, design tokens | `app.ts`, `styles.css` | Admin and console shell. | KDS gets its own full-screen, high-contrast layout. |
| Privacy page and redaction | `privacy/`, `privacy-page.ts` | Retention, erasure, recording settings. | Adapt to customers and recordings. |
| Run script (start/stop/restart app + voice service) | `resolvedesk.sh` | `orderdesk.sh`. | Rename. |
| Technical docs format (standalone HTML with explorer) | `docs/resolvedesk-technical-docs.html` | Later, the same format for Order Desk docs. | |

## Not reused

- Incidents, tickets, playbooks, changes, knowledge base, the document library and ingestion (Tika). These are service-desk concepts. The order model replaces them.
- The ResolveDesk JSON-file journal for records: orders go to SQLite (see the design, §3).

## Stack carried over

Java 17+ / Spring Boot 4.1, Jackson 3, Lucene 9.12, ONNX Runtime and DJL tokenizers (only if reranking is kept), Ollama (llama3.2:3b-instruct-fp16, nomic-embed-text), Angular 22 with signals and standalone components, and a Python voice service with faster-whisper, Kokoro, Piper and ffmpeg. New: SQLite (JDBC), Twilio (voice media streams and SMS), and SSE or WebSocket for live screens.
