import { Component, computed, effect, inject, input, signal, untracked, viewChild } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import {
  AuthStore, CallApi, CartLine, Channel, Draft, LiveEvents, Menu, MenuApi, MenuItem, Order, OrderApi, Priced, Quote, clock, errorMessage, money,
} from './api';
import { ChoiceDialog } from './choice-dialog';

/**
 * Counter and phone order entry: tap items, pick their choices, and see the price and the pickup time update as the
 * order is built. The server prices and quotes every change, so what's shown is what will be placed.
 */
@Component({
  selector: 'app-order-entry-page',
  imports: [ChoiceDialog, RouterLink],
  styles: [`
    .layout { display: grid; grid-template-columns: minmax(0, 1fr) 400px; gap: 20px; align-items: start; }
    @media (max-width: 1000px) { .layout { grid-template-columns: minmax(0, 1fr); } }
    .cats { display: flex; flex-wrap: wrap; gap: 6px; margin: 4px 0 12px; }
    .cats .chip { padding: 5px 12px; font-size: 14px; }
    .tiles { display: grid; grid-template-columns: repeat(auto-fill, minmax(160px, 1fr)); gap: 8px; }
    .tile { text-align: left; font: inherit; padding: 10px 12px; min-height: 72px; border: 1px solid var(--line); border-radius: 10px;
      background: var(--surface); color: var(--ink); cursor: pointer; display: flex; flex-direction: column; justify-content: space-between; gap: 4px; }
    .tile:hover:not(:disabled) { border-color: var(--accent); }
    .tile:disabled { opacity: .5; cursor: not-allowed; }
    .tile b { font-weight: 600; font-size: 14px; line-height: 1.25; }
    .tile .meta { display: flex; justify-content: space-between; font-size: 13px; color: var(--muted); }
    .cart { position: sticky; top: 16px; }
    .cart .card { margin-top: 0; }
    .lines { list-style: none; margin: 0; padding: 0; }
    .lines li { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; gap: 4px 10px; padding: 8px 0; border-bottom: 1px solid var(--line); }
    .lines li.bad { box-shadow: inset 3px 0 0 var(--bad-ink); padding-left: 8px; }
    .lines .qty { display: inline-flex; flex-direction: column; align-items: center; gap: 2px; }
    .lines .qty button { width: 26px; height: 22px; padding: 0; line-height: 1; font-size: 15px; }
    .lines .mods { font-size: 13px; color: var(--muted); }
    .lines .problem { font-size: 13px; color: var(--bad-ink); grid-column: 2 / 4; }
    .totals { display: grid; grid-template-columns: 1fr auto; gap: 2px 12px; font-size: 14px; margin-top: 10px; }
    .totals .total { font-size: 17px; font-weight: 650; }
    .quote { margin: 12px 0 0; padding: 10px 12px; border-radius: 8px; background: var(--accent-soft); font-size: 14px; }
    .quote.warn { background: var(--warn-bg); color: var(--warn-ink); }
    .quote b { font-size: 18px; }
    .form { display: flex; flex-direction: column; gap: 10px; margin-top: 14px; }
    .warn-line { color: var(--bad-ink); font-size: 13px; font-weight: 550; }
  `],
  template: `
    <div class="page wide">
      <div class="page-head">
        <div>
          <p class="crumbs" style="margin: 0 0 4px; font-size: 13px"><a routerLink="/board">Orders</a></p>
          <h1>{{ editing() ? 'Change order #' + editing()!.number : 'New order' }}</h1>
          @if (fromCall()) { <p class="muted lead" style="margin: 0">From the phone assistant: the caller's order so far. Confirm it with them and place it.</p> }
        </div>
      </div>
      @if (error(); as e) { <div class="notice bad" role="alert">{{ e }}</div> }

      @if (menu(); as m) {
        @if (!m.items.length) {
          <section class="card empty"><h2>No menu yet</h2><p>Set up the menu before taking orders.</p><a class="btn primary" routerLink="/menu">Open the menu</a></section>
        } @else {
          <div class="layout">
            <section aria-label="Menu">
              <div class="row">
                <input #q type="search" class="grow" placeholder="Find an item: name or what customers call it" aria-label="Find an item" [value]="query()" (input)="query.set(q.value)" (keydown.enter)="addFirst($event)" />
              </div>
              <div class="cats" role="group" aria-label="Categories">
                <button type="button" class="chip" [class.on]="!category()" (click)="category.set(null)">All</button>
                @for (c of m.categories; track c.id) {
                  <button type="button" class="chip" [class.on]="category() === c.id" (click)="category.set(c.id)">{{ c.name }}</button>
                }
              </div>
              <div class="tiles">
                @for (i of tiles(); track i.id) {
                  <button type="button" class="tile" [disabled]="!i.available" (click)="choose(i)" [attr.aria-label]="i.name + ', ' + fmt(i.priceCents) + (i.available ? '' : ', out of stock')">
                    <b>{{ i.name }}</b>
                    <span class="meta"><span>{{ fmt(i.priceCents) }}</span>@if (!i.available) { <span class="tag bad-soft">86</span> } @else if (needsChoice(i)) { <span>choose ›</span> }</span>
                  </button>
                } @empty {
                  <p class="muted">Nothing matches.</p>
                }
              </div>
            </section>

            <aside class="cart" aria-label="Order">
              <section class="card">
                <div class="card-head" style="margin-bottom: 4px">
                  <h2>Order</h2>
                  <div class="seg" role="group" aria-label="How the order came in">
                    <button type="button" [class.on]="channel() === 'COUNTER'" [attr.aria-pressed]="channel() === 'COUNTER'" (click)="channel.set('COUNTER')">Counter</button>
                    <button type="button" [class.on]="channel() === 'STAFF_PHONE'" [attr.aria-pressed]="channel() === 'STAFF_PHONE'" (click)="channel.set('STAFF_PHONE')">Phone</button>
                  </div>
                </div>
                @if (!lines().length) {
                  <p class="muted small">Tap items on the left to add them.</p>
                }
                <ul class="lines">
                  @for (l of lines(); track $index; let i = $index) {
                    <li [class.bad]="problemsFor(i).length">
                      <span class="qty">
                        <button type="button" class="btn" (click)="bump(i, 1)" [attr.aria-label]="'One more ' + name(l.itemId)">+</button>
                        <b class="num">{{ l.qty }}</b>
                        <button type="button" class="btn" (click)="bump(i, -1)" [attr.aria-label]="'One fewer ' + name(l.itemId)">−</button>
                      </span>
                      <div>
                        <button type="button" class="link" style="color: var(--ink); font-weight: 600; text-align: left" (click)="editLine(i)">{{ name(l.itemId) }}</button>
                        @if (priced()?.lines?.[i]; as p) {
                          @if (p.modifiers.length) { <div class="mods">{{ modNames(p.modifiers) }}</div> }
                        }
                        @if (l.note) { <div class="mods">“{{ l.note }}”</div> }
                      </div>
                      <span class="num">{{ priced()?.lines?.[i] ? fmt(priced()!.lines[i].lineTotalCents) : '' }}</span>
                      @for (p of problemsFor(i); track p.code + (p.groupId ?? '')) { <span class="problem">{{ p.message }}</span> }
                      @for (w of warningsFor(i); track w.allergen) { <span class="problem">⚠ {{ w.message }}</span> }
                    </li>
                  }
                </ul>
                @if (priced(); as p) {
                  @if (lines().length) {
                    <div class="totals">
                      <span class="muted">Subtotal</span><span class="num">{{ fmt(p.subtotalCents) }}</span>
                      @if (p.taxCents) { <span class="muted">Tax</span><span class="num">{{ fmt(p.taxCents) }}</span> }
                      <span class="total">Total</span><span class="total num">{{ fmt(p.totalCents) }}</span>
                    </div>
                  }
                }

                <div class="form">
                  <div class="grid2">
                    <label class="stack">Phone{{ channel() === 'STAFF_PHONE' ? '' : ' (optional)' }}
                      <input #ph type="tel" autocomplete="off" [value]="phone()" (input)="phone.set(ph.value)" (blur)="lookup()" />
                    </label>
                    <label class="stack">Name
                      <input #nm type="text" autocomplete="off" [value]="customerName()" (input)="customerName.set(nm.value)" />
                    </label>
                  </div>
                  @if (known(); as k) { <span class="muted small">Returning customer · {{ k }}</span> }
                  <label class="stack">Allergies
                    <input #al type="text" placeholder="Ask: any allergies?" [value]="allergyNote()" (input)="allergyNote.set(al.value)" />
                  </label>
                  <label class="stack">Order notes
                    <input #nt type="text" [value]="notes()" (input)="notes.set(nt.value)" />
                  </label>
                  <div class="row">
                    <div class="seg" role="group" aria-label="Pickup">
                      <button type="button" [class.on]="!later()" [attr.aria-pressed]="!later()" (click)="later.set(false)">As soon as possible</button>
                      <button type="button" [class.on]="later()" [attr.aria-pressed]="later()" (click)="later.set(true)">Later today</button>
                    </div>
                    @if (later()) {
                      <input #tm type="time" aria-label="Pickup time" [value]="laterTime()" (change)="laterTime.set(tm.value)" />
                    }
                  </div>
                </div>

                @if (quote(); as q) {
                  <div class="quote" [class.warn]="q.requestedFits === false" role="status">
                    Pickup <b>{{ clock(q.promisedAt) }}</b>@if (q.scheduled) { <span class="muted"> · goes to the kitchen at {{ clock(q.fireAt) }}</span> }
                    @if (q.requestedFits === false) { <div>{{ q.message }}</div> }
                  </div>
                }
                @if (placeProblem(); as pp) { <p class="warn-line" role="alert">{{ pp }}</p> }

                <div class="row" style="margin-top: 14px">
                  <button type="button" class="btn primary grow" style="padding: 10px; font-size: 16px" [disabled]="busy() || !ready()" (click)="place()">
                    {{ busy() ? 'Placing…' : editing() ? 'Save changes' : 'Place order' }}{{ !busy() && priced()?.totalCents ? ' · ' + fmt(priced()!.totalCents) : '' }}
                  </button>
                  @if (lines().length && !editing()) { <button type="button" class="btn" (click)="clear()">Clear</button> }
                </div>
              </section>
            </aside>
          </div>
          <app-choice-dialog #choice [menu]="m" [currency]="auth.currency()" (done)="chosen($event)" (closed)="0" />
        }
      } @else if (!error()) {
        <p class="muted">Loading…</p>
      }
    </div>
  `,
})
export class OrderEntryPage {
  /** The order being changed, from the route; absent for a new order. */
  readonly id = input<string>();
  /** A phone call taken over from the assistant: its cart and caller fill the order. */
  readonly call = input<string>();
  readonly auth = inject(AuthStore);
  private readonly menuApi = inject(MenuApi);
  private readonly orders = inject(OrderApi);
  private readonly calls = inject(CallApi);
  readonly fromCall = signal(false);
  private readonly live = inject(LiveEvents);
  private readonly router = inject(Router);
  readonly clock = clock;
  private readonly choice = viewChild<ChoiceDialog>('choice');

