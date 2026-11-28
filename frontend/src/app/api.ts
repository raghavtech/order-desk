import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

export type Role = 'OWNER' | 'RECEPTIONIST' | 'KITCHEN';

export const ROLE_LABELS: Record<Role, string> = {
  OWNER: 'Owner',
  RECEPTIONIST: 'Receptionist',
  KITCHEN: 'Kitchen display',
};

export interface Staff {
  id: string;
  locationId: string;
  username: string;
  name: string;
  role: Role;
  active: boolean;
  createdAt: number;
  updatedAt: number;
}

export interface Me {
  staff: Staff;
  shop: string;
  owner: boolean;
  canPlayRecordings: boolean;
  currency: string;
  uncollectedAfterMinutes: number;
}

export interface Settings {
  business: { name: string; phone: string; address: string; timeZone: string; currency: string; taxRatePercent: number; callingCode: string };
  languages: { enabled: string[]; greeting: string };
  recording: { enabled: boolean; audioRetentionDays: number; storageDir: string; playbackRoles: Role[] };
  transcripts: { retentionDays: number };
  kitchen: { slotCapacityMinutes: number; packingMinutes: number; uncollectedAfterMinutes: number };
  ollama: { baseUrl: string; chatModel: string; embeddingModel: string; timeoutSeconds: number };
  phone: { assistant: boolean; handoffWaitSeconds: number; voiceUrl: string; voice: string; voices: Record<string, string>; voiceSpeed: number; minConfidence: number };
  twilio: { enabled: boolean; accountSid: string; authToken: string; phoneNumber: string; publicUrl: string; transferNumber: string; maxCalls: number; readyText: boolean };
  assistant: AssistantPersona;
  hours: { enabled: boolean; week: OpeningDay[] };
}

export type Tone = 'WARM' | 'PROFESSIONAL' | 'BRIEF';
export interface AssistantPersona {
  name: string; tone: Tone; greeting: Record<string, string>; goodbye: Record<string, string>; closed: Record<string, string>;
  specialsInGreeting: boolean; instructions: string;
}
export interface OpeningDay { closed: boolean; open: string; close: string }
export interface AssistantToday { announcement: Record<string, string>; announceUntil: string | null; specials: string[]; specialsDate: string | null }
export interface AssistantPreview {
  greeting: string; greetingLanguage: string; closed: string; hoursOn: boolean; openNow: boolean;
  languages: Record<string, { welcome: string; goodbye: string }>;
}

export interface SettingsInfo {
  languages: Record<string, string>;
  recordingsDir: string;
  dataDir: string;
  twilioVoiceUrl: string | null;
  twilioSmsUrl: string | null;
}

export interface SystemInfo {
  version: string | null;
  java: string;
  dataDir: string;
  ollama: { reachable: boolean; version: string | null; models: string[]; error: string | null };
  missingModels: string[];
}

export interface AuditEvent {
  id: string;
  at: number;
  staffId: string | null;
  staffName: string | null;
  action: string;
  subject: string | null;
  detail: string | null;
}

/** The server's message for a failed call, or a plain description of what went wrong. */
export function errorMessage(e: unknown): string {
  if (e instanceof HttpErrorResponse) {
    if (e.status === 0) return "Can't reach the Order Desk server. Is it running?";
    return e.error?.error ?? `${e.status} ${e.statusText}`;
  }
  return e instanceof Error ? e.message : String(e);
}

