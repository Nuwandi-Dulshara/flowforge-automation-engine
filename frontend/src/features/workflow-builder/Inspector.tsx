import { lazy, Suspense, useState } from 'react'
import { useParams } from 'react-router-dom'
import { toast } from 'sonner'
import { accountApi, json } from '../profile/accountApi'
import { spacePath, usePrivate } from '../platform/platform'
import {
  ResponsePreview,
  type Credential,
  type HttpResponse,
} from '../integrations/IntegrationPages'
import { ports, type Field, type Graph, type Issue, type NodeType, type Step } from './graph'

const LuaEditor = lazy(() => import('./LuaEditor'))
const operators = [
  'EQUALS',
  'NOT_EQUALS',
  'GREATER_THAN',
  'GREATER_OR_EQUAL',
  'LESS_THAN',
  'LESS_OR_EQUAL',
  'CONTAINS',
  'STARTS_WITH',
  'ENDS_WITH',
  'IS_EMPTY',
  'IS_NOT_EMPTY',
  'IS_NULL',
  'IS_NOT_NULL',
]
const methods = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS']
const tabs = ['General', 'Parameters', 'Input', 'Output', 'Advanced', 'Notes'] as const
const heading = (label: string) =>
  label.replace(/([a-z])([A-Z])/g, '$1 $2').replace(/^./, (letter) => letter.toUpperCase())

function JsonField({
  field,
  value,
  change,
  editable,
}: {
  field: Field
  value: unknown
  change: (value: unknown) => void
  editable: boolean
}) {
  const [draft, setDraft] = useState(value === undefined ? '' : JSON.stringify(value, null, 2))
  const [invalid, setInvalid] = useState(false)
  return (
    <label>
      {heading(field.key)}
      <textarea
        aria-invalid={invalid}
        readOnly={!editable}
        value={draft}
        spellCheck={false}
        onChange={(event) => {
          const value = event.target.value
          setDraft(value)
          try {
            change(value.trim() ? JSON.parse(value) : undefined)
            setInvalid(false)
          } catch {
            setInvalid(true)
          }
        }}
      />
      {invalid && <small role="alert">Enter valid JSON. The last valid value is retained.</small>}
    </label>
  )
}

function Parameter({
  field,
  value,
  change,
  editable,
}: {
  field: Field
  value: unknown
  change: (value: unknown) => void
  editable: boolean
}) {
  if (field.kind === 'json')
    return <JsonField field={field} value={value} change={change} editable={editable} />
  if (field.kind === 'lua')
    return (
      <Suspense fallback={<p>Loading code editor…</p>}>
        <LuaEditor value={String(value ?? '')} change={change} editable={editable} />
      </Suspense>
    )
  const label = heading(field.key) + (field.required ? ' *' : '')
  if (field.kind === 'boolean')
    return (
      <label>
        <input
          type="checkbox"
          checked={!!value}
          disabled={!editable}
          onChange={(event) => change(event.target.checked)}
        />{' '}
        {label}
      </label>
    )
  if (field.kind === 'method' || field.kind === 'operator')
    return (
      <label>
        {label}
        <select
          value={String(value ?? '')}
          disabled={!editable}
          onChange={(event) => change(event.target.value || undefined)}
        >
          <option value="">Select</option>
          {(field.kind === 'method' ? methods : operators).map((option) => (
            <option key={option} value={option}>
              {option.replaceAll('_', ' ')}
            </option>
          ))}
        </select>
      </label>
    )
  if (field.kind === 'textarea')
    return (
      <label>
        {label}
        <textarea
          value={String(value ?? '')}
          readOnly={!editable}
          maxLength={10000}
          onChange={(event) => change(event.target.value)}
        />
      </label>
    )
  return (
    <label>
      {label}
      <input
        type={
          field.kind === 'number' ? 'number' : field.kind === 'date' ? 'datetime-local' : 'text'
        }
        value={String(value ?? '')}
        readOnly={!editable}
        maxLength={10000}
        min={0}
        onChange={(event) => {
          const value = event.target.value
          change(value === '' ? undefined : field.kind === 'number' ? Number(value) : value)
        }}
      />
    </label>
  )
}

