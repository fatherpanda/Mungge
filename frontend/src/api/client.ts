import axios, { AxiosError, type InternalAxiosRequestConfig } from 'axios'

const CSRF_COOKIE_NAME = 'XSRF-TOKEN'
const CSRF_HEADER_NAME = 'X-XSRF-TOKEN'
const MUTATING_METHODS = new Set(['post', 'put', 'patch', 'delete'])

type UnauthorizedHandler = () => void

let unauthorizedHandler: UnauthorizedHandler | null = null
let handlingUnauthorized = false
let csrfFetchPromise: Promise<void> | null = null

export function setUnauthorizedHandler(handler: UnauthorizedHandler | null): void {
  unauthorizedHandler = handler
  handlingUnauthorized = false
}

function ensureCsrfCookie(): Promise<void> {
  if (!csrfFetchPromise) {
    csrfFetchPromise = axios
      .get('/api/auth/status', { withCredentials: true })
      .then(() => undefined)
      .catch(() => undefined)
      .finally(() => {
        csrfFetchPromise = null
      })
  }
  return csrfFetchPromise
}

export function readCookie(name: string): string | null {
  if (typeof document === 'undefined' || !document.cookie) {
    return null
  }
  const encodedName = `${encodeURIComponent(name)}=`
  const cookies = document.cookie.split(';')
  for (const rawCookie of cookies) {
    const cookie = rawCookie.trim()
    if (cookie.startsWith(encodedName)) {
      return decodeURIComponent(cookie.slice(encodedName.length))
    }
  }
  return null
}

export const apiClient = axios.create({
  baseURL: '/api',
  withCredentials: true,
  timeout: 30_000,
  headers: {
    Accept: 'application/json',
  },
})

apiClient.interceptors.request.use(async (config: InternalAxiosRequestConfig) => {
  const method = (config.method ?? 'get').toLowerCase()
  if (MUTATING_METHODS.has(method)) {
    let csrfToken = readCookie(CSRF_COOKIE_NAME)
    if (!csrfToken && !config.url?.startsWith('/auth/login') && !config.url?.startsWith('/auth/setup')) {
      await ensureCsrfCookie()
      csrfToken = readCookie(CSRF_COOKIE_NAME)
    }
    if (csrfToken) {
      config.headers.set(CSRF_HEADER_NAME, csrfToken)
    }
  }
  return config
})

apiClient.interceptors.response.use(
  (response) => {
    const requestUrl = response.config?.url ?? ''
    if (requestUrl.startsWith('/auth/login') || requestUrl.startsWith('/auth/setup')) {
      handlingUnauthorized = false
    }
    return response
  },
  (error: AxiosError) => {
    const status = error.response?.status
    const requestUrl = error.config?.url ?? ''
    const isAuthEndpoint =
      requestUrl.startsWith('/auth/login') ||
      requestUrl.startsWith('/auth/setup') ||
      requestUrl.startsWith('/auth/status')

    if (status === 401 && !isAuthEndpoint && unauthorizedHandler && !handlingUnauthorized) {
      handlingUnauthorized = true
      try {
        unauthorizedHandler()
      } finally {
        setTimeout(() => {
          handlingUnauthorized = false
        }, 500)
      }
    }
    return Promise.reject(error)
  },
)

export default apiClient