@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);

  private get<T>(url: string) {
    return firstValueFrom(this.http.get<T>(url));
  }
  private post<T>(url: string, body: unknown = {}) {
    return firstValueFrom(this.http.post<T>(url, body));
  }
  private put<T>(url: string, body: unknown) {
    return firstValueFrom(this.http.put<T>(url, body));
  }

  setupState = () => this.get<{ required: boolean; fromServer: boolean }>('/api/setup');
  setup = (b: { shopName: string; ownerName: string; username: string; password: string }) => this.post<Me>('/api/setup', b);
  login = (username: string, password: string) => this.post<Me>('/api/auth/login', { username, password });
  logout = () => this.post<{ ok: boolean }>('/api/auth/logout');
  me = () => this.get<Me>('/api/auth/me');
  changePassword = (current: string, next: string) => this.post<{ ok: boolean }>('/api/me/password', { current, next });

  staff = () => this.get<Staff[]>('/api/staff');
  createStaff = (b: { username: string; name: string; role: Role; password: string }) => this.post<Staff>('/api/staff', b);
  updateStaff = (id: string, b: { name: string; role: Role; active: boolean }) => this.put<Staff>(`/api/staff/${id}`, b);
  resetPassword = (id: string, password: string) => this.post<{ ok: boolean }>(`/api/staff/${id}/password`, { password });

  settings = () => this.get<Settings>('/api/settings');
  defaults = () => this.get<Settings>('/api/settings/defaults');
  settingsInfo = () => this.get<SettingsInfo>('/api/settings/info');
  saveSettings = (s: Settings) => this.put<Settings>('/api/settings', s);

  assistantToday = () => this.get<{ today: AssistantToday; date: string }>('/api/assistant/today');
  saveAssistantToday = (t: { announcement: Record<string, string>; announceUntil: string | null; specials: string[] }) =>
    this.put<{ today: AssistantToday; date: string }>('/api/assistant/today', t);
  assistantPreview = () => this.get<AssistantPreview>('/api/assistant/preview');
  speechParts = (text: string, language: string) =>
    this.get<{ text: string; language: string }[]>(`/api/assistant/parts?language=${language}&text=${encodeURIComponent(text)}`);

  system = () => this.get<SystemInfo>('/api/system');
  audit = (limit = 100) => this.get<AuditEvent[]>(`/api/audit?limit=${limit}`);
}

@Injectable({ providedIn: 'root' })
export class AuthStore {
  private readonly api = inject(Api);
  readonly me = signal<Me | null | false>(null);
  readonly staff = computed(() => (this.me() || null)?.staff ?? null);
  readonly owner = computed(() => !!(this.me() || null)?.owner);
  readonly role = computed(() => (this.me() || null)?.staff.role ?? null);
  readonly currency = computed(() => (this.me() || null)?.currency ?? 'USD');
  private checking: Promise<Me | false> | null = null;

  /** Resolves once the session is known, asking the server at most once at a time. */
  ensure(): Promise<Me | false> {
    const m = this.me();
    if (m !== null) return Promise.resolve(m);
    this.checking ??= this.api.me().then(
      (me) => (this.me.set(me), me),
      () => (this.me.set(false), false as const),
    ).finally(() => (this.checking = null));
    return this.checking;
  }

  set(me: Me | false) {
    this.me.set(me);
  }
}

