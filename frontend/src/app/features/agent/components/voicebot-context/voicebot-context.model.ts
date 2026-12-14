import { ContactEventResponse, HandoverDataResponse } from '../../../../core/models/contact.model';

export interface VoicebotDataField {
  /** Variable name as the tenant defined it; shown as is, unique within its group. */
  key: string;
  value: string;
}

/** What the panel shows: the bot stage of the contact merged with the stored handover data. */
export interface HandoverContext {
  reason: string;
  summary: string;
  ivrFields: VoicebotDataField[];
  botFields: VoicebotDataField[];
  /** The bot failed and the call was queued without its handoff. */
  fallback: boolean;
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
    .map(([key, raw]) => ({ key, value: text(raw) }))
    .filter((field) => field.value !== '');
}

/**
 * Merges the bot stage with `GET /contacts/{id}/handover-data` (BE-345); null = nothing to show.
 * The stored data wins: it is sanitised and includes what was captured before a transfer.
 * Bot variables and `collected_data` of the same name (any case) are one field.
 */
export function toHandoverContext(
  bot: VoicebotContext | null,
  data: HandoverDataResponse | null,
): HandoverContext | null {
  const handoff = bot?.kind === 'handoff' ? bot : null;
  const botFields = new Map<string, VoicebotDataField>();
  for (const field of [...(handoff?.fields ?? []), ...fields(data?.botVariables)]) {
    botFields.set(field.key.toLowerCase(), field);
  }
  const context: HandoverContext = {
    reason: text(data?.reason) || (handoff?.reason ?? ''),
    summary: text(data?.summary) || (handoff?.summary ?? ''),
    ivrFields: fields(data?.ivrVariables),
    botFields: [...botFields.values()],
    fallback: bot?.kind === 'fallback',
  };
  const hasData =
    context.reason || context.summary || context.ivrFields.length || context.botFields.length;
  return bot || hasData ? context : null;
}
