import { Component, computed, inject, signal } from '@angular/core';
import { Api, AssistantPreview, AuthStore, MenuApi, MenuItem, OpeningDay, Settings, Tone, errorMessage } from './api';

const LANG_NAMES: Record<string, string> = { en: 'English', te: 'Telugu', ta: 'Tamil', hi: 'Hindi', kn: 'Kannada', es: 'Spanish' };
const READY = ['en', 'te', 'ta'];
const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];

/** The built-in sentences, shown as placeholders so the owner sees what a blank box means. */
const BUILT_IN: Record<'greeting' | 'goodbye' | 'closed', Record<string, string>> = {
  greeting: { en: 'Thanks for calling {shop}.', te: 'నమస్కారం, {shop} కి కాల్ చేసినందుకు ధన్యవాదాలు.', ta: 'வணக்கம், {shop}-க்கு அழைத்ததற்கு நன்றி.' },
  goodbye: { en: 'Thanks for calling {shop}. Goodbye!', te: '{shop} కి కాల్ చేసినందుకు ధన్యవాదాలు. నమస్కారం!', ta: '{shop}-க்கு அழைத்ததற்கு நன்றி. வணக்கம்!' },
  closed: { en: "Sorry, we're closed right now. We open {opens}.", te: 'క్షమించండి, ఇప్పుడు షాప్ మూసి ఉంది. మేము {opens} తెరుస్తాం.',
    ta: 'மன்னிக்கவும், இப்போது கடை மூடியிருக்கிறது. நாங்கள் {opens} திறப்போம்.' },
};

const TONES: { id: Tone; label: string; sample: string }[] = [
  { id: 'WARM', label: 'Warm', sample: '"Hi, thanks for calling! … What can I get you today?"' },
  { id: 'PROFESSIONAL', label: 'Professional', sample: '"Thanks for calling. … What can I get for you?"' },
  { id: 'BRIEF', label: 'Brief', sample: '"Spice Route, hello. … What would you like?"' },
];

const VOICES: Record<string, { value: string; label: string }[]> = {
  en: [
    { value: 'af_heart', label: 'Heart · US · female' }, { value: 'af_bella', label: 'Bella · US · female' }, { value: 'af_nicole', label: 'Nicole · US · female' },
    { value: 'af_sarah', label: 'Sarah · US · female' }, { value: 'am_michael', label: 'Michael · US · male' }, { value: 'am_adam', label: 'Adam · US · male' },
    { value: 'bf_emma', label: 'Emma · UK · female' }, { value: 'bf_isabella', label: 'Isabella · UK · female' }, { value: 'bm_george', label: 'George · UK · male' },
    { value: 'bm_lewis', label: 'Lewis · UK · male' }],
  te: [{ value: 'te_IN-maya-medium', label: 'Maya · female' }, { value: 'te_IN-padmavathi-medium', label: 'Padmavathi · female' },
    { value: 'te_IN-venkatesh-medium', label: 'Venkatesh · male' }],
  ta: [{ value: 'ta_IN-rasa_male-medium', label: 'Rasa · male' }, { value: 'ta_IN-rasa_female-medium', label: 'Rasa · female' },
    { value: 'ta_IN-google-medium', label: 'Google · mixed speakers' }],
};

type Section = 'today' | 'persona' | 'words' | 'hours' | 'languages' | 'model';

/**
 * The phone assistant, as the shop wants it: today's announcement and specials (owner and receptionists), and its
 * name, tone, voices, words, opening hours and languages (owner). A preview shows and plays what callers hear.
 */
