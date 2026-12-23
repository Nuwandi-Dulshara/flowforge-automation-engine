import { useState, type FormEvent } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import {
  CartesianGrid,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { accountApi, json } from '../profile/accountApi'
import { formatDate, Load } from '../platform/platform'

const path = '/admin/platform/monitoring'
const metrics = {
  HEAP_PERCENT: { field: 'heapPercent', label: 'Heap usage', unit: '%' },
  PROCESS_CPU_PERCENT: { field: 'processCpuPercent', label: 'Process CPU', unit: '%' },
  API_MEAN_MS: { field: 'apiMeanMs', label: 'Mean API latency', unit: ' ms' },
  ACTIVE_CONNECTIONS: {
    field: 'activeConnections',
    label: 'Active database connections',
    unit: '',
  },
} as const

type Metric = keyof typeof metrics
type Rule = { metric: Metric; threshold: number; cooldownMinutes: number; enabled: boolean }
type Sample = { sampledAt: string } & Record<(typeof metrics)[Metric]['field'], number | null>
type Alert = {
  id: number
  metric: Metric
  observed: number
  threshold: number
  firedAt: string
  acknowledgedAt: string | null
}

function RuleForm({ rule, refresh }: { rule: Rule; refresh: () => void }) {
  const save = useMutation({
    mutationFn: (value: Rule) =>
      accountApi(path + '/alert-rules/' + rule.metric, json('PUT', value)),
    onSuccess: refresh,
  })
  const metric = metrics[rule.metric]
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    save.mutate({
      metric: rule.metric,
      threshold: Number(data.get('threshold')),
      cooldownMinutes: Number(data.get('cooldown')),
      enabled: data.has('enabled'),
    })
  }

  return (
    <form className="ff-form" onSubmit={submit}>
      <h3>{metric.label}</h3>
      <label>
        <input name="enabled" type="checkbox" defaultChecked={rule.enabled} /> Enable alert
      </label>
      <label>
        Threshold {metric.unit && '(' + metric.unit.trim() + ')'}
        <input
          name="threshold"
          type="number"
          required
          min={0}
          step="any"
          max={metric.unit === '%' ? 100 : undefined}
          defaultValue={rule.threshold}
        />
      </label>
      <label>
        Cooldown in minutes
        <input
          name="cooldown"
          type="number"
          required
          min={1}
          max={1440}
          defaultValue={rule.cooldownMinutes}
        />
      </label>
      <button className="button outline" disabled={save.isPending}>
        Save {metric.label.toLowerCase()} rule
      </button>
      {save.error && <p role="alert">{save.error.message}</p>}
      {save.isSuccess && <p role="status">Rule saved.</p>}
    </form>
  )
}

export function MonitoringPanel() {
  const [metric, setMetric] = useState<Metric>('HEAP_PERCENT')
  const [hours, setHours] = useState(6)
  const history = useQuery({
    queryKey: [path, 'history', hours],
    queryFn: () =>
      accountApi<{ enabled: boolean; samples: Sample[] }>(path + '/history?hours=' + hours),
    refetchInterval: 60000,
  })
  const rules = useQuery({
    queryKey: [path, 'rules'],
    queryFn: () => accountApi<Rule[]>(path + '/alert-rules'),
  })
  const alerts = useQuery({
    queryKey: [path, 'alerts'],
    queryFn: () => accountApi<Alert[]>(path + '/alerts'),
    refetchInterval: 30000,
  })
  const acknowledge = useMutation({
    mutationFn: (id: number) =>
      accountApi(path + '/alerts/' + id + '/acknowledge', { method: 'POST' }),
    onSuccess: () => alerts.refetch(),
  })
  const selected = metrics[metric]
  const samples = history.data?.samples ?? []
  const latest = samples.at(-1)?.[selected.field]
  return (
    <>
      <section className="ff-card">
        <h2>Metric history</h2>
        <label>
          Metric{' '}
          <select value={metric} onChange={(event) => setMetric(event.target.value as Metric)}>
            {Object.entries(metrics).map(([key, item]) => (
              <option key={key} value={key}>
                {item.label}
              </option>
            ))}
          </select>
        </label>{' '}
        <label>
          Time range{' '}
          <select value={hours} onChange={(event) => setHours(Number(event.target.value))}>
            <option value={1}>Last hour</option>
            <option value={6}>Last 6 hours</option>
            <option value={24}>Last 24 hours</option>
          </select>
        </label>
        <Load query={history}>
          {history.data?.enabled === false && <p>Metric collection is disabled.</p>}
          {samples.some((sample) => sample[selected.field] !== null) ? (
            <>
              <p>
                {latest == null
                  ? 'Latest sample unavailable'
                  : `Latest reading ${latest.toFixed(2)}${selected.unit}`}
              </p>
              <ResponsiveContainer width="100%" height={245}>
                <LineChart data={samples} accessibilityLayer>
                  <CartesianGrid strokeDasharray="3 3" stroke="currentColor" opacity={0.2} />
                  <XAxis
                    dataKey="sampledAt"
                    tickFormatter={(value: string) =>
                      new Date(value).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
                    }
                  />
                  <YAxis unit={selected.unit} width={72} />
                  <Tooltip labelFormatter={(value) => formatDate(String(value))} />
                  <Line
                    dataKey={selected.field}
                    name={selected.label}
                    unit={selected.unit}
                    stroke="#7C3AED"
                    strokeWidth={2}
                    dot={samples.length < 3}
                    isAnimationActive={false}
                  />
                </LineChart>
              </ResponsiveContainer>
            </>
          ) : (
            <p>No readings for this metric in the selected range.</p>
          )}
        </Load>
      </section>
      <section className="ff-card">
        <h2>Performance alerts</h2>
        <Load query={alerts}>
          {alerts.data?.length === 0 && <p>No performance alerts recorded.</p>}
          <ul>
            {alerts.data?.map((alert) => (
              <li key={alert.id}>
                {formatDate(alert.firedAt)} · {metrics[alert.metric].label} ·{' '}
                {alert.observed.toFixed(2)} at threshold {alert.threshold}{' '}
                {alert.acknowledgedAt ? (
                  'Acknowledged'
                ) : (
                  <button
                    className="button outline"
                    disabled={acknowledge.isPending}
                    onClick={() => acknowledge.mutate(alert.id)}
                  >
                    Acknowledge
                  </button>
                )}
              </li>
            ))}
          </ul>
          {acknowledge.error && <p role="alert">{acknowledge.error.message}</p>}
        </Load>
        <details>
          <summary>Configure alert rules</summary>
          <Load query={rules}>
            {rules.data?.map((rule) => (
              <RuleForm key={rule.metric} rule={rule} refresh={() => void rules.refetch()} />
            ))}
          </Load>
        </details>
      </section>
    </>
  )
}
