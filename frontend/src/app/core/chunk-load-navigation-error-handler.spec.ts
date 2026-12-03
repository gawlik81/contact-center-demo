import { provideLocationMocks } from '@angular/common/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, withNavigationErrorHandler } from '@angular/router';
import { vi } from 'vitest';
import { chunkLoadNavigationErrorHandler } from './chunk-load-navigation-error-handler';
import {
  AppUpdateService,
  PAGE_RELOADER,
  RELOAD_BLOCKERS,
  RELOAD_GUARD_STORAGE,
} from './services/app-update.service';
import { LoggingService } from './services/logging.service';

/** Real Router + the exact handler used by app.config. */
describe('chunkLoadNavigationErrorHandler (FE-179 wiring)', () => {
  const reloader = vi.fn();
  const logger = { error: vi.fn(), warn: vi.fn() };

  function setup(blockers: (() => boolean)[]): { router: Router; svc: AppUpdateService } {
    reloader.mockReset();
    const store = new Map<string, string>();
    TestBed.configureTestingModule({
      providers: [
        provideLocationMocks(),
        provideRouter(
          [
            {
              path: 'lazy',
              loadComponent: () =>
                Promise.reject(new TypeError('Failed to fetch dynamically imported module: x')),
            },
            {
              path: 'broken',
              loadComponent: () => Promise.reject(new Error('unrelated failure')),
            },
          ],
          withNavigationErrorHandler(chunkLoadNavigationErrorHandler),
        ),
        { provide: PAGE_RELOADER, useValue: reloader },
        {
          provide: RELOAD_GUARD_STORAGE,
          useValue: {
            getItem: (k: string) => store.get(k) ?? null,
            setItem: (k: string, v: string) => void store.set(k, v),
          },
        },
        { provide: RELOAD_BLOCKERS, useValue: blockers },
        { provide: LoggingService, useValue: logger },
      ],
    });
    return { router: TestBed.inject(Router), svc: TestBed.inject(AppUpdateService) };
  }

  beforeEach(() => {
    logger.error.mockReset();
    logger.warn.mockReset();
  });

  it('reloads once to the target URL when a lazy chunk fails to load', async () => {
    const { router, svc } = setup([]);
    await expect(router.navigateByUrl('/lazy')).rejects.toBeInstanceOf(TypeError);

    expect(reloader).toHaveBeenCalledTimes(1);
    expect(reloader.mock.calls[0][0]).toContain('/lazy');
    expect(svc.updateAvailable()).toBe(false);
  });

  it('shows the banner and does not reload while a live call is in progress', async () => {
    const { router, svc } = setup([() => true]);
    await expect(router.navigateByUrl('/lazy')).rejects.toBeInstanceOf(TypeError);

    expect(reloader).not.toHaveBeenCalled();
    expect(svc.updateAvailable()).toBe(true);
  });

  it('ignores unrelated navigation errors', async () => {
    const { router, svc } = setup([]);
    await expect(router.navigateByUrl('/broken')).rejects.toThrow('unrelated failure');

    expect(reloader).not.toHaveBeenCalled();
    expect(svc.updateAvailable()).toBe(false);
  });
});
