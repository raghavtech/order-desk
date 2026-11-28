import { Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { AuthStore, CHANNEL_LABELS, CallApi, CallView, Callback, LiveEvents, Menu, MenuApi, Order, OrderApi, OrderState, clock, errorMessage, money, phone } from './api';
import { OrderPanel } from './order-panel';

interface Column {
  id: string;
  title: string;
  states: OrderState[];
}

const COLUMNS: Column[] = [
  { id: 'new', title: 'New', states: ['SCHEDULED', 'PLACED'] },
  { id: 'cooking', title: 'In progress', states: ['IN_PROGRESS'] },
  { id: 'ready', title: 'Ready', states: ['READY'] },
  { id: 'done', title: 'Done', states: ['PICKED_UP', 'CANCELLED', 'NO_SHOW'] },
];

/** The receptionist's order board: every order of the day by state, live. */
@Component({
  selector: 'app-board-page',
  imports: [RouterLink, OrderPanel],
  styles: [`
    .bar { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin-bottom: 12px; }
    .bar input[type=search] { width: 280px; }
    .layout { display: grid; grid-template-columns: minmax(0, 1fr); gap: 16px; align-items: start; }
    .layout.with-panel { grid-template-columns: minmax(0, 1fr) 380px; }
    @media (max-width: 1100px) { .layout.with-panel { grid-template-columns: minmax(0, 1fr); } }
    .cols { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
    @media (max-width: 900px) { .cols { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
    .col { background: var(--surface-2); border-radius: 10px; padding: 8px; min-height: 160px; }
    .col h2 { font-size: 13px; text-transform: uppercase; letter-spacing: .05em; color: var(--muted); margin: 2px 4px 8px; }
    .cards { display: flex; flex-direction: column; gap: 6px; }
    .ocard { text-align: left; font: inherit; color: var(--ink); background: var(--surface); border: 1px solid var(--line); border-radius: 8px;
      padding: 8px 10px; cursor: pointer; display: flex; flex-direction: column; gap: 2px; }
    .ocard:hover { border-color: var(--line-strong); }
    .ocard.sel { border-color: var(--accent); box-shadow: 0 0 0 2px var(--accent-soft); }
    .ocard.flash { animation: flash 1.6s ease-out; }
    @keyframes flash { from { box-shadow: 0 0 0 4px var(--accent); } to { box-shadow: 0 0 0 0 transparent; } }
    @media (prefers-reduced-motion: reduce) { .ocard.flash { animation: none; } }
    .ocard .top { display: flex; justify-content: space-between; gap: 8px; align-items: baseline; }
    .ocard .top b { font-size: 15px; }
    .ocard .sub { font-size: 12px; color: var(--muted); display: flex; gap: 8px; flex-wrap: wrap; }
    .ocard.dim { opacity: .65; }
    .late { color: var(--bad-ink); font-weight: 650; }
    .eighty6 { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; margin-top: 16px; font-size: 13px; }
    .panel { position: sticky; top: 16px; }
    .panel .card { margin-top: 0; max-height: calc(100vh - 32px); overflow-y: auto; }
    .calls { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 10px; margin-bottom: 14px; }
    .callcard { background: var(--surface); border: 1px solid var(--line); border-radius: 10px; padding: 10px 12px; display: flex; flex-direction: column; gap: 4px; }
    .callcard.handoff { border-color: var(--bad-ink); box-shadow: 0 0 0 3px var(--bad-bg); animation: ring 1.2s ease-in-out infinite; }
    @keyframes ring { 50% { box-shadow: 0 0 0 6px var(--bad-bg); } }
    @media (prefers-reduced-motion: reduce) { .callcard.handoff { animation: none; } }
    .callcard .top { display: flex; justify-content: space-between; gap: 8px; align-items: baseline; }
    .callcard .said { font-size: 13px; color: var(--muted); font-style: italic; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .callcard .cart { font-size: 13px; }
    .callbacks { display: flex; flex-direction: column; gap: 6px; margin-bottom: 14px; }
    .cb { display: flex; gap: 10px; align-items: center; background: var(--warn-bg); color: var(--warn-ink); border-radius: 8px; padding: 8px 12px; font-size: 14px; flex-wrap: wrap; }
  `],
  template: `
    <div class="page wide" style="max-width: none">
      <div class="page-head">
        <div>
          <h1>Orders</h1>
          <p class="muted lead">Today's orders, live. {{ counts() }}</p>
        </div>
        <a class="btn primary" routerLink="/orders/new">New order</a>
      </div>
      @if (notice(); as n) { <div class="notice ok" role="status">{{ n }}</div> }
      @if (error(); as e) { <div class="notice bad" role="alert">{{ e }}</div> }
      @if (!live.connected()) { <div class="notice warn" role="status">Reconnecting to live updates…</div> }

      @if (calls().length) {
        <section aria-label="Live calls">
          <h2 class="small-title muted" style="margin: 4px 0 8px">Live calls · {{ calls().length }}</h2>
          <div class="calls">
            @for (c of calls(); track c.id) {
              <div class="callcard" [class.handoff]="c.stage === 'HANDOFF'">
                <div class="top"><b>{{ c.callerPhone ? phone(c.callerPhone) : 'No caller ID' }}@if (c.channel === 'TEST_LINE') { <span class="tag plain">test line</span> }</b><span class="muted small num">{{ duration(c.startedAt) }}</span></div>
                @if (c.stage === 'HANDOFF') { <span class="tag bad-soft" style="align-self: flex-start">Wants a person · {{ c.handoffReason }}</span> }
                @else { <span class="muted small">{{ c.customerName ? c.customerName + ' · ' : '' }}{{ stage(c.stage) }}</span> }
                @if (lastCaller(c); as said) { <span class="said">“{{ said }}”</span> }
                @if (c.cart.length) { <span class="cart">{{ c.cart.join('; ') }} · <b>{{ fmt(c.totalCents) }}</b></span> }
                <div class="row" style="margin-top: 4px">
                  <button type="button" class="btn" [class.primary]="c.stage === 'HANDOFF'" (click)="takeOver(c)">{{ c.stage === 'HANDOFF' ? 'Pick up' : 'Take over' }}</button>
                </div>
              </div>
            }
          </div>
        </section>
      }
      @if (callbacks().length) {
        <section class="callbacks" aria-label="Callbacks">
          @for (b of callbacks(); track b.id) {
            <div class="cb">
              <b>Call back {{ b.name ? b.name + ' on ' : '' }}{{ b.phone ? phone(b.phone) : 'no number' }}</b>
              <span>{{ b.reason }} · {{ clock(b.createdAt) }}</span>
              <span class="grow"></span>
              @if (b.phone) { <a class="btn" [href]="'tel:' + b.phone">Call</a> }
              <button type="button" class="btn" (click)="callbackDone(b)">Done</button>
            </div>
          }
        </section>
      }

      <div class="bar">
        <input #q type="search" placeholder="Find by name, number or phone" aria-label="Find an order" [value]="query()" (input)="query.set(q.value)" />
      </div>

      <div class="layout" [class.with-panel]="selected()">
        <div class="cols">
          @for (c of columns(); track c.id) {
            <section class="col" [attr.aria-label]="c.title">
              <h2>{{ c.title }} · {{ c.orders.length }}</h2>
              <div class="cards">
                @for (o of c.orders; track o.id) {
                  <button type="button" class="ocard" [class.sel]="selected() === o.id" [class.flash]="highlight() === o.id"
                    [class.dim]="o.state === 'SCHEDULED' || c.id === 'done'" (click)="selected.set(o.id)">
                    <span class="top"><b>#{{ o.number }} {{ o.customerName }}</b><span class="num">{{ fmt(o.totalCents) }}</span></span>
                    @if (o.day !== today()) { <span class="tag warn" style="align-self: flex-start">{{ dayLabel(o.day) }}</span> }
                    <span class="sub">
                      <span [class.late]="isLate(o)">{{ timeLabel(o) }}</span>
                      <span>{{ channelLabels[o.channel] }}</span>
                      <span>{{ itemCount(o) }} item{{ itemCount(o) === 1 ? '' : 's' }}</span>
                      @if (o.paymentState === 'PAID_AT_COUNTER' || o.paymentState === 'PAID') { <span class="tag ok">Paid</span> }
                      @if (o.allergyNote) { <span class="tag bad-soft">Allergy</span> }
                      @if (o.readySmsAt && o.state === 'READY') { <span class="tag ok" title="The customer was texted">Texted</span> }
                      @if (o.state === 'CANCELLED') { <span class="tag bad-soft">Cancelled</span> }
                      @if (o.state === 'NO_SHOW') { <span class="tag bad-soft">Not collected</span> }
                      @if (o.state === 'SCHEDULED') { <span class="tag warn">Later</span> }
                    </span>
                  </button>
                } @empty {
                  <p class="muted small" style="margin: 4px">None</p>
                }
              </div>
            </section>
          }
        </div>
        @if (selected(); as id) {
          <aside class="panel" aria-label="Order details">
            <section class="card"><app-order-panel [orderId]="id" (close)="selected.set(null)" /></section>
          </aside>
        }
      </div>

      @if (out().length) {
        <div class="eighty6" aria-label="Out of stock">
          <b>86:</b>
          @for (i of out(); track i.id) {
            <span class="chip" style="display: inline-flex; gap: 8px; align-items: center">{{ i.name }}
              <button type="button" class="link" (click)="backInStock(i.id)">back in stock</button></span>
          }
        </div>
      }
    </div>
  `,
})
export class BoardPage {
  private readonly api = inject(OrderApi);
  private readonly callApi = inject(CallApi);
  private readonly router = inject(Router);
  readonly phone = phone;
  readonly clock = clock;
  readonly calls = signal<CallView[]>([]);
  readonly callbacks = signal<Callback[]>([]);
  private readonly menuApi = inject(MenuApi);
  private readonly auth = inject(AuthStore);
  readonly live = inject(LiveEvents);
  readonly channelLabels = CHANNEL_LABELS;

  readonly orders = signal<Order[]>([]);
  readonly menu = signal<Menu | null>(null);
  readonly query = signal('');
  readonly selected = signal<string | null>(null);
  readonly highlight = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly error = signal<string | null>(null);
  readonly now = signal(Date.now());

  readonly filtered = computed(() => {
    const q = this.query().trim().toLowerCase().replace(/^#/, '');
    if (!q) return this.orders();
    const digits = q.replace(/\D/g, '');
    return this.orders().filter((o) => o.customerName.toLowerCase().includes(q) || String(o.number) === q
      || (digits.length >= 3 && (o.phone ?? '').includes(digits)));
  });
  readonly columns = computed(() => COLUMNS.map((c) => ({
    ...c,
    orders: this.filtered().filter((o) => c.states.includes(o.state))
      .sort((a, b) => c.id === 'done' ? (b.updatedAt - a.updatedAt) : (a.promisedAt - b.promisedAt)),
  })));
  readonly counts = computed(() => {
    const open = this.orders().filter((o) => ['SCHEDULED', 'PLACED', 'IN_PROGRESS'].includes(o.state)).length;
    const ready = this.orders().filter((o) => o.state === 'READY').length;
    return `${open} in the kitchen, ${ready} waiting for pickup.`;
  });
  readonly out = computed(() => this.menu()?.items.filter((i) => !i.available) ?? []);

  constructor() {
    const state = this.router.currentNavigation()?.extras.state ?? history.state;
    if (state?.notice) this.notice.set(state.notice);
    if (state?.highlight) this.highlight.set(state.highlight);
    effect(() => {
      this.live.orders();
      untracked(() => void this.load());
    });
    effect(() => {
      this.live.menu();
      untracked(() => void this.menuApi.menu().then((m) => this.menu.set(m), () => {}));
    });
    effect(() => {
      this.live.calls();
      untracked(() => void this.loadCalls());
    });
    const t = setInterval(() => this.now.set(Date.now()), 1000);
    inject(DestroyRef).onDestroy(() => clearInterval(t));
  }

  private async load() {
    try {
      this.orders.set(await this.api.board());
      this.error.set(null);
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  private async loadCalls() {
    try {
      const [c, b] = await Promise.all([this.callApi.live(), this.callApi.callbacks()]);
      this.calls.set(c);
      this.callbacks.set(b.filter((x) => !x.doneAt));
    } catch {
      // The orders still show; calls refresh on the next event.
    }
  }

  /** The shop's date as orders record it (yyyy-mm-dd), from this screen's clock. */
  today() {
    const d = new Date(this.now());
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  }

  dayLabel(day: string) {
    const y = new Date(this.now() - 86_400_000);
    const yesterday = `${y.getFullYear()}-${String(y.getMonth() + 1).padStart(2, '0')}-${String(y.getDate()).padStart(2, '0')}`;
    return day === yesterday ? 'From yesterday' : 'From ' + new Date(day + 'T12:00').toLocaleDateString([], { month: 'short', day: 'numeric' });
  }

  duration(from: number) {
    const s = Math.max(0, Math.floor((this.now() - from) / 1000));
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
  }

  stage(s: string) {
    return ({ LANGUAGE: 'choosing a language', ORDERING: 'ordering', NAME: 'giving a name', PHONE: 'confirming the number', PHONE_NUMBER: 'giving a number',
      ALLERGY: 'allergies', TIME: 'pickup time', READBACK: 'confirming the order', PLACED: 'order placed', STATUS_NUMBER: 'checking an order' } as Record<string, string>)[s] ?? s.toLowerCase();
  }

  lastCaller(c: CallView) {
    for (let i = c.turns.length - 1; i >= 0; i--) if (c.turns[i].speaker === 'CALLER') return c.turns[i].text;
    return null;
  }

  async takeOver(c: CallView) {
    try {
      await this.callApi.takeOver(c.id);
      await this.router.navigate(['/orders/new'], { queryParams: { call: c.id } });
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  async callbackDone(b: Callback) {
    try {
      await this.callApi.callbackDone(b.id);
      await this.loadCalls();
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  fmt(c: number) {
    return money(c, this.auth.currency());
  }

  itemCount(o: Order) {
    return o.lines.reduce((s, l) => s + l.qty, 0);
  }

  isLate(o: Order) {
    const limit = ((this.auth.me() || null)?.uncollectedAfterMinutes ?? 60) * 60_000;
    if (o.state === 'READY') return this.now() - (o.readyAt ?? this.now()) > limit;
    return ['PLACED', 'IN_PROGRESS'].includes(o.state) && this.now() > o.promisedAt;
  }

  timeLabel(o: Order) {
    switch (o.state) {
      case 'READY': return this.isLate(o) ? `Ready since ${clock(o.readyAt!)}` : `Ready ${clock(o.readyAt!)}`;
      case 'PICKED_UP': return `Picked up ${clock(o.pickedUpAt!)}`;
      case 'CANCELLED': return `Was due ${clock(o.promisedAt)}`;
      case 'NO_SHOW': return `Ready ${clock(o.readyAt ?? o.promisedAt)}`;
      default: return this.isLate(o) ? `Late · due ${clock(o.promisedAt)}` : `Due ${clock(o.promisedAt)}`;
    }
  }

  async backInStock(id: string) {
    try {
      await this.menuApi.setItemAvailable(id, true);
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }
}
