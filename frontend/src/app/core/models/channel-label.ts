import { REPORT_CHANNEL_OPTIONS, reportChannelFamily } from './report-channel.model';

/** Adding a sub-channel needs an entry here AND in REPORT_CHANNEL_OPTIONS if it becomes a filter. */
const SOCIAL_SUBCHANNEL_LABEL_KEYS: Readonly<Record<string, string>> = {
  SOCIAL_FACEBOOK: 'supervisor.contactsReport.channelFacebook',
  SOCIAL_INSTAGRAM: 'supervisor.contactsReport.channelInstagram',
  SOCIAL_WHATSAPP: 'supervisor.contactsReport.channelWhatsapp',
};

/**
 * i18n key for a row channel label: a known social sub-channel gets its own name (Facebook,
 * Instagram, WhatsApp), any other channel falls back to its filter family label, or null when
 * the channel is unknown (callers then show the raw value).
 */
export function reportChannelLabelKey(channel: string | null | undefined): string | null {
  if (!channel) return null;
  const own = SOCIAL_SUBCHANNEL_LABEL_KEYS[channel];
  if (own) return own;
  const family = reportChannelFamily(channel);
  return REPORT_CHANNEL_OPTIONS.find((o) => o.value === family)?.labelKey ?? null;
}

/**
 * Human label for a contact channel outside the reports (history lists, detail modals). Prefers
 * the caller's own i18n namespace (`<namespace>.<CHANNEL>`), then the shared report label
 * (Facebook, Instagram, WhatsApp, ...), and finally shows the raw value instead of an i18n key.
 *
 * Relies on Transloco's behaviour for a missing key: `translate()` returns the key itself, so
 * "result equals the key" means "no translation".
 */
export function resolveChannelLabel(
  translate: (key: string) => string,
  channel: string,
  namespace: string,
): string {
  const ownKey = `${namespace}.${channel}`;
  const own = translate(ownKey);
  if (own && own !== ownKey) return own;
  const sharedKey = reportChannelLabelKey(channel);
  if (sharedKey) {
    const shared = translate(sharedKey);
    if (shared && shared !== sharedKey) return shared;
  }
  return channel;
}