@Component({
  selector: 'app-assistant-page',
  styles: [`
    .tones { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; width: 100%; }
    .tone { border: 1px solid var(--line); border-radius: var(--radius); padding: 10px 12px; text-align: left; background: var(--surface); cursor: pointer; font: inherit; color: inherit; }
    .tone.on { border-color: var(--accent); box-shadow: 0 0 0 2px var(--accent-soft); }
    .tone b { display: block; font-size: 14px; }
    .tone span { font-size: 12.5px; color: var(--muted); }
    .langblock { padding: 12px 16px; border-bottom: 1px solid var(--line); }
    .langblock:last-child { border-bottom: 0; }
    .langblock h3 { margin: 0 0 8px; font-size: 14px; }
    .langblock label { display: block; font-size: 13px; font-weight: 550; margin: 8px 0 4px; }
    .langblock textarea { font: 14px/1.45 var(--sans, inherit); }
    .week { width: 100%; border-collapse: collapse; }
    .week td { padding: 6px 8px 6px 0; }
    .week input[type=time] { width: 120px; }
    .specials { display: grid; grid-template-columns: repeat(auto-fill, minmax(210px, 1fr)); gap: 4px 14px; max-height: 260px; overflow: auto; width: 100%; }
    .specials label { display: flex; gap: 6px; align-items: center; font-weight: 400; font-size: 14px; }
    .specials .gone { color: var(--muted); }
    .preview { margin-top: 18px; }
    .preview .say { background: var(--surface); border: 1px solid var(--line); border-radius: var(--radius); padding: 10px 14px; margin: 6px 0 12px; display: flex; gap: 12px; align-items: flex-start; }
    .preview .say p { margin: 0; flex: 1; }
    .preview h3 { font-size: 13px; margin: 12px 0 0; color: var(--muted); font-weight: 550; }
    .chips { display: flex; flex-wrap: wrap; gap: 6px 16px; }
    .chips label { display: inline-flex; gap: 6px; align-items: center; font-weight: 400; font-size: 14px; }
    .soon { color: var(--muted); font-size: 12.5px; }
    @media (max-width: 720px) { .tones { grid-template-columns: minmax(0, 1fr); } }
  `],
  template: `
    <div class="page settings">
      <aside class="side" aria-label="Assistant sections">
        @for (s of sections(); track s.id) {
          <button type="button" [class.on]="active() === s.id" [attr.aria-current]="active() === s.id" (click)="active.set(s.id)">{{ s.label }}</button>
        }
      </aside>

      <section class="panel">
        @if (error(); as e) { <div class="notice error" role="alert">{{ e }}</div> }

        @switch (active()) {
          @case ('today') {
            <div class="panel-head"><div><h1>Today</h1>
              <p class="muted">What the assistant tells callers today. Specials last until midnight; the announcement until the day you pick.</p></div></div>
            <div class="fields">
              @for (l of enabledLanguages(); track l) {
                <div class="field">
                  <label [attr.for]="'ann-' + l">Announcement · {{ langName(l) }}</label>
                  <div class="control"><textarea [id]="'ann-' + l" rows="2" maxlength="300" [value]="announcement()[l] || ''"
                    (input)="setAnnouncement(l, $any($event.target).value)"
                    [placeholder]="l === 'en' ? 'We\\'re out of lamb today. 10% off biryanis this weekend.' : 'In ' + langName(l) + ', for callers who choose it'"></textarea></div>
                  @if (l === 'en') { <p class="help">Read after the greeting. Callers who choose another language hear that language's text, or nothing.</p> }
                </div>
              }
              <div class="field">
                <label for="until">Read it until</label>
                <div class="control"><input id="until" type="date" [min]="date()" [value]="until()" (change)="until.set($any($event.target).value); todayDirty.set(true)" /></div>
              </div>
              <div class="field wide-field">
                <label>Today's specials <span class="muted small">(up to 4)</span></label>
                <div class="specials">
                  @for (i of items(); track i.id) {
                    <label [class.gone]="!i.available"><input type="checkbox" [checked]="specials().includes(i.id)"
                      [disabled]="!specials().includes(i.id) && specials().length >= 4" (change)="toggleSpecial(i.id, $any($event.target).checked)" />
                      {{ i.name }}@if (!i.available) { <span class="soon">sold out</span> }</label>
                  }
                </div>
                <p class="help">Offered first when a caller asks "what do you recommend?" or "any specials?"@if (owner()) {, and mentioned in the greeting if that's on (Personality)}.</p>
              </div>
            </div>
            <p style="margin-top: 12px"><button type="button" class="btn primary" [disabled]="!todayDirty() || savingToday()" (click)="saveToday()">Save today</button>
              @if (todaySaved()) { <span class="muted small"> Saved. Calls from now on hear it.</span> }</p>
          }

          @case ('persona') {
            <div class="panel-head"><div><h1>Personality</h1><p class="muted">Who answers the phone, and how they sound.</p></div></div>
            @if (draft(); as d) {
              <div class="fields">
                <div class="field">
                  <label for="aname">Name</label>
                  <div class="control"><input id="aname" type="text" maxlength="30" placeholder="Blank: “the automated assistant”" [value]="d.assistant.name" (input)="patch(x => x.assistant.name = $any($event.target).value)" /></div>
                  <p class="help">"This is Priya, the automated assistant." It always says it's automated.</p>
                </div>
                <div class="field wide-field">
                  <label>Tone</label>
                  <div class="tones" role="radiogroup" aria-label="Tone">
                    @for (t of tones; track t.id) {
                      <button type="button" class="tone" role="radio" [attr.aria-checked]="d.assistant.tone === t.id" [class.on]="d.assistant.tone === t.id"
                        (click)="patch(x => x.assistant.tone = t.id)"><b>{{ t.label }}</b><span>{{ t.sample }}</span></button>
                    }
                  </div>
                  <p class="help">Changes the greeting, "anything else?", "sorry, I didn't catch that", the order confirmation and the goodbye, in every language. Prices, times and the read-back stay exact.</p>
                </div>
                @for (l of enabledLanguages(); track l) {
                  <div class="field">
                    <label [attr.for]="'voice-' + l">{{ langName(l) }} voice</label>
                    <div class="control">
                      <select [id]="'voice-' + l" (change)="setVoice(l, $any($event.target).value)">
                        @for (v of voices[l]; track v.value) { <option [value]="v.value" [selected]="voiceOf(d, l) === v.value">{{ v.label }}</option> }
                      </select>
                      <button type="button" class="btn" (click)="play(sampleFor(l), l)">▶ Hear it</button>
                    </div>
                  </div>
                }
                <div class="field">
                  <label for="speed">Speaking speed</label>
                  <div class="control"><input id="speed" type="number" min="0.7" max="1.4" step="0.05" [value]="d.phone.voiceSpeed" (change)="patch(x => x.phone.voiceSpeed = +$any($event.target).value)" /><span class="unit">× (1 is normal)</span></div>
                </div>
                <div class="field">
                  <label for="sig">Specials in the greeting</label>
                  <div class="control"><input id="sig" type="checkbox" class="toggle" [checked]="d.assistant.specialsInGreeting" (change)="patch(x => x.assistant.specialsInGreeting = $any($event.target).checked)" /></div>
                  <p class="help">"Today's specials are the lamb rogan josh and the mango lassi." Only on days you've picked specials.</p>
                </div>
              </div>
            }
          }

          @case ('words') {
            <div class="panel-head"><div><h1>What it says</h1>
              <p class="muted">Your own greeting, goodbye and closed message, per language. Leave a box blank to use the built-in sentence shown in it. <code>{{ '{shop}' }}</code> is the shop's name; <code>{{ '{opens}' }}</code> is when you next open.</p></div></div>
            @if (draft(); as d) {
              <div class="fields">
                @for (l of enabledLanguages(); track l) {
                  <div class="langblock">
                    <h3>{{ langName(l) }}</h3>
                    <label [attr.for]="'g-' + l">Greeting <span class="muted small">(the recording notice always follows)</span></label>
                    <textarea [id]="'g-' + l" rows="2" maxlength="300" [placeholder]="builtIn.greeting[l]" [value]="d.assistant.greeting[l] || ''" (input)="setText('greeting', l, $any($event.target).value)"></textarea>
                    <label [attr.for]="'b-' + l">Goodbye</label>
                    <textarea [id]="'b-' + l" rows="2" maxlength="300" [placeholder]="builtIn.goodbye[l]" [value]="d.assistant.goodbye[l] || ''" (input)="setText('goodbye', l, $any($event.target).value)"></textarea>
                    <label [attr.for]="'c-' + l">Closed message <span class="muted small">(outside opening hours, then the call ends)</span></label>
                    <textarea [id]="'c-' + l" rows="2" maxlength="300" [placeholder]="builtIn.closed[l]" [value]="d.assistant.closed[l] || ''" (input)="setText('closed', l, $any($event.target).value)"></textarea>
                  </div>
                }
              </div>
            }
          }

          @case ('hours') {
            <div class="panel-head"><div><h1>Opening hours</h1>
              <p class="muted">Outside these hours the assistant says the closed message, with when you next open, and hangs up. It also answers "what time do you close?" and won't take a pickup time after closing.</p></div></div>
            @if (draft(); as d) {
              <div class="fields">
                <div class="field">
                  <label for="hon">Use opening hours</label>
                  <div class="control"><input id="hon" type="checkbox" class="toggle" [checked]="d.hours.enabled" (change)="patch(x => x.hours.enabled = $any($event.target).checked)" /></div>
                  <p class="help">Off: the assistant answers at any time.</p>
                </div>
                <div class="field wide-field">
                  <table class="week" [class.muted]="!d.hours.enabled">
                    @for (day of d.hours.week; track $index) {
                      <tr>
                        <td style="width: 120px"><b>{{ days[$index] }}</b></td>
                        <td><label class="chips"><input type="checkbox" [checked]="!day.closed" (change)="setDay($index, 'closed', !$any($event.target).checked)" /> Open</label></td>
                        <td><input type="time" [attr.aria-label]="days[$index] + ' opens'" [value]="day.open" [disabled]="day.closed" (change)="setDay($index, 'open', $any($event.target).value)" /></td>
                        <td>to</td>
                        <td><input type="time" [attr.aria-label]="days[$index] + ' closes'" [value]="day.close" [disabled]="day.closed" (change)="setDay($index, 'close', $any($event.target).value)" /></td>
                        <td class="muted small">@if (!day.closed && day.close <= day.open) { closes after midnight }</td>
                      </tr>
                    }
                  </table>
                  <p class="help">Times are in the shop's time zone (Settings → Shop).</p>
                </div>
              </div>
            }
          }

          @case ('languages') {
            <div class="panel-head"><div><h1>Languages</h1>
              <p class="muted">With more than one on, calls start with a menu: press 1 for English, 2 for Telugu… The call stays in the language chosen.</p></div></div>
            @if (draft(); as d) {
              <div class="fields">
                <div class="field">
                  <label>Answer in</label>
                  <div class="control chips">
                    @for (l of allLanguages; track l) {
                      <label><input type="checkbox" [checked]="d.languages.enabled.includes(l)" [disabled]="!ready(l) || (l === 'en' && false)"
                        (change)="toggleLanguage(l, $any($event.target).checked)" /><span>{{ langName(l) }}</span>
                        @if (!ready(l)) { <span class="soon">coming soon</span> }</label>
                    }
                  </div>
                </div>
                <div class="field">
                  <label for="glang">Greeting language</label>
                  <div class="control"><select id="glang" (change)="patch(x => x.languages.greeting = $any($event.target).value)">
                    @for (l of d.languages.enabled; track l) { <option [value]="l" [selected]="d.languages.greeting === l">{{ langName(l) }}</option> }
                  </select></div>
                  <p class="help">The welcome before the menu, and the call's language if the caller doesn't choose.</p>
                </div>
              </div>
            }
          }

          @case ('model') {
            <div class="panel-head"><div><h1>Instructions for the AI model</h1>
              <p class="muted">The assistant understands most callers with the menu itself. When it can't, it asks a local language model, and these notes go into that model's instructions. They can't change prices, times or what's on the menu.</p></div></div>
            @if (draft(); as d) {
              <div class="fields">
                <div class="field wide-field">
                  <textarea rows="7" maxlength="1000" aria-label="Instructions for the model" [value]="d.assistant.instructions"
                    placeholder="Callers who say &quot;the usual biryani&quot; mean the Hyderabadi dum biryani. &quot;Large&quot; means 2 of the item."
                    (input)="patch(x => x.assistant.instructions = $any($event.target).value)"></textarea>
                  <p class="help" style="grid-column: 1">{{ d.assistant.instructions.length }}/1000. Test changes on the Test line and with the Evaluation.</p>
                </div>
              </div>
            }
          }
        }

        @if (preview(); as p) {
          <div class="preview">
            <div class="panel-head"><div><h2 style="margin: 0; font-size: 17px">What callers hear now</h2>
              <p class="muted small">From the saved settings and today's announcement and specials.@if (p.hoursOn) { Right now you're <b>{{ p.openNow ? 'open' : 'closed' }}</b>. }</p></div></div>
            <h3>Greeting</h3>
            <div class="say"><p>{{ p.greeting }}</p><button type="button" class="btn" (click)="play(p.greeting, p.greetingLanguage)">▶</button></div>
            @if (enabledCount() > 1) {
              @for (l of langsOf(p); track l) {
                <h3>After choosing {{ langName(l) }}</h3>
                <div class="say"><p>{{ p.languages[l].welcome }}</p><button type="button" class="btn" (click)="play(p.languages[l].welcome, l)">▶</button></div>
              }
            }
            @if (p.hoursOn) {
              <h3>When closed</h3>
              <div class="say"><p>{{ p.closed }}</p><button type="button" class="btn" (click)="play(p.closed, p.greetingLanguage)">▶</button></div>
            }
            <h3>Goodbye</h3>
            @for (l of langsOf(p); track l) {
              <div class="say"><p>{{ p.languages[l].goodbye }}</p><button type="button" class="btn" (click)="play(p.languages[l].goodbye, l)">▶</button></div>
            }
          </div>
        }
      </section>

      <div class="savebar" [class.show]="dirty() || saved() || saveError()" role="status">
        @if (saveError(); as e) { <span class="err">{{ e }}</span> }
        @else if (dirty()) { <span>Unsaved changes</span> }
        @else if (saved()) { <span>Saved. The next call uses it.</span> }
        <span class="grow"></span>
        @if (dirty()) {
          <button type="button" class="btn" (click)="discard()">Discard</button>
          <button type="button" class="btn primary" (click)="save()" [disabled]="saving()">Save</button>
        }
      </div>
    </div>
  `,
})
export class AssistantPage {
  private readonly api = inject(Api);
  private readonly menuApi = inject(MenuApi);
  private readonly auth = inject(AuthStore);
  readonly owner = this.auth.owner;
  readonly tones = TONES;
  readonly voices = VOICES;
  readonly builtIn = BUILT_IN;
  readonly days = DAYS;
  readonly allLanguages = Object.keys(LANG_NAMES);

