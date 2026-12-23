import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { Star } from 'lucide-react'
import { toast } from 'sonner'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { accountApi } from '../profile/accountApi'
import { useSession } from '../../stores/session'
import { WorkflowRuns } from './WorkflowRuns'
import {
  Confirm,
  Dialog,
  Load,
  canEdit,
  formatDate,
  route,
  spacePath,
  useChange,
  usePrivate,
  workflowTags,
  type Folder,
  type Member,
  type Space,
  type Tag,
  type Workflow,
  type WorkflowPage,
} from './platform'

function TagChip({ tag }: { tag: Tag }) {
  return (
    <span className="ff-chip">
      <i style={{ background: tag.colour }} />
      {tag.name}
    </span>
  )
}

function Favourite({ item, space }: { item: Workflow; space: Space }) {
  const client = useQueryClient()
  const user = useSession((state) => state.session?.user.id)
  const key = ['platform', user, space.id]
  function updateCachedFavourite(favourite: boolean) {
    for (const [queryKey, value] of client.getQueriesData<unknown>({ queryKey: key })) {
      if (!value || typeof value !== 'object') continue
      if ('items' in value) {
        const list = value as WorkflowPage
        if (!list.items.some((row) => row.id === item.id)) continue
        client.setQueryData(queryKey, {
          ...list,
          items: list.items.map((row) => (row.id === item.id ? { ...row, favourite } : row)),
        })
      } else if ('favourite' in value && 'id' in value && value.id === item.id) {
        client.setQueryData(queryKey, { ...value, favourite })
      }
    }
  }
  const mutation = useMutation({
    mutationFn: (favourite: boolean) =>
      accountApi(spacePath(space.id) + '/favourites/' + item.id, {
        method: favourite ? 'PUT' : 'DELETE',
      }),
    onMutate: async (favourite) => {
      await client.cancelQueries({ queryKey: key })
      updateCachedFavourite(favourite)
    },
    onError: (error, favourite) => {
      updateCachedFavourite(!favourite)
      toast.error(error.message)
    },
    onSettled: () => client.invalidateQueries({ queryKey: key }),
  })
  if (item.deletedAt || space.archivedAt) return null
  return (
    <button
      className="ff-icon"
      aria-label={item.favourite ? 'Remove from favourites' : 'Add to favourites'}
      aria-pressed={item.favourite}
      disabled={mutation.isPending}
      onClick={() => mutation.mutate(!item.favourite)}
    >
      <Star size={17} fill={item.favourite ? '#F59E0B' : 'none'} aria-hidden="true" />
    </button>
  )
}

