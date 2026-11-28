import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { Api, AuthStore, ROLE_LABELS, Role, Staff, errorMessage, when } from './api';
import { ConfirmDialog } from './confirm-dialog';

type Mode = { kind: 'add' } | { kind: 'edit'; staff: Staff } | { kind: 'password'; staff: Staff };

/** Staff accounts, for the owner. Accounts are deactivated, never deleted, so past orders keep who took them. */
@Component({
  selector: 'app-staff-page',
  imports: [ConfirmDialog],
  styles: [`
    dialog { border: 1px solid var(--line); border-radius: 12px; padding: 0; width: min(460px, calc(100vw - 32px));
      background: var(--surface); color: var(--ink); box-shadow: 0 20px 60px rgb(0 0 0 / 25%); }
    dialog::backdrop { background: rgb(15 20 25 / 45%); }
    dialog form { padding: 20px 22px 18px; }
    dialog h2 { font-size: 18px; margin: 0 0 14px; }
    .foot { display: flex; justify-content: flex-end; gap: 8px; margin-top: 6px; }
    tr.inactive td { color: var(--muted); }
    td .row { flex-wrap: nowrap; gap: 14px; }
  `],
  template: `
    <div class="page">
      <div class="page-head">
        <div>
          <h1>Staff</h1>
          <p class="muted lead">Everyone who signs in to Order Desk. Each person has their own account, and each kitchen screen has one too.</p>
        </div>
        <button type="button" class="btn primary" (click)="openAdd()">Add staff</button>
      </div>

      @if (error(); as e) { <div class="notice bad" role="alert">{{ e }}</div> }
      @if (notice(); as n) { <div class="notice ok" role="status">{{ n }}</div> }

      <section class="card">
        <div class="table-wrap">
          <table>
            <thead><tr><th>Name</th><th>Username</th><th>Role</th><th>Status</th><th>Added</th><th></th></tr></thead>
            <tbody>
              @for (s of staff(); track s.id) {
                <tr [class.inactive]="!s.active">
                  <td><b>{{ s.name }}</b>@if (s.id === me()?.id) { <span class="muted"> (you)</span> }</td>
                  <td><code>{{ s.username }}</code></td>
                  <td>{{ roleLabels[s.role] }}</td>
                  <td>@if (s.active) { <span class="tag ok">Active</span> } @else { <span class="tag plain">Deactivated</span> }</td>
                  <td class="muted">{{ when(s.createdAt) }}</td>
                  <td class="r">
                    <div class="row" style="justify-content: flex-end">
                      <button type="button" class="link" (click)="openEdit(s)">Edit</button>
                      <button type="button" class="link" (click)="openPassword(s)">Set password</button>
                      @if (s.id === me()?.id) {
                        <!-- Nobody deactivates their own account; another owner can. -->
                      } @else if (s.active) {
                        <button type="button" class="link danger" (click)="deactivating.set(s)">Deactivate</button>
                      } @else {
                        <button type="button" class="link" (click)="setActive(s, true)">Reactivate</button>
                      }
                    </div>
                  </td>
                </tr>
              } @empty {
                <tr><td colspan="6" class="muted">Loading…</td></tr>
              }
            </tbody>
          </table>
        </div>
      </section>
    </div>

    <dialog #dlg (close)="mode.set(null)" aria-labelledby="staff-dlg-title">
      @if (mode(); as m) {
        <form class="ticket-form" (submit)="submit($event)">
          <h2 id="staff-dlg-title">{{ m.kind === 'add' ? 'Add staff' : m.kind === 'edit' ? 'Edit ' + m.staff.name : 'New password for ' + m.staff.name }}</h2>
          @if (formError(); as e) { <div class="notice bad" role="alert" style="margin: 0">{{ e }}</div> }
          @if (m.kind !== 'password') {
            <label class="stack">Name
              <input #nm type="text" [value]="name()" (input)="name.set(nm.value)" required />
            </label>
          }
          @if (m.kind === 'add') {
            <label class="stack">Username
              <input #u type="text" autocapitalize="none" autocomplete="off" [value]="username()" (input)="username.set(u.value)" required />
            </label>
          }
          @if (m.kind !== 'password') {
            <div class="stack">
              <label for="staff-role">Role</label>
              <select #r id="staff-role" aria-describedby="staff-role-hint" (change)="role.set($any(r.value))">
                @for (o of roles; track o) { <option [value]="o" [selected]="role() === o">{{ roleLabels[o] }}</option> }
              </select>
              <span id="staff-role-hint" class="muted small hint">{{ roleHelp[role()] }}</span>
            </div>
          }
          @if (m.kind !== 'edit') {
            <div class="stack">
              <label for="staff-pw">{{ m.kind === 'add' ? 'Password' : 'New password' }}</label>
              <input #pw id="staff-pw" type="password" autocomplete="new-password" aria-describedby="staff-pw-hint" [value]="password()" (input)="password.set(pw.value)" required />
              <span id="staff-pw-hint" class="muted small hint">At least 8 characters. {{ m.kind === 'password' ? 'They will be signed out everywhere.' : 'Give it to them in person.' }}</span>
            </div>
          }
          <div class="foot">
            <button type="button" class="btn" (click)="close()">Cancel</button>
            <button type="submit" class="btn primary" [disabled]="busy() || !valid()">{{ busy() ? 'Saving…' : m.kind === 'add' ? 'Add' : 'Save' }}</button>
          </div>
        </form>
      }
    </dialog>

    <app-confirm-dialog
      [open]="!!deactivating()"
      [title]="'Deactivate ' + (deactivating()?.name ?? '') + '?'"
      message="They are signed out at once and can't sign in again until you reactivate them."
      [points]="['Orders they took keep their name.', 'You can reactivate the account at any time.']"
      confirmLabel="Deactivate"
      [busy]="busy()"
      [error]="formError()"
      (confirm)="setActive(deactivating()!, false)"
      (cancel)="deactivating.set(null); formError.set(null)" />
  `,
})
export class StaffPage {
  private readonly api = inject(Api);
  private readonly auth = inject(AuthStore);
  readonly when = when;
  readonly roleLabels = ROLE_LABELS;
  readonly roles: Role[] = ['RECEPTIONIST', 'KITCHEN', 'OWNER'];
  readonly roleHelp: Record<Role, string> = {
    OWNER: 'Everything, including staff, settings and call recordings.',
    RECEPTIONIST: 'Takes counter and phone orders and answers calls.',
    KITCHEN: 'For a kitchen screen. Stays signed in for 90 days.',
  };

