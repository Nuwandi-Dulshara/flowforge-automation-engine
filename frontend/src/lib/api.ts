export interface Problem {
  message?: string
  code?: string
  fieldErrors?: Record<string, string>
  correlationId?: string
}

export class ApiError extends Error {
  readonly status: number
  readonly problem: Problem

  constructor(status: number, problem: Problem) {
    super(
      problem.message ??
        (status === 403 ? 'Access denied.' : 'The request could not be completed.'),
    )
    this.status = status
    this.problem = problem
  }
}

export async function api<T>(path: string, options: RequestInit = {}, token?: string): Promise<T> {
  const headers = new Headers(options.headers)
  if (typeof options.body === 'string') headers.set('Content-Type', 'application/json')
  if (
    options.method === 'POST' &&
    ['/auth/login', '/auth/refresh', '/auth/logout', '/auth/mfa/challenge'].includes(path)
  ) {
    const csrf = await api<{ token: string }>('/auth/csrf')
    headers.set('X-CSRF-TOKEN', csrf.token)
  }
  if (token) headers.set('Authorization', 'Bearer ' + token)
  const response = await fetch((import.meta.env.VITE_API_ORIGIN || '') + '/api/v1' + path, {
    ...options,
    headers,
    credentials: 'include',
  })
  if (!response.ok) {
    const problem = response.headers.get('Content-Type')?.includes('json')
      ? await response.json().catch(() => ({}))
      : {}
    throw new ApiError(response.status, problem)
  }
  const contentType = response.headers.get('Content-Type')
  if (contentType?.startsWith('image/') || contentType?.startsWith('text/csv'))
    return response.blob() as Promise<T>
  if (response.status === 204 || !response.headers.get('Content-Type')?.includes('json'))
    return undefined as T
  return response.json()
}

export function localReturn(value: string | null): string {
  if (!value || !/^\/app(?:\/|\?|#|$)/.test(value) || /[\\\s]/.test(value)) return '/app'
  const url = new URL(value, 'https://flowforge.invalid')
  return /^\/app(?:\/|$)/.test(url.pathname) ? url.pathname + url.search + url.hash : '/app'
}
