import { describe, expect, it } from 'vitest';
import { LOG_LIMITS, sanitizeLogEntry, truncateText } from './frontend-log-entry.model';

/** Mirrors backend FrontendLogRequest validation (NotBlank level/message/logger, Size limits). */
function satisfiesBackendContract(e: ReturnType<typeof sanitizeLogEntry>): boolean {
  return (
    ['ERROR', 'WARN', 'INFO', 'DEBUG'].includes(e.level) &&
    e.message.trim().length > 0 &&
    e.message.length <= 2000 &&
    e.logger.trim().length > 0 &&
    e.logger.length <= 255 &&
    (e.stackTrace === undefined || e.stackTrace.length <= 5000) &&
    typeof e.timestamp === 'number'
  );
}

describe('sanitizeLogEntry', () => {
  it('truncates an oversized stack trace (the 400 root cause) and message', () => {
    const e = sanitizeLogEntry({
      level: 'ERROR',
      message: 'm'.repeat(LOG_LIMITS.message + 500),
      logger: 'L'.repeat(400),
      stackTrace: 's'.repeat(LOG_LIMITS.stackTrace * 3),
    });
    expect(e.message.length).toBe(2000);
    expect(e.logger.length).toBe(255);
    expect(e.stackTrace?.length).toBe(5000);
    expect(satisfiesBackendContract(e)).toBe(true);
  });

  it.each([
    ['empty string', ''],
    ['whitespace', '   '],
    ['undefined', undefined],
    ['null', null],
  ])('defaults a blank message (%s)', (_n, message) => {
    const e = sanitizeLogEntry({ level: 'ERROR', message, logger: 'x' });
    expect(e.message).toBe('Unknown error');
    expect(satisfiesBackendContract(e)).toBe(true);
  });

  it('stringifies object, number, Error and circular messages', () => {
    const circular: Record<string, unknown> = {};
    circular['self'] = circular;
    expect(sanitizeLogEntry({ level: 'ERROR', message: { a: 1 }, logger: 'x' }).message).toBe(
      '{"a":1}',
    );
    expect(sanitizeLogEntry({ level: 'ERROR', message: 42, logger: 'x' }).message).toBe('42');
    expect(
      sanitizeLogEntry({ level: 'ERROR', message: new Error('boom'), logger: 'x' }).message,
    ).toBe('boom');
    const c = sanitizeLogEntry({ level: 'ERROR', message: circular, logger: 'x' });
    expect(satisfiesBackendContract(c)).toBe(true);
  });

  it('defaults a missing logger and normalises level casing / unknown level', () => {
    expect(sanitizeLogEntry({ level: 'warn', message: 'm', logger: undefined }).level).toBe('WARN');
    expect(sanitizeLogEntry({ level: 'warn', message: 'm', logger: '' }).logger).toBe('app');
    expect(sanitizeLogEntry({ level: 'FATAL', message: 'm', logger: 'x' }).level).toBe('INFO');
    expect(sanitizeLogEntry({ level: undefined, message: 'm', logger: 'x' }).level).toBe('INFO');
  });

  it('omits empty stack, keeps tenant/user ids, uses a numeric integer timestamp', () => {
    const e = sanitizeLogEntry({
      level: 'INFO',
      message: 'm',
      logger: 'x',
      stackTrace: '',
      tenantId: null,
      userId: 'u',
      timestamp: 12.7,
    });
    expect(e.stackTrace).toBeUndefined();
    expect(e.tenantId).toBeUndefined();
    expect(e.userId).toBe('u');
    expect(e.timestamp).toBe(12);
    expect(typeof sanitizeLogEntry({ level: 'INFO', message: 'm', logger: 'x' }).timestamp).toBe(
      'number',
    );
  });
});

describe('truncateText', () => {
  it('does not split a surrogate pair at the cut', () => {
    const t = truncateText('ab😀', 3); // 😀 = 2 UTF-16 units, cut would land inside it
    expect(t).toBe('ab');
  });
  it('leaves short text untouched', () => {
    expect(truncateText('abc', 3)).toBe('abc');
  });
});
