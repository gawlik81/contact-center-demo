import { HttpErrorResponse } from '@angular/common/http';
import { isChunkLoadError } from './chunk-load-error';

describe('isChunkLoadError', () => {
  it.each([
    ['Chromium', 'Failed to fetch dynamically imported module: https://x/chunk-ABC.js'],
    ['Firefox', 'error loading dynamically imported module: https://x/chunk-ABC.js'],
    ['Safari', 'Importing a module script failed.'],
    ['MIME', 'Failed to load module script: Expected a JavaScript module but got text/html'],
    [
      'Chromium MIME',
      'Failed to load module script: Expected a JavaScript module script but the server responded with a MIME type of "text/html". Strict MIME type checking is enforced for module scripts per HTML spec.',
    ],
    ['webpack', 'Loading chunk 12 failed.'],
    ['webpack css', 'Loading CSS chunk 3 failed.'],
    ['name in text', 'ChunkLoadError: boom'],
  ])('matches %s message', (_browser, message) => {
    expect(isChunkLoadError(new TypeError(message))).toBe(true);
    expect(isChunkLoadError(message)).toBe(true);
  });

  it('matches by error name', () => {
    const e = new Error('x');
    e.name = 'ChunkLoadError';
    expect(isChunkLoadError(e)).toBe(true);
  });

  it('unwraps cause and rejection', () => {
    const inner = new TypeError('Failed to fetch dynamically imported module: u');
    expect(isChunkLoadError(new Error('wrapper', { cause: inner }))).toBe(true);
    expect(isChunkLoadError({ rejection: inner })).toBe(true);
  });

  it.each([
    ['plain TypeError', new TypeError('Cannot read properties of undefined')],
    ['http fetch failure', new TypeError('Failed to fetch')],
    ['http error response', { message: 'Http failure response for /api: 500' }],
    ['null', null],
    ['undefined', undefined],
    ['number', 42],
    ['empty string', ''],
  ])('does not match %s', (_n, value) => {
    expect(isChunkLoadError(value)).toBe(false);
  });

  it('never treats an HttpErrorResponse as a chunk-load error, even with a matching body', () => {
    const body = 'Failed to fetch dynamically imported module';
    expect(isChunkLoadError(new HttpErrorResponse({ status: 500, error: body }))).toBe(false);
    expect(isChunkLoadError({ error: body })).toBe(false);
  });

  it('survives cyclic causes', () => {
    const a: { cause?: unknown } = {};
    a.cause = a;
    expect(isChunkLoadError(a)).toBe(false);
  });
});
