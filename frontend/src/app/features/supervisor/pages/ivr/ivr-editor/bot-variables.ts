import { IvrNodeUI } from '../../../models/ivr.model';

/** Rules of the backend for the VOICEBOT node lists (`BotIvrVariables.java`). */
export const BOT_PREFIX = 'bot_';
export const BOT_MAX_NAMES = 20;
/** `customer_custom_<key>`: a custom field of the calling customer. */
export const CUSTOM_FIELD_PREFIX = 'customer_custom_';
const COLLECTED_KEY = /^[a-z0-9_]{1,40}$/;
const INPUT_NAME = /^[A-Za-z0-9_]{1,40}$/;
const RESERVED_KEYS = ['reason', 'summary'];
const FORBIDDEN_INPUT_PREFIXES = ['voicebot_', BOT_PREFIX, 'customer_', 'cc_', 'system__'];

/** `collected` = `bot_variables`, `input` = `bot_input_variables`. */
export type BotListKind = 'collected' | 'input';

export type BotNameError = 'format' | 'reserved' | 'botPrefix' | 'forbidden' | 'duplicate' | 'max';

/** Names that must never be sent to the bot provider (`bot_input_variables`). */
export function isForbiddenInput(name: string): boolean {
  const lower = name.toLowerCase();
  return FORBIDDEN_INPUT_PREFIXES.some((p) => lower.startsWith(p));
}

export function botNameError(
  kind: BotListKind,
  name: string,
  existing: readonly string[],
): BotNameError | null {
  if (!(kind === 'collected' ? COLLECTED_KEY : INPUT_NAME).test(name)) return 'format';
  if (kind === 'collected') {
    if (RESERVED_KEYS.includes(name)) return 'reserved';
    // Stricter than the backend, which would accept it and create "bot_bot_<key>"
    if (name.startsWith(BOT_PREFIX)) return 'botPrefix';
  } else if (isForbiddenInput(name)) {
    return 'forbidden';
  }
  if (existing.includes(name)) return 'duplicate';
  return existing.length >= BOT_MAX_NAMES ? 'max' : null;
}

/** Names set by the tree itself (`COLLECT_DTMF`, `SET`). */
export function treeVariables(nodes: readonly IvrNodeUI[]): string[] {
  return unique(
    nodes
      .filter((n) => (n.type === 'COLLECT_DTMF' || n.type === 'SET') && n.variable_name)
      .map((n) => n.variable_name!),
  );
}

/** `bot_*` variables the ElevenLabs bot nodes of the tree provide; none without such a node. */
export function botProvidedVariables(nodes: readonly IvrNodeUI[]): string[] {
  const bots = nodes.filter((n) => n.type === 'VOICEBOT');
  if (bots.length === 0) return [];
  const keys = bots.flatMap((n) => n.bot_variables ?? []);
  return unique([...RESERVED_KEYS, ...keys].map((key) => BOT_PREFIX + key));
}

/** `bot_*` names the node reads, limited to the fields its type really uses. */
export function botReferences(node: IvrNodeUI): string[] {
  const hasPrompt = node.type !== 'SET' && node.type !== 'IF' && node.type !== 'SWITCH';
  const comparesValue =
    node.type === 'IF' && node.operator !== 'IS_EMPTY' && node.operator !== 'NOT_EMPTY';
  const templates = [
    hasPrompt ? node.prompt : undefined,
    node.type === 'SET' ? node.value : undefined,
    comparesValue ? node.compare_value : undefined,
  ];
  const names = templates.flatMap((text) =>
    Array.from((text ?? '').matchAll(/\$\{([^${}]*)}/g), (m) => m[1]),
  );
  if ((node.type === 'IF' || node.type === 'SWITCH') && node.variable_name) {
    names.push(node.variable_name);
  }
  return unique(names.filter((name) => name.startsWith(BOT_PREFIX)));
}

/** The backend refuses to save such a node, whatever its type. */
export function usesBotDataAsRegex(node: IvrNodeUI): boolean {
  return node.operator === 'MATCHES_REGEX' && !!node.compare_value?.includes('${' + BOT_PREFIX);
}

export function unique(values: readonly string[]): string[] {
  return [...new Set(values)];
}
