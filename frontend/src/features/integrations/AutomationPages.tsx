import { useEffect, useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { toast } from 'sonner'
import { accountApi, json } from '../profile/accountApi'
import {
  canEdit,
  Dialog,
  formatDate,
  Load,
  route,
  spacePath,
  useChange,
  usePrivate,
  type Space,
} from '../platform/platform'

type Notice = {
  executionId: string
  workflowId: string
  workflowName: string
  status: string
  readAt: string | null
  createdAt: string
}
type Preferences = { success: boolean; failure: boolean }
type Template = {
  id: string
  name: string
  subject: string
  body: string
  contentType: string
  version: number
}
type Delivery = {
  executionId: string
  workflowId: string
  workflowName: string
  nodeName: string
  status: string
  finishedAt: string
}
const operationNames: Record<string, string> = {
  JSON_PARSER: 'JSON parser',
  CSV_PARSER: 'CSV parser',
  JSON_TO_CSV: 'JSON to CSV',
  MAP: 'Map fields',
  DATA_FILTER: 'Filter records',
  SORT: 'Sort records',
  AGGREGATE: 'Aggregate records',
  REMOVE_DUPLICATES: 'Remove duplicates',
  DATASET_SPLIT: 'Split dataset',
  DATASET_MERGE: 'Merge datasets',
  DATA_VALIDATION: 'Validate records',
  STRING_TRANSFORMATION: 'Transform text',
  MATHEMATICAL_TRANSFORMATION: 'Calculate numbers',
  DATE_TRANSFORMATION: 'Transform dates',
  DATA_TYPE_CONVERSION: 'Convert data type',
}

function Pages({
  page,
  total,
  change,
}: {
  page: number
  total?: number
  change: (page: number) => void
}) {
  if (page === 0 && (total ?? 0) < 25) return null
  return (
    <div className="ff-actions">
      <button className="button outline" disabled={page === 0} onClick={() => change(page - 1)}>
        Previous
      </button>
      <span>Page {page + 1}</span>
      <button className="button outline" disabled={total !== 25} onClick={() => change(page + 1)}>
        Next
      </button>
    </div>
  )
}

function TemplateForm({
  space,
  entry,
  close,
}: {
  space: Space
  entry?: Template
  close: () => void
}) {
  const root = spacePath(space.id) + '/email-templates'
  const change = useChange(space.id)
  const [subject, setSubject] = useState(entry?.subject ?? '')
  const [body, setBody] = useState(entry?.body ?? '')
  const [preview, setPreview] = useState(false)
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const values = new FormData(event.currentTarget)
    change.mutate(
      {
        path: root + (entry ? '/' + entry.id : ''),
        method: entry ? 'PUT' : 'POST',
        body: {
          name: values.get('name'),
          contentType: values.get('contentType'),
          subject,
          body,
          version: entry?.version,
        },
        message: 'Email template saved',
      },
      { onSuccess: close },
    )
  }
  return (
    <form className="ff-form" onSubmit={submit}>
      <label>
        Name
        <input name="name" required maxLength={120} defaultValue={entry?.name} />
      </label>
      <label>
        Subject
        <input
          name="subject"
          value={subject}
          onChange={(event) => setSubject(event.target.value)}
          maxLength={240}
          required
        />
      </label>
      <label>
        Content type
        <select name="contentType" defaultValue={entry?.contentType ?? 'text/plain'}>
          <option value="text/plain">Plain text</option>
          <option value="text/html">HTML</option>
        </select>
      </label>
      <label>
        Body
        <textarea
          name="body"
          value={body}
          onChange={(event) => setBody(event.target.value)}
          maxLength={10000}
        />
      </label>
      <div className="ff-actions">
        <button
          type="button"
          className="button outline"
          aria-expanded={preview}
          onClick={() => setPreview(!preview)}
        >
          Preview template source
        </button>
        <button type="submit" className="button primary" disabled={change.isPending}>
          Save template
        </button>
      </div>
      {preview && (
        <section aria-label="Email source preview">
          <strong>{subject}</strong>
          <pre className="ff-code">{body}</pre>
        </section>
      )}
    </form>
  )
}

