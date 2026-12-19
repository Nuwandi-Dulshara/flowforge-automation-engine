import { api, ApiError } from '../../lib/api'
import { restoreSession, useSession } from '../../stores/session'

export async function accountApi<T>(path: string, options: RequestInit = {}): Promise<T> {
  const token = useSession.getState().session?.accessToken
  try {
    return await api<T>(path, options, token)
  } catch (error) {
    if (!(error instanceof ApiError) || error.status !== 401) throw error
    await restoreSession()
    const refreshed = useSession.getState().session?.accessToken
    if (!refreshed) throw error
    return api<T>(path, options, refreshed)
  }
}

export function json(method: string, body: unknown): RequestInit {
  return { method, body: JSON.stringify(body) }
}
