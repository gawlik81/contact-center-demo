/**
 * Rules of the optional callback planned from the after-contact work (MOB-009), the same as the web
 * "Schedule callback" dialog (`schedule-inbound-callback-modal`): the number is prefilled from the
 * call, the default time is 10 minutes from now rounded up to the next 5 minutes, and the time
 * must lie in the future. The web form offers times from 5 minutes ahead; the app checks the same
 * lead so the server's `@Future` never refuses a time that was valid when it was picked.
 *
 * Time zone: the agent picks a wall-clock time on the device (its zone); it is sent as an ISO
 * instant in UTC (`toISOString`), as the web app does, and the server's answer is read back with
 * the ServerInstant helpers. No upper limit (neither the web app nor the backend has one).
 */

/** Earliest callback: this far from now. */
export const MIN_CALLBACK_LEAD_MS = 5 * 60_000;

/** Default proposal: this far from now, rounded up to {@link CALLBACK_STEP_MINUTES}. */
export const DEFAULT_CALLBACK_LEAD_MS = 10 * 60_000;

export const CALLBACK_STEP_MINUTES = 5;

/** Web `phoneValidator`: E.164 or a local number, 7–20 digits and separators. */
const PHONE_PATTERN = /^\+?[\d\s\-()]{7,20}$/;

/** Default callback time for `now` (epoch ms), seconds dropped. */
export function defaultCallbackTime(now: number): number {
  const date = new Date(now + DEFAULT_CALLBACK_LEAD_MS);
  date.setSeconds(0, 0);
  const minutes = date.getMinutes();
  const rounded = Math.ceil(minutes / CALLBACK_STEP_MINUTES) * CALLBACK_STEP_MINUTES;
  date.setMinutes(rounded); // 60 rolls over to the next hour
  return date.getTime();
}

/** The number of the call, when it looks like one the callback can use; else empty. */
export function callbackPhoneOf(identifier: string | null): string {
  return identifier !== null && isCallbackPhone(identifier) ? identifier : '';
}

export function isCallbackPhone(value: string): boolean {
  return PHONE_PATTERN.test(value.trim());
}

export type CallbackPhoneProblem = 'phoneRequired' | 'phoneInvalid';
export type CallbackTimeProblem = 'timePast';

export interface CallbackProblems {
  phone: CallbackPhoneProblem | null;
  time: CallbackTimeProblem | null;
}

export function validateCallback(phone: string, at: number, now: number): CallbackProblems {
  const trimmed = phone.trim();
  return {
    phone: trimmed === '' ? 'phoneRequired' : isCallbackPhone(trimmed) ? null : 'phoneInvalid',
    time: at < now + MIN_CALLBACK_LEAD_MS ? 'timePast' : null,
  };
}

/** `at` with the calendar day of `day` (device zone), keeping the time of day. */
export function withDay(at: number, day: Date): number {
  const date = new Date(at);
  date.setFullYear(day.getFullYear(), day.getMonth(), day.getDate());
  return date.getTime();
}

/** `at` with the hour and minute of `time` (device zone), seconds dropped. */
export function withTime(at: number, time: Date): number {
  const date = new Date(at);
  date.setHours(time.getHours(), time.getMinutes(), 0, 0);
  return date.getTime();
}

/** Start of the day of `now` (device zone): the earliest day the date picker offers. */
export function startOfDay(now: number): Date {
  const date = new Date(now);
  date.setHours(0, 0, 0, 0);
  return date;
}
