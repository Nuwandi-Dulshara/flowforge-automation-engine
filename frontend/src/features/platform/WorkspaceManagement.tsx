import { useEffect, useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useSession } from '../../stores/session'
import {
  Confirm,
  Dialog,
  Load,
  canAdmin,
  canEdit,
  entityMatches,
  formatDate,
  route,
  spacePath,
  useChange,
  usePrivate,
  type Activity,
  type Folder,
  type Member,
  type Role,
  type Space,
  type Tag,
} from './platform'

const roles: Record<Role, string> = {
  ADMIN: 'Workspace Admin',
  DEVELOPER: 'Workflow Developer',
  OPERATOR: 'Operator',
  VIEWER: 'Viewer',
}
const palette = ['#7C3AED', '#3B82F6', '#06B6D4', '#10B981', '#F59E0B', '#EC4899', '#EF4444']
type Confirmation = { title: string; detail: string; run: () => void }

function RoleSelect({ value }: { value: Role }) {
  return (
    <select name="role" aria-label="Workspace role" defaultValue={value}>
      {Object.entries(roles).map(([role, label]) => (
        <option value={role} key={role}>
          {label}
        </option>
      ))}
    </select>
  )
}

export function TeamScreen({ space }: { space: Space }) {
  const root = spacePath(space.id)
  const [query, setQuery] = useState('')
  const [confirm, setConfirm] = useState<Confirmation>()
  const [invite, setInvite] = useState(false)
  const user = useSession((state) => state.session?.user.id)
  const members = usePrivate<Member[]>(root + '/members?q=' + encodeURIComponent(query), space.id)
  const invitations = usePrivate<
    { id: string; email: string; role: Role; status: string; expiresAt: string }[]
  >(root + '/invitations', space.id, space.role === 'ADMIN')
  const activity = usePrivate<Activity[]>(root + '/activity?type=member', space.id)
  const change = useChange(space.id)
  function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    change.mutate(
      {
        path: root + '/invitations',
        method: 'POST',
        body: Object.fromEntries(new FormData(event.currentTarget)),
        message: 'Invitation sent',
      },
      { onSuccess: () => setInvite(false) },
    )
  }
  return (
    <>
      <div className="ff-row ff-section-head">
        <h1>Team members</h1>
        {canAdmin(space) && (
          <button className="button primary" onClick={() => setInvite(true)}>
            Invite member
          </button>
        )}
      </div>
      <details className="ff-card">
        <summary>Roles and permissions</summary>
        <ul>
          <li>Workspace Admin manages workspace settings, team access and workflows.</li>
          <li>Workflow Developer can manage permitted workflows, folders and tags.</li>
          <li>Operator and Viewer can read permitted workflows and manage their own favourites.</li>
        </ul>
      </details>
      <div className="ff-filters">
        <input
          aria-label="Search members"
          placeholder="Search members"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />
      </div>
      <Load query={members}>
        <div className="ff-grid list">
          {members.data?.map((member) => {
            const owner = entityMatches(member.id, space.ownerId)
            return (
              <article className="ff-card ff-row" key={member.id}>
                <div>
                  <h2>{member.displayName}</h2>
                  <p>
                    {member.email} · {owner ? 'Owner' : roles[member.role]}
                  </p>
                </div>
                {canAdmin(space) && !owner && (
                  <div className="ff-actions">
                    <form
                      className="ff-actions"
                      key={member.role}
                      onSubmit={(event) => {
                        event.preventDefault()
                        change.mutate({
                          path: root + '/members/' + member.id,
                          method: 'PATCH',
                          body: Object.fromEntries(new FormData(event.currentTarget)),
                          message: 'Role updated',
                        })
                      }}
                    >
                      <RoleSelect value={member.role} />
                      <button className="button outline" disabled={change.isPending}>
                        Save role
                      </button>
                    </form>
                    <button
                      className="button outline"
                      onClick={() =>
                        setConfirm({
                          title: 'Remove member?',
                          detail: member.displayName + ' will lose workspace access.',
                          run: () =>
                            change.mutate(
                              {
                                path: root + '/members/' + member.id,
                                method: 'DELETE',
                                message: 'Member removed',
                              },
                              { onSuccess: () => setConfirm(undefined) },
                            ),
                        })
                      }
                    >
                      Remove
                    </button>
                    {entityMatches(user, space.ownerId) && (
                      <button
                        className="button outline"
                        onClick={() =>
                          setConfirm({
                            title: 'Transfer ownership?',
                            detail:
                              member.displayName +
                              ' will become the owner. You will remain a workspace admin.',
                            run: () =>
                              change.mutate(
                                {
                                  path: root + '/transfer-ownership',
                                  method: 'POST',
                                  body: { userId: member.id, confirmed: true },
                                  message: 'Ownership transferred',
                                },
                                { onSuccess: () => setConfirm(undefined) },
                              ),
                          })
                        }
                      >
                        Transfer ownership
                      </button>
                    )}
                  </div>
                )}
              </article>
            )
          })}
          {members.data?.length === 0 && <p>No members match your search.</p>}
        </div>
      </Load>
      {space.role === 'ADMIN' && (
        <section className="ff-card ff-section-head">
          <h2>Invitations</h2>
          <Load query={invitations}>
            <ul className="ff-events">
              {invitations.data?.map((item) => (
                <li className="ff-row" key={item.id}>
                  <div>
                    {item.email} · {roles[item.role]} · {item.status.toLowerCase()}
                    <br />
                    <small>Expires {formatDate(item.expiresAt)}</small>
                  </div>
                  {canAdmin(space) && (
                    <div className="ff-actions">
                      {['PENDING', 'EXPIRED'].includes(item.status) && (
                        <button
                          className="button outline"
                          disabled={change.isPending}
                          onClick={() =>
                            change.mutate({
                              path: root + '/invitations/' + item.id + '/resend',
                              method: 'POST',
                              message: 'Invitation resent',
                            })
                          }
                        >
                          Resend
                        </button>
                      )}
                      {item.status === 'PENDING' && (
                        <button
                          className="button outline"
                          onClick={() =>
                            setConfirm({
                              title: 'Revoke invitation?',
                              detail: item.email + ' will need a new invitation to join.',
                              run: () =>
                                change.mutate(
                                  {
                                    path: root + '/invitations/' + item.id,
                                    method: 'DELETE',
                                    message: 'Invitation revoked',
                                  },
                                  { onSuccess: () => setConfirm(undefined) },
                                ),
                            })
                          }
                        >
                          Revoke
                        </button>
                      )}
                    </div>
                  )}
                </li>
              ))}
            </ul>
            {invitations.data?.length === 0 && <p>No invitations yet.</p>}
          </Load>
        </section>
      )}
      <section className="ff-card ff-section-head">
        <h2>Member activity</h2>
        <Load query={activity}>
          <ul className="ff-events">
            {activity.data?.map((event) => (
              <li key={event.id}>
                <strong>{event.action.toLowerCase().replaceAll('_', ' ')}</strong>
                <span>
                  {event.actor}
                  {event.subject && ' · ' + event.subject} · {formatDate(event.createdAt)}
                </span>
              </li>
            ))}
          </ul>
          {activity.data?.length === 0 && <p>No membership changes in the last 30 days.</p>}
        </Load>
      </section>
      {invite && (
        <Dialog title="Invite member" close={() => setInvite(false)}>
          <form className="ff-form" onSubmit={send}>
            <label>
              Email
              <input name="email" type="email" required maxLength={254} autoFocus />
            </label>
            <label>
              Role
              <RoleSelect value="VIEWER" />
            </label>
            <button className="button primary" disabled={change.isPending}>
              Send invitation
            </button>
          </form>
        </Dialog>
      )}
      {confirm && (
        <Confirm {...confirm} close={() => setConfirm(undefined)} busy={change.isPending} />
      )}
    </>
  )
}