function TemplateList({ space }: { space: Space }) {
  const root = spacePath(space.id) + '/email-templates'
  const [page, setPage] = useState(0)
  const templates = usePrivate<Template[]>(root + '?page=' + page, space.id)
  const [chosen, setChosen] = useState<Template | 'new' | null>(null)
  const [remove, setRemove] = useState<Template | null>(null)
  const change = useChange(space.id)
  return (
    <section className="ff-card">
      <div className="ff-row">
        <h2>Email templates</h2>
        {canEdit(space) && (
          <button className="button primary" onClick={() => setChosen('new')}>
            New template
          </button>
        )}
      </div>
      <Load query={templates}>
        {templates.data?.length === 0 && <p>No email templates configured.</p>}
        {templates.data?.map((item) => (
          <div className="ff-row" key={item.id}>
            <div>
              <strong>{item.name}</strong>
              <p>{item.subject}</p>
            </div>
            {canEdit(space) && (
              <div className="ff-actions">
                <button className="button outline" onClick={() => setChosen(item)}>
                  Edit
                </button>
                <button className="button outline" onClick={() => setRemove(item)}>
                  Delete
                </button>
              </div>
            )}
          </div>
        ))}
        <Pages page={page} change={setPage} total={templates.data?.length} />
      </Load>
      {chosen && (
        <Dialog
          title={chosen === 'new' ? 'New email template' : 'Edit email template'}
          close={() => setChosen(null)}
        >
          <TemplateForm
            space={space}
            entry={chosen === 'new' ? undefined : chosen}
            close={() => setChosen(null)}
          />
        </Dialog>
      )}
      {remove && (
        <Dialog title="Delete email template" close={() => setRemove(null)}>
          <p>Delete {remove.name}? Workflows that reference it will require a replacement.</p>
          <button
            className="button outline"
            disabled={change.isPending}
            onClick={() =>
              change.mutate(
                {
                  path: root + '/' + remove.id + '?version=' + remove.version,
                  method: 'DELETE',
                  message: 'Template deleted',
                },
                { onSuccess: () => setRemove(null) },
              )
            }
          >
            Delete template
          </button>
        </Dialog>
      )}
    </section>
  )
}

function DeliveryList({ space }: { space: Space }) {
  const [page, setPage] = useState(0)
  const deliveries = usePrivate<Delivery[]>(
    spacePath(space.id) + '/email-deliveries?page=' + page,
    space.id,
  )
  return (
    <section className="ff-card">
      <h2>Email delivery history</h2>
      <Load query={deliveries}>
        {deliveries.data?.length === 0 && <p>No recorded email steps.</p>}
        <ul>
          {deliveries.data?.map((row, index) => (
            <li key={row.executionId + ':' + index}>
              <Link to={route(space.id, 'workflows') + '/' + row.workflowId}>
                {row.workflowName}
              </Link>
              {' · '}
              {row.nodeName} · {row.status} · {formatDate(row.finishedAt)}
            </li>
          ))}
        </ul>
        <Pages page={page} change={setPage} total={deliveries.data?.length} />
      </Load>
    </section>
  )
}

export function NotificationsPage({ space }: { space: Space }) {
  const path = spacePath(space.id) + '/notifications'
  const [page, setPage] = useState(0)
  const notices = usePrivate<Notice[]>(path + '?page=' + page, space.id)
  const preferences = usePrivate<Preferences>(path + '/preferences', space.id)
  const refetch = notices.refetch
  const change = useChange(space.id)
  useEffect(() => {
    if (page !== 0) return
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') void refetch()
    }, 10_000)
    return () => window.clearInterval(timer)
  }, [page, refetch])
  return (
    <>
      <h1>Notifications</h1>
      <section className="ff-card">
        <h2>Workflow alerts</h2>
        <Load query={notices}>
          {notices.data?.length === 0 && <p>No notifications.</p>}
          {notices.data?.map((item) => (
            <div className="ff-row" key={item.executionId}>
              <div>
                <Link to={route(space.id, 'workflows') + '/' + item.workflowId}>
                  {item.workflowName}
                </Link>
                <p>
                  {item.status} · {formatDate(item.createdAt)}
                  {item.readAt ? '' : ' · Unread'}
                </p>
              </div>
              {!item.readAt && (
                <button
                  className="button outline"
                  disabled={change.isPending}
                  onClick={() =>
                    change.mutate({
                      path: path + '/' + item.executionId + '/read',
                      method: 'PUT',
                      message: 'Notification marked as read',
                    })
                  }
                >
                  Mark as read
                </button>
              )}
            </div>
          ))}
          <Pages page={page} change={setPage} total={notices.data?.length} />
        </Load>
      </section>
      <section className="ff-card">
        <h2>Preferences</h2>
        <Load query={preferences}>
          {preferences.data && (
            <form
              className="ff-form"
              key={String(preferences.data.success) + String(preferences.data.failure)}
              onSubmit={(event) => {
                event.preventDefault()
                const values = new FormData(event.currentTarget)
                change.mutate({
                  path: path + '/preferences',
                  method: 'PUT',
                  body: { success: values.has('success'), failure: values.has('failure') },
                  message: 'Preferences saved',
                })
              }}
            >
              <label>
                <input type="checkbox" name="success" defaultChecked={preferences.data.success} />{' '}
                Successful runs
              </label>
              <label>
                <input type="checkbox" name="failure" defaultChecked={preferences.data.failure} />{' '}
                Failed and timed-out runs
              </label>
              <button className="button primary" disabled={change.isPending}>
                Save preferences
              </button>
            </form>
          )}
        </Load>
      </section>
      {space.role !== 'VIEWER' && <DeliveryList space={space} />}
      {['ADMIN', 'DEVELOPER'].includes(space.role) && <TemplateList space={space} />}
    </>
  )
}

