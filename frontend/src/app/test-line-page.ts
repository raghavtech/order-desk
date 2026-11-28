import { Component, ElementRef, OnDestroy, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthStore, CallApi, CallView, LiveEvents, clock, errorMessage, money, phone } from './api';
import { CallAudio, MicState } from './call-audio';

/**
 * The browser test line: call the shop's phone assistant from here, by voice or by typing, as if from a given
 * number. Shows what the assistant understood and why, turn by turn, so the menu and settings can be tuned before
 * real calls arrive.
 */
@Component({
  selector: 'app-test-line-page',
  imports: [RouterLink],
  styles: [`
    .layout { display: grid; grid-template-columns: minmax(0, 1fr) 340px; gap: 18px; align-items: start; }
    @media (max-width: 1000px) { .layout { grid-template-columns: minmax(0, 1fr); } }
    .turns { display: flex; flex-direction: column; gap: 10px; max-height: calc(100vh - 330px); min-height: 260px; overflow-y: auto; padding: 4px 2px; }
    .bubble { max-width: 78%; padding: 9px 12px; border-radius: 12px; font-size: 15px; line-height: 1.4; }
    .bubble.AI { align-self: flex-start; background: var(--surface-2); border-bottom-left-radius: 4px; }
    .bubble.CALLER { align-self: flex-end; background: var(--accent); color: var(--accent-ink); border-bottom-right-radius: 4px; }
    .bubble.SYSTEM { align-self: center; background: none; color: var(--muted); font-size: 13px; }
    .meta { font-size: 11px; color: var(--muted); margin-top: 4px; }
    .bubble.CALLER .meta { color: inherit; opacity: .8; }
    .trace { font: 11px/1.4 var(--mono); color: var(--muted); margin-top: 6px; white-space: pre-wrap; overflow-wrap: anywhere; }
    .say { display: flex; gap: 8px; margin-top: 12px; }
    .keypad { display: flex; gap: 8px; align-items: center; margin-top: 12px; }
    .keypad .btn { min-width: 44px; font-size: 16px; }
    .say input { flex: 1; font-size: 15px; padding: 9px 12px; }
    .mic { display: inline-flex; align-items: center; gap: 8px; font-size: 14px; }
    .mic .dot { width: 10px; height: 10px; border-radius: 50%; background: var(--line-strong); }
    .mic.listening .dot { background: var(--ok); }
    .mic.hearing .dot { background: var(--bad-ink); animation: pulse 1s infinite; }
    @keyframes pulse { 50% { opacity: .3; } }
    @media (prefers-reduced-motion: reduce) { .mic.hearing .dot { animation: none; } }
    .side .card { margin-top: 0; }
    .side ul { margin: 6px 0 0; padding-left: 18px; font-size: 14px; }
    dl { display: grid; grid-template-columns: 100px minmax(0, 1fr); gap: 4px 10px; margin: 8px 0 0; font-size: 14px; }
    dt { color: var(--muted); }
    dd { margin: 0; overflow-wrap: anywhere; }
    .start { display: flex; flex-direction: column; gap: 12px; max-width: 520px; }
  `],
  template: `
    <div class="page wide">
      <div class="page-head">
        <div>
          <h1>Test line</h1>
          <p class="muted lead">Call your own phone assistant from this browser, by voice or by typing. Orders placed here are real and go to the kitchen.</p>
        </div>
        @if (call() && !call()!.ended) { <button type="button" class="btn danger" (click)="hangUp()">Hang up</button> }
        @if (call()?.ended) { <button type="button" class="btn primary" (click)="reset()">New call</button> }
      </div>
      @if (error(); as e) { <div class="notice bad" role="alert">{{ e }}</div> }

      @if (!call()) {
        <section class="card start">
          <label class="stack">Calling from
            <input #ph type="tel" [value]="phone()" (input)="phone.set(ph.value)" placeholder="No caller ID" />
            <span class="muted small hint">The assistant treats this as the caller ID. Leave it blank to test a caller it can't see.</span>
          </label>
          <label class="switch"><input type="checkbox" class="toggle" [checked]="voiceOn()" [disabled]="!voiceOk()" (change)="voiceOn.set($any($event.target).checked)" />
            Talk and listen{{ voiceOk() ? '' : ' (the voice service isn\\'t running: start it with voice/voice.sh start)' }}</label>
          <button type="button" class="btn primary" style="align-self: flex-start; padding: 10px 18px" [disabled]="starting()" (click)="start()">{{ starting() ? 'Calling…' : 'Call the shop' }}</button>
        </section>
      } @else {
        <div class="layout">
          <section class="card" style="margin-top: 0">
            <div class="card-head">
              <h2>Call from {{ call()!.callerPhone ? fmtPhone(call()!.callerPhone) : 'no caller ID' }}</h2>
              @if (audio) {
                <span class="mic" [class]="'mic ' + mic()"><span class="dot"></span>{{ micLabel() }}
                  <button type="button" class="link" (click)="toggleMute()">{{ mic() === 'muted' ? 'Unmute' : 'Mute' }}</button></span>
              }
            </div>
            <div class="turns" #turnsBox aria-live="polite">
              @for (t of call()!.turns; track t.seq) {
                <div class="bubble" [class]="'bubble ' + t.speaker">
                  {{ t.text }}
                  @if (t.speaker !== 'SYSTEM') {
                    <div class="meta">{{ clock(t.at) }}@if (t.path && t.speaker === 'AI') { · understood by {{ t.path === 'model' ? 'the language model' : 'the menu parser' }} }@if (t.millis != null && t.speaker === 'AI') { · {{ t.millis }} ms }</div>
                  }
                  @if (showTrace() && t.trace.length) { <div class="trace">{{ t.trace.join('\\n') }}</div> }
                </div>
              }
              @if (sending()) { <div class="bubble AI pending muted" aria-label="The assistant is replying">…</div> }
            </div>
            @if (note(); as n) { <p class="muted small" role="status">{{ n }}</p> }
            @if (!call()!.ended && call()!.stage === 'LANGUAGE') {
              <div class="keypad" role="group" aria-label="Phone keypad">
                <span class="muted small">Keypad</span>
                @for (k of ['1', '2', '3']; track k) {
                  <button type="button" class="btn" [disabled]="sending()" (click)="press(k)">{{ k }}</button>
                }
              </div>
            }
            @if (!call()!.ended) {
              <form class="say" (submit)="send($event)">
                <input #t type="text" [placeholder]="audio ? 'Or type what the caller says' : 'Type what the caller says'" aria-label="What the caller says"
                  [value]="text()" (input)="text.set(t.value)" [disabled]="sending()" />
                <button type="submit" class="btn primary" [disabled]="sending() || !text().trim()">Say</button>
              </form>
            } @else {
              <p class="muted">Call ended.@if (call()!.orderNumber) { Order <a routerLink="/board">#{{ call()!.orderNumber }}</a> was placed. }</p>
            }
            <label class="switch small" style="margin-top: 10px"><input type="checkbox" class="toggle" [checked]="showTrace()" (change)="showTrace.set($any($event.target).checked)" />Show how each turn was understood</label>
          </section>

          <aside class="side">
            <section class="card">
              <h2>What the assistant has</h2>
              <dl>
                <dt>Stage</dt><dd>{{ stageLabel() }}</dd>
                @if (call()!.customerName) { <dt>Name</dt><dd>{{ call()!.customerName }}</dd> }
                @if (call()!.orderNumber) { <dt>Order</dt><dd>#{{ call()!.orderNumber }}</dd> }
                @if (call()!.handoffReason) { <dt>Handed off</dt><dd>{{ call()!.handoffReason }}</dd> }
              </dl>
              @if (call()!.cart.length) {
                <ul>@for (l of call()!.cart; track $index) { <li>{{ l }}</li> }</ul>
                <p style="margin: 8px 0 0"><b>{{ fmt(call()!.totalCents) }}</b></p>
              } @else {
                <p class="muted small">Nothing ordered yet.</p>
              }
            </section>
          </aside>
        </div>
      }
    </div>
  `,
})
export class TestLinePage implements OnDestroy {
  private readonly api = inject(CallApi);
  private readonly auth = inject(AuthStore);
  private readonly live = inject(LiveEvents);
  readonly clock = clock;
  readonly fmtPhone = phone;

