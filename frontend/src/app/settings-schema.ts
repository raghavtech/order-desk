import { Settings } from './api';

export interface Field {
  path: string;
  label: string;
  help: string;
  type: 'number' | 'text' | 'toggle' | 'select' | 'languages' | 'roles' | 'model' | 'secret';
  min?: number;
  max?: number;
  step?: number;
  unit?: string;
  placeholder?: string;
  options?: { value: string; label: string }[];
  /** Hides the field unless this returns true, for options that only apply in some modes. */
  when?: (s: Settings) => boolean;
}

export interface Group {
  id: string;
  title: string;
  intro: string;
  fields: Field[];
}

const text = (path: string, label: string, help: string, placeholder = '', when?: Field['when']): Field => ({ path, label, help, type: 'text', placeholder, when });
const num = (path: string, label: string, help: string, min: number, max: number, unit?: string, step = 1, when?: Field['when']): Field => ({
  path, label, help, type: 'number', min, max, step, unit, when,
});
const recordingOn = (s: Settings) => s.recording.enabled;

export const GROUPS: Group[] = [
  {
    id: 'shop',
    title: 'Shop',
    intro: 'Your shop as customers see it. The phone greeting, pickup times and receipts use these.',
    fields: [
      text('business.name', 'Shop name', 'Said in the phone greeting and shown at the top of every screen.'),
      text('business.phone', 'Phone number', 'The number customers call.', '+1 555 010 0200'),
      text('business.address', 'Address', 'Read out when a caller asks where to pick up.'),
      text('business.timeZone', 'Time zone', 'Pickup times and opening hours are in this zone. Blank uses the server\'s.', 'America/Chicago'),
      text('business.currency', 'Currency', 'A three-letter code, such as USD or INR.'),
      text('business.callingCode', 'Country calling code', 'Added to phone numbers given without one: 1 for the US and Canada, 91 for India, 44 for the UK.', '1'),
      num('business.taxRatePercent', 'Sales tax', 'Added to every order total.', 0, 30, '%', 0.001),
    ],
  },
  {
    id: 'kitchen',
    title: 'Kitchen',
    intro: 'How much the kitchen can make, so pickup times are honest when it gets busy.',
    fields: [
      num('kitchen.slotCapacityMinutes', 'Work per 15 minutes', 'How many minutes of prep work the kitchen can finish in each 15 minutes. For example, 3 cooks × 15 minutes × 0.8 = 36. When a slot is full, new orders get the next free time.', 5, 600, 'minutes'),
      num('kitchen.packingMinutes', 'Packing time', 'Added to every order for bagging and checking.', 0, 30, 'minutes'),
      num('kitchen.uncollectedAfterMinutes', 'Flag uncollected after', 'Ready orders not picked up after this long are flagged on the board.', 10, 480, 'minutes'),
    ],
  },
  {
    id: 'languages',
    title: 'Languages',
    intro: 'The languages the phone assistant answers in. It replies in the language the caller speaks.',
    fields: [
      { path: 'languages.enabled', label: 'Languages', help: 'Callers can speak any of these. Turn off the ones your customers don\'t use, which makes recognition a little faster and more accurate.', type: 'languages' },
      { path: 'languages.greeting', label: 'Greeting language', help: 'The language of the first sentence, before the caller has spoken.', type: 'select' },
    ],
  },
  {
    id: 'recording',
    title: 'Call recording',
    intro: 'Call audio is announced at the start of every call, stays on this server, and is deleted automatically.',
    fields: [
      { path: 'recording.enabled', label: 'Record calls', help: 'When on, the greeting tells callers the call is recorded. Transcripts are kept either way.', type: 'toggle' },
      num('recording.audioRetentionDays', 'Keep audio for', 'Older recordings are deleted every night.', 1, 365, 'days', 1, recordingOn),
      text('recording.storageDir', 'Recordings folder', 'A folder on this server. Blank uses the recordings folder inside the data folder.', '', recordingOn),
      { path: 'recording.playbackRoles', label: 'Who can play recordings', help: 'Every playback is logged. The owner can always play recordings.', type: 'roles', when: recordingOn },
      num('transcripts.retentionDays', 'Keep transcripts for', 'Transcripts of calls, kept with each call record.', 1, 3650, 'days'),
    ],
  },
  {
    id: 'phone',
    title: 'Phone assistant',
    intro: 'How the assistant answers calls. Try changes on the test line before real calls come in.',
    fields: [
      { path: 'phone.assistant', label: 'Answer calls', help: 'When off, every call goes straight to staff.', type: 'toggle' },
      num('phone.handoffWaitSeconds', 'Wait for staff', 'How long a call handed to a person waits for someone to pick up. After that the caller is promised a callback, which shows on the order board.', 10, 300, 'seconds'),
      { path: 'phone.voice', label: 'Voice', help: 'The assistant\'s voice.', type: 'select', options: [
        { value: 'af_heart', label: 'Heart · US English · female' }, { value: 'af_bella', label: 'Bella · US English · female' },
        { value: 'af_nicole', label: 'Nicole · US English · female' }, { value: 'af_sarah', label: 'Sarah · US English · female' },
        { value: 'am_michael', label: 'Michael · US English · male' }, { value: 'am_adam', label: 'Adam · US English · male' },
        { value: 'bf_emma', label: 'Emma · UK English · female' }, { value: 'bf_isabella', label: 'Isabella · UK English · female' },
        { value: 'bm_george', label: 'George · UK English · male' }, { value: 'bm_lewis', label: 'Lewis · UK English · male' }] },
      num('phone.voiceSpeed', 'Speaking speed', '1 is normal.', 0.7, 1.4, '×', 0.05),
      num('phone.minConfidence', 'Ask again below', 'Speech recognition confidence below which the caller is asked to repeat, as an average log probability (about -0.2 when clear). Lower accepts more.', -3, 0, '', 0.1),
      text('phone.voiceUrl', 'Voice service', 'Where the local speech service listens. It must be on this machine.'),
    ],
  },
  {
    id: 'twilio',
    title: 'Phone line',
    intro: 'Your phone number, through Twilio. Twilio reaches this server at its public address, through a tunnel or reverse proxy that only lets /twilio through.',
    fields: [
      { path: 'twilio.enabled', label: 'Use the phone line', help: 'Answer calls to the Twilio number with the assistant, and send texts from it.', type: 'toggle' },
      text('twilio.phoneNumber', 'Twilio number', 'The number customers call, as bought in Twilio.', '+1 555 010 0200'),
      text('twilio.accountSid', 'Account SID', 'From the Twilio console. Starts with AC.', 'AC…'),
      { path: 'twilio.authToken', label: 'Auth token', help: 'From the Twilio console. Used to check that requests really come from Twilio. Only its last four characters are shown.', type: 'secret' },
      text('twilio.publicUrl', 'Public address', 'Where Twilio reaches this server, such as https://spice-route.example.com.', 'https://'),
      text('twilio.transferNumber', 'Desk phone', 'Calls handed to a person ring here. If the assistant can\'t answer (it\'s off, the voice service is down, or it\'s on too many calls), calls ring here straight away.', '+1 555 010 0999'),
      num('twilio.maxCalls', 'Calls at once', 'More calls than this ring through to the desk phone.', 1, 20, 'calls'),
      { path: 'twilio.readyText', label: 'Text when ready', help: 'When the kitchen marks an order ready, text the customer. Replying STOP turns texts off for that number.', type: 'toggle' },
    ],
  },
  {
    id: 'ai',
    title: 'AI models',
    intro: 'The local models that understand orders. They run in Ollama on this server.',
    fields: [
      text('ollama.baseUrl', 'Ollama address', 'Where Ollama listens. Usually on this server.'),
      { path: 'ollama.chatModel', label: 'Fallback model', help: 'Asked only when the menu parser can\'t account for what a caller said, about one turn in fifty. Compare models on the Evaluation page.', type: 'model' },
      num('ollama.timeoutSeconds', 'Model time limit', 'How long a call waits for the model before asking the caller to say it again.', 1, 30, 'seconds'),
      { path: 'ollama.embeddingModel', label: 'Menu search model', help: 'Matches what callers say to menu items.', type: 'model' },
    ],
  },
];
