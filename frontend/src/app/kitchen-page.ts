import { Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, AuthStore, CHANNEL_LABELS, LiveEvents, Menu, MenuApi, Order, OrderAction, OrderApi, clock, errorMessage } from './api';

const SOUND_KEY = 'orderdesk.kds.sound';
const STATION_KEY = 'orderdesk.kds.station';

/**
 * The kitchen display: one ticket per order, in due-time order, readable from across the kitchen. Each screen can
 * show every station (expo) or just one, such as the tandoor. New and changed tickets flash and chime.
 */
@Component({
  selector: 'app-kitchen-page',
  imports: [RouterLink],
  styles: [`
    :host { display: block; min-height: 100vh; background: var(--bg); }
    .top { display: flex; align-items: center; gap: 14px; padding: 10px 16px; border-bottom: 1px solid var(--line); background: var(--surface); flex-wrap: wrap; }
    .top h1 { font-size: 18px; margin: 0; }
    .top .clock { font-size: 22px; font-weight: 700; font-variant-numeric: tabular-nums; }
    .top select { font-size: 15px; }
    .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(270px, 1fr)); gap: 12px; padding: 14px 16px 90px; align-items: start; }
    .ticket { background: var(--surface); border: 2px solid var(--line); border-radius: 12px; overflow: hidden; display: flex; flex-direction: column; }
    .ticket.new { animation: pulse-border 2.4s ease-out; }
    @keyframes pulse-border { 0%, 40% { border-color: var(--accent); box-shadow: 0 0 0 6px var(--accent-soft); } 100% { border-color: var(--line); box-shadow: none; } }
    @media (prefers-reduced-motion: reduce) { .ticket.new { animation: none; border-color: var(--accent); } }
    .ticket.sched { opacity: .6; }
    .ticket.cooking { border-color: var(--accent); }
    .thead { display: flex; justify-content: space-between; align-items: baseline; padding: 10px 12px 6px; gap: 8px; }
    .thead .num { font-size: 26px; font-weight: 800; letter-spacing: -.02em; }
    .timer { font-size: 22px; font-weight: 800; font-variant-numeric: tabular-nums; padding: 2px 8px; border-radius: 6px; }
    .timer.ok { background: var(--accent-soft); color: var(--ok); }
    .timer.close { background: var(--warn-bg); color: var(--warn-ink); }
    .timer.late { background: var(--bad-ink); color: #fff; }
    .who { padding: 0 12px 8px; font-size: 15px; color: var(--muted); display: flex; justify-content: space-between; gap: 8px; }
    .changed { background: var(--warn-bg); color: var(--warn-ink); font-weight: 800; text-align: center; padding: 4px; letter-spacing: .08em; }
    .allergy { background: var(--bad-ink); color: #fff; font-weight: 800; padding: 6px 12px; font-size: 16px; }
    ul { list-style: none; margin: 0; padding: 4px 12px 10px; flex: 1; }
    li { padding: 6px 0; border-bottom: 1px dashed var(--line); font-size: 19px; line-height: 1.3; }
    li:last-child { border-bottom: 0; }
    li .q { font-weight: 800; margin-right: 6px; }
    li .n { font-weight: 650; }
    li .st { font-size: 12px; color: var(--muted); margin-left: 6px; text-transform: uppercase; letter-spacing: .05em; }
    li .m { display: block; font-size: 17px; padding-left: 26px; color: var(--ink); }
    li .m.hot { color: var(--bad-ink); font-weight: 700; }
    li .note { display: block; padding-left: 26px; font-size: 16px; font-style: italic; color: var(--warn-ink); }
    li.other { opacity: .45; font-size: 15px; }
    .onote { padding: 0 12px 10px; font-size: 15px; font-style: italic; color: var(--warn-ink); }
    .btns { display: flex; gap: 0; border-top: 1px solid var(--line); }
    .btns button { flex: 1; font: inherit; font-size: 18px; font-weight: 800; padding: 14px; border: 0; cursor: pointer; background: var(--surface-2); color: var(--ink); letter-spacing: .04em; }
    .btns button + button { border-left: 1px solid var(--line); }
    .btns button.go { background: var(--accent); color: var(--accent-ink); }
    .btns button:disabled { opacity: .5; }
    .sched-note { padding: 12px; text-align: center; color: var(--muted); border-top: 1px solid var(--line); font-size: 15px; }
    .recall { position: fixed; left: 0; right: 0; bottom: 0; display: flex; gap: 8px; align-items: center; padding: 10px 16px; background: var(--surface); border-top: 1px solid var(--line); overflow-x: auto; }
    .recall .chip { font-size: 15px; padding: 6px 12px; white-space: nowrap; }
    .empty-k { text-align: center; padding: 80px 20px; color: var(--muted); font-size: 20px; }
  `],
  template: `
    <header class="top">
      <h1>{{ shop() }} · Kitchen</h1>
      <span class="clock" aria-label="Time">{{ clockNow() }}</span>
      <span class="muted">{{ active().length }} open</span>
      @if (!live.connected()) { <span class="tag bad-soft" role="status">Reconnecting…</span> }
      <span class="grow"></span>
      @if (menu()?.stations?.length) {
        <label class="row small">Station
          <select #st (change)="setStation(st.value)" aria-label="Station">
            <option value="" [selected]="!station()">All (expo)</option>
            @for (s of menu()!.stations; track s.id) { <option [value]="s.id" [selected]="station() === s.id">{{ s.name }}</option> }
          </select>
        </label>
      }
      <button type="button" class="btn" (click)="toggleSound()" [attr.aria-pressed]="sound()">{{ sound() ? (unlocked() ? 'Sound on' : 'Tap to allow sound') : 'Sound off' }}</button>
      <button type="button" class="btn" (click)="fullscreen()">Full screen</button>
      @if (auth.role() === 'KITCHEN') {
        <button type="button" class="link" (click)="signOut()">Sign out</button>
      } @else {
        <a class="link" routerLink="/board">Back to orders</a>
      }
    </header>
    @if (error(); as e) { <div class="notice bad" role="alert" style="margin: 12px 16px">{{ e }}</div> }

    <main class="grid" aria-label="Tickets">
      @for (o of active(); track o.id) {
        <article class="ticket" [class.new]="fresh().has(o.id)" [class.sched]="o.state === 'SCHEDULED'" [class.cooking]="o.state === 'IN_PROGRESS'"
          [attr.aria-label]="'Order ' + o.number + ' for ' + o.customerName">
          @if (o.changedAt && o.state === 'IN_PROGRESS') { <div class="changed">CHANGED</div> }
          <div class="thead">
            <span class="num">#{{ o.number }}</span>
            <span>{{ clock(o.promisedAt) }}</span>
            @if (o.state !== 'SCHEDULED') { <span class="timer" [class]="timerClass(o)">{{ timer(o) }}</span> }
          </div>
          <div class="who"><span>{{ o.customerName }}</span><span>{{ channelLabels[o.channel] }}@if (o.placedAt < startOfToday()) { · yesterday }</span></div>
          @if (o.allergyNote) { <div class="allergy" role="note">⚠ {{ o.allergyNote.toUpperCase() }}</div> }
          <ul>
            @for (l of o.lines; track l.id) {
              <li [class.other]="station() && l.stationId !== station()">
                <span class="q">{{ l.qty }}×</span><span class="n">{{ l.name }}</span>@if (!station() && l.stationName) { <span class="st">{{ l.stationName }}</span> }
                @for (m of l.modifiers; track m.id) { <span class="m" [class.hot]="isHot(m.name)">· {{ m.name }}</span> }
                @if (l.note) { <span class="note">“{{ l.note }}”</span> }
              </li>
            }
          </ul>
          @if (o.notes) { <div class="onote">Note: {{ o.notes }}</div> }
          @if (o.state === 'SCHEDULED') {
            <div class="sched-note">Starts at {{ clock(o.fireAt) }} · <button type="button" class="link" (click)="act(o, 'START')">start early</button></div>
          } @else {
            <div class="btns">
              @if (o.state === 'PLACED') { <button type="button" [disabled]="busy().has(o.id)" (click)="act(o, 'START')">START</button> }
              <button type="button" class="go" [disabled]="busy().has(o.id)" (click)="act(o, 'READY')">READY</button>
            </div>
          }
        </article>
      } @empty {
        <div class="empty-k">No orders right now.</div>
      }
    </main>

    @if (recent().length) {
      <nav class="recall" aria-label="Recently finished">
        <span class="muted small">Finished:</span>
        @for (o of recent(); track o.id) {
          <button type="button" class="chip" (click)="act(o, 'RECALL')" [attr.aria-label]="'Recall order ' + o.number">#{{ o.number }} {{ o.customerName }} · recall</button>
        }
      </nav>
    }
  `,
})
export class KitchenPage {
  private readonly api = inject(OrderApi);
  private readonly menuApi = inject(MenuApi);
  private readonly root = inject(Api);
  private readonly router = inject(Router);
  readonly auth = inject(AuthStore);
  readonly live = inject(LiveEvents);
  readonly clock = clock;
  readonly channelLabels = CHANNEL_LABELS;

