import { createHttpClient } from '@/services/api';
import type { SessionState } from '@/services/auth/session-manager';
import type { AppStateSource } from '@/services/realtime';
import {
  AcwStore,
  EVENT_REFRESH_DELAY_MS,
  POST_DISPOSITION_STATUS_NOT_READY,
  POST_DISPOSITION_STATUS_READY,
  STATUS_BEFORE_POST_DISPOSITION,
  postDispositionStatus,
  fieldProblems,
} from '@/features/disposition/acw-store';
import { AgentStatusStore } from '@/features/status/agent-status-store';
import { defaultCallbackTime } from '@/features/disposition/callback-rules';
import { FALLBACK_CODES } from '@/features/disposition/disposition-codes';
import type { AgentStatus, WsEvent } from '@/shared/models';

import {
  ACTIVE_CONTACTS,
  ANONYMIZED,
  CALLBACK_IN_PAST,
  CAMPAIGN_CODES,
  CONTACT_ID,
  INVALID_OPERATION,
  OTHER_CONTACT_ID,
  STATUS_PATCH,
  activeContact,
  callbackBody,
  callbackRoute,
  dispositionRoute,
  dispositionsRoute,
  relatedCallback,
  relatedRoute,
  ringingContact,
} from '../../support/acw';
import { FakeServer, networkDown, ok, problem } from '../../support/fake-server';

const USER_ID = '33333333-3333-4333-8333-333333333333';
const NOW = Date.parse('2026-12-25T09:10:00Z');

const signedIn = (userId = USER_ID): SessionState => ({
  kind: 'signedIn',
  user: {
    userId,
    email: 'anna.agent@example.com',
    role: 'AGENT',
    tenantId: null,
    tenantName: null,
  },
});

let server: FakeServer;
let state: SessionState;
const sessionListeners = new Set<() => void>();
const connectListeners = new Set<() => void>();
const eventListeners = new Set<(event: WsEvent) => void>();
const appListeners = new Set<(state: string) => void>();
/** The real status store (S2: its early returns are part of the contract), on the same server. */
let statusStore: AgentStatusStore;
/** What `GET /api/users/me` answers as the agent's status. */
let meStatus: AgentStatus;
/** What `GET /api/contacts/{id}/related` answers (callbacks scheduled from the contact). */
let related: unknown[];
let store: AcwStore;
/** The phone is the active voice channel and registered (MOB-010). */
let readyForCalls: boolean;
/** What `active-contacts` answers right now (FakeServer routes keep their first standing answer). */
let listed: unknown[];

const appState: AppStateSource = {
  current: () => 'active',
  subscribe: (listener) => {
    appListeners.add(listener);
    return () => void appListeners.delete(listener);
  },
};

function setSession(next: SessionState): void {
  state = next;
  for (const listener of [...sessionListeners]) listener();
}
const emit = (event: WsEvent) => {
  for (const listener of [...eventListeners]) listener(event);
};
const flush = () => jest.advanceTimersByTimeAsync(0);

/** A started store of a signed-in agent with one pending ACW (codes loaded). */
async function storeWithForm() {
  server.on(dispositionsRoute(), ok(CAMPAIGN_CODES));
  store.start();
  await flush();
  store.ensureChoices(CONTACT_ID);
  await flush();
  return store;
}

const entry = () => store.entry(CONTACT_ID);

beforeEach(() => {
  readyForCalls = false;
  jest.useFakeTimers({ now: NOW });
  server = new FakeServer();
  listed = [activeContact()];
  server.on(ACTIVE_CONTACTS, () => ok(listed)());
  meStatus = 'AFTER_CONTACT';
  server.on('GET /api/users/me', () =>
    ok({ id: USER_ID, status: meStatus, statusSince: '2026-12-25T09:06:00Z' })(),
  );
  server.on(STATUS_PATCH, (request) =>
    ok({ ...(server.json(request) as object), statusSince: '2026-12-25T09:12:00Z' })(),
  );
  related = [];
  server.on(relatedRoute(), () => ok(related)());
  state = signedIn();
  sessionListeners.clear();
  connectListeners.clear();
  eventListeners.clear();
  appListeners.clear();
  const client = createHttpClient({ baseUrl: 'http://localhost:8080', fetch: server.fetch });
  const session = {
    getState: () => state,
    subscribe: (listener: () => void) => {
      sessionListeners.add(listener);
      return () => void sessionListeners.delete(listener);
    },
  };
  const realtime = {
    onConnect: (listener: () => void) => {
      connectListeners.add(listener);
      return () => void connectListeners.delete(listener);
    },
    onEvent: (listener: (event: WsEvent) => void) => {
      eventListeners.add(listener);
      return () => void eventListeners.delete(listener);
    },
  };
  statusStore = new AgentStatusStore({ http: () => client, session, realtime, appState });
  statusStore.start();
  store = new AcwStore({
    http: () => client,
    session,
    realtime,
    appState,
    agentStatus: statusStore,
    readyForCalls: () => readyForCalls,
  });
});

