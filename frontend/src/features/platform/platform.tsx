import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useLayoutEffect, useRef, type ReactNode } from 'react'
import { toast } from 'sonner'
import { ApiError } from '../../lib/api'
import { accountApi, json } from '../profile/accountApi'
import { useSession } from '../../stores/session'

export type Role = 'ADMIN' | 'DEVELOPER' | 'OPERATOR' | 'VIEWER'
export type Space = {
  id: string
  name: string
  description: string
  ownerId: string
  role: Role
  accentColour: string
  hasLogo: boolean
  archivedAt: string | null
  version: number
}
export type Folder = {
  id: string
  name: string
  parentId: string | null
  version: number
  workflowCount: number
}
export type Tag = { id: string; name: string; colour: string }
export type Member = { id: string; displayName: string; email: string; role: Role }
export type Activity = {
  id: string
  actor: string
  action: string
  createdAt: string
  subject: string | null
}
export type Workflow = {
  id: string
  name: string
  description: string
  category: string
  visibility: 'SHARED' | 'PRIVATE'
  status: 'DRAFT' | 'PUBLISHED'
  active: boolean
  folderId: string | null
  ownerId: string
  ownerName: string
  deletedAt: string | null
  updatedAt: string
  version: number
  favourite: boolean
  tagsJson: string | null
}
export type WorkflowPage = {
  items: Workflow[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export const spacePath = (id: string) => '/workspaces/' + id
export const route = (id: string, page = 'overview') => '/app' + spacePath(id) + '/' + page
export const canEdit = (space: Space) =>
  !space.archivedAt && ['ADMIN', 'DEVELOPER'].includes(space.role)
export const canAdmin = (space: Space) => !space.archivedAt && space.role === 'ADMIN'
export const entityMatches = (a?: string | null, b?: string | null) =>
  a?.toLowerCase() === b?.toLowerCase()
export const workflowTags = (workflow: Workflow): Tag[] => JSON.parse(workflow.tagsJson ?? '[]')
export const formatDate = (value: string, timeZone?: string) =>
  new Intl.DateTimeFormat(undefined, {
    dateStyle: 'medium',
    timeStyle: 'short',
    timeZone,
  }).format(new Date(/(?:Z|[+-]\d\d:\d\d)$/.test(value) ? value : value + 'Z'))

export function usePrivate<T>(path: string, workspace?: string, enabled = true) {
  const user = useSession((state) => state.session?.user.id)
  return useQuery({
    queryKey: ['platform', user, workspace ?? '', path],
    queryFn: ({ signal }) => accountApi<T>(path, { signal }),
    enabled: !!user && enabled,
    retry: false,
  })
}

type Change = { path: string; method: string; body?: unknown; message: string }
export function useChange(workspace?: string) {
  const client = useQueryClient()
  const user = useSession((state) => state.session?.user.id)
  return useMutation({
    mutationFn: ({ path, method, body }: Change) =>
      accountApi<unknown>(
        path,
        body instanceof FormData
          ? { method, body }
          : body === undefined
            ? { method }
            : json(method, body),
      ),
    onSuccess: async (_, change) => {
      toast.success(change.message)
      await client.invalidateQueries({
        predicate: ({ queryKey }) =>
          queryKey[0] === 'platform' &&
          queryKey[1] === user &&
          (queryKey[2] === workspace || queryKey[2] === '' || workspace === undefined),
      })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.problem.code === 'STALE_VERSION') {
        toast.error(error.message, {
          action: { label: 'Reload', onClick: () => window.location.reload() },
        })
      } else {
        toast.error(error.message)
      }
    },
  })
}

export function Load({
  query,
  children,
}: {
  query: { isPending: boolean; error: Error | null; refetch: () => unknown }
  children: ReactNode
}) {
  if (query.isPending)
    return (
      <div className="ff-skeleton" role="status">
        Loading workspace data…
      </div>
    )
  if (query.error)
    return (
      <section className="ff-card" role="alert">
        <p>{query.error.message}</p>
        <button className="button outline" onClick={() => void query.refetch()}>
          Retry
        </button>
      </section>
    )
  return children
}

export function Dialog({
  title,
  close,
  children,
}: {
  title: string
  close: () => void
  children: ReactNode
}) {
  const ref = useRef<HTMLDialogElement>(null)
  useLayoutEffect(() => {
    const dialog = ref.current
    const previous = document.activeElement
    dialog?.showModal()
    return () => {
      dialog?.close()
      if (previous instanceof HTMLElement && previous.isConnected) {
        previous.focus({ preventScroll: true })
      }
    }
  }, [])
  return (
    <dialog
      ref={ref}
      className="ff-dialog"
      aria-label={title}
      onCancel={(event) => {
        event.preventDefault()
        close()
      }}
    >
      <div className="ff-row">
        <h2>{title}</h2>
        <button type="button" className="button outline" onClick={close}>
          Close
        </button>
      </div>
      {children}
    </dialog>
  )
}

export function Confirm({
  title,
  detail,
  close,
  run,
  busy,
}: {
  title: string
  detail: string
  close: () => void
  run: () => void
  busy: boolean
}) {
  return (
    <Dialog title={title} close={close}>
      <p>{detail}</p>
      <button autoFocus className="button outline" onClick={close}>
        Cancel
      </button>{' '}
      <button className="button danger" disabled={busy} onClick={run}>
        Confirm
      </button>
    </Dialog>
  )
}
