import { useState, type FormEvent } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'
import { accountApi, json } from '../profile/accountApi'
import {
  canAdmin,
  Dialog,
  formatDate,
  Load,
  route,
  spacePath,
  useChange,
  usePrivate,
  type Space,
  type WorkflowPage,
} from '../platform/platform'
import { Link } from 'react-router-dom'

export type Credential = {
  id: string
  name: string
  type: string
  enabled: boolean
  version: number
}

const credentialFields: Record<string, string[]> = {
  API_KEY: ['origin', 'header', 'key'],
  BEARER_TOKEN: ['origin', 'token'],
  BASIC: ['origin', 'username', 'password'],
  OAUTH2: ['origin', 'tokenUrl', 'clientId', 'clientSecret', 'scope'],
  SMTP: ['username', 'password'],
  WEBHOOK_SECRET: ['secret'],
  CUSTOM_SECRET: ['secret'],
}

const secretFields = new Set(['key', 'token', 'password', 'secret', 'clientSecret'])
const credentialLabels: Record<string, string> = {
  API_KEY: 'API key',
  BEARER_TOKEN: 'Bearer token',
  BASIC: 'Basic authentication',
  OAUTH2: 'OAuth 2.0',
  SMTP: 'SMTP',
  WEBHOOK_SECRET: 'Webhook secret',
  CUSTOM_SECRET: 'Custom secret',
}

function useSearch() {
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  return {
    query,
    page,
    setPage,
    setQuery: (value: string) => {
      setQuery(value)
      setPage(0)
    },
  }
}

function Pages({
  page,
  more,
  setPage,
}: {
  page: number
  more: boolean
  setPage: (page: number) => void
}) {
  if (page === 0 && !more) return null
  return (
    <div className="ff-row">
      <button className="button outline" disabled={page === 0} onClick={() => setPage(page - 1)}>
        Previous
      </button>
      <span>Page {page + 1}</span>
      <button className="button outline" disabled={!more} onClick={() => setPage(page + 1)}>
        Next
      </button>
    </div>
  )
}

function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : 'The operation could not be completed.'
}

function CredentialForm({
  space,
  entry,
  close,
}: {
  space: Space
  entry?: Credential
  close: () => void
}) {
  const [type, setType] = useState(entry?.type ?? 'API_KEY')
  const [replace, setReplace] = useState(!entry)
  const [busy, setBusy] = useState(false)
  const client = useQueryClient()
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    setBusy(true)
    try {
      const secret = replace
        ? Object.fromEntries(credentialFields[type].map((key) => [key, form.get(key)]))
        : undefined
      const path = spacePath(space.id) + '/credentials' + (entry ? '/' + entry.id : '')
      await accountApi(
        path,
        json(entry ? 'PUT' : 'POST', {
          name: form.get('name'),
          type,
          enabled: form.has('enabled'),
          version: entry?.version,
          secret,
        }),
      )
      await client.invalidateQueries({
        queryKey: ['platform'],
        predicate: (query) => query.queryKey[2] === space.id,
      })
      toast.success(entry ? 'Credential updated' : 'Credential created')
      close()
    } catch (error) {
      toast.error(errorMessage(error))
    } finally {
      setBusy(false)
    }
  }
  return (
    <form className="ff-form" onSubmit={(event) => void submit(event)}>
      <label>
        Name
        <input name="name" required maxLength={120} defaultValue={entry?.name} />
      </label>
      <label>
        Type
        <select value={type} disabled={!!entry} onChange={(event) => setType(event.target.value)}>
          {Object.entries(credentialLabels).map(([key, label]) => (
            <option key={key} value={key}>
              {label}
            </option>
          ))}
        </select>
      </label>
      {entry && (
        <label>
          <input
            type="checkbox"
            checked={replace}
            onChange={(event) => setReplace(event.target.checked)}
          />{' '}
          Replace secret values
        </label>
      )}
      {replace &&
        credentialFields[type].map((key) => (
          <label key={key}>
            {key === 'origin'
              ? 'Allowed HTTPS origin'
              : key === 'header'
                ? 'API key header'
                : key.replace(/([A-Z])/g, ' $1').replace(/^./, (letter) => letter.toUpperCase())}
            <input
              name={key}
              type={
                secretFields.has(key)
                  ? 'password'
                  : ['origin', 'tokenUrl'].includes(key)
                    ? 'url'
                    : 'text'
              }
              minLength={type === 'WEBHOOK_SECRET' ? 32 : undefined}
              maxLength={type === 'WEBHOOK_SECRET' ? 512 : 2048}
              autoComplete="off"
              spellCheck={false}
              required={key !== 'scope'}
            />
          </label>
        ))}
      <label>
        <input type="checkbox" name="enabled" defaultChecked={entry?.enabled ?? true} /> Enabled
      </label>
      <button className="button primary" disabled={busy}>
        Save credential
      </button>
    </form>
  )
}