afterEach(() => {
  store.stop();
  statusStore.stop();
  jest.useRealTimers();
});

describe('pending after-contact work', () => {
  it('is read when the session starts: only phone contacts in WRAP_UP', async () => {
    listed = [
      ringingContact(OTHER_CONTACT_ID),
      activeContact(),
      activeContact({ contactId: '5b3c2a10-0000-4000-8000-00000000a009', channel: 'EMAIL' }),
    ];
    store.start();
    await flush();

    const { entries, loaded } = store.getSnapshot();
    expect(loaded).toBe(true);
    expect(entries.map((e) => e.acw)).toEqual([
      {
        contactId: CONTACT_ID,
        customerName: 'Jan Kowalski',
        customerIdentifier: '+15550100',
        queueName: 'Sprzedaż',
        direction: 'INBOUND',
        wrapUpStartedAt: Date.parse('2026-12-25T09:06:00Z'),
      },
    ]);
  });

  it('is read again on reconnect, on return to the foreground and after a hangup event', async () => {
    listed = [];
    store.start();
    await flush();
    expect(server.calls(ACTIVE_CONTACTS)).toHaveLength(1);

    for (const listener of connectListeners) listener();
    await flush();
    expect(server.calls(ACTIVE_CONTACTS)).toHaveLength(2);

    for (const listener of appListeners) listener('background');
    for (const listener of appListeners) listener('active');
    await flush();
    expect(server.calls(ACTIVE_CONTACTS)).toHaveLength(3);

    // The hangup may reach the app before the backend lists the ACW: read a moment later, once.
    listed = [activeContact()];
    const hangup = {
      eventType: 'CALL_HANGUP' as const,
      payload: { callId: 'CA-fake', contactId: CONTACT_ID, agentId: USER_ID },
    };
    emit(hangup);
    emit(hangup);
    await flush();
    expect(server.calls(ACTIVE_CONTACTS)).toHaveLength(3);
    await jest.advanceTimersByTimeAsync(EVENT_REFRESH_DELAY_MS);
    expect(server.calls(ACTIVE_CONTACTS)).toHaveLength(4);
    expect(store.getSnapshot().entries).toHaveLength(1);

    // Another agent's hangup and other statuses are not ours.
    emit({ ...hangup, payload: { ...hangup.payload, agentId: 'someone-else' } });
    emit({ eventType: 'AGENT_STATUS_CHANGED', payload: { agentId: USER_ID, status: 'BREAK' } });
    emit({
      eventType: 'AGENT_STATUS_CHANGED',
      payload: { agentId: 'someone-else', status: 'AFTER_CONTACT' },
    });
    await jest.advanceTimersByTimeAsync(EVENT_REFRESH_DELAY_MS);
    expect(server.calls(ACTIVE_CONTACTS)).toHaveLength(4);

    emit({
      eventType: 'AGENT_STATUS_CHANGED',
      payload: { agentId: USER_ID, status: 'AFTER_CONTACT' },
    });
    await jest.advanceTimersByTimeAsync(EVENT_REFRESH_DELAY_MS);
    expect(server.calls(ACTIVE_CONTACTS)).toHaveLength(5);
  });

  it('a failed read keeps what is shown', async () => {
    await storeWithForm();
    server.once(ACTIVE_CONTACTS, networkDown());
    store.refresh();
    await flush();
    expect(store.getSnapshot().entries).toHaveLength(1);
    // Only a first read that failed is shown (S3); a later one keeps what is on screen.
    expect(store.getSnapshot().loadFailed).toBe(false);
  });

  it('a failed first read is shown (S3); the retry reads again and lists the ACW', async () => {
    server.once(ACTIVE_CONTACTS, networkDown());
    store.start();
    await flush();
    expect(store.getSnapshot()).toMatchObject({ entries: [], loaded: false, loadFailed: true });

    let release: (response: Response) => void = () => undefined;
    server.once(ACTIVE_CONTACTS, () => new Promise<Response>((resolve) => (release = resolve)));
    store.refresh();
    // Retrying: loading again, not the error.
    expect(store.getSnapshot()).toMatchObject({ loaded: false, loadFailed: false });
    release(ok([activeContact()])());
    await flush();
    expect(store.getSnapshot()).toMatchObject({ loaded: true, loadFailed: false });
    expect(store.getSnapshot().entries).toHaveLength(1);
  });

  it('start / stop / start (React StrictMode) leaves one set of listeners', async () => {
    store.start();
    store.stop();
    store.start();
    await flush();
    expect(store.getSnapshot().entries).toHaveLength(1);
    const reads = server.calls(ACTIVE_CONTACTS).length;

    emit({
      eventType: 'CALL_HANGUP',
      payload: { callId: 'CA-fake', contactId: CONTACT_ID, agentId: USER_ID },
    });
    await jest.advanceTimersByTimeAsync(EVENT_REFRESH_DELAY_MS);
    for (const listener of connectListeners) listener();
    await flush();
    expect(server.calls(ACTIVE_CONTACTS)).toHaveLength(reads + 2);
  });

  it('a contact that went away is dropped, but kept as gone when the agent typed a note', async () => {
    await storeWithForm();
    listed = [activeContact(), activeContact({ contactId: OTHER_CONTACT_ID })];
    store.refresh();
    await flush();
    store.setNotes(CONTACT_ID, 'Klient prosi o ofertę');

    listed = [];
    store.refresh();
    await flush();

    const { entries } = store.getSnapshot();
    expect(entries.map((e) => [e.acw.contactId, e.gone])).toEqual([[CONTACT_ID, true]]);
    expect(entry()?.notes).toBe('Klient prosi o ofertę');
    // Gone: the form is locked and the agent closes it.
    store.setNotes(CONTACT_ID, 'zmiana');
    expect(entry()?.notes).toBe('Klient prosi o ofertę');
    store.dismiss(CONTACT_ID);
    expect(store.getSnapshot().entries).toEqual([]);
  });
});

