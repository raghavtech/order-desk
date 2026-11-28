import { Component, computed, effect, inject, signal } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { filter, map } from 'rxjs';
import { Api, AuthStore, LiveEvents, ROLE_LABELS } from './api';

type Theme = 'light' | 'dark' | 'system';

/** Outline icons, 24-unit grid, drawn with the link's text colour. */
const ICONS: Record<string, string> = {
  home: 'M4 11 12 4l8 7v9h-5v-6H9v6H4z',
  board: 'M4 4h4v16H4zM10 4h4v10h-4zM16 4h4v13h-4z',
  add: 'M12 5v14M5 12h14',
  kitchen: 'M6 3v8a3 3 0 0 0 6 0V3M9 3v18M17 3c-2 2-2 6 0 8v10',
  menu: 'M5 4h14v16H5zM8 8h8M8 12h8M8 16h5',
  phone: 'M5 4h4l2 5-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a2 2 0 0 1-2 2A16 16 0 0 1 3 6a2 2 0 0 1 2-2z',
  calls: 'M4 5h12v8H9l-4 3v-3H4zM16 9h4v8h-1v3l-4-3h-4v-2',
  eval: 'M4 20V10M10 20V4M16 20v-7M22 20H2',
  staff: 'M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM3 20c0-3.3 2.7-6 6-6s6 2.7 6 6M16 4.5a3.5 3.5 0 0 1 0 6.5M18 14c2 .8 3 2.8 3 6',
  settings: 'M4 7h10M18 7h2M4 17h4M12 17h8M16 5v4M10 15v4',
  system: 'M4 5h16v10H4zM9 19h6M12 15v4',
  account: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21c0-4 3.6-7 8-7s8 3 8 7',
  assistant: 'M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM6 11a6 6 0 0 0 12 0M12 17v4M9 21h6',
};

interface NavLink {
  path: string;
  label: string;
  icon: string;
}

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, NgTemplateOutlet],
  template: `
    <div [class.shell]="staff() && !kiosk()">
      @if (staff() && !kiosk()) { @let s = staff()!;
        <aside class="sidebar">
          <a class="brand" routerLink="/"><img src="favicon.svg" alt="" width="26" height="26" />
            <span>{{ shop() }}<small>Order Desk</small></span></a>
          <nav aria-label="Main">
            <div class="nav-group">
              @if (auth.owner()) {
                <ng-container *ngTemplateOutlet="link; context: { $implicit: { path: '/', label: 'Today', icon: 'home' } }" />
              }
              @if (auth.role() !== 'KITCHEN') {
                @for (l of frontLinks; track l.path) { <ng-container *ngTemplateOutlet="link; context: { $implicit: l }" /> }
              }
              <ng-container *ngTemplateOutlet="link; context: { $implicit: { path: '/kitchen', label: 'Kitchen display', icon: 'kitchen' } }" />
            </div>
            @if (auth.owner()) {
              <div class="nav-group">
                <div class="nav-label">Shop</div>
                @for (l of ownerLinks; track l.path) { <ng-container *ngTemplateOutlet="link; context: { $implicit: l }" /> }
              </div>
            }
            <div class="nav-group">
              <div class="nav-label">You</div>
              <ng-container *ngTemplateOutlet="link; context: { $implicit: { path: '/account', label: 'My account', icon: 'account' } }" />
            </div>
          </nav>
          <div class="sidebar-foot">
            <div class="seg" role="group" aria-label="Theme">
              @for (t of themes; track t.id) {
                <button type="button" [class.on]="theme() === t.id" [attr.aria-pressed]="theme() === t.id" (click)="setTheme(t.id)">{{ t.label }}</button>
              }
            </div>
            <div class="user-row">
              <a class="who" routerLink="/account" aria-label="Your account">
                <span class="avatar" aria-hidden="true">{{ initials() }}</span>
                <span class="who-text"><b>{{ s.name }}</b><span class="muted">{{ roleLabel() }}</span></span>
              </a>
              <button type="button" class="link" (click)="logout()">Sign out</button>
            </div>
          </div>
        </aside>
      }
      <div class="main-col">
        <main><router-outlet /></main>
      </div>
    </div>

    <ng-template #link let-l>
      <a class="nav-link" [routerLink]="l.path" routerLinkActive="active" [routerLinkActiveOptions]="{ exact: l.path === '/' }">
        <svg viewBox="0 0 24 24" aria-hidden="true"><path [attr.d]="icons[l.icon]" /></svg>{{ l.label }}
      </a>
    </ng-template>
  `,
})
export class App {
  readonly icons = ICONS;
  readonly frontLinks: NavLink[] = [
    { path: '/board', label: 'Orders', icon: 'board' },
    { path: '/orders/new', label: 'New order', icon: 'add' },
    { path: '/menu', label: 'Menu', icon: 'menu' },
    { path: '/test-line', label: 'Test line', icon: 'phone' },
    { path: '/assistant', label: 'Phone assistant', icon: 'assistant' },
  ];
  readonly ownerLinks: NavLink[] = [
    { path: '/calls', label: 'Calls', icon: 'calls' },
    { path: '/eval', label: 'Evaluation', icon: 'eval' },
    { path: '/staff', label: 'Staff', icon: 'staff' },
    { path: '/settings', label: 'Settings', icon: 'settings' },
    { path: '/system', label: 'System', icon: 'system' },
  ];
  readonly themes: { id: Theme; label: string }[] = [
    { id: 'light', label: 'Light' },
    { id: 'dark', label: 'Dark' },
    { id: 'system', label: 'System' },
  ];

  readonly auth = inject(AuthStore);
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly live = inject(LiveEvents);
  /** The kitchen display fills the screen, without the sidebar. */
  readonly kiosk = toSignal(this.router.events.pipe(
    filter((e): e is NavigationEnd => e instanceof NavigationEnd),
    map((e) => e.urlAfterRedirects.startsWith('/kitchen')),
  ), { initialValue: location.hash.startsWith('#/kitchen') });

  constructor() {
    // Live updates run while someone is signed in.
    effect(() => (this.staff() ? this.live.start() : this.live.stop()));
  }
  readonly staff = this.auth.staff;
  readonly shop = computed(() => (this.auth.me() || null)?.shop ?? '');
  readonly initials = computed(() => (this.staff()?.name ?? '').split(/\s+/).filter(Boolean).map((w) => w[0]).slice(0, 2).join('').toUpperCase());
  readonly roleLabel = computed(() => {
    const s = this.staff();
    return s ? ROLE_LABELS[s.role] : '';
  });

  readonly theme = signal<Theme>((document.documentElement.dataset['theme'] as Theme) || 'light');

  setTheme(t: Theme) {
    this.theme.set(t);
    document.documentElement.dataset['theme'] = t;
    try {
      localStorage.setItem('orderdesk.theme', t);
    } catch {
      // Private browsing: the choice lasts for this page only.
    }
  }

  async logout() {
    try {
      await this.api.logout();
    } finally {
      this.auth.set(false);
      await this.router.navigate(['/login']);
    }
  }
}
