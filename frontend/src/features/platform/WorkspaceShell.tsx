import { lazy, Suspense, useEffect, useState, type CSSProperties, type FormEvent } from 'react'
import {
  Activity,
  ChevronDown,
  FolderTree,
  LayoutDashboard,
  CalendarClock,
  Bell,
  Table2,
  KeyRound,
  Plug,
  Webhook,
  Menu,
  Settings,
  Star,
  Users,
  Workflow as FlowIcon,
  Zap,
} from 'lucide-react'
import { Link, NavLink, Navigate, useNavigate, useParams } from 'react-router-dom'
import { useQueryClient } from '@tanstack/react-query'
import { accountApi, json } from '../profile/accountApi'
import { useSession } from '../../stores/session'
import {
  Dialog,
  Load,
  canEdit,
  entityMatches,
  route,
  spacePath,
  useChange,
  usePrivate,
  type Space,
} from './platform'
import { Dashboard } from './Dashboard'
import { WorkflowScreen } from './WorkflowScreen'
import { OrganisationScreen, SettingsScreen, TeamScreen } from './WorkspaceManagement'
import './platform.css'

const ExecutionHistory = lazy(() => import('./ExecutionHistory'))

const IntegrationsPage = lazy(async () => ({
  default: (await import('../integrations/IntegrationPages')).IntegrationsPage,
}))
const CredentialsPage = lazy(async () => ({
  default: (await import('../integrations/IntegrationPages')).CredentialsPage,
}))
const WebhooksPage = lazy(async () => ({
  default: (await import('../integrations/IntegrationPages')).WebhooksPage,
}))
const SchedulesPage = lazy(async () => ({
  default: (await import('../integrations/IntegrationPages')).SchedulesPage,
}))

const NotificationsPage = lazy(async () => ({
  default: (await import('../integrations/AutomationPages')).NotificationsPage,
}))
const TransformationsPage = lazy(async () => ({
  default: (await import('../integrations/AutomationPages')).TransformationsPage,
}))

const TemplateMarketplace = lazy(async () => ({
  default: (await import('../advanced/WorkflowPages')).TemplateMarketplace,
}))

const AuditPage = lazy(async () => ({
  default: (await import('../advanced/OperationsPages')).AuditPage,
}))

const integrationPermissions = (space: Space, page: string) => {
  if (page === 'integrations' || page === 'credentials' || page === 'transformations')
    return ['ADMIN', 'DEVELOPER'].includes(space.role)
  if (page === 'audit') return space.role === 'ADMIN'
  if (page === 'schedules' || page === 'webhooks') return space.role === 'ADMIN'
  return true
}

const sections = [
  ['overview', 'Overview', LayoutDashboard],
  ['workflows', 'All workflows', FlowIcon],
  ['executions', 'Executions', Activity],
  ['templates', 'Templates', FolderTree],
  ['audit', 'Audit logs', Activity],
  ['integrations', 'Integrations', Plug],
  ['credentials', 'Credentials', KeyRound],
  ['webhooks', 'Webhooks', Webhook],
  ['schedules', 'Schedules', CalendarClock],
  ['notifications', 'Notifications', Bell],
  ['transformations', 'Data Transformations', Table2],
  ['folders', 'Workflow folders', FolderTree],
  ['favourites', 'Favourites', Star],
  ['team', 'Team members', Users],
  ['settings', 'Settings', Settings],
  ['health', 'System health', Activity],
] as const
const future = [
  ['Workspace', 'Templates · Phase 6'],
  ['Automation', 'Lua scripts · Phase 4', 'Approvals · Future'],
  ['Resources', 'Global variables · Future'],
  ['Monitoring', 'Analytics · Phase 4', 'Application logs · Phase 6', 'Audit logs · Phase 6'],
  ['Administration', 'Backup and recovery · Phase 6'],
]

function WorkspaceForm({ close }: { close: () => void }) {
  const navigate = useNavigate()
  const change = useChange()
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const values = new FormData(event.currentTarget)
    change.mutate(
      {
        path: '/workspaces',
        method: 'POST',
        body: Object.fromEntries(values),
        message: 'Workspace created',
      },
      {
        onSuccess: (result) => {
          close()
          void navigate(route((result as Space).id))
        },
      },
    )
  }
  return (
    <form className="ff-form" onSubmit={submit}>
      <label>
        Workspace name
        <input name="name" maxLength={120} required autoFocus />
      </label>
      <label>
        Description
        <textarea name="description" maxLength={2000} />
      </label>
      <button className="button primary" disabled={change.isPending}>
        Create workspace
      </button>
    </form>
  )
}

