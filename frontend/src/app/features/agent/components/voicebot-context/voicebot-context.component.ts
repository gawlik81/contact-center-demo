import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  input,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed, toObservable, toSignal } from '@angular/core/rxjs-interop';
import { TranslocoModule } from '@jsverse/transloco';
import {
  Observable,
  catchError,
  combineLatest,
  defer,
  filter,
  forkJoin,
  map,
  merge,
  of,
  startWith,
  switchMap,
  timeout,
  timer,
} from 'rxjs';
import { HandoverDataResponse } from '../../../../core/models/contact.model';
import { WebSocketService } from '../../../../core/services/websocket.service';
import { ContactAssignedPayload } from '../../models/ws-event.model';
import { ContactService } from '../../services/contact.service';
import { SoftphoneService } from '../../services/softphone.service';
import {
  HandoverContext,
  VoicebotContext,
  toHandoverContext,
  toVoicebotContext,
} from './voicebot-context.model';

/** The loading row appears only for a slow request: most calls never had a bot. */
export const LOADING_DELAY_MS = 400;
export const REQUEST_TIMEOUT_MS = 10_000;
/** A live region inserted together with its text is often not spoken: fill it a moment later. */
export const ANNOUNCE_DELAY_MS = 100;

type LoadState = { contactId: string | null } & (
  | { status: 'idle' }
  | { status: 'loading' }
  | { status: 'error'; retrying: boolean }
  /** `incomplete`: one of the two sources failed, what the other one gave is shown. */
  | { status: 'ready'; context: HandoverContext | null; incomplete: boolean; retrying: boolean }
);

interface SourceResult<T> {
  value: T | null;
  /** Transient failure: the last value of the source still stands. */
  failed: boolean;
}

/** Last value of each source for one contact. In memory only (personal data). */
interface SourceValues {
  contactId: string;
  bot: VoicebotContext | null;
  data: HandoverDataResponse | null;
}

/**
 * Data from the IVR and the bot for a handed-over phone contact: the VOICEBOT stage of the contact
 * (FE-190) merged with the stored handover data (FE-198). Takes no space unless there is something
 * to show, a slow request or a failed one.
 */
@Component({
  selector: 'app-voicebot-context',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule],
  templateUrl: './voicebot-context.component.html',
  styleUrl: './voicebot-context.component.scss',
  host: { '[class.voicebot-context--empty]': '!visible()' },
})
export class VoicebotContextComponent {
  /** Contact UUID; null = nothing to fetch. */
  readonly contactId = input.required<string | null>();