  readonly active = signal<Section>('today');
  readonly sections = computed(() => this.owner()
    ? [{ id: 'today' as Section, label: 'Today' }, { id: 'persona' as Section, label: 'Personality' }, { id: 'words' as Section, label: 'What it says' },
      { id: 'hours' as Section, label: 'Opening hours' }, { id: 'languages' as Section, label: 'Languages' }, { id: 'model' as Section, label: 'AI instructions' }]
    : [{ id: 'today' as Section, label: 'Today' }]);

  // Settings (owner).
  readonly saved_ = signal<Settings | null>(null);
  readonly draft = signal<Settings | null>(null);
  readonly saving = signal(false);
  readonly saved = signal(false);
  readonly saveError = signal<string | null>(null);
  readonly dirty = computed(() => !!this.draft() && JSON.stringify(this.draft()) !== JSON.stringify(this.saved_()));

  // Today (owner and receptionists).
  readonly date = signal('');
  readonly announcement = signal<Record<string, string>>({});
  readonly until = signal('');
  readonly specials = signal<string[]>([]);
  readonly items = signal<MenuItem[]>([]);
  readonly todayDirty = signal(false);
  readonly savingToday = signal(false);
  readonly todaySaved = signal(false);

  readonly preview = signal<AssistantPreview | null>(null);
  readonly error = signal<string | null>(null);
  private audio: HTMLAudioElement | null = null;
  private playing = 0;

