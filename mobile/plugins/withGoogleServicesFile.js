const fs = require('node:fs');
const path = require('node:path');

const { withDangerousMod } = require('expo/config-plugins');

/**
 * Firebase config of the Android build (MOB-010, owner decision 2026-12-26). The real
 * google-services.json never enters the repository, CI or CI artifacts: the build reads it from
 * the path in CC_GOOGLE_SERVICES_FILE (outside the repository). CI writes a fictitious placeholder
 * (scripts/write-placeholder-google-services.sh): such a build starts, but push never works.
 *
 * app.config.ts sets `android.googleServicesFile` only to a file that exists, so Expo's own copy
 * step never fails with an unclear message. This plugin then fails the prebuild with a clear one
 * when the variable is missing, the file is not there, is not JSON or has no client for the
 * package being built. It runs only in `expo prebuild` (a dangerous mod is skipped when the config
 * is only read: `expo config`, expo-doctor, Metro, Jest), so lint and tests need no file.
 */
const ENV_VAR = 'CC_GOOGLE_SERVICES_FILE';

/**
 * Absolute path of the file named by CC_GOOGLE_SERVICES_FILE, or null when it is unset or blank.
 * @param {Readonly<Record<string, string | undefined>>} env
 * @param {string | undefined} projectRoot relative paths resolve against it (else the cwd)
 * @returns {string | null}
 */
function googleServicesPath(env, projectRoot) {
  const raw = env[ENV_VAR]?.trim();
  return raw ? path.resolve(projectRoot ?? process.cwd(), raw) : null;
}

/**
 * The path for `android.googleServicesFile`: only an existing file (else undefined).
 * @param {Readonly<Record<string, string | undefined>>} env
 * @param {string | undefined} projectRoot
 * @returns {string | undefined}
 */
function googleServicesFileFor(env, projectRoot) {
  const file = googleServicesPath(env, projectRoot);
  return file && fs.existsSync(file) ? file : undefined;
}

/**
 * Throws a message that says what to do when the file cannot be used for `androidPackage`. Reads
 * only the package names of the clients; nothing of the file is printed.
 * @param {string | null} file
 * @param {string} androidPackage
 */
function assertGoogleServicesFile(file, androidPackage) {
  const hint =
    `Set ${ENV_VAR} to the path of google-services.json (outside the repository); ` +
    'CI uses scripts/write-placeholder-google-services.sh (push does not work with it).';
  if (!file) throw new Error(`${ENV_VAR} is not set. ${hint}`);
  if (!fs.existsSync(file)) throw new Error(`${ENV_VAR} points to a missing file. ${hint}`);
  let parsed;
  try {
    parsed = JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch {
    throw new Error(`${ENV_VAR} does not point to a JSON file. ${hint}`);
  }
  const clients = Array.isArray(parsed?.client) ? parsed.client : [];
  const packages = clients.map((c) => c?.client_info?.android_client_info?.package_name);
  if (!packages.includes(androidPackage)) {
    throw new Error(
      `The file in ${ENV_VAR} has no Android client for ${androidPackage} ` +
        '(add the app to the Firebase project and download the file again).',
    );
  }
}

function withGoogleServicesFile(config) {
  return withDangerousMod(config, [
    'android',
    (cfg) => {
      assertGoogleServicesFile(
        googleServicesPath(process.env, cfg.modRequest.projectRoot),
        cfg.android?.package ?? '',
      );
      return cfg;
    },
  ]);
}

module.exports = withGoogleServicesFile;
module.exports.ENV_VAR = ENV_VAR;
module.exports.googleServicesPath = googleServicesPath;
module.exports.googleServicesFileFor = googleServicesFileFor;
module.exports.assertGoogleServicesFile = assertGoogleServicesFile;