  readonly phone = signal('+1 555 201 3344');
  readonly call = signal<CallView | null>(null);
  readonly text = signal('');
  readonly starting = signal(false);
  readonly sending = signal(false);
  readonly error = signal<string | null>(null);
  readonly note = signal<string | null>(null);
  readonly showTrace = signal(false);
  readonly voiceOk = signal(false);
  readonly voiceOn = signal(true);
  readonly mic = signal<MicState>('off');
  readonly aiSpeaking = signal(false);
  audio: CallAudio | null = null;
  private spoken = new Set<number>();
  private speechChain: Promise<void> = Promise.resolve();
  private readonly turnsBox = viewChild<ElementRef<HTMLElement>>('turnsBox');

  readonly stageLabel = computed(() => {
    const s = this.call()?.stage ?? '';
    return ({
      LANGUAGE: 'Choosing a language', ORDERING: 'Taking the order', NAME: 'Asking for a name', PHONE: 'Confirming the number', PHONE_NUMBER: 'Asking for a number',
      ALLERGY: 'Asking about allergies', TIME: 'Asking for a pickup time', READBACK: 'Reading the order back', PLACED: 'Order placed',
      STATUS_NUMBER: 'Asking for an order number', HANDOFF: 'Waiting for staff to pick up', ENDED: 'Ended',
    } as Record<string, string>)[s] ?? s;
  });

