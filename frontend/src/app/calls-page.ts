import { Component, computed, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthStore, CallApi, CallRecord, OUTCOME_LABELS, RecordTurn, errorMessage, phone, when } from './api';

/** Every call the assistant answered, for the owner: what was said, what was understood, and how it ended. */
@Component({
  selector: 'app-calls-page',
  imports: [RouterLink],
  styles: [`
    td.wrap { white-space: normal; }
    .turn { padding: 8px 0; border-bottom: 1px solid var(--line); display: grid; grid-template-columns: 90px minmax(0, 1fr); gap: 2px 12px; }
    .turn .who { font-size: 12px; color: var(--muted); }
    .turn.CALLER .text { font-weight: 550; }
    .trace { grid-column: 2; font: 11px/1.4 var(--mono); color: var(--muted); white-space: pre-wrap; overflow-wrap: anywhere; }
  `],
  template: `
    <div class="page wide">
      @if (id()) {
        <p class="crumbs" style="margin: 0 0 4px; font-size: 13px"><a routerLink="/calls">Calls</a></p>
      }
      <div class="page-head">
        <div>
          <h1>{{ id() ? 'Call' : 'Calls' }}</h1>
          <p class="muted lead">{{ id() ? '' : 'Calls the phone assistant answered. Transcripts are deleted after the period set in Settings.' }}</p>
        </div>
      </div>
      @if (error(); as e) { <div class="notice bad" role="alert">{{ e }}</div> }

      @if (id()) {
        @if (detail(); as d) {
          <section class="card">
            <dl style="display: grid; grid-template-columns: 120px 1fr; gap: 4px 12px; margin: 0; font-size: 14px">
              <dt class="muted">From</dt><dd style="margin: 0">{{ d.record.callerPhone ? phone(d.record.callerPhone) : 'No caller ID' }}{{ d.record.channel === 'TEST_LINE' ? ' (test line)' : '' }}</dd>
              <dt class="muted">When</dt><dd style="margin: 0">{{ when(d.record.startedAt) }}{{ d.record.endedAt ? ' · ' + seconds(d.record) : '' }}</dd>
              <dt class="muted">Outcome</dt><dd style="margin: 0">{{ outcome(d.record) }}@if (d.record.orderNumber) { · order #{{ d.record.orderNumber }} }</dd>
              @if (d.record.handoffReason) { <dt class="muted">Handed off</dt><dd style="margin: 0">{{ d.record.handoffReason }}</dd> }
            </dl>
            @if (d.record.recording && canPlay()) {
              <audio controls preload="none" style="width: 100%; margin-top: 12px" [src]="'/api/call-records/' + d.record.id + '/recording'"
                aria-label="Call recording"></audio>
              <p class="muted small" style="margin: 4px 0 0">Caller on the left, assistant on the right. Each playback is logged.</p>
            }
          </section>
          <section class="card">
            <div class="card-head"><h2>Transcript</h2>
              <label class="switch small"><input type="checkbox" class="toggle" [checked]="showTrace()" (change)="showTrace.set($any($event.target).checked)" />How each turn was understood</label></div>
            @for (t of d.turns; track t.id) {
              <div class="turn" [class]="'turn ' + t.speaker">
                <span class="who">{{ who(t) }}</span><span class="text">{{ t.text }}</span>
                @if (showTrace() && t.trace) { <span class="trace">{{ traceText(t) }}</span> }
              </div>
            } @empty {
              <p class="muted">The transcript has been deleted.</p>
            }
          </section>
        }
      } @else {
        <section class="card">
          <div class="table-wrap">
            <table>
              <thead><tr><th>When</th><th>From</th><th>Outcome</th><th>Customer</th><th class="r">Turns</th><th></th></tr></thead>
              <tbody>
                @for (r of records(); track r.id) {
                  <tr>
                    <td>{{ when(r.startedAt) }}</td>
                    <td>{{ r.callerPhone ? phone(r.callerPhone) : 'No caller ID' }}@if (r.channel === 'TEST_LINE') { <span class="tag plain">test</span> }@if (r.recording) { <span class="tag plain">recorded</span> }</td>
                    <td class="wrap">{{ outcome(r) }}@if (r.orderNumber) { · #{{ r.orderNumber }} }</td>
                    <td>{{ r.customerName ?? '—' }}</td>
                    <td class="r num">{{ r.turns }}</td>
                    <td class="r"><a [routerLink]="['/calls', r.id]">Open</a></td>
                  </tr>
                } @empty {
                  <tr><td colspan="6" class="muted">No calls yet. Try the <a routerLink="/test-line">test line</a>.</td></tr>
                }
              </tbody>
            </table>
          </div>
        </section>
      }
    </div>
  `,
})
export class CallsPage {
  readonly id = input<string>();
  private readonly api = inject(CallApi);
  private readonly auth = inject(AuthStore);
  readonly canPlay = computed(() => !!(this.auth.me() || null)?.canPlayRecordings);
  readonly when = when;
  readonly phone = phone;
  readonly records = signal<CallRecord[]>([]);
  readonly detail = signal<{ record: CallRecord; turns: RecordTurn[] } | null>(null);
  readonly error = signal<string | null>(null);
  readonly showTrace = signal(true);

  constructor() {
    queueMicrotask(() => void this.load());
  }

  private async load() {
    try {
      const id = this.id();
      if (id) this.detail.set(await this.api.record(id));
      else this.records.set(await this.api.records());
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  outcome(r: CallRecord) {
    if (!r.endedAt && !r.outcome) return 'In progress';
    return OUTCOME_LABELS[r.outcome ?? ''] ?? r.outcome ?? '—';
  }

  seconds(r: CallRecord) {
    const s = Math.round(((r.endedAt ?? r.startedAt) - r.startedAt) / 1000);
    return `${Math.floor(s / 60)} min ${s % 60} s`;
  }

  who(t: RecordTurn) {
    return t.speaker === 'AI' ? 'Assistant' : t.speaker === 'CALLER' ? 'Caller' : t.speaker === 'STAFF' ? 'Staff' : '';
  }

  traceText(t: RecordTurn) {
    try {
      const lines: string[] = JSON.parse(t.trace ?? '[]');
      return [`understood by ${t.path === 'model' ? 'the language model' : 'the menu parser'}${t.millis != null ? `, ${t.millis} ms` : ''}`, ...lines].join('\n');
    } catch {
      return t.trace ?? '';
    }
  }
}
