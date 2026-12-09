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
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { TranslocoModule } from '@jsverse/transloco';
import {
  Observable,
  catchError,
  combineLatest,
  defer,
  map,
  of,
  startWith,
  switchMap,
  timeout,
  timer,
} from 'rxjs';
import { ContactService } from '../../services/contact.service';
import { VoicebotContext, toVoicebotContext } from './voicebot-context.model';

/** The loading row appears only for a slow request: most calls never had a bot. */
export const LOADING_DELAY_MS = 400;
export const REQUEST_TIMEOUT_MS = 10_000;

type LoadState = { contactId: string | null } & (
  | { status: 'idle' }
  | { status: 'loading' }
  | { status: 'error'; retrying: boolean }
  | { status: 'ready'; context: VoicebotContext | null }
);

/**
 * "Context from the bot" for a phone contact handed over by the ElevenLabs voicebot (FE-190).
 * Takes no space unless there is context, a slow request or a failed one.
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
  private readonly injector = inject(Injector);
  private readonly body = viewChild<ElementRef<HTMLElement>>('body');

  private readonly reloads = signal(0);
  private readonly state = signal<LoadState>({ contactId: null, status: 'idle' });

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

  constructor() {
    // switchMap cancels the request of the previous contact, so a late response cannot land.
    combineLatest([toObservable(this.contactId), toObservable(this.reloads)])
      .pipe(
        switchMap(([contactId]) => this.load(contactId)),
        takeUntilDestroyed(),
      )
      .subscribe((state) => this.apply(state));
  }

  protected retry(): void {
    const view = this.view();
    if (view.status !== 'error' || view.retrying) return;
    this.reloads.update((n) => n + 1);
  }

  private load(contactId: string | null): Observable<LoadState> {
    if (!contactId) return of({ contactId, status: 'idle' });

    const request$ = defer(() =>
      this.contactService.getContactEvents(contactId, { silent: true }),
    ).pipe(
      timeout(REQUEST_TIMEOUT_MS),
      map(
        (events): LoadState => ({ contactId, status: 'ready', context: toVoicebotContext(events) }),
      ),
      catchError((error: unknown) =>
        of<LoadState>(
          isPermanent(error)
            ? { contactId, status: 'ready', context: null }
            : { contactId, status: 'error', retrying: false },
        ),
      ),
    );

    const current = this.state();
    // Retry: the error row (and the focused button) stays until the answer arrives.
    if (current.contactId === contactId && current.status === 'error') {
      return request$.pipe(startWith<LoadState>({ contactId, status: 'error', retrying: true }));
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
    const retried = previous.status === 'error' && previous.retrying && next.status === 'ready';
    const hadFocus = retried && document.activeElement?.closest('app-voicebot-context') !== null;
    this.state.set(next);
    // The retry button is gone: hand its focus to the content that replaced it.
    if (hadFocus) {
      afterNextRender(() => this.body()?.nativeElement.focus(), { injector: this.injector });
    }
  }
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