  readonly enabledLanguages = computed(() => {
    const d = this.draft();
    return d ? READY.filter((l) => d.languages.enabled.includes(l)) : READY;
  });
  readonly enabledCount = computed(() => this.enabledLanguages().length);

  constructor() {
    void this.load();
  }

  private async load() {
    try {
      const [t, menu] = await Promise.all([this.api.assistantToday(), this.menuApi.menu()]);
      this.date.set(t.date);
      this.announcement.set({ ...t.today.announcement });
      this.until.set(t.today.announceUntil && t.today.announceUntil >= t.date ? t.today.announceUntil : t.date);
      this.specials.set([...t.today.specials]);
      this.items.set(menu.items);
      if (this.owner()) {
        const s = await this.api.settings();
        this.saved_.set(s);
        this.draft.set(structuredClone(s));
      }
      await this.refreshPreview();
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }

  private async refreshPreview() {
    try {
      this.preview.set(await this.api.assistantPreview());
    } catch {
      this.preview.set(null);
    }
  }

  langName(l: string) {
    return LANG_NAMES[l] ?? l;
  }

  ready(l: string) {
    return READY.includes(l);
  }

  langsOf(p: AssistantPreview) {
    return Object.keys(p.languages);
  }

  // ---- Today ----

  setAnnouncement(l: string, v: string) {
    this.announcement.update((a) => ({ ...a, [l]: v }));
    this.todayDirty.set(true);
    this.todaySaved.set(false);
  }

  toggleSpecial(id: string, on: boolean) {
    this.specials.update((s) => (on ? [...s, id] : s.filter((x) => x !== id)));
    this.todayDirty.set(true);
    this.todaySaved.set(false);
  }

  async saveToday() {
    this.savingToday.set(true);
    this.error.set(null);
    try {
      const r = await this.api.saveAssistantToday({ announcement: this.announcement(), announceUntil: this.until() || null, specials: this.specials() });
      this.announcement.set({ ...r.today.announcement });
      this.specials.set([...r.today.specials]);
      this.todayDirty.set(false);
      this.todaySaved.set(true);
      await this.refreshPreview();
    } catch (e) {
      this.error.set(errorMessage(e));
    } finally {
      this.savingToday.set(false);
    }
  }

  // ---- Settings ----

  patch(f: (s: Settings) => void) {
    const next = structuredClone(this.draft()!);
    f(next);
    this.draft.set(next);
    this.saved.set(false);
    this.saveError.set(null);
  }

  setText(kind: 'greeting' | 'goodbye' | 'closed', l: string, v: string) {
    this.patch((x) => {
      if (v.trim()) x.assistant[kind][l] = v;
      else delete x.assistant[kind][l];
    });
  }

  voiceOf(d: Settings, l: string) {
    return l === 'en' ? d.phone.voice : d.phone.voices[l] ?? VOICES[l][0].value;
  }

  setVoice(l: string, v: string) {
    this.patch((x) => {
      if (l === 'en') x.phone.voice = v;
      else x.phone.voices = { ...x.phone.voices, [l]: v };
    });
  }

  setDay(i: number, key: keyof OpeningDay, v: string | boolean) {
    this.patch((x) => ((x.hours.week[i] as unknown as Record<string, unknown>)[key] = v));
  }

  toggleLanguage(l: string, on: boolean) {
    this.patch((x) => {
      const set = new Set(x.languages.enabled.filter((c) => READY.includes(c)));
      if (on) set.add(l);
      else set.delete(l);
      if (!set.size) set.add('en');
      x.languages.enabled = READY.filter((c) => set.has(c));
      if (!x.languages.enabled.includes(x.languages.greeting)) x.languages.greeting = x.languages.enabled[0];
    });
  }

  discard() {
    this.draft.set(structuredClone(this.saved_()!));
    this.saveError.set(null);
  }

  async save() {
    this.saving.set(true);
    this.saveError.set(null);
    try {
      const s = await this.api.saveSettings(this.draft()!);
      this.saved_.set(s);
      this.draft.set(structuredClone(s));
      this.saved.set(true);
      await this.refreshPreview();
    } catch (e) {
      this.saveError.set(errorMessage(e));
    } finally {
      this.saving.set(false);
    }
  }

  // ---- Hearing it ----

  sampleFor(l: string) {
    return this.preview()?.languages[l]?.welcome ?? ({ en: 'What can I get for you?', te: 'మీకు ఏం కావాలి?', ta: 'உங்களுக்கு என்ன வேண்டும்?' } as Record<string, string>)[l];
  }

  /** Plays text as a call would: sentence by sentence, each in its language's voice. Saved voices only. */
  async play(text: string, language: string) {
    const run = ++this.playing;
    this.audio?.pause();
    try {
      const parts = await this.api.speechParts(text, language);
      for (const p of parts) {
        if (run !== this.playing) return;
        this.audio = new Audio(`/api/assistant/hear?language=${p.language}&text=${encodeURIComponent(p.text)}`);
        await new Promise<void>((resolve, reject) => {
          this.audio!.onended = () => resolve();
          this.audio!.onerror = () => reject(new Error("Couldn't play it. Is the voice service running?"));
          void this.audio!.play().catch(reject);
        });
      }
    } catch (e) {
      this.error.set(errorMessage(e));
    }
  }
}