  readonly orders = signal<Order[]>([]);
  readonly menu = signal<Menu | null>(null);
  readonly now = signal(Date.now());
  readonly busy = signal(new Set<string>());
  readonly fresh = signal(new Set<string>());
  readonly error = signal<string | null>(null);
  readonly station = signal<string>(localStorage.getItem(STATION_KEY) ?? '');
  readonly sound = signal(localStorage.getItem(SOUND_KEY) !== 'off');
  readonly unlocked = signal(false);
  readonly shop = computed(() => (this.auth.me() || null)?.shop ?? '');
  readonly clockNow = computed(() => clock(this.now()));

  readonly active = computed(() => {
    const st = this.station();
    return this.orders()
      .filter((o) => ['SCHEDULED', 'PLACED', 'IN_PROGRESS'].includes(o.state))
      .filter((o) => !st || o.lines.some((l) => l.stationId === st))
      .sort((a, b) => (a.state === 'SCHEDULED' ? 1 : 0) - (b.state === 'SCHEDULED' ? 1 : 0) || a.promisedAt - b.promisedAt);
  });
  readonly recent = computed(() => this.orders().filter((o) => o.state === 'READY')
    .sort((a, b) => (b.readyAt ?? 0) - (a.readyAt ?? 0)).slice(0, 6));