function IntegrationParameter({
  field,
  step,
  editable,
  change,
}: {
  field: Field
  step: Step
  editable: boolean
  change: (value: unknown) => void
}) {
  const { workspaceId = '' } = useParams()
  const auth = String(step.config.authentication ?? 'NONE')
  const root = spacePath(workspaceId)
  const choices = usePrivate<Credential[]>(
    root + '/credentials',
    workspaceId,
    editable && ['credentialRef', 'signingCredentialRef'].includes(field.key),
  )
  const connections = usePrivate<{ id: string; name: string; enabled: boolean }[]>(
    root + '/integrations',
    workspaceId,
    editable && field.key === 'connectionRef',
  )
  const templates = usePrivate<{ id: string; name: string }[]>(
    root + '/email-templates',
    workspaceId,
    editable && field.key === 'templateRef',
  )
  const value = step.config[field.key]
  let items: { id: string; name: string }[] | undefined
  if (field.key === 'authentication') {
    items = [
      { id: 'NONE', name: 'None' },
      { id: 'BASIC', name: 'Basic authentication' },
      { id: 'BEARER_TOKEN', name: 'Bearer token' },
      { id: 'API_KEY', name: 'API key' },
      { id: 'OAUTH2', name: 'OAuth 2.0 Client Credentials' },
    ]
  }
  if (['credentialRef', 'signingCredentialRef'].includes(field.key) && choices.data) {
    items = choices.data.filter(
      (item) =>
        (item.enabled || item.id === value) &&
        (field.key === 'signingCredentialRef'
          ? item.type === 'WEBHOOK_SECRET'
          : step.type === 'SEND_EMAIL'
            ? item.type === 'SMTP'
            : item.type === auth),
    )
  }
  if (field.key === 'connectionRef' && connections.data) {
    items = connections.data.filter((item) => item.enabled || item.id === value)
  }
  if (field.key === 'templateRef') items = templates.data
  if (!items) return <Parameter field={field} value={value} editable={editable} change={change} />
  const selected = String(value ?? '')
  return (
    <label>
      {heading(field.key)}
      <select
        disabled={!editable}
        value={selected}
        onChange={(event) => change(event.target.value || undefined)}
      >
        <option value="">
          Select {field.key === 'authentication' ? 'authentication' : 'a reference'}
        </option>
        {selected && !items.some((item) => item.id === selected) && (
          <option value={selected}>{selected}</option>
        )}
        {items.map((item) => (
          <option value={item.id} key={item.id}>
            {item.name}
          </option>
        ))}
      </select>
    </label>
  )
}

function HttpTest({ configuration }: { configuration: Step['config'] }) {
  const { workspaceId = '' } = useParams()
  const [confirmed, setConfirmed] = useState(false)
  const [busy, setBusy] = useState(false)
  const [response, setResponse] = useState<HttpResponse | null>(null)
  const modifies = ['POST', 'PUT', 'PATCH', 'DELETE'].includes(String(configuration.method))
  async function test() {
    setBusy(true)
    setResponse(null)
    try {
      setResponse(
        await accountApi<HttpResponse>(
          spacePath(workspaceId) + '/integrations/http-test?confirmMutation=' + String(confirmed),
          json('POST', configuration),
        ),
      )
    } catch (error) {
      toast.error(error instanceof Error ? error.message : 'The HTTP request could not be tested.')
    } finally {
      setBusy(false)
      setConfirmed(false)
    }
  }
  return (
    <>
      {modifies && (
        <label>
          <input
            type="checkbox"
            checked={confirmed}
            onChange={(event) => setConfirmed(event.target.checked)}
          />{' '}
          This test may modify external data.
        </label>
      )}
      {JSON.stringify(configuration).includes('{{') && (
        <p>Run the workflow to test expressions with workflow data.</p>
      )}
      <button
        type="button"
        className="button outline"
        disabled={busy || (modifies && !confirmed) || JSON.stringify(configuration).includes('{{')}
        onClick={() => void test()}
      >
        {busy ? 'Testing...' : 'Test request'}
      </button>
      {response && <ResponsePreview response={response} clear={() => setResponse(null)} />}
    </>
  )
}

