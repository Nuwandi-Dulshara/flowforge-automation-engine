import { useState } from 'react'
import { Activity, ArrowDown, ArrowUp, Clock3, Layers3, ShieldCheck, Sparkles } from 'lucide-react'
import { Link } from 'react-router-dom'
import { Pie, PieChart, Tooltip } from 'recharts'
import { useSession } from '../../stores/session'
import {
  Dialog,
  Load,
  formatDate,
  route,
  spacePath,
  useChange,
  usePrivate,
  type Activity as Event,
  type Space,
} from './platform'

const widgets = {
  inventory: 'Workflow inventory',
  activity: 'Recent activity',
  health: 'System health',
  executions: 'Execution analytics',
  schedules: 'Upcoming schedules',
}
type Widget = keyof typeof widgets
type Summary = {
  workflows: Record<'total' | 'active' | 'inactive' | 'draft' | 'published', number>
  activity: Event[]
  health: Record<string, string>
  executions: {
    total: number
    succeeded: number
    failed: number
    cancelled: number
    running: number
    successRate: number | null
    averageDurationMs: number | null
    medianDurationMs: number | null
    p95DurationMs: number | null
  }
  schedules: {
    id: string
    name: string
    workflowId: string
    workflowName: string
    nextRunAt: string
    timeZone: string
  }[]
}
const metrics = [
  ['total', 'Total workflows', '#3B82F6'],
  ['active', 'Active', '#10B981'],
  ['inactive', 'Inactive', '#06B6D4'],
  ['draft', 'Drafts', '#F59E0B'],
] as const
const duration = (value: number | null) => (value === null ? '—' : (value / 1000).toFixed(2) + ' s')