function CredentialGrants({ space, entry }: { space: Space; entry: Credential }) {
  const root = spacePath(space.id)
  const path = root + '/credentials/' + entry.id + '/grants'
  const grants = usePrivate<{ userId: string; displayName: string; email: string }[]>(
    path,
    space.id,
  )
  const members = usePrivate<{ id: string; role: string; displayName: string; email: string }[]>(
    root + '/members',
    space.id,
  )
  const change = useChange(space.id)
  const choices = members.data?.filter(
    (user) =>
      ['DEVELOPER', 'OPERATOR'].includes(user.role) &&
      !grants.data?.some((grant) => grant.userId.toLowerCase() === user.id.toLowerCase()),
  )
  return (
    <Load query={grants}>
      <p>Grant individual developers or operators permission to use this credential.</p>
      {grants.data?.length === 0 && <p>No individual grants.</p>}
      {grants.data?.map((grant) => (
        <div className="ff-row" key={grant.userId}>
          <span>
            {grant.displayName} ({grant.email})
          </span>
          <button
            className="button outline"
            disabled={change.isPending}
            onClick={() =>
              change.mutate({
                path: path + '/' + grant.userId,
                method: 'DELETE',
                message: 'Credential access revoked',
              })
            }
          >
            Revoke access
          </button>
        </div>
      ))}
      <form
        className="ff-form"
        onSubmit={(event) => {
          event.preventDefault()
          const user = new FormData(event.currentTarget).get('user')
          if (!user) return
          change.mutate({
            path: path + '/' + user,
            method: 'PUT',
            message: 'Credential access granted',
          })
        }}
      >
        <label>
          Workspace member
          <select name="user" required defaultValue="">
            <option value="">Select a developer or operator</option>
            {choices?.map((user) => (
              <option key={user.id} value={user.id}>
                {user.displayName} ({user.email})
              </option>
            ))}
          </select>
        </label>
        <button className="button primary" disabled={change.isPending || !choices?.length}>
          Grant use
        </button>
      </form>
    </Load>
  )
}

function CredentialUsage({ space, entry }: { space: Space; entry: Credential }) {
  const usage = usePrivate<{
    connections: { id: string; name: string }[]
    workflows: { id: string; name: string }[]
  }>(spacePath(space.id) + '/credentials/' + entry.id + '/usage', space.id)
  return (
    <Load query={usage}>
      <h3>API connections</h3>
      {usage.data?.connections.length ? (
        <ul>
          {usage.data.connections.map((item) => (
            <li key={item.id}>{item.name}</li>
          ))}
        </ul>
      ) : (
        <p>No API connections reference this credential.</p>
      )}
      <h3>Visible workflows</h3>
      {usage.data?.workflows.length ? (
        <ul>
          {usage.data.workflows.map((item) => (
            <li key={item.id}>
              <Link to={route(space.id, 'workflows') + '/' + item.id}>{item.name}</Link>
            </li>
          ))}
        </ul>
      ) : (
        <p>No visible workflows directly reference this credential.</p>
      )}
    </Load>
  )
}

export function CredentialsPage({ space }: { space: Space }) {
  const root = spacePath(space.id) + '/credentials'
  const search = useSearch()
  const listing = usePrivate<Credential[]>(
    root + '?' + new URLSearchParams({ query: search.query, offset: String(search.page * 50) }),
    space.id,
  )
  const change = useChange(space.id)
  const [edit, setEdit] = useState<Credential | 'new' | null>(null)
  const [remove, setRemove] = useState<Credential | null>(null)
  const [usage, setUsage] = useState<Credential | null>(null)
  const [grants, setGrants] = useState<Credential | null>(null)
  return (
    <>
      <div className="ff-row">
        <h1>Credentials</h1>
        {canAdmin(space) && (
          <button className="button primary" onClick={() => setEdit('new')}>
            New credential
          </button>
        )}
      </div>
      <section className="ff-card">
        <label className="ff-form">
          Search credentials
          <input
            value={search.query}
            maxLength={120}
            onChange={(event) => search.setQuery(event.target.value)}
          />
        </label>
        <Load query={listing}>
          {listing.data?.length === 0 && <p>No matching credentials.</p>}
          {listing.data?.map((entry) => (
            <div className="ff-row" key={entry.id}>
              <div>
                <strong>{entry.name}</strong>
                <p>
                  {credentialLabels[entry.type] ?? entry.type} ·{' '}
                  {entry.enabled ? 'Enabled' : 'Disabled'}
                </p>
              </div>
              <button
                className="button outline"
                onClick={() =>
                  void navigator.clipboard.writeText(entry.id).then(
                    () => toast.success('Reference copied'),
                    () => toast.error('Could not copy reference'),
                  )
                }
              >
                Copy reference
              </button>
              <button className="button outline" onClick={() => setUsage(entry)}>
                Usage
              </button>
              {canAdmin(space) && (
                <>
                  <button className="button outline" onClick={() => setGrants(entry)}>
                    Manage access
                  </button>
                  <button className="button outline" onClick={() => setEdit(entry)}>
                    Edit
                  </button>
                  <button className="button outline" onClick={() => setRemove(entry)}>
                    Delete
                  </button>
                </>
              )}
            </div>
          ))}
          <Pages page={search.page} setPage={search.setPage} more={listing.data?.length === 50} />
        </Load>
      </section>
      {edit && (
        <Dialog
          title={edit === 'new' ? 'New credential' : 'Edit credential'}
          close={() => setEdit(null)}
        >
          <CredentialForm
            space={space}
            entry={edit === 'new' ? undefined : edit}
            close={() => setEdit(null)}
          />
        </Dialog>
      )}
      {grants && (
        <Dialog title={grants.name + ' access'} close={() => setGrants(null)}>
          <CredentialGrants space={space} entry={grants} />
        </Dialog>
      )}
      {usage && (
        <Dialog title={usage.name + ' usage'} close={() => setUsage(null)}>
          <CredentialUsage space={space} entry={usage} />
        </Dialog>
      )}
      {remove && (
        <Dialog title="Delete credential" close={() => setRemove(null)}>
          <p>
            Delete {remove.name}? Integrations using this credential will require a replacement.
          </p>
          <button
            className="button outline"
            disabled={change.isPending}
            onClick={() =>
              change.mutate(
                {
                  path: root + '/' + remove.id + '?version=' + remove.version,
                  method: 'DELETE',
                  message: 'Credential deleted',
                },
                { onSuccess: () => setRemove(null) },
              )
            }
          >
            Delete credential
          </button>
        </Dialog>
      )}
    </>
  )
}

