/**
 * A cold Jest cache (always on CI) transforms react-native-svg (Logo) on first use. Screen test
 * files do it in `beforeAll(warmUpScreenModules, WARM_UP_TIMEOUT_MS)`, not inside the first test's
 * 5 s budget: a timed-out render would leak into the next tests.
 */
export const WARM_UP_TIMEOUT_MS = 120_000;

export function warmUpScreenModules(): void {
  // eslint-disable-next-line @typescript-eslint/no-require-imports -- loaded for its side effect.
  require('@/shared/ui');
}