describe('codes', () => {
  it('are the contact’s own list in the server order (campaign / queue set)', async () => {
    await storeWithForm();
    expect(entry()?.choices).toEqual({
      status: 'ready',
      fallback: false,
      choices: [
        { code: 'APPOINTMENT', label: 'Umówione spotkanie', tone: 'positive' },
        { code: 'NOT_NOW', label: 'Nie teraz', tone: 'warning' },
        { code: 'REFUSED', label: 'Odmowa', tone: 'negative' },
      ],
    });
    // Loaded once.
    store.ensureChoices(CONTACT_ID);
    await flush();
    expect(server.calls(dispositionsRoute())).toHaveLength(1);
  });

  it('fall back to the system codes when the list cannot be loaded, and are asked again', async () => {
    server.once(dispositionsRoute(), networkDown());
    store.start();
    await flush();
    store.ensureChoices(CONTACT_ID);
    await flush();

    const choices = entry()?.choices;
    expect(choices).toMatchObject({ status: 'ready', fallback: true });
    expect(choices?.status === 'ready' && choices.choices.map((c) => c.code)).toEqual(
      FALLBACK_CODES.map((c) => c.code),
    );

    store.setCode(CONTACT_ID, 'OTHER');
    server.on(dispositionsRoute(), ok(CAMPAIGN_CODES));
    store.ensureChoices(CONTACT_ID);
    await flush();
    expect(entry()?.choices).toMatchObject({ status: 'ready', fallback: false });
    // A drafted code the real list does not offer is never sent.
    expect(entry()?.code).toBeNull();
  });
});

describe('note', () => {
  it('is cut to 1000 characters without splitting an emoji', async () => {
    await storeWithForm();
    store.setNotes(CONTACT_ID, `${'a'.repeat(999)}\u{1F600}b`);
    expect(entry()?.notes).toBe('a'.repeat(999));
    store.setNotes(CONTACT_ID, `${'a'.repeat(998)}\u{1F600}b`);
    expect(entry()?.notes).toBe(`${'a'.repeat(998)}\u{1F600}`);
  });
});