type Connection = {
  id: string
  name: string
  category: string
  baseUrl: string
  authentication: string
  credentialId: string | null
  enabled: boolean
  version: number
  lastSuccessAt: string | null
  lastFailureAt: string | null
}

export type HttpResponse = {
  statusCode: number
  successful: boolean
  durationMs: number
  headers: Record<string, string>
  body: unknown
}

export function ResponsePreview({
  response,
  clear,
}: {
  response: HttpResponse
  clear: () => void
}) {
  const [tab, setTab] = useState<'Body' | 'Headers' | 'Raw'>('Body')
  const output =
    tab === 'Raw' && typeof response.body === 'string'
      ? response.body
      : JSON.stringify(tab === 'Headers' ? response.headers : response.body, null, 2)
  function download() {
    const url = URL.createObjectURL(
      new Blob([JSON.stringify(response, null, 2)], { type: 'application/json' }),
    )
    const link = document.createElement('a')
    link.href = url
    link.download = 'flowforge-http-response.json'
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 1_000)
  }
  return (
    <section className="ff-card" aria-label="Response preview">
      <p role="status">
        <strong>HTTP {response.statusCode}</strong> · {response.durationMs} ms
      </p>
      <div className="ff-row">
        {(['Body', 'Headers', 'Raw'] as const).map((name) => (
          <button
            type="button"
            className="button outline"
            key={name}
            aria-pressed={name === tab}
            onClick={() => setTab(name)}
          >
            {name}
          </button>
        ))}
      </div>
      <pre className="ff-code">{output}</pre>
      <div className="ff-row">
        <button
          type="button"
          className="button outline"
          onClick={() =>
            void navigator.clipboard.writeText(output).then(
              () => toast.success('Response copied'),
              () => toast.error('Could not copy response'),
            )
          }
        >
          Copy
        </button>
        <button type="button" className="button outline" onClick={download}>
          Download
        </button>
        <button type="button" className="button outline" onClick={clear}>
          Clear
        </button>
      </div>
    </section>
  )
}

function ConnectionForm({
  space,
  entry,
  duplicate,
  close,
}: {
  space: Space
  entry?: Connection
  duplicate: boolean
  close: () => void
}) {
  const root = spacePath(space.id)
  const change = useChange(space.id)
  const [auth, setAuth] = useState(entry?.authentication ?? 'NONE')
  const credentials = usePrivate<Credential[]>(root + '/credentials', space.id)
  const create = duplicate || !entry
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const values = new FormData(event.currentTarget)
    change.mutate(
      {
        path: root + '/integrations' + (create ? '' : '/' + entry.id),
        method: create ? 'POST' : 'PUT',
        body: {
          ...Object.fromEntries(values),
          authentication: auth,
          credentialId: values.get('credentialId') || null,
          version: create ? undefined : entry.version,
          enabled: values.has('enabled'),
        },
        message: 'API connection saved',
      },
      { onSuccess: close },
    )
  }
  return (
    <form className="ff-form" onSubmit={submit}>
      <label>
        Name
        <input
          name="name"
          required
          maxLength={120}
          defaultValue={duplicate ? (entry?.name ?? '').slice(0, 113) + ' (copy)' : entry?.name}
        />
      </label>
      <label>
        Base URL
        <input name="baseUrl" type="url" required maxLength={2048} defaultValue={entry?.baseUrl} />
      </label>
      <label>
        Category
        <input name="category" maxLength={80} defaultValue={entry?.category ?? 'REST APIs'} />
      </label>
      <label>
        Authentication
        <select value={auth} onChange={(event) => setAuth(event.target.value)}>
          {['NONE', 'BASIC', 'BEARER_TOKEN', 'API_KEY', 'OAUTH2'].map((key) => (
            <option value={key} key={key}>
              {credentialLabels[key] ?? 'None'}
            </option>
          ))}
        </select>
      </label>
      {auth !== 'NONE' && (
        <label>
          Credential
          <select key={auth} name="credentialId" required defaultValue={entry?.credentialId ?? ''}>
            <option value="">Select a credential</option>
            {credentials.data
              ?.filter(
                (item) => item.type === auth && (item.enabled || item.id === entry?.credentialId),
              )
              .map((item) => (
                <option key={item.id} value={item.id}>
                  {item.name}
                </option>
              ))}
          </select>
        </label>
      )}
      <label>
        <input name="enabled" type="checkbox" defaultChecked={entry?.enabled ?? true} /> Enabled
      </label>
      <button className="button primary" disabled={change.isPending}>
        Save connection
      </button>
    </form>
  )
}

