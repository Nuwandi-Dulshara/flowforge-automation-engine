import { useEffect, useState } from 'react'
import {
  createBrowserRouter,
  Link,
  Navigate,
  Outlet,
  useLocation,
  useNavigate,
} from 'react-router-dom'
import { restoreSession, useSession } from '../stores/session'
import { Spinner } from '../components/ui'
import { ThemeToggle } from '../components/ui/ThemeToggle'
import { api } from '../lib/api'
import { useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'

function Layout() {
  const { hash } = useLocation()
  useEffect(() => {
    if (!hash) return
    document.getElementById(hash.slice(1))?.scrollIntoView()
  }, [hash])
  return (
    <>
      <a
        className="skip"
        href="#content"
        onClick={(event) => {
          const content = document.getElementById('content')
          if (!content) return
          event.preventDefault()
          content.tabIndex = -1
          content.focus()
          content.scrollIntoView()
        }}
      >
        Skip to content
      </a>
      <Outlet />
    </>
  )
}

function Notice({ title, detail }: { title: string; detail: string }) {
  return (
    <main id="content" className="narrow panel">
      <h1>{title}</h1>
      <p>{detail}</p>
      <Link to="/">Return home</Link>
    </main>
  )
}

function Protected() {
  const navigate = useNavigate()
  const client = useQueryClient()
  const [busy, setBusy] = useState(false)
  async function logout() {
    setBusy(true)
    try {
      await api('/auth/logout', { method: 'POST' })
      await navigate('/login', { replace: true, flushSync: true })
      useSession.getState().setSession(null)
      client.clear()
    } catch {
      toast.error('Sign out failed. Try again.')
    } finally {
      setBusy(false)
    }
  }
  const status = useSession((state) => state.status)
  const { pathname, search, hash } = useLocation()
  useEffect(() => {
    if (status === 'checking') void restoreSession()
  }, [status])
  useEffect(() => {
    if (status !== 'signed-out' || pathname !== '/app/invitations/accept') return
    const token = new URLSearchParams(hash.slice(1)).get('token')
    if (token) sessionStorage.setItem('flowforge.invitation', token)
    void navigate('/login?returnTo=' + encodeURIComponent(pathname), { replace: true })
  }, [status, pathname, hash, navigate])
  if (status === 'signed-out' && pathname === '/app/invitations/accept') return null
  if (status === 'checking')
    return (
      <main id="content" className="narrow" role="status">
        Restoring your session…
      </main>
    )
  if (status === 'error')
    return (
      <main id="content" className="narrow panel">
        <h1>Session unavailable</h1>
        <p>Check that the FlowForge API is running.</p>
        <button
          onClick={() => {
            useSession.setState({ status: 'checking' })
          }}
        >
          Try again
        </button>
      </main>
    )
  if (status === 'signed-out')
    return (
      <Navigate replace to={'/login?returnTo=' + encodeURIComponent(pathname + search + hash)} />
    )
  return (
    <>
      <header className="shell app-nav">
        <Link to="/app">FlowForge</Link>
        {pathname.startsWith('/app/workspaces/') ? (
          <details className="app-account-menu">
            <summary>{useSession.getState().session?.user.displayName ?? 'Account'}</summary>
            <nav aria-label="Account">
              <Link to="/app/profile">Profile</Link>
              <Link to="/app/security">Security</Link>
              {useSession.getState().session?.user.roles.includes('SUPER_ADMIN') && (
                <>
                  <Link to="/app/admin/users">Users</Link>
                  <Link to="/app/admin/system-health">System health</Link>
                </>
              )}
            </nav>
          </details>
        ) : (
          <>
            <Link to="/app/profile">Profile</Link>
            <Link to="/app/security">Security</Link>
            {useSession.getState().session?.user.roles.includes('SUPER_ADMIN') && (
              <>
                <Link to="/app/admin/users">Users</Link>
                <Link to="/app/admin/system-health">System health</Link>
              </>
            )}
          </>
        )}
        <ThemeToggle />
        <button
          type="button"
          className="button outline"
          disabled={busy}
          onClick={() => void logout()}
        >
          Sign out
        </button>
      </header>
      <Outlet />
    </>
  )
}

export const router = createBrowserRouter([
  {
    element: <Layout />,
    hydrateFallbackElement: (
      <main id="content" className="narrow">
        <Spinner />
      </main>
    ),
    errorElement: <Notice title="Something went wrong" detail="The page could not be loaded." />,
    children: [
      {
        index: true,
        lazy: async () => ({ Component: (await import('../pages/public/HomePage')).HomePage }),
      },
      ...(
        [
          'login',
          'register',
          'verify-email',
          'forgot-password',
          'reset-password',
          'mfa-challenge',
        ] as const
      ).map((mode) => ({
        path: mode,
        lazy: async () => {
          const { AuthPage } = await import('../features/auth/AuthPage')
          return { Component: () => <AuthPage mode={mode} /> }
        },
      })),
      {
        path: 'docs',
        lazy: async () => ({ Component: (await import('../pages/public/DocsPage')).DocsPage }),
      },
      {
        path: '403',
        element: (
          <Notice
            title="Access denied"
            detail="Your account does not have permission to view this page."
          />
        ),
      },
      {
        path: 'app',
        element: <Protected />,
        children: [
          {
            index: true,
            lazy: async () => ({
              Component: (await import('../features/platform/WorkspaceShell')).WorkspaceStart,
            }),
          },
          {
            path: 'workspaces/:workspaceId/workflows/:workflowId/editor',
            lazy: async () => ({
              Component: (await import('../features/workflow-builder/WorkflowEditor'))
                .WorkflowEditor,
            }),
          },
          {
            path: 'workspaces/:workspaceId/workflows/:workflowId/versions',
            lazy: async () => ({
              Component: (await import('../features/advanced/WorkflowPages')).VersionHistory,
            }),
          },
          {
            path: 'workspaces/:workspaceId/:page?/:workflowId?',
            lazy: async () => ({
              Component: (await import('../features/platform/WorkspaceShell')).WorkspaceShell,
            }),
          },
          {
            path: 'invitations/accept',
            lazy: async () => ({
              Component: (await import('../features/platform/WorkspaceShell')).AcceptInvitation,
            }),
          },
          {
            path: 'profile',
            lazy: async () => ({
              Component: (await import('../pages/protected/ProfilePage')).ProfilePage,
            }),
          },
          {
            path: 'security',
            lazy: async () => ({
              Component: (await import('../pages/protected/SecurityPage')).SecurityPage,
            }),
          },
          {
            path: 'admin/system-health',
            lazy: async () => ({
              Component: (await import('../features/advanced/OperationsPages')).SystemHealth,
            }),
          },
          {
            path: 'admin/backup-recovery',
            lazy: async () => ({
              Component: (await import('../features/advanced/OperationsPages')).BackupRecoveryPage,
            }),
          },
          {
            path: 'admin/security-events',
            lazy: async () => ({
              Component: (await import('../features/advanced/OperationsPages')).SecurityEventsPage,
            }),
          },
          {
            path: 'admin/users',
            lazy: async () => ({
              Component: (await import('../pages/protected/AdminPage')).AdminPage,
            }),
          },
        ],
      },
      {
        path: '*',
        element: <Notice title="Page not found" detail="Check the address and try again." />,
      },
    ],
  },
])
