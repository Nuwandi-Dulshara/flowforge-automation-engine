import { useEffect, useState } from 'react'
import { Link, Navigate, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { schema, validEmail, type Mode, type Values } from './forms'
import { ArrowRight, Workflow } from 'lucide-react'
import { toast } from 'sonner'
import { api, ApiError, localReturn } from '../../lib/api'
import { useSession, type Session } from '../../stores/session'
import { Button, Checkbox, FormField, PasswordInput } from '../../components/ui'
import { ThemeToggle } from '../../components/ui/ThemeToggle'

const labels = {
  login: 'Sign in',
  register: 'Create your account',
  'verify-email': 'Verify your email',
  'forgot-password': 'Reset your password',
  'reset-password': 'Choose a new password',
  'mfa-challenge': 'Confirm your identity',
}

export function AuthPage({ mode }: { mode: Mode }) {
  const navigate = useNavigate()
  const [query] = useSearchParams()
  const { state } = useLocation()
  const challengeId = (state as { challengeId?: string } | null)?.challengeId
  const [token] = useState(() => query.get('token'))
  const [message, setMessage] = useState('')
  const [failure, setFailure] = useState('')
  const {
    register,
    getValues,
    setError,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<Values>({
    resolver: zodResolver(schema(mode)),
    defaultValues: { displayName: '', email: '', password: '', rememberMe: false, code: '' },
  })

  useEffect(() => {
    if (token && query.has('token')) navigate('/' + mode, { replace: true })
  }, [mode, navigate, query, token])

  async function resendVerification() {
    const email = getValues('email').trim()
    if (!validEmail(email)) {
      setError(
        'email',
        { message: 'Enter your email address to resend verification.' },
        { shouldFocus: true },
      )
      return
    }
    try {
      await api('/auth/resend-verification', { method: 'POST', body: JSON.stringify({ email }) })
      toast.success('Check your inbox for a verification email.')
    } catch (error) {
      setFailure(error instanceof Error ? error.message : 'Could not request another email.')
    }
  }

  if (mode === 'mfa-challenge' && !challengeId) return <Navigate replace to="/login" />

  async function submit(values: Values) {
    setFailure('')
    setMessage('')
    const body = {
      login: {
        email: values.email.trim(),
        password: values.password,
        rememberMe: values.rememberMe,
      },
      register: {
        email: values.email.trim(),
        password: values.password,
        displayName: values.displayName.trim(),
      },
      'verify-email': { token },
      'forgot-password': { email: values.email.trim() },
      'reset-password': { token, newPassword: values.password },
      'mfa-challenge': { challengeId, code: values.code.trim() },
    }[mode]
    try {
      const result = await api<Session | { challengeId: string } | undefined>(
        '/auth/' + (mode === 'mfa-challenge' ? 'mfa/challenge' : mode),
        { method: 'POST', body: JSON.stringify(body) },
      )
      if (result && 'challengeId' in result) {
        navigate(
          '/mfa-challenge' +
            (query.get('returnTo')
              ? '?returnTo=' + encodeURIComponent(localReturn(query.get('returnTo')))
              : ''),
          {
            replace: true,
            state: { challengeId: result.challengeId },
          },
        )
      } else if (result && 'accessToken' in result) {
        useSession.getState().setSession(result)
        navigate(localReturn(query.get('returnTo')), { replace: true })
      } else {
        setMessage(
          mode === 'register' || mode === 'forgot-password'
            ? 'Check your inbox for the next step.'
            : 'Your request is complete. You can now sign in.',
        )
      }
    } catch (error) {
      setFailure(
        error instanceof ApiError
          ? error.message
          : 'FlowForge could not reach the server. Try again.',
      )
    }
  }

  const tokenRequired = mode === 'verify-email' || mode === 'reset-password'
  const showPassword = mode === 'login' || mode === 'register' || mode === 'reset-password'
  return (
    <main id="content" className="auth-shell">
      <aside className="auth-brand">
        <Link to="/" className="brand">
          <Workflow /> FlowForge
        </Link>
        <div>
          <Workflow size={72} strokeWidth={1} />
          <h2>
            Design.
            <br />
            Connect.
            <br />
            Automate.
          </h2>
        </div>
      </aside>
      <section className="auth-content">
        <div className="auth-tools">
          <Link to="/">Home</Link>
          <ThemeToggle />
        </div>
        <div className="auth-form">
          <h1>{labels[mode]}</h1>
          {message ? (
            <p role="status">
              {message} <Link to="/login">Sign in</Link>
            </p>
          ) : tokenRequired && !token ? (
            <p role="alert">Open the link from your email to continue.</p>
          ) : (
            <form onSubmit={handleSubmit(submit)} noValidate>
              {mode === 'register' && (
                <label>
                  Display name
                  <input autoComplete="name" {...register('displayName')} />
                  {errors.displayName && <small role="alert">{errors.displayName.message}</small>}
                </label>
              )}
              {['register', 'login', 'forgot-password'].includes(mode) && (
                <label>
                  Email
                  <input type="email" autoComplete="email" {...register('email')} />
                  {errors.email && <small role="alert">{errors.email.message}</small>}
                </label>
              )}
              {showPassword && (
                <FormField id="password" label="Password" error={errors.password?.message}>
                  <PasswordInput
                    id="password"
                    autoComplete={mode === 'login' ? 'current-password' : 'new-password'}
                    aria-invalid={Boolean(errors.password)}
                    aria-describedby={errors.password ? 'password-error' : undefined}
                    {...register('password')}
                  />
                  {mode !== 'login' && (
                    <p className="hint">
                      Use at least 12 characters. A unique passphrase works well.
                    </p>
                  )}
                </FormField>
              )}
              {mode === 'login' && (
                <div className="form-options">
                  <Checkbox {...register('rememberMe')}>Remember me</Checkbox>
                  <Link to="/forgot-password">Forgot password?</Link>
                </div>
              )}
              {mode === 'mfa-challenge' && (
                <label>
                  Authenticator or recovery code
                  <input autoComplete="one-time-code" {...register('code')} />
                  {errors.code && <small role="alert">{errors.code.message}</small>}
                </label>
              )}
              {failure && <p role="alert">{failure}</p>}
              {mode === 'login' && (
                <Button type="button" variant="outline" onClick={() => void resendVerification()}>
                  Resend verification email
                </Button>
              )}
              <Button busy={isSubmitting}>
                {labels[mode]} <ArrowRight size={18} />
              </Button>
            </form>
          )}
          {!message &&
            (mode === 'login' ? (
              <p>
                New to FlowForge? <Link to="/register">Create an account</Link>
              </p>
            ) : (
              <p>
                <Link to="/login">Back to sign in</Link>
              </p>
            ))}
        </div>
      </section>
    </main>
  )
}
