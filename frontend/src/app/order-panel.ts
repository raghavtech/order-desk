import { Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import {
  AuthStore, CHANNEL_LABELS, LiveEvents, Order, OrderAction, OrderApi, OrderEvent, STATE_LABELS, clock, errorMessage, money, phone, when,
} from './api';

const EVENT_LABELS: Record<string, string> = {
  placed: 'Placed', started: 'Kitchen started', edited: 'Changed', ready: 'Ready', recalled: 'Recalled to the kitchen',
  'picked up': 'Picked up', cancelled: 'Cancelled', 'no-show': 'Marked not collected', paid: 'Paid at the counter',
  unpaid: 'Marked unpaid', fired: 'Sent to the kitchen', texted: 'Ready text sent', 'text failed': 'Ready text not sent',
};

/** One order in detail, with what can be done to it next. */
@Component({
  selector: 'app-order-panel',
  imports: [RouterLink],
  styles: [`
    :host { display: block; }
    .head { display: flex; justify-content: space-between; align-items: flex-start; gap: 10px; }
    .head h2 { font-size: 22px; margin: 0; }
    .lines { list-style: none; margin: 12px 0 0; padding: 0; }
    .lines li { display: grid; grid-template-columns: 32px minmax(0, 1fr) auto; gap: 2px 8px; padding: 6px 0; border-bottom: 1px solid var(--line); font-size: 14px; }
    .lines .sub { grid-column: 2 / 4; font-size: 13px; color: var(--muted); }
    .totals { display: grid; grid-template-columns: 1fr auto; gap: 2px 12px; font-size: 14px; margin-top: 8px; }
    .actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 14px; }
    .history { list-style: none; margin: 8px 0 0; padding: 0; font-size: 13px; }
    .history li { padding: 5px 0; border-bottom: 1px solid var(--line); }
    .history .detail { color: var(--muted); overflow-wrap: anywhere; }
    dl { display: grid; grid-template-columns: 90px minmax(0, 1fr); gap: 4px 10px; margin: 10px 0 0; font-size: 14px; }
    dt { color: var(--muted); }
    dd { margin: 0; overflow-wrap: anywhere; }
    .allergy-box { margin-top: 10px; padding: 8px 10px; border-radius: 6px; background: var(--bad-bg); color: var(--bad-ink); font-weight: 600; font-size: 14px; }
  `],
  template: `
    @if (order(); as o) {
      <div class="head">
        <div>
          <h2>#{{ o.number }} {{ o.customerName }}</h2>
          <div class="muted small">{{ channelLabels[o.channel] }} · placed {{ clock(o.placedAt) }}</div>
        </div>
        <button type="button" class="link" (click)="close.emit()" aria-label="Close">Close</button>
      </div>
      <div class="row" style="margin-top: 8px">
        <span class="tag" [class.warn]="o.state === 'SCHEDULED'" [class.ok]="o.state === 'READY' || o.state === 'PICKED_UP'" [class.bad]="o.state === 'CANCELLED' || o.state === 'NO_SHOW'">{{ stateLabels[o.state] }}</span>
        <span class="tag" [class.ok]="paid()" [class.plain]="!paid()">{{ paid() ? 'Paid' : 'Not paid' }}</span>
        @if (o.changedAt) { <span class="tag warn">Changed after the kitchen started</span> }
        @if (o.readySmsAt) { <span class="tag ok">Texted {{ clock(o.readySmsAt) }}</span> }
      </div>
      <dl>
        <dt>Pickup</dt><dd><b>{{ clock(o.promisedAt) }}</b>{{ o.requestedAt ? ' (requested)' : '' }}@if (o.state === 'SCHEDULED') { <span class="muted"> · to the kitchen at {{ clock(o.fireAt) }}</span> }</dd>
        @if (o.phone) { <dt>Phone</dt><dd><a [href]="'tel:' + o.phone">{{ phone(o.phone) }}</a></dd> }
        @if (o.notes) { <dt>Notes</dt><dd>{{ o.notes }}</dd> }
        @if (o.cancelReason) { <dt>Reason</dt><dd>{{ o.cancelReason }}</dd> }
      </dl>
      @if (o.allergyNote) {
        <div class="allergy-box">⚠ Allergy: {{ o.allergyNote }}
          @for (w of o.allergyWarnings; track w.line + w.allergen) { <div style="font-weight: 500">{{ w.message }}</div> }
        </div>
      }
      <ul class="lines">
        @for (l of o.lines; track l.id) {
          <li>
            <b class="num">{{ l.qty }}×</b><span>{{ l.name }}</span><span class="num">{{ fmt(l.lineTotalCents) }}</span>
            @if (l.modifiers.length || l.note) {
              <span class="sub">{{ mods(l.modifiers) }}@if (l.note) { {{ l.modifiers.length ? ' · ' : '' }}“{{ l.note }}” }</span>
            }
          </li>
        }
      </ul>
      <div class="totals">
        <span class="muted">Subtotal</span><span class="num">{{ fmt(o.subtotalCents) }}</span>
        @if (o.taxCents) { <span class="muted">Tax</span><span class="num">{{ fmt(o.taxCents) }}</span> }
        <b>Total</b><b class="num">{{ fmt(o.totalCents) }}</b>
      </div>

      @if (error(); as e) { <div class="notice bad" role="alert">{{ e }}</div> }
      <div class="actions">
        @switch (o.state) {
          @case ('SCHEDULED') { <button type="button" class="btn" [disabled]="busy()" (click)="act('START')">Start now</button> }
          @case ('PLACED') { <button type="button" class="btn" [disabled]="busy()" (click)="act('START')">Start</button>
            <button type="button" class="btn" [disabled]="busy()" (click)="act('READY')">Ready</button> }
          @case ('IN_PROGRESS') { <button type="button" class="btn primary" [disabled]="busy()" (click)="act('READY')">Ready</button> }
          @case ('READY') { <button type="button" class="btn primary" [disabled]="busy()" (click)="act('PICKED_UP')">Picked up</button>
            <button type="button" class="btn" [disabled]="busy()" (click)="act('RECALL')">Back to the kitchen</button>
            <button type="button" class="btn" [disabled]="busy()" (click)="act('NO_SHOW')">Not collected</button> }
          @case ('NO_SHOW') { <button type="button" class="btn" [disabled]="busy()" (click)="act('PICKED_UP')">Picked up after all</button> }
        }
        @if (o.state !== 'CANCELLED') {
          <button type="button" class="btn" [disabled]="busy()" (click)="act(paid() ? 'UNPAID' : 'PAID')">{{ paid() ? 'Mark unpaid' : 'Paid' }}</button>
        }
        @if (open()) {
          <a class="btn" [routerLink]="['/orders', o.id, 'edit']">Change</a>
          <button type="button" class="btn danger" [disabled]="busy()" (click)="cancel()">Cancel order</button>
        }
      </div>

      <h3 class="small-title muted" style="margin-top: 18px">History</h3>
      <ul class="history">
        @for (e of history(); track e.id) {
          <li><b>{{ label(e.type) }}</b> · {{ when(e.at) }} · {{ e.actorName ?? 'Order Desk' }}
            @if (e.detail) { <div class="detail">{{ e.detail }}</div> }</li>
        }
      </ul>
    }
  `,
})
export class OrderPanel {
  readonly orderId = input.required<string>();
  readonly close = output<void>();
  private readonly api = inject(OrderApi);
  private readonly auth = inject(AuthStore);
  private readonly live = inject(LiveEvents);
  readonly clock = clock;
  readonly phone = phone;
  readonly when = when;
  readonly stateLabels = STATE_LABELS;
  readonly channelLabels = CHANNEL_LABELS;

  readonly order = signal<Order | null>(null);
  readonly history = signal<OrderEvent[]>([]);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly paid = computed(() => ['PAID', 'PAID_AT_COUNTER'].includes(this.order()?.paymentState ?? ''));
  readonly open = computed(() => ['SCHEDULED', 'PLACED', 'IN_PROGRESS'].includes(this.order()?.state ?? ''));

  constructor() {
    // The order clicked is always loaded...
    effect(() => {
      const id = this.orderId();
      untracked(() => {
        this.order.set(null);
        this.error.set(null);
        void this.load(id);
      });
    });
    // ...and reloaded when someone else changes it.
    effect(() => {
      const last = this.live.lastOrder();
      const id = untracked(() => this.orderId());
      if (last && last.id === id) untracked(() => void this.load(id));
    });
  }

  private async load(id: string) {
    try {
      const [o, h] = await Promise.all([this.api.get(id), this.api.history(id)]);
      this.order.set(o);
      this.history.set(h.slice().reverse());
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  fmt(c: number) {
    return money(c, this.auth.currency());
  }

  mods(m: { name: string }[]) {
    return m.map((x) => x.name).join(', ');
  }

  label(t: string) {
    return EVENT_LABELS[t] ?? t;
  }

  async act(action: OrderAction, reason?: string) {
    this.busy.set(true);
    this.error.set(null);
    try {
      this.order.set(await this.api.act(this.orderId(), action, reason));
      this.history.set((await this.api.history(this.orderId())).reverse());
    } catch (e) {
      this.error.set(errorMessage(e));
    } finally {
      this.busy.set(false);
    }
  }

  cancel() {
    const o = this.order()!;
    const started = o.state === 'IN_PROGRESS';
    const reason = prompt(started ? 'The kitchen has started this order. Why is it being cancelled?' : `Cancel order #${o.number}? Optionally say why.`, '');
    if (reason === null) return;
    if (started && !reason.trim()) {
      this.error.set('Give a reason for cancelling an order the kitchen has started.');
      return;
    }
    void this.act('CANCEL', reason.trim());
  }
}
