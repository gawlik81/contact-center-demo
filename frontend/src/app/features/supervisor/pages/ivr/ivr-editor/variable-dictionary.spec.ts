import en from '../../../../../../../public/i18n/en.json';
import { IvrNodeUI } from '../../../models/ivr.model';
import {
  filterVariables,
  insertVariable,
  templateToken,
  variableDictionary,
} from './variable-dictionary';

const node = (partial: Partial<IvrNodeUI>): IvrNodeUI =>
  ({ node_id: 'n', options: [], x: 0, y: 0, ...partial }) as IvrNodeUI;

describe('variableDictionary', () => {
  const nodes = [
    node({ type: 'SET', variable_name: 'order' }),
    node({ type: 'COLLECT_DTMF', variable_name: 'pin' }),
    node({ type: 'SET', variable_name: 'order' }),
    node({ type: 'VOICEBOT', bot_variables: ['city'] }),
  ];
  const customer = [
    'customer:customer_first_name',
    'customer:customer_last_name',
    'customer:customer_phone',
    'customer:customer_email',
    'customer:customer_external_id',
    'customer:customer_custom_',
  ];
  const listed = (mode: 'ASR_NLU' | 'ELEVENLABS_AGENT' | null, from = nodes) =>
    variableDictionary(from, mode).map((e) => `${e.origin}:${e.name}`);

  it('adds what the engine sets on the Whisper path, never its internal variables', () => {
    expect(listed('ASR_NLU')).toEqual([
      'tree:order',
      'tree:pin',
      'system:voicebot_transcript',
      'system:voicebot_intent',
      'system:voicebot_confidence',
      'system:voicebot_turn_number',
      'system:voicebot_final_response_text',
      ...customer,
    ]);
  });

  it('adds bot data on the ElevenLabs path', () => {
    expect(listed('ELEVENLABS_AGENT')).toEqual([
      'tree:order',
      'tree:pin',
      'bot:bot_reason',
      'bot:bot_summary',
      'bot:bot_city',
      ...customer,
    ]);
  });

  it('always has customer data, bot variables only with a VOICEBOT node and a known bot', () => {
    expect(listed(null)).toEqual(['tree:order', 'tree:pin', ...customer]);
    expect(listed('ASR_NLU', [])).toEqual(customer);
    expect(listed('ELEVENLABS_AGENT', nodes.slice(0, 1))).toEqual(['tree:order', ...customer]);
  });

  it('describes every variable defined by the software', () => {
    const described = variableDictionary(nodes, 'ASR_NLU').filter((e) => e.origin !== 'tree');
    for (const entry of described) {
      expect(Object.keys(en.supervisor.ivr.variables.desc)).toContain(entry.description);
    }
  });

  it('lists a name once, as the one the tree sets', () => {
    const own = [...nodes, node({ type: 'SET', variable_name: 'customer_email' })];
    expect(listed('ASR_NLU', own).filter((e) => e.endsWith(':customer_email'))).toEqual([
      'tree:customer_email',
    ]);
  });

  it('filters by any part of the name, ignoring case', () => {
    const found = filterVariables(variableDictionary(nodes, 'ASR_NLU'), 'INTE');
    expect(found.map((e) => e.name)).toEqual(['voicebot_intent']);
  });
});

describe('templateToken and insertVariable', () => {
  /** `|` marks the caret. */
  function insert(marked: string): string | null {
    const caret = marked.indexOf('|');
    const text = marked.replace('|', '');
    const token = templateToken(text, caret);
    if (!token) return null;
    const result = insertVariable(text, caret, token, 'order');
    return result.value.slice(0, result.caret) + '|' + result.value.slice(result.caret);
  }

  it.each([
    ['$|', '${order}|'],
    ['${|', '${order}|'],
    ['a $or| z', 'a ${order}| z'],
    ['a ${or| z', 'a ${order}| z'],
    ['${|}', '${order}|'],
    ['${or|d} z', '${order}| z'],
    ['${|hello', '${order}|hello'],
    ['${a} ${|', '${a} ${order}|'],
    ['numer ${zamów|', 'numer ${order}|'],
  ])('%s -> %s', (before, after) => {
    expect(insert(before)).toBe(after);
  });

  it.each(['|', 'abc|', '${a}|', '$ 5|'])('no token in %s', (text) => {
    expect(insert(text)).toBeNull();
  });
});
