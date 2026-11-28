# Order Desk

Phone and counter order management for small restaurants and food stores, with an AI voice assistant that answers the phone.

In a small shop, one person at the front answers the phone, writes down orders, carries them to the kitchen, answers "is it ready?" calls and serves walk-in customers, all at once. Most orders come by phone and are picked up. Order Desk:

- **answers every call with a voice assistant** that takes pickup orders against the live menu, reads them back, quotes a realistic pickup time, answers questions, and hands off to a person with the transcript and cart when it should;
- **puts every order in one kitchen queue** on a kitchen display, sorted by when it's due, with modifiers and allergies impossible to miss;
- **gives the receptionist a console**: live calls (listen or take over), the order board, fast counter entry, and "ready" texts sent automatically;
- **shows the owner** missed calls, orders by channel, ticket times and quote accuracy.

It runs on one machine in the shop (local speech recognition, speech synthesis and LLM), so the kitchen keeps working without internet and running costs are just the phone line and SMS.

**Status:** design. No code yet.

## Documents

1. [Problem statement](docs/01-problem-statement.md): the business, what goes wrong, what we want, and success measures.
2. [How the industry builds this](docs/02-industry-landscape.md): POS, kitchen display, quote times and throttling, AI phone ordering, and the patterns we adopt.
3. [Requirements](docs/03-requirements.md): people, functional requirements with priorities, and non-functional requirements.
4. [Design](docs/04-design.md): architecture, components, data model, the call and order state machines, how the agent understands orders, quoting and capacity, screens, integrations, evaluation, security, and the delivery plan.
5. [What we reuse from ResolveDesk](docs/05-reuse-from-resolve-desk.md): the voice service, call handling, agent pattern, search, evals, auth and UI shell.
6. [Open questions](docs/06-open-questions.md): decisions still to make, each with a recommendation.

## Related

[ResolveDesk](https://github.com/raghavtech/resolve-desk) is the IT service desk this project borrows its voice assistant, AI agent pattern and web app shell from.
