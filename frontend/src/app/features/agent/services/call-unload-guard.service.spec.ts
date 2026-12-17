import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { CallUnloadGuardService } from './call-unload-guard.service';
import { SoftphoneService } from './softphone.service';

describe('CallUnloadGuardService', () => {
  const callOrLegActive = signal(false);

  function fire(): BeforeUnloadEvent {
    const event = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
    vi.spyOn(event, 'preventDefault');
    window.dispatchEvent(event);
    return event;
  }

  function setup() {
    TestBed.configureTestingModule({
      providers: [
        CallUnloadGuardService,
        { provide: SoftphoneService, useValue: { callOrLegActive } },
      ],
    });
    TestBed.inject(CallUnloadGuardService);
    TestBed.tick();
  }

  beforeEach(() => callOrLegActive.set(false));
  afterEach(() => vi.restoreAllMocks());

  it('does not intercept unload when idle', () => {
    setup();
    expect(fire().preventDefault).not.toHaveBeenCalled();
  });

  it('asks for confirmation while a call is in progress', () => {
    setup();
    callOrLegActive.set(true);
    TestBed.tick();
    const event = fire();
    expect(event.preventDefault).toHaveBeenCalled();
    // jsdom's plain Event has no BeforeUnloadEvent.returnValue string: assigning '' to the legacy
    // boolean returnValue marks the event as canceled, which is what we can observe here.
    expect(event.defaultPrevented).toBe(true);
    expect(event.returnValue).toBe(false);
  });

  it('stops asking after the call ends', () => {
    setup();
    callOrLegActive.set(true);
    TestBed.tick();
    callOrLegActive.set(false);
    TestBed.tick();
    expect(fire().preventDefault).not.toHaveBeenCalled();
  });

  it('removes the listener on destroy (logout)', () => {
    const removeSpy = vi.spyOn(window, 'removeEventListener');
    setup();
    callOrLegActive.set(true);
    TestBed.tick();
    TestBed.resetTestingModule();
    expect(removeSpy).toHaveBeenCalledWith('beforeunload', expect.any(Function));
    expect(fire().preventDefault).not.toHaveBeenCalled();
  });

  it('registers at most one listener per call, however many times calls start and end', () => {
    const addSpy = vi.spyOn(window, 'addEventListener');
    const removeSpy = vi.spyOn(window, 'removeEventListener');
    setup();
    const count = (spy: typeof addSpy) =>
      spy.mock.calls.filter(([type]) => type === 'beforeunload').length;

    for (let i = 0; i < 3; i++) {
      callOrLegActive.set(true);
      TestBed.tick();
      callOrLegActive.set(true);
      TestBed.tick(); // no change: no second registration
      callOrLegActive.set(false);
      TestBed.tick();
    }

    expect(count(addSpy)).toBe(3);
    expect(count(removeSpy)).toBe(3);
    expect(fire().preventDefault).not.toHaveBeenCalled();
  });
});