export function SettingsScreen({ space }: { space: Space }) {
  const change = useChange(space.id)
  const root = spacePath(space.id)
  const [confirm, setConfirm] = useState(false)
  return (
    <section className="ff-card">
      <h1>Workspace settings</h1>
      <LogoSettings space={space} />
      <form
        className="ff-form"
        key={space.version}
        onSubmit={(event) => {
          event.preventDefault()
          change.mutate({
            path: root,
            method: 'PATCH',
            body: {
              ...Object.fromEntries(new FormData(event.currentTarget)),
              version: space.version,
            },
            message: 'Workspace settings saved',
          })
        }}
      >
        <label>
          Name
          <input
            required
            name="name"
            maxLength={120}
            defaultValue={space.name}
            readOnly={!canAdmin(space)}
          />
        </label>
        <label>
          Description
          <textarea
            name="description"
            maxLength={2000}
            defaultValue={space.description}
            readOnly={!canAdmin(space)}
          />
        </label>
        <label>
          Accent colour
          <input
            type="color"
            name="accentColour"
            defaultValue={space.accentColour}
            disabled={!canAdmin(space)}
          />
        </label>
        {canAdmin(space) && (
          <button className="button primary" disabled={change.isPending}>
            Save settings
          </button>
        )}
      </form>
      {space.role === 'ADMIN' && (
        <div className="ff-actions">
          <button className="button outline" onClick={() => setConfirm(true)}>
            {space.archivedAt ? 'Restore workspace' : 'Archive workspace'}
          </button>
        </div>
      )}
      {confirm && (
        <Confirm
          title={space.archivedAt ? 'Restore workspace?' : 'Archive workspace?'}
          detail={
            space.archivedAt
              ? 'Workspace members will regain access to permitted changes.'
              : 'Workspace data will remain available in read-only mode.'
          }
          close={() => setConfirm(false)}
          busy={change.isPending}
          run={() =>
            change.mutate(
              {
                path: root + (space.archivedAt ? '/restore' : '/archive'),
                method: 'POST',
                message: space.archivedAt ? 'Workspace restored' : 'Workspace archived',
              },
              { onSuccess: () => setConfirm(false) },
            )
          }
        />
      )}
    </section>
  )
}

