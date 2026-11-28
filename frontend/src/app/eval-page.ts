import { Component, DestroyRef, inject, signal } from '@angular/core';
import { Api, CallApi, EvalCase, EvalReport, errorMessage, when } from './api';

/**
 * The phone assistant's scripted calls: run them against the sample menu, with the menu parser alone or with a
 * language model as its fallback, and see which calls end with exactly the right order. The design's bar is 95 %.
 */
@Component({
  selector: 'app-eval-page',
  styles: [`
    .stats { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 10px 16px; margin: 6px 0 0; }
    .stats dt { font-size: 12px; color: var(--muted); }
    .stats dd { margin: 0; font-size: 20px; font-weight: 650; }
    .bad-num { color: var(--bad-ink); }
    .ok-num { color: var(--ok); }
    td.wrap { white-space: normal; }
    details { margin: 4px 0; }
    .tx { font-size: 13px; margin: 6px 0; }
    .tx .c { font-weight: 600; }
    .tx .tr { font: 11px/1.4 var(--mono); color: var(--muted); white-space: pre-wrap; }
  `],
  template: `
    <div class="page wide">
      <div class="page-head">
        <div>
          <h1>Evaluation</h1>
          <p class="muted lead">{{ cases() }} scripted calls against the sample menu, from simple orders to corrections, questions and hand-offs.
            Each passes only if the call ends with exactly the right order. Runs on text, without speech.</p>
        </div>
      </div>
      @if (error(); as e) { <div class="notice bad" role="alert">{{ e }}</div> }
      <section class="card">
        <div class="row">
          <label class="row">Fallback model
            <select #m (change)="model.set(m.value)">
              <option value="">None (menu parser only)</option>
              @for (x of models(); track x) { <option [value]="x" [selected]="x === model()">{{ x }}</option> }
            </select>
          </label>
          <button type="button" class="btn primary" [disabled]="running()" (click)="run()">{{ running() ? 'Running…' : 'Run' }}</button>
        </div>
      </section>

      @for (r of reports(); track r.startedAt; let first = $first) {
        <section class="card">
          <div class="card-head"><h2>{{ r.model }} · {{ when(r.startedAt) }} · {{ (r.millis / 1000).toFixed(0) }} s</h2></div>
          <dl class="stats">
            <div><dt>Exact orders</dt><dd [class.ok-num]="r.summary.exactCart >= 0.95" [class.bad-num]="r.summary.exactCart < 0.95">{{ pct(r.summary.exactCart) }}</dd></div>
            <div><dt>Calls fully right</dt><dd>{{ r.summary.passed }} / {{ r.summary.cases }}</dd></div>
            <div><dt>Line accuracy (F1)</dt><dd>{{ r.summary.lineF1.toFixed(2) }}</dd></div>
            <div><dt>Ended the right way</dt><dd>{{ pct(r.summary.outcomeAccuracy) }}</dd></div>
            <div><dt>Turns needing the model</dt><dd>{{ r.summary.modelTurns }} of {{ r.summary.turns }}</dd></div>
            <div><dt>Model time (avg, max)</dt><dd>{{ r.summary.modelTurns ? r.summary.avgModelMillis + ' / ' + r.summary.maxModelMillis + ' ms' : '—' }}</dd></div>
          </dl>
          @if (first) {
            <div class="table-wrap" style="margin-top: 14px">
              <table>
                <thead><tr><th>Call</th><th>Result</th><th class="r">Model turns</th><th>Details</th></tr></thead>
                <tbody>
                  @for (c of r.results; track c.id) {
                    <tr>
                      <td>{{ c.id }}</td>
                      <td>@if (c.passed) { <span class="tag ok">Pass</span> } @else { <span class="tag bad-soft">Fail</span> }</td>
                      <td class="r num">{{ c.modelTurns || '' }}</td>
                      <td class="wrap">
                        @if (!c.passed) { <div class="err small">{{ c.problems.join(' · ') }}</div> }
                        <details><summary class="small muted">Transcript</summary>
                          @for (t of c.transcript; track $index) {
                            <div class="tx">@if (t.caller) { <div class="c">Caller: {{ t.caller }}</div> }<div>Assistant: {{ t.assistant }}</div>
                              @if (t.trace.length) { <div class="tr">{{ t.trace.join('\\n') }}</div> }</div>
                          }
                        </details>
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        </section>
      } @empty {
        <p class="muted">No runs yet.</p>
      }
    </div>
  `,
})
export class EvalPage {
  private readonly api = inject(CallApi);
  private readonly root = inject(Api);
  readonly when = when;
  readonly reports = signal<EvalReport[]>([]);
  readonly running = signal(false);
  readonly error = signal<string | null>(null);
  readonly models = signal<string[]>([]);
  readonly model = signal('');
  readonly cases = signal(30);
  private timer: ReturnType<typeof setInterval> | null = null;

  constructor() {
    void this.refresh();
    this.root.system().then((s) => this.models.set(s.ollama.models.filter((m) => !m.includes('embed'))), () => {});
    this.root.settings().then((s) => this.model.set(s.ollama.chatModel), () => {});
    inject(DestroyRef).onDestroy(() => this.timer && clearInterval(this.timer));
  }

  pct(x: number) {
    return `${Math.round(x * 100)}%`;
  }

  async refresh() {
    try {
      const r = await this.api.evalRuns();
      this.reports.set(r.reports);
      this.running.set(r.running);
      if (!r.running && this.timer) {
        clearInterval(this.timer);
        this.timer = null;
      }
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  async run() {
    this.error.set(null);
    try {
      await this.api.runEval(this.model() || null);
      this.running.set(true);
      this.timer ??= setInterval(() => void this.refresh(), 2000);
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }
}
