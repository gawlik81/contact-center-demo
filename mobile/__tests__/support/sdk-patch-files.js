// Node access for sdk-patch.test.ts (the app's TypeScript has no Node types).
const fs = require('node:fs');
const path = require('node:path');

const ROOT = process.cwd(); // Jest runs in mobile/

module.exports = {
  exists: (file) => fs.existsSync(path.join(ROOT, file)),
  list: (dir) => fs.readdirSync(path.join(ROOT, dir)),
  read: (file) => fs.readFileSync(path.join(ROOT, file), 'utf8'),
};
