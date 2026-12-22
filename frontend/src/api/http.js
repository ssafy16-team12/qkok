// REST 호출 공통 모듈. 로그인 쿠키는 브라우저가 붙이고, 변경 요청에는 CSRF 토큰을 붙인다(SPEC 8.2 CSRF).
export const CSRF_HEADER = 'X-XSRF-TOKEN'

const SAFE_METHODS = new Set(['GET', 'HEAD'])

export class ApiError extends Error {
  constructor(status, code, message) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
  }
}

let csrfToken = null
let unauthenticatedHandler = () => {}

/** 401을 받으면 호출된다. 앱 시작 시 로그인 화면 이동을 연결한다. */
export function onUnauthenticated(handler) {
  unauthenticatedHandler = handler
}

/** 로그아웃이나 계정 변경 뒤 다음 요청에서 CSRF 토큰을 새로 받게 한다. */
export function clearCsrfToken() {
  csrfToken = null
}

export async function getCsrfToken({ refresh = false } = {}) {
  if (csrfToken === null || refresh) {
    const body = await request('GET', '/api/csrf')
    csrfToken = body.token
  }
  return csrfToken
}

export async function request(method, path, { body, signal } = {}) {
  return send(method, path, body, signal, false)
}

async function send(method, path, body, signal, retried) {
  const headers = { Accept: 'application/json' }
  const isForm = body instanceof FormData
  if (body !== undefined && !isForm) {
    headers['Content-Type'] = 'application/json'
  }
  if (!SAFE_METHODS.has(method)) {
    headers[CSRF_HEADER] = await getCsrfToken()
  }
  const response = await fetch(path, {
    method,
    headers,
    body: body === undefined || isForm ? body : JSON.stringify(body),
    credentials: 'same-origin',
    signal,
  })
  if (response.status === 204) {
    return null
  }
  const data = await response.json().catch(() => null)
  if (response.ok) {
    return data
  }
  // CSRF 쿠키가 만료되거나 새로 발급되면 403이 난다. 토큰을 새로 받아 한 번만 다시 보낸다.
  if (response.status === 403 && !SAFE_METHODS.has(method) && !retried) {
    clearCsrfToken()
    return send(method, path, body, signal, true)
  }
  if (response.status === 401) {
    unauthenticatedHandler()
  }
  throw new ApiError(
    response.status,
    data?.code ?? `HTTP_${response.status}`,
    data?.message ?? '요청을 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.',
  )
}

export const api = {
  get: (path, options) => request('GET', path, options),
  post: (path, body, options) => request('POST', path, { ...options, body }),
  patch: (path, body, options) => request('PATCH', path, { ...options, body }),
  delete: (path, options) => request('DELETE', path, options),
}
