import { useEffect, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'
import { accountApi, json } from '../../features/profile/accountApi'
import { useSession, type User } from '../../stores/session'

function Avatar({ enabled }: { enabled?: boolean }) {
  const [source, setSource] = useState<string>()
  useEffect(() => {
    if (!enabled) return
    const abort = new AbortController()
    let url: string | undefined
    void accountApi<Blob>('/users/me/avatar', { signal: abort.signal })
      .then((image) => {
        if (abort.signal.aborted) return
        url = URL.createObjectURL(image)
        setSource(url)
      })
      .catch(() => {
        /* The fallback remains visible. */
      })
    return () => {
      abort.abort()
      if (url) URL.revokeObjectURL(url)
    }
  }, [enabled])
  return enabled && source ? (
    <img className="account-avatar" src={source} alt="Your profile picture" />
  ) : (
    <span className="account-avatar avatar-fallback" role="img" aria-label="No profile picture">
      FF
    </span>
  )
}

export function ProfilePage() {
  const queryClient = useQueryClient()
  const profile = useQuery({ queryKey: ['profile'], queryFn: () => accountApi<User>('/users/me') })
  const [avatarVersion, setAvatarVersion] = useState(0)
  const [error, setError] = useState('')
  const save = useMutation({
    mutationFn: (name: string) =>
      accountApi<User>('/users/me', json('PATCH', { displayName: name })),
    onSuccess: (user) => {
      queryClient.setQueryData(['profile'], user)
      const session = useSession.getState().session
      if (session) useSession.getState().setSession({ ...session, user })
      toast.success('Profile updated.')
    },
    onError: (failure) => setError(failure.message),
  })
  const photo = useMutation({
    mutationFn: (file?: File) => {
      if (!file) return accountApi('/users/me/avatar', { method: 'DELETE' })
      const body = new FormData()
      body.append('file', file)
      return accountApi('/users/me/avatar', { method: 'POST', body })
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['profile'] })
      setAvatarVersion((value) => value + 1)
      toast.success('Profile picture updated.')
    },
    onError: (failure) => setError(failure.message),
  })
  if (profile.isPending)
    return (
      <main id="content" className="narrow" role="status">
        Loading profile…
      </main>
    )
  if (profile.error)
    return (
      <main id="content" className="narrow" role="alert">
        {profile.error.message}
      </main>
    )
  const user = profile.data
  function changeImage(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    const file = new FormData(event.currentTarget).get('avatar')
    if (file instanceof File && file.size > 0) photo.mutate(file)
  }
  return (
    <main id="content" className="narrow account-stack">
      <h1>Your profile</h1>
      {error && <p role="alert">{error}</p>}
      <section className="panel">
        <h2>Personal details</h2>
        <p>{user.email}</p>
        <form
          className="account-form"
          onSubmit={(event) => {
            event.preventDefault()
            setError('')
            save.mutate(String(new FormData(event.currentTarget).get('displayName')).trim())
          }}
        >
          <label>
            Display name
            <input
              name="displayName"
              defaultValue={user.displayName}
              required
              minLength={2}
              maxLength={100}
            />
          </label>
          <button className="button primary" disabled={save.isPending}>
            {save.isPending ? 'Saving…' : 'Save profile'}
          </button>
        </form>
      </section>
      <section className="panel">
        <h2>Profile picture</h2>
        <p>Choose a PNG or JPEG up to 2 MiB and 1024 × 1024 pixels.</p>
        <Avatar key={avatarVersion} enabled={user.hasAvatar} />
        <form className="account-form" onSubmit={changeImage}>
          <label>
            Image
            <input type="file" name="avatar" accept="image/jpeg,image/png" required />
          </label>
          <div className="hero-actions">
            <button className="button primary" disabled={photo.isPending}>
              Upload picture
            </button>
            {user.hasAvatar && (
              <button
                className="button outline"
                type="button"
                disabled={photo.isPending}
                onClick={() => {
                  setError('')
                  photo.mutate(undefined)
                }}
              >
                Remove picture
              </button>
            )}
          </div>
        </form>
      </section>
    </main>
  )
}