  private audio: AudioContext | null = null;
  private seen: Map<string, string> | null = null;

  constructor() {
    effect(() => {
      this.live.orders();
      untracked(() => void this.load());
    });
    effect(() => {
      this.live.menu();
      untracked(() => void this.menuApi.menu().then((m) => this.menu.set(m), () => {}));
    });
    const t = setInterval(() => this.now.set(Date.now()), 1000);
    inject(DestroyRef).onDestroy(() => {
      clearInterval(t);
      void this.audio?.close();
    });
  }

  private async load() {
    try {
      const list = await this.api.kitchen();
      this.notice(list);
      this.orders.set(list);
      this.error.set(null);
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  /** Flashes and chimes for tickets that are new to the kitchen, or changed since last seen. */
  private notice(list: Order[]) {
    const now = new Map(list.filter((o) => o.state === 'PLACED' || o.state === 'IN_PROGRESS').map((o) => [o.id, `${o.state}:${o.changedAt ?? ''}`]));
    if (this.seen) {
      const fresh = new Set<string>();
      for (const [id, sig] of now) {
        const before = this.seen.get(id);
        if (before === undefined || (before.split(':')[1] !== sig.split(':')[1])) fresh.add(id);
      }
      if (fresh.size) {
        this.fresh.set(fresh);
        this.chime();
        setTimeout(() => this.fresh.set(new Set()), 2500);
      }
    }
    this.seen = now;
  }

  timer(o: Order) {
    const s = Math.round((o.promisedAt - this.now()) / 1000);
    const a = Math.abs(s);
    const txt = `${Math.floor(a / 60)}:${String(a % 60).padStart(2, '0')}`;
    return s < 0 ? `+${txt}` : txt;
  }

  timerClass(o: Order) {
    const left = o.promisedAt - this.now();
    return left < 0 ? 'timer late' : left <= 3 * 60_000 ? 'timer close' : 'timer ok';
  }

  startOfToday() {
    const d = new Date(this.now());
    d.setHours(0, 0, 0, 0);
    return d.getTime();
  }

  isHot(name: string) {
    return /hot|spicy/i.test(name);
  }

  setStation(id: string) {
    this.station.set(id);
    localStorage.setItem(STATION_KEY, id);
  }

  async act(o: Order, action: OrderAction) {
    this.busy.update((b) => new Set(b).add(o.id));
    try {
      await this.api.act(o.id, action);
      await this.load();
    } catch (e) {
      this.error.set(errorMessage(e));
      await this.load();
    } finally {
      this.busy.update((b) => {
        const n = new Set(b);
        n.delete(o.id);
        return n;
      });
    }
  }

  toggleSound() {
    if (this.sound() && !this.unlocked()) {
      this.unlock();
      return;
    }
    this.sound.update((s) => !s);
    localStorage.setItem(SOUND_KEY, this.sound() ? 'on' : 'off');
    if (this.sound()) this.unlock();
  }

  /** Browsers only play sound after someone taps the page, so the first tap creates the audio context. */
  private unlock() {
    this.audio ??= new AudioContext();
    void this.audio.resume().then(() => {
      this.unlocked.set(this.audio!.state === 'running');
      this.chime();
    });
  }

  private chime() {
    if (!this.sound() || !this.audio || this.audio.state !== 'running') return;
    const t = this.audio.currentTime;
    for (const [i, f] of [880, 1320].entries()) {
      const osc = this.audio.createOscillator();
      const gain = this.audio.createGain();
      osc.frequency.value = f;
      gain.gain.setValueAtTime(0.0001, t + i * 0.18);
      gain.gain.exponentialRampToValueAtTime(0.3, t + i * 0.18 + 0.02);
      gain.gain.exponentialRampToValueAtTime(0.0001, t + i * 0.18 + 0.3);
      osc.connect(gain).connect(this.audio.destination);
      osc.start(t + i * 0.18);
      osc.stop(t + i * 0.18 + 0.32);
    }
  }

  fullscreen() {
    if (document.fullscreenElement) void document.exitFullscreen();
    else void document.documentElement.requestFullscreen().catch(() => {});
  }

  async signOut() {
    try {
      await this.root.logout();
    } finally {
      this.auth.set(false);
      await this.router.navigate(['/login']);
    }
  }
}
