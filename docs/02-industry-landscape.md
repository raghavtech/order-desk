# 2. How the industry builds this

Restaurant software for this problem comes in four layers. Most small restaurants buy several products and glue them together; the larger vendors sell all four.

```mermaid
flowchart LR
  subgraph Channels
    P[Phone] --> V[AI phone ordering<br/>ConverseNow, Slang, Loman,<br/>Maple, Square voice ordering]
    W[Web / app<br/>Olo, ChowNow, Toast Online] 
    M[Marketplaces<br/>DoorDash, Uber Eats]
    C[Counter]
  end
  V --> POS
  W --> POS
  M -->|middleware: Checkmate, Otter| POS
  C --> POS
  POS[POS: menu, orders, payments<br/>Toast, Square, Clover] --> KDS[Kitchen display<br/>stations + expo]
  KDS --> PU[Pickup / ready<br/>SMS, order-ready board]
```

## The POS is the system of record

Toast, Square for Restaurants and Clover all put the **menu, the order and the payment** at the centre. Everything else plugs into them.

- **The menu model is the same everywhere:** menu → categories → items → **modifier groups** (e.g. "Spice level", required, pick 1) → modifiers (each with an optional price). Items can be marked out of stock ("86'd") for the day. Each item is assigned a **prep station** (grill, fry, cold, bar) that decides which kitchen screen shows it.
- **Every channel creates the same order object.** It holds line items with modifiers and notes, the customer, the dining option (pickup, dine-in, delivery), a promised time, and totals with tax. Phone AI vendors are judged mostly on how deeply they write into this object, rather than producing a transcript someone re-keys. One developer's summary: *if someone has to re-key the order, you've just moved the error from the phone to the screen.*

## Kitchen display systems (KDS)

From Toast's documentation and Oracle Simphony's KDS guide:

- **Tickets** appear oldest-left to newest-right, each with a running timer. Its colour changes as it ages past thresholds.
- **Prep stations and an expediter (expo).** Each station sees only its items. Expo sees the whole order and "bumps" it when complete. Several screens on one station can load-balance tickets.
- **Fire, bump and recall.** Starting an item marks it in progress. Bumping removes the item or ticket from the screen. Recall brings back a ticket bumped by mistake.
- **Pacing and scheduled orders.** Future orders "fire" at due time minus prep time, so food is ready when the customer arrives.
- **Offline.** Toast KDS keeps receiving in-store orders over the local network during an internet outage. Online orders stop.
- **Reporting.** Ticket times per station and hour, to find bottlenecks.

## Quote times and throttling

This feature makes pickup work at peak.

- **Quote time** is the "ready at" time promised to the customer. Toast offers four strategies:
  - manual quote times;
  - **SmartQuote**, computed from current load;
  - quote by **kitchen capacity**;
  - quote by **order price**, where bigger orders take longer.
- **Throttling** caps the work accepted per time slot, usually 15 minutes. The cap can be a number of orders, a dollar amount, or (better for kitchens with very different cook times) **total prep minutes**. When a slot is full, the next order is quoted the next free slot, not refused.
- Users on Square's forum report that throttling by order count fails for pizza shops and food trucks, where one order can be 1 pizza or 12. Capacity has to be measured in prep work, not in orders.

## AI phone ordering

Products include ConverseNow, Slang.ai, Loman, Maple, VoiceFleet, RingFoods, Voicify and Square's own voice ordering. Their published lessons, which are vendor claims and unverified:

