import { Component, ElementRef, computed, inject, input, output, signal, viewChild } from '@angular/core';
import { GroupInput, MenuApi, ModifierGroup, Vocabulary, errorMessage } from './api';

type Row = GroupInput['modifiers'][number] & { price: string };

/** Adds or edits a modifier group, such as "Spice level", and its choices. */
@Component({
  selector: 'app-group-dialog',
  styles: [`
    .mods { display: flex; flex-direction: column; gap: 8px; }
    .mod { border: 1px solid var(--line); border-radius: 8px; padding: 8px 10px; }
    .mod-main { display: grid; grid-template-columns: minmax(0, 1fr) 120px auto auto; gap: 8px; align-items: center; }
    .mod details { margin-top: 6px; font-size: 13px; }
    .mod summary { cursor: pointer; color: var(--muted); }
    .mod details > div { display: flex; flex-direction: column; gap: 8px; margin-top: 8px; }
  `],
  template: `
    <dialog #dlg class="form-dialog wide" (close)="closed.emit()" aria-labelledby="group-dlg-title">
      @if (open()) {
        <form (submit)="save($event)">
          <h2 id="group-dlg-title">{{ group() ? 'Edit ' + group()!.name : 'Add a choice' }}</h2>
          @if (error(); as e) { <div class="notice bad" role="alert" style="margin: 0">{{ e }}</div> }
          <label class="stack">Name
            <input #nm type="text" placeholder="Spice level" [value]="name()" (input)="name.set(nm.value)" required />
          </label>
          <div class="grid2">
            <div class="stack">
              <label for="grp-min">Customer must choose at least</label>
              <input #mn id="grp-min" type="number" min="0" [max]="rows().length" [value]="min()" (input)="min.set(+mn.value)" />
            </div>
            <div class="stack">
              <label for="grp-max">and at most</label>
              <input #mx id="grp-max" type="number" min="1" [max]="rows().length" [value]="max()" (input)="max.set(+mx.value)" />
            </div>
          </div>
          <p class="muted small" style="margin: -4px 0 0">{{ rule() }}</p>
          <fieldset class="plain">
            <legend>Options</legend>
            <div class="mods">
              @for (r of rows(); track $index; let i = $index) {
                <div class="mod">
                  <div class="mod-main">
                    <input #rn type="text" placeholder="Mild" [attr.aria-label]="'Option ' + (i + 1) + ' name'" [value]="r.name" (input)="setRow(i, { name: rn.value })" />
                    <span class="row" style="flex-wrap: nowrap"><span class="muted small">+</span>
                      <input #rp type="number" step="0.01" class="money-input" [attr.aria-label]="'Option ' + (i + 1) + ' price change'" [value]="r.price" (input)="setRow(i, { price: rp.value })" /></span>
                    <label class="switch"><input type="checkbox" class="toggle" [checked]="r.available" (change)="setRow(i, { available: $any($event.target).checked })" />In stock</label>
                    <button type="button" class="link danger" (click)="removeRow(i)" [disabled]="rows().length === 1" [attr.aria-label]="'Remove option ' + (i + 1)">Remove</button>
                  </div>
                  <details>
                    <summary>Allergens and other names{{ r.allergens.length ? ' · ' + r.allergens.length + ' allergen' + (r.allergens.length > 1 ? 's' : '') : '' }}</summary>
                    <div>
                      <div class="checks">
                        @for (a of allergens(); track a[0]) {
                          <label><input type="checkbox" class="toggle" [checked]="r.allergens.includes(a[0])" (change)="toggleAllergen(i, a[0])" />{{ a[1] }}</label>
                        }
                      </div>
                      <input #ra type="text" placeholder="Other names, separated by commas" [attr.aria-label]="'Option ' + (i + 1) + ' other names'" [value]="r.aliases.join(', ')" (change)="setRow(i, { aliases: split(ra.value) })" />
                    </div>
                  </details>
                </div>
              }
            </div>
            <button type="button" class="btn" style="margin-top: 8px" (click)="addRow()">Add option</button>
          </fieldset>
          <div class="foot">
            @if (group()) { <button type="button" class="link danger" (click)="remove()" [disabled]="busy()">Delete choice</button> }
            <span class="grow"></span>
            <button type="button" class="btn" (click)="close()">Cancel</button>
            <button type="submit" class="btn primary" [disabled]="busy() || !name().trim()">{{ busy() ? 'Saving…' : 'Save' }}</button>
          </div>
        </form>
      }
    </dialog>
  `,
})
export class GroupDialog {
  private readonly api = inject(MenuApi);
  readonly vocabulary = input<Vocabulary | null>(null);
  readonly closed = output<void>();
  readonly saved = output<string>();

