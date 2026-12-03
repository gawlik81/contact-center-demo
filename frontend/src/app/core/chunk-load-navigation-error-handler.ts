import { inject } from '@angular/core';
import { NavigationError } from '@angular/router';
import { AppUpdateService } from './services/app-update.service';

/**
 * Router `withNavigationErrorHandler` callback: recovers from a lazy chunk missing after a
 * redeploy, landing on the clicked URL. The router still rethrows the error; AppErrorHandler
 * skips it because AppUpdateService already handled that very object.
 */
export function chunkLoadNavigationErrorHandler(e: NavigationError): void {
  inject(AppUpdateService).handleChunkLoadError(e.error, e.url);
}