export function WorkspaceStart() {
  const spaces = usePrivate<Space[]>('/workspaces')
  const user = useSession((state) => state.session?.user)
  const [choose, setChoose] = useState(false)
  const previous = spaces.data?.find((space) =>
    entityMatches(space.id, localStorage.getItem('flowforge.workspace.' + user?.id)),
  )
  const destination =
    previous ?? spaces.data?.find((space) => !space.archivedAt) ?? spaces.data?.[0]
  if (destination && !choose) return <Navigate to={route(destination.id)} replace />
  return (
    <main id="content" className="ff-onboarding">
      <section className="ff-hero">
        <Zap aria-hidden="true" />
        <h1>Welcome, {user?.displayName}</h1>
        <p>Create a workspace to organise your workflows and invite your team.</p>
      </section>
      <Load query={spaces}>
        <section className="ff-card">
          <h2>Create your first workspace</h2>
          <WorkspaceForm close={() => setChoose(true)} />
        </section>
      </Load>
      <Link to="/app/profile">Open profile</Link>
    </main>
  )
}

export function WorkspaceShell() {
  const { workspaceId = '', page = 'overview', workflowId } = useParams()
  const user = useSession((state) => state.session?.user)
  const client = useQueryClient()
  const navigate = useNavigate()
  const spaces = usePrivate<Space[]>('/workspaces')
  const [compact, setCompact] = useState(
    () => localStorage.getItem('flowforge.sidebar') === 'compact',
  )
  const [drawer, setDrawer] = useState(false)
  const [creating, setCreating] = useState(false)
  const space = spaces.data?.find((item) => entityMatches(item.id, workspaceId))
  useEffect(() => {
    if (space && user) localStorage.setItem('flowforge.workspace.' + user.id, space.id)
  }, [space, user])
  useEffect(
    () => () => {
      const scoped = { queryKey: ['platform', user?.id, workspaceId] }
      void client.cancelQueries(scoped)
      client.removeQueries(scoped)
    },
    [client, user?.id, workspaceId],
  )
  const active = sections.find(([id]) => id === page)
  if (!spaces.isPending && !spaces.error && !space) return <Navigate to="/app" replace />
  return (
    <Load query={spaces}>
      {space && (
        <div
          className={compact ? 'ff-platform compact' : 'ff-platform'}
          style={{ '--space-accent': space.accentColour } as CSSProperties}
        >
          <aside className="ff-sidebar" aria-label="Workspace navigation">
            <div className="ff-row">
              <strong>Workspace</strong>
              <button
                type="button"
                className="ff-icon"
                aria-label={compact ? 'Expand sidebar' : 'Collapse sidebar'}
                onClick={() => {
                  setCompact(!compact)
                  localStorage.setItem('flowforge.sidebar', compact ? 'full' : 'compact')
                }}
              >
                <Menu size={18} />
              </button>
            </div>
            <WorkspaceNav space={space} />
          </aside>
          <main id="content" className="ff-main">
            <div className="ff-top">
              <button
                className="ff-icon ff-mobile"
                onClick={() => setDrawer(true)}
                aria-label="Open workspace navigation"
              >
                <Menu size={20} />
              </button>
              <label className="ff-switch">
                <span>Workspace</span>
                <select
                  value={space.id}
                  onChange={(event) => void navigate(route(event.target.value))}
                >
                  {spaces.data?.map((item) => (
                    <option key={item.id} value={item.id}>
                      {item.name}
                      {item.archivedAt ? ' (archived)' : ''}
                    </option>
                  ))}
                </select>
              </label>
              <button className="button outline" onClick={() => setCreating(true)}>
                New workspace
              </button>
              {canEdit(space) && (
                <Link className="button primary" to={route(space.id, 'workflows') + '?create=1'}>
                  Create workflow
                </Link>
              )}
            </div>
            <nav aria-label="Breadcrumb" className="ff-crumb">
              <Link to={route(space.id)}>{space.name}</Link> / {active?.[1] ?? 'Overview'}
              {workflowId && ' / Details'}
            </nav>
            {space.archivedAt && (
              <p className="ff-banner" role="status">
                This workspace is archived. Restore it from Settings to make changes.
              </p>
            )}
            {page === 'overview' && <Dashboard key={space.id} space={space} />}
            {page === 'executions' && (
              <Suspense fallback={<p>Loading executions…</p>}>
                <ExecutionHistory key={space.id} space={space} />
              </Suspense>
            )}
            {(page === 'workflows' || page === 'favourites') && (
              <WorkflowScreen
                key={space.id + page}
                space={space}
                favourite={page === 'favourites'}
                workflowId={workflowId}
              />
            )}
            {page === 'folders' && <OrganisationScreen key={space.id} space={space} />}
            {page === 'team' && <TeamScreen key={space.id} space={space} />}
            {page === 'settings' && <SettingsScreen key={space.id} space={space} />}
            {[
              'integrations',
              'credentials',
              'webhooks',
              'schedules',
              'notifications',
              'transformations',
            ].includes(page) &&
              (integrationPermissions(space, page) ? (
                <Suspense fallback={<p role="status">Loading {page}...</p>}>
                  {page === 'integrations' && <IntegrationsPage key={space.id} space={space} />}
                  {page === 'credentials' && <CredentialsPage key={space.id} space={space} />}
                  {page === 'webhooks' && <WebhooksPage key={space.id} space={space} />}
                  {page === 'schedules' && <SchedulesPage key={space.id} space={space} />}
                  {page === 'notifications' && <NotificationsPage key={space.id} space={space} />}
                  {page === 'transformations' && (
                    <TransformationsPage key={space.id} space={space} />
                  )}
                </Suspense>
              ) : (
                <p role="alert">You do not have access to this workspace page.</p>
              ))}
            {page === 'templates' && (
              <Suspense fallback={<p role="status">Loading templates...</p>}>
                <TemplateMarketplace key={space.id} space={space} />
              </Suspense>
            )}
            {page === 'audit' &&
              (space.role === 'ADMIN' ? (
                <Suspense fallback={<p role="status">Loading audit logs...</p>}>
                  <AuditPage key={space.id} space={space} />
                </Suspense>
              ) : (
                <p role="alert">Access denied.</p>
              ))}
            {page === 'health' && <WorkspaceHealth space={space} />}
            {!active && (
              <p>
                Workspace page unavailable. <Link to={route(space.id)}>Open overview</Link>
              </p>
            )}
          </main>
          {drawer && (
            <Dialog title="Workspace navigation" close={() => setDrawer(false)}>
              <WorkspaceNav space={space} close={() => setDrawer(false)} />
            </Dialog>
          )}
          {creating && (
            <Dialog title="New workspace" close={() => setCreating(false)}>
              <WorkspaceForm close={() => setCreating(false)} />
            </Dialog>
          )}
        </div>
      )}
    </Load>
  )
}

