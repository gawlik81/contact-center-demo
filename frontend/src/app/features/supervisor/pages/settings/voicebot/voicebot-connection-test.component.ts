import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnChanges,
  SimpleChanges,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { TranslocoModule } from '@jsverse/transloco';
import { finalize, timeout } from 'rxjs';
import {
  VoicebotConfigService,
  VoicebotTestRequest,
  VoicebotTestResult,
  classifyVoicebotError,
} from '../../../services/voicebot-config.service';

/** Longer than the server's own provider timeouts, so it only catches a dead connection. */
const TEST_TIMEOUT_MS = 30_000;

const ERROR_CODES = new Set([
  'UNAUTHORIZED',
  'AGENT_NOT_FOUND',
  'RATE_LIMITED',
  'TIMEOUT',
  'UNREACHABLE',
  'UNKNOWN',
]);
const WARNING_CODES = new Set([
  'BURST_ENABLED',
  'QUEUEING_ENABLED',
  'AGENT_LIMIT_BELOW_OURS',
  'NO_POST_CALL_WEBHOOK',
  'TRANSCRIPT_EVENT_MISSING',
]);

/** A request that never produced a test result: not the same thing as a failed test. */
type RequestFailure = 'network' | 'rateLimited' | 'forbidden' | 'validation' | 'generic';

/**
 * "Test connection" (FE-194): read-only check of the stored or typed credentials. Nothing is saved;
 * a result is dropped as soon as the tested values or the stored configuration change.
 */
@Component({
  selector: 'app-voicebot-connection-test',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule],
  templateUrl: './voicebot-connection-test.component.html',
  styleUrl: './voicebot-connection-test.component.scss',
})
export class VoicebotConnectionTestComponent implements OnChanges {
  private readonly service = inject(VoicebotConfigService);
  private readonly destroyRef = inject(DestroyRef);

  readonly request = input.required<VoicebotTestRequest>();
  /** Changes with the stored configuration, which an unchanged request silently refers to. */
  readonly configKey = input('');
  readonly disabled = input(false);
  readonly invalid = input(false);
  /** The typed values are invalid: the page shows why, under the fields. */
  readonly invalidInput = output<void>();
  readonly fieldErrors = output<Record<string, string>>();

  readonly running = signal(false);
  readonly result = signal<VoicebotTestResult | null>(null);
  readonly failure = signal<RequestFailure | null>(null);
  readonly retrySeconds = signal(0);
  readonly blocked = signal(false);
  /** The rate limit has just ended: announced, because nothing else changes audibly. */
  readonly available = signal(false);

  private blockTimer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    this.destroyRef.onDestroy(() => {
      if (this.blockTimer) clearTimeout(this.blockTimer);
    });
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['request'] || changes['configKey'] || changes['disabled']) {
      this.available.set(false);
      this.result.set(null);
      // The rate limit belongs to the organisation, not to the tested values.
      if (!this.blocked()) this.failure.set(null);
    }
  }

  run(): void {
    if (this.running() || this.blocked() || this.disabled()) return;
    if (this.invalid()) {
      this.invalidInput.emit();
      return;
    }
    const sent = this.request();
    const key = this.configKey();
    // An answer for values or a configuration that have changed meanwhile says nothing.
    const isCurrent = () => sent === this.request() && key === this.configKey();
    this.available.set(false);
    this.running.set(true);
    this.result.set(null);
    this.failure.set(null);
    this.service
      .testConnection(sent)
      .pipe(
        timeout(TEST_TIMEOUT_MS),
        // Also covers a stream that completes empty (session ended).
        finalize(() => this.running.set(false)),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: (result) => {
          this.running.set(false);
          if (isCurrent()) this.result.set(result);
        },
        error: (err: unknown) => {
          this.running.set(false);
          this.handleFailure(err, isCurrent());
        },
      });
  }

  /** i18n key (below voicebotConfig.test) that explains a failed test. */
  errorKey(result: VoicebotTestResult): string {
    if (result.errorCode === 'NOT_CONFIGURED') {
      const missing = result.missing ?? [];
      if (missing.length === 1 && missing[0] === 'apiKey') return 'errors.missingApiKey';
      if (missing.length === 1 && missing[0] === 'agentId') return 'errors.missingAgentId';
      return 'errors.NOT_CONFIGURED';
    }
    const code = result.errorCode ?? '';
    return `errors.${ERROR_CODES.has(code) ? code : 'UNKNOWN'}`;
  }

  warningKey(code: string): string {
    return `warnings.${WARNING_CODES.has(code) ? code : 'unknown'}`;
  }

  private handleFailure(err: unknown, current: boolean): void {
    const info = classifyVoicebotError(err);
    if (info.kind === 'RATE_LIMITED') {
      this.block(info.retryAfterSeconds ?? 60);
      this.failure.set('rateLimited');
      return;
    }
    if (!current) return;
    switch (info.kind) {
      case 'VALIDATION':
        this.failure.set('validation');
        this.fieldErrors.emit(info.fieldErrors);
        break;
      case 'FORBIDDEN':
        this.failure.set('forbidden');
        break;
      case 'NETWORK':
        this.failure.set('network');
        break;
      default:
        this.failure.set((err as Error)?.name === 'TimeoutError' ? 'network' : 'generic');
    }
  }

  private block(seconds: number): void {
    const capped = Math.min(Math.ceil(seconds), 3600);
    this.retrySeconds.set(capped);
    this.blocked.set(true);
    if (this.blockTimer) clearTimeout(this.blockTimer);
    this.blockTimer = setTimeout(() => {
      this.blocked.set(false);
      this.failure.set(null);
      this.available.set(true);
    }, capped * 1000);
  }
}
