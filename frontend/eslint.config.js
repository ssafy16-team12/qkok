import js from '@eslint/js'
import prettier from 'eslint-config-prettier/flat'
import vue from 'eslint-plugin-vue'

export default [
  js.configs.recommended,
  { ignores: ['dist/**', 'coverage/**'] },
  ...vue.configs['flat/recommended'],
  prettier,
]
