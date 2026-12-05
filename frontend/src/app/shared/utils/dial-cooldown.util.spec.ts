import { DestroyRef } from '@angular/core';
import { vi } from 'vitest';
import { DialCooldown } from './dial-cooldown.util';

describe('DialCooldown (FE-181)', () => {
  let destroy: () => void;
  let cooldown: DialCooldown;

  beforeEach(() => {
    vi.useFakeTimers();
    const ref = {
      onDestroy: (cb: () => void) => {
        destroy = cb;
        return () => undefined;
      },
    } as unknown as DestroyRef;
    cooldown = new DialCooldown(ref);
  });
  afterEach(() => vi.useRealTimers());

  it('counts down by deadline and stops its timer at zero', async () => {
    cooldown.start(3);
    expect(cooldown.seconds()).toBe(3);
    await vi.advanceTimersByTimeAsync(1000);
    expect(cooldown.seconds()).toBe(2);
    await vi.advanceTimersByTimeAsync(2500);
    expect(cooldown.seconds()).toBe(0);
    expect(vi.getTimerCount()).toBe(0);
  });

  it('restarting replaces the running countdown with a single timer', async () => {
    cooldown.start(5);
    await vi.advanceTimersByTimeAsync(2000);
    cooldown.start(2);
    expect(cooldown.seconds()).toBe(2);
    expect(vi.getTimerCount()).toBe(1);
    await vi.advanceTimersByTimeAsync(2500);
    expect(cooldown.seconds()).toBe(0);
  });

  it('destroy clears the timer and start() afterwards is a no-op', () => {
    cooldown.start(5);
    expect(vi.getTimerCount()).toBe(1);
    destroy();
    expect(vi.getTimerCount()).toBe(0);
    cooldown.start(5);
    expect(vi.getTimerCount()).toBe(0);
  });
});
