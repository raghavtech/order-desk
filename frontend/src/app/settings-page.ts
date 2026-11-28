import { Component, computed, inject, signal } from '@angular/core';
import { Api, AuthStore, ROLE_LABELS, Role, Settings, SettingsInfo, errorMessage } from './api';
import { Field, GROUPS, Group } from './settings-schema';

@Component({
  selector: 'app-settings-page',
  styles: [`
    .checks { display: flex; flex-wrap: wrap; gap: 6px 16px; }
    .checks label { display: inline-flex; align-items: center; gap: 6px; font-weight: 400; font-size: 14px; }
    .checks input:disabled + span { color: var(--muted); }
  `],
  template: `
    <div class="page settings">
      <aside class="side" aria-label="Settings sections">
        @for (g of groups; track g.id) {
          <button type="button" [class.on]="active().id === g.id" [attr.aria-current]="active().id === g.id" (click)="activeId.set(g.id)">
            {{ g.title }}
            @if (groupDirty(g)) { <span class="dot-small" aria-label="unsaved changes"></span> }
          </button>
        }
      </aside>

      <section class="panel">
        <div class="panel-head">
          <div>
            <h1>{{ active().title }}</h1>
            <p class="muted">{{ active().intro }}</p>
          </div>
          <button type="button" class="link" (click)="resetGroup(active())" [disabled]="!defaults()">Restore defaults</button>
        </div>

        @if (active().id === 'twilio' && info(); as i) {
          @if (i.twilioVoiceUrl) {
            <div class="notice info">In the Twilio console, set your number's <b>A call comes in</b> webhook to <code>{{ i.twilioVoiceUrl }}</code>
              and <b>A message comes in</b> to <code>{{ i.twilioSmsUrl }}</code>, both HTTP POST.</div>
          } @else {
            <div class="notice info">Save a public address to see the webhook addresses to give Twilio.</div>
          }
        }
        @if (active().id === 'recording' && draft()?.recording?.enabled && info(); as i) {
          <div class="notice info">Recordings are saved in <code>{{ draft()!.recording.storageDir || i.recordingsDir }}</code>.</div>
        }

        @if (draft(); as d) {
          <div class="fields">
            @for (f of visibleFields(); track f.path) {
              <div class="field" [class.changed]="isChanged(f)">
                <label [attr.for]="f.path">{{ f.label }}</label>
                <div class="control">
                  @switch (f.type) {
                    @case ('toggle') {
                      <input [id]="f.path" type="checkbox" class="toggle" [checked]="value(f)" (change)="set(f, $any($event.target).checked)" />
                    }
                    @case ('number') {
                      <input [id]="f.path" type="number" [min]="f.min" [max]="f.max" [step]="f.step" [value]="value(f)" (change)="setNumber(f, $any($event.target).value)" />
                      @if (f.unit) { <span class="unit">{{ f.unit }}</span> }
                    }
                    @case ('select') {
                      <select [id]="f.path" (change)="set(f, $any($event.target).value)">
                        @if (f.options) {
                          @for (o of f.options; track o.value) { <option [value]="o.value" [selected]="value(f) === o.value">{{ o.label }}</option> }
                        } @else {
                          @for (code of d.languages.enabled; track code) {
                            <option [value]="code" [selected]="value(f) === code">{{ languageName(code) }}</option>
                          }
                        }
                      </select>
                    }
                    @case ('languages') {
                      <div class="checks" [id]="f.path" role="group" [attr.aria-label]="f.label">
                        @for (l of languages(); track l[0]) {
                          <label><input type="checkbox" class="toggle" [checked]="value(f).includes(l[0])" (change)="toggleIn(f, l[0], $any($event.target).checked)" /><span>{{ l[1] }}</span></label>
                        }
                      </div>
                    }
                    @case ('roles') {
                      <div class="checks" [id]="f.path" role="group" [attr.aria-label]="f.label">
                        @for (r of roles; track r) {
                          <label><input type="checkbox" class="toggle" [checked]="value(f).includes(r)" [disabled]="r === 'OWNER'" (change)="toggleIn(f, r, $any($event.target).checked)" /><span>{{ roleLabels[r] }}</span></label>
                        }
                      </div>
                    }
                    @case ('secret') {
                      <input [id]="f.path" type="password" class="wide" autocomplete="off" [value]="value(f)" (input)="set(f, $any($event.target).value)" />
                    }
                    @case ('model') {
                      <input [id]="f.path" type="text" class="wide" list="ollama-models" [value]="value(f)" (input)="set(f, $any($event.target).value)" />
                    }
                    @default {
                      <input [id]="f.path" type="text" class="wide" [placeholder]="f.placeholder ?? ''" [value]="value(f)" (input)="set(f, $any($event.target).value)" />
                    }
                  }
                </div>
                <p class="help">{{ f.help }}</p>
              </div>
            }
          </div>
          <datalist id="ollama-models">
            @for (m of models(); track m) { <option [value]="m"></option> }
          </datalist>
        }
      </section>

      <div class="savebar" [class.show]="dirty() || saved() || saveError()" role="status">
        @if (saveError(); as e) {
          <span class="err">{{ e }}</span>
        } @else if (dirty()) {
          <span>Unsaved changes</span>
        } @else if (saved()) {
          <span>Saved</span>
        }
        <span class="grow"></span>
        @if (dirty()) {
          <button type="button" class="btn" (click)="discard()">Discard</button>
          <button type="button" class="btn primary" (click)="save()" [disabled]="saving()">Save</button>
        }
      </div>
    </div>
  `,
})
export class SettingsPage {
  private readonly api = inject(Api);
  private readonly auth = inject(AuthStore);
  readonly groups = GROUPS;
  readonly roleLabels = ROLE_LABELS;
  readonly roles: Role[] = ['OWNER', 'RECEPTIONIST', 'KITCHEN'];

