import { create } from 'zustand'
import { ApiError, api } from '../lib/api'

export interface User {
  id: string
  email: string
  displayName: string
  roles: string[]
  status: string
  hasAvatar: boolean
}

export interface Session {
  accessToken: string
  user: User
}

interface SessionState {
  status: 'checking' | 'signed-out' | 'signed-in' | 'error'
  session: Session | null
  setSession: (session: Session | null) => void
}

export const useSession = create<SessionState>((set) => ({
  status: 'checking',
  session: null,
  setSession: (session) => set({ session, status: session ? 'signed-in' : 'signed-out' }),
}))

let refresh: Promise<void> | undefined
export function restoreSession() {
  const rotate = () => api<Session>('/auth/refresh', { method: 'POST' })
  const coordinated = async (): Promise<Session> =>
    navigator.locks
      ? await navigator.locks.request('flowforge-session-refresh', rotate)
      : await rotate()
  refresh ??= coordinated()
    .then(useSession.getState().setSession)
    .catch((error: unknown) => {
      if (error instanceof ApiError && error.status === 401) {
        useSession.getState().setSession(null)
        return
      }
      useSession.setState({ status: 'error', session: null })
    })
    .finally(() => {
      refresh = undefined
    })
  return refresh
}