function ConnectionHistory({ space, entry }: { space: Space; entry: Connection }) {
  const [page, setPage] = useState(0)
  const history = usePrivate<
    {
      id: number
      successful: boolean
      statusCode: number | null
      errorCode: string | null
      durationMs: number
      createdAt: string
    }[]
  >(spacePath(space.id) + '/integrations/' + entry.id + '/history?page=' + page, space.id)
  return (
    <Load query={history}>
      {history.data?.length === 0 && <p>No recorded requests.</p>}
      <ul>
        {history.data?.map((item) => (
          <li key={item.id}>
            {formatDate(item.createdAt)} /{' '}
            {item.statusCode ? 'HTTP ' + item.statusCode : item.errorCode} / {item.durationMs} ms
          </li>
        ))}
      </ul>
      <Pages page={page} setPage={setPage} more={history.data?.length === 25} />
    </Load>
  )
}

export function IntegrationsPage({ space }: { space: Space }) {
  const root = spacePath(space.id) + '/integrations'
  const search = useSearch()
  const listing = usePrivate<Connection[]>(
    root + '?' + new URLSearchParams({ query: search.query, page: String(search.page) }),
    space.id,
  )
  const stats = usePrivate<{ total: number; connected: number; failed: number }>(
    root + '/stats',
    space.id,
  )
  const [edit, setEdit] = useState<{ entry?: Connection; duplicate: boolean } | null>(null)
  const [remove, setRemove] = useState<Connection | null>(null)
  const [history, setHistory] = useState<Connection | null>(null)
  const [busy, setBusy] = useState<string | null>(null)
  const [preview, setPreview] = useState<HttpResponse | null>(null)
  const change = useChange(space.id)
  async function test(id: string) {
    setBusy(id)
    setPreview(null)
    try {
      setPreview(await accountApi<HttpResponse>(root + '/' + id + '/test', { method: 'POST' }))
    } catch (error) {
      toast.error(errorMessage(error))
    } finally {
      setBusy(null)
      void listing.refetch()
      void stats.refetch()
    }
  }
  return (
    <>
      <div className="ff-row">
        <h1>Integrations</h1>
        {canAdmin(space) && (
          <button className="button primary" onClick={() => setEdit({ duplicate: false })}>
            New API connection
          </button>
        )}
      </div>
      {stats.data && (
        <div className="ff-card ff-row">
          <span>
            Total <strong>{stats.data.total}</strong>
          </span>
          <span>
            Connected <strong>{stats.data.connected}</strong>
          </span>
          <span>
            Disconnected{' '}
            <strong>{stats.data.total - stats.data.connected - stats.data.failed}</strong>
          </span>
          <span>
            Failed <strong>{stats.data.failed}</strong>
          </span>
        </div>
      )}
      <section className="ff-card">
        <h2>API connections</h2>
        <label className="ff-form">
          Search connections
          <input
            value={search.query}
            maxLength={120}
            onChange={(event) => search.setQuery(event.target.value)}
          />
        </label>
        <Load query={listing}>
          {listing.data?.length === 0 && <p>No matching connections.</p>}
          {listing.data?.map((entry) => (
            <div className="ff-row" key={entry.id}>
              <div>
                <strong>{entry.name}</strong>
                <p>
                  {entry.category} · {entry.baseUrl}
                </p>
                {entry.lastSuccessAt && <p>Last success {formatDate(entry.lastSuccessAt)}</p>}
                {entry.lastFailureAt && <p>Last failure {formatDate(entry.lastFailureAt)}</p>}
              </div>
              <button
                className="button outline"
                disabled={busy !== null || !entry.enabled || !!space.archivedAt}
                onClick={() => void test(entry.id)}
              >
                {busy === entry.id ? 'Testing…' : 'Test connection'}
              </button>
              <button className="button outline" onClick={() => setHistory(entry)}>
                Request history
              </button>
              {canAdmin(space) && (
                <>
                  <button
                    className="button outline"
                    onClick={() => setEdit({ entry, duplicate: false })}
                  >
                    Edit
                  </button>
                  <button
                    className="button outline"
                    onClick={() => setEdit({ entry, duplicate: true })}
                  >
                    Duplicate
                  </button>
                  <button className="button outline" onClick={() => setRemove(entry)}>
                    Delete
                  </button>
                </>
              )}
            </div>
          ))}
          <Pages page={search.page} setPage={search.setPage} more={listing.data?.length === 25} />
        </Load>
      </section>
      {preview && <ResponsePreview response={preview} clear={() => setPreview(null)} />}
      <section className="ff-card">
        <h2>Workflow integrations</h2>
        <p>
          Generic REST API, SMTP email, incoming webhook and outgoing webhook are available as
          workflow integrations.
        </p>
        <p>
          Gmail, Microsoft Outlook, Slack, Discord, Telegram, Microsoft Teams, GitHub, Google
          Sheets, Google Drive, Trello, Notion and Jira are unverified provider configurations.
        </p>
        {space.role === 'ADMIN' && (
          <Link to={route(space.id, 'webhooks')}>Manage incoming webhooks</Link>
        )}
      </section>
      {edit && (
        <Dialog
          title={
            edit.duplicate
              ? 'Duplicate API connection'
              : edit.entry
                ? 'Edit API connection'
                : 'New API connection'
          }
          close={() => setEdit(null)}
        >
          <ConnectionForm
            space={space}
            entry={edit.entry}
            duplicate={edit.duplicate}
            close={() => setEdit(null)}
          />
        </Dialog>
      )}
      {history && (
        <Dialog title={history.name + ' request history'} close={() => setHistory(null)}>
          <ConnectionHistory space={space} entry={history} />
        </Dialog>
      )}
      {remove && (
        <Dialog title="Delete API connection" close={() => setRemove(null)}>
          <p>Delete {remove.name}? Workflows using this connection will require a replacement.</p>
          <button
            className="button outline"
            disabled={change.isPending}
            onClick={() =>
              change.mutate(
                {
                  path: root + '/' + remove.id + '?version=' + remove.version,
                  method: 'DELETE',
                  message: 'API connection deleted',
                },
                { onSuccess: () => setRemove(null) },
              )
            }
          >
            Delete connection
          </button>
        </Dialog>
      )}
    </>
  )
}

