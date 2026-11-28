import { Component, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { Api, AuthStore, errorMessage } from './api';

@Component({
  selector: 'app-login-page',
  template: `
    <div class="page narrow">
      <section class="card login-card">
        <div class="brand big"><img src="favicon.svg" alt="" width="28" height="28" />Order Desk</div>
        <p class="muted">Sign in with the account the shop owner gave you. Kitchen screens sign in once and stay signed in.</p>
        @if (error(); as e) {
          <div class="notice bad" role="alert">{{ e }}</div>
        }
        <form class="ticket-form" (submit)="submit($event)">
          <label class="stack">Username
            <input #u type="text" autocomplete="username" autocapitalize="none" [value]="username()" (input)="username.set(u.value)" required />
          </label>
          <label class="stack">Password
            <input #pw type="password" autocomplete="current-password" [value]="password()" (input)="password.set(pw.value)" required />
          </label>
          <button type="submit" class="btn primary" [disabled]="busy() || !username().trim() || !password()">{{ busy() ? 'Signing in…' : 'Sign in' }}</button>
        </form>
        <p class="muted small">Forgot your password? Ask the shop owner to set a new one.</p>
      </section>
    </div>
  `,
})
export class LoginPage {
  private readonly api = inject(Api);
  private readonly auth = inject(AuthStore);
  private readonly router = inject(Router);

  readonly username = signal('');
  readonly password = signal('');
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  async submit(e: Event) {
    e.preventDefault();
    this.busy.set(true);
    this.error.set(null);
    try {
      this.auth.set(await this.api.login(this.username().trim(), this.password()));
      await this.router.navigate(['/']);
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }
}