  readonly activeId = signal(GROUPS[0].id);
  readonly active = computed(() => GROUPS.find((g) => g.id === this.activeId())!);
  readonly saved_ = signal<Settings | null>(null);
  readonly draft = signal<Settings | null>(null);
  readonly defaults = signal<Settings | null>(null);
  readonly info = signal<SettingsInfo | null>(null);
  readonly models = signal<string[]>([]);
  readonly saving = signal(false);
  readonly saved = signal(false);
  readonly saveError = signal<string | null>(null);

  readonly languages = computed(() => Object.entries(this.info()?.languages ?? {}));
  readonly dirty = computed(() => JSON.stringify(this.draft()) !== JSON.stringify(this.saved_()));
  readonly visibleFields = computed(() => {
    const d = this.draft();
    return d ? this.active().fields.filter((f) => !f.when || f.when(d)) : [];
  });

  constructor() {
    void this.load();
  }

  private async load() {
    try {
      const [cur, def, info] = await Promise.all([this.api.settings(), this.api.defaults(), this.api.settingsInfo()]);
      this.saved_.set(cur);
      this.draft.set(structuredClone(cur));
      this.defaults.set(def);
      this.info.set(info);
      this.api.system().then((s) => this.models.set(s.ollama.models), () => {});
    } catch (e) {
      this.saveError.set(errorMessage(e));
    }
  }

  languageName(code: string) {
    return this.info()?.languages[code] ?? code;
  }

  private read(obj: any, path: string) {
    return path.split('.').reduce((o, k) => o?.[k], obj);
  }

  value(f: Field) {
    return this.read(this.draft(), f.path);
  }

  isChanged(f: Field) {
    return JSON.stringify(this.value(f)) !== JSON.stringify(this.read(this.saved_(), f.path));
  }

  groupDirty(g: Group) {
    return g.fields.some((f) => this.isChanged(f));
  }

  set(f: Field, v: unknown) {
    const next = structuredClone(this.draft()!) as any;
    const keys = f.path.split('.');
    const leaf = keys.pop()!;
    keys.reduce((o: any, k) => o[k], next)[leaf] = v;
    // The greeting language has to stay one that's turned on.
    if (f.path === 'languages.enabled' && !next.languages.enabled.includes(next.languages.greeting) && next.languages.enabled.length) {
      next.languages.greeting = next.languages.enabled[0];
    }
    this.draft.set(next);
    this.saved.set(false);
    this.saveError.set(null);
  }

  setNumber(f: Field, raw: string) {
    const n = Number(raw);
    if (raw !== '' && Number.isFinite(n)) this.set(f, n);
  }

  /** Adds or removes one value of a list field, keeping the list in its natural order. */
  toggleIn(f: Field, item: string, on: boolean) {
    const order = f.type === 'roles' ? (this.roles as string[]) : this.languages().map((l) => l[0]);
    const cur = new Set<string>(this.value(f));
    if (on) cur.add(item);
    else cur.delete(item);
    this.set(f, order.filter((x) => cur.has(x)));
  }

  resetGroup(g: Group) {
    for (const f of g.fields) {
      this.set(f, structuredClone(this.read(this.defaults(), f.path)));
    }
  }

  discard() {
    this.draft.set(structuredClone(this.saved_()!));
    this.saveError.set(null);
  }

  async save() {
    this.saving.set(true);
    this.saveError.set(null);
    try {
      const saved = await this.api.saveSettings(this.draft()!);
      this.saved_.set(saved);
      this.draft.set(structuredClone(saved));
      this.saved.set(true);
      // The shop name shows in the sidebar.
      this.auth.set(await this.api.me());
      this.info.set(await this.api.settingsInfo());
    } catch (e) {
      this.saveError.set(errorMessage(e));
    } finally {
      this.saving.set(false);
    }
  }
}