type Webhook = {
  id: string
  name: string
  workflowId: string
  method: string
  authentication: string
  credentialId: string | null
  enabled: boolean
  version: number
  webhookKey: string
}

function WorkflowPicker({ space, value }: { space: Space; value?: string }) {
  const workflows = usePrivate<WorkflowPage>(spacePath(space.id) + '/workflows?size=50', space.id)
  return (
    <label>
      Workflow
      <select name="workflowId" required defaultValue={value ?? ''}>
        <option value="">Select a workflow</option>
        {workflows.data?.items.map((workflow) => (
          <option value={workflow.id} key={workflow.id}>
            {workflow.name}
          </option>
        ))}
        {value && !workflows.data?.items.some((workflow) => workflow.id === value) && (
          <option value={value}>{value}</option>
        )}
      </select>
    </label>
  )
}

function WebhookForm({
  space,
  entry,
  close,
}: {
  space: Space
  entry?: Webhook
  close: () => void
}) {
  const root = spacePath(space.id)
  const change = useChange(space.id)
  const [auth, setAuth] = useState(entry?.authentication ?? 'HMAC_SHA256')
  const credentials = usePrivate<Credential[]>(root + '/credentials', space.id)
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const values = new FormData(event.currentTarget)
    change.mutate(
      {
        path: root + '/webhooks' + (entry ? '/' + entry.id : ''),
        method: entry ? 'PUT' : 'POST',
        body: {
          ...Object.fromEntries(values),
          authentication: auth,
          credentialId: values.get('credentialId') || null,
          version: entry?.version,
          enabled: values.has('enabled'),
        },
        message: 'Webhook saved',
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
      <WorkflowPicker space={space} value={entry?.workflowId} />
      <label>
        Method
        <select name="method" defaultValue={entry?.method ?? 'POST'}>
          {['POST', 'PUT', 'PATCH'].map((method) => (
            <option key={method}>{method}</option>
          ))}
        </select>
      </label>
      <label>
        Authentication
        <select value={auth} onChange={(event) => setAuth(event.target.value)}>
          <option value="HMAC_SHA256">HMAC-SHA256</option>
          <option value="SHARED_SECRET">Shared secret</option>
          <option value="API_KEY">API key</option>
          <option value="NONE">Public (unauthenticated)</option>
        </select>
      </label>
      {auth !== 'NONE' && (
        <label>
          Webhook secret
          <select name="credentialId" required defaultValue={entry?.credentialId ?? ''}>
            <option value="">Select a webhook secret</option>
            {credentials.data
              ?.filter(
                (item) =>
                  item.type === 'WEBHOOK_SECRET' &&
                  (item.enabled || item.id === entry?.credentialId),
              )
              .map((item) => (
                <option value={item.id} key={item.id}>
                  {item.name}
                </option>
              ))}
          </select>
        </label>
      )}
      {auth === 'NONE' && <p>Anyone with the URL can start this workflow.</p>}
      <label>
        <input type="checkbox" name="enabled" defaultChecked={entry?.enabled ?? false} /> Enabled
      </label>
      <button className="button primary" disabled={change.isPending}>
        Save webhook
      </button>
    </form>
  )
}

function WebhookHistory({ space, entry }: { space: Space; entry: Webhook }) {
  const [page, setPage] = useState(0)
  const change = useChange(space.id)
  const [replay, setReplay] = useState<string | null>(null)
  const events = usePrivate<
    { eventId: string; executionId: string; receivedAt: string; status: string | null }[]
  >(spacePath(space.id) + '/webhooks/' + entry.id + '/events?page=' + page, space.id)
  return (
    <Load query={events}>
      {events.data?.length === 0 && <p>No accepted events.</p>}
      <ul>
        {events.data?.map((event) => (
          <li key={event.eventId}>
            <strong>{event.eventId}</strong> / {formatDate(event.receivedAt)} /{' '}
            {event.status ?? 'Unavailable'}
            {canAdmin(space) &&
              entry.enabled &&
              event.status &&
              ['SUCCESS', 'FAILED', 'TIMED_OUT', 'CANCELLED'].includes(event.status) && (
                <button className="button outline" onClick={() => setReplay(event.eventId)}>
                  Replay
                </button>
              )}
          </li>
        ))}
      </ul>
      <Pages page={page} setPage={setPage} more={events.data?.length === 25} />
      {replay && (
        <div role="group" aria-label="Confirm webhook replay">
          <p>Replay {replay}? The workflow will run again with the original event data.</p>
          <button
            className="button primary"
            disabled={change.isPending}
            onClick={() =>
              change.mutate(
                {
                  path:
                    spacePath(space.id) +
                    '/webhooks/' +
                    entry.id +
                    '/events/' +
                    encodeURIComponent(replay) +
                    '/replay',
                  method: 'POST',
                  message: 'Webhook replay queued',
                },
                { onSuccess: () => setReplay(null) },
              )
            }
          >
            Confirm replay
          </button>
          <button className="button outline" onClick={() => setReplay(null)}>
            Cancel
          </button>
        </div>
      )}
    </Load>
  )
}

export function WebhooksPage({ space }: { space: Space }) {
  const root = spacePath(space.id) + '/webhooks'
  const [page, setPage] = useState(0)
  const listing = usePrivate<Webhook[]>(root + '?page=' + page, space.id)
  const [edit, setEdit] = useState<Webhook | 'new' | null>(null)
  const [history, setHistory] = useState<Webhook | null>(null)
  const [rotate, setRotate] = useState<Webhook | null>(null)
  const [remove, setRemove] = useState<Webhook | null>(null)
  const change = useChange(space.id)
  return (
    <>
      <div className="ff-row">
        <h1>Webhooks</h1>
        {canAdmin(space) && (
          <button className="button primary" onClick={() => setEdit('new')}>
            New webhook
          </button>
        )}
      </div>
      <Load query={listing}>
        {listing.data?.length === 0 && <p>No webhooks configured.</p>}
        {listing.data?.map((entry) => (
          <section className="ff-card" key={entry.id}>
            <h2>{entry.name}</h2>
            <p>
              {entry.method} · {entry.enabled ? 'Enabled' : 'Disabled'}
            </p>
            <code className="ff-code">
              {(import.meta.env.VITE_API_ORIGIN || window.location.origin) +
                '/api/v1/hooks/' +
                entry.webhookKey}
            </code>
            <div className="ff-row">
              <button className="button outline" onClick={() => setHistory(entry)}>
                Event history
              </button>
              {canAdmin(space) && (
                <>
                  <button className="button outline" onClick={() => setEdit(entry)}>
                    Edit
                  </button>
                  <button className="button outline" onClick={() => setRotate(entry)}>
                    Rotate URL
                  </button>
                  <button className="button outline" onClick={() => setRemove(entry)}>
                    Delete
                  </button>
                </>
              )}
            </div>
          </section>
        ))}
        <Pages page={page} setPage={setPage} more={listing.data?.length === 25} />
      </Load>
      {edit && (
        <Dialog title={edit === 'new' ? 'New webhook' : 'Edit webhook'} close={() => setEdit(null)}>
          <WebhookForm
            space={space}
            entry={edit === 'new' ? undefined : edit}
            close={() => setEdit(null)}
          />
        </Dialog>
      )}
      {history && (
        <Dialog title={history.name + ' event history'} close={() => setHistory(null)}>
          <WebhookHistory space={space} entry={history} />
        </Dialog>
      )}
      {remove && (
        <Dialog title="Delete webhook" close={() => setRemove(null)}>
          <p>Delete {remove.name}? Its URL will stop accepting requests.</p>
          <button
            className="button outline"
            disabled={change.isPending}
            onClick={() =>
              change.mutate(
                {
                  path: root + '/' + remove.id + '?version=' + remove.version,
                  method: 'DELETE',
                  message: 'Webhook deleted',
                },
                { onSuccess: () => setRemove(null) },
              )
            }
          >
            Delete webhook
          </button>
        </Dialog>
      )}
      {rotate && (
        <Dialog title="Rotate webhook URL" close={() => setRotate(null)}>
          <p>The previous URL will stop accepting requests.</p>
          <button
            className="button primary"
            disabled={change.isPending}
            onClick={() =>
              change.mutate(
                {
                  path: root + '/' + rotate.id + '/rotate-key?version=' + rotate.version,
                  method: 'POST',
                  message: 'Webhook URL rotated',
                },
                { onSuccess: () => setRotate(null) },
              )
            }
          >
            Rotate URL
          </button>
        </Dialog>
      )}
    </>
  )
}

type Schedule = {
  id: string
  name: string
  workflowId: string
  type: 'ONCE' | 'INTERVAL' | 'CRON'
  cron: string | null
  intervalSeconds: number | null
  timeZone: string
  startsAt: string
  nextRunAt: string | null
  lastStatus: string | null
  enabled: boolean
  version: number
  misfirePolicy: string
  overlapPolicy: string
}

function ScheduleForm({
  space,
  entry,
  close,
}: {
  space: Space
  entry?: Schedule
  close: () => void
}) {
  const root = spacePath(space.id) + '/schedules'
  const change = useChange(space.id)
  const [type, setType] = useState<Schedule['type']>(entry?.type ?? 'ONCE')
  const [cron, setCron] = useState(entry?.cron ?? '0 0 8 * * *')
  const [preview, setPreview] = useState<string[]>([])
  const [busy, setBusy] = useState(false)
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const values = new FormData(event.currentTarget)
    const submitter = (event.nativeEvent as SubmitEvent).submitter
    const timing = {
      type,
      cron: type === 'CRON' ? cron : null,
      intervalSeconds: type === 'INTERVAL' ? Number(values.get('intervalSeconds')) : null,
      timeZone: String(values.get('timeZone')),
      startsAt: values.get('startsAt') + ':00Z',
    }
    if (submitter?.getAttribute('name') === 'preview') {
      setBusy(true)
      try {
        setPreview(await accountApi<string[]>(root + '/preview', json('POST', timing)))
      } catch (error) {
        toast.error(errorMessage(error))
        setPreview([])
      } finally {
        setBusy(false)
      }
      return
    }
    change.mutate(
      {
        path: root + (entry ? '/' + entry.id : ''),
        method: entry ? 'PUT' : 'POST',
        body: {
          name: values.get('name'),
          workflowId: values.get('workflowId'),
          enabled: values.has('enabled'),
          version: entry?.version,
          misfirePolicy: values.get('misfirePolicy'),
          overlapPolicy: values.get('overlapPolicy'),
          timing,
        },
        message: 'Schedule saved',
      },
      { onSuccess: close },
    )
  }
  return (
    <form className="ff-form" onSubmit={(event) => void submit(event)}>
      <label>
        Name
        <input name="name" maxLength={120} defaultValue={entry?.name} required />
      </label>
      <WorkflowPicker space={space} value={entry?.workflowId} />
      <label>
        Schedule type
        <select
          value={type}
          onChange={(event) => {
            setType(event.target.value as Schedule['type'])
            setPreview([])
          }}
        >
          <option value="ONCE">One time</option>
          <option value="INTERVAL">Interval</option>
          <option value="CRON">Cron</option>
        </select>
      </label>
      <label>
        Start time (UTC)
        <input
          name="startsAt"
          type="datetime-local"
          required
          defaultValue={entry?.startsAt.slice(0, 16)}
        />
      </label>
      <label>
        Time zone
        <input
          name="timeZone"
          maxLength={80}
          defaultValue={entry?.timeZone ?? Intl.DateTimeFormat().resolvedOptions().timeZone}
          required
        />
      </label>
      {type === 'INTERVAL' && (
        <label>
          Interval in seconds
          <input
            type="number"
            name="intervalSeconds"
            min={60}
            max={31536000}
            defaultValue={entry?.intervalSeconds ?? 300}
            required
          />
        </label>
      )}
      {type === 'CRON' && (
        <>
          <label>
            Examples
            <select
              defaultValue=""
              onChange={(event) => {
                if (event.target.value) setCron(event.target.value)
                setPreview([])
              }}
            >
              <option value="">Choose a preset</option>
              <option value="0 0 8 * * *">Daily at 8 AM</option>
              <option value="0 0 8 * * MON">Mondays at 8 AM</option>
              <option value="0 0 8 1 * *">First of the month at 8 AM</option>
            </select>
          </label>
          <label>
            Cron expression
            <input
              value={cron}
              onChange={(event) => {
                setCron(event.target.value)
                setPreview([])
              }}
              maxLength={120}
              required
            />
          </label>
        </>
      )}
      <label>
        Missed occurrences
        <select name="misfirePolicy" defaultValue={entry?.misfirePolicy ?? 'SKIP'}>
          <option value="SKIP">Skip</option>
          <option value="FIRE_ONCE">Run once after recovery</option>
          <option value="CATCH_UP">Catch up to five occurrences</option>
        </select>
      </label>
      <label>
        Overlapping executions
        <select name="overlapPolicy" defaultValue={entry?.overlapPolicy ?? 'SKIP'}>
          <option value="SKIP">Skip during an active run</option>
          <option value="ALLOW">Allow overlap</option>
          <option value="QUEUE">Wait for the active run</option>
        </select>
      </label>
      <label>
        <input type="checkbox" name="enabled" defaultChecked={entry?.enabled ?? true} /> Enabled
      </label>
      <div className="ff-row">
        <button className="button outline" name="preview" disabled={busy || change.isPending}>
          Preview upcoming runs
        </button>
        <button className="button primary" disabled={busy || change.isPending}>
          Save schedule
        </button>
      </div>
      {preview.length > 0 && (
        <ol>
          {preview.map((instant) => (
            <li key={instant}>{formatDate(instant, 'UTC')} UTC</li>
          ))}
        </ol>
      )}
    </form>
  )
}

