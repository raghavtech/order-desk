import { Component, ElementRef, computed, inject, input, output, signal, viewChild } from '@angular/core';
import { ItemInput, Menu, MenuApi, MenuItem, Vocabulary, errorMessage, hhmm, minutesOf } from './api';

const TAG_LABELS: Record<string, string> = {
  vegetarian: 'Vegetarian', vegan: 'Vegan', spicy: 'Spicy', gluten_free: 'Gluten-free', halal: 'Halal', popular: 'Popular',
  house_special: 'House special (the assistant recommends it)',
};

/** Adds or edits a menu item. Opened by the menu page with an item, or with null to add one. */
@Component({
  selector: 'app-item-dialog',
  template: `
    <dialog #dlg class="form-dialog wide" (close)="closed.emit()" aria-labelledby="item-dlg-title">
      @if (draft(); as d) {
        <form (submit)="save($event)">
          <h2 id="item-dlg-title">{{ item() ? 'Edit ' + item()!.name : 'Add an item' }}</h2>
          @if (error(); as e) { <div class="notice bad" role="alert" style="margin: 0">{{ e }}</div> }
          <div class="grid2">
            <label class="stack">Name
              <input #nm type="text" [value]="d.name" (input)="patch({ name: nm.value })" required />
            </label>
            <label class="stack">Category
              <select #cat (change)="patch({ categoryId: cat.value })">
                @for (c of menu().categories; track c.id) { <option [value]="c.id" [selected]="c.id === d.categoryId">{{ c.name }}</option> }
              </select>
            </label>
          </div>
          <div class="grid2">
            <label class="stack">Price
              <input #pr type="number" min="0" step="0.01" class="money-input" [value]="price()" (input)="price.set(pr.value)" required />
            </label>
            <div class="stack">
              <label for="item-prep">Prep time</label>
              <span class="row"><input #pp id="item-prep" type="number" min="0" max="240" [value]="d.prepMinutes" (input)="patch({ prepMinutes: +pp.value })" /> <span class="unit">minutes</span></span>
            </div>
            <label class="stack">Station
              <select #st (change)="patch({ stationId: st.value || null })">
                <option value="" [selected]="!d.stationId">None</option>
                @for (s of menu().stations; track s.id) { <option [value]="s.id" [selected]="s.id === d.stationId">{{ s.name }}</option> }
              </select>
            </label>
          </div>
          <label class="stack">Description
            <textarea #ds class="plain" rows="2" [value]="d.description" (input)="patch({ description: ds.value })"></textarea>
          </label>
          <div class="stack">
            <label for="item-aliases">Other names callers use</label>
            <input #al id="item-aliases" type="text" aria-describedby="item-aliases-hint" [value]="d.aliases.join(', ')" (change)="patch({ aliases: split(al.value) })" />
            <span id="item-aliases-hint" class="muted small hint">Separated by commas, such as "CTM, chicken tikka masala". They help the phone assistant recognise the item.</span>
          </div>
          @if (menu().groups.length) {
            <fieldset class="plain">
              <legend>Choices</legend>
              <div class="checks">
                @for (g of menu().groups; track g.id) {
                  <label><input type="checkbox" class="toggle" [checked]="d.groupIds.includes(g.id)" (change)="toggle('groupIds', g.id)" />
                    {{ g.name }}@if (g.minChoices > 0) { <span class="muted">(required)</span> }</label>
                }
              </div>
            </fieldset>
          }
          <fieldset class="plain">
            <legend>Allergens</legend>
            <div class="checks">
              @for (a of allergens(); track a[0]) {
                <label><input type="checkbox" class="toggle" [checked]="d.allergens.includes(a[0])" (change)="toggle('allergens', a[0])" />{{ a[1] }}</label>
              }
            </div>
          </fieldset>
          <fieldset class="plain">
            <legend>Tags</legend>
            <div class="checks">
              @for (t of vocabulary()?.tags ?? []; track t) {
                <label><input type="checkbox" class="toggle" [checked]="d.tags.includes(t)" (change)="toggle('tags', t)" />{{ tagLabels[t] ?? t }}</label>
              }
            </div>
          </fieldset>
          <fieldset class="plain">
            <legend>When it's served</legend>
            <div class="row">
              <label class="switch"><input type="checkbox" class="toggle" [checked]="d.availableFrom == null" (change)="allDay($any($event.target).checked)" />All day</label>
              @if (d.availableFrom != null) {
                <label class="row small">From <input #f type="time" [value]="hhmm(d.availableFrom)" (change)="patch({ availableFrom: minutesOf(f.value) })" /></label>
                <label class="row small">until <input #u type="time" [value]="hhmm(d.availableUntil)" (change)="patch({ availableUntil: minutesOf(u.value) })" /></label>
              }
            </div>
          </fieldset>
          <label class="switch"><input type="checkbox" class="toggle" [checked]="d.available" (change)="patch({ available: $any($event.target).checked })" />In stock</label>
          <div class="foot">
            @if (item()) { <button type="button" class="link danger" (click)="remove()" [disabled]="busy()">Delete item</button> }
            <span class="grow"></span>
            <button type="button" class="btn" (click)="close()">Cancel</button>
            <button type="submit" class="btn primary" [disabled]="busy() || !d.name.trim() || !d.categoryId">{{ busy() ? 'Saving…' : 'Save' }}</button>
          </div>
        </form>
      }
    </dialog>
  `,
})
export class ItemDialog {
  private readonly api = inject(MenuApi);
  readonly menu = input.required<Menu>();
  readonly vocabulary = input<Vocabulary | null>(null);
  readonly closed = output<void>();
  readonly saved = output<string>();
  readonly tagLabels = TAG_LABELS;
  readonly hhmm = hhmm;
  readonly minutesOf = minutesOf;

