import { HttpError, RequestAbortedError, type HttpClient } from '@/services/api';
import { IncompleteSessionError, NoSessionError, SessionEndedError } from '@/services/auth';
import type { SessionState } from '@/services/auth/session-manager';
import {
  findScheduledCallback,
  getAvailableDispositions,
  getPendingAcw,
  isContactAnonymized,
  scheduleCallback,
  setDisposition,
  type DispositionTone,
  type PendingAcw,
  type ScheduledCallback,
} from '@/services/contacts';
import type { AppStateSource } from '@/services/realtime';
import type {
  AgentStatus,
  AgentStatusChangedPayload,
  CallHangupPayload,
  WsEvent,
} from '@/shared/models';
import { describeApiError, type ErrorMessage } from '@/shared/i18n/api-error-message';

import {
  MIN_CALLBACK_LEAD_MS,
  callbackPhoneOf,
  defaultCallbackTime,
  validateCallback,
  withDay,
  withTime,
} from './callback-rules';
import { FALLBACK_CODES, MAX_NOTES_LENGTH } from './disposition-codes';

/**
 * Status after a saved disposition when this phone takes the calls (MOB-010, owner decision
 * 2026-12-26): the active voice channel is MOBILE and the Voice registration succeeded. AVAILABLE
 * like web: the next contact rings here.
 */
export const POST_DISPOSITION_STATUS_READY: AgentStatus = 'AVAILABLE';

/**
 * Status after a saved disposition when this phone does not take the calls (owner decision
 * 2026-12-25): AVAILABLE would send the next contact to a device that cannot ring; BREAK keeps the
 * agent out of routing and the Status tab offers the way back.
 */
export const POST_DISPOSITION_STATUS_NOT_READY: AgentStatus = 'BREAK';

/**
 * The status a save sets, decided at the moment of the save. Set only when the agent is still in
 * {@link STATUS_BEFORE_POST_DISPOSITION} (owner decision 2026-12-26).
 */
export function postDispositionStatus(readyForCalls: boolean): AgentStatus {
  return readyForCalls ? POST_DISPOSITION_STATUS_READY : POST_DISPOSITION_STATUS_NOT_READY;
}

/**
 * The only status a save changes. OFFLINE (e.g. presence lost after the app was killed), a status
 * the agent picked meanwhile and BUSY (a call in the web app) stay as they are, like the web
 * `statusEpisode` guard that never overrides the agent's own choice.
 */
export const STATUS_BEFORE_POST_DISPOSITION: AgentStatus = 'AFTER_CONTACT';

/**
 * A hangup or AFTER_CONTACT event may reach the app before the backend lists the contact in ACW,
 * so the list is read this long after the last such event (several events cost one read).
 */
export const EVENT_REFRESH_DELAY_MS = 1_500;

/** A code of the form: the label is null for the system fallback list (the screen translates). */
export interface DispositionChoice {
  code: string;
  label: string | null;
  tone: DispositionTone;
}

export type ChoicesState =
  | { status: 'idle' }
  | { status: 'loading' }
  /** `fallback`: the contact's list could not be loaded, these are the system codes. */
  | { status: 'ready'; choices: readonly DispositionChoice[]; fallback: boolean };

export interface CallbackDraft {
  enabled: boolean;
  phone: string;
  /** Epoch ms of the planned call (device wall-clock time, sent in UTC). */
  at: number;
}

/** Why the last save stopped. The form, the note and the callback stay as typed. */
export type SaveError =
  /** BE-374: the customer was anonymised; notes are refused, a save without them works. */
  | { kind: 'anonymized' }
  /** 409 and the contact is still waiting for this agent: changed meanwhile, save again. */
  | { kind: 'conflict' }
  /** The contact no longer waits for a disposition (saved elsewhere, closed, another agent). */
  | { kind: 'gone' }
  /** The server refused the callback time (422 `@Future`): it passed while the form was open. */
  | { kind: 'callbackPast' }
  | { kind: 'callbackForbidden' }
  | {
      kind: 'failed';
      /**
       * `callbackCheck`: the existing callbacks could not be read, nothing was sent.
       * `callbackUnknown`: the POST ended without a clear answer (network, timeout, 5xx), so the
       * callback may exist; the retry reads the existing callbacks before any new POST.
       */
      step: 'callbackCheck' | 'callback' | 'callbackUnknown' | 'disposition';
      message: ErrorMessage;
    };