  readonly menu = signal<Menu | null>(null);
  readonly editing = signal<Order | null>(null);
  readonly query = signal('');
  readonly category = signal<string | null>(null);
  readonly lines = signal<CartLine[]>([]);
  readonly channel = signal<Channel>('COUNTER');
  readonly phone = signal('');
  readonly customerName = signal('');
  readonly allergyNote = signal('');
  readonly notes = signal('');
  readonly later = signal(false);
  readonly laterTime = signal('');
  readonly known = signal<string | null>(null);
  readonly priced = signal<Priced | null>(null);
  readonly quote = signal<Quote | null>(null);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  readonly tiles = computed(() => {
    const m = this.menu();
    if (!m) return [];
    const q = this.query().trim().toLowerCase();
    const cat = this.category();
    return m.items.filter((i) => (!cat || i.categoryId === cat)
      && (!q || i.name.toLowerCase().includes(q) || i.aliases.some((a) => a.includes(q))));
  });

  readonly requestedAt = computed(() => {
    if (!this.later() || !this.laterTime()) return null;
    const [h, mi] = this.laterTime().split(':').map(Number);
    const d = new Date();
    d.setHours(h, mi, 0, 0);
    return d.getTime();
  });

  readonly draft = computed<Draft>(() => ({
    lines: this.lines(), customerName: this.customerName().trim(), phone: this.phone().trim(), allergyNote: this.allergyNote().trim(),
    notes: this.notes().trim(), requestedAt: this.requestedAt(), channel: this.channel(),
  }));

