import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, AuthStore, MenuApi, Settings, Staff, SystemInfo } from './api';

interface Step {
  done: boolean;
  label: string;
  detail: string;
  link?: string;
  linkLabel?: string;
}

/**
 * The landing page. Until the order board and kitchen display arrive (phase 1), the owner sees what's left to set
 * up, and everyone else sees what this screen will become.
 */
@Component({
  selector: 'app-home-page',
  imports: [RouterLink],
  styles: [`
    .steps { list-style: none; margin: 0; padding: 0; }
    .steps li { display: grid; grid-template-columns: 24px minmax(0, 1fr) auto; gap: 4px 12px; align-items: start; padding: 12px 0; border-bottom: 1px solid var(--line); }
    .steps li:last-child { border-bottom: 0; }
    .mark { width: 20px; height: 20px; border-radius: 50%; border: 2px solid var(--line-strong); margin-top: 1px; }
    .mark.done { border-color: var(--ok); background: var(--ok); position: relative; }
    .mark.done::after { content: ''; position: absolute; left: 5px; top: 1px; width: 5px; height: 10px; border: solid #fff; border-width: 0 2px 2px 0; transform: rotate(45deg); }
    .steps p { margin: 2px 0 0; font-size: 13px; }
  `],
  template: `
    <div class="page">
      <div class="page-head">
        <div>
          <h1>Today</h1>
          <p class="muted lead">Hello, {{ firstName() }}.</p>
        </div>
      </div>

      @if (auth.owner()) {
        <section class="card">
          <h2>Getting {{ shop() }} ready</h2>
          <ul class="steps">
            @for (s of steps(); track s.label) {
              <li>
                <span class="mark" [class.done]="s.done" [attr.aria-label]="s.done ? 'Done' : 'To do'"></span>
                <div><b>{{ s.label }}</b><p class="muted">{{ s.detail }}</p></div>
                @if (s.link && !s.done) { <a class="btn" [routerLink]="s.link">{{ s.linkLabel }}</a> }
              </li>
            }
          </ul>
        </section>
      }

      <section class="card">
        <h2>Running the shop</h2>
        <div class="row" style="margin-top: 8px">
          <a class="btn primary" routerLink="/orders/new">New order</a>
          <a class="btn" routerLink="/board">Order board</a>
          <a class="btn" routerLink="/kitchen">Kitchen display</a>
        </div>
        <p class="muted small" style="margin-bottom: 0">Open the kitchen display on the kitchen's screen and sign in there with a kitchen account. The phone assistant comes next.</p>
      </section>
    </div>
  `,
})
export class HomePage {
  readonly auth = inject(AuthStore);
  private readonly api = inject(Api);

  readonly shop = computed(() => (this.auth.me() || null)?.shop ?? 'your shop');
  readonly firstName = computed(() => (this.auth.staff()?.name ?? '').split(/\s+/)[0]);
  private readonly settings = signal<Settings | null>(null);
  private readonly team = signal<Staff[]>([]);
  private readonly system = signal<SystemInfo | null>(null);
  private readonly menuItems = signal(0);

  readonly steps = computed<Step[]>(() => {
    const s = this.settings();
    const team = this.team().filter((t) => t.active);
    const sys = this.system();
    return [
      {
        done: !!s && !!s.business.phone && !!s.business.address && !!s.business.timeZone,
        label: 'Shop details',
        detail: 'Phone number, address and time zone. Pickup times and the phone greeting use them.',
        link: '/settings', linkLabel: 'Open settings',
      },
      {
        done: this.menuItems() > 0,
        label: 'The menu',
        detail: this.menuItems() ? `${this.menuItems()} items.` : 'Load the sample menu for an Indian takeaway, or build your own.',
        link: '/menu', linkLabel: 'Open the menu',
      },
      {
        done: team.some((t) => t.role === 'RECEPTIONIST'),
        label: 'A receptionist account',
        detail: 'For whoever takes orders at the counter and answers the phone.',
        link: '/staff', linkLabel: 'Add staff',
      },
      {
        done: team.some((t) => t.role === 'KITCHEN'),
        label: 'A kitchen display account',
        detail: 'Sign in once on the kitchen screen; it stays signed in for 90 days.',
        link: '/staff', linkLabel: 'Add staff',
      },
      {
        done: !!sys && sys.ollama.reachable && sys.missingModels.length === 0,
        label: 'The local AI models',
        detail: !sys ? 'Checking…'
          : !sys.ollama.reachable ? "Ollama isn't running. Install it and start it on this server."
          : sys.missingModels.length ? 'Missing: ' + sys.missingModels.join(', ') + '. Run ollama pull for each.'
          : 'Ollama is running and has the models the assistant needs.',
        link: '/system', linkLabel: 'Check',
      },
    ];
  });

  constructor() {
    if (this.auth.owner()) {
      this.api.settings().then((s) => this.settings.set(s), () => {});
      this.api.staff().then((t) => this.team.set(t), () => {});
      this.api.system().then((s) => this.system.set(s), () => {});
      inject(MenuApi).menu().then((m) => this.menuItems.set(m.items.length), () => {});
    }
  }
}