function ScheduleHistory({ space, entry }: { space: Space; entry: Schedule }) {
  const [page, setPage] = useState(0)
  const runs = usePrivate<{ scheduledAt: string; status: string; executionId: string | null }[]>(
    spacePath(space.id) + '/schedules/' + entry.id + '/runs?page=' + page,
    space.id,
  )
  return (
    <Load query={runs}>
      {runs.data?.length === 0 && <p>No recorded occurrences.</p>}
      <ul>
        {runs.data?.map((run) => (
          <li key={run.scheduledAt}>
            {formatDate(run.scheduledAt)} · {run.status}
            {run.executionId && ' · ' + run.executionId}
          </li>
        ))}
      </ul>
      <Pages page={page} setPage={setPage} more={runs.data?.length === 25} />
    </Load>
  )
}

function ScheduleCalendar({ space }: { space: Space }) {
  const [month, setMonth] = useState(() => new Date().toISOString().slice(0, 7))
  const [year, number] = month.split('-').map(Number)
  const next = new Date(Date.UTC(year, number, 1)).toISOString().slice(0, 10)
  const events = usePrivate<{ scheduleId: string; name: string; at: string; timeZone: string }[]>(
    spacePath(space.id) +
      '/schedules/calendar?' +
      new URLSearchParams({ from: month + '-01', through: next }),
    space.id,
  )
  const groups = new Map<
    string,
    { scheduleId: string; name: string; at: string; timeZone: string }[]
  >()
  events.data?.forEach((item) => {
    const day = item.at.slice(0, 10)
    groups.set(day, [...(groups.get(day) ?? []), item])
  })
  return (
    <section className="ff-card">
      <div className="ff-row">
        <h2>Schedule calendar</h2>
        <label>
          Month (UTC){' '}
          <input
            type="month"
            min="2000-01"
            max="2100-01"
            value={month}
            onChange={(event) => {
              if (/^\d{4}-\d{2}$/.test(event.target.value)) setMonth(event.target.value)
            }}
          />
        </label>
      </div>
      <Load query={events}>
        {events.data?.length === 0 && <p>No upcoming occurrences in this month.</p>}
        {[...groups].map(([day, items]) => (
          <section key={day}>
            <h3>{day}</h3>
            <ul>
              {items.map((item) => (
                <li key={item.scheduleId + item.at}>
                  {item.name} / {formatDate(item.at, 'UTC')} UTC
                </li>
              ))}
            </ul>
          </section>
        ))}
        {events.data?.length === 500 && <p>Showing the first 500 occurrences for this month.</p>}
      </Load>
    </section>
  )
}

