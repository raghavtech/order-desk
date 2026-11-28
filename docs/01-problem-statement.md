# 1. Problem statement

## The business

A small restaurant, takeaway or food store with one location, a counter, a kitchen of one to five cooks, and **one person at the front**. That person (call them the receptionist or front-of-house) does everything that isn't cooking:

- answers the phone and writes down orders;
- carries or shouts each order to the kitchen;
- answers "is my order ready?" calls and walks to the kitchen to find out;
- greets walk-in customers, takes counter orders and payments;
- hands over finished orders and takes payment at pickup;
- answers questions: hours, menu, allergens, parking, "do you have gluten-free?".

Most orders arrive **by phone** and most of them are **pickup**. Delivery, if any, goes through the marketplaces (DoorDash, Uber Eats), which bring their own tablets and are out of scope here.

## What goes wrong today

| Pain | Effect |
|---|---|
| The phone rings while the receptionist is serving someone at the counter | Either the caller waits or hangs up, or the customer in front of them waits. Both are lost goodwill; an unanswered call is often a lost order. Vendors quote 15–25 % missed calls on busy nights (unverified). |
| Several calls at once at peak | Only one can be answered; the rest hit voicemail or a busy signal. |
| Orders written on paper and re-told to the kitchen | Errors in items and modifiers ("no onions" lost), illegible tickets, no record. |
| The kitchen sees orders in the order they were shouted, not by when they're due | Pickup times slip; food is ready too early (cold) or too late. |
| Pickup times are guessed | The receptionist says "20 minutes" whether the kitchen has 2 or 20 tickets. Customers arrive and wait at the counter. |
| "Is it ready?" calls | Each one interrupts the receptionist and often the kitchen. |
| No customer memory | Regulars repeat their name, number and usual order every time; allergies aren't remembered. |
| No numbers | The owner doesn't know how many calls were missed, average ticket times, or what sells at which hour. |

## What we want

A system that lets a small business **answer every call, get every order right, and give the kitchen one clear queue**, without hiring a second front-of-house person and without buying an enterprise POS.

1. **An AI voice assistant answers the phone**, takes pickup orders against the real menu, reads them back, quotes a realistic pickup time, and answers simple questions. It can handle several calls at once. Anything it can't handle goes to the receptionist, with what it has gathered so far.
2. **Every order, phone or counter, lands in one queue** on a kitchen display, sorted by when it is due, with modifiers and allergy notes impossible to miss.
3. **The receptionist gets a console**: live calls, the order board (new, cooking, ready, picked up), quick counter order entry, and the customer record.
4. **Customers are told when their order is ready** (SMS), and can call to ask its status without anyone walking to the kitchen.
5. **The owner sees what happened**: calls answered and missed, orders by channel, ticket times, quote accuracy, and what the AI handed off and why.

## Success measures

| Measure | Target for a pilot |
|---|---|
| Calls answered (by AI or a person) | ≥ 98 % during opening hours |
| Phone orders completed by the AI without a person | ≥ 70 % |
| Order accuracy (no remake or complaint caused by order taking) | ≥ 98 % |
| Orders ready by the quoted time (±5 min) | ≥ 85 % |
| Receptionist time on the phone | Down by at least half |
| Time from "hello" to confirmed order (typical 3-item order) | ≤ 2½ minutes |

## Out of scope (for now)

- Delivery and driver dispatch.
- Table service: reservations, table management, coursing, splitting bills. A simple walk-in waitlist is a possible later addition (see [open questions](06-open-questions.md)).
- Inventory, purchasing, payroll, scheduling.
- Being a full POS with card terminals. The first version takes payment at pickup or by a payment link; see the [design](04-design.md#payments).
- Multi-location chains (the data model leaves room for it).
