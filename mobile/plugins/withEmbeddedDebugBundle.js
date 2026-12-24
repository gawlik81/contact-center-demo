const { withAppBuildGradle } = require('expo/config-plugins');

// An empty list makes the debug APK carry its own JS bundle, so it starts without Metro (cold-start
// tests from a push need that; EPIC-36-PLAN §19). React Native still loads from Metro when it
// answers on localhost:8081 (`adb reverse tcp:8081 tcp:8081`), so fast refresh keeps working.
const MARKER = 'debuggableVariants = [] // withEmbeddedDebugBundle';

/** app/build.gradle with the marker line as the first entry of the `react {` block; idempotent. */
function embedDebugBundle(contents) {
  if (contents.includes(MARKER)) return contents;
  const updated = contents.replace(/^react \{$/m, `react {\n    ${MARKER}`);
  if (updated === contents) {
    throw new Error('withEmbeddedDebugBundle: "react {" block not found in app/build.gradle');
  }
  return updated;
}

function withEmbeddedDebugBundle(config) {
  return withAppBuildGradle(config, (cfg) => {
    cfg.modResults.contents = embedDebugBundle(cfg.modResults.contents);
    return cfg;
  });
}

module.exports = withEmbeddedDebugBundle;
module.exports.embedDebugBundle = embedDebugBundle;
module.exports.MARKER = MARKER;
