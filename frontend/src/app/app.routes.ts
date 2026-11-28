import { inject } from '@angular/core';
import { CanActivateFn, Router, Routes } from '@angular/router';
import { Api, AuthStore } from './api';
import { LoginPage } from './login-page';
import { SetupPage } from './setup-page';
import { HomePage } from './home-page';
import { StaffPage } from './staff-page';
import { SettingsPage } from './settings-page';
import { AccountPage } from './account-page';
import { SystemPage } from './system-page';
import { MenuPage } from './menu-page';
import { BoardPage } from './board-page';
import { OrderEntryPage } from './order-entry-page';
import { KitchenPage } from './kitchen-page';
import { TestLinePage } from './test-line-page';
import { AssistantPage } from './assistant-page';
import { CallsPage } from './calls-page';
import { EvalPage } from './eval-page';

/** Signed in, and the owner if the page needs it; otherwise to sign-in, or setup on a brand-new server. */
function need(level: 'any' | 'front' | 'owner'): CanActivateFn {
  return async () => {
    const auth = inject(AuthStore);
    const router = inject(Router);
    const me = await auth.ensure();
    if (!me) return router.parseUrl('/login');
    if (level === 'owner' && !me.owner) return router.parseUrl('/');
    if (level === 'front' && me.staff.role === 'KITCHEN') return router.parseUrl('/kitchen');
    return true;
  };
}

/** Each role starts where it works: the kitchen on its display, the receptionist on the order board. */
const home: CanActivateFn = async () => {
  const router = inject(Router);
  const me = await inject(AuthStore).ensure();
  if (!me) return router.parseUrl('/login');
  if (me.staff.role === 'KITCHEN') return router.parseUrl('/kitchen');
  if (me.staff.role === 'RECEPTIONIST') return router.parseUrl('/board');
  return true;
};

/** Sends a brand-new server to setup, and an already set-up one away from it. */
const setupGuard = (wantSetup: boolean): CanActivateFn => async () => {
  const router = inject(Router);
  try {
    const { required } = await inject(Api).setupState();
    if (required === wantSetup) return true;
    return router.parseUrl(wantSetup ? '/login' : '/setup');
  } catch {
    return true;
  }
};

export const routes: Routes = [
  { path: 'setup', component: SetupPage, canActivate: [setupGuard(true)], title: 'Set up · Order Desk' },
  { path: 'login', component: LoginPage, canActivate: [setupGuard(false)], title: 'Sign in · Order Desk' },
  { path: '', pathMatch: 'full', component: HomePage, canActivate: [home], title: 'Order Desk' },
  { path: 'board', component: BoardPage, canActivate: [need('front')], title: 'Orders · Order Desk' },
  { path: 'orders/new', component: OrderEntryPage, canActivate: [need('front')], title: 'New order · Order Desk' },
  { path: 'orders/:id/edit', component: OrderEntryPage, canActivate: [need('front')], title: 'Change order · Order Desk' },
  { path: 'kitchen', component: KitchenPage, canActivate: [need('any')], title: 'Kitchen · Order Desk' },
  { path: 'menu', component: MenuPage, canActivate: [need('front')], title: 'Menu · Order Desk' },
  { path: 'test-line', component: TestLinePage, canActivate: [need('front')], title: 'Test line · Order Desk' },
  { path: 'assistant', component: AssistantPage, canActivate: [need('front')], title: 'Phone assistant · Order Desk' },
  { path: 'calls', component: CallsPage, canActivate: [need('owner')], title: 'Calls · Order Desk' },
  { path: 'calls/:id', component: CallsPage, canActivate: [need('owner')], title: 'Call · Order Desk' },
  { path: 'eval', component: EvalPage, canActivate: [need('owner')], title: 'Evaluation · Order Desk' },
  { path: 'account', component: AccountPage, canActivate: [need('any')], title: 'My account · Order Desk' },
  { path: 'staff', component: StaffPage, canActivate: [need('owner')], title: 'Staff · Order Desk' },
  { path: 'settings', component: SettingsPage, canActivate: [need('owner')], title: 'Settings · Order Desk' },
  { path: 'system', component: SystemPage, canActivate: [need('owner')], title: 'System · Order Desk' },
  { path: '**', redirectTo: '' },
];