export function WorkflowScreen({
  space,
  favourite,
  workflowId,
}: {
  space: Space
  favourite: boolean
  workflowId?: string
}) {
  const [search, setSearch] = useSearchParams()
  const userId = useSession((state) => state.session?.user.id)
  const [view, setView] = useState<'cards' | 'list'>('cards')
  const [editing, setEditing] = useState(false)
  const [confirmation, setConfirmation] = useState<{
    title: string
    body: string
    run: () => void
  }>()
  const navigate = useNavigate()
  const root = spacePath(space.id)
  const filters = new URLSearchParams(search)
  filters.delete('create')
  const listing = usePrivate<WorkflowPage>(
    root + (favourite ? '/favourites?' : '/workflows?') + filters,
    space.id,
    !workflowId,
  )
  const detail = usePrivate<Workflow>(root + '/workflows/' + workflowId, space.id, !!workflowId)
  const folders = usePrivate<Folder[]>(root + '/folders', space.id)
  const tags = usePrivate<Tag[]>(root + '/tags', space.id)
  const members = usePrivate<Member[]>(root + '/members', space.id)
  const change = useChange(space.id)
  function filter(key: string, value: string) {
    const next = new URLSearchParams(search)
    if (key !== 'page') next.delete('page')
    if (value) next.set(key, value)
    else next.delete(key)
    setSearch(next, { replace: true })
  }
  function action(
    item: Workflow,
    kind: 'delete' | 'restore' | 'duplicate' | 'deactivate' | 'publish' | 'activate',
  ) {
    const path = root + '/workflows/' + item.id
    const run = () =>
      change.mutate(
        {
          path:
            kind === 'delete'
              ? path + '?version=' + item.version
              : path + '/' + kind + '?version=' + item.version,
          method: kind === 'delete' ? 'DELETE' : 'POST',
          message: {
            delete: 'Workflow moved to trash',
            restore: 'Workflow restored',
            duplicate: 'Workflow duplicated',
            deactivate: 'Workflow deactivated',
            publish: 'Workflow published',
            activate: 'Workflow activated',
          }[kind],
        },
        {
          onSuccess: (value) => {
            setConfirmation(undefined)
            if (kind === 'duplicate')
              void navigate(route(space.id, 'workflows/' + (value as Workflow).id))
          },
        },
      )
    if (kind === 'delete')
      setConfirmation({
        title: 'Move workflow to trash?',
        body: 'The workflow will be deactivated. You can restore it from Trash.',
        run,
      })
    else run()
  }
  function save(event: FormEvent<HTMLFormElement>, item?: Workflow) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    change.mutate(
      {
        path: root + '/workflows' + (item ? '/' + item.id : ''),
        method: item ? 'PATCH' : 'POST',
        body: {
          name: form.get('name'),
          description: form.get('description'),
          category: form.get('category'),
          visibility: form.get('visibility') ?? item?.visibility,
          folderId: form.get('folderId') || null,
          tagIds: form.getAll('tagIds'),
          ownerId: form.get('ownerId') || null,
          version: item?.version,
        },
        message: item ? 'Workflow updated' : 'Workflow created',
      },
      {
        onSuccess: (value) => {
          setEditing(false)
          filter('create', '')
          if (!item) void navigate(route(space.id, 'workflows/' + (value as Workflow).id))
          if (item && !(value as Workflow).name) void navigate(route(space.id, 'workflows'))
        },
      },
    )
  }
  function itemActions(item: Workflow) {
    return (
      <div className="ff-actions">
        <Favourite item={item} space={space} />
        {canEdit(space) &&
          (item.deletedAt ? (
            <button className="button outline" onClick={() => action(item, 'restore')}>
              Restore
            </button>
          ) : (
            <>
              <button className="button outline" onClick={() => action(item, 'duplicate')}>
                Duplicate
              </button>
              {item.status === 'DRAFT' && (
                <button className="button outline" onClick={() => action(item, 'publish')}>
                  Publish
                </button>
              )}
              {item.status === 'PUBLISHED' && !item.active && (
                <button className="button outline" onClick={() => action(item, 'activate')}>
                  Activate
                </button>
              )}
              {item.active && (
                <button className="button outline" onClick={() => action(item, 'deactivate')}>
                  Deactivate
                </button>
              )}
              <button className="button outline" onClick={() => action(item, 'delete')}>
                Move to trash
              </button>
            </>
          ))}
      </div>
    )
  }
  const item = detail.data
  const controlsVisibility = !item || item.ownerId.toLowerCase() === userId?.toLowerCase()
  const formOpen = canEdit(space) && (editing || search.has('create'))
  const closeForm = () => {
    setEditing(false)
    if (search.has('create')) filter('create', '')
  }
  return (
    <>
      {workflowId ? (
        <Load query={detail}>
          {item && (
            <section className="ff-card">
              <Link to={route(space.id, 'workflows')}>All workflows</Link>
              <h1>{item.name}</h1>
              <p>{item.description || 'No description'}</p>
              <p>
                {item.ownerName} · {item.visibility.toLowerCase()} · Updated{' '}
                {formatDate(item.updatedAt)}
              </p>
              <p>
                {item.status === 'DRAFT' ? 'Draft' : 'Published'} ·{' '}
                {item.active ? 'Active' : 'Inactive'}
                {item.deletedAt && ' · In trash'}
              </p>
              <div className="ff-actions">
                {workflowTags(item).map((tag) => (
                  <TagChip tag={tag} key={tag.id} />
                ))}
              </div>
              {canEdit(space) && !item.deletedAt && (
                <button className="button primary" onClick={() => setEditing(true)}>
                  Edit workflow
                </button>
              )}
              {!item.deletedAt && (
                <Link
                  className="button primary"
                  to={route(space.id, 'workflows/' + item.id + '/editor')}
                >
                  Open visual editor
                </Link>
              )}
              <Link
                className="button outline"
                to={route(space.id, 'workflows/' + item.id + '/versions')}
              >
                Version history
              </Link>
              {itemActions(item)}
              <WorkflowAccess item={item} space={space} members={members.data ?? []} />
            </section>
          )}
          {item && (
            <WorkflowRuns
              key={item.id}
              space={space}
              workflowId={item.id}
              deleted={!!item.deletedAt}
            />
          )}
        </Load>
      ) : (
        <>
          <div className="ff-section-head ff-row">
            <h1>{favourite ? 'Favourites' : search.has('deleted') ? 'Trash' : 'All workflows'}</h1>
            <div className="ff-actions">
              {!favourite && (
                <button
                  className="button outline"
                  onClick={() => filter('deleted', search.has('deleted') ? '' : 'true')}
                >
                  {search.has('deleted') ? 'All workflows' : 'Trash'}
                </button>
              )}
              <button
                className="button outline"
                onClick={() => setView(view === 'cards' ? 'list' : 'cards')}
              >
                {view === 'cards' ? 'List view' : 'Grid view'}
              </button>
            </div>
          </div>
          <div className="ff-filters">
            <input
              aria-label="Search workflows"
              placeholder="Search workflows"
              maxLength={120}
              value={search.get('q') ?? ''}
              onChange={(e) => filter('q', e.target.value)}
            />
            <select
              aria-label="Lifecycle status"
              value={search.get('status') ?? ''}
              onChange={(e) => filter('status', e.target.value)}
            >
              <option value="">All statuses</option>
              <option value="DRAFT">Draft</option>
              <option value="PUBLISHED">Published</option>
            </select>
            <select
              aria-label="Activation status"
              value={search.get('active') ?? ''}
              onChange={(e) => filter('active', e.target.value)}
            >
              <option value="">Any activation</option>
              <option value="true">Active</option>
              <option value="false">Inactive</option>
            </select>
            <select
              aria-label="Folder"
              value={search.get('folderId') ?? ''}
              onChange={(e) => filter('folderId', e.target.value)}
            >
              <option value="">All folders</option>
              {folders.data?.map((folder) => (
                <option key={folder.id} value={folder.id}>
                  {folder.name}
                </option>
              ))}
            </select>
            <select
              aria-label="Owner"
              value={search.get('ownerId') ?? ''}
              onChange={(e) => filter('ownerId', e.target.value)}
            >
              <option value="">All owners</option>
              {members.data?.map((member) => (
                <option key={member.id} value={member.id}>
                  {member.displayName}
                </option>
              ))}
            </select>
            <input
              aria-label="Category"
              placeholder="Category"
              maxLength={80}
              value={search.get('category') ?? ''}
              onChange={(e) => filter('category', e.target.value)}
            />
            <select
              aria-label="Tag"
              value={search.get('tagIds') ?? ''}
              onChange={(e) => filter('tagIds', e.target.value)}
            >
              <option value="">Any tag</option>
              {tags.data?.map((tag) => (
                <option key={tag.id} value={tag.id}>
                  {tag.name}
                </option>
              ))}
            </select>
            <select
              aria-label="Sort workflows"
              value={search.get('sort') ?? 'updated'}
              onChange={(e) => filter('sort', e.target.value)}
            >
              <option value="updated">Recently updated</option>
              <option value="oldest">Oldest updated</option>
              <option value="name">Name</option>
            </select>
          </div>
          <Load query={listing}>
            {listing.data && (
              <>
                {listing.data.items.length === 0 && (
                  <p className="ff-card">No workflows match these filters.</p>
                )}
                <div className={'ff-grid ' + view}>
                  {listing.data.items.map((workflow) => (
                    <article className="ff-card" key={workflow.id}>
                      <h2>
                        <Link to={route(space.id, 'workflows/' + workflow.id)}>
                          {workflow.name}
                        </Link>
                      </h2>
                      {workflow.description && <p>{workflow.description}</p>}
                      <p>
                        {workflow.status === 'DRAFT' ? 'Draft' : 'Published'} ·{' '}
                        {workflow.active ? 'Active' : 'Inactive'}
                        {workflow.category && ' · ' + workflow.category}
                      </p>
                      <p>
                        {workflow.ownerName} · {formatDate(workflow.updatedAt)}
                      </p>
                      <div className="ff-actions">
                        {workflowTags(workflow).map((tag) => (
                          <TagChip key={tag.id} tag={tag} />
                        ))}
                      </div>
                      {itemActions(workflow)}
                    </article>
                  ))}
                </div>
                <div className="ff-actions ff-section-head">
                  <span>{listing.data.totalElements} workflows</span>
                  <button
                    className="button outline"
                    disabled={!listing.data.page}
                    onClick={() => filter('page', String(listing.data!.page - 1))}
                  >
                    Previous
                  </button>
                  <button
                    className="button outline"
                    disabled={listing.data.page + 1 >= listing.data.totalPages}
                    onClick={() => filter('page', String(listing.data!.page + 1))}
                  >
                    Next
                  </button>
                </div>
              </>
            )}
          </Load>
        </>
      )}
      {formOpen && (
        <Dialog title={item ? 'Edit workflow' : 'Create workflow'} close={closeForm}>
          <Load query={folders}>
            <Load query={tags}>
              <form className="ff-form" onSubmit={(event) => save(event, item)}>
                <label>
                  Name
                  <input required maxLength={120} name="name" defaultValue={item?.name} autoFocus />
                </label>
                <label>
                  Description
                  <textarea maxLength={2000} name="description" defaultValue={item?.description} />
                </label>
                <label>
                  Category
                  <input maxLength={80} name="category" defaultValue={item?.category} />
                </label>
                <label>
                  Visibility
                  <select
                    name="visibility"
                    defaultValue={item?.visibility ?? 'SHARED'}
                    disabled={!controlsVisibility}
                  >
                    <option value="SHARED">Shared</option>
                    <option value="PRIVATE">Private</option>
                  </select>
                </label>
                <label>
                  Folder
                  <select name="folderId" defaultValue={item?.folderId ?? ''}>
                    <option value="">No folder</option>
                    {folders.data?.map((folder) => (
                      <option key={folder.id} value={folder.id}>
                        {folder.name}
                      </option>
                    ))}
                  </select>
                </label>
                {item && <OwnerField item={item} members={members.data ?? []} />}
                {!!tags.data?.length && (
                  <fieldset>
                    <legend>Tags</legend>
                    {tags.data.map((tag) => (
                      <label key={tag.id}>
                        <input
                          type="checkbox"
                          name="tagIds"
                          value={tag.id}
                          defaultChecked={
                            item && workflowTags(item).some((selected) => selected.id === tag.id)
                          }
                        />
                        {tag.name}
                      </label>
                    ))}
                  </fieldset>
                )}
                <button className="button primary" disabled={change.isPending}>
                  {item ? 'Save workflow' : 'Create workflow'}
                </button>
              </form>
            </Load>
          </Load>
        </Dialog>
      )}
      {confirmation && (
        <Confirm
          title={confirmation.title}
          detail={confirmation.body}
          close={() => setConfirmation(undefined)}
          run={confirmation.run}
          busy={change.isPending}
        />
      )}
    </>
  )
}

