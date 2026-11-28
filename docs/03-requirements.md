# 3. Requirements

Priorities: **M** = must have for the first pilot, **S** = should have soon after, **C** = could have later.

## People

| Person | Where they work | What they need |
|---|---|---|
| **Caller** | On the phone | Order quickly in their own words, hear it read back, get a reliable pickup time, find out if it's ready. |
| **Receptionist** (front of house) | Counter, on a tablet or PC | See every call and order at a glance, take over a call, enter counter orders fast, hand over orders, look up customers. |
| **Cook / chef** | Kitchen, on a wall-mounted screen | One queue in due-time order, readable from a distance, modifiers and allergies unmissable, one tap to start or finish. |
| **Owner / manager** | Anywhere | Set up the menu, hours and prep times, take items off the menu, see the numbers, tune the assistant. |
| **Walk-in customer** | At the counter | Be served without waiting for the receptionist to finish a phone call. |

## Functional requirements

### Phone ordering by the voice assistant

| ID | Requirement | P |
|---|---|---|
| V1 | Answer every call within two rings during opening hours. Handle several calls at once (configurable, at least 3). | M |
| V2 | Greet with the business name. Say the call may be recorded if recording is on. Work out what the caller wants: place an order, check an order, ask a question, talk to a person. | M |
| V3 | Take an order in free speech against the **live menu**. That covers items, quantities, sizes, required and optional modifiers, and free-text notes ("sauce on the side"). Ask for required choices that are missing. Never offer an item that is 86'd; suggest an alternative. | M |
| V4 | Understand corrections mid-order ("actually make that two", "remove the fries", "no, the large"). | M |
| V5 | Answer menu questions from the menu data: price, what's in it, allergens, vegetarian, spice level. Answer business questions from a short FAQ: hours, address, parking. Say "I'm not sure" rather than guess, and offer a person. | M |
| V6 | Ask about allergies. When a caller states one, attach it to the order prominently and warn if a chosen item contains that allergen. | M |
| V7 | Read back the full order with the total, and get an explicit yes before submitting. | M |
| V8 | Get the caller's name. Confirm the callback number from caller ID, or ask for one. | M |
| V9 | Quote a pickup time from current kitchen load ([design §6](04-design.md#6-quote-times-and-capacity)). Accept "ASAP" or a later time today ("for 7 pm"). | M |
| V10 | Submit the order to the queue and say the order number and ready time. Send an SMS confirmation if the caller agrees. | M |
| V11 | Order status: "is my order ready?" is looked up by caller ID or order number and answered from the live state. | M |
| V12 | Hand off to the receptionist when the caller asks, after two failed attempts to understand, for a complaint, for a large or catering order above a set size, or when the AI is not confident. The receptionist sees the transcript and partial cart before picking up. If nobody picks up within N seconds, take a callback number and leave a callback task on the board. | M |
| V13 | Recognise returning callers: "Welcome back, Sam. Your usual chicken tikka, medium?" Remember allergies they have stated before, with consent. | S |
| V14 | One suggestion per order, configurable and skippable: a drink, a side, or the day's special. | S |
| V15 | Take payment by sending a secure payment link by SMS. Card numbers are never spoken to the assistant. | S |
| V16 | Answer in the caller's language: English, Hindi, Telugu, Tamil, Kannada or Spanish, including mixed speech such as Hinglish (decided 2026-11-27, [06 #8](06-open-questions.md)). | M |
| V17 | Barge-in: the caller can interrupt the assistant mid-sentence. | S |
| V18 | Outside opening hours: say the hours, and optionally take a scheduled order for the next opening. | S |

### Orders and the queue

| ID | Requirement | P |
|---|---|---|
| O1 | One order model for all channels: AI phone, receptionist (phone or counter), and later web. | M |
| O2 | Order states: *draft → placed → in progress → ready → picked up*, plus *cancelled* and *no-show*. Scheduled orders wait as *scheduled* until they fire. | M |
| O3 | Each order holds: number (short, sayable, e.g. 3 digits), channel, customer, line items with modifiers and notes, allergy flags, due time, promised time, totals with tax, payment status, and history of state changes (who, when). | M |
| O4 | The receptionist can edit or cancel an order until the kitchen has started it. After that, a change shows on the KDS as a highlighted modification. | M |
| O5 | Scheduled orders fire to the kitchen at *due time − prep time*. | M |
| O6 | Callback tasks (from failed handoffs) appear on the receptionist board until done. | M |

### Kitchen display (KDS)

| ID | Requirement | P |
|---|---|---|
| K1 | Tickets in due-time order with a timer that changes colour (on time, close, late). Large text, high contrast, readable at 2 m. | M |
| K2 | Modifiers, notes and **allergy flags** stand out from the item name. Allergy flags are red with an icon. | M |
| K3 | Tap to start a ticket or item; tap to mark it ready (bump). Recall the last bumped tickets. | M |
| K4 | Sound and highlight for a new ticket or a modified one. | M |
| K5 | Station routing: each item goes to its station's screen. An expo view shows whole orders. A single-screen kitchen uses only the expo view. | S |
| K6 | Keeps working on the local network if the internet is down. | S |
| K7 | Ticket time reports by hour and station. | S |
| K8 | Print a kitchen ticket or bag label on a thermal printer, for kitchens that want paper. | C |

### Receptionist console

| ID | Requirement | P |
|---|---|---|
| R1 | Live calls panel: each AI call with caller, live transcript, cart so far, and buttons to **listen** and **take over**. | M |
| R2 | Order board: columns for new, in progress, ready and picked up. Search by name, number or phone. One tap marks an order picked up or paid. | M |
| R3 | Fast order entry for counter and human-taken phone orders: menu grid, modifiers, notes, customer lookup by phone, quote time shown before confirming. | M |
| R4 | When an order is ready, send a "ready" SMS automatically and show it on the board. | M |
| R5 | Mark items 86'd or back in stock from the console. The assistant stops offering them at once. | M |
| R6 | Pause phone ordering ("kitchen slammed"): the AI quotes longer times or takes only messages. | S |
| R7 | A customer-facing "order ready" screen showing order numbers. | C |

### Menu, customers and setup

| ID | Requirement | P |
|---|---|---|
| S1 | Menu editor: categories, items, prices, modifier groups (required, min/max), modifiers with prices, allergens, prep time per item, station, availability by time of day. | M |
| S2 | **Spoken aliases** per item and modifier ("chick tikka", "CTM", "the number 4") to help speech recognition and matching. | M |
| S3 | Import a menu from a PDF or photo: OCR plus LLM produce a draft that the owner reviews. | S |
| S4 | Import a menu from Square, Toast or Clover. | C |
| S5 | Business settings: name, address, hours, holiday closures, tax rate, phone greeting, voice, upsell rule, handoff rules, concurrency, capacity per slot. | M |
| S6 | Customer records keyed by phone number: name, order history, allergies, SMS consent, notes. Customers can be deleted on request. | M |
| S7 | Users and roles: owner, receptionist, kitchen. Kitchen screens sign in once per device. | M |
| S8 | Recording settings, changed by the owner only: recording on or off (default on), audio retention (default 7 days), storage folder (default local data folder), roles allowed to play audio back (default owner only). | M |

### Insight

| ID | Requirement | P |
|---|---|---|
| I1 | Calls: answered by AI, handed off, missed, abandoned. Duration. Outcome. | M |
| I2 | Every AI call kept as an interaction record: audio (if enabled), transcript, the cart at each step, decisions and why, the handoff reason. This works like ResolveDesk's interaction records. | M |
| I3 | Orders by channel and hour, average order value, top items. | S |
| I4 | Quote accuracy: promised time compared with the ready time. | S |
| I5 | An evaluation suite of scripted calls with expected carts, run after every prompt or model change. This works like ResolveDesk's evaluation page. | M |

## Non-functional requirements

| Area | Requirement |
|---|---|
| **Voice latency** | Under 1.0 s from the caller finishing speaking to the assistant starting to speak, at the 90th percentile; under 1.5 s at the 99th. Under 300 ms for barge-in to stop the assistant. |
| **Accuracy** | At least 98 % of AI-confirmed orders match what the caller wanted, measured on the eval suite and on sampled real calls. |
| **Availability** | The kitchen and counter work through an internet outage (local server on the LAN). If the phone AI is down, calls ring through to the receptionist's phone. |
| **Concurrency** | At least 3 simultaneous AI calls on the reference hardware (a Mac mini or a small GPU box), plus 5 screens. |
| **Privacy** | Recording announcement where the law needs it (two-party-consent states). Audio is stored only on the shop server and kept for a configurable period (default 7 days). Transcripts are kept for a configurable period (default 30 days). Only the owner can play audio back by default. Phone numbers are visible only to staff. Customers can be erased. |
| **Payments** | No card data touches our system. Payment links come from a PCI-compliant provider (Stripe or Square). |
| **SMS** | US A2P 10DLC registration through the SMS provider. STOP and HELP are honoured. |
| **Usability** | The KDS works with greasy fingers: big targets and no small menus. The console is usable one-handed on a tablet. |
| **Setup time** | A new shop can take its first AI phone order within a day: import menu, review, set hours, forward the number. |
| **Cost** | Runs on one local machine. The only running costs are the phone number and minutes, and SMS. |