/** A time as the shop reads it: today's times without the date. */
export function when(ms: number): string {
  const d = new Date(ms);
  const today = new Date().toDateString() === d.toDateString();
  return today
    ? d.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })
    : d.toLocaleString([], { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
}

// ---- Menu ----

export interface Station { id: string; name: string; sort: number }
export interface Category { id: string; name: string; sort: number }
export interface Modifier {
  id: string; groupId: string; name: string; priceDeltaCents: number; allergens: string[]; aliases: string[];
  available: boolean; sort: number;
}
export interface ModifierGroup { id: string; name: string; minChoices: number; maxChoices: number; sort: number; modifiers: Modifier[] }
export interface MenuItem {
  id: string; categoryId: string; name: string; description: string; priceCents: number; prepMinutes: number;
  stationId: string | null; allergens: string[]; tags: string[]; aliases: string[]; available: boolean;
  availableFrom: number | null; availableUntil: number | null; sort: number; groupIds: string[];
}
export interface Menu { stations: Station[]; categories: Category[]; items: MenuItem[]; groups: ModifierGroup[] }
export interface Vocabulary { allergens: Record<string, string>; tags: string[] }

export type ItemInput = Omit<MenuItem, 'id' | 'sort'> & { sort?: number };
export interface GroupInput {
  name: string; minChoices: number; maxChoices: number;
  modifiers: { id?: string | null; name: string; priceDeltaCents: number; allergens: string[]; aliases: string[]; available: boolean }[];
}

// ---- Orders ----

export type OrderState = 'SCHEDULED' | 'PLACED' | 'IN_PROGRESS' | 'READY' | 'PICKED_UP' | 'CANCELLED' | 'NO_SHOW';
export type Channel = 'COUNTER' | 'STAFF_PHONE' | 'AI_PHONE' | 'WEB';
export type Payment = 'UNPAID' | 'LINK_SENT' | 'PAID' | 'PAID_AT_COUNTER';
export type OrderAction = 'START' | 'READY' | 'RECALL' | 'PICKED_UP' | 'CANCEL' | 'NO_SHOW' | 'PAID' | 'UNPAID';

export interface LineModifier { id: string; group: string; name: string; priceDeltaCents: number }
export interface AllergyWarning { line: number; allergen: string; message: string }
export interface Problem { line: number; code: string; message: string; groupId: string | null; groupName: string | null }
export interface OrderLine {
  id: string; lineNo: number; itemId: string; name: string; qty: number; unitPriceCents: number; modifiers: LineModifier[];
  lineTotalCents: number; note: string; stationId: string | null; stationName: string | null; allergens: string[]; prepMinutes: number;
}
export interface Order {
  id: string; number: number; day: string; channel: Channel; state: OrderState; customerId: string | null;
  customerName: string; phone: string | null; allergyNote: string; notes: string; requestedAt: number | null;
  promisedAt: number; fireAt: number; leadMinutes: number; workMinutes: number; placedAt: number;
  startedAt: number | null; readyAt: number | null; pickedUpAt: number | null; cancelledAt: number | null;
  cancelReason: string | null; changedAt: number | null; subtotalCents: number; taxCents: number; totalCents: number;
  paymentState: Payment; createdBy: string | null; callId: string | null; updatedAt: number; lines: OrderLine[];
  allergyWarnings: AllergyWarning[];
  readySmsAt: number | null;
}
export interface OrderEvent {
  id: string; at: number; actorType: 'STAFF' | 'AI' | 'SYSTEM'; actorId: string | null; actorName: string | null;
  type: string; fromState: OrderState | null; toState: OrderState | null; detail: string | null;
}
export interface CartLine { itemId: string; qty: number; modifierIds: string[]; note: string }
export interface Draft {
  lines: CartLine[]; customerName: string; phone: string; allergyNote: string; notes: string;
  requestedAt: number | null; channel: Channel;
}
export interface Quote {
  promisedAt: number; fireAt: number; leadMinutes: number; workMinutes: number; scheduled: boolean;
  requestedFits: boolean | null; message: string;
}
export interface Priced {
  lines: { itemId: string; name: string; qty: number; unitPriceCents: number; modifiers: LineModifier[]; lineTotalCents: number }[];
  problems: Problem[]; warnings: AllergyWarning[]; subtotalCents: number; taxCents: number; totalCents: number;
}
export interface Customer { id: string; phone: string; name: string; orderCount: number; lastOrderAt: number | null }

export const STATE_LABELS: Record<OrderState, string> = {
  SCHEDULED: 'Scheduled', PLACED: 'New', IN_PROGRESS: 'In progress', READY: 'Ready', PICKED_UP: 'Picked up',
  CANCELLED: 'Cancelled', NO_SHOW: 'Not collected',
};
export const CHANNEL_LABELS: Record<Channel, string> = {
  COUNTER: 'Counter', STAFF_PHONE: 'Phone', AI_PHONE: 'Phone (AI)', WEB: 'Web',
};

/** Money in the shop's currency, from integer cents. */
export function money(cents: number, currency = 'USD'): string {
  return new Intl.NumberFormat(undefined, { style: 'currency', currency }).format(cents / 100);
}

/** A phone number for reading: North American numbers as (555) 201-3344, others as stored. */
export function phone(e164: string | null): string {
  if (!e164) return '';
  const m = /^\+1(\d{3})(\d{3})(\d{4})$/.exec(e164);
  return m ? `(${m[1]}) ${m[2]}-${m[3]}` : e164;
}

/** A clock time such as 6:45 PM. */
export function clock(ms: number): string {
  return new Date(ms).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
}

/** Minutes after midnight as HH:MM, for time inputs. */
export function hhmm(minutes: number | null): string {
  if (minutes == null) return '';
  return `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;
}

export function minutesOf(value: string): number | null {
  const m = /^(\d{1,2}):(\d{2})$/.exec(value);
  return m ? Number(m[1]) * 60 + Number(m[2]) : null;
}

@Injectable({ providedIn: 'root' })
export class MenuApi {
  private readonly http = inject(HttpClient);
  private req<T>(method: string, url: string, body?: unknown) {
    return firstValueFrom(this.http.request<T>(method, url, { body }));
  }
  menu = () => this.req<Menu>('GET', '/api/menu');
  vocabulary = () => this.req<Vocabulary>('GET', '/api/menu/vocabulary');
  loadSample = () => this.req<{ items: number }>('POST', '/api/menu/sample');
  createStation = (name: string) => this.req<{ id: string }>('POST', '/api/menu/stations', { name });
  updateStation = (id: string, name: string, sort: number) => this.req('PUT', `/api/menu/stations/${id}`, { name, sort });
  deleteStation = (id: string) => this.req('DELETE', `/api/menu/stations/${id}`);
  createCategory = (name: string) => this.req<{ id: string }>('POST', '/api/menu/categories', { name });
  updateCategory = (id: string, name: string, sort: number) => this.req('PUT', `/api/menu/categories/${id}`, { name, sort });
  deleteCategory = (id: string) => this.req('DELETE', `/api/menu/categories/${id}`);
  createItem = (i: ItemInput) => this.req<{ id: string }>('POST', '/api/menu/items', i);
  updateItem = (id: string, i: ItemInput) => this.req('PUT', `/api/menu/items/${id}`, i);
  deleteItem = (id: string) => this.req('DELETE', `/api/menu/items/${id}`);
  setItemAvailable = (id: string, available: boolean) => this.req('POST', `/api/menu/items/${id}/available`, { available });
  setModifierAvailable = (id: string, available: boolean) => this.req('POST', `/api/menu/modifiers/${id}/available`, { available });
  createGroup = (g: GroupInput) => this.req<{ id: string }>('POST', '/api/menu/groups', g);
  updateGroup = (id: string, g: GroupInput) => this.req('PUT', `/api/menu/groups/${id}`, g);
  deleteGroup = (id: string) => this.req('DELETE', `/api/menu/groups/${id}`);
}

@Injectable({ providedIn: 'root' })
export class OrderApi {
  private readonly http = inject(HttpClient);
  private req<T>(method: string, url: string, body?: unknown) {
    return firstValueFrom(this.http.request<T>(method, url, { body }));
  }
  board = () => this.req<Order[]>('GET', '/api/orders');
  kitchen = () => this.req<Order[]>('GET', '/api/orders/kitchen');
  search = (q: string) => this.req<Order[]>('GET', `/api/orders/search?q=${encodeURIComponent(q)}`);
  get = (id: string) => this.req<Order>('GET', `/api/orders/${id}`);
  history = (id: string) => this.req<OrderEvent[]>('GET', `/api/orders/${id}/history`);
  check = (d: Draft, editing?: string) =>
    this.req<{ priced: Priced; quote: Quote | null }>('POST', `/api/orders/check${editing ? `?editing=${editing}` : ''}`, d);
  place = (d: Draft) => this.req<Order>('POST', '/api/orders', d);
  edit = (id: string, d: Draft) => this.req<Order>('PUT', `/api/orders/${id}`, d);
  act = (id: string, action: OrderAction, reason?: string) => this.req<Order>('POST', `/api/orders/${id}/actions`, { action, reason });
  customer = (phone: string) => this.req<Customer | null>('GET', `/api/customers/lookup?phone=${encodeURIComponent(phone)}`);
}

/**
 * The live event stream. Pages read the counters as signals and reload when one moves. The browser reconnects on
 * its own; after a reconnect every counter moves, since events may have been missed while it was away.
 */
@Injectable({ providedIn: 'root' })
export class LiveEvents {
  readonly orders = signal(0);
  readonly menu = signal(0);
  readonly calls = signal(0);
  readonly connected = signal(false);
  /** The latest call event, so the board can flash a call handed to staff. */
  readonly lastCall = signal<{ id: string; action: string } | null>(null);
  readonly lastOrder = signal<{ id: string; number: number; state: OrderState; action: string } | null>(null);
  private source: EventSource | null = null;

  start() {
    if (this.source) return;
    const s = new EventSource('/api/events');
    s.addEventListener('hello', () => {
      const wasDown = !this.connected();
      this.connected.set(true);
      if (wasDown) {
        this.orders.update((n) => n + 1);
        this.menu.update((n) => n + 1);
        this.calls.update((n) => n + 1);
      }
    });
    s.addEventListener('call', (e) => {
      this.lastCall.set(JSON.parse((e as MessageEvent).data));
      this.calls.update((n) => n + 1);
    });
    s.addEventListener('callback', () => this.calls.update((n) => n + 1));
    s.addEventListener('order', (e) => {
      this.lastOrder.set(JSON.parse((e as MessageEvent).data));
      this.orders.update((n) => n + 1);
    });
    s.addEventListener('menu', () => this.menu.update((n) => n + 1));
    s.onerror = () => this.connected.set(false);
    this.source = s;
  }

  stop() {
    this.source?.close();
    this.source = null;
    this.connected.set(false);
  }
}

// ---- Calls ----

export interface CallTurn { seq: number; at: number; speaker: 'CALLER' | 'AI' | 'STAFF' | 'SYSTEM'; text: string; path: string | null; trace: string[]; millis: number | null }
export interface CallView {
  id: string; channel: string; callerPhone: string | null; language: string; startedAt: number; stage: string; ended: boolean;
  handoffReason: string | null; handoffAt: number | null; customerName: string | null; cart: string[]; totalCents: number;
  orderId: string | null; orderNumber: number | null; turns: CallTurn[];
}
export interface CallRecord {
  id: string; channel: string; callerPhone: string | null; language: string; startedAt: number; endedAt: number | null; stage: string;
  outcome: string | null; handoffReason: string | null; orderId: string | null; takenOverBy: string | null; startedBy: string | null;
  cart: string; customerName: string | null; orderNumber: number | null; turns: number; recording: string | null;
}
export interface RecordTurn { id: string; seq: number; at: number; speaker: string; text: string; path: string | null; trace: string | null; millis: number | null }
export interface Callback { id: string; callId: string | null; phone: string | null; name: string | null; reason: string; createdAt: number; doneAt: number | null; doneByName: string | null }
export interface EvalCase {
  id: string; passed: boolean; cartExact: boolean; outcomeRight: boolean; outcome: string; expected: string[]; actual: string[];
  problems: string[]; turns: number; modelTurns: number; modelMillis: number; maxModelMillis: number;
  transcript: { caller: string | null; assistant: string; path: string; modelMillis: number; trace: string[] }[];
}
export interface EvalReport {
  model: string; startedAt: number; millis: number;
  summary: { cases: number; passed: number; exactCart: number; lineF1: number; outcomeAccuracy: number; modelTurns: number; turns: number; avgModelMillis: number; maxModelMillis: number };
  results: EvalCase[];
}

export const OUTCOME_LABELS: Record<string, string> = {
  ORDER: 'Order placed', NO_ORDER: 'No order', CLOSED: 'Closed (outside hours)', HANDOFF: 'Handed to staff', TAKEN_OVER: 'Taken over', CALLBACK: 'Callback promised',
  ABANDONED: 'Caller hung up', STATUS: 'Order status', QUESTION: 'Question',
};

@Injectable({ providedIn: 'root' })
export class CallApi {
  private readonly http = inject(HttpClient);
  private req<T>(method: string, url: string, body?: unknown) {
    return firstValueFrom(this.http.request<T>(method, url, { body }));
  }
  voice = () => this.req<{ available: boolean }>('GET', '/api/calls/voice');
  start = (callerPhone: string | null) => this.req<CallView>('POST', '/api/calls', { callerPhone });
  live = () => this.req<CallView[]>('GET', '/api/calls/live');
  get = (id: string) => this.req<CallView>('GET', `/api/calls/${id}`);
  say = (id: string, text: string) => this.req<CallView>('POST', `/api/calls/${id}/say`, { text });
  audio = (id: string, wav: Blob) =>
    firstValueFrom(this.http.post<{ heard: string; millis: number; call: CallView }>(`/api/calls/${id}/audio`, wav, { headers: { 'Content-Type': 'audio/wav' } }));
  parts = (id: string, seq: number) => this.req<{ parts: number }>('GET', `/api/calls/${id}/turns/${seq}/parts`);
  speech = (id: string, seq: number, part: number) =>
    firstValueFrom(this.http.get(`/api/calls/${id}/turns/${seq}/speech?part=${part}`, { responseType: 'arraybuffer' }));
  takeOver = (id: string) => this.req<{ call: CallView; draft: Draft }>('POST', `/api/calls/${id}/take-over`);
  draft = (id: string) => this.req<Draft>('GET', `/api/calls/${id}/draft`);
  hangUp = (id: string) => this.req<CallView>('POST', `/api/calls/${id}/hang-up`);
  records = () => this.req<CallRecord[]>('GET', '/api/call-records');
  record = (id: string) => this.req<{ record: CallRecord; turns: RecordTurn[] }>('GET', `/api/call-records/${id}`);
  callbacks = () => this.req<Callback[]>('GET', '/api/callbacks');
  callbackDone = (id: string) => this.req('POST', `/api/callbacks/${id}/done`);
  runEval = (model: string | null) => this.req<{ started: boolean }>('POST', '/api/eval/runs', { model });
  evalRuns = () => this.req<{ running: boolean; reports: EvalReport[] }>('GET', '/api/eval/runs');
}