export function SchedulesPage({ space }: { space: Space }) {
  const [page, setPage] = useState(0)
  const listing = usePrivate<Schedule[]>(spacePath(space.id) + '/schedules?page=' + page, space.id)
  const [edit, setEdit] = useState<Schedule | 'new' | null>(null)
  const [history, setHistory] = useState<Schedule | null>(null)
  const [remove, setRemove] = useState<Schedule | null>(null)
  const change = useChange(space.id)
  const [calendar, setCalendar] = useState(false)
  return (
    <>
      <div className="ff-row">
        <h1>Schedules</h1>
        {canAdmin(space) && (
          <button className="button primary" onClick={() => setEdit('new')}>
            New schedule
          </button>
        )}
      </div>
      <button
        className="button outline"
        aria-expanded={calendar}
        onClick={() => setCalendar(!calendar)}
      >
        {calendar ? 'Hide calendar' : 'Show calendar'}
      </button>
      {calendar && <ScheduleCalendar space={space} />}
      <Load query={listing}>
        {listing.data?.length === 0 && <p>No schedules configured.</p>}
        {listing.data?.map((entry) => (
          <section className="ff-card" key={entry.id}>
            <h2>{entry.name}</h2>
            <p>
              {entry.type} · {entry.enabled ? 'Enabled' : 'Disabled'} · {entry.timeZone}
            </p>
            {entry.nextRunAt && <p>Next execution {formatDate(entry.nextRunAt, entry.timeZone)}</p>}
            {entry.lastStatus && <p>Last occurrence {entry.lastStatus}</p>}
            <div className="ff-row">
              <button className="button outline" onClick={() => setHistory(entry)}>
                Run history
              </button>
              {canAdmin(space) && (
                <>
                  <button className="button outline" onClick={() => setEdit(entry)}>
                    Edit
                  </button>
                  <button className="button outline" onClick={() => setRemove(entry)}>
                    Delete
                  </button>
                </>
              )}
            </div>
          </section>
        ))}
        <Pages page={page} setPage={setPage} more={listing.data?.length === 25} />
      </Load>
      {edit && (
        <Dialog
          title={edit === 'new' ? 'New schedule' : 'Edit schedule'}
          close={() => setEdit(null)}
        >
          <ScheduleForm
            space={space}
            entry={edit === 'new' ? undefined : edit}
            close={() => setEdit(null)}
          />
        </Dialog>
      )}
      {remove && (
        <Dialog title="Delete schedule" close={() => setRemove(null)}>
          <p>Delete {remove.name}? Future occurrences will be cancelled.</p>
          <button
            className="button outline"
            disabled={change.isPending}
            onClick={() =>
              change.mutate(
                {
                  path:
                    spacePath(space.id) + '/schedules/' + remove.id + '?version=' + remove.version,
                  method: 'DELETE',
                  message: 'Schedule deleted',
                },
                { onSuccess: () => setRemove(null) },
              )
            }
          >
            Delete schedule
          </button>
        </Dialog>
      )}
      {history && (
        <Dialog title={history.name + ' run history'} close={() => setHistory(null)}>
          <ScheduleHistory space={space} entry={history} />
        </Dialog>
      )}
    </>
  )
}