function OwnerField({ item, members }: { item: Workflow; members: Member[] }) {
  const user = useSession((state) => state.session?.user.id)
  if (user?.toLowerCase() !== item.ownerId.toLowerCase()) return null
  return (
    <label>
      Owner
      <select name="ownerId" defaultValue="">
        <option value="">Keep current owner</option>
        {members
          .filter((member) => member.id.toLowerCase() !== item.ownerId.toLowerCase())
          .map((member) => (
            <option key={member.id} value={member.id}>
              {member.displayName}
            </option>
          ))}
      </select>
    </label>
  )
}

function WorkflowAccess({
  item,
  space,
  members,
}: {
  item: Workflow
  space: Space
  members: Member[]
}) {
  const user = useSession((state) => state.session?.user.id)
  const owns = user?.toLowerCase() === item.ownerId.toLowerCase()
  const path = spacePath(space.id) + '/workflows/' + item.id + '/collaborators'
  const access = usePrivate<{ id: string; displayName: string }[]>(
    path,
    space.id,
    owns && item.visibility === 'PRIVATE',
  )
  const change = useChange(space.id)
  if (!owns || item.visibility !== 'PRIVATE') return null
  const eligible = members.filter(
    (member) =>
      member.id.toLowerCase() !== item.ownerId.toLowerCase() &&
      !access.data?.some((record) => record.id === member.id),
  )
  return (
    <section className="ff-section-head">
      <h2>Private workflow access</h2>
      <Load query={access}>
        <ul className="ff-events">
          {access.data?.map((member) => (
            <li className="ff-row" key={member.id}>
              <span>{member.displayName}</span>
              {canEdit(space) && !item.deletedAt && (
                <button
                  className="button outline"
                  disabled={change.isPending}
                  onClick={() =>
                    change.mutate({
                      path: path + '/' + member.id,
                      method: 'DELETE',
                      message: 'Collaborator removed',
                    })
                  }
                >
                  Remove access
                </button>
              )}
            </li>
          ))}
        </ul>
        {!access.data?.length && <p>Only the owner has access.</p>}
        {canEdit(space) && !item.deletedAt && eligible.length > 0 && (
          <form
            className="ff-form"
            onSubmit={(event) => {
              event.preventDefault()
              const values = new FormData(event.currentTarget)
              change.mutate({
                path: path + '/' + String(values.get('member')),
                method: 'PUT',
                message: 'Collaborator added',
              })
            }}
          >
            <label>
              Workspace member
              <select name="member" required>
                {eligible.map((member) => (
                  <option key={member.id} value={member.id}>
                    {member.displayName}
                  </option>
                ))}
              </select>
            </label>
            <button className="button outline" disabled={change.isPending}>
              Grant access
            </button>
          </form>
        )}
      </Load>
    </section>
  )
}
