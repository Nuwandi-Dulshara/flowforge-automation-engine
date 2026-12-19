import { afterEach, describe, expect, it, vi } from 'vitest'
import { restoreSession, useSession } from './session'

afterEach(() => {
  vi.unstubAllGlobals()
  useSession.setState({ status: 'checking', session: null })
})

function response(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

describe('restoring a session', () => {
  it('deduplicates concurrent restores and holds the access token in memory', async () => {
    vi.stubGlobal('navigator', {})
    const session = {
      accessToken: 'test-token',
      user: { id: 'test-user', email: 'test@example.test', displayName: 'Test account', roles: [] },
    }
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(response({ token: 'csrf' }))
      .mockResolvedValueOnce(response(session))
    vi.stubGlobal('fetch', fetch)
    const first = restoreSession()
    const second = restoreSession()
    expect(second).toBe(first)
    await first
    expect(fetch).toHaveBeenCalledTimes(2)
    expect(useSession.getState()).toMatchObject({ status: 'signed-in', session })
  })

  it('distinguishes missing credentials from an unavailable API', async () => {
    vi.stubGlobal('navigator', {})
    vi.stubGlobal(
      'fetch',
      vi
        .fn()
        .mockResolvedValueOnce(response({ token: 'csrf' }))
        .mockResolvedValueOnce(response({ code: 'AUTH_FAILED' }, 401)),
    )
    await restoreSession()
    expect(useSession.getState().status).toBe('signed-out')
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Offline')))
    await restoreSession()
    expect(useSession.getState().status).toBe('error')
  })
})
