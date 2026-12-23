import { useState, type FormEvent } from 'react'
import { Link, Navigate } from 'react-router-dom'
import { useMutation, useQuery } from '@tanstack/react-query'
import { accountApi, json } from '../profile/accountApi'
import { useSession } from '../../stores/session'
import { formatDate, Load, spacePath, usePrivate, type Space } from '../platform/platform'
import { MonitoringPanel } from './MonitoringPanel'

type Settings = { maintenance: boolean; workspaceQueueLimit: number; revision: number }
type Health = {
  status: string
  database: string
  uptimeMs: number
  heapUsedBytes: number
  heapMaxBytes: number
  threadCount: number
  apiRequests: number
  apiRequestTimeMs: number
  executionCounts?: { status: string; total: number }[]
}

function Backups() {
  const path = '/admin/platform/backups'
  const history = useQuery({
    queryKey: [path],
    queryFn: () =>
      accountApi<{
        enabled: boolean
        scheduled: boolean
        retentionDays: number
        items: {
          id: string
          status: string
          requestedAt: string
          source: string
          expiredAt: string | null
        }[]
      }>(path),
    refetchInterval: 10000,
  })
  const request = useMutation({
    mutationFn: () => accountApi(path, { method: 'POST' }),
    onSuccess: () => history.refetch(),
  })
  return (
    <section className="ff-card">
      <h2>Database backups</h2>
      <Load query={history}>
        {history.data?.enabled ? (
          <button
            className="button primary"
            disabled={
              request.isPending ||
              history.data.items.some((item) => ['QUEUED', 'RUNNING'].includes(item.status))
            }
            onClick={() => {
              if (window.confirm('Request a database backup?')) request.mutate()
            }}
          >
            Request a backup
          </button>
        ) : (
          <p>Database backups are disabled in deployment settings.</p>
        )}
        {history.data?.scheduled && <p>Daily scheduled backups are enabled.</p>}
        {!!history.data?.retentionDays && history.data.enabled && (
          <p>
            Local verified files are kept for {history.data.retentionDays} days. The latest verified
            backup is kept.
          </p>
        )}
        {request.error && <p role="alert">{request.error.message}</p>}
        {history.data?.items.length === 0 && <p>No database backups recorded.</p>}
        <ul>
          {history.data?.items.map((item) => (
            <li key={item.id}>
              {formatDate(item.requestedAt)} / {item.source} / {item.status}
              {item.expiredAt && ' / File expired'}
            </li>
          ))}
        </ul>
      </Load>
    </section>
  )
}

export function SystemHealth() {
  const allowed = useSession((state) => state.session?.user.roles.includes('SUPER_ADMIN'))
  const root = '/admin/platform'
  const health = useQuery({
    queryKey: [root, 'health'],
    queryFn: () => accountApi<Health>(root + '/health'),
    enabled: !!allowed,
    refetchInterval: 10000,
  })
  const settings = useQuery({
    queryKey: [root, 'settings'],
    queryFn: () => accountApi<Settings>(root + '/execution-settings'),
    enabled: !!allowed,
  })
  const update = useMutation({
    mutationFn: (value: Settings) =>
      accountApi<Settings>(root + '/execution-settings', json('PUT', value)),
    onSuccess: () => settings.refetch(),
  })
  if (!allowed) return <Navigate to="/403" replace />
  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!settings.data) return
    const form = new FormData(event.currentTarget)
    const maintenance = form.has('maintenance')
    if (
      maintenance &&
      !settings.data.maintenance &&
      !window.confirm('Pause new workflow executions?')
    )
      return
    update.mutate({
      maintenance,
      workspaceQueueLimit: Number(form.get('limit')),
      revision: settings.data.revision,
    })
  }
  return (
    <main id="content" className="narrow account-stack">
      <h1>System health</h1>
      <nav className="ff-actions" aria-label="Platform operations">
        <Link to="/app/admin/security-events">Security events</Link>
        <Link to="/app/admin/backup-recovery">Backup and recovery</Link>
      </nav>
      <Load query={health}>
        {health.data && (
          <section className="ff-card">
            <h2>Application {health.data.status}</h2>
            <dl>
              <dt>Database</dt>
              <dd>{health.data.database}</dd>
              <dt>Uptime</dt>
              <dd>{Math.round(health.data.uptimeMs / 1000)} seconds</dd>
              <dt>Heap usage</dt>
              <dd>{Math.round(health.data.heapUsedBytes / 1048576)} MiB</dd>
              <dt>Active threads</dt>
              <dd>{health.data.threadCount}</dd>
              <dt>API requests since startup</dt>
              <dd>{health.data.apiRequests}</dd>
              <dt>Mean request duration</dt>
              <dd>
                {health.data.apiRequests
                  ? (health.data.apiRequestTimeMs / health.data.apiRequests).toFixed(1) + ' ms'
                  : 'No samples'}
              </dd>
            </dl>
            <h3>Workflow executions</h3>
            <ul>
              {health.data.executionCounts?.map((item) => (
                <li key={item.status}>
                  {item.status} / {item.total}
                </li>
              ))}
            </ul>
          </section>
        )}
      </Load>
      <Load query={settings}>
        {settings.data && (
          <form className="ff-card ff-form" key={settings.data.revision} onSubmit={save}>
            <h2>Execution settings</h2>
            <label>
              <input
                type="checkbox"
                name="maintenance"
                defaultChecked={settings.data.maintenance}
              />{' '}
              Maintenance mode
            </label>
            <label>
              Queue limit per workspace
              <input
                name="limit"
                type="number"
                min={1}
                max={1000}
                required
                defaultValue={settings.data.workspaceQueueLimit}
              />
            </label>
            {update.error && <p role="alert">{update.error.message}</p>}
            {update.isSuccess && <p role="status">Settings saved.</p>}
            <button className="button primary" disabled={update.isPending}>
              Save settings
            </button>
          </form>
        )}
      </Load>
      <MonitoringPanel />
    </main>
  )
}

