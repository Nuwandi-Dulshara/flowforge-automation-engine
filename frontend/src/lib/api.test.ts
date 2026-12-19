import { describe, expect, it, vi } from 'vitest'
import { api, localReturn } from './api'

describe('local return paths', () => {
  it('accepts protected application paths', () => {
    expect(localReturn('/app/profile?tab=photo')).toBe('/app/profile?tab=photo')
  })
  it.each(['//evil.test', 'https://evil.test', '/app/../login', '/app/\\evil.test'])(
    'rejects %s',
    (value) => {
      expect(localReturn(value)).toBe('/app')
    },
  )
})

it('preserves the problem details and HTTP status', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          message: 'Access denied.',
          correlationId: 'test-id',
        }),
        { status: 403, headers: { 'Content-Type': 'application/problem+json' } },
      ),
    ),
  )
  try {
    await expect(api('/users/me')).rejects.toMatchObject({
      status: 403,
      problem: { correlationId: 'test-id' },
    })
  } finally {
    vi.unstubAllGlobals()
  }
})