  readonly me = this.auth.staff;
  readonly staff = signal<Staff[]>([]);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly mode = signal<Mode | null>(null);
  readonly deactivating = signal<Staff | null>(null);
  readonly name = signal('');
  readonly username = signal('');
  readonly role = signal<Role>('RECEPTIONIST');
  readonly password = signal('');
  readonly busy = signal(false);
  readonly formError = signal<string | null>(null);
  private readonly dlg = viewChild.required<ElementRef<HTMLDialogElement>>('dlg');

  readonly valid = computed(() => {
    const m = this.mode();
    if (!m) return false;
    if (m.kind === 'password') return this.password().length >= 8;
    if (!this.name().trim()) return false;
    return m.kind === 'edit' || (!!this.username().trim() && this.password().length >= 8);
  });

  constructor() {
    void this.load();
  }

  private async load() {
    try {
      this.staff.set(await this.api.staff());
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  private open(m: Mode) {
    this.formError.set(null);
    this.notice.set(null);
    this.password.set('');
    this.mode.set(m);
    // Opened after the form renders, so autofocus lands inside it.
    queueMicrotask(() => this.dlg().nativeElement.showModal());
  }

  openAdd() {
    this.name.set('');
    this.username.set('');
    this.role.set('RECEPTIONIST');
    this.open({ kind: 'add' });
  }

  openEdit(s: Staff) {
    this.name.set(s.name);
    this.role.set(s.role);
    this.open({ kind: 'edit', staff: s });
  }

  openPassword(s: Staff) {
    this.open({ kind: 'password', staff: s });
  }

  close() {
    this.dlg().nativeElement.close();
  }

  async submit(e: Event) {
    e.preventDefault();
    const m = this.mode();
    if (!m || !this.valid()) return;
    this.busy.set(true);
    this.formError.set(null);
    try {
      if (m.kind === 'add') {
        const s = await this.api.createStaff({ name: this.name().trim(), username: this.username().trim(), role: this.role(), password: this.password() });
        this.notice.set(`Added ${s.name}. They sign in as ${s.username}.`);
      } else if (m.kind === 'edit') {
        await this.api.updateStaff(m.staff.id, { name: this.name().trim(), role: this.role(), active: m.staff.active });
        this.notice.set(`Saved ${this.name().trim()}.`);
      } else {
        await this.api.resetPassword(m.staff.id, this.password());
        this.notice.set(`Set a new password for ${m.staff.name}.`);
      }
      this.close();
      await this.load();
    } catch (err) {
      this.formError.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }

  async setActive(s: Staff, active: boolean) {
    this.busy.set(true);
    this.formError.set(null);
    try {
      await this.api.updateStaff(s.id, { name: s.name, role: s.role, active });
      this.deactivating.set(null);
      this.notice.set(active ? `Reactivated ${s.name}.` : `Deactivated ${s.name}.`);
      await this.load();
    } catch (err) {
      if (active) this.error.set(errorMessage(err));
      else this.formError.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }
}