describe('saving', () => {
  it('sends the code and the note, then sets BREAK while calls do not come to this phone', async () => {
    await storeWithForm();
    server.on(dispositionRoute(), ok({}));
    store.setCode(CONTACT_ID, 'NOT_NOW');
    store.setNotes(CONTACT_ID, 'Prosi o kontakt w styczniu');

    await store.save(CONTACT_ID);

    expect(server.json(server.calls(dispositionRoute())[0]!)).toEqual({
      dispositionCode: 'NOT_NOW',
      notes: 'Prosi o kontakt w styczniu',
    });
    expect(POST_DISPOSITION_STATUS_NOT_READY).toBe('BREAK');
    expect(STATUS_BEFORE_POST_DISPOSITION).toBe('AFTER_CONTACT');
    expect(server.calls(STATUS_PATCH).map((r) => server.json(r))).toEqual([{ status: 'BREAK' }]);
    expect(statusStore.getSnapshot().status).toBe('BREAK');
    expect(store.getSnapshot().entries).toEqual([]);
    // No customer data in the success record (N5).
    expect(store.getSnapshot().saved[CONTACT_ID]).toEqual({
      callbackAt: null,
      callbackEarlier: false,
      status: 'set',
      targetStatus: 'BREAK',
      agentStatus: 'BREAK',
    });
    // A read that still lists the saved contact (sent before the save) does not bring it back.
    store.refresh();
    await flush();
    expect(store.getSnapshot().entries).toEqual([]);
  });

  it('sets AVAILABLE instead when this phone takes the calls (MOB-010, owner 2026-12-26)', async () => {
    readyForCalls = true;
    await storeWithForm();
    server.on(dispositionRoute(), ok({}));
    server.on(STATUS_PATCH, ok({ status: 'AVAILABLE', statusSince: '2026-12-25T09:12:00Z' }));
    store.setCode(CONTACT_ID, 'NOT_NOW');

    await store.save(CONTACT_ID);

    expect(POST_DISPOSITION_STATUS_READY).toBe('AVAILABLE');
    expect(server.calls(STATUS_PATCH).map((r) => server.json(r))).toEqual([
      { status: 'AVAILABLE' },
    ]);
    expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({
      status: 'set',
      targetStatus: 'AVAILABLE',
      agentStatus: 'AVAILABLE',
    });
  });

  it('maps "ready for calls" to the target status', () => {
    expect(postDispositionStatus(true)).toBe('AVAILABLE');
    expect(postDispositionStatus(false)).toBe('BREAK');
    readyForCalls = true;
    expect(store.postDispositionStatus()).toBe('AVAILABLE');
    readyForCalls = false;
    expect(store.postDispositionStatus()).toBe('BREAK');
  });

  it('decides the target right before the change, not at the save (ready, then not, S3)', async () => {
    readyForCalls = true;
    await storeWithForm();
    server.on(dispositionRoute(), ok({}));
    let release: (response: Response) => void = () => undefined;
    server.once(STATUS_PATCH, () => new Promise<Response>((resolve) => (release = resolve)));
    void statusStore.change('AVAILABLE');
    store.setCode(CONTACT_ID, 'NOT_NOW');

    const saving = store.save(CONTACT_ID);
    await flush();
    expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({
      status: 'changing',
      targetStatus: 'AVAILABLE',
    });
    // While the save waits for the change in flight, calls stop coming to this phone (e.g. the
    // microphone was taken away or the agent switched to web).
    readyForCalls = false;
    release(problem(503)());
    await saving;

    expect(server.calls(STATUS_PATCH).map((r) => server.json(r))).toEqual([
      { status: 'AVAILABLE' },
      { status: 'BREAK' },
    ]);
    expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({
      status: 'set',
      targetStatus: 'BREAK',
      agentStatus: 'BREAK',
    });
  });

  it('AVAILABLE also only from After contact: another status stays', async () => {
    readyForCalls = true;
    meStatus = 'BUSY';
    for (const listener of connectListeners) listener();
    await flush();
    await storeWithForm();
    server.on(dispositionRoute(), ok({}));
    store.setCode(CONTACT_ID, 'NOT_NOW');

    await store.save(CONTACT_ID);

    expect(server.calls(STATUS_PATCH)).toHaveLength(0);
    expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({
      status: 'unchanged',
      targetStatus: 'AVAILABLE',
      agentStatus: 'BUSY',
    });
  });

  it('a failed status change is reported, the disposition stays saved', async () => {
    await storeWithForm();
    server.on(dispositionRoute(), ok({}));
    server.once(STATUS_PATCH, problem(500));
    store.setCode(CONTACT_ID, 'REFUSED');
    await store.save(CONTACT_ID);
    expect(store.getSnapshot().saved[CONTACT_ID]).toEqual({
      callbackAt: null,
      callbackEarlier: false,
      status: 'failed',
      targetStatus: 'BREAK',
      agentStatus: 'AFTER_CONTACT',
    });
  });

  it('without a code nothing is sent and the field is marked', async () => {
    await storeWithForm();
    await store.save(CONTACT_ID);
    expect(server.calls(dispositionRoute())).toHaveLength(0);
    expect(entry()?.submitAttempted).toBe(true);
    expect(fieldProblems(entry()!, Date.now()).code).toBe('codeRequired');
  });

  it('a network error keeps the code and the note; the retry succeeds', async () => {
    await storeWithForm();
    server.once(dispositionRoute(), networkDown()).on(dispositionRoute(), ok({}));
    store.setCode(CONTACT_ID, 'NOT_NOW');
    store.setNotes(CONTACT_ID, 'Notatka do zachowania');

    await store.save(CONTACT_ID);

    expect(entry()).toMatchObject({
      code: 'NOT_NOW',
      notes: 'Notatka do zachowania',
      saving: false,
      error: { kind: 'failed', step: 'disposition', message: { key: 'errors.network' } },
    });
    expect(server.calls(STATUS_PATCH)).toHaveLength(0);

    await store.save(CONTACT_ID);
    expect(server.calls(dispositionRoute())).toHaveLength(2);
    expect(store.getSnapshot().saved[CONTACT_ID]?.status).toBe('set');
  });

  it('409 CONTACT_ANONYMIZED keeps the note until the agent clears it; then it saves', async () => {
    await storeWithForm();
    server.once(dispositionRoute(), problem(409, ANONYMIZED)).on(dispositionRoute(), ok({}));
    store.setCode(CONTACT_ID, 'REFUSED');
    store.setNotes(CONTACT_ID, 'Dane do usunięcia');

    await store.save(CONTACT_ID);
    expect(entry()).toMatchObject({ notes: 'Dane do usunięcia', error: { kind: 'anonymized' } });
    // GDPR, not a race: the contact list is not asked.
    expect(server.calls(ACTIVE_CONTACTS)).toHaveLength(1);

    store.clearNotes(CONTACT_ID);
    expect(entry()?.error).toBeNull();
    await store.save(CONTACT_ID);
    expect(server.json(server.calls(dispositionRoute())[1]!)).toEqual({
      dispositionCode: 'REFUSED',
      notes: '',
    });
  });

  it('another 409 while the contact still waits: conflict, the form stays for a new save', async () => {
    await storeWithForm();
    server.once(dispositionRoute(), problem(409, INVALID_OPERATION));
    store.setCode(CONTACT_ID, 'REFUSED');
    store.setNotes(CONTACT_ID, 'Bez zmian');

    await store.save(CONTACT_ID);

    expect(server.calls(ACTIVE_CONTACTS)).toHaveLength(2);
    expect(entry()).toMatchObject({ notes: 'Bez zmian', gone: false, error: { kind: 'conflict' } });
  });

  it('a 409 for a contact that no longer waits: gone, the note is kept to read', async () => {
    await storeWithForm();
    server.once(dispositionRoute(), problem(409, INVALID_OPERATION));
    listed = [];
    store.setCode(CONTACT_ID, 'REFUSED');
    store.setNotes(CONTACT_ID, 'Zapisane już w web');

    await store.save(CONTACT_ID);

    expect(entry()).toMatchObject({
      notes: 'Zapisane już w web',
      gone: true,
      error: { kind: 'gone' },
    });
  });
});

