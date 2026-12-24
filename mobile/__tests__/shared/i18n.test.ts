import { describeApiError } from '@/shared/i18n/api-error-message';
import i18n, { resolveDeviceLanguage, resources } from '@/shared/i18n';
import {
  HttpError,
  InvalidResponseError,
  NetworkError,
  ProblemCode,
  TimeoutError,
} from '@/services/api';

function keys(value: unknown, prefix = ''): string[] {
  if (typeof value !== 'object' || value === null) return [prefix];
  return Object.entries(value).flatMap(([key, child]) =>
    keys(child, prefix ? `${prefix}.${key}` : key),
  );
}

function placeholders(text: string): string[] {
  return [...text.matchAll(/\{\{(\w+)\}\}/g)].map((m) => m[1] ?? '').sort();
}

describe('translations', () => {
  const plKeys = keys(resources.pl.translation).sort();

  it.each(['en', 'de', 'uk'] as const)('%s has exactly the Polish keys', (language) => {
    expect(keys(resources[language].translation).sort()).toEqual(plKeys);
  });

  it.each(['en', 'de', 'uk'] as const)('%s keeps the placeholders of every text', (language) => {
    for (const key of plKeys) {
      const text = (lang: string) => i18n.getResource(lang, 'translation', key) as string;
      // The key goes along so a failure names the text.
      expect([key, placeholders(text(language))]).toEqual([key, placeholders(text('pl'))]);
    }
  });

  it('has no empty texts', () => {
    for (const language of Object.keys(resources)) {
      for (const key of plKeys) {
        expect((i18n.getResource(language, 'translation', key) as string).trim()).not.toBe('');
      }
    }
  });
});

describe('resolveDeviceLanguage', () => {
  it('takes the first supported device language, else Polish', () => {
    expect(resolveDeviceLanguage([{ languageCode: 'fr' }, { languageCode: 'de' }])).toBe('de');
    expect(resolveDeviceLanguage([{ languageCode: 'uk' }])).toBe('uk');
    expect(resolveDeviceLanguage([{ languageCode: 'fr' }, { languageCode: null }])).toBe('pl');
    expect(resolveDeviceLanguage([])).toBe('pl');
  });
});

describe('describeApiError', () => {
  const http = (status: number, problem: Record<string, unknown> | null = null, retry = null) =>
    new HttpError('GET', '/api/x', status, problem, retry);

  it.each([
    [new NetworkError('GET', '/api/x', new Error('x')), 'errors.network'],
    [new TimeoutError('GET', '/api/x', 1000), 'errors.timeout'],
    [new InvalidResponseError('GET', '/api/x', 200), 'errors.unexpected'],
    [http(401), 'errors.sessionExpired'],
    [http(403), 'errors.forbidden'],
    [http(403, { code: ProblemCode.MOBILE_APP_DISABLED }), 'errors.mobileAppDisabled'],
    [http(404), 'errors.notFound'],
    [http(422, { errors: { email: 'x' } }), 'errors.validation'],
    [http(422, { type: 'https://contactcenter.io/errors/validation-failed' }), 'errors.validation'],
    [
      http(422, { type: 'https://contactcenter.io/errors/resource-limit-exceeded', limit: 5 }),
      'errors.unexpected',
    ],
    [http(422, { errors: {} }), 'errors.unexpected'],
    [http(422), 'errors.unexpected'],
    [http(429), 'errors.rateLimitedLater'],
    [http(503), 'errors.server'],
    [http(409), 'errors.unexpected'],
    [new Error('boom'), 'errors.unexpected'],
  ])('maps %p to %s', (error, key) => {
    expect(describeApiError(error).key).toBe(key);
  });

  it('passes the wait time of a 429', () => {
    const error = new HttpError('POST', '/api/auth/mfa/verify', 429, null, 30);

    expect(describeApiError(error)).toEqual({ key: 'errors.rateLimited', params: { seconds: 30 } });
  });
});