export function OrganisationScreen({ space }: { space: Space }) {
  const root = spacePath(space.id)
  const [search, setSearch] = useSearchParams()
  const folders = usePrivate<Folder[]>(root + '/folders', space.id)
  const tags = usePrivate<Tag[]>(root + '/tags', space.id)
  const [form, setForm] = useState<{ kind: 'folders' | 'tags'; value?: Folder | Tag }>()
  const [confirm, setConfirm] = useState<Confirmation>()
  const change = useChange(space.id)
  const parent = folders.data?.find((folder) => folder.id === search.get('folder')) ?? null
  const chain: Folder[] = []
  for (
    let current = parent;
    current && chain.length < 10;
    current = folders.data?.find((folder) => folder.id === current?.parentId) ?? null
  ) {
    chain.unshift(current)
  }
  const go = (id?: string) => setSearch(id ? { folder: id } : {})
  const children = folders.data?.filter((folder) => folder.parentId === (parent?.id ?? null))
  function remove(kind: 'folders' | 'tags', item: Folder | Tag) {
    setConfirm({
      title: 'Delete ' + item.name + '?',
      detail:
        kind === 'folders'
          ? 'Only empty folders can be deleted.'
          : 'The tag will be removed from its workflows.',
      run: () =>
        change.mutate(
          {
            path: root + '/' + kind + '/' + item.id,
            method: 'DELETE',
            message: kind === 'folders' ? 'Folder deleted' : 'Tag deleted',
          },
          { onSuccess: () => setConfirm(undefined) },
        ),
    })
  }
  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!form) return
    const values = new FormData(event.currentTarget)
    const value = form.value
    change.mutate(
      {
        path: root + '/' + form.kind + (value ? '/' + value.id : ''),
        method: value ? 'PATCH' : 'POST',
        body:
          form.kind === 'folders'
            ? {
                name: values.get('name'),
                parentId: values.get('parentId') || null,
                version: value && 'version' in value ? value.version : undefined,
              }
            : Object.fromEntries(values),
        message: form.kind === 'folders' ? 'Folder saved' : 'Tag saved',
      },
      { onSuccess: () => setForm(undefined) },
    )
  }
  return (
    <>
      <div className="ff-row ff-section-head">
        <h1>Workflow folders</h1>
        {canEdit(space) && (
          <button className="button primary" onClick={() => setForm({ kind: 'folders' })}>
            New folder
          </button>
        )}
      </div>
      <Load query={folders}>
        <nav className="ff-actions" aria-label="Folder path">
          <button className="button outline" onClick={() => go()}>
            Root
          </button>
          {chain.map((folder) => (
            <button key={folder.id} className="button outline" onClick={() => go(folder.id)}>
              {folder.name}
            </button>
          ))}
        </nav>
        {parent && (
          <p>
            <Link to={route(space.id, 'workflows') + '?folderId=' + parent.id}>
              View workflows in {parent.name}
            </Link>
          </p>
        )}
        {!children?.length && <p>No subfolders here.</p>}
        <div className="ff-grid cards">
          {children?.map((folder) => (
            <article className="ff-card" key={folder.id}>
              <h2>
                <button className="button outline" onClick={() => go(folder.id)}>
                  {folder.name}
                </button>
              </h2>
              <p>{folder.workflowCount} workflows</p>
              {canEdit(space) && (
                <div className="ff-actions">
                  <button
                    className="button outline"
                    onClick={() => setForm({ kind: 'folders', value: folder })}
                  >
                    Rename or move
                  </button>
                  <button className="button outline" onClick={() => remove('folders', folder)}>
                    Delete folder
                  </button>
                </div>
              )}
            </article>
          ))}
        </div>
      </Load>
      <section className="ff-card ff-section-head">
        <div className="ff-row">
          <h2>Tags</h2>
          {canEdit(space) && (
            <button className="button primary" onClick={() => setForm({ kind: 'tags' })}>
              New tag
            </button>
          )}
        </div>
        <Load query={tags}>
          <ul className="ff-events">
            {tags.data?.map((tag) => (
              <li className="ff-row" key={tag.id}>
                <Link className="ff-chip" to={route(space.id, 'workflows') + '?tagIds=' + tag.id}>
                  <i style={{ background: tag.colour }} />
                  {tag.name}
                </Link>
                {canEdit(space) && (
                  <div className="ff-actions">
                    <button
                      className="button outline"
                      onClick={() => setForm({ kind: 'tags', value: tag })}
                    >
                      Edit tag
                    </button>
                    <button className="button outline" onClick={() => remove('tags', tag)}>
                      Delete tag
                    </button>
                  </div>
                )}
              </li>
            ))}
          </ul>
          {tags.data?.length === 0 && <p>No tags yet.</p>}
        </Load>
      </section>
      {form && (
        <Dialog
          title={(form.value ? 'Edit ' : 'New ') + (form.kind === 'folders' ? 'folder' : 'tag')}
          close={() => setForm(undefined)}
        >
          <form className="ff-form" onSubmit={save}>
            <label>
              Name
              <input
                name="name"
                required
                maxLength={form.kind === 'folders' ? 120 : 80}
                defaultValue={form.value?.name}
                autoFocus
              />
            </label>
            {form.kind === 'folders' ? (
              <label>
                Parent folder
                <select
                  name="parentId"
                  defaultValue={
                    form.value && 'parentId' in form.value
                      ? (form.value.parentId ?? '')
                      : (parent?.id ?? '')
                  }
                >
                  <option value="">Root</option>
                  {folders.data
                    ?.filter((folder) => folder.id !== form.value?.id)
                    .map((folder) => (
                      <option key={folder.id} value={folder.id}>
                        {folder.name}
                      </option>
                    ))}
                </select>
              </label>
            ) : (
              <label>
                Colour
                <select
                  name="colour"
                  defaultValue={
                    form.value && 'colour' in form.value ? form.value.colour : palette[0]
                  }
                >
                  {palette.map((colour, index) => (
                    <option key={colour} value={colour}>
                      {['Purple', 'Blue', 'Cyan', 'Emerald', 'Orange', 'Pink', 'Red'][index]}
                    </option>
                  ))}
                </select>
              </label>
            )}
            <button className="button primary" disabled={change.isPending}>
              Save {form.kind === 'folders' ? 'folder' : 'tag'}
            </button>
          </form>
        </Dialog>
      )}
      {confirm && (
        <Confirm {...confirm} close={() => setConfirm(undefined)} busy={change.isPending} />
      )}
    </>
  )
}

