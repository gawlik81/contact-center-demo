import { describe, expect, it } from 'vitest';
import {
  REPORT_CHANNEL_OPTIONS,
  reportChannelFamily,
  toReportChannel,
} from './report-channel.model';

describe('report channel filter values', () => {
  it('offers exactly the backend-accepted values', () => {
    expect(REPORT_CHANNEL_OPTIONS.map((o) => o.value)).toEqual(['PHONE', 'EMAIL', 'SOCIAL']);
  });

  it('never offers CALL or CHAT', () => {
    const values: string[] = REPORT_CHANNEL_OPTIONS.map((o) => o.value);
    expect(values).not.toContain('CALL');
    expect(values).not.toContain('CHAT');
  });

  it('drops stale bookmarked values', () => {
    expect(toReportChannel('CHAT')).toBe('');
    expect(toReportChannel('CALL')).toBe('');
    expect(toReportChannel(undefined)).toBe('');
    expect(toReportChannel('SOCIAL')).toBe('SOCIAL');
  });

  it('maps row channels to filter families', () => {
    expect(reportChannelFamily('SOCIAL_WHATSAPP')).toBe('SOCIAL');
    expect(reportChannelFamily('PHONE')).toBe('PHONE');
    expect(reportChannelFamily('CHAT')).toBeNull();
  });
});
