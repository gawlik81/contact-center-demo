import { describe, expect, it } from 'vitest';
import { reportChannelLabelKey, resolveChannelLabel } from './channel-label';

describe('reportChannelLabelKey', () => {
  it('gives each social sub-channel its own label key, other channels the family key', () => {
    expect(reportChannelLabelKey('SOCIAL_FACEBOOK')).toBe(
      'supervisor.contactsReport.channelFacebook',
    );
    expect(reportChannelLabelKey('SOCIAL_INSTAGRAM')).toBe(
      'supervisor.contactsReport.channelInstagram',
    );
    expect(reportChannelLabelKey('SOCIAL_WHATSAPP')).toBe(
      'supervisor.contactsReport.channelWhatsapp',
    );
    expect(reportChannelLabelKey('SOCIAL')).toBe('supervisor.contactsReport.channelSocial');
    expect(reportChannelLabelKey('SOCIAL_TIKTOK')).toBe('supervisor.contactsReport.channelSocial');
    expect(reportChannelLabelKey('PHONE')).toBe('supervisor.contactsReport.channelPhone');
    expect(reportChannelLabelKey('FAX')).toBeNull();
    expect(reportChannelLabelKey(null)).toBeNull();
  });
});

describe('resolveChannelLabel', () => {
  const dict: Record<string, string> = {
    'ns.PHONE': 'Telefon',
    'ns.SOCIAL': 'Social',
    'supervisor.contactsReport.channelWhatsapp': 'WhatsApp',
    'supervisor.contactsReport.channelSocial': 'Social Media',
  };
  const translate = (key: string) => dict[key] ?? key;

  it('prefers the own namespace, then the shared sub-channel label', () => {
    expect(resolveChannelLabel(translate, 'PHONE', 'ns')).toBe('Telefon');
    expect(resolveChannelLabel(translate, 'SOCIAL', 'ns')).toBe('Social');
    expect(resolveChannelLabel(translate, 'SOCIAL_WHATSAPP', 'ns')).toBe('WhatsApp');
    expect(resolveChannelLabel(translate, 'SOCIAL_TIKTOK', 'ns')).toBe('Social Media');
  });

  it('shows the raw value, never an i18n key, for an unknown channel', () => {
    expect(resolveChannelLabel(translate, 'FAX', 'ns')).toBe('FAX');
  });
});