export function BackupRecoveryPage() {
  const allowed = useSession((state) => state.session?.user.roles.includes('SUPER_ADMIN'))
  if (!allowed) return <Navigate to="/403" replace />
  return (
    <main id="content" className="narrow account-stack">
      <h1>Backup and recovery</h1>
      <Backups />
    </main>
  )
}

export function SecurityEventsPage() {
  const allowed = useSession((state) => state.session?.user.roles.includes('SUPER_ADMIN'))
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const path = '/admin/platform/security-events'
  const events = useQuery({
    queryKey: [path, query, page],
    queryFn: () =>
      accountApi<
        {
          id: string
          actor: string | null
          eventType: string
          outcome: string
          createdAt: string
        }[]
      >(path + '?' + new URLSearchParams({ query, page: String(page) })),
    enabled: !!allowed,
  })
  if (!allowed) return <Navigate to="/403" replace />
  return (
    <main id="content" className="narrow account-stack">
      <h1>Security events</h1>
      <label>
        Search event type, outcome or actor{' '}
        <input
          value={query}
          maxLength={120}
          onChange={(event) => {
            setQuery(event.target.value)
            setPage(0)
          }}
        />
      </label>
      <Load query={events}>
        {events.data?.length === 0 && <p>No matching security events.</p>}
        {!!events.data?.length && (
          <div className="ff-card" style={{ overflowX: 'auto' }}>
            <table>
              <thead>
                <tr>
                  <th scope="col">Time</th>
                  <th scope="col">Event</th>
                  <th scope="col">Outcome</th>
                  <th scope="col">Actor</th>
                </tr>
              </thead>
              <tbody>
                {events.data.map((event) => (
                  <tr key={event.id}>
                    <td>{formatDate(event.createdAt)}</td>
                    <td>{event.eventType}</td>
                    <td>{event.outcome}</td>
                    <td>{event.actor ?? 'Unknown actor'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <div className="ff-actions">
          <button
            className="button outline"
            disabled={page === 0}
            onClick={() => setPage(page - 1)}
          >
            Previous
          </button>
          <button
            className="button outline"
            disabled={events.data?.length !== 50}
            onClick={() => setPage(page + 1)}
          >
            Next
          </button>
        </div>
      </Load>
    </main>
  )
}

export function AuditPage({ space }: { space: Space }) {
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const root = spacePath(space.id) + '/audit'
  const events = usePrivate<
    { id: string; action: string; targetType: string; actor: string; createdAt: string }[]
  >(root + '?' + new URLSearchParams({ query, page: String(page) }), space.id)
  const download = useMutation({
    mutationFn: () => accountApi<Blob>(root + '/export?' + new URLSearchParams({ query })),
    onSuccess: (file) => {
      const url = URL.createObjectURL(file)
      const link = document.createElement('a')
      link.href = url
      link.download = 'flowforge-workspace-audit.csv'
      link.click()
      window.setTimeout(() => URL.revokeObjectURL(url), 1000)
    },
  })
  return (
    <>
      <h1>Audit logs</h1>
      <label>
        Search action or actor{' '}
        <input
          value={query}
          maxLength={120}
          onChange={(event) => {
            setQuery(event.target.value)
            setPage(0)
          }}
        />
      </label>
      <button
        className="button outline"
        disabled={download.isPending}
        onClick={() => download.mutate()}
      >
        Export CSV
      </button>
      <p>Exports up to 1,000 matching events.</p>
      {download.error && <p role="alert">{download.error.message}</p>}
      <Load query={events}>
        {events.data?.length === 0 && <p>No matching audit records.</p>}
        <ul>
          {events.data?.map((event) => (
            <li key={event.id}>
              {event.action} / {event.actor} / {event.targetType} / {formatDate(event.createdAt)}
            </li>
          ))}
        </ul>
        <button className="button outline" disabled={page === 0} onClick={() => setPage(page - 1)}>
          Previous
        </button>{' '}
        <button
          className="button outline"
          disabled={events.data?.length !== 50}
          onClick={() => setPage(page + 1)}
        >
          Next
        </button>
      </Load>
    </>
  )
}
