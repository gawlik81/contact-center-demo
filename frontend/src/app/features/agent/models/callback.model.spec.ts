import {
  CALLBACK_STATUSES,
  callbackStatusBadgeClass,
  callbackStatusLabel,
  isCallbackEditable,
  isCallbackStatus,
} from './callback.model';

describe('callback.model helpers', () => {
  it('isCallbackStatus accepts every known status including FAILED', () => {
    for (const s of CALLBACK_STATUSES) expect(isCallbackStatus(s)).toBe(true);
    expect(isCallbackStatus('FAILED')).toBe(true);
  });

  it.each(['MYSTERY', '', 'pending', null, undefined, 42])('isCallbackStatus rejects %s', (v) => {
    expect(isCallbackStatus(v)).toBe(false);
  });

  it.each([
    ['PENDING', 'badge--blue'],
    ['PROCESSING', 'badge--orange'],
    ['COMPLETED', 'badge--green'],
    ['CANCELLED', 'badge--grey'],
    ['FAILED', 'badge--red'],
    ['MYSTERY', 'badge--grey'],
  ])('callbackStatusBadgeClass(%s) = %s', (status, cls) => {
    expect(callbackStatusBadgeClass(status)).toBe(cls);
  });

  it('callbackStatusLabel translates known statuses from the shared namespace', () => {
    const translate = vi.fn((key: string) => `t:${key}`);
    expect(callbackStatusLabel('FAILED', translate)).toBe('t:common.callbackStatus.FAILED');
  });

  it('callbackStatusLabel returns the raw value for an unknown status without translating', () => {
    const translate = vi.fn();
    expect(callbackStatusLabel('MYSTERY', translate)).toBe('MYSTERY');
    expect(translate).not.toHaveBeenCalled();
  });

  it('only PENDING is editable', () => {
    expect(isCallbackEditable('PENDING')).toBe(true);
    for (const s of ['PROCESSING', 'COMPLETED', 'CANCELLED', 'FAILED', 'MYSTERY']) {
      expect(isCallbackEditable(s)).toBe(false);
    }
  });
});
