import { afterEach, expect, it, vi } from 'vitest'
import { watchExecution } from './executionStream'

afterEach(() => vi.unstubAllGlobals())

it('reads split execution events over a bearer-authenticated stream', async () => {
  const control = new AbortController()
  const encoder = new TextEncoder()
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      controller.enqueue(encoder.encode(': heartbeat\n\nid: 17\nevent: execution.'))
      controller.enqueue(encoder.encode('succeeded\ndata: {"status":"SUCCESS"}\n\n'))
      controller.close()
    },
  })
  const fetcher = vi.fn<typeof fetch>().mockResolvedValue(new Response(stream))
  vi.stubGlobal('fetch', fetcher)
  const update = vi.fn(() => control.abort())
  await watchExecution('/workspaces/test/executions/one/events', 'sample-token', control.signal, update)
  const [url, init] = fetcher.mock.calls[0]
  expect(url).toContain('/api/v1/workspaces/test/executions/one/events')
  expect(url).not.toContain('sample-token')
  expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer sample-token')
  expect(update).toHaveBeenCalledOnce()
})
