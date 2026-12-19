import { useState, type FormEvent } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import { toast } from 'sonner'
import { accountApi, json } from '../../features/profile/accountApi'
import { useSession } from '../../stores/session'

interface DeviceSession {
  id: string
  createdAt: string
  lastUsedAt: string | null
  expiresAt: string
}
interface Event {
  type: string
  outcome: string
  createdAt: string
}
const time = (value: string) => new Date(value + (value.endsWith('Z') ? '' : 'Z')).toLocaleString()

function field(event: FormEvent<HTMLFormElement>, name: string) {
  return String(new FormData(event.currentTarget).get(name) ?? '')
}

export function SecurityPage() {
  const client = useQueryClient()
  const navigate = useNavigate()
  const [page, setPage] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [setup, setSetup] = useState<{ secret: string } | null>(null)
  const [codes, setCodes] = useState<string[]>([])
  const sessions = useQuery({
    queryKey: ['sessions'],
    queryFn: () => accountApi<DeviceSession[]>('/users/me/sessions'),
  })
  const mfa = useQuery({
    queryKey: ['mfa'],
    queryFn: () => accountApi<{ enabled: boolean }>('/users/me/mfa'),
  })
  const logins = useQuery({
    queryKey: ['logins', page],
    queryFn: () => accountApi<Event[]>('/users/me/login-history?page=' + page),
  })
  const events = useQuery({
    queryKey: ['events', page],
    queryFn: () => accountApi<Event[]>('/users/me/security-events?page=' + page),
  })

  async function run(action: () => Promise<unknown>) {
    setBusy(true)
    setError('')
    try {
      await action()
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'The request failed.')
    } finally {
      setBusy(false)
    }
  }

  async function signedOut() {
    await navigate('/login', { replace: true, flushSync: true })
    useSession.getState().setSession(null)
    client.clear()
  }

  async function syncMfa() {
    await client.invalidateQueries({ queryKey: ['mfa'] })
    await client.invalidateQueries({ queryKey: ['events'] })
  }

  return (
    <main id="content" className="narrow account-stack">
      <h1>Account security</h1>
      {error && <p role="alert">{error}</p>}
      <section className="panel">
        <h2>Change password</h2>
        <form
          className="account-form"
          onSubmit={(event) => {
            event.preventDefault()
            const currentPassword = field(event, 'currentPassword')
            const newPassword = field(event, 'newPassword')
            void run(async () => {
              await accountApi(
                '/users/me/change-password',
                json('POST', { currentPassword, newPassword }),
              )
              toast.success('Password changed. Sign in again.')
              await signedOut()
            })
          }}
        >
          <label>
            Current password
            <input
              name="currentPassword"
              type="password"
              autoComplete="current-password"
              required
            />
          </label>
          <label>
            New password
            <input
              name="newPassword"
              type="password"
              autoComplete="new-password"
              required
              minLength={12}
            />
          </label>
          <button className="button primary" disabled={busy}>
            Change password
          </button>
        </form>
      </section>
      <section className="panel">
        <h2>Multi-factor authentication</h2>
        {mfa.isPending && <p role="status">Checking status…</p>}
        {mfa.error && <p role="alert">{mfa.error.message}</p>}
        {mfa.data && <p>{mfa.data.enabled ? 'Enabled' : 'Disabled'}</p>}
        {mfa.data && !mfa.data.enabled && !setup && (
          <form
            className="account-form"
            onSubmit={(event) => {
              event.preventDefault()
              const currentPassword = field(event, 'currentPassword')
              void run(async () =>
                setSetup(
                  await accountApi('/users/me/mfa/setup', json('POST', { currentPassword })),
                ),
              )
            }}
          >
            <label>
              Current password
              <input
                type="password"
                autoComplete="current-password"
                name="currentPassword"
                required
              />
            </label>
            <button className="button primary" disabled={busy}>
              Begin setup
            </button>
          </form>
        )}
        {setup && (
          <form
            className="account-form"
            onSubmit={(event) => {
              event.preventDefault()
              const code = field(event, 'code')
              void run(async () => {
                const result = await accountApi<{ recoveryCodes: string[] }>(
                  '/users/me/mfa/confirm',
                  json('POST', { code }),
                )
                setSetup(null)
                setCodes(result.recoveryCodes)
                await syncMfa()
              })
            }}
          >
            <p>
              In your authenticator app, add a time-based account called FlowForge and enter this
              setup key.
            </p>
            <code className="break-all">{setup.secret}</code>
            <label>
              Authenticator code
              <input
                name="code"
                inputMode="numeric"
                autoComplete="one-time-code"
                required
                pattern="[0-9]{6}"
              />
            </label>
            <button className="button primary" disabled={busy}>
              Confirm enrollment
            </button>
          </form>
        )}
        {mfa.data?.enabled && (
          <form
            className="account-form"
            onSubmit={(event) => {
              event.preventDefault()
              const data = new FormData(
                event.currentTarget,
                (event.nativeEvent as SubmitEvent).submitter,
              )
              const operation = data.get('operation')
              const currentPassword = data.get('currentPassword')
              const code = data.get('code')
              const form = event.currentTarget
              void run(async () => {
                if (operation === 'disable') {
                  await accountApi('/users/me/mfa/disable', json('POST', { currentPassword, code }))
                  setCodes([])
                } else {
                  const result = await accountApi<{ recoveryCodes: string[] }>(
                    '/users/me/mfa/recovery-codes',
                    json('POST', { currentPassword, code }),
                  )
                  setCodes(result.recoveryCodes)
                }
                form.reset()
                await syncMfa()
              })
            }}
          >
            <label>
              Current password
              <input
                name="currentPassword"
                type="password"
                autoComplete="current-password"
                required
              />
            </label>
            <label>
              Authenticator or recovery code
              <input name="code" autoComplete="one-time-code" required />
            </label>
            <div className="hero-actions">
              <button
                className="button outline"
                name="operation"
                value="regenerate"
                disabled={busy}
              >
                Regenerate recovery codes
              </button>
              <button className="button outline" name="operation" value="disable" disabled={busy}>
                Disable MFA
              </button>
            </div>
          </form>
        )}
        {codes.length > 0 && (
          <div className="recovery-codes">
            <h3>Recovery codes</h3>
            <p>Save these single-use codes somewhere secure. They are only shown here.</p>
            <ul>
              {codes.map((code) => (
                <li key={code}>
                  <code>{code}</code>
                </li>
              ))}
            </ul>
            <button className="button outline" onClick={() => setCodes([])}>
              Done
            </button>
          </div>
        )}
      </section>
      <section className="panel">
        <h2>Active sessions</h2>
        {sessions.isPending && <p role="status">Loading sessions…</p>}
        {sessions.error && <p role="alert">{sessions.error.message}</p>}
        {sessions.data?.length === 0 && <p>No active sessions.</p>}
        <ul className="activity">
          {sessions.data?.map((session) => (
            <li key={session.id}>
              <span>Signed in {time(session.createdAt)}</span>
              <button
                className="button outline"
                disabled={busy}
                onClick={() =>
                  void run(async () => {
                    await accountApi('/users/me/sessions/' + session.id, { method: 'DELETE' })
                    await client.invalidateQueries({ queryKey: ['sessions'] })
                  })
                }
              >
                Revoke
              </button>
            </li>
          ))}
        </ul>
        <button
          className="button primary"
          disabled={busy}
          onClick={() =>
            void run(async () => {
              await accountApi('/auth/logout-all', { method: 'POST' })
              await signedOut()
            })
          }
        >
          Sign out everywhere
        </button>
      </section>
      <section className="panel">
        <h2>Recent activity</h2>
        <h3>Sign-in history</h3>
        <Activity data={logins.data} pending={logins.isPending} error={logins.error?.message} />
        <h3>Security events</h3>
        <Activity data={events.data} pending={events.isPending} error={events.error?.message} />
        <div className="hero-actions">
          <button
            className="button outline"
            disabled={page === 0}
            onClick={() => setPage(page - 1)}
          >
            Previous
          </button>
          <button
            className="button outline"
            disabled={Math.max(logins.data?.length ?? 0, events.data?.length ?? 0) < 25}
            onClick={() => setPage(page + 1)}
          >
            Next
          </button>
        </div>
      </section>
    </main>
  )
}

function Activity({ data, pending, error }: { data?: Event[]; pending: boolean; error?: string }) {
  if (pending) return <p role="status">Loading activity…</p>
  if (error) return <p role="alert">{error}</p>
  if (!data?.length) return <p>No activity to display.</p>
  return (
    <ul className="activity">
      {data.map((event, index) => (
        <li key={event.createdAt + index}>
          <span>
            {event.type.replaceAll('_', ' ')} · {event.outcome}
          </span>
          <time>{time(event.createdAt)}</time>
        </li>
      ))}
    </ul>
  )
}
