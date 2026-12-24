import { act, renderHook } from '@testing-library/react-native';

import type { AuthFailure } from '@/features/auth/auth-failure';
import { useAuthAction } from '@/features/auth/use-auth-action';
import { useCountdown } from '@/features/auth/use-countdown';

const rateLimited = (now: number, seconds: number): AuthFailure => ({
  kind: 'rateLimited',
  message: { key: 'auth.errors.tooManySignIns' },
  retryAt: now + seconds * 1000,
  waitSeconds: seconds,
});

afterEach(() => {
  jest.useRealTimers();
});

describe('useAuthAction', () => {
  it('two taps in the same frame start the action once', async () => {
    const { result } = await renderHook(() => useAuthAction());
    let finish: () => void = () => undefined;
    const action = jest.fn(
      () =>
        new Promise<void>((resolve) => {
          finish = resolve;
        }),
    );

    await act(async () => {
      // Same render: both calls see the same `run` (and the same `busy`).
      void result.current.run(action, () => ({ kind: 'silent' }));
      void result.current.run(action, () => ({ kind: 'silent' }));
    });
    expect(action).toHaveBeenCalledTimes(1);
    expect(result.current.busy).toBe(true);

    await act(async () => finish());
    expect(result.current.busy).toBe(false);
  });

  it('a second 429 counts down from its own wait in its first frame', async () => {
    jest.useFakeTimers();
    jest.setSystemTime(Date.UTC(2026, 11, 24, 12, 0, 0));
    const { result } = await renderHook(() => useAuthAction());

    await act(() =>
      result.current.run(
        () => Promise.reject(new Error('429')),
        () => rateLimited(Date.now(), 30),
      ),
    );
    expect(result.current.secondsLeft).toBe(30);
    await act(() => jest.advanceTimersByTimeAsync(31_000));
    expect(result.current.secondsLeft).toBe(0);
    expect(result.current.locked).toBe(false);

    const seen: number[] = [];
    await act(() =>
      result.current.run(
        () => Promise.reject(new Error('429')),
        () => rateLimited(Date.now(), 120),
      ),
    );
    seen.push(result.current.secondsLeft);

    // No frame with a stale clock reading (it would show 120 s + the 31 s that passed, or 0).
    expect(seen).toEqual([120]);
    expect(result.current.locked).toBe(true);
  });
});

describe('useCountdown', () => {
  it('uses `from` for the first frame of a new deadline', async () => {
    const now = jest.fn(() => 1_000_000);
    const { result, rerender } = await renderHook(
      ({ until, from }: { until: number | null; from: number | null }) =>
        useCountdown(until, from, now),
      { initialProps: { until: null as number | null, from: null as number | null } },
    );
    expect(result.current).toBe(0);

    await rerender({ until: 2_000_000 + 90_000, from: 2_000_000 });

    expect(result.current).toBe(90);
  });
});
