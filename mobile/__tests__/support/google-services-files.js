// Files for the Firebase config test (MOB-010). Plain JS on purpose, like golden-files.js: Node's
// fs/path/child_process stay out of the app's TypeScript program, which has no Node types.
/* global __dirname -- Jest runs this file in Node (CommonJS). */
const { spawnSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const PROJECT_DIR = path.resolve(__dirname, '../..');
const PLACEHOLDER_SCRIPT = path.join(PROJECT_DIR, 'scripts/write-placeholder-google-services.sh');

/** @returns {string} a new empty directory outside the repository */
function makeTempDir() {
  return fs.mkdtempSync(path.join(os.tmpdir(), 'cc-gs-'));
}

/**
 * Runs the placeholder script (the CI step) for `out`.
 * @param {string} out
 * @returns {number | null} its exit status
 */
function writePlaceholder(out) {
  return spawnSync('bash', [PLACEHOLDER_SCRIPT, out], { stdio: 'pipe' }).status;
}

/** @param {string[]} parts @returns {string} */
const join = (...parts) => path.join(...parts);
/** @param {string} file @returns {boolean} */
const exists = (file) => fs.existsSync(file);
/** @param {string} file @returns {string} */
const read = (file) => fs.readFileSync(file, 'utf8');
/** @param {string} file @param {string} text */
const write = (file, text) => fs.writeFileSync(file, text);
/** @param {string} dir */
const remove = (dir) => fs.rmSync(dir, { recursive: true, force: true });

module.exports = { PROJECT_DIR, exists, join, makeTempDir, read, remove, write, writePlaceholder };