  readonly item = signal<MenuItem | null>(null);
  readonly draft = signal<ItemInput | null>(null);
  readonly price = signal('');
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly allergens = computed(() => Object.entries(this.vocabulary()?.allergens ?? {}));
  private readonly dlg = viewChild.required<ElementRef<HTMLDialogElement>>('dlg');

  open(item: MenuItem | null, categoryId?: string) {
    this.item.set(item);
    this.error.set(null);
    const m = this.menu();
    this.draft.set(item ? structuredClone({ ...item }) : {
      categoryId: categoryId ?? m.categories[0]?.id ?? '', name: '', description: '', priceCents: 0, prepMinutes: 10,
      stationId: m.stations[0]?.id ?? null, allergens: [], tags: [], aliases: [], available: true,
      availableFrom: null, availableUntil: null, groupIds: [],
    });
    this.price.set(item ? (item.priceCents / 100).toFixed(2) : '');
    queueMicrotask(() => this.dlg().nativeElement.showModal());
  }

  close() {
    this.dlg().nativeElement.close();
  }

  patch(p: Partial<ItemInput>) {
    this.draft.update((d) => (d ? { ...d, ...p } : d));
  }

  toggle(key: 'groupIds' | 'allergens' | 'tags', value: string) {
    const cur = this.draft()![key];
    this.patch({ [key]: cur.includes(value) ? cur.filter((x) => x !== value) : [...cur, value] });
  }

  allDay(on: boolean) {
    this.patch(on ? { availableFrom: null, availableUntil: null } : { availableFrom: 11 * 60, availableUntil: 15 * 60 });
  }

  split(v: string) {
    return v.split(',').map((x) => x.trim()).filter(Boolean);
  }

  async save(e: Event) {
    e.preventDefault();
    const d = this.draft()!;
    const cents = Math.round(Number(this.price()) * 100);
    if (!Number.isFinite(cents) || cents < 0) {
      this.error.set('Give the item a price.');
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const body: ItemInput = { ...d, priceCents: cents };
      const it = this.item();
      if (it) {
        await this.api.updateItem(it.id, body);
        this.saved.emit(`Saved ${d.name}.`);
      } else {
        await this.api.createItem(body);
        this.saved.emit(`Added ${d.name}.`);
      }
      this.close();
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }

  async remove() {
    const it = this.item()!;
    if (!confirm(`Delete ${it.name} from the menu? Past orders keep it.`)) return;
    this.busy.set(true);
    try {
      await this.api.deleteItem(it.id);
      this.saved.emit(`Deleted ${it.name}.`);
      this.close();
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }
}
