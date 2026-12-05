# Order Desk

![Order Desk: four callers order at once with the AI host, every call live on the counter tablet, while the host hands a takeout bag to a walk-in customer](docs/images/order-desk-hero.png)

Phone and counter order management for small restaurants and food stores, with an AI voice assistant that answers the phone.

In a small shop, one person at the front answers the phone, writes down orders, carries them to the kitchen, answers "is it ready?" calls and serves walk-in customers, all at once. Most orders come by phone and are picked up. Order Desk:

- **answers every call with a voice assistant** that takes pickup orders against the live menu, reads them back, quotes a realistic pickup time, answers questions, and hands off to a person with the transcript and cart when it should;
- **puts every order in one kitchen queue** on a kitchen display, sorted by when it's due, with modifiers and allergies impossible to miss;
- **gives the receptionist a console**: live calls (listen or take over), the order board, fast counter entry, and "ready" texts sent automatically;
- **shows the owner** missed calls, orders by channel, ticket times and quote accuracy.

It runs on one machine in the shop (local speech recognition, speech synthesis and LLM), so the kitchen keeps working without internet and running costs are just the phone line and SMS.

**Status:** phases 0 to 3 are built, in English, Telugu and Tamil. Order Desk is an order system, and its phone assistant answers a real Twilio number, or a browser test line. It takes orders, rings the desk phone for a person, records calls and texts customers when their order is ready. Next: Hindi, Kannada and Spanish. See the [delivery plan](docs/04-design.md#11-delivery-plan).

## Run it

Needs Java 17+, Maven and Node. The phone assistant also needs [Ollama](https://ollama.com) with `llama3.2:3b`, and for voice, Python 3, ffmpeg and the voice service.

```sh
mvn -q package               # builds the Angular app and the jar, and runs the tests
./orderdesk.sh start         # http://localhost:8585, plus the voice service on 127.0.0.1:8587 if it's installed
```

Voice service, once:

```sh
python3 -m venv voice/.venv && voice/.venv/bin/pip install -r voice/requirements.txt
# Kokoro voices: kokoro-v1.0.onnx and voices-v1.0.bin into voice/models/kokoro/
#   (https://github.com/thewh1teagle/kokoro-onnx/releases/tag/model-files-v1.0). Whisper downloads itself.
voice/setup_languages.sh   # Telugu and Tamil: Piper voices, fine-tuned Whisper models, language detection (~1.5 GB)
ollama pull llama3.2:3b
```

On first run, open http://localhost:8585 **on the server itself** to name the shop and create the owner account. Setup refuses requests from other machines, so nobody else on the network can claim the owner account first.

`orderdesk.sh` takes `start`, `stop`, `restart`, `status` and `logs [-f] [lines]`. Environment variables:

| Variable | Default | Meaning |
|---|---|---|
| `ORDERDESK_PORT` | `8585` | Port to listen on. |
| `ORDERDESK_DATA_DIR` | `~/.orderdesk` | The database (`orderdesk.db`), recordings and logs. Back up by copying this folder while the app is stopped. |
| `ORDERDESK_LAN` | `0` | `1` opens the server to the shop's network so kitchen and counter screens can reach it. The script prints the addresses to use. |
| `JAVA_OPTS` | | Extra JVM options. |

### The phone line (Twilio)

1. Buy a number in [Twilio](https://www.twilio.com). Note the account SID and auth token.
2. Make the server reachable from the internet at an https address, for Twilio only. For example, a Cloudflare Tunnel or ngrok pointing at `http://localhost:8585`. Order Desk answers only `/twilio/…` on that address; everything else stays local.
3. In Order Desk, **Settings → Phone line**: turn it on, and fill in the number, SID, auth token, the public address and the desk phone.
4. In the Twilio console, set the number's **A call comes in** webhook to `https://<public address>/twilio/voice`, and **A message comes in** to `https://<public address>/twilio/sms` (both HTTP POST). Settings shows both addresses.

Try the assistant on the **Test line** first. Calls ring straight through to the desk phone whenever the assistant can't take them: when it's turned off, the voice service is down, or it's already on the set number of calls.

For frontend work, `cd frontend && npm start` serves the app on port 4200 with the API proxied to 8585.

## What works now

- **First-run setup:** name the shop and create the owner account.
- **Sign-in** with a personal account. Roles: **owner** (everything), **receptionist** (orders and calls) and **kitchen** (a kitchen screen). Staff sessions end after 12 hours without use. A kitchen screen stays signed in for 90 days, and through server restarts, because sessions are stored in the database. Five wrong passwords in a row pause sign-in for that username for a minute.
- **Staff** (owner): add accounts, change name and role, set a new password, deactivate and reactivate. Deactivating someone or changing their role signs them out at once. The shop always keeps at least one active owner.
- **Settings** (owner): shop details, languages (English, Hindi, Telugu, Tamil, Kannada, Spanish), call recording (on; audio kept 7 days on this server; owner-only playback; transcripts kept 30 days) and the local AI models.
- **System** (owner): server and Ollama status, missing models, and an audit log of sign-ins, staff changes and settings changes (with what changed).
- **Menu** (owner edits; receptionists 86 items): categories, items with price, prep time, station, allergens, tags, other names callers use, and serving hours; choices such as spice level or protein, required or optional, with prices and allergens. Deleting archives, so past orders keep their items. **Load the sample menu** fills an empty shop with an Indian takeaway menu (29 items).
- **Order entry** (owner, receptionist): tap items; items with a required choice open a picker. The server prices the cart from the menu and quotes a pickup time on every change. Allergies the customer mentions are checked against every line ("Chicken tikka contains milk / dairy."). A phone number fills in a returning customer's name. Pick up as soon as possible, or later today.
- **Pickup times**: the day is cut into 15-minute slots, each holding a set amount of kitchen work (Settings → Kitchen). An order's lead time is its longest item plus packing time, and its work is the sum of prep time × quantity. "As soon as possible" takes the first slot with room. A requested time takes its slot, or the next free one, with a message such as "7:00 PM is full. The nearest is 7:15 PM." Later orders wait as *scheduled* and go to the kitchen at pickup time minus lead time.
- **Order board** (owner, receptionist): New, In progress, Ready and Done columns, live. Search by name, number or phone. An order's panel shows its lines, allergy warnings and history (who did what, when), with actions: start, ready, picked up, paid, back to the kitchen, not collected, change, and cancel (a reason is required once the kitchen has started). Out-of-stock items are listed with "back in stock".
- **Kitchen display** (everyone; kitchen accounts land on it): full-screen tickets in due-time order, with a countdown that turns amber 3 minutes before pickup and red when late. Allergies appear as a red banner, and spicy choices in red. A ticket changed after the kitchen started shows **CHANGED**. New and changed tickets flash and chime (tap once to allow sound). START and READY buttons, recall for recently finished tickets, and a station filter that each screen remembers.
- **Order numbers** are 3 digits, start at 101 each day, and are easy to say on the phone. A new day's numbers skip any number an unfinished order from an earlier day still holds, and such orders are tagged "From yesterday" on the board.
- **Live updates**: every screen listens to one event stream and reloads what changed. It reconnects on its own after a network drop.
- **Phone assistant** (English, Telugu and Tamil): greets with the shop's name and says the call is recorded or transcribed. It takes the order, asks for missing choices ("Which spice level would you like for the tikka masala?"), handles corrections ("make that three", "drop the lassi", "swap the lassi for a chai"), and answers menu questions from the menu itself (price, allergens, vegetarian, spice). It also gets the caller's name, confirms their number, asks about allergies, agrees a pickup time, reads the order back with the total and the quoted time, and places it only after a yes. It looks up the status of an earlier order, and hands off to a person when asked, or after two turns it didn't understand.
  - **Asking like a good waiter**: when the caller's words fit several dishes ("a biryani", with Hyderabadi and Lucknowi biryani on the menu), it asks which one and lists them with prices, then asks for the protein (chicken, goat, lamb, prawn, vegetable, paneer or egg). The caller can answer by name or "the second one". Two dishes that share another name trigger this, so the owner controls it from the menu. "What do you recommend?" gets the dishes tagged **House special**, each with a short description from the menu. "What biryanis do you have?" and "What vegetarian dishes do you have?" list them.
  - **How it understands**: a menu parser built from the menu's names, the other names callers use, and the choices handles most of what callers say in a millisecond or two. Only when it can't account for the words is the local language model asked (about 1 turn in 50 in the evaluation). The model may only change the cart through menu ids, its additions must be things the caller actually named, and the cart validator checks everything. Prices, times and order numbers always come from data, never from the model.
- **Telugu and Tamil**: with more than one language turned on (Settings → Languages), a call starts with a language menu: "Thanks for calling Spice Route. This call is recorded. For English, press or say 1. తెలుగు కోసం 2 నొక్కండి, లేదా చెప్పండి. தமிழுக்கு 3 அழுத்துங்கள், அல்லது சொல்லுங்கள்." Each line is spoken in its own language's voice. The caller presses a key (the phone line takes keypresses), or says the number or the language's name; a caller who goes straight into an order gets the language they ordered in. After two tries with no answer, the call goes on in the greeting language. The call then keeps that language to the end, and the call record shows "Language: Telugu." The test line shows a keypad while the menu is up. The assistant speaks the way the counter does: Telugu or Tamil sentences, with dish names, choices, prices and times as the menu gives them ("రెండు garlic naan మరియు 1 mango lassi. ఇంకా ఏమైనా కావాలా?"). Prices are said in words ("16 డాలర్లు 99 సెంట్లు").
  - **Hearing it**: while the caller is choosing, the voice service detects the spoken language (SpeechBrain VoxLingua107, limited to the languages on offer). After that it listens only for the chosen language, with a Whisper model fine-tuned for it.
  - **Understanding it**: the words are romanized ("చికెన్ బిర్యానీ" → "chiken biryani"), and the words that carry order meaning (numbers, yes and no, "that's all", "remove", spice, times, "how much") become the parser's English. Dish names are matched to the menu by sound, which tolerates the spellings speech recognition produces. Verb-final phrases are turned round ("garlic naan తీసేయండి" → "remove garlic naan"). Romanized Telugu or Tamil typed on the test line ("rendu samosa kavali") works too. An allergy note keeps the caller's own words for the kitchen.
  - **Voices**: Piper, about 0.1 s a sentence. Maya (Telugu) and Rasa, male (Tamil) by default; Settings → Phone assistant has the others.
- **Phone assistant page** (owner; receptionists see Today):
  - **Today**: an announcement per language ("We're out of lamb today"), read after the greeting until a chosen day, and up to 4 specials for the day, mentioned in the greeting and offered first for "what do you recommend?" or "any specials?". Both expire on their own.
  - **Personality**: the assistant's name ("This is Priya, the automated assistant"), a tone (Warm, Professional or Brief: written sentences in all three languages for the greeting, "anything else?", "sorry, I didn't catch that", the order confirmation and the goodbye), a voice per language, and speed. Prices, times and the read-back stay exact in every tone.
  - **What it says**: the owner's own greeting, goodbye and closed message per language, with `{shop}` and `{opens}`. A blank box uses the built-in sentence; the recording notice always follows the greeting; English text is never read to a Telugu or Tamil caller.
  - **Opening hours**: a week of hours (past midnight allowed). Outside them a call hears the closed message with when the shop next opens, in each language on offer, and ends (outcome "Closed"). The assistant answers "what time do you close?" and won't take a pickup time after closing.
  - **Languages**: English, Telugu and Tamil on or off, and the greeting language; Hindi, Kannada and Spanish show as coming soon.
  - **AI instructions**: notes added to the language model's instructions (it's asked only when the menu parser can't follow a caller).
  - **What callers hear now**: the greeting, each language's welcome, the closed message and the goodbyes as text, each with a play button that speaks it as a call would.
- **Test line** (owner, receptionist): call the shop from the browser, by voice (local speech recognition and speech, nothing leaves the machine) or by typing, as if from a given number. Shows what the assistant understood, and how, turn by turn.
- **Live calls and callbacks** on the order board: each call with what the caller just said and the cart so far. A call handed to a person flashes; **Pick up** opens order entry with the caller's cart and details. If nobody picks up in time (Settings → Phone assistant), the caller is promised a callback, which shows on the board until marked done.
- **Calls** (owner): every call with its transcript and how each turn was understood. Transcripts are deleted after the period in Settings.
- **Evaluation** (owner): 39 scripted calls in English against the sample menu (`mvn test` also runs 14 in Telugu and 15 in Tamil), run with the menu parser alone or with a fallback model. It reports exact-order accuracy (the target is 95 %), line accuracy, how each call ended, and model time.
- Light, dark and system themes.

- **Phone line** (Twilio): the assistant answers calls to the shop's number, using the same conversation as the test line, over Twilio's media stream. Order Desk itself detects when the caller starts and stops speaking, and a caller can talk over the assistant to interrupt it. Speech recognition and speech run locally, and the fixed phrases are made ahead of time. A call handed to a person rings the **desk phone**, while the board flashes with the transcript and cart. If nobody answers, Twilio tells the caller they'll get a callback, which goes on the board. Every webhook must carry Twilio's signature, and each audio stream needs a one-time token.
- **Call recording**: both sides of each phone call (caller left, assistant right) are kept as a WAV on this server for the period in Settings (7 days by default), then deleted overnight. Recordings play on the call's page for the roles allowed in Settings (the owner always), and each playback goes in the audit log.
- **Texts**: when the kitchen marks an order ready, the customer gets "Hi Sam, your order #101 from Spice Route is ready for pickup. Reply STOP to stop texts." The order shows it was texted. Replying STOP stops texts to that number, and START turns them back on.

**Measured on an M3 Pro**, over a simulated phone line with real speech: fixed phrases ("What name should I put the order under?") start 0.7 to 0.8 s after the caller stops; replies made for the moment (repeating the order, the read-back) start in about 2 to 2.3 s, mostly speech synthesis.

Not yet: Hindi, Kannada and Spanish; Telugu and Tamil tested only with synthetic voices so far (see the evals); the callback message on the phone line is still in English (Twilio's own voice says it); listening in on a live call from the board, and a way for a caller to ask not to be recorded.

## API

All responses are JSON. Errors are `{"error": "message"}`. Sessions use the `OD_SESSION` cookie, which is HttpOnly and SameSite=Strict. Requests from another origin are refused.

| Method and path | Who | What |
|---|---|---|
| `GET /api/status` | anyone | `{ok, setupRequired}`. Used by the start script. |
| `GET /api/setup` | anyone | `{required, fromServer}` |
| `POST /api/setup` | the server itself, before setup | `{shopName, ownerName, username, password}`. Creates the shop and owner, and signs in. |
| `POST /api/auth/login` | anyone | `{username, password}`. Returns the signed-in person (below). |
| `POST /api/auth/logout` | signed in | Ends this session. |
| `GET /api/auth/me` | signed in | `{staff, shop, owner, canPlayRecordings}` |
| `POST /api/me/password` | signed in | `{current, next}`. Ends your other sessions. |
| `GET /api/staff` | owner | All staff accounts. |
| `POST /api/staff` | owner | `{username, name, role, password}` |
| `PUT /api/staff/{id}` | owner | `{name, role, active}` |
| `POST /api/staff/{id}/password` | owner | `{password}`. Signs them out everywhere. |
| `GET /api/settings` | owner | The shop's settings. |
| `PUT /api/settings` | owner | Replaces the settings, including `assistant` (name, tone, greeting/goodbye/closed per language, specialsInGreeting, instructions) and `hours` (enabled, week of `{closed, open, close}`). Validated: a real time zone and currency, supported languages (ones not ready yet are dropped), seven days of valid hours, the owner always in playback roles, an absolute recordings folder. |
| `GET /api/settings/defaults` | owner | Default settings. |
| `GET /api/settings/info` | owner | Supported languages, and the recordings and data folders in use. |
| `GET /api/system` | owner | Version, data folder, Ollama status and missing models. |
| `GET /api/audit?limit=100` | owner | Recent audit events, newest first. |

| `GET /api/events` | signed in | Server-sent events: `order` `{id, number, state, action}` and `menu` `{action}`. |
| `GET /api/menu` | signed in | The whole menu: stations, categories, items and choices (`groups`). |
| `GET /api/menu/vocabulary` | signed in | Allergens and tags an item can have. |
| `POST /api/menu/sample` | owner | Loads the sample Indian-takeaway menu into an empty menu. |
| `POST`, `PUT /{id}`, `DELETE /{id}` on `/api/menu/stations`, `/api/menu/categories`, `/api/menu/items`, `/api/menu/groups` | owner | Create, change and delete (archive). Items: `{categoryId, name, description, priceCents, prepMinutes, stationId, allergens, tags, aliases, available, availableFrom, availableUntil, groupIds}`. Groups: `{name, minChoices, maxChoices, modifiers: [{id?, name, priceDeltaCents, allergens, aliases, available}]}`. |
| `POST /api/menu/items/{id}/available`, `POST /api/menu/modifiers/{id}/available` | owner, receptionist | `{available}`: 86 an item or choice, or put it back. |
| `GET /api/orders` | signed in | Today's orders, plus earlier ones still open or waiting for pickup. |
| `GET /api/orders/kitchen` | signed in | Open orders, and orders made ready in the last hour (for recall). |
| `GET /api/orders/{id}`, `GET /api/orders/{id}/history` | signed in | One order, and its history. |
| `GET /api/orders/search?q=` | owner, receptionist | By today's number (`214` or `#214`) or by phone. |
| `POST /api/orders/check[?editing={id}]` | owner, receptionist | Prices a draft and quotes a pickup time without placing it: `{priced: {lines, problems, warnings, subtotalCents, taxCents, totalCents}, quote}`. |
| `POST /api/orders` | owner, receptionist | Places a draft: `{lines: [{itemId, qty, modifierIds, note}], customerName, phone, allergyNote, notes, requestedAt, channel}`. A cart that can't be placed returns 400 with `problems`, each with its line, a code such as `MISSING_CHOICE` or `ITEM_UNAVAILABLE`, and a message. |
| `PUT /api/orders/{id}` | owner, receptionist | Changes an open order. The pickup time is kept unless the requested time changed. |
| `POST /api/orders/{id}/actions` | signed in | `{action, reason?}` with `START`, `READY`, `RECALL`, `PICKED_UP`, `NO_SHOW`, `CANCEL`, `PAID` or `UNPAID`. Kitchen accounts can only start, ready and recall. Returns 409 if someone else moved the order first. |
| `GET /api/customers/lookup?phone=` | owner, receptionist | The customer with this number, or 204. |
| `GET /api/calls/voice` | owner, receptionist | `{available}`: whether the voice service answers. |
| `POST /api/calls` | owner, receptionist | `{callerPhone}`: starts a test-line call. Returns the call: `{id, stage, ended, cart, totalCents, turns: [{seq, speaker, text, path, trace, millis}], handoffReason, orderNumber, …}`. |
| `POST /api/calls/{id}/say` | owner, receptionist | `{text}`: what the caller said, typed. During the language menu, a digit chooses that option, and so does the language's name. |
| `POST /api/calls/{id}/audio` | owner, receptionist | Recorded audio (WAV): transcribed on this machine, then handled like typed words. During the language menu the spoken language is detected among those on offer; after it, only the chosen language is listened for. `{heard, millis, call}`; `call.language` is the call's language. |
| `GET /api/calls/{id}/turns/{seq}/parts`, `GET …/speech?part=n` | owner, receptionist | An assistant turn spoken, sentence by sentence (WAV), in the voice for the call's language (`phone.voice` for English, `phone.voices.te` and `phone.voices.ta`); a sentence in Telugu or Tamil script uses that language's voice, so each line of the language menu is in its own voice. |
| `GET /api/calls/live` | owner, receptionist | Calls in progress, handed-off calls first. |
| `POST /api/calls/{id}/take-over` | owner, receptionist | Stops the assistant and returns `{call, draft}`: the cart and caller as an order draft. |
| `GET /api/calls/{id}/draft`, `POST /api/calls/{id}/hang-up` | owner, receptionist | The call's cart as a draft; end the call. |
| `GET /api/callbacks`, `POST /api/callbacks/{id}/done` | owner, receptionist | Callbacks owed to callers nobody could take. |
| `GET /api/call-records`, `GET /api/call-records/{id}` | owner | Calls, and one call with its transcript. |
| `GET /api/assistant/today`, `PUT /api/assistant/today` | owner, receptionist | Today's announcement and specials: `{announcement: {en, te, ta}, announceUntil, specials: [itemId]}`. Specials are for today; up to 4. Returns `{today, date}`. |
| `GET /api/assistant/preview` | owner, receptionist | What callers hear now: `{greeting, greetingLanguage, languages: {en: {welcome, goodbye}, …}, closed, hoursOn, openNow}`. |
| `GET /api/assistant/parts?text=&language=`, `GET /api/assistant/hear?text=&language=` | owner, receptionist | Text split into sentences with the language whose voice says each; one sentence as WAV. |
| `GET /api/call-records/{id}/recording` | roles allowed in Settings | The call's recording (stereo WAV). Logged. |
| `POST /twilio/voice` | Twilio (signed) | Incoming call: TwiML that connects the media stream, or rings the desk phone. |
| `WS /twilio/media` | Twilio (one-time token) | The call's audio, both ways. |
| `POST /twilio/dial-done?call=` | Twilio (signed) | Whether the desk phone answered a handed-off call. |
| `POST /twilio/sms` | Twilio (signed) | Texts to the shop's number: STOP and START. |
| `POST /api/eval/runs`, `GET /api/eval/runs` | owner | `{model}` (blank for the parser alone): runs the scripted calls in the background; lists the last ten reports. |

Any API path not listed is owner-only, so a new endpoint stays closed until it's opened on purpose.

## Code

- `src/main/java/com/orderdesk/`
  - `db/`: the SQLite data source, ids, locations and the audit log;
  - `staff/`: accounts, roles and password hashing (PBKDF2-SHA256, 310,000 iterations);
  - `auth/`: sessions and the filter that checks each request's role;
  - `config/`: settings and supported languages;
  - `menu/`: the menu, allergens and the sample menu (`resources/menu/sample-indian-takeaway.json`);
  - `order/`: the cart validator (prices and checks every cart; the phone assistant will use it too), pickup quotes, orders, customers and the scheduler that fires later orders;
  - `events/`: the live event stream;
  - `call/`: the phone assistant: `Dialogue` (the conversation, step by step), `OrderParser` and `Lexicon` (understanding from the menu's words), `OrderAgent` (the language-model fallback), `CartEdit`, `Phrases` (everything it says; `PhrasesTe` and `PhrasesTa` in Telugu and Tamil), `Indic` and `Gloss` (reading Telugu and Tamil as the parser's English), `CallService` (live calls, handoff, callbacks) and `VoiceClient`;
  - `phone/`: the Twilio line: webhooks (`TwilioController`), media streams (`MediaStreams`, `PhoneSession`, `Listener` for speech detection, `Recorder`), μ-law audio (`Audio`), signatures, the REST client and texts (`SmsService`);
  - `eval/`: the scripted calls (`resources/eval/calls-en.json`, and `calls-te.json` and `calls-ta.json` in Telugu and Tamil) and their scoring. `mvn test` runs them with the parser alone; `mvn test -DskipFrontend -Dtest=CallModelEvalTest -Deval.model=llama3.2:3b` runs them with a model.
  - `web/`: controllers and the host and origin checks;
  - `system/`: the Ollama check.
- `src/main/resources/db/migration/`: Flyway migrations. They use SQL that also runs on PostgreSQL, so a hosted version can swap the driver.
- `frontend/`: the Angular app (standalone components and signals).
- `voice/`: the local voice service (Python): Whisper speech recognition and Kokoro speech, copied from ResolveDesk; for Telugu and Tamil, fine-tuned Whisper models, Piper voices and language detection (`voice/setup_languages.sh`). `voice/voice.sh start|stop|status`.
- `orderdesk.sh`: start, stop, status and logs, for the app and the voice service.

## Documents

1. [Problem statement](docs/01-problem-statement.md): the business, what goes wrong, what we want, and success measures.
2. [How the industry builds this](docs/02-industry-landscape.md): POS, kitchen display, quote times and throttling, AI phone ordering, and the patterns we adopt.
3. [Requirements](docs/03-requirements.md): people, functional requirements with priorities, and non-functional requirements.
4. [Design](docs/04-design.md): architecture, components, data model, the call and order state machines, how the agent understands orders, quoting and capacity, screens, integrations, evaluation, security, and the delivery plan.
5. [What we reuse from ResolveDesk](docs/05-reuse-from-resolve-desk.md): the voice service, call handling, agent pattern, search, evals, auth and UI shell.
6. [Open questions](docs/06-open-questions.md): decisions still to make, each with a recommendation.

**Technical documentation**: [docs/orderdesk-technical-docs.html](docs/orderdesk-technical-docs.html) is a standalone page (open it in a browser) with an explorer: the stack, architecture, how orders and pickup times work, the phone assistant, Telugu and Tamil, the phone line, tuning recipes and the main API.

## Related

[ResolveDesk](https://github.com/raghavtech/resolve-desk) is the IT service desk this project borrows its voice assistant, AI agent pattern and web app shell from.
