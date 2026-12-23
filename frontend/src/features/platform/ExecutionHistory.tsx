import { useState } from 'react'
import { Link } from 'react-router-dom'
import {
  Bar,
  BarChart,
  CartesianGrid,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { useQueryClient } from '@tanstack/react-query'
import { useSession } from '../../stores/session'
import { accountApi } from '../profile/accountApi'
import {
  formatDate,
  Load,
  route,
  spacePath,
  usePrivate,
  type Space,
  type WorkflowPage,
} from './platform'

type Run = {
  id: string
  workflowId: string
  status: string
  revision: number
  createdAt: string
  durationMs: number | null
}

type Metrics = {
  totals: { retries: number }
  daily: {
    date: string
    total: number
    succeeded: number
    failed: number
    averageDurationMs: number | null
  }[]
  workflows: { workflowId: string; name: string; total: number; failed: number }[]
  nodeFailures: { nodeType: string; failures: number }[]
}

type DeadLetter = {
  executionId: string
  workflowId: string
  status: string
  workflowName: string
  errorMessage: string | null
  resolutionStatus: string
}

export default function ExecutionHistory({ space }: { space: Space }) {
  const [status, setStatus] = useState('')
  const [days, setDays] = useState(30)
  const [from, setFrom] = useState(() =>
    new Date(Date.now() - 29 * 86_400_000).toISOString().slice(0, 10),
  )
  const [through, setThrough] = useState(() => new Date().toISOString().slice(0, 10))
  const [workflow, setWorkflow] = useState('')
  const [page, setPage] = useState(0)
  const [failurePage, setFailurePage] = useState(0)
  const [failureCategory, setFailureCategory] = useState('')
  const [failureSearch, setFailureSearch] = useState('')
  const [busy, setBusy] = useState('')
  const [error, setError] = useState('')
  const user = useSession((state) => state.session?.user.id)
  const client = useQueryClient()
  const root = spacePath(space.id)
  const range = new URLSearchParams({ days: String(days || 30) })
  if (days === 0) {
    range.set('from', from)
    range.set('through', through)
  }
  if (workflow) range.set('workflowId', workflow)
  const query = new URLSearchParams(range)
  query.set('page', String(page))
  query.set('status', status)
  const history = usePrivate<Run[]>(root + '/executions?' + query, space.id)
  const analytics = usePrivate<Metrics>(root + '/executions/analytics?' + range, space.id)
  const workflows = usePrivate<WorkflowPage>(root + '/workflows?size=100', space.id)
  const failureQuery = new URLSearchParams({
    page: String(failurePage),
    category: failureCategory,
    search: failureSearch,
  })
  if (workflow) failureQuery.set('workflowId', workflow)
  const failures = usePrivate<DeadLetter[]>(
    root + '/dead-letters?' + failureQuery,
    space.id,
    space.role === 'ADMIN',
  )
  function detail(workflow: string, run: string) {
    return route(space.id, 'workflows/' + workflow) + '?run=' + encodeURIComponent(run)
  }
  async function resolve(id: string) {
    setBusy(id)
    setError('')
    try {
      await accountApi(root + '/dead-letters/' + id + '/resolve', { method: 'POST' })
      await client.invalidateQueries({ queryKey: ['platform', user, space.id] })
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Could not resolve the entry.')
    } finally {
      setBusy('')
    }
  }
  return (
    <>
      <h1>Executions</h1>
      <section className="ff-card">
        <div className="ff-actions">
          <label>
            Date range
            <select
              value={days}
              onChange={(event) => {
                setDays(Number(event.target.value))
                setPage(0)
              }}
            >
              <option value={1}>Today</option>
              <option value={7}>Last 7 days</option>
              <option value={30}>Last 30 days</option>
              <option value={90}>Last 90 days</option>
              <option value={0}>Custom range</option>
            </select>
          </label>
          {days === 0 && (
            <>
              <label>
                From{' '}
                <input
                  type="date"
                  value={from}
                  required
                  onChange={(event) => {
                    setFrom(event.target.value)
                    setPage(0)
                  }}
                />
              </label>
              <label>
                Through{' '}
                <input
                  type="date"
                  value={through}
                  required
                  onChange={(event) => {
                    setThrough(event.target.value)
                    setPage(0)
                  }}
                />
              </label>
            </>
          )}
          <label>
            Workflow
            <select
              value={workflow}
              onChange={(event) => {
                setWorkflow(event.target.value)
                setPage(0)
              }}
            >
              <option value="">All workflows</option>
              {workflows.data?.items.map((item) => (
                <option key={item.id} value={item.id}>
                  {item.name}
                </option>
              ))}
            </select>
          </label>
          <label>
            Status
            <select
              value={status}
              onChange={(event) => {
                setStatus(event.target.value)
                setPage(0)
              }}
            >
              <option value="">All statuses</option>
              {[
                ['QUEUED', 'Queued'],
                ['RUNNING', 'Running'],
                ['WAITING_CHILD', 'Waiting for child'],
                ['WAITING_PARALLEL', 'Waiting for parallel branches'],
                ['RETRY_WAITING', 'Waiting for retry'],
                ['PAUSE_REQUESTED', 'Pause requested'],
                ['PAUSED', 'Paused'],
                ['CANCEL_REQUESTED', 'Cancellation requested'],
                ['SUCCESS', 'Successful'],
                ['FAILED', 'Failed'],
                ['TIMED_OUT', 'Timed out'],
                ['CANCELLED', 'Cancelled'],
              ].map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </label>
        </div>
        <Load query={history}>
          {history.data?.length === 0 && <p>No matching executions.</p>}
          {!!history.data?.length && (
            <ul>
              {history.data.map((run) => (
                <li key={run.id}>
                  <Link to={detail(run.workflowId, run.id)}>
                    {run.status} · {formatDate(run.createdAt)} · Revision {run.revision}
                  </Link>
                  {run.durationMs !== null && <> · {(run.durationMs / 1000).toFixed(2)} s</>}
                </li>
              ))}
            </ul>
          )}
          {(page > 0 || history.data?.length === 25) && (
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
                disabled={history.data?.length !== 25}
                onClick={() => setPage(page + 1)}
              >
                Next
              </button>
            </div>
          )}
        </Load>
      </section>
      <section className="ff-card">
        <h2>Daily executions</h2>
        <Load query={analytics}>
          {analytics.data?.daily.length ? (
            <>
              <div style={{ height: 250 }}>
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={analytics.data.daily}>
                    <CartesianGrid strokeOpacity={0.15} vertical={false} />
                    <XAxis dataKey="date" />
                    <YAxis allowDecimals={false} />
                    <Tooltip />
                    <Bar dataKey="total" name="Runs" fill="#3B82F6" isAnimationActive={false} />
                    <Bar
                      dataKey="succeeded"
                      name="Succeeded"
                      fill="#10B981"
                      isAnimationActive={false}
                    />
                    <Bar dataKey="failed" name="Failed" fill="#EF4444" isAnimationActive={false} />
                  </BarChart>
                </ResponsiveContainer>
              </div>
              <details>
                <summary>Daily counts</summary>
                <ul>
                  {analytics.data.daily.map((day) => (
                    <li key={day.date}>
                      {day.date} · {day.total} runs · {day.succeeded} succeeded · {day.failed}{' '}
                      failed
                    </li>
                  ))}
                </ul>
              </details>
              <h3>Average duration over time</h3>
              <div style={{ height: 220 }}>
                <ResponsiveContainer width="100%" height="100%">
                  <LineChart data={analytics.data.daily}>
                    <CartesianGrid strokeOpacity={0.15} vertical={false} />
                    <XAxis dataKey="date" />
                    <YAxis unit=" ms" />
                    <Tooltip />
                    <Line
                      type="monotone"
                      dataKey="averageDurationMs"
                      name="Average duration (ms)"
                      stroke="#3B82F6"
                      isAnimationActive={false}
                    />
                  </LineChart>
                </ResponsiveContainer>
              </div>
              <p>{analytics.data.totals.retries} retries in this range.</p>
              <h3>Most-run workflows</h3>
              <ul>
                {analytics.data.workflows.map((entry) => (
                  <li key={entry.workflowId}>
                    <Link to={route(space.id, 'workflows/' + entry.workflowId)}>{entry.name}</Link>
                    {' · '}
                    {entry.total} runs · {entry.failed} failed or timed out
                  </li>
                ))}
              </ul>
              <h3>Failures by node type</h3>
              {analytics.data.nodeFailures.length ? (
                <ul>
                  {analytics.data.nodeFailures.map((entry) => (
                    <li key={entry.nodeType}>
                      {entry.nodeType} · {entry.failures}
                    </li>
                  ))}
                </ul>
              ) : (
                <p>No failed nodes in this date range.</p>
              )}
            </>
          ) : (
            <p>No executions in this date range.</p>
          )}
        </Load>
      </section>
      {space.role === 'ADMIN' && (
        <section className="ff-card">
          <h2>Dead letters</h2>
          <div className="ff-actions">
            <label>
              Search dead letters
              <input
                value={failureSearch}
                maxLength={120}
                onChange={(event) => {
                  setFailureSearch(event.target.value)
                  setFailurePage(0)
                }}
              />
            </label>
            <label>
              Failure category
              <select
                value={failureCategory}
                onChange={(event) => {
                  setFailureCategory(event.target.value)
                  setFailurePage(0)
                }}
              >
                <option value="">All failures</option>
                <option value="FAILED">Failed</option>
                <option value="TIMED_OUT">Timed out</option>
              </select>
            </label>
          </div>
          <Load query={failures}>
            {failures.data?.length === 0 && <p>No dead-letter entries.</p>}
            {!!failures.data?.length && (
              <ul>
                {failures.data.map((failure) => (
                  <li key={failure.executionId}>
                    <Link to={detail(failure.workflowId, failure.executionId)}>
                      {failure.workflowName} · {failure.status} · {failure.resolutionStatus}
                    </Link>
                    {failure.errorMessage && <p>{failure.errorMessage}</p>}
                    {!space.archivedAt && failure.resolutionStatus === 'OPEN' && (
                      <button
                        className="button outline"
                        disabled={!!busy}
                        onClick={() => void resolve(failure.executionId)}
                      >
                        Resolve entry
                      </button>
                    )}
                  </li>
                ))}
              </ul>
            )}
            {error && <p role="alert">{error}</p>}
            {(failurePage > 0 || failures.data?.length === 25) && (
              <div className="ff-actions">
                <button
                  className="button outline"
                  disabled={failurePage === 0}
                  onClick={() => setFailurePage(failurePage - 1)}
                >
                  Previous entries
                </button>
                <button
                  className="button outline"
                  disabled={failures.data?.length !== 25}
                  onClick={() => setFailurePage(failurePage + 1)}
                >
                  Next entries
                </button>
              </div>
            )}
          </Load>
        </section>
      )}
    </>
  )
}
