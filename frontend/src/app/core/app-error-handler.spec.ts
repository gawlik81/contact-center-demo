import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { vi } from 'vitest';
import { AppErrorHandler } from './app-error-handler';
import { AppUpdateService } from './services/app-update.service';
import { LoggingService } from './services/logging.service';

describe('AppErrorHandler (FE-179)', () => {
  const logger = { error: vi.fn() };
  const appUpdate = { handleChunkLoadError: vi.fn() };
  let handler: AppErrorHandler;

  beforeEach(() => {
    logger.error.mockReset();
    appUpdate.handleChunkLoadError.mockReset();
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    TestBed.configureTestingModule({
      providers: [
        AppErrorHandler,
        { provide: LoggingService, useValue: logger },
        { provide: AppUpdateService, useValue: appUpdate },
      ],
    });
    handler = TestBed.inject(AppErrorHandler);
  });

  afterEach(() => vi.restoreAllMocks());

  it('delegates chunk-load failures and does not log them as ERROR', () => {
    appUpdate.handleChunkLoadError.mockReturnValue(true);
    handler.handleError(new TypeError('Failed to fetch dynamically imported module'));
    expect(logger.error).not.toHaveBeenCalled();
  });

  it('logs unrelated errors once as ERROR', () => {
    appUpdate.handleChunkLoadError.mockReturnValue(false);
    handler.handleError(new Error('boom'));
    expect(logger.error).toHaveBeenCalledTimes(1);
    expect(logger.error.mock.calls[0][0]).toBe('boom');
  });

  it('does not log a failed log upload again (feedback loop)', () => {
    appUpdate.handleChunkLoadError.mockReturnValue(false);
    handler.handleError(
      new HttpErrorResponse({ status: 400, url: 'https://host/api/logs', statusText: 'Bad' }),
    );
    expect(logger.error).not.toHaveBeenCalled();
  });

  it('still logs other HTTP errors', () => {
    appUpdate.handleChunkLoadError.mockReturnValue(false);
    handler.handleError(new HttpErrorResponse({ status: 403, url: 'https://host/api/tenants' }));
    expect(logger.error).toHaveBeenCalledTimes(1);
  });
});