describe('status after the save (S2: Break only from After contact)', () => {
  async function savedWith(status: AgentStatus) {
    // The status store reads it again (here on a reconnect) and shows `status`.
    meStatus = status;
    for (const listener of connectListeners) listener();
    await flush();
    expect(statusStore.getSnapshot().status).toBe(status);
    await storeWithForm();
    server.on(dispositionRoute(), ok({}));
    store.setCode(CONTACT_ID, 'NOT_NOW');
    await store.save(CONTACT_ID);
    return store.getSnapshot().saved[CONTACT_ID];
  }

  it.each(['OFFLINE', 'BUSY', 'AVAILABLE', 'BREAK'] as const)(
    '%s stays as it is (cold start, a call in web, the agent’s own pick)',
    async (status) => {
      expect(await savedWith(status)).toEqual({
        callbackAt: null,
        callbackEarlier: false,
        status: 'unchanged',
        targetStatus: 'BREAK',
        agentStatus: status,
      });
      expect(server.calls(STATUS_PATCH)).toHaveLength(0);
      expect(statusStore.getSnapshot().status).toBe(status);
    },
  );

  it('a change in flight is waited for: the agent’s pick wins, no second PATCH', async () => {
    await storeWithForm();
    server.on(dispositionRoute(), ok({}));
    let release: (response: Response) => void = () => undefined;
    server.once(STATUS_PATCH, () => new Promise<Response>((resolve) => (release = resolve)));
    void statusStore.change('AVAILABLE');
    store.setCode(CONTACT_ID, 'NOT_NOW');

    const saving = store.save(CONTACT_ID);
    await flush();
    expect(store.getSnapshot().saved[CONTACT_ID]?.status).toBe('changing');

    release(ok({ status: 'AVAILABLE', statusSince: '2026-12-25T09:11:00Z' })());
    await saving;
    expect(server.calls(STATUS_PATCH).map((r) => server.json(r))).toEqual([
      { status: 'AVAILABLE' },
    ]);
    expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({
      status: 'unchanged',
      agentStatus: 'AVAILABLE',
    });
  });

  it('a change in flight that fails leaves After contact: then Break is set (no false failure)', async () => {
    await storeWithForm();
    server.on(dispositionRoute(), ok({}));
    let release: (response: Response) => void = () => undefined;
    server.once(STATUS_PATCH, () => new Promise<Response>((resolve) => (release = resolve)));
    void statusStore.change('AVAILABLE');
    store.setCode(CONTACT_ID, 'NOT_NOW');

    const saving = store.save(CONTACT_ID);
    await flush();
    release(problem(503)());
    await saving;
    expect(server.calls(STATUS_PATCH).map((r) => server.json(r))).toEqual([
      { status: 'AVAILABLE' },
      { status: 'BREAK' },
    ]);
    expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({
      status: 'set',
      agentStatus: 'BREAK',
    });
  });

  it('the end of the session while waiting leaves nothing behind', async () => {
    await storeWithForm();
    server.on(dispositionRoute(), ok({}));
    server.once(STATUS_PATCH, () => new Promise<Response>(() => undefined));
    void statusStore.change('AVAILABLE');
    store.setCode(CONTACT_ID, 'NOT_NOW');

    const saving = store.save(CONTACT_ID);
    await flush();
    store.clear();
    await saving;
    expect(store.getSnapshot()).toEqual({
      entries: [],
      saved: {},
      loaded: false,
      loadFailed: false,
    });
  });
});

