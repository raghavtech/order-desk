import { Component, ElementRef, computed, input, output, signal, viewChild } from '@angular/core';
import { CartLine, Menu, MenuItem, ModifierGroup, money } from './api';

/** Picks the choices, quantity and note for one item before it goes in the cart. */
@Component({
  selector: 'app-choice-dialog',
  styles: [`
    .group { border: 0; padding: 0; margin: 0; }
    .group legend { font-weight: 600; font-size: 14px; margin-bottom: 6px; }
    .opts { display: flex; flex-wrap: wrap; gap: 8px; }
    .opt { display: inline-flex; align-items: center; gap: 6px; padding: 8px 12px; border: 1px solid var(--line); border-radius: 8px; cursor: pointer; font-size: 15px; }
    .opt:has(input:checked) { border-color: var(--accent); background: var(--accent-soft); }
    .opt.off { opacity: .5; cursor: not-allowed; }
    .opt input { margin: 0; accent-color: var(--accent); }
    .need { color: var(--bad-ink); font-size: 12px; font-weight: 500; margin-left: 6px; }
    .qty { display: inline-flex; align-items: center; gap: 8px; }
    .qty button { width: 34px; height: 34px; font-size: 18px; padding: 0; }
  `],
  template: `
    <dialog #dlg class="form-dialog" (close)="closed.emit()" aria-labelledby="choice-title">
      @if (item(); as it) {
        <form (submit)="add($event)">
          <h2 id="choice-title">{{ it.name }} <span class="muted" style="font-weight: 400">{{ fmt(it.priceCents) }}</span></h2>
          @if (it.description) { <p class="muted small" style="margin: -6px 0 0">{{ it.description }}</p> }
          @for (g of groups(); track g.id) {
            <fieldset class="group">
              <legend>{{ g.name }}
                @if (g.minChoices > 0 && count(g) < g.minChoices) { <span class="need">Required</span> }
                @else if (g.maxChoices > 1) { <span class="muted small">· up to {{ g.maxChoices }}</span> }
              </legend>
              <div class="opts">
                @for (m of g.modifiers; track m.id) {
                  <label class="opt" [class.off]="!m.available">
                    <input [type]="g.maxChoices === 1 ? 'radio' : 'checkbox'" [name]="g.id" [checked]="chosen().includes(m.id)" [disabled]="!m.available"
                      (change)="pick(g, m.id, $any($event.target).checked)" />
                    {{ m.name }}
                    @if (m.priceDeltaCents) { <span class="muted small">{{ m.priceDeltaCents > 0 ? '+' : '' }}{{ fmt(m.priceDeltaCents) }}</span> }
                    @if (!m.available) { <span class="tag bad-soft">86</span> }
                  </label>
                }
              </div>
            </fieldset>
          }
          <div class="row" style="justify-content: space-between; align-items: flex-end">
            <div class="stack">
              <span id="qty-label">Quantity</span>
              <span class="qty" role="group" aria-labelledby="qty-label">
                <button type="button" class="btn" (click)="qty.set(Math.max(1, qty() - 1))" aria-label="One fewer">−</button>
                <b class="num" aria-live="polite">{{ qty() }}</b>
                <button type="button" class="btn" (click)="qty.set(Math.min(99, qty() + 1))" aria-label="One more">+</button>
              </span>
            </div>
            <label class="stack grow" style="min-width: 200px">Note for the kitchen
              <input #nt type="text" placeholder="No onions" [value]="note()" (input)="note.set(nt.value)" maxlength="300" />
            </label>
          </div>
          <div class="foot">
            <span class="muted grow">{{ fmt(total()) }}</span>
            <button type="button" class="btn" (click)="close()">Cancel</button>
            <button type="submit" class="btn primary" [disabled]="!complete()">{{ editing() ? 'Update' : 'Add to order' }}</button>
          </div>
        </form>
      }
    </dialog>
  `,
})
export class ChoiceDialog {
  readonly menu = input.required<Menu>();
  readonly currency = input('USD');
  readonly closed = output<void>();
  readonly done = output<{ line: CartLine; index: number | null }>();
  readonly Math = Math;

  readonly item = signal<MenuItem | null>(null);
  readonly chosen = signal<string[]>([]);
  readonly qty = signal(1);
  readonly note = signal('');
  readonly editing = signal<number | null>(null);
  private readonly dlg = viewChild.required<ElementRef<HTMLDialogElement>>('dlg');

  readonly groups = computed(() => {
    const it = this.item();
    const all = this.menu().groups;
    return it ? it.groupIds.map((id) => all.find((g) => g.id === id)).filter((g): g is ModifierGroup => !!g) : [];
  });
  readonly complete = computed(() => this.groups().every((g) => this.count(g) >= g.minChoices && this.count(g) <= g.maxChoices));
  readonly total = computed(() => {
    const it = this.item();
    if (!it) return 0;
    const mods = this.groups().flatMap((g) => g.modifiers).filter((m) => this.chosen().includes(m.id));
    return (it.priceCents + mods.reduce((s, m) => s + m.priceDeltaCents, 0)) * this.qty();
  });

  open(item: MenuItem, line: CartLine | null = null, index: number | null = null) {
    this.item.set(item);
    this.chosen.set(line ? [...line.modifierIds] : []);
    this.qty.set(line?.qty ?? 1);
    this.note.set(line?.note ?? '');
    this.editing.set(index);
    queueMicrotask(() => this.dlg().nativeElement.showModal());
  }

  close() {
    this.dlg().nativeElement.close();
  }

  count(g: ModifierGroup) {
    return g.modifiers.filter((m) => this.chosen().includes(m.id)).length;
  }

  pick(g: ModifierGroup, id: string, on: boolean) {
    const inGroup = new Set(g.modifiers.map((m) => m.id));
    this.chosen.update((c) => {
      if (g.maxChoices === 1) return [...c.filter((x) => !inGroup.has(x)), id];
      if (!on) return c.filter((x) => x !== id);
      return this.count(g) >= g.maxChoices ? c : [...c, id];
    });
  }

  fmt(c: number) {
    return money(c, this.currency());
  }

  add(e: Event) {
    e.preventDefault();
    if (!this.complete()) return;
    this.done.emit({ line: { itemId: this.item()!.id, qty: this.qty(), modifierIds: this.chosen(), note: this.note().trim() }, index: this.editing() });
    this.close();
  }
}