export interface AcwEntry {
  acw: PendingAcw;
  code: string | null;
  notes: string;
  callback: CallbackDraft;
  /** Created on the server by an earlier attempt of this save: never sent twice. */
  scheduled: ScheduledCallback | null;
  choices: ChoicesState;
  saving: boolean;
  /** Field problems show only after the agent tried to save. */
  submitAttempted: boolean;
  error: SaveError | null;
  /**
   * The server no longer lists it while the agent had typed something: kept so the note is not
   * lost without a word; the agent dismisses it.
   */
  gone: boolean;
}

/** What the success view shows; no customer data (it stays until the session ends). */
export interface SavedAcw {
  callbackAt: number | null;
  /**
   * The callback was already scheduled from this contact before (in web, before a restart) and
   * differs from the draft: the time and number typed now were not used (N-B).
   */
  callbackEarlier: boolean;
  /**
   * Status after the save: being decided or set, set to {@link SavedAcw.targetStatus}, left as it
   * was (not {@link STATUS_BEFORE_POST_DISPOSITION}), or the change failed.
   */
  status: 'changing' | 'set' | 'unchanged' | 'failed';
  /** What the save sets ({@link postDispositionStatus}, decided right before the change). */
  targetStatus: AgentStatus;
  /** The agent's status once decided (null while unknown). */
  agentStatus: AgentStatus | null;
}

export interface AcwSnapshot {
  /** Waiting contacts in the backend's order, then the ones that went away with typed text. */
  entries: readonly AcwEntry[];
  /** Saved in this session, by contact id (the form's success view). */
  saved: Readonly<Record<string, SavedAcw>>;
  /** The list was read at least once in this session. */
  loaded: boolean;
  /** The list was never read in this session and the last read failed (shown with a retry). */
  loadFailed: boolean;
}

const EMPTY: AcwSnapshot = { entries: [], saved: {}, loaded: false, loadFailed: false };

/** The part of the agent status store a save needs (`AgentStatusStore`). */
export interface AgentStatusPort {
  getSnapshot(): {
    status: AgentStatus | null;
    loading: boolean;
    changing: AgentStatus | null;
    changeFailed: boolean;
  };
  subscribe(listener: () => void): () => void;
  /** Ignored while another change runs or when the status is the current one. */
  change(status: AgentStatus): Promise<void>;
}

export interface AcwStoreOptions {
  /** The signed-in HTTP client (read at call time: tests swap the session). */
  http: () => HttpClient;
  session: { getState(): SessionState; subscribe(listener: () => void): () => void };
  realtime: {
    onConnect(listener: () => void): () => void;
    onEvent(listener: (event: WsEvent) => void): () => void;
  };
  appState: AppStateSource;
  /** The agent's status: read and changed after a save. */
  agentStatus: AgentStatusPort;
  /**
   * This phone takes the calls now (MOB-010: MOBILE channel + Voice registered): a save then sets
   * AVAILABLE instead of BREAK. Default: never.
   */
  readyForCalls?: () => boolean;
  now?: () => number;
}

/**
 * After-contact work of the signed-in agent (MOB-009), the mobile port of the web disposition
 * panel, `DispositionSaveService` and the ACW part of `AgentRecoveryService`.
 *
 * Pending ACW comes from `GET /api/agent/me/active-contacts` (phase WRAP_UP): read when the
 * session starts (also after the app was killed and started again), on every (re)connect of the
 * live link, on return to the foreground, and shortly after a `CALL_HANGUP` or an
 * `AFTER_CONTACT` status event of this agent (the topic the app already subscribes to; no new
 * destination).
 *
 * The form state (code, note, callback) lives here, not in the screen, so leaving the screen or a
 * failed save never loses it; the save itself also outlives the screen. Everything is memory only
 * (R36-05): `clear()` runs at every session end (`sessionCleanup`), and a new user starts empty.
 * Nothing here is logged.
 */