  readonly open = signal(false);
  readonly group = signal<ModifierGroup | null>(null);
  readonly name = signal('');
  readonly min = signal(1);
  readonly max = signal(1);
  readonly rows = signal<Row[]>([]);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly allergens = computed(() => Object.entries(this.vocabulary()?.allergens ?? {}));
  readonly rule = computed(() => {
    const min = this.min();
    const max = this.max();
    if (min === 0) return max === 1 ? 'Optional: the customer may pick one.' : `Optional: the customer may pick up to ${max}.`;
    if (min === max) return min === 1 ? 'Required: the customer picks exactly one.' : `Required: the customer picks exactly ${min}.`;
    return `Required: the customer picks ${min} to ${max}.`;
  });
  private readonly dlg = viewChild.required<ElementRef<HTMLDialogElement>>('dlg');

  show(g: ModifierGroup | null) {
    this.group.set(g);
    this.error.set(null);
    this.name.set(g?.name ?? '');
    this.min.set(g?.minChoices ?? 1);
    this.max.set(g?.maxChoices ?? 1);
    this.rows.set(g ? g.modifiers.map((m) => ({ id: m.id, name: m.name, priceDeltaCents: m.priceDeltaCents, price: (m.priceDeltaCents / 100).toFixed(2),
      allergens: [...m.allergens], aliases: [...m.aliases], available: m.available }))
      : [this.blank(), this.blank()]);
    this.open.set(true);
    queueMicrotask(() => this.dlg().nativeElement.showModal());
  }

  private blank(): Row {
    return { id: null, name: '', priceDeltaCents: 0, price: '0.00', allergens: [], aliases: [], available: true };
  }

  close() {
    this.dlg().nativeElement.close();
    this.open.set(false);
  }

  setRow(i: number, p: Partial<Row>) {
    this.rows.update((rs) => rs.map((r, j) => (j === i ? { ...r, ...p } : r)));
  }

  toggleAllergen(i: number, a: string) {
    const cur = this.rows()[i].allergens;
    this.setRow(i, { allergens: cur.includes(a) ? cur.filter((x) => x !== a) : [...cur, a] });
  }

  addRow() {
    this.rows.update((rs) => [...rs, this.blank()]);
  }

  removeRow(i: number) {
    this.rows.update((rs) => rs.filter((_, j) => j !== i));
  }

  split(v: string) {
    return v.split(',').map((x) => x.trim()).filter(Boolean);
  }

  async save(e: Event) {
    e.preventDefault();
    const rows = this.rows().filter((r) => r.name.trim());
    const body: GroupInput = {
      name: this.name().trim(), minChoices: this.min(), maxChoices: this.max(),
      modifiers: rows.map((r) => ({ id: r.id, name: r.name.trim(), priceDeltaCents: Math.round(Number(r.price || 0) * 100),
        allergens: r.allergens, aliases: r.aliases, available: r.available })),
    };
    this.busy.set(true);
    this.error.set(null);
    try {
      const g = this.group();
      if (g) await this.api.updateGroup(g.id, body);
      else await this.api.createGroup(body);
      this.saved.emit(g ? `Saved ${body.name}.` : `Added ${body.name}.`);
      this.close();
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }

  async remove() {
    const g = this.group()!;
    if (!confirm(`Delete the choice "${g.name}"? Items that offer it stop offering it. Past orders keep it.`)) return;
    this.busy.set(true);
    try {
      await this.api.deleteGroup(g.id);
      this.saved.emit(`Deleted ${g.name}.`);
      this.close();
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }
}