  readonly placeProblem = computed(() => {
    if (!this.lines().length) return null;
    if (this.later() && !this.laterTime()) return 'Choose a pickup time.';
    if (this.later() && this.requestedAt()! < Date.now()) return 'That time has passed. Choose a later one.';
    return null;
  });

  readonly ready = computed(() => {
    const p = this.priced();
    return !!p && this.lines().length > 0 && p.problems.length === 0 && !!this.customerName().trim()
      && (this.channel() === 'COUNTER' || !!this.phone().trim()) && !this.placeProblem();
  });

  private timer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    effect(() => {
      this.live.menu();
      untracked(() => void this.menuApi.menu().then((m) => this.menu.set(m), (e) => this.error.set(errorMessage(e))));
    });
    // Re-price and re-quote shortly after each change, and when the menu changes (an item may have been 86'd).
    effect(() => {
      const d = this.draft();
      this.menu();
      untracked(() => this.schedule(d));
    });
    effect(() => {
      const id = this.id();
      if (id) untracked(() => void this.loadOrder(id));
    });
    effect(() => {
      const call = this.call();
      if (call) untracked(() => void this.loadCall(call));
    });
  }

  private async loadOrder(id: string) {
    try {
      const o = await this.orders.get(id);
      this.editing.set(o);
      this.lines.set(o.lines.map((l) => ({ itemId: l.itemId, qty: l.qty, modifierIds: l.modifiers.map((m) => m.id), note: l.note })));
      this.channel.set(o.channel === 'COUNTER' ? 'COUNTER' : 'STAFF_PHONE');
      this.phone.set(o.phone ?? '');
      this.customerName.set(o.customerName);
      this.allergyNote.set(o.allergyNote);
      this.notes.set(o.notes);
      if (o.requestedAt) {
        this.later.set(true);
        const d = new Date(o.requestedAt);
        this.laterTime.set(`${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`);
      }
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  private async loadCall(id: string) {
    try {
      const d = await this.calls.draft(id);
      this.lines.set(d.lines);
      this.channel.set('STAFF_PHONE');
      this.phone.set(d.phone ?? '');
      this.customerName.set(d.customerName ?? '');
      this.allergyNote.set(d.allergyNote ?? '');
      this.fromCall.set(true);
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  private schedule(d: Draft) {
    if (this.timer) clearTimeout(this.timer);
    if (!d.lines.length) {
      this.priced.set(null);
      this.quote.set(null);
      return;
    }
    this.timer = setTimeout(async () => {
      try {
        const r = await this.orders.check(d, this.editing()?.id);
        this.priced.set(r.priced);
        this.quote.set(r.quote);
      } catch (e) {
        this.error.set(errorMessage(e));
      }
    }, 200);
  }

  fmt(c: number) {
    return money(c, this.auth.currency());
  }

  name(itemId: string) {
    return this.menu()?.items.find((i) => i.id === itemId)?.name ?? 'Removed item';
  }

  modNames(mods: { name: string }[]) {
    return mods.map((m) => m.name).join(', ');
  }

  problemsFor(i: number) {
    return this.priced()?.problems.filter((p) => p.line === i) ?? [];
  }

  warningsFor(i: number) {
    return this.priced()?.warnings.filter((w) => w.line === i) ?? [];
  }

  /** Whether an item needs a choice made before it can be ordered, such as a spice level. */
  needsChoice(item: MenuItem) {
    const groups = this.menu()?.groups ?? [];
    return item.groupIds.some((id) => (groups.find((g) => g.id === id)?.minChoices ?? 0) > 0);
  }

  choose(item: MenuItem) {
    if (this.needsChoice(item)) {
      this.choice()?.open(item);
      return;
    }
    // Items with nothing to choose go straight in, and a second tap adds one more. Optional extras are added by
    // tapping the line in the order.
    const idx = this.lines().findIndex((l) => l.itemId === item.id && !l.note);
    if (idx >= 0) this.bump(idx, 1);
    else this.lines.update((ls) => [...ls, { itemId: item.id, qty: 1, modifierIds: [], note: '' }]);
  }

  addFirst(e: Event) {
    e.preventDefault();
    const first = this.tiles().find((i) => i.available);
    if (first) {
      this.choose(first);
      this.query.set('');
    }
  }

  chosen(e: { line: CartLine; index: number | null }) {
    if (e.index != null) this.lines.update((ls) => ls.map((l, i) => (i === e.index ? e.line : l)));
    else this.lines.update((ls) => [...ls, e.line]);
  }

  editLine(i: number) {
    const l = this.lines()[i];
    const item = this.menu()?.items.find((x) => x.id === l.itemId);
    if (item) this.choice()?.open(item, l, i);
  }

  bump(i: number, by: number) {
    this.lines.update((ls) => ls.map((l, j) => (j === i ? { ...l, qty: l.qty + by } : l)).filter((l) => l.qty > 0));
  }

  clear() {
    this.lines.set([]);
    this.customerName.set('');
    this.phone.set('');
    this.allergyNote.set('');
    this.notes.set('');
    this.later.set(false);
    this.known.set(null);
  }

  async lookup() {
    const p = this.phone().trim();
    if (p.replace(/\D/g, '').length < 7) return;
    try {
      const c = await this.orders.customer(p);
      if (c) {
        if (!this.customerName().trim()) this.customerName.set(c.name);
        this.known.set(`${c.orderCount} order${c.orderCount === 1 ? '' : 's'} before`);
      } else {
        this.known.set(null);
      }
    } catch {
      // Lookup is a convenience; a bad number is reported when the order is placed.
    }
  }

  async place() {
    this.busy.set(true);
    this.error.set(null);
    try {
      const ed = this.editing();
      const o = ed ? await this.orders.edit(ed.id, this.draft()) : await this.orders.place(this.draft());
      await this.router.navigate(['/board'], { state: { notice: ed ? `Saved order #${o.number}.` : `Order #${o.number} for ${o.customerName} · pickup ${clock(o.promisedAt)}.`, highlight: o.id } });
    } catch (e) {
      this.error.set(errorMessage(e));
    } finally {
      this.busy.set(false);
    }
  }
}