export class AcwStore {
  private snapshot: AcwSnapshot = EMPTY;
  private readonly listeners = new Set<() => void>();
  private readonly options: AcwStoreOptions;
  private readonly now: () => number;
  private unsubscribers: (() => void)[] = [];
  private started = false;
  private userId: string | null = null;
  /** Moves with every clear / user change: answers of an older session are dropped. */
  private generation = 0;
  private refreshInFlight = false;
  private refreshAgain = false;
  private eventTimer: ReturnType<typeof setTimeout> | null = null;
  private readonly choiceRequests = new Map<string, AbortController>();
  private refreshRequest: AbortController | null = null;
  /** Reads made by a save (existing callbacks, verification): aborted by `clear()`. */
  private readonly saveRequests = new Set<AbortController>();
  /** Saves waiting for a status change in flight: released by `clear()`. */
  private readonly statusWaits = new Set<() => void>();
  /** Saved here: a list read that started before the save must not bring them back. */
  private readonly savedIds = new Set<string>();
  private foreground = true;

  constructor(options: AcwStoreOptions) {
    this.options = options;
    this.now = options.now ?? Date.now;
  }

  getSnapshot = (): AcwSnapshot => this.snapshot;

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };

  entry(contactId: string): AcwEntry | null {
    return this.snapshot.entries.find((e) => e.acw.contactId === contactId) ?? null;
  }

  start(): void {
    if (this.started) return;
    this.started = true;
    this.foreground = this.options.appState.current() !== 'background';
    this.unsubscribers = [
      this.options.session.subscribe(() => this.evaluate()),
      this.options.realtime.onConnect(() => this.refresh()),
      this.options.realtime.onEvent((event) => this.applyEvent(event)),
      this.options.appState.subscribe((state) => {
        const wasForeground = this.foreground;
        this.foreground = state !== 'background';
        if (this.foreground && !wasForeground) this.refresh();
      }),
    ];
    this.evaluate();
  }

  stop(): void {
    if (!this.started) return;
    this.started = false;
    for (const unsubscribe of this.unsubscribers) unsubscribe();
    this.unsubscribers = [];
    this.clear();
  }

  /** Drops every contact, draft and request (session end): nothing of the last agent stays. */
  clear(): void {
    this.generation++;
    this.userId = null;
    this.refreshInFlight = false;
    this.refreshAgain = false;
    this.refreshRequest?.abort();
    this.refreshRequest = null;
    for (const request of this.choiceRequests.values()) request.abort();
    this.choiceRequests.clear();
    for (const request of this.saveRequests) request.abort();
    this.saveRequests.clear();
    for (const release of [...this.statusWaits]) release();
    this.statusWaits.clear();
    this.savedIds.clear();
    if (this.eventTimer !== null) clearTimeout(this.eventTimer);
    this.eventTimer = null;
    this.set(EMPTY);
  }

  /** Reads the pending list again (also "try again"). Runs once more if one is in flight. */
  refresh(): void {
    if (this.userId === null) return;
    if (this.refreshInFlight) {
      this.refreshAgain = true;
      return;
    }
    this.refreshInFlight = true;
    // A retry after a failed first read shows as loading again.
    if (this.snapshot.loadFailed) this.set({ ...this.snapshot, loadFailed: false });
    const generation = this.generation;
    const controller = new AbortController();
    this.refreshRequest = controller;
    getPendingAcw(this.options.http(), controller.signal).then(
      (list) => {
        if (generation !== this.generation) return;
        this.finishRefresh();
        this.applyList(list);
      },
      (error: unknown) => {
        if (generation !== this.generation) return;
        // What is on screen stays and every trigger reads again; only a first read that failed
        // is shown (with a retry), so a cold start without network does not look like "no ACW".
        if (!this.snapshot.loaded && !isSilent(error)) {
          this.set({ ...this.snapshot, loadFailed: true });
        }
        this.finishRefresh();
      },
    );
  }

  // --- Form ------------------------------------------------------------------------------------

  /** Loads the codes of the contact once (again after a fallback list). */
  ensureChoices(contactId: string): void {
    const entry = this.entry(contactId);
    if (!entry || entry.gone || this.choiceRequests.has(contactId)) return;
    const { choices } = entry;
    if (choices.status === 'ready' && !choices.fallback) return;
    if (choices.status === 'idle') this.update(contactId, { choices: { status: 'loading' } });
    const generation = this.generation;
    const controller = new AbortController();
    this.choiceRequests.set(contactId, controller);
    getAvailableDispositions(this.options.http(), contactId, controller.signal).then(
      (options) => {
        if (generation !== this.generation) return;
        this.choiceRequests.delete(contactId);
        this.applyChoices(contactId, options, false);
      },
      (error: unknown) => {
        if (generation !== this.generation) return;
        this.choiceRequests.delete(contactId);
        if (isSilent(error)) return;
        // Web parity: the system codes, with a notice; not kept, the next mount asks again.
        const current = this.entry(contactId)?.choices;
        if (current?.status === 'ready') return;
        this.applyChoices(
          contactId,
          FALLBACK_CODES.map((c) => ({ code: c.code, label: null, tone: c.tone })),
          true,
        );
      },
    );
  }

  setCode(contactId: string, code: string): void {
    this.updateIdle(contactId, (e) => ({
      code,
      error: e.error?.kind === 'conflict' ? null : e.error,
    }));
  }

  setNotes(contactId: string, notes: string): void {
    const value = clipNotes(notes);
    this.updateIdle(contactId, (e) => ({
      notes: value,
      // A blank note is accepted for an anonymised customer: the refusal no longer applies.
      error: e.error?.kind === 'anonymized' && value.trim() === '' ? null : e.error,
    }));
  }

  /** Offered with the anonymisation notice: drops the note so the disposition can be saved. */
  clearNotes(contactId: string): void {
    this.updateIdle(contactId, (e) => ({
      notes: '',
      error: e.error?.kind === 'anonymized' ? null : e.error,
    }));
  }

  setCallbackEnabled(contactId: string, enabled: boolean): void {
    this.updateIdle(contactId, (e) => {
      if (e.scheduled) return {};
      const callback: CallbackDraft = enabled
        ? {
            enabled: true,
            phone: e.callback.phone || callbackPhoneOf(e.acw.customerIdentifier),
            // A time proposed earlier and still valid is kept; otherwise a fresh proposal.
            at:
              e.callback.at >= this.now() + MIN_CALLBACK_LEAD_MS
                ? e.callback.at
                : defaultCallbackTime(this.now()),
          }
        : { ...e.callback, enabled: false };
      return { callback, error: isCallbackError(e.error) ? null : e.error };
    });
  }

  setCallbackPhone(contactId: string, phone: string): void {
    this.updateIdle(contactId, (e) =>
      e.scheduled ? {} : { callback: { ...e.callback, phone: phone.slice(0, 32) } },
    );
  }

  setCallbackTime(contactId: string, at: number): void {
    this.changeCallbackTime(contactId, () => at);
  }

  /** The day picked in the date dialog, at the draft's time of day as it is now (N2). */
  setCallbackDay(contactId: string, day: Date): void {
    this.changeCallbackTime(contactId, (at) => withDay(at, day));
  }

  /** The time picked in the time dialog, on the draft's day as it is now (N2). */
  setCallbackTimeOfDay(contactId: string, time: Date): void {
    this.changeCallbackTime(contactId, (at) => withTime(at, time));
  }

  /** Forgets a contact that went away (after the agent read what was not saved). */
  dismiss(contactId: string): void {
    const entry = this.entry(contactId);
    if (!entry || !entry.gone) return;
    this.set({
      ...this.snapshot,
      entries: this.snapshot.entries.filter((e) => e.acw.contactId !== contactId),
    });
  }

  /** Closes the success view of a saved contact. */
  forgetSaved(contactId: string): void {
    if (!(contactId in this.snapshot.saved)) return;
    const saved = { ...this.snapshot.saved };
    delete saved[contactId];
    this.set({ ...this.snapshot, saved });
  }

  /**
   * Saves the disposition: first the callback (when planned and not created yet), then
   * `PATCH .../disposition`, then the status {@link postDispositionStatus}. Any failure keeps
   * the form as it is, so the agent can retry; a callback created before a failed PATCH is not
   * sent again.
   */
  async save(contactId: string): Promise<void> {
    const entry = this.entry(contactId);
    if (!entry || entry.saving || entry.gone || this.userId === null) return;
    this.update(contactId, { submitAttempted: true });
    if (hasFieldProblems(entry, this.now())) {
      this.update(contactId, { error: null });
      return;
    }
    const generation = this.generation;
    const client = this.options.http();
    this.update(contactId, { saving: true, error: null });

    let scheduled = entry.scheduled;
    if (entry.callback.enabled && scheduled === null) {
      // S1 (owner decision 2026-12-26): the POST is not idempotent, so before EVERY POST (first
      // attempt, retries, after a restart) the callbacks of this contact are read. One exists:
      // it is the one, straight to the disposition. The read fails: nothing is sent blindly.
      const check = this.track();
      try {
        scheduled = await findScheduledCallback(client, contactId, check.signal);
      } catch (error) {
        if (generation !== this.generation) return;
        await this.failSave(contactId, generation, isSilent(error) ? null : checkError(error));
        return;
      } finally {
        this.saveRequests.delete(check);
      }
      if (generation !== this.generation) return;
      if (scheduled === null) {
        try {
          scheduled = await scheduleCallback(client, contactId, {
            phone: entry.callback.phone.trim(),
            scheduledAt: new Date(entry.callback.at).toISOString(),
          });
        } catch (error) {
          if (generation !== this.generation) return;
          await this.failSave(contactId, generation, isSilent(error) ? null : callbackError(error));
          return;
        }
        if (generation !== this.generation) return;
      }
      this.update(contactId, { scheduled });
    }

    try {
      await setDisposition(client, contactId, {
        dispositionCode: entry.code ?? '',
        notes: entry.notes,
      });
    } catch (error) {
      if (generation !== this.generation) return;
      await this.failSave(contactId, generation, isSilent(error) ? null : dispositionError(error));
      return;
    }
    if (generation !== this.generation) return;

    this.savedIds.add(contactId);
    // A first guess for the "changing" view; decided again right before the change (S3).
    const target = this.postDispositionStatus();
    this.set({
      ...this.snapshot,
      entries: this.snapshot.entries.filter((e) => e.acw.contactId !== contactId),
      saved: {
        ...this.snapshot.saved,
        [contactId]: {
          callbackAt: scheduled?.scheduledAt ?? null,
          callbackEarlier: scheduled !== null && !matchesDraft(scheduled, entry.callback),
          status: 'changing',
          targetStatus: target,
          agentStatus: null,
        },
      },
    });
    const outcome = await this.statusAfterSave(generation);
    if (outcome === null || generation !== this.generation) return;
    const saved = this.snapshot.saved[contactId];
    if (!saved) return;
    this.set({
      ...this.snapshot,
      saved: { ...this.snapshot.saved, [contactId]: { ...saved, ...outcome } },
    });
  }

  // ---------------------------------------------------------------------------------------------

  /** The status a save would set now (the form's note says it before the save). */
  postDispositionStatus(): AgentStatus {
    return postDispositionStatus(this.options.readyForCalls?.() ?? false);
  }

  /**
   * The post-disposition status only from {@link STATUS_BEFORE_POST_DISPOSITION} (S2, owner
   * decision 2026-12-26). A change in flight (e.g. the AFTER_CONTACT of the call that just ended,
   * or the agent's own pick) is waited for first, as web `returnToAvailable` does, because
   * `change()` ignores a call while another runs. The target (AVAILABLE or BREAK) is decided after
   * that wait, right before the change: the phone may have stopped taking calls meanwhile (MOB-010
   * S3). Null: the session ended meanwhile.
   */
  private async statusAfterSave(
    generation: number,
  ): Promise<Pick<SavedAcw, 'status' | 'agentStatus' | 'targetStatus'> | null> {
    const port = this.options.agentStatus;
    if (!(await this.statusSettled(generation))) return null;
    const target = this.postDispositionStatus();
    const before = port.getSnapshot().status;
    if (before !== STATUS_BEFORE_POST_DISPOSITION) {
      return { status: 'unchanged', agentStatus: before, targetStatus: target };
    }
    try {
      await port.change(target);
    } catch {
      // `change()` reports its own failures in the snapshot; nothing else to do.
    }
    if (generation !== this.generation) return null;
    const after = port.getSnapshot();
    if (after.status === target) {
      return { status: 'set', agentStatus: after.status, targetStatus: target };
    }
    return {
      status: after.changeFailed ? 'failed' : 'unchanged',
      agentStatus: after.status,
      targetStatus: target,
    };
  }

  /** Resolves once no status change or first status read runs; false when cleared meanwhile. */
  private statusSettled(generation: number): Promise<boolean> {
    const port = this.options.agentStatus;
    const busy = () => {
      const snapshot = port.getSnapshot();
      return snapshot.changing !== null || (snapshot.status === null && snapshot.loading);
    };
    if (!busy()) return Promise.resolve(true);
    return new Promise((resolve) => {
      let unsubscribe = () => {};
      const finish = (settled: boolean) => {
        unsubscribe();
        this.statusWaits.delete(release);
        resolve(settled && generation === this.generation);
      };
      const release = () => finish(false);
      this.statusWaits.add(release);
      unsubscribe = port.subscribe(() => {
        if (!busy()) finish(true);
      });
    });
  }

  private changeCallbackTime(contactId: string, next: (at: number) => number): void {
    this.updateIdle(contactId, (e) =>
      e.scheduled
        ? {}
        : {
            callback: { ...e.callback, at: next(e.callback.at) },
            error: e.error?.kind === 'callbackPast' ? null : e.error,
          },
    );
  }

  private track(): AbortController {
    const controller = new AbortController();
    this.saveRequests.add(controller);
    return controller;
  }

  /**
   * A 409 that is not the GDPR one, or a 404: like the web `ContactConflictService`, asks the
   * server whether the contact still waits for this agent. Still listed: changed meanwhile, the
   * agent saves again. Not listed: it is gone. Not verifiable: treated as the retryable conflict.
   * `null`: nothing to show (the session ended or is ending); only the lock is released.
   */
  private async failSave(
    contactId: string,
    generation: number,
    error: SaveError | 'verify' | null,
  ): Promise<void> {
    if (error === null) {
      this.update(contactId, { saving: false });
      return;
    }
    let result: SaveError = error === 'verify' ? { kind: 'conflict' } : error;
    if (error === 'verify') {
      const verify = this.track();
      try {
        const list = await getPendingAcw(this.options.http(), verify.signal);
        if (!list.some((acw) => acw.contactId === contactId)) result = { kind: 'gone' };
      } catch {
        // Not verifiable: the retryable conflict stands.
      } finally {
        this.saveRequests.delete(verify);
      }
      if (generation !== this.generation) return;
    }
    this.update(contactId, { saving: false, error: result, gone: result.kind === 'gone' });
  }

  private finishRefresh(): void {
    this.refreshInFlight = false;
    this.refreshRequest = null;
    if (this.refreshAgain) {
      this.refreshAgain = false;
      this.refresh();
    }
  }

  private applyList(list: readonly PendingAcw[]): void {
    const listed = list.filter((acw) => !this.savedIds.has(acw.contactId));
    const ids = new Set(listed.map((acw) => acw.contactId));
    const current = new Map(this.snapshot.entries.map((e) => [e.acw.contactId, e]));
    const entries: AcwEntry[] = listed.map((acw) => {
      const existing = current.get(acw.contactId);
      return existing
        ? {
            ...existing,
            acw,
            gone: false,
            error: existing.error?.kind === 'gone' ? null : existing.error,
          }
        : newEntry(acw, this.now());
    });
    for (const entry of this.snapshot.entries) {
      if (ids.has(entry.acw.contactId)) continue;
      // Being saved right now: the save decides. Typed text or a created callback: kept as gone.
      if (entry.saving) entries.push(entry);
      else if (entry.gone || hasTypedWork(entry)) entries.push({ ...entry, gone: true });
    }
    this.set({ ...this.snapshot, entries, loaded: true, loadFailed: false });
  }

  private applyChoices(
    contactId: string,
    options: readonly DispositionChoice[],
    fallback: boolean,
  ) {
    this.updateWith(contactId, (e) => ({
      choices: { status: 'ready', choices: options, fallback },
      // A drafted code this list does not offer must not be sent (web parity).
      code: e.code !== null && options.some((o) => o.code === e.code) ? e.code : null,
    }));
  }

  private applyEvent(event: WsEvent): void {
    if (this.userId === null) return;
    if (event.eventType === 'CALL_HANGUP') {
      const payload = event.payload as Partial<CallHangupPayload> | null;
      const agentId = payload?.agentId ?? null;
      if (agentId === null || agentId === this.userId) this.scheduleEventRefresh();
    } else if (event.eventType === 'AGENT_STATUS_CHANGED') {
      const payload = event.payload as Partial<AgentStatusChangedPayload> | null;
      if (payload?.agentId === this.userId && payload.status === 'AFTER_CONTACT') {
        this.scheduleEventRefresh();
      }
    }
  }

  private scheduleEventRefresh(): void {
    if (this.eventTimer !== null) clearTimeout(this.eventTimer);
    this.eventTimer = setTimeout(() => {
      this.eventTimer = null;
      this.refresh();
    }, EVENT_REFRESH_DELAY_MS);
  }

  private evaluate(): void {
    const state = this.options.session.getState();
    const userId = state.kind === 'signedIn' ? state.user.userId : null;
    if (userId === this.userId) return;
    this.clear();
    if (userId === null) return;
    this.userId = userId;
    this.refresh();
  }

  /** Changes a contact's entry unless a save is running (the form is locked meanwhile). */
  private updateIdle(contactId: string, change: (entry: AcwEntry) => Partial<AcwEntry>): void {
    const entry = this.entry(contactId);
    if (!entry || entry.saving || entry.gone) return;
    this.updateWith(contactId, change);
  }

  private update(contactId: string, change: Partial<AcwEntry>): void {
    this.updateWith(contactId, () => change);
  }

  private updateWith(contactId: string, change: (entry: AcwEntry) => Partial<AcwEntry>): void {
    let changed = false;
    const entries = this.snapshot.entries.map((entry) => {
      if (entry.acw.contactId !== contactId) return entry;
      changed = true;
      return { ...entry, ...change(entry) };
    });
    if (changed) this.set({ ...this.snapshot, entries });
  }

  private set(next: AcwSnapshot): void {
    this.snapshot = next;
    for (const listener of [...this.listeners]) listener();
  }
}

