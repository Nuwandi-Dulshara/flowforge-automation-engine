import {
  useEffect,
  useId,
  useRef,
  useState,
  type ButtonHTMLAttributes,
  type InputHTMLAttributes,
  type PropsWithChildren,
  type ReactNode,
} from 'react'
import { Eye, EyeOff, LoaderCircle } from 'lucide-react'
import { Toaster } from 'sonner'
import { cn } from '../../lib/utils'

export function Spinner({ label = 'Loading…' }: { label?: string }) {
  return (
    <span className="spinner" role="status">
      <LoaderCircle size={17} aria-hidden="true" />
      <span>{label}</span>
    </span>
  )
}

export function Button({
  className,
  children,
  busy,
  disabled,
  variant = 'primary',
  ...props
}: ButtonHTMLAttributes<HTMLButtonElement> & {
  busy?: boolean
  variant?: 'primary' | 'outline'
}) {
  return (
    <button
      className={cn('button', variant, className)}
      disabled={disabled || busy}
      aria-busy={busy}
      {...props}
    >
      {busy ? <Spinner label="Please wait…" /> : children}
    </button>
  )
}

export function Input({ className, ...props }: InputHTMLAttributes<HTMLInputElement>) {
  return <input {...props} className={cn('field-control', className)} />
}

export function PasswordInput({ id, ...props }: InputHTMLAttributes<HTMLInputElement>) {
  const [visible, setVisible] = useState(false)
  return (
    <div className="password-field">
      <Input {...props} id={id} type={visible ? 'text' : 'password'} />
      <button
        type="button"
        aria-label={visible ? 'Hide password' : 'Show password'}
        aria-controls={id}
        onClick={() => setVisible(!visible)}
      >
        {visible ? <EyeOff size={20} /> : <Eye size={20} />}
      </button>
    </div>
  )
}

export function Checkbox({
  children,
  ...props
}: PropsWithChildren<InputHTMLAttributes<HTMLInputElement>>) {
  return (
    <label className="inline-check">
      <input {...props} type="checkbox" /> {children}
    </label>
  )
}

export function Card({ children, className }: PropsWithChildren<{ className?: string }>) {
  return <section className={cn('panel', className)}>{children}</section>
}

export function Badge({ children }: PropsWithChildren) {
  return <span className="label">{children}</span>
}

export function Avatar({
  src,
  label,
  children,
}: PropsWithChildren<{ src?: string; label: string }>) {
  return src ? (
    <img className="account-avatar" src={src} alt={label} />
  ) : (
    <span className="account-avatar avatar-fallback" role="img" aria-label={label}>
      {children}
    </span>
  )
}

export function Dialog({
  open,
  title,
  onClose,
  children,
}: PropsWithChildren<{ open: boolean; title: string; onClose: () => void }>) {
  const id = useId()
  const dialog = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const element = dialog.current
    if (open && element && !element.open) element.showModal()
    if (!open && element?.open) element.close()
  }, [open])
  return (
    <dialog ref={dialog} aria-labelledby={id} onClose={onClose} className="panel app-dialog">
      <h2 id={id}>{title}</h2>
      {children}
      <form method="dialog">
        <Button variant="outline">Close</Button>
      </form>
    </dialog>
  )
}

export function Dropdown({ label, children }: PropsWithChildren<{ label: string }>) {
  return (
    <details className="ui-dropdown">
      <summary>{label}</summary>
      <div>{children}</div>
    </details>
  )
}

export function Tooltip({ label, children }: PropsWithChildren<{ label: string }>) {
  const id = useId()
  return (
    <span className="ui-tooltip" tabIndex={0} aria-describedby={id}>
      {children}
      <span id={id} role="tooltip">
        {label}
      </span>
    </span>
  )
}

export function Toast() {
  return <Toaster richColors />
}

export function Skeleton({ label = 'Loading content…' }: { label?: string }) {
  return (
    <div className="skeleton" role="status">
      <span className="sr-only">{label}</span>
    </div>
  )
}

export function EmptyState({ title }: { title: string }) {
  return <p>{title}</p>
}

export function ErrorState({ message, action }: { message: string; action?: ReactNode }) {
  return (
    <div role="alert">
      <p>{message}</p>
      {action}
    </div>
  )
}

export function FormField({
  id,
  label,
  error,
  children,
}: PropsWithChildren<{ id: string; label: string; error?: string }>) {
  return (
    <div>
      <label htmlFor={id}>{label}</label>
      {children}
      {error && (
        <small id={id + '-error'} role="alert">
          {error}
        </small>
      )}
    </div>
  )
}
