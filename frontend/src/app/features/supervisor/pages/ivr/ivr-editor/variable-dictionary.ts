import { IvrNodeUI, VoicebotMode } from '../../../models/ivr.model';
import { botProvidedVariables, CUSTOM_FIELD_PREFIX, treeVariables } from './bot-variables';

/**
 * `tree` = written by SET / COLLECT_DTMF, `system` = set by the IVR engine, `customer` = data of
 * the calling customer, `bot` = bot data.
 */
export type VariableOrigin = 'tree' | 'system' | 'customer' | 'bot';

export interface VariableEntry {
  name: string;
  origin: VariableOrigin;
  /** Key under `supervisor.ivr.variables.desc`, only for variables defined by the software. */
  description?: string;
  /** The name is only the beginning: the author types the rest. */
  prefix?: boolean;
}

/**
 * Variables defined by the software: one line per variable (`name: description key`), plus the
 * description in `public/i18n`.
 */
const predefined = (
  origin: VariableOrigin,
  descriptions: Record<string, string>,
): VariableEntry[] =>
  Object.entries(descriptions).map(([name, description]) => ({ name, origin, description }));

/** Set by the engine for every call (`CustomerIvrVariables.java`), whatever nodes the tree has. */
export const CUSTOMER_VARIABLES: readonly VariableEntry[] = [
  ...predefined('customer', {
    customer_first_name: 'firstName',
    customer_last_name: 'lastName',
    customer_phone: 'phone',
    customer_email: 'email',
    customer_external_id: 'externalId',
  }),
  // Custom fields differ per customer and there is no list of their keys to offer
  { name: CUSTOM_FIELD_PREFIX, origin: 'customer', description: 'customField', prefix: true },
];

/**
 * Set by `IvrEngineServiceImpl.executeVoicebot` (ASR_NLU path). The other `voicebot_*` session
 * variables (audio, pending response) are internal to the engine and cleared by it.
 */
const ASR_NLU_VARIABLES = predefined('system', {
  voicebot_transcript: 'transcript',
  voicebot_intent: 'intent',
  voicebot_confidence: 'confidence',
  voicebot_turn_number: 'turnNumber',
  voicebot_final_response_text: 'finalResponse',
});

/** `bot_<key>` variables are declared by the tree, so only these two have a description. */
const BOT_DESCRIPTIONS: Record<string, string> = {
  bot_reason: 'botReason',
  bot_summary: 'botSummary',
};

export function treeEntries(nodes: readonly IvrNodeUI[]): VariableEntry[] {
  return treeVariables(nodes).map((name) => ({ name, origin: 'tree' }));
}

/** Every variable a node of the tree can read. A name set by the tree is listed once, as its own. */
export function variableDictionary(
  nodes: readonly IvrNodeUI[],
  mode: VoicebotMode | null,
): VariableEntry[] {
  const entries = treeEntries(nodes);
  if (mode === 'ELEVENLABS_AGENT') {
    entries.push(
      ...botProvidedVariables(nodes).map(
        (name): VariableEntry => ({ name, origin: 'bot', description: BOT_DESCRIPTIONS[name] }),
      ),
    );
  } else if (mode === 'ASR_NLU' && nodes.some((n) => n.type === 'VOICEBOT')) {
    entries.push(...ASR_NLU_VARIABLES);
  }
  entries.push(...CUSTOMER_VARIABLES);
  return entries.filter((e, i) => entries.findIndex((other) => other.name === e.name) === i);
}

export function filterVariables(entries: readonly VariableEntry[], query: string): VariableEntry[] {
  const needle = query.trim().toLowerCase();
  return entries.filter((e) => e.name.toLowerCase().includes(needle));
}

/** `$abc` or `${abc` ending at the caret. */
export interface TemplateToken {
  start: number;
  query: string;
  braced: boolean;
}

const TOKEN = /\$(?:\{([^{}$\n]*)|([\p{L}\p{N}_]*))$/u;

export function templateToken(text: string, caret: number): TemplateToken | null {
  const match = TOKEN.exec(text.slice(0, caret));
  if (!match) return null;
  return { start: match.index, query: match[1] ?? match[2], braced: match[1] !== undefined };
}

/**
 * Replaces the token with `${name}` and puts the caret after `}`. The rest of a reference that is
 * already closed (`${ab|c}`) is replaced too; any other text after the caret stays. A prefix entry
 * leaves the caret before `}`.
 */
export function insertVariable(
  text: string,
  caret: number,
  token: TemplateToken,
  name: string,
  prefix = false,
): { value: string; caret: number } {
  const after = text.slice(caret);
  const closed = token.braced ? /^[\p{L}\p{N}_]*\}/u.exec(after) : null;
  const head = text.slice(0, token.start) + '${' + name + '}';
  return {
    value: head + after.slice(closed?.[0].length ?? 0),
    caret: head.length - (prefix ? 1 : 0),
  };
}
