// @ts-check
const eslint = require('@eslint/js');
const { defineConfig } = require('eslint/config');
const tseslint = require('typescript-eslint');
const angular = require('angular-eslint');
const eslintConfigPrettier = require('eslint-config-prettier');

module.exports = defineConfig([
  {
    files: ['**/*.ts'],
    extends: [
      eslint.configs.recommended,
      tseslint.configs.recommended,
      tseslint.configs.stylistic,
      angular.configs.tsRecommended,
    ],
    processor: angular.processInlineTemplates,
    rules: {
      '@angular-eslint/directive-selector': [
        'error',
        {
          type: 'attribute',
          prefix: 'app',
          style: 'camelCase',
        },
      ],
      '@angular-eslint/component-selector': [
        'error',
        {
          type: 'element',
          // 'app' – feature components; 'cc' – shared/shell components
          prefix: ['app', 'cc'],
          style: 'kebab-case',
        },
      ],
      '@typescript-eslint/no-explicit-any': 'warn',
      '@typescript-eslint/explicit-function-return-type': 'off',
      '@typescript-eslint/no-unused-vars': ['error', { argsIgnorePattern: '^_' }],
      'no-console': ['warn', { allow: ['warn', 'error'] }],
      // FE-187: WS instants are epoch seconds or ISO; `new Date(x)` turns seconds into 1970.
      // Use parseServerInstant / toServerDate from core/utils/server-instant.
      'no-restricted-syntax': [
        'error',
        {
          selector:
            "NewExpression[callee.name='Date'] > MemberExpression[property.name=/^(statusSince|waitingSince|assignedAt|receivedAt|breakStartedAt)$/]",
          message: 'Do not use new Date() on a server instant; use toServerDate() (FE-187).',
        },
      ],
    },
  },
  {
    files: ['**/*.html'],
    extends: [angular.configs.templateRecommended, angular.configs.templateAccessibility],
    rules: {},
  },
  // Prettier must be last – disables all formatting rules that might conflict
  eslintConfigPrettier,
]);
