import { Component, computed, inject, signal } from '@angular/core';
import { Api, AuthStore, ROLE_LABELS, errorMessage } from './api';

@Component({
  selector: 'app-account-page',
  template: `
    <div class="page narrow">
      <h1>My account</h1>
      @if (auth.staff(); as s) {
        <section class="card">
          <h2>{{ s.name }}</h2>
          <p class="muted" style="margin: 0">Signed in as <code>{{ s.username }}</code> · {{ roleLabels[s.role] }}</p>
          <p class="muted small" style="margin-bottom: 0">Only the owner can change your name or role.</p>
        </section>
      }
      <section class="card">
        <h2>Change password</h2>
        @if (error(); as e) { <div class="notice bad" role="alert">{{ e }}</div> }
        @if (done()) { <div class="notice ok" role="status">Password changed. Your other devices are signed out.</div> }
        <form class="ticket-form" (submit)="submit($event)">
          <label class="stack">Current password
            <input #c type="password" autocomplete="current-password" [value]="current()" (input)="current.set(c.value)" required />
          </label>
          <div class="stack">
            <label for="acct-new">New password</label>
            <input #n id="acct-new" type="password" autocomplete="new-password" aria-describedby="acct-new-hint" [value]="next()" (input)="next.set(n.value)" required />
            <span id="acct-new-hint" class="muted small hint">At least 8 characters.</span>
          </div>
          <label class="stack">New password again
            <input #a type="password" autocomplete="new-password" [value]="again()" (input)="again.set(a.value)" required />
          </label>
          @if (mismatch()) { <span class="err small">The new passwords don't match.</span> }
          <button type="submit" class="btn primary" style="align-self: flex-start" [disabled]="busy() || !ready()">{{ busy() ? 'Saving…' : 'Change password' }}</button>
        </form>
      </section>
    </div>
  `,
})
export class AccountPage {
  private readonly api = inject(Api);
  readonly auth = inject(AuthStore);
  readonly roleLabels = ROLE_LABELS;
  readonly current = signal('');
  readonly next = signal('');
  readonly again = signal('');
  readonly busy = signal(false);
  readonly done = signal(false);
  readonly error = signal<string | null>(null);
  readonly mismatch = computed(() => !!this.again() && this.again() !== this.next());
  readonly ready = computed(() => !!this.current() && this.next().length >= 8 && this.next() === this.again());

  async submit(e: Event) {
    e.preventDefault();
    this.busy.set(true);
    this.error.set(null);
    this.done.set(false);
    try {
      await this.api.changePassword(this.current(), this.next());
      this.done.set(true);
      this.current.set('');
      this.next.set('');
      this.again.set('');
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }
}