type TransformationResult = { input: unknown; output: unknown }

function tabular(value: unknown): value is Record<string, unknown>[] {
  return (
    Array.isArray(value) &&
    value.length > 0 &&
    value.every((item) => item !== null && typeof item === 'object' && !Array.isArray(item))
  )
}

export function TransformationsPage({ space }: { space: Space }) {
  const [operation, setOperation] = useState('JSON_PARSER')
  const [format, setFormat] = useState<'JSON' | 'Text'>('JSON')
  const [input, setInput] = useState('')
  const [config, setConfig] = useState('{}')
  const [result, setResult] = useState<TransformationResult | null>(null)
  const [busy, setBusy] = useState(false)
  const records = result && tabular(result.output) ? result.output : null
  const columns = records
    ? [...new Set(records.slice(0, 25).flatMap((item) => Object.keys(item)))].slice(0, 12)
    : []
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setBusy(true)
    setResult(null)
    try {
      const data: unknown = format === 'JSON' ? JSON.parse(input) : input
      const configuration: unknown = JSON.parse(config)
      const output = await accountApi<unknown>(
        spacePath(space.id) + '/transformations/preview',
        json('POST', { type: operation, config: configuration, input: data }),
      )
      setResult({ input: data, output })
    } catch (error) {
      toast.error(error instanceof Error ? error.message : 'Unable to transform this input.')
    } finally {
      setBusy(false)
    }
  }
  async function importData(file: File | undefined) {
    if (!file) return
    if (file.size > 60_000) {
      toast.error('Choose a file of up to 60 KB.')
      return
    }
    try {
      setInput(await file.text())
      setFormat(file.name.toLowerCase().endsWith('.csv') ? 'Text' : 'JSON')
    } catch {
      toast.error('Unable to read this file.')
    }
  }
  function download() {
    if (!result) return
    const csv = operation === 'JSON_TO_CSV' && typeof result.output === 'string'
    const file = new Blob([csv ? String(result.output) : JSON.stringify(result.output, null, 2)], {
      type: csv ? 'text/csv' : 'application/json',
    })
    const url = URL.createObjectURL(file)
    const link = document.createElement('a')
    link.href = url
    link.download = 'flowforge-transformation.' + (csv ? 'csv' : 'json')
    link.click()
    window.setTimeout(() => URL.revokeObjectURL(url), 1_000)
  }
  return (
    <>
      <div className="ff-row">
        <h1>Data Transformations</h1>
        <Link to={route(space.id, 'executions')}>Workflow execution history</Link>
      </div>
      <section className="ff-card">
        <form className="ff-form" onSubmit={(event) => void submit(event)}>
          <label>
            Operation
            <select
              value={operation}
              onChange={(event) => {
                setOperation(event.target.value)
                setResult(null)
              }}
            >
              {Object.entries(operationNames).map(([key, name]) => (
                <option key={key} value={key}>
                  {name}
                </option>
              ))}
            </select>
          </label>
          <label>
            Import JSON or CSV
            <input
              type="file"
              accept=".csv,.json"
              onChange={(event) => void importData(event.target.files?.[0])}
            />
          </label>
          <label>
            Input format
            <select
              value={format}
              onChange={(event) => setFormat(event.target.value as 'JSON' | 'Text')}
            >
              <option>JSON</option>
              <option>Text</option>
            </select>
          </label>
          <label>
            Input
            <textarea
              value={input}
              onChange={(event) => setInput(event.target.value)}
              required
              maxLength={60000}
              spellCheck={false}
            />
          </label>
          <label>
            Configuration JSON
            <textarea
              value={config}
              onChange={(event) => setConfig(event.target.value)}
              required
              maxLength={10000}
              spellCheck={false}
            />
          </label>
          <button className="button primary" disabled={busy || !canEdit(space)}>
            {busy ? 'Running…' : 'Run preview'}
          </button>
        </form>
      </section>
      {result && (
        <section className="ff-card">
          <div className="ff-row">
            <h2>Result</h2>
            <button className="button outline" onClick={download}>
              Download output
            </button>
          </div>
          <details>
            <summary>Input</summary>
            <pre className="ff-code">{JSON.stringify(result.input, null, 2)}</pre>
          </details>
          {records && (
            <div className="ff-table-wrap">
              <table>
                <thead>
                  <tr>
                    {columns.map((column) => (
                      <th key={column}>{column}</th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {records.slice(0, 25).map((record, index) => (
                    <tr key={index}>
                      {columns.map((column) => (
                        <td key={column}>{JSON.stringify(record[column]) ?? ''}</td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          <pre className="ff-code">
            {typeof result.output === 'string'
              ? result.output
              : JSON.stringify(result.output, null, 2)}
          </pre>
        </section>
      )}
    </>
  )
}