  constructor() {
    this.api.voice().then((v) => this.voiceOk.set(v.available), () => this.voiceOk.set(false));
    // Staff taking the call over, or the callback timer, change the call from elsewhere.
    effect(() => {
      const e = this.live.lastCall();
      const c = untracked(() => this.call());
      if (e && c && e.id === c.id && (e.action === 'taken' || e.action === 'callback')) {
        untracked(() => void this.api.get(c.id).then((v) => this.update(v), () => {}));
      }
    });
  }

  ngOnDestroy() {
    this.audio?.stop();
  }

  fmt(c: number) {
    return money(c, this.auth.currency());
  }

  micLabel() {
    if (this.mic() === 'muted') return 'Muted';
    if (this.mic() === 'hearing') return 'Hearing you…';
    return this.aiSpeaking() ? 'Assistant speaking' : 'Listening';
  }

  toggleMute() {
    this.audio?.setMuted(this.mic() !== 'muted');
  }

  async start() {
    this.starting.set(true);
    this.error.set(null);
    this.spoken.clear();
    let micReady: Promise<void> = Promise.resolve();
    if (this.voiceOk() && this.voiceOn()) {
      // Inside the click, so the browser allows the microphone prompt and sound.
      const audio = new CallAudio((w) => void this.heard(w), (s, ai) => { this.mic.set(s); this.aiSpeaking.set(ai); });
      this.audio = audio;
      micReady = audio.start().catch((err) => {
        audio.stop();
        if (this.audio === audio) this.audio = null;
        this.error.set(`The microphone isn't available (${errorMessage(err)}). You can type instead.`);
      });
    }
    try {
      this.update(await this.api.start(this.phone().trim() || null));
      await micReady;
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.starting.set(false);
    }
  }

  private async heard(wav: Blob) {
    const c = this.call();
    if (!c || c.ended || this.sending()) return;
    this.sending.set(true);
    this.note.set(null);
    try {
      const r = await this.api.audio(c.id, wav);
      if (!r.heard) this.note.set("The assistant didn't catch that.");
      this.update(r.call);
    } catch (err) {
      this.note.set(errorMessage(err));
    } finally {
      this.sending.set(false);
    }
  }

  /** A key on the caller's phone: the phone line hands it on as the digit, so the test line does the same. */
  press(key: string) {
    this.text.set(key);
    this.send(new Event('submit'));
  }

  async send(e: Event) {
    e.preventDefault();
    const c = this.call();
    const words = this.text().trim();
    if (!c || !words) return;
    this.text.set('');
    this.sending.set(true);
    this.error.set(null);
    this.audio?.stopSpeaking();
    try {
      this.update(await this.api.say(c.id, words));
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.sending.set(false);
    }
  }

  async hangUp() {
    const c = this.call();
    this.audio?.stop();
    this.audio = null;
    if (!c) return;
    try {
      this.update(await this.api.hangUp(c.id));
    } catch (err) {
      this.error.set(errorMessage(err));
    }
  }

  reset() {
    this.audio?.stop();
    this.audio = null;
    this.call.set(null);
    this.error.set(null);
    this.note.set(null);
  }

  private update(c: CallView) {
    this.call.set(c);
    const audio = this.audio;
    if (audio) {
      audio.accepting = !c.ended;
      for (const t of c.turns) {
        if (t.speaker !== 'AI' || this.spoken.has(t.seq)) continue;
        this.spoken.add(t.seq);
        // Sentence by sentence: the first plays while the rest are made.
        this.speechChain = this.speechChain.then(async () => {
          try {
            const { parts } = await this.api.parts(c.id, t.seq);
            for (let k = 0; k < parts; k++) audio.say(this.api.speech(c.id, t.seq, k));
          } catch {
            // The words are on screen.
          }
        });
      }
      if (c.ended) {
        // Let the last words play, then release the microphone.
        void this.speechChain.then(() => setTimeout(() => { if (this.audio === audio && !this.aiSpeaking()) { audio.stop(); this.audio = null; } }, 4000));
      }
    } else {
      c.turns.forEach((t) => this.spoken.add(t.seq));
    }
    setTimeout(() => {
      const el = this.turnsBox()?.nativeElement;
      if (el) el.scrollTop = el.scrollHeight;
    });
  }
}
