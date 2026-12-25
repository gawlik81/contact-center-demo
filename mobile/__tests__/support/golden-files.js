// The backend's WebSocket event goldens, read from the repository for the mobile contract tests
// (MOB-007). Plain JS on purpose: Node's fs/path stay out of the app's TypeScript program, which
// has no Node types (the app runs on Hermes, not Node). CI runs the mobile jobs when these change.
/* global __dirname -- Jest runs this file in Node (CommonJS). */
const { readdirSync, readFileSync } = require('node:fs');
const { join, resolve } = require('node:path');

const GOLDEN_WS_DIR = resolve(
  __dirname,
  '../../../backend/app/src/test/resources/golden/websocket',
);

/** @returns {string[]} the `*.json` file names, sorted */
function goldenWebSocketFiles() {
  return readdirSync(GOLDEN_WS_DIR)
    .filter((name) => name.endsWith('.json'))
    .sort();
}

/**
 * @param {string} name a file name from goldenWebSocketFiles()
 * @returns {string} its exact text (the bytes the broker writes)
 */
function readGoldenWebSocketFile(name) {
  return readFileSync(join(GOLDEN_WS_DIR, name), 'utf8');
}

module.exports = { GOLDEN_WS_DIR, goldenWebSocketFiles, readGoldenWebSocketFile };
