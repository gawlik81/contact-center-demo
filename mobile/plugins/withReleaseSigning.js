const { withAppBuildGradle } = require('expo/config-plugins');

// Release signing with the upload key, read by Gradle from the environment at build time (MOB-005).
// The CI release workflow decodes the keystore from GitHub Secrets into a temporary file and sets
// CC_UPLOAD_*; nothing secret is written into app/build.gradle or the repository. Without
// CC_UPLOAD_STORE_FILE the release build keeps the debug key of the Expo template (test build only).
const MARKER = '// withReleaseSigning';

const SIGNING_SETUP = `${MARKER}: upload key from CC_UPLOAD_* (CI secrets); unset = debug key, test build only
def ccUploadSigning = System.getenv('CC_UPLOAD_STORE_FILE') ? [
    storeFile    : System.getenv('CC_UPLOAD_STORE_FILE'),
    storePassword: System.getenv('CC_UPLOAD_STORE_PASSWORD'),
    keyAlias     : System.getenv('CC_UPLOAD_KEY_ALIAS'),
    keyPassword  : System.getenv('CC_UPLOAD_KEY_PASSWORD'),
] : null
ccUploadSigning?.each { name, value ->
    if (!value) throw new GradleException("withReleaseSigning: CC_UPLOAD_STORE_FILE is set but \${name} is empty")
}
`;

const RELEASE_SIGNING_CONFIG = `
        if (ccUploadSigning) {
            release {
                storeFile file(ccUploadSigning.storeFile)
                storePassword ccUploadSigning.storePassword
                keyAlias ccUploadSigning.keyAlias
                keyPassword ccUploadSigning.keyPassword
            }
        }`;

const RELEASE_SIGNING_SELECTION =
  'signingConfig ccUploadSigning ? signingConfigs.release : signingConfigs.debug';

function replaceOnce(contents, pattern, replacement, what) {
  const updated = contents.replace(pattern, replacement);
  if (updated === contents) {
    throw new Error(`withReleaseSigning: ${what} not found in app/build.gradle`);
  }
  return updated;
}

/** app/build.gradle with the release signing driven by CC_UPLOAD_*; idempotent. */
function applyReleaseSigning(contents) {
  if (contents.includes(MARKER)) return contents;
  let updated = replaceOnce(
    contents,
    /^android \{$/m,
    `${SIGNING_SETUP}\nandroid {`,
    '"android {"',
  );
  updated = replaceOnce(
    updated,
    /^(\s*signingConfigs \{)$/m,
    `$1${RELEASE_SIGNING_CONFIG}`,
    '"signingConfigs {"',
  );
  updated = replaceOnce(
    updated,
    /(buildTypes \{[\s\S]*?\brelease \{[\s\S]*?)signingConfig signingConfigs\.debug/,
    `$1${RELEASE_SIGNING_SELECTION}`,
    'the debug signingConfig of the release build type',
  );
  return updated;
}

function withReleaseSigning(config) {
  return withAppBuildGradle(config, (cfg) => {
    cfg.modResults.contents = applyReleaseSigning(cfg.modResults.contents);
    return cfg;
  });
}

module.exports = withReleaseSigning;
module.exports.applyReleaseSigning = applyReleaseSigning;
module.exports.MARKER = MARKER;
