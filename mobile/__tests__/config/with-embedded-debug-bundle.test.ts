import { MARKER, embedDebugBundle } from '../../plugins/withEmbeddedDebugBundle';

const BUILD_GRADLE = [
  'apply plugin: "com.android.application"',
  '',
  'react {',
  '    entryFile = file(["node", "-e", "..."].execute(null, rootDir).text.trim())',
  '    // debuggableVariants = ["liteDebug", "prodDebug"]',
  '}',
  '',
  'android {',
  '}',
].join('\n');

describe('embedDebugBundle', () => {
  it('adds the marker as the first line of the react block', () => {
    const result = embedDebugBundle(BUILD_GRADLE);

    expect(result).toContain(`react {\n    ${MARKER}\n    entryFile`);
    expect(result.split(MARKER)).toHaveLength(2);
  });

  it('is idempotent (prebuild runs it on every build)', () => {
    const once = embedDebugBundle(BUILD_GRADLE);

    expect(embedDebugBundle(once)).toBe(once);
  });

  it('fails loudly when the template has no react block', () => {
    expect(() => embedDebugBundle('android {\n}\n')).toThrow(/"react \{" block not found/);
  });
});