export function Inspector({
  step,
  type,
  graph,
  editable,
  update,
  issue,
}: {
  step: Step
  type: NodeType
  graph: Graph
  editable: boolean
  update: (change: Partial<Step>) => void
  issue?: Issue
}) {
  const http = ['HTTP_REQUEST', 'SEND_WEBHOOK'].includes(step.type)
  const integration = http || step.type === 'SEND_EMAIL'
  const [tab, setTab] = useState<(typeof tabs)[number]>(issue?.field ? 'Parameters' : 'General')
  const config = (key: string, value: unknown) => {
    const config = { ...step.config }
    if (value === undefined) delete config[key]
    else config[key] = value
    update({ config })
  }
  return (
    <div className="wb-inspector">
      <h2>{type.name}</h2>
      <p>{type.description}</p>
      <div className="wb-actions" aria-label="Configuration sections">
        {tabs.map((name) => (
          <button key={name} aria-pressed={tab === name} onClick={() => setTab(name)}>
            {name}
          </button>
        ))}
      </div>
      {tab === 'General' && (
        <>
          <label>
            Node label
            <input
              value={step.label}
              maxLength={150}
              readOnly={!editable}
              onChange={(event) => update({ label: event.target.value })}
            />
          </label>
          <label>
            Description
            <textarea
              value={step.description ?? ''}
              maxLength={500}
              readOnly={!editable}
              onChange={(event) => update({ description: event.target.value })}
            />
          </label>
          <label>
            <input
              type="checkbox"
              checked={step.enabled}
              disabled={!editable}
              onChange={(event) => update({ enabled: event.target.checked })}
            />{' '}
            Enabled
          </label>
          <small>
            {type.category} · {step.id}
          </small>
        </>
      )}
      {tab === 'Parameters' &&
        (type.fields.length ? (
          type.fields.map((field) => (
            <div
              key={field.key}
              className={issue?.field === field.key ? 'wb-field-issue' : undefined}
            >
              {integration &&
              [
                'authentication',
                'connectionRef',
                'credentialRef',
                'templateRef',
                'signingCredentialRef',
              ].includes(field.key) ? (
                <IntegrationParameter
                  field={field}
                  step={step}
                  editable={editable}
                  change={(value) => config(field.key, value)}
                />
              ) : (
                <Parameter
                  field={field}
                  value={step.config[field.key]}
                  change={(value) => config(field.key, value)}
                  editable={editable}
                />
              )}
            </div>
          ))
        ) : (
          <p>This node has no parameters.</p>
        ))}
      {tab === 'Parameters' && http && editable && <HttpTest configuration={step.config} />}
      {tab === 'Input' && (
        <>
          <p>{type.inputs.length ? type.inputs.join(', ') : 'This trigger has no input port.'}</p>
          {graph.edges
            .filter((edge) => edge.target === step.id)
            .map((edge) => (
              <p key={edge.id}>From {graph.nodes.find((node) => node.id === edge.source)?.label}</p>
            ))}
          {step.config.exampleInput !== undefined && (
            <pre aria-label="Example input">
              {JSON.stringify(step.config.exampleInput, null, 2)}
            </pre>
          )}
        </>
      )}
      {tab === 'Output' && (
        <>
          <p>{ports(type, step.config).join(', ') || 'No output ports'}</p>
          {step.config.outputSchema !== undefined && (
            <pre aria-label="Expected output schema">
              {JSON.stringify(step.config.outputSchema, null, 2)}
            </pre>
          )}
        </>
      )}
      {tab === 'Advanced' && (
        <>
          <p>Configuration schema 1</p>
          <p>
            {type.availability === 'MANUAL_RUNTIME'
              ? 'Available for manual execution.'
              : type.availability === 'ISOLATED_LUA'
                ? 'Execution requires the configured isolated Lua worker.'
                : 'This node is available for design.'}
          </p>
          {type.fields
            .filter((field) => ['timeout', 'retries'].includes(field.key))
            .map((field) => (
              <Parameter
                key={field.key}
                field={field}
                value={step.config[field.key]}
                change={(value) => config(field.key, value)}
                editable={editable}
              />
            ))}
        </>
      )}
      {tab === 'Notes' && (
        <label>
          Node notes
          <textarea
            value={step.notes ?? ''}
            readOnly={!editable}
            maxLength={10000}
            onChange={(event) => update({ notes: event.target.value })}
          />
        </label>
      )}
    </div>
  )
}