- **Free speech, not IVR menus.** "Chicken curry but mild, extra rice" must be parsed as a whole.
- **The big win is concurrency:** no busy signals at peak.
- **Triage first.** An order goes to the POS; menu, hours and allergen questions go to a knowledge base; reservations go to a calendar; complex or VIP calls go to a person. AI is "a layer, not a replacement". Vendors say it handles 75–80 % of calls.
- **Confirmation loops:** a read-back of the order and an explicit "yes" before submitting, and extra care for allergen-sensitive orders.
- **Failure modes:** noisy calls, accents, similar-sounding dishes ("Szechuan" heard as "chicken"), multi-part calls, and regulars who want a particular person.
- **Integration depth decides quality.** That means live menu and modifier sync, 86 status, tax, routing to kitchen stations, and discounts. A stale menu means wrong prices quoted.
- **Setup:** menus are imported from a PDF or photo by OCR, then corrected by hand.
- **Latency:** leading vendors claim sub-300 ms responses. Anything over about a second feels broken on the phone.
- **Pricing:**

  | Model | Price |
  |---|---|
  | Per minute | About $100 / $200 / $300 a month for 200 / 500 / 1,000 minutes, with overage at $0.25–0.35 a minute. Order taking and POS integration usually come only in the higher tiers. |
  | Per order | About $0.55–0.80 per completed order. |
  | Live answering service (for comparison) | $500–1,200 a month. |

- **Reported benefits:** 15–25 % larger orders from consistent upselling, and 10–20 staff hours a week saved.

## Patterns we adopt

| Pattern | Why |
|---|---|
| One order model for every channel | Phone AI, the receptionist and (later) web all produce the same order. The kitchen never cares where it came from. |
| Menu with modifier groups, stations, prep times and 86 status | It is the industry-standard shape, so importing from Square or Toast later is a mapping exercise. |
| LLM proposes, code decides | The model turns speech into a structured cart that references menu ids. Code validates required modifiers, availability and prices, and computes totals. The model never invents a price. This is the same principle as ResolveDesk's policy gate. |
| Read-back and explicit confirmation before submit | It is the single most effective accuracy control. |
| Capacity-based quote times | Throttle by prep minutes per 15-minute slot, not order count. |
| Expo and station views, bump and recall, ticket timers | The kitchen already knows this vocabulary. |
| Graceful handoff to a person | The person gets the transcript and partial cart, so the caller never repeats themselves. |
| Works on the local network if the internet drops | The kitchen and counter keep working. Only the phone AI and SMS need the internet. |

## Where a small, self-hosted product can be different

- **No POS lock-in.** It runs on its own menu and KDS, with adapters to push orders into Square, Toast or Clover for shops that already have one.
- **A flat, low cost.** Speech and the LLM run locally (as in ResolveDesk), so the per-minute cost is only the phone line.
- **The receptionist is part of the design,** not an afterthought. They get a live view of every AI call and can take over with one click.

## Sources

- Toast: [KDS overview](https://doc.toasttab.com/doc/platformguide/platformKDSOverview.html), [Kitchen settings](https://doc.toasttab.com/doc/platformguide/adminKitchenDiningRoomReference.html), [Managing your quote time strategy](https://support.toasttab.com/en/article/Managing-Your-Quote-Time-Strategy?lang=en_US)
- Oracle Simphony: [KDS basics](https://docs.oracle.com/cd/F32325_01/doc.192/f32331/c_kds_basics.htm)
- Throttling: [Checkmate](https://support.itsacheckmate.com/hc/en-us/articles/19166627767195-Order-Throttling), [ChowNow](https://get.chownow.com/restaurant-support/how-do-i-manage-order-volume-with-order-throttling-settings/), [XPR (prep-time capacity)](https://xprpos-help.freshdesk.com/support/solutions/articles/1070000076561-order-throttling), [Square community thread](https://community.squareup.com/t5/Food-Beverage/How-is-everyone-dealing-with-order-throttling-kitchen-capacities/m-p/802463), [Olo on catering capacity](https://www.olo.com/blog/the-catering-capacity-crunch-best-practices-to-prevent-kitchen-overload)
- Phone AI (vendor-written): [VoiceFleet: what actually works](https://dev.to/voicefleet/building-ai-phone-ordering-for-restaurants-what-actually-works-in-2026-1l63), [RingFoods: US restaurant phone AI in 2026](https://dev.to/ringfoods/us-restaurant-phone-ai-in-2026-whats-changed-and-whats-actually-working-5h3), [Maple: selecting voice AI](https://www.maple.inc/blog/voice-ai-ordering-solutions-restaurants), [Checkmate voice AI](https://www.itsacheckmate.com/solutions/voice-ai), [Square voice ordering (news)](https://tech.yahoo.com/ai/copilot/articles/square-debuts-voice-ordering-boosts-094857225.html)
