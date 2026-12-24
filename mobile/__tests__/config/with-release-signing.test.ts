import { MARKER, applyReleaseSigning } from '../../plugins/withReleaseSigning';

// Excerpt of the Expo 58 template app/build.gradle (signing and build types).
const BUILD_GRADLE = [
  'apply plugin: "com.android.application"',
  '',
  'android {',
  '    signingConfigs {',
  '        debug {',
  "            storeFile file('debug.keystore')",
  "            storePassword 'android'",
  "            keyAlias 'androiddebugkey'",
  "            keyPassword 'android'",
  '        }',
  '    }',
  '    buildTypes {',
  '        debug {',
  '            signingConfig signingConfigs.debug',
  '        }',
  '        release {',
  '            // Caution! In production, you need to generate your own keystore file.',
  '            signingConfig signingConfigs.debug',
  '            minifyEnabled enableMinifyInReleaseBuilds',
  '        }',
  '    }',
  '}',
].join('\n');

const SELECTION = 'signingConfig ccUploadSigning ? signingConfigs.release : signingConfigs.debug';

describe('applyReleaseSigning', () => {
  const result = applyReleaseSigning(BUILD_GRADLE);

  it('reads the upload key from the environment before the android block', () => {
    expect(result).toContain(`${MARKER}:`);
    expect(result).toContain("def ccUploadSigning = System.getenv('CC_UPLOAD_STORE_FILE') ? [");
    expect(result.indexOf('def ccUploadSigning')).toBeLessThan(result.indexOf('android {'));
  });

  it('adds a release signing config only when the upload key is configured', () => {
    expect(result).toMatch(
      /signingConfigs \{\n {8}if \(ccUploadSigning\) \{\n {12}release \{\n {16}storeFile file\(ccUploadSigning\.storeFile\)/,
    );
  });

  it('switches only the release build type to the upload key', () => {
    const [, buildTypes] = result.split('    buildTypes {');
    const [debugType, releaseType] = buildTypes.split('        release {');

    expect(debugType).toContain('signingConfig signingConfigs.debug');
    expect(debugType).not.toContain(SELECTION);
    expect(releaseType).toContain(SELECTION);
    expect(releaseType).not.toMatch(/^\s*signingConfig signingConfigs\.debug$/m);
  });

  it('never writes the values of CC_UPLOAD_* into the file (Gradle reads them at build time)', () => {
    const sentinels = {
      CC_UPLOAD_STORE_FILE: '/tmp/sentinel-store-file.jks',
      CC_UPLOAD_STORE_PASSWORD: 'sentinel-store-password',
      CC_UPLOAD_KEY_ALIAS: 'sentinel-key-alias',
      CC_UPLOAD_KEY_PASSWORD: 'sentinel-key-password',
    };
    const saved = { ...process.env };
    Object.assign(process.env, sentinels);
    try {
      const generated = applyReleaseSigning(BUILD_GRADLE);

      for (const [name, value] of Object.entries(sentinels)) {
        expect(generated).not.toContain(value);
        expect(generated).toContain(`System.getenv('${name}')`);
      }
    } finally {
      process.env = saved;
    }
  });

  it('is idempotent (prebuild runs it on every build)', () => {
    expect(applyReleaseSigning(result)).toBe(result);
  });

  it('fails loudly when the template changed', () => {
    expect(() => applyReleaseSigning('android {\n}\n')).toThrow(/"signingConfigs \{" not found/);
    expect(() =>
      applyReleaseSigning(
        BUILD_GRADLE.replace('signingConfig signingConfigs.debug\n            minify', 'minify'),
      ),
    ).toThrow(/release build type not found/);
  });
});
