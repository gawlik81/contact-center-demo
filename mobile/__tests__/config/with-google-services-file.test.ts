import type { ConfigContext, ExpoConfig } from 'expo/config';

import appConfig from '../../app.config';
import {
  ENV_VAR,
  assertGoogleServicesFile,
  googleServicesFileFor,
  googleServicesPath,
} from '../../plugins/withGoogleServicesFile';
import {
  PROJECT_DIR as PROJECT,
  exists,
  join,
  makeTempDir,
  read,
  remove,
  write,
  writePlaceholder,
} from '../support/google-services-files';

const PACKAGES = [
  'com.kmncontactcenter.agent.dev',
  'com.kmncontactcenter.agent.staging',
  'com.kmncontactcenter.agent',
];

let dir: string;
let placeholder: string;

beforeAll(() => {
  dir = makeTempDir();
  placeholder = join(dir, 'google-services.json');
  // The CI step: a fictitious file outside the repository.
  expect(writePlaceholder(placeholder)).toBe(0);
});

afterAll(() => {
  remove(dir);
});

describe('Firebase config of the build (MOB-010, owner decision 2026-12-26)', () => {
  it('the placeholder has a client for every variant and only fictitious values', () => {
    const json = JSON.parse(read(placeholder));
    const packages = json.client.map(
      (c: { client_info: { android_client_info: { package_name: string } } }) =>
        c.client_info.android_client_info.package_name,
    );
    expect(packages).toEqual(expect.arrayContaining(PACKAGES));
    expect(json.project_info.project_number).toBe('000000000000');
    expect(JSON.stringify(json)).toContain('PLACEHOLDER');
    for (const pkg of PACKAGES)
      expect(() => assertGoogleServicesFile(placeholder, pkg)).not.toThrow();
  });

  it('the placeholder script refuses to write inside the repository', () => {
    const inside = join(PROJECT, 'google-services.json');
    expect(writePlaceholder(inside)).not.toBe(0);
    expect(exists(inside)).toBe(false);
  });

  it('fails with a clear message: variable missing, file missing, not JSON, wrong package', () => {
    expect(() => assertGoogleServicesFile(null, PACKAGES[0]!)).toThrow(`${ENV_VAR} is not set`);
    expect(() => assertGoogleServicesFile(join(dir, 'none.json'), PACKAGES[0]!)).toThrow(
      'points to a missing file',
    );
    const notJson = join(dir, 'not.json');
    write(notJson, 'nope');
    expect(() => assertGoogleServicesFile(notJson, PACKAGES[0]!)).toThrow(
      'does not point to a JSON file',
    );
    expect(() => assertGoogleServicesFile(placeholder, 'com.example.other')).toThrow(
      'has no Android client for com.example.other',
    );
  });

  it('the app config points only at an existing file, from the variable', () => {
    expect(googleServicesPath({}, PROJECT)).toBeNull();
    expect(googleServicesFileFor({ [ENV_VAR]: join(dir, 'none.json') }, PROJECT)).toBeUndefined();
    expect(googleServicesFileFor({ [ENV_VAR]: placeholder }, PROJECT)).toBe(placeholder);

    const previous = process.env.CC_GOOGLE_SERVICES_FILE;
    process.env.CC_GOOGLE_SERVICES_FILE = placeholder;
    try {
      const config = appConfig({ config: {}, projectRoot: PROJECT } as ConfigContext) as ExpoConfig;
      expect(config.android?.googleServicesFile).toBe(placeholder);
      expect(JSON.stringify(config.plugins)).toContain('@twilio/voice-react-native-sdk');
    } finally {
      if (previous === undefined) delete process.env.CC_GOOGLE_SERVICES_FILE;
      else process.env.CC_GOOGLE_SERVICES_FILE = previous;
    }
  });

  it('no google-services.json in the project (the real one never enters the repository)', () => {
    expect(exists(join(PROJECT, 'google-services.json'))).toBe(false);
  });
});
