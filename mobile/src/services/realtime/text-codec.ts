/**
 * `@stomp/stompjs` encodes and decodes every frame with `TextEncoder` / `TextDecoder`. Hermes
 * ships `TextEncoder`; `TextDecoder` depends on the engine build, so a minimal UTF-8 pair is
 * installed only where a global is missing (never replacing a native one). STOMP on `/ws-native`
 * is UTF-8 only, so no other encoding is supported.
 */

const REPLACEMENT = 0xfffd;

/** UTF-8 bytes of `text`; lone surrogates become U+FFFD, as in the WHATWG encoder. */
export function encodeUtf8(text: string): Uint8Array<ArrayBuffer> {
  const bytes: number[] = [];
  for (let i = 0; i < text.length; i++) {
    let code = text.charCodeAt(i);
    if (code >= 0xd800 && code <= 0xdbff) {
      const next = i + 1 < text.length ? text.charCodeAt(i + 1) : 0;
      if (next >= 0xdc00 && next <= 0xdfff) {
        code = 0x10000 + ((code - 0xd800) << 10) + (next - 0xdc00);
        i++;
      } else {
        code = REPLACEMENT;
      }
    } else if (code >= 0xdc00 && code <= 0xdfff) {
      code = REPLACEMENT;
    }
    if (code < 0x80) bytes.push(code);
    else if (code < 0x800) bytes.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f));
    else if (code < 0x10000) {
      bytes.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
    } else {
      bytes.push(
        0xf0 | (code >> 18),
        0x80 | ((code >> 12) & 0x3f),
        0x80 | ((code >> 6) & 0x3f),
        0x80 | (code & 0x3f),
      );
    }
  }
  return new Uint8Array(bytes);
}

/**
 * Text of UTF-8 `bytes`; each maximal invalid subpart becomes one U+FFFD (the WHATWG decoder
 * algorithm, non-fatal like the default `TextDecoder`).
 */
export function decodeUtf8(bytes: Uint8Array): string {
  const units: number[] = [];
  let out = '';
  let needed = 0;
  let seen = 0;
  let code = 0;
  let lower = 0x80;
  let upper = 0xbf;
  const emit = (point: number) => {
    if (point >= 0x10000) {
      const offset = point - 0x10000;
      units.push(0xd800 + (offset >> 10), 0xdc00 + (offset & 0x3ff));
    } else {
      units.push(point);
    }
    if (units.length >= 4096) {
      out += String.fromCharCode(...units);
      units.length = 0;
    }
  };
  for (let i = 0; i < bytes.length; i++) {
    const byte = bytes[i]!;
    if (needed === 0) {
      if (byte <= 0x7f) {
        emit(byte);
      } else if (byte >= 0xc2 && byte <= 0xdf) {
        needed = 1;
        code = byte & 0x1f;
      } else if (byte >= 0xe0 && byte <= 0xef) {
        if (byte === 0xe0) lower = 0xa0;
        if (byte === 0xed) upper = 0x9f;
        needed = 2;
        code = byte & 0x0f;
      } else if (byte >= 0xf0 && byte <= 0xf4) {
        if (byte === 0xf0) lower = 0x90;
        if (byte === 0xf4) upper = 0x8f;
        needed = 3;
        code = byte & 0x07;
      } else {
        emit(REPLACEMENT);
      }
      continue;
    }
    if (byte < lower || byte > upper) {
      // The sequence so far is one error; this byte starts over.
      needed = seen = code = 0;
      lower = 0x80;
      upper = 0xbf;
      emit(REPLACEMENT);
      i--;
      continue;
    }
    lower = 0x80;
    upper = 0xbf;
    code = (code << 6) | (byte & 0x3f);
    if (++seen === needed) {
      emit(code);
      needed = seen = code = 0;
    }
  }
  if (needed !== 0) emit(REPLACEMENT);
  return out + String.fromCharCode(...units);
}

class Utf8TextEncoder {
  readonly encoding = 'utf-8';
  encode(input = ''): Uint8Array<ArrayBuffer> {
    return encodeUtf8(String(input));
  }
}

class Utf8TextDecoder {
  readonly encoding = 'utf-8';
  decode(input?: ArrayBuffer | ArrayBufferView): string {
    if (input === undefined) return '';
    const bytes = ArrayBuffer.isView(input)
      ? new Uint8Array(input.buffer, input.byteOffset, input.byteLength)
      : new Uint8Array(input);
    return decodeUtf8(bytes);
  }
}

/** Installs the missing globals; returns which ones were installed (for tests). */
export function installTextCodecIfMissing(
  target: Record<string, unknown> = globalThis as unknown as Record<string, unknown>,
): string[] {
  const installed: string[] = [];
  if (typeof target.TextEncoder !== 'function') {
    target.TextEncoder = Utf8TextEncoder;
    installed.push('TextEncoder');
  }
  if (typeof target.TextDecoder !== 'function') {
    target.TextDecoder = Utf8TextDecoder;
    installed.push('TextDecoder');
  }
  return installed;
}