function newEntry(acw: PendingAcw, now: number): AcwEntry {
  return {
    acw,
    code: null,
    notes: '',
    callback: { enabled: false, phone: '', at: defaultCallbackTime(now) },
    scheduled: null,
    choices: { status: 'idle' },
    saving: false,
    submitAttempted: false,
    error: null,
    gone: false,
  };
}

/**
 * The callback is the one of this draft (created by this save, or by an earlier attempt whose
 * answer was lost): same time and number. The draft is locked once a callback is known.
 */
function matchesDraft(scheduled: ScheduledCallback, draft: CallbackDraft): boolean {
  return (
    scheduled.scheduledAt === draft.at &&
    (scheduled.phone === null || scheduled.phone === draft.phone.trim())
  );
}

/** Something the agent would lose if the contact vanished without a word. */
function hasTypedWork(entry: AcwEntry): boolean {
  return entry.notes.trim() !== '' || entry.scheduled !== null;
}

/** Problems of the fields as the form shows them (after a save attempt). */
export interface FieldProblems {
  code: 'codeRequired' | null;
  phone: 'phoneRequired' | 'phoneInvalid' | null;
  time: 'timePast' | null;
}

export function fieldProblems(entry: AcwEntry, now: number): FieldProblems {
  const callback =
    entry.callback.enabled && entry.scheduled === null
      ? validateCallback(entry.callback.phone, entry.callback.at, now)
      : { phone: null, time: null };
  return {
    code: entry.code === null ? 'codeRequired' : null,
    phone: callback.phone,
    time: callback.time ?? (entry.error?.kind === 'callbackPast' ? 'timePast' : null),
  };
}

