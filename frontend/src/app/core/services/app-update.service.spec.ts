import { TestBed } from '@angular/core/testing';
import { Location } from '@angular/common';
import { vi } from 'vitest';
import {
  AppUpdateService,
  CONFIRM_ARM_DELAY_MS,
  CONFIRM_TTL_MS,
  PAGE_RELOADER,
  RELOAD_BLOCKERS,
  RELOAD_GUARD_KEY,
  RELOAD_GUARD_STORAGE,
  RELOAD_GUARD_WINDOW_MS,
  ReloadGuardStorage,
} from './app-update.service';
import { LoggingService } from './logging.service';

function chunkError(): Error {
  return new TypeError('Failed to fetch dynamically imported module: https://x/chunk-A.js');
}

describe('AppUpdateService (FE-179)', () => {
  let reloader: ReturnType<typeof vi.fn>;
  let logger: { error: ReturnType<typeof vi.fn>; warn: ReturnType<typeof vi.fn> };
  let store: Map<string, string>;

  afterEach(() => {
    document.body.innerHTML = '';
    vi.useRealTimers();
  });

  function setup(
    storage?: ReloadGuardStorage | null,
    blockers: (() => boolean)[] = [],
  ): AppUpdateService {
    reloader = vi.fn();
    logger = { error: vi.fn(), warn: vi.fn() };
    store = new Map();
    return bootPage(storage, blockers);
  }

  /** Configures a fresh injector (= one page load) on top of the current stubs and storage. */
  function bootPage(
    storage?: ReloadGuardStorage | null,
    blockers: (() => boolean)[] = [],
  ): AppUpdateService {
    const memory: ReloadGuardStorage = {
      getItem: (k) => store.get(k) ?? null,
      setItem: (k, v) => void store.set(k, v),
    };
    TestBed.configureTestingModule({
      providers: [
        { provide: PAGE_RELOADER, useValue: reloader },
        { provide: RELOAD_GUARD_STORAGE, useValue: storage === undefined ? memory : storage },
        { provide: RELOAD_BLOCKERS, useValue: blockers },
        { provide: LoggingService, useValue: logger },
        { provide: Location, useValue: { prepareExternalUrl: (u: string) => u } },
      ],
    });
    return TestBed.inject(AppUpdateService);
  }

  /** Simulates the page reload: new service instance, same sessionStorage and stubs. */
  function reloadPage(): AppUpdateService {
    TestBed.resetTestingModule();
    return bootPage();
  }

  afterEach(() => {
    document.body.innerHTML = '';
    vi.useRealTimers();
  });

  it('reloads exactly once to the navigation target and logs a single WARN', () => {
    const svc = setup();
    const err = chunkError();

    expect(svc.handleChunkLoadError(err, '/supervisor/reports')).toBe(true);
    // The same error object reaches the ErrorHandler afterwards: must be ignored.
    expect(svc.handleChunkLoadError(err)).toBe(true);

    expect(reloader).toHaveBeenCalledTimes(1);
    expect(reloader).toHaveBeenCalledWith('/supervisor/reports');
    expect(logger.warn).toHaveBeenCalledTimes(1);
    expect(logger.error).not.toHaveBeenCalled();
    expect(svc.updateAvailable()).toBe(false);
    expect(store.has(RELOAD_GUARD_KEY)).toBe(true);
  });

  it('swallows further chunk errors silently once a reload was triggered', () => {
    const svc = setup();
    svc.handleChunkLoadError(chunkError(), '/a');
    expect(svc.handleChunkLoadError(chunkError(), '/b')).toBe(true);
    expect(svc.handleChunkLoadError(chunkError())).toBe(true);

    expect(reloader).toHaveBeenCalledTimes(1);
    expect(svc.updateAvailable()).toBe(false);
    expect(logger.error).not.toHaveBeenCalled();
    expect(logger.warn).toHaveBeenCalledTimes(1);
  });

  it('reloads current page when no target is known', () => {
    const svc = setup();
    svc.handleChunkLoadError(chunkError());
    expect(reloader).toHaveBeenCalledWith(undefined);
  });

  it('second failure within the guard window shows the banner instead of reloading', () => {
    const svc = setup();
    svc.handleChunkLoadError(chunkError(), '/a');
    expect(reloader).toHaveBeenCalledTimes(1);

    const reloaded = reloadPage();
    reloaded.handleChunkLoadError(chunkError(), '/b');

    expect(reloader).toHaveBeenCalledTimes(1);
    expect(reloaded.updateAvailable()).toBe(true);
    expect(logger.error).toHaveBeenCalledTimes(1);

    reloaded.reload();
    expect(reloader).toHaveBeenCalledTimes(2);
    expect(reloader).toHaveBeenLastCalledWith('/b');

    reloaded.dismiss();
    expect(reloaded.updateAvailable()).toBe(false);
  });

  it('allows another automatic reload once the guard window has elapsed', () => {
    vi.useFakeTimers();
    const svc = setup();
    svc.handleChunkLoadError(chunkError());
    vi.advanceTimersByTime(RELOAD_GUARD_WINDOW_MS + 1);
    const reloaded = reloadPage();
    reloaded.handleChunkLoadError(chunkError());
    expect(reloader).toHaveBeenCalledTimes(2);
    expect(reloaded.updateAvailable()).toBe(false);
  });

  it('falls back to the banner when sessionStorage is unavailable (null)', () => {
    const svc = setup(null);
    svc.handleChunkLoadError(chunkError());
    expect(reloader).not.toHaveBeenCalled();
    expect(svc.updateAvailable()).toBe(true);
  });

  it('falls back to the banner when sessionStorage throws', () => {
    const svc = setup({
      getItem: () => {
        throw new Error('SecurityError');
      },
      setItem: () => {
        throw new Error('QuotaExceededError');
      },
    });
    svc.handleChunkLoadError(chunkError());
    svc.handleChunkLoadError(chunkError());
    expect(reloader).not.toHaveBeenCalled();
    expect(svc.updateAvailable()).toBe(true);
  });

  it('does not reload over unsaved form input (R2)', () => {
    const svc = setup();
    document.body.innerHTML = '<form class="ng-dirty"></form>';
    svc.handleChunkLoadError(chunkError());
    expect(reloader).not.toHaveBeenCalled();
    expect(svc.updateAvailable()).toBe(true);
    expect(store.has(RELOAD_GUARD_KEY)).toBe(false);
  });

  describe('unsaved input heuristic (FE-181 f)', () => {
    function blockedBy(html: string, type?: (svc: AppUpdateService) => void): boolean {
      TestBed.resetTestingModule();
      const svc = setup();
      document.body.innerHTML = html;
      type?.(svc);
      svc.handleChunkLoadError(chunkError());
      return reloader.mock.calls.length === 0 && svc.updateAvailable();
    }
    const typeInto = (selector: string) => () =>
      document.querySelector(selector)!.dispatchEvent(new Event('input', { bubbles: true }));

    it.each(['<input class="ng-dirty">', '<textarea class="ng-dirty"></textarea>'])(
      'blocks on a dirty standalone control: %s',
      (html) => expect(blockedBy(html)).toBe(true),
    );

    it('blocks on a non-empty editor only after the user typed in it', () => {
      const html = '<div contenteditable="true">draft reply</div>';
      expect(blockedBy(html)).toBe(false); // prefilled, untouched
      expect(blockedBy(html, typeInto('[contenteditable]'))).toBe(true);
      expect(blockedBy('<div contenteditable>x</div>', typeInto('[contenteditable]'))).toBe(true);
      expect(blockedBy('<div contenteditable="false">x</div>', typeInto('[contenteditable]'))).toBe(
        false,
      );
      expect(blockedBy('<div contenteditable="true">  </div>', typeInto('[contenteditable]'))).toBe(
        false,
      );
    });

    it('ignores search boxes', () => {
      expect(blockedBy('<input type="search" class="ng-dirty">')).toBe(false);
    });

    it('removes its input listener and pending timer when the injector is destroyed', () => {
      vi.useFakeTimers();
      const removeSpy = vi.spyOn(document, 'removeEventListener');
      const svc = setup(undefined, [() => true]);
      svc.handleChunkLoadError(chunkError());
      svc.requestReload();
      expect(vi.getTimerCount()).toBe(1);
      TestBed.resetTestingModule();
      expect(removeSpy).toHaveBeenCalledWith('input', expect.any(Function), true);
      expect(vi.getTimerCount()).toBe(0);
      removeSpy.mockRestore();
    });
  });

  describe('requestReload confirmation (FE-181 c)', () => {
    beforeEach(() => vi.useFakeTimers());

    it('asks first during a live call, ignores a double click, then reloads', () => {
      const svc = setup(undefined, [() => true]);
      svc.handleChunkLoadError(chunkError(), '/agent');

      svc.requestReload();
      expect(svc.confirmingReload()).toBe(true);
      svc.requestReload(); // immediate second click (double click)
      expect(reloader).not.toHaveBeenCalled();

      vi.advanceTimersByTime(CONFIRM_ARM_DELAY_MS + 1);
      svc.requestReload();
      expect(reloader).toHaveBeenCalledWith('/agent');
    });

    it('reloads without the warning when the blocker disappeared between the clicks', () => {
      let inCall = true;
      const svc = setup(undefined, [() => inCall]);
      svc.handleChunkLoadError(chunkError(), '/agent');
      svc.requestReload();
      expect(reloader).not.toHaveBeenCalled();

      inCall = false;
      svc.requestReload(); // even inside the double-click window: nothing is lost any more
      expect(reloader).toHaveBeenCalledWith('/agent');
    });

    it('the confirmation expires on its own', () => {
      const svc = setup(undefined, [() => true]);
      svc.handleChunkLoadError(chunkError());
      svc.requestReload();
      vi.advanceTimersByTime(CONFIRM_TTL_MS);
      expect(svc.confirmingReload()).toBe(false);
      expect(svc.updateAvailable()).toBe(true);
    });

    it('cancelReload keeps the banner and never reloads; dismiss closes it', () => {
      const svc = setup(undefined, [() => true]);
      svc.handleChunkLoadError(chunkError());
      svc.requestReload();
      svc.cancelReload();
      expect(svc.confirmingReload()).toBe(false);
      expect(svc.updateAvailable()).toBe(true);
      expect(reloader).not.toHaveBeenCalled();

      svc.requestReload();
      svc.dismiss();
      expect(svc.confirmingReload()).toBe(false);
      expect(svc.updateAvailable()).toBe(false);
      vi.advanceTimersByTime(CONFIRM_TTL_MS * 2);
      expect(reloader).not.toHaveBeenCalled();
    });

    it('reloads immediately when nothing would be lost', () => {
      const svc = setup(undefined, []);
      svc.handleChunkLoadError(chunkError());
      reloader.mockClear();
      svc.requestReload();
      expect(svc.confirmingReload()).toBe(false);
      expect(reloader).toHaveBeenCalledTimes(1);
    });
  });

  it('does not reload during a live call, and reloads once the call has ended', () => {
    let callActive = true;
    const svc = setup(undefined, [() => callActive]);

    svc.handleChunkLoadError(chunkError());
    expect(reloader).not.toHaveBeenCalled();
    expect(svc.updateAvailable()).toBe(true);
    expect(store.has(RELOAD_GUARD_KEY)).toBe(false);

    callActive = false;
    svc.handleChunkLoadError(chunkError());
    expect(reloader).toHaveBeenCalledTimes(1);
  });

  it('treats a throwing blocker as blocking', () => {
    const svc = setup(undefined, [
      () => {
        throw new Error('x');
      },
    ]);
    svc.handleChunkLoadError(chunkError());
    expect(reloader).not.toHaveBeenCalled();
    expect(svc.updateAvailable()).toBe(true);
  });

  it('ignores unrelated errors completely', () => {
    const svc = setup();
    expect(svc.handleChunkLoadError(new TypeError('Failed to fetch'))).toBe(false);
    expect(svc.handleChunkLoadError(new Error('boom'))).toBe(false);
    expect(reloader).not.toHaveBeenCalled();
    expect(logger.warn).not.toHaveBeenCalled();
    expect(logger.error).not.toHaveBeenCalled();
    expect(svc.updateAvailable()).toBe(false);
    expect(store.size).toBe(0);
  });
});