  private readonly contactService = inject(ContactService);
  private readonly ws = inject(WebSocketService);
  private readonly softphone = inject(SoftphoneService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private readonly body = viewChild<ElementRef<HTMLElement>>('body');

  private readonly reloads = signal(0);
  private readonly state = signal<LoadState>({ contactId: null, status: 'idle' });

  private last: SourceValues | null = null;

  /** State of the CURRENT contact only: a previous contact's data is never rendered. */
  protected readonly view = computed<LoadState>(() => {
    const state = this.state();
    const contactId = this.contactId();
    return state.contactId === contactId ? state : { contactId, status: 'idle' };
  });

  protected readonly visible = computed(() => {
    const view = this.view();
    return view.status === 'ready' ? view.context !== null : view.status !== 'idle';
  });

  /** True a moment after some data turned out to be missing; drives the live region. */
  protected readonly announcePartial = toSignal(
    toObservable(
      computed(() => {
        const view = this.view();
        return view.status === 'ready' && view.incomplete && !view.retrying;
      }),
    ).pipe(
      switchMap((missing) =>
        missing
          ? timer(ANNOUNCE_DELAY_MS).pipe(
              map(() => true),
              startWith(false),
            )
          : of(false),
      ),
    ),
    { initialValue: false },
  );

  constructor() {
    // switchMap cancels the request of the previous contact, so a late response cannot land.
    combineLatest([toObservable(this.contactId), toObservable(this.reloads)])
      .pipe(
        switchMap(([contactId]) => this.load(contactId)),
        takeUntilDestroyed(),
      )
      .subscribe((state) => this.apply(state));

    // A ringing card can be open before the contact is the agent's (403): ask again once it is
    // assigned, or once the call is answered (that assignment has no event of its own).
    merge(
      this.ws.events$.pipe(
        filter((event) => event.eventType === 'CONTACT_ASSIGNED'),
        map((event) => (event.payload as ContactAssignedPayload).contactId),
      ),
      this.softphone.answered$,
    )
      .pipe(
        filter((contactId) => contactId === this.contactId()),
        takeUntilDestroyed(),
      )
      .subscribe(() => this.reloads.update((n) => n + 1));
  }

  protected retry(): void {
    const view = this.view();
    const failed = view.status === 'error' || (view.status === 'ready' && view.incomplete);
    if (!failed || view.retrying) return;
    this.state.set({ ...view, retrying: true });
    this.reloads.update((n) => n + 1);
  }

  private load(contactId: string | null): Observable<LoadState> {
    if (!contactId) return of({ contactId, status: 'idle' });

    const request$ = forkJoin({
      bot: source(() =>
        this.contactService
          .getContactEvents(contactId, { silent: true })
          .pipe(map(toVoicebotContext)),
      ),
      data: source(() => this.contactService.getHandoverData(contactId)),
    }).pipe(
      map(({ bot, data }): LoadState => {
        const last = this.last?.contactId === contactId ? this.last : null;
        const values: SourceValues = {
          contactId,
          bot: bot.failed ? (last?.bot ?? null) : bot.value,
          data: data.failed ? (last?.data ?? null) : data.value,
        };
        this.last = values;
        const context = toHandoverContext(values.bot, values.data);
        const incomplete = bot.failed || data.failed;
        return !context && incomplete
          ? { contactId, status: 'error', retrying: false }
          : { contactId, status: 'ready', context, incomplete, retrying: false };
      }),
    );

    const current = this.state();
    // Retry or refresh: what is on screen (and a focused button) stays until the answer arrives.
    if (
      current.contactId === contactId &&
      (current.status === 'error' || current.status === 'ready')
    ) {
      return request$;
    }
    return request$.pipe(
      startWith<LoadState>({ contactId, status: 'idle' }),
      switchMap((state) =>
        state.status === 'idle'
          ? timer(LOADING_DELAY_MS).pipe(
              map((): LoadState => ({ contactId, status: 'loading' })),
              startWith(state),
            )
          : of(state),
      ),
    );
  }

  private apply(next: LoadState): void {
    const previous = this.state();
    const element = this.host.nativeElement;
    const retried =
      (previous.status === 'error' || previous.status === 'ready') && previous.retrying;
    const hadFocus = retried && element.contains(document.activeElement);
    this.state.set(next);
    // If the focused retry button is gone, hand its focus to the content that replaced it.
    if (hadFocus) {
      afterNextRender(
        () => {
          if (!element.contains(document.activeElement)) this.body()?.nativeElement.focus();
        },
        { injector: this.injector },
      );
    }
  }
}

/** One of the two sources: an error of one never takes the other down. */
function source<T>(request: () => Observable<T>): Observable<SourceResult<T>> {
  return defer(request).pipe(
    timeout(REQUEST_TIMEOUT_MS),
    map((value): SourceResult<T> => ({ value, failed: false })),
    catchError((error: unknown) =>
      of<SourceResult<T>>({ value: null, failed: !isPermanent(error) }),
    ),
  );
}

/** 4xx (not this agent's contact, unknown contact): retrying cannot help, show nothing. */
function isPermanent(error: unknown): boolean {
  return (
    error instanceof HttpErrorResponse &&
    error.status >= 400 &&
    error.status < 500 &&
    error.status !== 408 &&
    error.status !== 429
  );
}
