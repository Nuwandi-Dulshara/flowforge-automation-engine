import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Navigate } from 'react-router-dom'
import { ApiError } from '../../lib/api'
import { accountApi, json } from '../../features/profile/accountApi'
import { useSession, type User } from '../../stores/session'

export function AdminPage() {
  const allowed = useSession((state) => state.session?.user.roles.includes('SUPER_ADMIN'))
  const [page, setPage] = useState(0)
  const client = useQueryClient()
  const users = useQuery({
    queryKey: ['adminUsers', page],
    queryFn: () => accountApi<User[]>('/admin/users?page=' + page),
    enabled: allowed,
  })
  const update = useMutation({
    mutationFn: (user: User) =>
      accountApi<User>(
        '/admin/users/' + user.id + '/status',
        json('PATCH', { active: user.status === 'DISABLED' }),
      ),
    onSuccess: () => client.invalidateQueries({ queryKey: ['adminUsers'] }),
  })
  if (!allowed || (users.error instanceof ApiError && users.error.status === 403))
    return <Navigate to="/403" replace />
  return (
    <main id="content" className="narrow account-stack">
      <h1>User administration</h1>
      {users.isPending && <p role="status">Loading users…</p>}
      {(users.error || update.error) && (
        <p role="alert">{users.error?.message ?? update.error?.message}</p>
      )}
      <ul className="activity panel">
        {users.data?.map((user) => (
          <li key={user.id}>
            <div>
              <strong>{user.displayName}</strong>
              <p>
                {user.email} · {user.status}
              </p>
            </div>
            <button
              className="button outline"
              disabled={update.isPending}
              onClick={() => update.mutate(user)}
            >
              {user.status === 'DISABLED' ? 'Activate' : 'Deactivate'}
            </button>
          </li>
        ))}
      </ul>
      <div className="hero-actions">
        <button className="button outline" disabled={page === 0} onClick={() => setPage(page - 1)}>
          Previous
        </button>
        <button
          className="button outline"
          disabled={(users.data?.length ?? 0) < 25}
          onClick={() => setPage(page + 1)}
        >
          Next
        </button>
      </div>
    </main>
  )
}