describe('callback', () => {
  async function formWithCallback() {
    await storeWithForm();
    store.setCode(CONTACT_ID, 'NOT_NOW');
    store.setCallbackEnabled(CONTACT_ID, true);
  }

  it('is prefilled with the number of the call and 10 minutes from now (5-minute step)', async () => {
    await formWithCallback();
    expect(entry()?.callback).toEqual({
      enabled: true,
      phone: '+15550100',
      at: Date.parse('2026-12-25T09:20:00Z'),
    });
    expect(defaultCallbackTime(Date.parse('2026-12-25T09:12:30Z'))).toBe(
      Date.parse('2026-12-25T09:25:00Z'),
    );
    expect(defaultCallbackTime(Date.parse('2026-12-25T09:51:00Z'))).toBe(
      Date.parse('2026-12-25T10:05:00Z'),
    );
  });

  it('is created first, sent in UTC, then the disposition; a later retry never sends it twice', async () => {
    await formWithCallback();
    const at = Date.parse('2026-12-26T08:30:00Z');
    store.setCallbackTime(CONTACT_ID, at);
    server
      .on(callbackRoute(), ok(callbackBody('2026-12-26T08:30:00Z')))
      .once(dispositionRoute(), problem(503, {}))
      .on(dispositionRoute(), ok({}));

    await store.save(CONTACT_ID);

    // S1: the existing callbacks are read before the POST.
    const paths = server.requests.map(
      (r) => `${r.method} ${r.url.replace(/^https?:\/\/[^/]+/, '')}`,
    );
    expect(paths.indexOf(relatedRoute())).toBeLessThan(paths.indexOf(callbackRoute()));
    expect(server.json(server.calls(callbackRoute())[0]!)).toEqual({
      phone: '+15550100',
      scheduledAt: '2026-12-26T08:30:00.000Z',
    });
    expect(entry()).toMatchObject({
      scheduled: { callbackId: '8e6f5d40-0000-4000-8000-00000000e001', scheduledAt: at },
      error: { kind: 'failed', step: 'disposition', message: { key: 'errors.server' } },
    });

    await store.save(CONTACT_ID);
    expect(server.calls(callbackRoute())).toHaveLength(1);
    expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({ callbackAt: at, status: 'set' });
  });

  it('is checked before anything is sent: a number and a time at least 5 minutes ahead', async () => {
    await formWithCallback();
    store.setCallbackPhone(CONTACT_ID, '');
    store.setCallbackTime(CONTACT_ID, NOW + 2 * 60_000);

    await store.save(CONTACT_ID);

    expect(server.calls(callbackRoute())).toHaveLength(0);
    expect(server.calls(dispositionRoute())).toHaveLength(0);
    expect(fieldProblems(entry()!, Date.now())).toEqual({
      code: null,
      phone: 'phoneRequired',
      time: 'timePast',
    });
    store.setCallbackPhone(CONTACT_ID, 'abc');
    expect(fieldProblems(entry()!, Date.now()).phone).toBe('phoneInvalid');
  });

  it('a time the server refuses (422) marks the time; nothing else was saved', async () => {
    await formWithCallback();
    server.on(callbackRoute(), problem(422, CALLBACK_IN_PAST));

    await store.save(CONTACT_ID);

    expect(entry()?.error).toEqual({ kind: 'callbackPast' });
    expect(fieldProblems(entry()!, Date.now()).time).toBe('timePast');
    expect(server.calls(dispositionRoute())).toHaveLength(0);
    store.setCallbackTime(CONTACT_ID, NOW + 60 * 60_000);
    expect(entry()?.error).toBeNull();
  });

  it('a POST whose answer is lost (network): unknown, the retry finds it and posts no second one', async () => {
    await formWithCallback();
    const at = Date.parse('2026-12-26T08:30:00Z');
    store.setCallbackTime(CONTACT_ID, at);
    // The server creates it, the answer never arrives.
    server.on(callbackRoute(), () => {
      related = [relatedCallback('2026-12-26T08:30:00Z')];
      return new TypeError('Network request failed');
    });
    server.on(dispositionRoute(), ok({}));

    await store.save(CONTACT_ID);
    expect(entry()).toMatchObject({
      scheduled: null,
      saving: false,
      error: { kind: 'failed', step: 'callbackUnknown', message: { key: 'errors.network' } },
    });
    expect(server.calls(dispositionRoute())).toHaveLength(0);

    await store.save(CONTACT_ID);
    expect(server.calls(callbackRoute())).toHaveLength(1);
    expect(server.calls(relatedRoute())).toHaveLength(2);
    expect(server.calls(dispositionRoute())).toHaveLength(1);
    // It is the agent's own (same time and number), not an earlier one.
    expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({
      callbackAt: at,
      callbackEarlier: false,
      status: 'set',
    });
  });

  it('a callback already scheduled from this contact (before a restart, in web): no POST', async () => {
    related = [
      relatedCallback('2026-12-26T07:00:00Z', 'CANCELLED'),
      relatedCallback('2026-12-26T10:00:00Z'),
    ];
    await formWithCallback();
    server.on(dispositionRoute(), ok({}));

    await store.save(CONTACT_ID);

    expect(server.calls(callbackRoute())).toHaveLength(0);
    expect(server.calls(dispositionRoute())).toHaveLength(1);
    // N-B: the success view says it was scheduled earlier and the draft was not used.
    expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({
      callbackAt: Date.parse('2026-12-26T10:00:00Z'),
      callbackEarlier: true,
    });
  });

  // Backend statuses (ScheduledCallback, V154): PENDING, PROCESSING, COMPLETED, CANCELLED, FAILED.
  it.each(['CANCELLED', 'FAILED'])(
    'a %s callback will not call the customer: it does not count, a new one is posted',
    async (callbackStatus) => {
      related = [relatedCallback('2026-12-26T07:00:00Z', callbackStatus)];
      await formWithCallback();
      server.on(callbackRoute(), ok(callbackBody('2026-12-25T09:20:00Z')));
      server.on(dispositionRoute(), ok({}));
      await store.save(CONTACT_ID);
      expect(server.calls(callbackRoute())).toHaveLength(1);
      expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({ callbackEarlier: false });
    },
  );

  it.each(['PENDING', 'PROCESSING', 'COMPLETED', 'SOMETHING_NEW'])(
    'a %s callback counts as already scheduled (unknown too): no POST',
    async (callbackStatus) => {
      related = [relatedCallback('2026-12-26T07:00:00Z', callbackStatus)];
      await formWithCallback();
      server.on(dispositionRoute(), ok({}));
      await store.save(CONTACT_ID);
      expect(server.calls(callbackRoute())).toHaveLength(0);
      expect(store.getSnapshot().saved[CONTACT_ID]).toMatchObject({
        callbackAt: Date.parse('2026-12-26T07:00:00Z'),
        callbackEarlier: true,
      });
    },
  );

  it('the existing callbacks cannot be read: nothing is sent, the form stays, the retry posts', async () => {
    await formWithCallback();
    store.setNotes(CONTACT_ID, 'Oddzwonić jutro');
    server.once(relatedRoute(), networkDown());
    server.on(callbackRoute(), ok(callbackBody('2026-12-25T09:20:00Z')));
    server.on(dispositionRoute(), ok({}));

    await store.save(CONTACT_ID);
    expect(server.calls(callbackRoute())).toHaveLength(0);
    expect(server.calls(dispositionRoute())).toHaveLength(0);
    expect(entry()).toMatchObject({
      notes: 'Oddzwonić jutro',
      saving: false,
      error: { kind: 'failed', step: 'callbackCheck', message: { key: 'errors.network' } },
    });

    await store.save(CONTACT_ID);
    expect(server.calls(callbackRoute())).toHaveLength(1);
    expect(store.getSnapshot().saved[CONTACT_ID]?.status).toBe('set');
  });

  it('a POST refused with a 4xx created nothing: said so, not "unknown"', async () => {
    await formWithCallback();
    server.on(callbackRoute(), problem(400, {}));
    await store.save(CONTACT_ID);
    expect(entry()?.error).toMatchObject({ kind: 'failed', step: 'callback' });
  });

  it('day and time are combined with the draft as it is when the dialog answers (N2)', async () => {
    await formWithCallback();
    store.setCallbackTime(CONTACT_ID, new Date(2026, 11, 26, 14, 35).getTime());
    store.setCallbackDay(CONTACT_ID, new Date(2026, 11, 28, 3, 0));
    expect(entry()?.callback.at).toBe(new Date(2026, 11, 28, 14, 35).getTime());
    store.setCallbackTimeOfDay(CONTACT_ID, new Date(2026, 0, 1, 9, 5));
    expect(entry()?.callback.at).toBe(new Date(2026, 11, 28, 9, 5).getTime());
  });

  it('turned off, it is not sent', async () => {
    await formWithCallback();
    store.setCallbackEnabled(CONTACT_ID, false);
    server.on(dispositionRoute(), ok({}));
    await store.save(CONTACT_ID);
    expect(server.calls(callbackRoute())).toHaveLength(0);
    expect(server.calls(dispositionRoute())).toHaveLength(1);
  });
});

