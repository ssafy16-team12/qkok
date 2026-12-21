// 참여 코드는 서버가 8자리로 만든다(JoinCodeGenerator: 2~9와 I, O를 뺀 영문 대문자).
export const CODE_LENGTH = 8
const NOT_CODE = /[^2-9A-HJ-NP-Z]/g

export function normalizeCode(input) {
  return input.toUpperCase().replace(NOT_CODE, '').slice(0, CODE_LENGTH)
}

export function isCode(input) {
  return (
    typeof input === 'string' &&
    normalizeCode(input) === input &&
    input.length === CODE_LENGTH
  )
}
