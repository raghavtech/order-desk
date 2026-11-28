import { Component, inject, signal } from '@angular/core';
import { Api, AuditEvent, SystemInfo, errorMessage, when } from './api';

const ACTIONS: Record<string, string> = {
  setup: 'Set up the shop',
  'auth.sign-in': 'Signed in',
  'staff.create': 'Added staff',
  'staff.update': 'Changed staff',
  'staff.reset-password': 'Set a password',
  'staff.change-password': 'Changed own password',
  'settings.update': 'Changed settings',
  'call.order': 'Order by phone',
  'call.take-over': 'Took over a call',
  'call.ring-through': 'Call rang through to the desk',
  'recording.play': 'Played a call recording',
  'sms.opt-out': 'Customer texted STOP',
  'sms.opt-in': 'Customer texted START',
  'menu.item.86': 'Marked out of stock',
  'menu.item.back': 'Back in stock',
};

/** Server health and the audit log, for the owner. */
@Component({
  selector: 'app-system-page',
  styles: [`
    dl { display: grid; grid-template-columns: 160px minmax(0, 1fr); gap: 8px 16px; margin: 0; font-size: 14px; }
    dt { color: var(--muted); }
    dd { margin: 0; overflow-wrap: anywhere; }
    td.wrap { white-space: normal; }
  `],
  template: `
    <div class="page">
      <div class="page-head">
        <div>
          <h1>System</h1>
          <p class="muted lead">This server, the local AI, and who did what.</p>
        </div>
        <button type="button" class="btn" (click)="load()">Refresh</button>
      </div>
      @if (error(); as e) { <div class="notice bad" role="alert">{{ e }}</div> }

      @if (sys(); as s) {
        <section class="card">
          <h2>Server</h2>
          <dl>
            <dt>Version</dt><dd>{{ s.version ?? 'development build' }}</dd>
            <dt>Java</dt><dd>{{ s.java }}</dd>
            <dt>Data folder</dt><dd><code>{{ s.dataDir }}</code></dd>
          </dl>
        </section>
        <section class="card">
          <h2>Ollama</h2>
          @if (s.ollama.reachable) {
            <dl>
              <dt>Status</dt><dd><span class="tag ok">Running</span> version {{ s.ollama.version }}</dd>
              <dt>Models</dt><dd>{{ s.ollama.models.join(', ') || 'none' }}</dd>
            </dl>
            @if (s.missingModels.length) {
              <div class="notice warn">Missing models. Run on this server:
                @for (m of s.missingModels; track m) { <br /><code>ollama pull {{ m }}</code> }
              </div>
            }
          } @else {
            <div class="notice bad">{{ s.ollama.error }}</div>
          }
        </section>
      }

      <section class="card">
        <h2>Audit log</h2>
        <div class="table-wrap">
          <table>
            <thead><tr><th>When</th><th>Who</th><th>What</th><th>About</th></tr></thead>
            <tbody>
              @for (a of audit(); track a.id) {
                <tr>
                  <td class="muted">{{ when(a.at) }}</td>
                  <td>{{ a.staffName ?? '—' }}</td>
                  <td>{{ label(a.action) }}</td>
                  <td class="wrap muted">{{ a.subject }}@if (a.detail && a.action !== 'auth.sign-in') { · {{ a.detail }} }</td>
                </tr>
              } @empty {
                <tr><td colspan="4" class="muted">Nothing yet.</td></tr>
              }
            </tbody>
          </table>
        </div>
      </section>
    </div>
  `,
})
export class SystemPage {
  private readonly api = inject(Api);
  readonly when = when;
  readonly sys = signal<SystemInfo | null>(null);
  readonly audit = signal<AuditEvent[]>([]);
  readonly error = signal<string | null>(null);

  constructor() {
    void this.load();
  }

  label(action: string) {
    return ACTIONS[action] ?? action;
  }

  async load() {
    this.error.set(null);
    try {
      const [s, a] = await Promise.all([this.api.system(), this.api.audit(100)]);
      this.sys.set(s);
      this.audit.set(a);
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }
}
