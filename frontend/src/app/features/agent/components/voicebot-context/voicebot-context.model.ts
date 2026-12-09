import { ContactEventResponse } from '../../../../core/models/contact.model';

export interface VoicebotDataField {
  /** Original key, unique within the object. */
  key: string;
  label: string;
  value: string;
}

/**
 * What the bot left for the agent (metadata of the VOICEBOT stage, BE-306 / BE-308). Every string
 * comes from an LLM and from what the caller said: render it as text only.
 */
export type VoicebotContext =
  | { kind: 'handoff'; reason: string; summary: string; fields: VoicebotDataField[] }
  /** The bot failed and the call was queued without any handoff data. */
  | { kind: 'fallback' };

/** Context of the latest ElevenLabs VOICEBOT stage that has something to say, else null. */
export function toVoicebotContext(events: ContactEventResponse[]): VoicebotContext | null {
  let latest: { startedAt: number; metadata: Record<string, unknown> } | null = null;
  for (const event of events) {
    const metadata: Record<string, unknown> = event.metadata ?? {};
    if (event.stage !== 'VOICEBOT' || metadata['bot_provider'] !== 'ELEVENLABS') continue;
    if (!('handoff_reason' in metadata) && metadata['outcome'] !== 'FALLBACK') continue;
    const startedAt = Date.parse(event.startedAt) || 0;
    if (!latest || startedAt >= latest.startedAt) latest = { startedAt, metadata };
  }
  if (!latest) return null;

  const { metadata } = latest;
  if (!('handoff_reason' in metadata)) return { kind: 'fallback' };
  return {
    kind: 'handoff',
    reason: text(metadata['handoff_reason']),
    summary: text(metadata['handoff_summary']),
    fields: fields(metadata['collected_data']),
  };
}

function text(value: unknown): string {
  if (typeof value === 'string') return value.trim();
  return typeof value === 'number' || typeof value === 'boolean' ? String(value) : '';
}

function fields(data: unknown): VoicebotDataField[] {
  if (!data || typeof data !== 'object' || Array.isArray(data)) return [];
  return Object.entries(data)
    .map(([key, raw]) => ({ key, label: label(key), value: text(raw) }))
    .filter((field) => field.value !== '');
}

/** Keys are free-form (tool configuration and LLM): `numer_zamowienia` -> `Numer zamowienia`. */
function label(key: string): string {
  const spaced = key.replace(/_+/g, ' ').trim() || key;
  return spaced.charAt(0).toUpperCase() + spaced.slice(1);
}
