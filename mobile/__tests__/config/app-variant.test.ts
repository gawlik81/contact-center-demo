import { APP_NAME as HEADER_APP_NAME } from '@/shared/config/brand';

import {
  APP_NAME,
  resolveApiBaseUrl,
  resolveAppVariant,
  resolveBuildArchs,
  resolveVariant,
} from '../../config/app-variant';

describe('resolveVariant', () => {
  it('defaults to development and accepts the known variants', () => {
    expect(resolveVariant(undefined)).toBe('development');
    expect(resolveVariant(' ')).toBe('development');
    expect(resolveVariant('staging')).toBe('staging');
    expect(resolveVariant('production')).toBe('production');
  });

  it.each(['qa', 'Production', 'toString', '__proto__'])('refuses %s', (value) => {
    expect(() => resolveVariant(value)).toThrow(/APP_VARIANT/);
  });
});

describe('resolveApiBaseUrl', () => {
  it('uses the local backend in development by default', () => {
    expect(resolveApiBaseUrl('development', undefined)).toBe('http://localhost:8080');
  });

  it.each(['http://localhost:8080', 'http://127.0.0.1:8080', 'http://10.0.2.2:8080'])(
    'allows cleartext to %s in development (adb reverse, emulator host)',
    (url) => {
      expect(resolveApiBaseUrl('development', url)).toBe(url);
    },
  );

  it('normalizes the scheme and host case of a dev URL', () => {
    expect(resolveApiBaseUrl('development', 'HTTP://LOCALHOST:8080')).toBe('http://localhost:8080');
  });

  it('normalizes an https origin with a trailing slash', () => {
    expect(resolveApiBaseUrl('staging', 'https://cc.example.com/')).toBe('https://cc.example.com');
  });

  it.each([
    ['development', 'http://cc.example.com', /https/],
    ['development', 'http://localhost.evil.com', /https/],
    ['development', 'http://localhost@evil.com', /https/],
    ['development', 'http://user@localhost:8080', /credentials/],
    ['development', 'http://[::1]:8080', /IPv6/],
    ['production', 'https://[2001:db8::1]', /IPv6/],
    ['staging', 'http://cc.example.com', /https/],
    ['production', 'http://cc.example.com', /https/],
    ['staging', 'http://localhost:8080', /https/],
    ['production', 'ws://cc.example.com', /https/],
    ['production', 'https://cc.example.com/api', /without a path/],
    ['production', 'https://cc.example.com?x=1', /without a path/],
    ['production', 'https://user:secret@cc.example.com', /credentials/],
    ['production', 'not a url', /not a valid URL/],
    ['staging', undefined, /required/],
    ['production', '', /required/],
  ] as const)('refuses %s with %p', (variant, url, message) => {
    expect(() => resolveApiBaseUrl(variant, url)).toThrow(message);
  });
});

describe('resolveBuildArchs', () => {
  it('builds arm64 unless told otherwise', () => {
    expect(resolveBuildArchs(undefined)).toEqual(['arm64-v8a']);
    expect(resolveBuildArchs(' , ')).toEqual(['arm64-v8a']);
    expect(resolveBuildArchs('arm64-v8a, x86_64')).toEqual(['arm64-v8a', 'x86_64']);
  });
});

describe('resolveAppVariant', () => {
  it('gives the development package, launcher name and scheme', () => {
    expect(resolveAppVariant({})).toEqual({
      variant: 'development',
      name: 'KMN Agent (dev)',
      androidPackage: 'com.kmncontactcenter.agent.dev',
      scheme: 'kmnagentdev',
      apiBaseUrl: 'http://localhost:8080',
      buildArchs: ['arm64-v8a'],
    });
  });

  it('gives the staging and production identities', () => {
    const env = { CC_API_BASE_URL: 'https://cc.example.com' };

    expect(resolveAppVariant({ ...env, APP_VARIANT: 'staging' })).toMatchObject({
      name: 'KMN Agent (staging)',
      androidPackage: 'com.kmncontactcenter.agent.staging',
      scheme: 'kmnagentstaging',
    });
    expect(resolveAppVariant({ ...env, APP_VARIANT: 'production' })).toMatchObject({
      name: 'KMN Agent',
      androidPackage: 'com.kmncontactcenter.agent',
      scheme: 'kmnagent',
    });
  });
});

describe('APP_NAME', () => {
  it('is the same in the launcher label and the in-app header', () => {
    expect(HEADER_APP_NAME).toBe(APP_NAME);
  });
});
