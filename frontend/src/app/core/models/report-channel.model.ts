/**
 * Channel filter values accepted by the backend on GET /api/contacts and /api/reports/agents*.
 * SOCIAL is a family that matches every SOCIAL_* channel. Anything else (CALL, CHAT) is a 400.
 * Sub-channels (SOCIAL_FACEBOOK, ...) only get their own row label; the filter stays family-level.
 */
export const REPORT_CHANNELS = ['PHONE', 'EMAIL', 'SOCIAL'] as const;
export type ReportChannel = (typeof REPORT_CHANNELS)[number];

/** Adding a sub-channel needs an entry here AND in SOCIAL_SUBCHANNEL_LABEL_KEYS below. */
export const REPORT_CHANNEL_OPTIONS: readonly { value: ReportChannel; labelKey: string }[] = [
  { value: 'PHONE', labelKey: 'supervisor.contactsReport.channelPhone' },
  { value: 'EMAIL', labelKey: 'supervisor.contactsReport.channelEmail' },
  { value: 'SOCIAL', labelKey: 'supervisor.contactsReport.channelSocial' },
];

/** Narrows an untrusted string (e.g. a stale bookmarked URL param) to a valid filter value. */
export function toReportChannel(value: unknown): ReportChannel | '' {
  return (REPORT_CHANNELS as readonly unknown[]).includes(value) ? (value as ReportChannel) : '';
}

/** Maps a row channel (PHONE, EMAIL, SOCIAL, SOCIAL_FACEBOOK, ...) to its filter family. */
export function reportChannelFamily(channel: string | null | undefined): ReportChannel | null {
  if (!channel) return null;
  if (channel === 'SOCIAL' || channel.startsWith('SOCIAL_')) return 'SOCIAL';
  return toReportChannel(channel) || null;
}