export function Dashboard({ space }: { space: Space }) {
  const user = useSession((state) => state.session?.user)
  const [days, setDays] = useState(30)
  const [editing, setEditing] = useState<Widget[] | null>(null)
  const [timeZone, setTimeZone] = useState('')
  const [chart, setChart] = useState<'all' | 'draft' | 'published'>('all')
  const path = spacePath(space.id) + '/dashboard'
  const summary = usePrivate<Summary>(path + '?days=' + days, space.id)
  const preferences = usePrivate<{ widgets: Widget[]; timeZone?: string | null }>(
    path + '/preferences',
    space.id,
  )
  const change = useChange(space.id)
  const shown = preferences.data?.widgets ?? []
  const data = summary.data
  const counts = data?.workflows
  const executions = data?.executions
  const executionMetrics = executions && [
    ['Total runs', executions.total],
    ['Successful', executions.succeeded],
    ['Failed', executions.failed],
    ['Cancelled', executions.cancelled],
    ['Running', executions.running],
    [
      'Success rate',
      executions.successRate === null ? '—' : executions.successRate.toFixed(1) + '%',
    ],
    ['Average duration', duration(executions.averageDurationMs)],
    ['Median duration', duration(executions.medianDurationMs)],
    ['95th percentile duration', duration(executions.p95DurationMs)],
  ]

  return (
    <>
      <header className="ff-hero">
        <div>
          <span className="ff-overline">
            <Sparkles size={16} /> {space.name}
          </span>
          <h1>Welcome, {user?.displayName}</h1>
          <p>See your workflow inventory and what’s changed across this workspace.</p>
        </div>
        <label>
          Activity range
          <select value={days} onChange={(event) => setDays(Number(event.target.value))}>
            <option value={7}>Last 7 days</option>
            <option value={30}>Last 30 days</option>
            <option value={90}>Last 90 days</option>
          </select>
        </label>
      </header>
      <div className="ff-row ff-section-head">
        <h2>Workspace overview</h2>
        <div className="ff-actions">
          <Link className="button outline" to={route(space.id, 'workflows')}>
            Browse workflows
          </Link>
          {!space.archivedAt && (
            <button
              className="button outline"
              disabled={!preferences.data}
              onClick={() => {
                setTimeZone(preferences.data?.timeZone ?? '')
                setEditing([...shown])
              }}
            >
              Customize dashboard
            </button>
          )}
        </div>
      </div>
      <Load query={preferences}>
        <Load query={summary}>
          {data && counts && (
            <div className="ff-dashboard">
              {shown.map((widget) => {
                switch (widget) {
                  case 'inventory':
                    return (
                      <section key={widget} className="ff-card ff-wide">
                        <div className="ff-row">
                          <h2>Workflow inventory</h2>
                          <Layers3 size={20} aria-hidden="true" />
                        </div>
                        <div className="ff-kpis">
                          {metrics.map(([key, label, colour]) => (
                            <Link
                              key={key}
                              to={
                                route(space.id, 'workflows') +
                                {
                                  total: '',
                                  active: '?active=true',
                                  inactive: '?active=false',
                                  draft: '?status=DRAFT',
                                }[key]
                              }
                            >
                              <i style={{ background: colour }} />
                              <strong>{counts[key]}</strong>
                              <span>{label}</span>
                            </Link>
                          ))}
                        </div>
                        <div className="ff-chart">
                          <div
                            className="ff-donut"
                            role="img"
                            aria-label={
                              counts.draft +
                              ' drafts and ' +
                              counts.published +
                              ' published workflows'
                            }
                          >
                            <PieChart width={115} height={115}>
                              <Pie
                                data={[
                                  { name: 'Draft', value: counts.draft, fill: '#7C3AED' },
                                  { name: 'Published', value: counts.published, fill: '#10B981' },
                                ]}
                                dataKey="value"
                                nameKey="name"
                                innerRadius={40}
                                outerRadius={55}
                                isAnimationActive={false}
                                stroke="none"
                              />
                              <Tooltip
                                contentStyle={{
                                  color: 'var(--foreground)',
                                  background: 'var(--card)',
                                  borderColor: 'var(--border)',
                                }}
                                itemStyle={{ color: 'var(--foreground)' }}
                              />
                            </PieChart>
                            <strong aria-hidden="true">
                              {chart === 'all' ? counts.total : counts[chart]}
                            </strong>
                          </div>
                          <div>
                            <h3>Workflow status</h3>
                            {counts.total ? (
                              <div className="ff-actions">
                                <button
                                  className="button outline"
                                  aria-pressed={chart === 'all'}
                                  onClick={() => setChart('all')}
                                >
                                  All
                                </button>
                                <button
                                  className="button outline"
                                  aria-pressed={chart === 'draft'}
                                  onClick={() => setChart('draft')}
                                >
                                  Draft {counts.draft}
                                </button>
                                <button
                                  className="button outline"
                                  aria-pressed={chart === 'published'}
                                  onClick={() => setChart('published')}
                                >
                                  Published {counts.published}
                                </button>
                              </div>
                            ) : (
                              <p>Create a workflow to populate this chart.</p>
                            )}
                          </div>
                        </div>
                      </section>
                    )
                  case 'activity':
                    return (
                      <section key={widget} className="ff-card">
                        <div className="ff-row">
                          <h2>Recent activity</h2>
                          <Activity size={20} />
                        </div>
                        {data.activity.length ? (
                          <ul
                            className="ff-events"
                            tabIndex={0}
                            aria-label="Recent workspace changes"
                          >
                            {data.activity.map((item) => (
                              <li key={item.id}>
                                <strong>{item.action.toLowerCase().replaceAll('_', ' ')}</strong>
                                <span>
                                  {item.actor} ·{' '}
                                  {formatDate(
                                    item.createdAt,
                                    preferences.data?.timeZone ?? undefined,
                                  )}
                                </span>
                              </li>
                            ))}
                          </ul>
                        ) : (
                          <p>No activity in this date range.</p>
                        )}
                      </section>
                    )
                  case 'health':
                    return (
                      <section key={widget} className="ff-card" id="system-health">
                        <div className="ff-row">
                          <h2>System health</h2>
                          <ShieldCheck size={20} />
                        </div>
                        <p>
                          Application API <strong>{data.health.api}</strong>
                        </p>
                        <p>
                          Workspace database <strong>{data.health.database}</strong>
                        </p>
                      </section>
                    )
                  case 'executions':
                    return (
                      <section key={widget} className="ff-card ff-wide">
                        <h2>Execution analytics</h2>
                        <dl className="ff-kpis">
                          {executionMetrics?.map(([label, value]) => (
                            <div key={label}>
                              <dt>{label}</dt>
                              <dd>{value}</dd>
                            </div>
                          ))}
                        </dl>
                      </section>
                    )
                  case 'schedules':
                    return (
                      <section key={widget} className="ff-card">
                        <div className="ff-row">
                          <h2>Upcoming schedules</h2>
                          <Clock3 size={20} />
                        </div>
                        {data?.schedules?.length ? (
                          <ul>
                            {data.schedules.map((item) => (
                              <li key={item.id}>
                                <Link to={route(space.id, 'workflows') + '/' + item.workflowId}>
                                  {item.name}
                                </Link>
                                {' / '}
                                {item.workflowName} / {formatDate(item.nextRunAt, item.timeZone)}
                              </li>
                            ))}
                          </ul>
                        ) : (
                          <p>No upcoming schedules.</p>
                        )}
                        {space.role === 'ADMIN' && (
                          <Link to={route(space.id, 'schedules')}>Manage schedules</Link>
                        )}
                      </section>
                    )
                }
              })}
              {shown.length === 0 && <p>Your dashboard has no visible widgets.</p>}
            </div>
          )}
        </Load>
      </Load>
      {editing && (
        <Dialog title="Customize dashboard" close={() => setEditing(null)}>
          <label className="ff-filters">
            Activity time zone
            <select value={timeZone} onChange={(event) => setTimeZone(event.target.value)}>
              <option value="">Browser time zone</option>
              <option value="UTC">UTC</option>
              {Intl.supportedValuesOf('timeZone').map((zone) => (
                <option key={zone} value={zone}>
                  {zone}
                </option>
              ))}
            </select>
          </label>
          <ul className="ff-events" tabIndex={0} aria-label="Recent workspace changes">
            {editing.map((id, index) => (
              <li key={id} className="ff-row">
                <span>{widgets[id]}</span>
                <div className="ff-actions">
                  {([-1, 1] as const).map((direction) => (
                    <button
                      key={direction}
                      className="ff-icon"
                      disabled={index + direction < 0 || index + direction >= editing.length}
                      aria-label={
                        direction < 0
                          ? 'Move ' + widgets[id] + ' up'
                          : 'Move ' + widgets[id] + ' down'
                      }
                      onClick={() => {
                        const next = [...editing]
                        ;[next[index], next[index + direction]] = [
                          next[index + direction],
                          next[index],
                        ]
                        setEditing(next)
                      }}
                    >
                      {direction < 0 ? <ArrowUp size={16} /> : <ArrowDown size={16} />}
                    </button>
                  ))}
                  <button
                    className="button outline"
                    onClick={() => setEditing(editing.filter((item) => item !== id))}
                  >
                    Hide
                  </button>
                </div>
              </li>
            ))}
          </ul>
          <div className="ff-actions">
            {(Object.keys(widgets) as Widget[])
              .filter((id) => !editing.includes(id))
              .map((id) => (
                <button
                  className="button outline"
                  key={id}
                  onClick={() => setEditing([...editing, id])}
                >
                  Show {widgets[id]}
                </button>
              ))}
          </div>
          <button
            className="button primary"
            disabled={change.isPending}
            onClick={() =>
              change.mutate(
                {
                  path: path + '/preferences',
                  method: 'PUT',
                  body: { widgets: editing, timeZone: timeZone || null },
                  message: 'Dashboard updated',
                },
                { onSuccess: () => setEditing(null) },
              )
            }
          >
            Save dashboard
          </button>
        </Dialog>
      )}
    </>
  )
}
