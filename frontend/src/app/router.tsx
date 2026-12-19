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
import { AuthPage } from '../features/auth/AuthPage'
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
      <a className="skip" href="#content">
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
  const { pathname, search } = useLocation()
  useEffect(() => {
    if (status === 'checking') void restoreSession()
  }, [status])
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
    return <Navigate replace to={'/login?returnTo=' + encodeURIComponent(pathname + search)} />
  return (
    <>
      <header className="shell app-nav">
        <Link to="/app">FlowForge</Link>
        <Link to="/app/profile">Profile</Link>
        <Link to="/app/security">Security</Link>
        {useSession.getState().session?.user.roles.includes('SUPER_ADMIN') && (
          <Link to="/app/admin/users">Users</Link>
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

function Welcome() {
  const user = useSession((state) => state.session?.user)
  return (
    <main id="content" className="narrow panel">
      <h1>Welcome, {user?.displayName}</h1>
      <p>Manage your FlowForge account and security settings.</p>
      <Link to="/app/profile">Open profile</Link>
    </main>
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
        element: <AuthPage key={mode} mode={mode} />,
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
          { index: true, element: <Welcome /> },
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
