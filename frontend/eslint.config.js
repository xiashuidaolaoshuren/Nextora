import js from '@eslint/js'
import formatjs from 'eslint-plugin-formatjs'
import globals from 'globals'
import tseslint from 'typescript-eslint'

export default tseslint.config(
  { ignores: ['dist', 'node_modules', 'playwright-report', 'test-results', 'src/api/schema.d.ts', 'scripts/__fixtures__'] },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  {
    files: ['**/*.{ts,tsx}'],
    languageOptions: {
      ecmaVersion: 2022,
      globals: { ...globals.browser },
    },
    plugins: { formatjs },
    rules: {
      'formatjs/no-literal-string-in-jsx': [
        2,
        {
          props: {
            include: [
              ['*', '{label,heading,description,message,text,helperText,errorText}'],
            ],
          },
        },
      ],
    },
  },
  {
    // Test files render fixture text on purpose; they are not shipped UI.
    files: ['**/*.test.{ts,tsx}'],
    rules: {
      'formatjs/no-literal-string-in-jsx': 'off',
    },
  },
  {
    files: ['scripts/**/*.mjs', 'eslint.config.js', '*.config.{js,ts}'],
    languageOptions: {
      ecmaVersion: 2022,
      globals: { ...globals.node },
    },
  },
)
