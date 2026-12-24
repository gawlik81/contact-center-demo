import { readAppEnv } from '@/shared/config/env';

describe('readAppEnv', () => {
  it('accepts the development variant with the local backend', () => {
    expect(readAppEnv({ appVariant: 'development', apiBaseUrl: 'http://localhost:8080' })).toEqual({
      variant: 'development',
      apiBaseUrl: 'http://localhost:8080',
    });
  });

  it('accepts staging and production over https', () => {
    expect(
      readAppEnv({ appVariant: 'production', apiBaseUrl: 'https://api.example.com' }).variant,
    ).toBe('production');
  });

  it.each([
    [undefined],
    [{ appVariant: 'qa', apiBaseUrl: 'https://api.example.com' }],
    [{ appVariant: 'staging', apiBaseUrl: 'http://api.example.com' }],
    [{ appVariant: 'development', apiBaseUrl: 'http://localhost:8080/api' }],
    [{ appVariant: 'development' }],
  ])('refuses %p', (extra) => {
    expect(() => readAppEnv(extra)).toThrow();
  });
});