function WorkspaceNav({ space, close }: { space: Space; close?: () => void }) {
  return (
    <nav className="ff-nav">
      {sections
        .filter(([id]) => integrationPermissions(space, id))
        .map(([id, label, Icon]) => (
          <NavLink key={id} to={route(space.id, id)} onClick={close} title={label}>
            <Icon size={18} aria-hidden="true" />
            <span>{label}</span>
          </NavLink>
        ))}
      <Link to="/docs" onClick={close} aria-label="Documentation">
        <Zap size={18} />
        <span>Documentation</span>
      </Link>
      {future.map(([label, ...items]) => (
        <details key={label}>
          <summary>
            {label}
            <ChevronDown aria-hidden="true" size={14} />
          </summary>
          <ul>
            {items.map((item) => (
              <li key={item}>{item.replace(' · Phase', ' · Coming in Phase')}</li>
            ))}
          </ul>
        </details>
      ))}
    </nav>
  )
}

export function AcceptInvitation() {
  const navigate = useNavigate()
  const token =
    new URLSearchParams(window.location.hash.slice(1)).get('token') ??
    sessionStorage.getItem('flowforge.invitation')
  const client = useQueryClient()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function accept() {
    setBusy(true)
    try {
      const result = await accountApi<{ workspaceId: string }>(
        '/invitations/accept',
        json('POST', { token }),
      )
      sessionStorage.removeItem('flowforge.invitation')
      await client.invalidateQueries({ queryKey: ['platform'] })
      await navigate(route(result.workspaceId), { replace: true })
    } catch (failure) {
      setError((failure as Error).message)
    } finally {
      setBusy(false)
    }
  }
  return (
    <main id="content" className="ff-onboarding">
      <section className="ff-card">
        <h1>Workspace invitation</h1>
        <p>Accept with the verified email address that received the invitation.</p>
        {error && <p role="alert">{error}</p>}
        {token ? (
          <button disabled={busy} className="button primary" onClick={() => void accept()}>
            Accept invitation
          </button>
        ) : (
          <p>This invitation link is missing its token.</p>
        )}
      </section>
    </main>
  )
}

function WorkspaceHealth({ space }: { space: Space }) {
  const health = usePrivate<{ health: Record<string, string> }>(
    spacePath(space.id) + '/dashboard?days=1',
    space.id,
  )
  return (
    <section className="ff-card">
      <h1>System health</h1>
      <Load query={health}>
        {health.data && (
          <>
            <p>
              Application API <strong>{health.data.health.api}</strong>
            </p>
            <p>
              Workspace database <strong>{health.data.health.database}</strong>
            </p>
          </>
        )}
      </Load>
    </section>
  )
}
