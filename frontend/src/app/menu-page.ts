import { Component, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
import { AuthStore, LiveEvents, Menu, MenuApi, MenuItem, Vocabulary, errorMessage, hhmm, money } from './api';
import { GroupDialog } from './group-dialog';
import { ItemDialog } from './item-dialog';

type Tab = 'items' | 'choices' | 'setup';

/** The menu. The owner edits it; receptionists use it to mark items and choices out of stock. */
@Component({
  selector: 'app-menu-page',
  imports: [ItemDialog, GroupDialog],
  styles: [`
    .cat-head { display: flex; justify-content: space-between; align-items: center; margin: 22px 0 8px; }
    .cat-head h2 { font-size: 16px; }
    .item-name b { font-weight: 600; }
    .item-sub { font-size: 12px; white-space: normal; max-width: 420px; }
    td.wrap { white-space: normal; }
    table.items { table-layout: fixed; }
    table.items col.price { width: 90px; } table.items col.prep { width: 80px; } table.items col.station { width: 100px; }
    table.items col.choices { width: 190px; } table.items col.stock { width: 90px; } table.items col.edit { width: 56px; }
    tr.out td:not(:last-child) { color: var(--muted); }
    tr.out .item-name b { text-decoration: line-through; }
    .toolbar { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin: 12px 0 4px; }
    .toolbar input[type=search] { width: 260px; }
    .simple-list { list-style: none; margin: 0; padding: 0; }
    .simple-list li { display: flex; gap: 10px; align-items: center; padding: 8px 0; border-bottom: 1px solid var(--line); }
    .simple-list li:last-child { border-bottom: 0; }
    .simple-list input[type=text] { flex: 1; }
    .two { display: grid; grid-template-columns: repeat(auto-fit, minmax(320px, 1fr)); gap: 16px; }
    .mods-inline { display: flex; flex-wrap: wrap; gap: 6px; }
  `],
  template: `
    <div class="page wide">
      <div class="page-head">
        <div>
          <h1>Menu</h1>
          <p class="muted lead">{{ owner() ? 'What you sell, what it costs, and how long it takes. Order entry and the phone assistant use this menu.' : 'Mark items out of stock (86) when the kitchen runs out. Order entry stops offering them at once.' }}</p>
        </div>
        @if (owner() && tab() === 'items' && menu()?.categories?.length) {
          <button type="button" class="btn primary" (click)="itemDlg().open(null)">Add item</button>
        }
        @if (owner() && tab() === 'choices') {
          <button type="button" class="btn primary" (click)="groupDlg().show(null)">Add choice</button>
        }
      </div>

      @if (error(); as e) { <div class="notice bad" role="alert">{{ e }}</div> }
      @if (notice(); as n) { <div class="notice ok" role="status">{{ n }}</div> }

      @if (menu(); as m) {
        @if (owner()) {
          <div class="seg tabs" role="tablist" aria-label="Menu sections">
            <button type="button" role="tab" [class.on]="tab() === 'items'" [attr.aria-selected]="tab() === 'items'" (click)="tab.set('items')">Items</button>
            <button type="button" role="tab" [class.on]="tab() === 'choices'" [attr.aria-selected]="tab() === 'choices'" (click)="tab.set('choices')">Choices</button>
            <button type="button" role="tab" [class.on]="tab() === 'setup'" [attr.aria-selected]="tab() === 'setup'" (click)="tab.set('setup')">Categories and stations</button>
          </div>
        }

        @if (tab() === 'items') {
          @if (!m.items.length) {
            <section class="card empty">
              <h2>No menu yet</h2>
              @if (owner()) {
                <p>Start with the sample menu for an Indian takeaway and change it to yours, or build your own.</p>
                <div class="row" style="justify-content: center">
                  <button type="button" class="btn primary" [disabled]="busy()" (click)="loadSample()">Load the sample menu</button>
                  <button type="button" class="btn" (click)="tab.set('setup')">Start from scratch</button>
                </div>
              } @else {
                <p>The owner hasn't set up the menu yet.</p>
              }
            </section>
          } @else {
            <div class="toolbar">
              <input #q type="search" placeholder="Find an item" aria-label="Find an item" [value]="query()" (input)="query.set(q.value)" />
              <label class="switch"><input type="checkbox" class="toggle" [checked]="onlyOut()" (change)="onlyOut.set($any($event.target).checked)" />Only out of stock ({{ outCount() }})</label>
            </div>
            @for (c of sections(); track c.id) {
              <div class="cat-head">
                <h2>{{ c.name }} <span class="muted">· {{ c.items.length }}</span></h2>
                @if (owner()) { <button type="button" class="link" (click)="itemDlg().open(null, c.id)">Add to {{ c.name }}</button> }
              </div>
              <section class="card" style="margin-top: 0">
                <div class="table-wrap">
                  <table class="items">
                    <colgroup><col /><col class="price" /><col class="prep" /><col class="station" /><col class="choices" /><col class="stock" />@if (owner()) {<col class="edit" />}</colgroup>
                    <thead><tr><th>Item</th><th class="r">Price</th><th class="r">Prep</th><th>Station</th><th>Choices</th><th>In stock</th>@if (owner()) {<th></th>}</tr></thead>
                    <tbody>
                      @for (i of c.items; track i.id) {
                        <tr [class.out]="!i.available">
                          <td class="wrap">
                            <div class="item-name"><b>{{ i.name }}</b>
                              @for (t of i.tags; track t) { <span class="tag plain" style="margin-left: 6px">{{ t.replace('_', '-') }}</span> }
                              @if (i.availableFrom != null) { <span class="tag warn" style="margin-left: 6px">{{ hhmm(i.availableFrom) }}–{{ hhmm(i.availableUntil) }}</span> }
                            </div>
                            <div class="item-sub muted">
                              @if (i.allergens.length) { <span>Contains {{ allergenNames(i.allergens) }}.</span> }
                              @if (i.aliases.length) { <span> Also called {{ i.aliases.join(', ') }}.</span> }
                            </div>
                          </td>
                          <td class="r num">{{ fmt(i.priceCents) }}</td>
                          <td class="r num">{{ i.prepMinutes }} min</td>
                          <td>{{ stationName(i.stationId) }}</td>
                          <td class="wrap small">{{ groupNames(i.groupIds) }}</td>
                          <td>
                            <label class="switch"><input type="checkbox" class="toggle" [checked]="i.available" [disabled]="busy()"
                              (change)="setAvailable(i, $any($event.target).checked)" [attr.aria-label]="i.name + ' in stock'" />
                              @if (!i.available) { <span class="tag bad-soft">86</span> }
                            </label>
                          </td>
                          @if (owner()) { <td class="r"><button type="button" class="link" (click)="itemDlg().open(i)">Edit</button></td> }
                        </tr>
                      }
                    </tbody>
                  </table>
                </div>
              </section>
            } @empty {
              <p class="muted">Nothing matches.</p>
            }
          }
        }

        @if (tab() === 'choices') {
          <p class="muted" style="margin-top: 0">Choices are the options an item can have, such as spice level or protein. Add them to items in the item editor.</p>
          @for (g of m.groups; track g.id) {
            <section class="card">
              <div class="card-head">
                <h2>{{ g.name }} <span class="muted small">· {{ g.minChoices > 0 ? 'required' : 'optional' }}, {{ g.minChoices === g.maxChoices ? 'pick ' + g.minChoices : 'pick ' + g.minChoices + '–' + g.maxChoices }} · on {{ usage(g.id) }} items</span></h2>
                @if (owner()) { <button type="button" class="link" (click)="groupDlg().show(g)">Edit</button> }
              </div>
              <div class="mods-inline">
                @for (o of g.modifiers; track o.id) {
                  <label class="chip" [class.on]="o.available" style="display: inline-flex; gap: 6px; align-items: center">
                    <input type="checkbox" class="toggle" [checked]="o.available" (change)="setModifierAvailable(o.id, o.name, $any($event.target).checked)" [attr.aria-label]="o.name + ' in stock'" />
                    {{ o.name }}@if (o.priceDeltaCents) { <span class="muted">{{ o.priceDeltaCents > 0 ? '+' : '' }}{{ fmt(o.priceDeltaCents) }}</span> }
                  </label>
                }
              </div>
            </section>
          } @empty {
            <section class="card empty small"><p>No choices yet.</p></section>
          }
        }

        @if (tab() === 'setup') {
          <div class="two">
            <section class="card">
              <h2>Categories</h2>
              <p class="muted small" style="margin-top: 0">The sections of the menu, in the order they're shown.</p>
              <ul class="simple-list">
                @for (c of m.categories; track c.id; let i = $index, last = $last) {
                  <li>
                    <input #cn type="text" [value]="c.name" [attr.aria-label]="'Category ' + c.name" (change)="renameCategory(c.id, cn.value, c.sort)" />
                    <button type="button" class="link" [disabled]="i === 0" (click)="moveCategory(i, -1)" [attr.aria-label]="'Move ' + c.name + ' up'">↑</button>
                    <button type="button" class="link" [disabled]="last" (click)="moveCategory(i, 1)" [attr.aria-label]="'Move ' + c.name + ' down'">↓</button>
                    <button type="button" class="link danger" (click)="deleteCategory(c.id, c.name)">Delete</button>
                  </li>
                }
              </ul>
              <form class="row" style="margin-top: 10px" (submit)="addCategory($event, newCat.value); newCat.value = ''">
                <input #newCat type="text" placeholder="New category" aria-label="New category name" class="grow" />
                <button type="submit" class="btn">Add</button>
              </form>
            </section>
            <section class="card">
              <h2>Kitchen stations</h2>
              <p class="muted small" style="margin-top: 0">Where each item is made, such as the tandoor or the fryer. Shown on kitchen tickets.</p>
              <ul class="simple-list">
                @for (s of m.stations; track s.id) {
                  <li>
                    <input #sn type="text" [value]="s.name" [attr.aria-label]="'Station ' + s.name" (change)="renameStation(s.id, sn.value, s.sort)" />
                    <button type="button" class="link danger" (click)="deleteStation(s.id, s.name)">Delete</button>
                  </li>
                }
              </ul>
              <form class="row" style="margin-top: 10px" (submit)="addStation($event, newSt.value); newSt.value = ''">
                <input #newSt type="text" placeholder="New station" aria-label="New station name" class="grow" />
                <button type="submit" class="btn">Add</button>
              </form>
            </section>
          </div>
        }

        <app-item-dialog #itemRef [menu]="m" [vocabulary]="vocabulary()" (saved)="done($event)" (closed)="0" />
        <app-group-dialog #groupRef [vocabulary]="vocabulary()" (saved)="done($event)" (closed)="0" />
      } @else if (!error()) {
        <p class="muted">Loading…</p>
      }
    </div>
  `,
})
export class MenuPage {
  private readonly api = inject(MenuApi);
  private readonly auth = inject(AuthStore);
  private readonly live = inject(LiveEvents);
  readonly owner = this.auth.owner;
  readonly hhmm = hhmm;

  readonly menu = signal<Menu | null>(null);
  readonly vocabulary = signal<Vocabulary | null>(null);
  readonly tab = signal<Tab>('items');
  readonly query = signal('');
  readonly onlyOut = signal(false);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly itemDlg = viewChild.required<ItemDialog>('itemRef');
  readonly groupDlg = viewChild.required<GroupDialog>('groupRef');

  readonly outCount = computed(() => this.menu()?.items.filter((i) => !i.available).length ?? 0);
  readonly sections = computed(() => {
    const m = this.menu();
    if (!m) return [];
    const q = this.query().trim().toLowerCase();
    const match = (i: MenuItem) => (!this.onlyOut() || !i.available)
      && (!q || i.name.toLowerCase().includes(q) || i.aliases.some((a) => a.includes(q)));
    return m.categories
      .map((c) => ({ ...c, items: m.items.filter((i) => i.categoryId === c.id && match(i)) }))
      .filter((c) => c.items.length);
  });

  constructor() {
    void this.api.vocabulary().then((v) => this.vocabulary.set(v), () => {});
    // Reload when anyone changes the menu, including this page.
    effect(() => {
      this.live.menu();
      untracked(() => void this.load());
    });
  }

  async load() {
    try {
      this.menu.set(await this.api.menu());
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  fmt(cents: number) {
    return money(cents, this.auth.currency());
  }

  stationName(id: string | null) {
    return this.menu()?.stations.find((s) => s.id === id)?.name ?? '—';
  }

  groupNames(ids: string[]) {
    const gs = this.menu()?.groups ?? [];
    return ids.map((id) => gs.find((g) => g.id === id)?.name).filter(Boolean).join(', ') || '—';
  }

  allergenNames(keys: string[]) {
    const v = this.vocabulary()?.allergens ?? {};
    return keys.map((k) => (v[k] ?? k).toLowerCase()).join(', ');
  }

  usage(groupId: string) {
    return this.menu()?.items.filter((i) => i.groupIds.includes(groupId)).length ?? 0;
  }

  done(message: string) {
    this.notice.set(message);
    this.error.set(null);
    void this.load();
  }

  private async run(fn: () => Promise<unknown>, message?: string) {
    this.busy.set(true);
    this.error.set(null);
    this.notice.set(null);
    try {
      await fn();
      if (message) this.notice.set(message);
      await this.load();
    } catch (e) {
      this.error.set(errorMessage(e));
      await this.load();
    } finally {
      this.busy.set(false);
    }
  }

  loadSample() {
    return this.run(async () => {
      const r = await this.api.loadSample();
      this.notice.set(`Loaded ${r.items} items. Change anything to match your shop.`);
    });
  }

  setAvailable(i: MenuItem, available: boolean) {
    return this.run(() => this.api.setItemAvailable(i.id, available), available ? `${i.name} is back in stock.` : `${i.name} is out of stock (86).`);
  }

  setModifierAvailable(id: string, name: string, available: boolean) {
    return this.run(() => this.api.setModifierAvailable(id, available), available ? `${name} is back in stock.` : `${name} is out of stock.`);
  }

  addCategory(e: Event, name: string) {
    e.preventDefault();
    if (name.trim()) void this.run(() => this.api.createCategory(name.trim()), `Added ${name.trim()}.`);
  }

  renameCategory(id: string, name: string, sort: number) {
    return this.run(() => this.api.updateCategory(id, name, sort));
  }

  moveCategory(i: number, by: number) {
    const cats = [...this.menu()!.categories];
    const [c] = cats.splice(i, 1);
    cats.splice(i + by, 0, c);
    return this.run(() => Promise.all(cats.map((x, n) => this.api.updateCategory(x.id, x.name, n))));
  }

  deleteCategory(id: string, name: string) {
    if (confirm(`Delete the category ${name}?`)) void this.run(() => this.api.deleteCategory(id), `Deleted ${name}.`);
  }

  addStation(e: Event, name: string) {
    e.preventDefault();
    if (name.trim()) void this.run(() => this.api.createStation(name.trim()), `Added ${name.trim()}.`);
  }

  renameStation(id: string, name: string, sort: number) {
    return this.run(() => this.api.updateStation(id, name, sort));
  }

  deleteStation(id: string, name: string) {
    if (confirm(`Delete the station ${name}? Its items will have no station.`)) void this.run(() => this.api.deleteStation(id), `Deleted ${name}.`);
  }
}
