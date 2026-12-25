import { decodeUtf8, encodeUtf8, installTextCodecIfMissing } from '@/services/realtime/text-codec';

const SAMPLES = [
  '',
  'CONNECT\naccept-version:1.2\n\n\0',
  'Zażółć gęślą jaźń — Żółta Łódź',
  'Привіт, світ',
  'Grüße 😀 𝄞',
];

describe('text-codec', () => {
  it.each(SAMPLES)('encodes and decodes like the platform codec: %j', (text) => {
    const bytes = encodeUtf8(text);

    expect(Array.from(bytes)).toEqual(Array.from(new TextEncoder().encode(text)));
    expect(decodeUtf8(bytes)).toBe(text);
  });

  it('replaces lone surrogates and malformed bytes with U+FFFD, as the WHATWG codec', () => {
    expect(decodeUtf8(encodeUtf8('a\ud800b'))).toBe('a\ufffdb');
    const malformed = new Uint8Array([0x61, 0xc3, 0x28, 0xe2, 0x82, 0xf0, 0x9f, 0x98]);
    expect(decodeUtf8(malformed)).toBe(new TextDecoder().decode(malformed));
    const overlong = new Uint8Array([0xc0, 0xaf, 0xed, 0xa0, 0x80]);
    expect(decodeUtf8(overlong)).toBe(new TextDecoder().decode(overlong));
  });

  it('decodes long texts (chunked String.fromCharCode)', () => {
    const text = 'ąę'.repeat(10_000);
    expect(decodeUtf8(encodeUtf8(text))).toBe(text);
  });

  it('installs only the missing globals, never replacing a native one', () => {
    const native = { TextEncoder, TextDecoder } as Record<string, unknown>;
    expect(installTextCodecIfMissing(native)).toEqual([]);
    expect(native.TextDecoder).toBe(TextDecoder);

    const bare: Record<string, unknown> = { TextEncoder };
    expect(installTextCodecIfMissing(bare)).toEqual(['TextDecoder']);
    const Decoder = bare.TextDecoder as new () => { decode(input?: ArrayBufferView): string };
    expect(new Decoder().decode(new TextEncoder().encode('Łódź'))).toBe('Łódź');
    expect(new Decoder().decode()).toBe('');

    const empty: Record<string, unknown> = {};
    expect(installTextCodecIfMissing(empty)).toEqual(['TextEncoder', 'TextDecoder']);
    const Encoder = empty.TextEncoder as new () => { encode(input?: string): Uint8Array };
    expect(Array.from(new Encoder().encode('ż'))).toEqual([0xc5, 0xbc]);
  });
});
