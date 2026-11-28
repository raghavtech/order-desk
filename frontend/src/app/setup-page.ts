import { Component, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { Api, AuthStore, errorMessage } from './api';

/** First run: name the shop and create the owner's account. */
@Component({
  selector: 'app-setup-page',
  template: `
    <div class="page narrow">
      <section class="card">
        <div class="brand big"><img src="favicon.svg" alt="" width="28" height="28" />Set up Order Desk</div>
        <p class="muted">Name your shop and create the owner account. The owner adds staff and kitchen screens afterwards.</p>
        @if (fromServer() === false) {
          <div class="notice warn">Setup only works on the server itself. Open <code>http://localhost:8585</code> on that machine.</div>
        }
        @if (error(); as e) {
          <div class="notice bad" role="alert">{{ e }}</div>
        }
        <form class="ticket-form" (submit)="submit($event)">
          <label class="stack">Shop name
            <input #shop type="text" placeholder="Spice Route" [value]="shopName()" (input)="shopName.set(shop.value)" required />
          </label>
          <label class="stack">Your name
            <input #nm type="text" autocomplete="name" [value]="ownerName()" (input)="ownerName.set(nm.value)" required />
          </label>
          <label class="stack">Username
            <input #u type="text" autocomplete="username" autocapitalize="none" placeholder="asha" [value]="username()" (input)="username.set(u.value)" required />
          </label>
          <div class="stack">
            <label for="setup-pw">Password</label>
            <input #pw id="setup-pw" type="password" autocomplete="new-password" aria-describedby="setup-pw-hint" [value]="password()" (input)="password.set(pw.value)" required />
            <span id="setup-pw-hint" class="muted small hint">At least 8 characters.</span>
          </div>
          <label class="stack">Password again
            <input #pw2 type="password" autocomplete="new-password" [value]="confirm()" (input)="confirm.set(pw2.value)" required />
          </label>
          @if (mismatch()) {
            <span class="err small">The passwords don't match.</span>
          }
          <button type="submit" class="btn primary" [disabled]="busy() || !ready()">{{ busy() ? 'Setting up…' : 'Create shop' }}</button>
        </form>
      </section>
    </div>
  `,
})
export class SetupPage {
  private readonly api = inject(Api);
  private readonly auth = inject(AuthStore);
  private readonly router = inject(Router);

  readonly shopName = signal('');
  readonly ownerName = signal('');
  readonly username = signal('');
  readonly password = signal('');
  readonly confirm = signal('');
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly fromServer = signal<boolean | null>(null);
  readonly mismatch = computed(() => !!this.confirm() && this.confirm() !== this.password());
  readonly ready = computed(
    () => !!this.shopName().trim() && !!this.ownerName().trim() && !!this.username().trim() && this.password().length >= 8 && this.password() === this.confirm(),
  );

  constructor() {
    this.api.setupState().then((s) => this.fromServer.set(s.fromServer), () => {});
  }

  async submit(e: Event) {
    e.preventDefault();
    this.busy.set(true);
    this.error.set(null);
    try {
      const me = await this.api.setup({
        shopName: this.shopName().trim(),
        ownerName: this.ownerName().trim(),
        username: this.username().trim(),
        password: this.password(),
      });
      this.auth.set(me);
      await this.router.navigate(['/']);
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }
}
