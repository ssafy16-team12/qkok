import js from '@eslint/js'
import prettier from 'eslint-config-prettier/flat'
import vue from 'eslint-plugin-vue'
import globals from 'globals'

export default [
  js.configs.recommended,
  { ignores: ['dist/**', 'coverage/**'] },
  ...vue.configs['flat/recommended'],
  { files: ['src/**'], languageOptions: { globals: globals.browser } },
  { files: ['*.config.js'], languageOptions: { globals: globals.node } },
  {
    files: ['public/sw.js'],
    languageOptions: { globals: globals.serviceworker },
  },
  prettier,
]
