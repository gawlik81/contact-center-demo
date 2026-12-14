import { ErrorHandler, inject, Injectable } from '@angular/core';
import { AppUpdateService } from './services/app-update.service';
import { LoggingService } from './services/logging.service';

@Injectable()
export class AppErrorHandler implements ErrorHandler {
  private readonly loggingService = inject(LoggingService);
  private readonly appUpdate = inject(AppUpdateService);

  handleError(error: unknown): void {
    // Stale-build chunk failures are recovered (and logged once) by AppUpdateService; the router
    // may already have handled the very same error object.
    if (this.appUpdate.handleChunkLoadError(error)) return;

    // A failed log upload must not be logged through the same pipeline (feedback loop).
    if (LoggingService.isLogUploadError(error)) return;

    const err = error instanceof Error ? error : new Error(String(error));
    this.loggingService.error(err.message || 'Unknown error', 'GlobalErrorHandler', err);
    // Also print to the console so developers see the full error in DevTools
    console.error('[AppErrorHandler]', error);
  }
}
