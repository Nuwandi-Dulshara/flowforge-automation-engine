export async function watchExecution(
  path: string,
  token: string,
  signal: AbortSignal,
  onUpdate: () => void,
) {
  let cursor = ''
  while (!signal.aborted) {
    const headers = new Headers({ Authorization: 'Bearer ' + token, Accept: 'text/event-stream' })
    if (cursor) headers.set('Last-Event-ID', cursor)
    const response = await fetch((import.meta.env.VITE_API_ORIGIN || '') + '/api/v1' + path, {
      headers,
      signal,
      credentials: 'include',
    })
    if (!response.ok || !response.body) return
    const reader = response.body.pipeThrough(new TextDecoderStream()).getReader()
    try {
      let pending = ''
      while (!signal.aborted) {
        const { value, done } = await reader.read()
        if (done) break
        pending += value.replaceAll('\r', '')
        let boundary = pending.indexOf('\n\n')
        let updated = false
        while (boundary >= 0) {
          const frame = pending.slice(0, boundary)
          pending = pending.slice(boundary + 2)
          const id = /^id:\s*(\d+)\s*$/m.exec(frame)?.[1]
          if (id) {
            cursor = id
            updated = true
          }
          boundary = pending.indexOf('\n\n')
        }
        if (updated) onUpdate()
      }
    } finally {
      await reader.cancel().catch(() => undefined)
      reader.releaseLock()
    }
    if (!signal.aborted) await new Promise((resolve) => setTimeout(resolve, 1000))
  }
}