function LogoSettings({ space }: { space: Space }) {
  const path = spacePath(space.id) + '/logo'
  const logo = usePrivate<Blob>(path, space.id, space.hasLogo)
  const change = useChange(space.id)
  const [url, setUrl] = useState<string>()
  const blob = space.hasLogo ? logo.data : undefined
  useEffect(() => {
    if (!blob) return
    const src = URL.createObjectURL(blob)
    setUrl(src)
    return () => URL.revokeObjectURL(src)
  }, [blob])
  return (
    <div className="ff-section-head">
      <h2>Workspace logo</h2>
      {blob && url && <img className="ff-logo" src={url} alt={space.name + ' logo'} />}
      {space.hasLogo && logo.error && <p role="alert">{logo.error.message}</p>}
      {canAdmin(space) && (
        <form
          className="ff-form"
          onSubmit={(event) => {
            event.preventDefault()
            const form = event.currentTarget
            change.mutate(
              { path, method: 'POST', body: new FormData(form), message: 'Logo updated' },
              { onSuccess: () => form.reset() },
            )
          }}
        >
          <label>
            Image
            <input name="image" type="file" accept="image/png,image/jpeg" required />
          </label>
          <button className="button outline" disabled={change.isPending}>
            Upload logo
          </button>
          {space.hasLogo && (
            <button
              type="button"
              className="button outline"
              disabled={change.isPending}
              onClick={() => change.mutate({ path, method: 'DELETE', message: 'Logo removed' })}
            >
              Remove logo
            </button>
          )}
        </form>
      )}
    </div>
  )
}