function hasFieldProblems(entry: AcwEntry, now: number): boolean {
  const problems = fieldProblems({ ...entry, error: null }, now);
  return problems.code !== null || problems.phone !== null || problems.time !== null;
}

function isCallbackError(error: SaveError | null): boolean {
  return (
    error?.kind === 'callbackPast' ||
    error?.kind === 'callbackForbidden' ||
    (error?.kind === 'failed' && error.step !== 'disposition')
  );
}

/** The existing callbacks could not be read: nothing was sent (404: is the contact still here?). */
function checkError(error: unknown): SaveError | 'verify' {
  if (error instanceof HttpError && error.status === 404) return 'verify';
  return { kind: 'failed', step: 'callbackCheck', message: describeApiError(error) };
}

/**
 * A refused POST (4xx but 408) created nothing. Anything else (network, timeout, 5xx, a 201 that
 * cannot be read) may have created the callback: said so, and the retry checks before posting again.
 */
function callbackError(error: unknown): SaveError | 'verify' {
  if (error instanceof HttpError && error.status < 500 && error.status !== 408) {
    if (error.status === 422 && error.problem?.errors?.scheduledAt !== undefined) {
      return { kind: 'callbackPast' };
    }
    if (error.status === 403) return { kind: 'callbackForbidden' };
    if (error.status === 404) return 'verify';
    return { kind: 'failed', step: 'callback', message: describeApiError(error) };
  }
  return { kind: 'failed', step: 'callbackUnknown', message: describeApiError(error) };
}

function dispositionError(error: unknown): SaveError | 'verify' {
  if (isContactAnonymized(error)) return { kind: 'anonymized' };
  if (error instanceof HttpError && (error.status === 409 || error.status === 404)) return 'verify';
  return { kind: 'failed', step: 'disposition', message: describeApiError(error) };
}

/** Aborted, or the session ended / is not there: the session screens already took over. */
function isSilent(error: unknown): boolean {
  return (
    error instanceof RequestAbortedError ||
    error instanceof SessionEndedError ||
    error instanceof NoSessionError ||
    error instanceof IncompleteSessionError
  );
}

/**
 * The note cut to the web limit without splitting an emoji: a pasted text cut in the middle of a
 * surrogate pair would end in a broken character.
 */
function clipNotes(notes: string): string {
  if (notes.length <= MAX_NOTES_LENGTH) return notes;
  const cut = notes.slice(0, MAX_NOTES_LENGTH);
  const last = cut.charCodeAt(cut.length - 1);
  return last >= 0xd800 && last <= 0xdbff ? cut.slice(0, -1) : cut;
}