describe('end of the session (R36-05)', () => {
  it('clear() drops contacts, drafts and late answers', async () => {
    await storeWithForm();
    store.setNotes(CONTACT_ID, 'Poufna notatka');
    let release: (response: Response) => void = () => undefined;
    server.once(ACTIVE_CONTACTS, () => new Promise<Response>((resolve) => (release = resolve)));
    store.refresh();

    store.clear();
    release(ok([activeContact()])());
    await flush();

    expect(store.getSnapshot()).toEqual({
      entries: [],
      saved: {},
      loaded: false,
      loadFailed: false,
    });
    expect(JSON.stringify(store.getSnapshot())).not.toMatch(/Kowalski|Poufna|5550100/);
  });

  it('clear() during a save (callback created, PATCH in flight) keeps nothing and sets no status', async () => {
    await storeWithForm();
    store.setCode(CONTACT_ID, 'NOT_NOW');
    store.setNotes(CONTACT_ID, 'Poufna notatka');
    store.setCallbackEnabled(CONTACT_ID, true);
    server.on(callbackRoute(), ok(callbackBody('2026-12-25T09:20:00Z')));
    let release: (response: Response) => void = () => undefined;
    server.once(dispositionRoute(), () => new Promise<Response>((resolve) => (release = resolve)));

    const saving = store.save(CONTACT_ID);
    await flush();
    expect(server.calls(dispositionRoute())).toHaveLength(1);
    store.clear();
    release(ok({})());
    await saving;

    expect(store.getSnapshot()).toEqual({
      entries: [],
      saved: {},
      loaded: false,
      loadFailed: false,
    });
    expect(server.calls(STATUS_PATCH)).toHaveLength(0);
  });

  it('clear() aborts the verification read of a failed save (N4)', async () => {
    await storeWithForm();
    store.setCode(CONTACT_ID, 'NOT_NOW');
    server.on(dispositionRoute(), problem(409, INVALID_OPERATION));
    server.once(
      ACTIVE_CONTACTS,
      (request) =>
        new Promise<Response>((_, reject) =>
          request.signal?.addEventListener('abort', () =>
            reject(new DOMException('Aborted', 'AbortError')),
          ),
        ),
    );

    const saving = store.save(CONTACT_ID);
    await flush();
    const verify = server.calls(ACTIVE_CONTACTS).at(-1)!;
    expect(verify.signal?.aborted).toBe(false);
    store.clear();
    expect(verify.signal?.aborted).toBe(true);
    await saving;
    expect(store.getSnapshot().entries).toEqual([]);
  });

  it('signing out (or another agent) empties the store; the next agent starts clean', async () => {
    await storeWithForm();
    setSession({ kind: 'signedOut', notice: null });
    expect(store.getSnapshot().entries).toEqual([]);

    listed = [];
    setSession(signedIn('44444444-4444-4444-8444-444444444444'));
    await flush();
    expect(store.getSnapshot()).toMatchObject({ entries: [], loaded: true });
  });
});
