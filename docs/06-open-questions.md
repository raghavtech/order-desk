# 6. Open questions

Decisions to make before or during phase 1. Each has a recommendation; change it here when decided, and record the decision and date.

| # | Question | Options | Recommendation |
|---|---|---|---|
| 1 | **Standalone or POS add-on?** Is Order Desk the shop's order system, or does it feed an existing POS (Square, Toast, Clover)? | Standalone · add-on only · both | **Standalone first**, with an `OrderSink` adapter later. Many small shops have no POS or a basic one, and standalone lets us own the KDS experience. |
| 2 | **Who is the first pilot?** Cuisine and menu size decide the hard parts (modifiers, names, accents). | An Indian takeaway · pizza · café · grocery/deli | Pick one real shop and build its menu first. |
| 3 | **"Managing the customer in the restaurant"**: what does it cover beyond counter orders and pickup handover? | Walk-in waitlist with SMS "table ready" · dine-in tickets to the KDS · table management | Counter orders and pickup only for v1. Add a **waitlist** later if pilots ask. |
| 4 | **Local or hosted LLM for order understanding?** | Local llama3.2 3B · larger local model (8B) · hosted model for the action call | Start local, measure with evals, and switch only the action call if accuracy is under 95 %. |
| 5 | **Telephony provider and number.** | Twilio media streams · Vonage · SIP trunk (Telnyx) | **Twilio**: best documented, and per-minute cost is fine for a pilot. |
| 6 | **Payments.** | Pay at pickup only · payment links (Stripe / Square) · card terminal integration | Pay at pickup in v1. Payment links in phase 4. |
| 7 | **Single shop or multi-tenant SaaS?** | Self-hosted single shop · hosted multi-shop | Single shop, self-hosted (like ResolveDesk), with `locationId` on records so hosting later is possible. |
| 8 | **Languages.** | English · English + Spanish · per shop | English first. Design prompts and templates for translation. |
| 9 | **Call recording.** | Off · on with announcement | Off by default. Transcripts are kept regardless, for interaction records. |
| 10 | **Product name.** | Order Desk (working name) · … | Keep "Order Desk" until branding matters. |
| 11 | **Storage.** | SQLite · PostgreSQL · JSON files like ResolveDesk | **SQLite** (see design §3). |
