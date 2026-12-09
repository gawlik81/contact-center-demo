import { inject, Injectable, isDevMode } from '@angular/core';
import { HttpClient, HttpContext, HttpErrorResponse } from '@angular/common/http';
import {
  FrontendLogEntry,
  LOG_LIMITS,
  LogLevel,
  sanitizeLogEntry,
} from '../models/frontend-log-entry.model';
import { SKIP_ERROR_TOAST } from '../interceptors/error-handler.interceptor';
import { AuthService } from './auth.service';
import { environment } from '../../../environments/environment';

@Injectable({ providedIn: 'root' })
export class LoggingService {
  private readonly http = inject(HttpClient);
  private readonly authService = inject(AuthService);

  private readonly queue: FrontendLogEntry[] = [];
  private readonly MAX_QUEUE_SIZE = 50;
  private readonly FLUSH_INTERVAL_MS = 10_000;
  private readonly BATCH_SIZE = LOG_LIMITS.batchSize;
  private readonly KEEPALIVE_MAX_BYTES = 60_000;
  private isFlushing = false;

  constructor() {
    setInterval(() => this.flush(), this.FLUSH_INTERVAL_MS);

    window.addEventListener('beforeunload', () => {
      if (this.queue.length === 0) return;
      const batch = this.keepaliveBatch();
      // keepalive: true ensures the request survives the page unload
      fetch(`${environment.apiUrl}/logs`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(batch),
        keepalive: true,
      }).catch(() => {
        // Swallow: an unhandled rejection would reach the global ErrorHandler and loop back here.
      });
    });
  }

  /** keepalive fetch bodies are capped at 64 KiB by browsers - larger ones are rejected outright. */
  private keepaliveBatch(): FrontendLogEntry[] {
    const batch: FrontendLogEntry[] = [];
    let size = 2;
    for (const entry of this.queue.slice(0, this.BATCH_SIZE)) {
      size += JSON.stringify(entry).length + 1;
      if (size > this.KEEPALIVE_MAX_BYTES && batch.length > 0) break;
      batch.push(entry);
    }
    return batch;
  }

  /** True for a failed log upload - such errors must never be logged again (feedback loop). */
  static isLogUploadError(error: unknown): boolean {
    return error instanceof HttpErrorResponse && /\/logs(\?|$)/.test(error.url ?? '');
  }

  error(message: string, logger: string, error?: Error): void {
    console.error(`[${logger}]`, message, error ?? '');
    this.enqueue(this.buildEntry('ERROR', message, logger, error?.stack));
  }

  warn(message: string, logger: string): void {
    console.warn(`[${logger}]`, message);
    this.enqueue(this.buildEntry('WARN', message, logger));
  }

  info(message: string, logger: string): void {
    console.info(`[${logger}]`, message);
    this.enqueue(this.buildEntry('INFO', message, logger));
  }

  debug(message: string, logger: string): void {
    if (!isDevMode()) return;
    console.debug(`[${logger}]`, message);
    this.enqueue(this.buildEntry('DEBUG', message, logger));
  }

  private buildEntry(
    level: LogLevel,
    message: string,
    logger: string,
    stackTrace?: string,
  ): FrontendLogEntry {
    const tenantId = this.authService.currentTenantId() ?? undefined;
    const userId = this.authService.currentUserId() ?? undefined;
    return sanitizeLogEntry({ level, message, logger, stackTrace, tenantId, userId });
  }

  private enqueue(entry: FrontendLogEntry): void {
    this.queue.push(entry);
    if (this.queue.length >= this.MAX_QUEUE_SIZE) {
      this.queue.shift();
    }
    if (entry.level === 'ERROR') {
      this.flush();
    }
  }

  private flush(): void {
    if (this.isFlushing || this.queue.length === 0) return;

    this.isFlushing = true;
    const batch = this.queue.slice(0, this.BATCH_SIZE);

    this.http
      .post(`${environment.apiUrl}/logs`, batch, {
        headers: { 'Content-Type': 'application/json' },
        // A failing upload must never surface as a toast (it would be noise the user cannot act on).
        context: new HttpContext().set(SKIP_ERROR_TOAST, true),
      })
      .subscribe({
        next: () => {
          this.queue.splice(0, batch.length);
          if (isDevMode()) {
            console.debug(`[LoggingService] Flushed ${batch.length} log entries.`);
          }
          this.isFlushing = false;
        },
        error: (err: unknown) => {
          // Do NOT call any logging method here to avoid recursion.
          // 4xx = the backend rejected the payload itself: retrying would fail forever and
          // block every later entry (poison batch), so drop it. Network/5xx: keep and retry.
          if (err instanceof HttpErrorResponse && err.status >= 400 && err.status < 500) {
            this.queue.splice(0, batch.length);
          }
          this.isFlushing = false;
        },
      });
  }
}
