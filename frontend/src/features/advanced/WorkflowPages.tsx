import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { toast } from 'sonner'
import { useSession } from '../../stores/session'
import { accountApi, json } from '../profile/accountApi'
import {
  VersionComparison,
  WorkflowDiagram,
  type Comparison,
  type Graph,
} from './VersionComparison'
import {
  canEdit,
  canAdmin,
  Dialog,
  Load,
  route,
  spacePath,
  usePrivate,
  type Folder,
  type Space,
  type WorkflowPage,
} from '../platform/platform'

type Template = {
  authorId: string | null
  favourite: boolean
  id: string
  name: string
  category: string
  description: string
  author: string
  published: boolean
  installations: number
  nodeCount: number
}

export function TemplateMarketplace({ space }: { space: Space }) {
  const actor = useSession((state) => state.session?.user.id)
  const root = spacePath(space.id)
  const path = root + '/templates'
  const [query, setQuery] = useState('')
  const [category, setCategory] = useState('')
  const [sort, setSort] = useState('recent')
  const [favourites, setFavourites] = useState(false)
  const [page, setPage] = useState(0)
  const [creating, setCreating] = useState(false)
  const [selection, setSelection] = useState<Template | null>(null)
  const items = usePrivate<Template[]>(
    path +
      '?' +
      new URLSearchParams({
        query,
        category,
        sort,
        favourites: String(favourites),
        page: String(page),
      }),
    space.id,
  )
  const workflows = usePrivate<WorkflowPage>(root + '/workflows?size=50', space.id, creating)
  const preview = usePrivate<{ definition: Graph }>(
    path + '/' + selection?.id,
    space.id,
    !!selection,
  )
  const folders = usePrivate<Folder[]>(root + '/folders', space.id, !!selection && canEdit(space))
  const [busy, setBusy] = useState(false)
  const navigate = useNavigate()
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const values = Object.fromEntries(new FormData(event.currentTarget))
    setBusy(true)
    try {
      if (selection) {
        const result = await accountApi<{ workflowId: string }>(
          path + '/' + selection.id + '/install',
          json('POST', { name: values.name, folderId: values.folderId || null }),
        )
        await navigate(route(space.id, 'workflows/' + result.workflowId + '/editor'))
      } else {
        await accountApi(path, json('POST', values))
        setCreating(false)
        await items.refetch()
      }
    } catch (error) {
      toast.error(error instanceof Error ? error.message : 'Template could not be saved.')
    } finally {
      setBusy(false)
    }
  }
  async function favourite(entry: Template) {
    try {
      await accountApi(path + '/' + entry.id + '/favourite', {
        method: entry.favourite ? 'DELETE' : 'PUT',
      })
      await items.refetch()
    } catch (error) {
      toast.error(error instanceof Error ? error.message : 'Could not update favourite.')
    }
  }

  async function importTemplate(file?: File) {
    if (!file) return
    if (file.size > 60_000) {
      toast.error('Choose a template file of up to 60 KB.')
      return
    }
    try {
      await accountApi(path + '/import', json('POST', JSON.parse(await file.text())))
      await items.refetch()
      toast.success('Private template imported')
    } catch (error) {
      toast.error(error instanceof Error ? error.message : 'Template import failed.')
    }
  }

  async function exportTemplate(entry: Template) {
    try {
      const artifact = await accountApi(path + '/' + entry.id + '/export')
      const url = URL.createObjectURL(
        new Blob([JSON.stringify(artifact, null, 2)], { type: 'application/json' }),
      )
      const link = document.createElement('a')
      link.href = url
      link.download = 'flowforge-template.json'
      link.click()
      window.setTimeout(() => URL.revokeObjectURL(url), 1000)
    } catch (error) {
      toast.error(error instanceof Error ? error.message : 'Template export failed.')
    }
  }

  async function publish(entry: Template) {
    setBusy(true)
    try {
      await accountApi(path + '/' + entry.id + '/publication?publish=' + !entry.published, {
        method: 'POST',
      })
      await items.refetch()
    } catch (error) {
      toast.error(error instanceof Error ? error.message : 'Publication failed.')
    } finally {
      setBusy(false)
    }
  }
  return (
    <>
      <div className="ff-row">
        <h1>Workflow templates</h1>
        {canEdit(space) && (
          <button className="button primary" onClick={() => setCreating(true)}>
            Create template
          </button>
        )}
      </div>
      <label>
        Search templates{' '}
        <input
          value={query}
          onChange={(event) => {
            setQuery(event.target.value)
            setPage(0)
          }}
        />
      </label>
      <div className="ff-actions">
        <label>
          Category{' '}
          <input
            value={category}
            maxLength={80}
            onChange={(event) => {
              setCategory(event.target.value)
              setPage(0)
            }}
          />
        </label>
        <label>
          Sort{' '}
          <select
            value={sort}
            onChange={(event) => {
              setSort(event.target.value)
              setPage(0)
            }}
          >
            <option value="recent">Recently added</option>
            <option value="popular">Most popular</option>
            <option value="name">Name</option>
          </select>
        </label>
        <label>
          <input
            type="checkbox"
            checked={favourites}
            onChange={(event) => {
              setFavourites(event.target.checked)
              setPage(0)
            }}
          />{' '}
          Favourites only
        </label>
        {canEdit(space) && (
          <label>
            Import template{' '}
            <input
              type="file"
              accept=".json,application/json"
              onChange={(event) => {
                const file = event.target.files?.[0]
                event.target.value = ''
                void importTemplate(file)
              }}
            />
          </label>
        )}
      </div>
      <Load query={items}>
        {items.data?.length === 0 && <p>No matching templates.</p>}
        {items.data?.map((entry) => (
          <article key={entry.id} className="ff-card">
            <h2>{entry.name}</h2>
            <p>{entry.description}</p>
            <p>
              {entry.category} / {entry.author} / {entry.nodeCount} nodes / {entry.installations}{' '}
              installations
            </p>
            <button className="button outline" onClick={() => setSelection(entry)}>
              Preview
            </button>{' '}
            <button
              className="button outline"
              aria-pressed={entry.favourite}
              onClick={() => void favourite(entry)}
            >
              {entry.favourite ? 'Remove favourite' : 'Add favourite'}
            </button>{' '}
            <button className="button outline" onClick={() => void exportTemplate(entry)}>
              Export
            </button>{' '}
            {((canEdit(space) && actor?.toLowerCase() === entry.authorId?.toLowerCase()) ||
              (canAdmin(space) && entry.published && entry.authorId)) && (
              <button
                className="button outline"
                disabled={busy}
                onClick={() => void publish(entry)}
              >
                {entry.published ? 'Unpublish' : 'Publish to workspace'}
              </button>
            )}
          </article>
        ))}
        <button className="button outline" disabled={page === 0} onClick={() => setPage(page - 1)}>
          Previous
        </button>{' '}
        <button
          className="button outline"
          disabled={items.data?.length !== 25}
          onClick={() => setPage(page + 1)}
        >
          Next
        </button>
      </Load>
      {creating && (
        <Dialog title="Create template" close={() => setCreating(false)}>
          <form className="ff-form" onSubmit={(event) => void submit(event)}>
            <label>
              Workflow
              <select name="workflow" required defaultValue="">
                <option value="">Select a workflow</option>
                {workflows.data?.items.map((item) => (
                  <option key={item.id} value={item.id}>
                    {item.name}
                  </option>
                ))}
              </select>
            </label>
            <label>
              Name
              <input name="name" maxLength={120} required />
            </label>
            <label>
              Category
              <input name="category" maxLength={80} required />
            </label>
            <label>
              Description
              <textarea name="description" maxLength={500} />
            </label>
            <button className="button primary" disabled={busy}>
              Save private template
            </button>
          </form>
        </Dialog>
      )}
      {selection && (
        <Dialog title={selection.name} close={() => setSelection(null)}>
          <p>{selection.description}</p>
          <Load query={preview}>
            {preview.data && (
              <WorkflowDiagram
                graph={preview.data.definition}
                label="Read-only template workflow"
              />
            )}
            <ol>
              {preview.data?.definition.nodes.map((node) => (
                <li key={node.id}>{node.label}</li>
              ))}
            </ol>
          </Load>
          {canEdit(space) && (
            <form className="ff-form" onSubmit={(event) => void submit(event)}>
              <label>
                New workflow name
                <input name="name" defaultValue={selection.name} maxLength={120} required />
              </label>
              <Load query={folders}>
                <label>
                  Destination folder
                  <select name="folderId" defaultValue="">
                    <option value="">Workspace root</option>
                    {folders.data?.map((folder) => (
                      <option key={folder.id} value={folder.id}>
                        {folder.name}
                      </option>
                    ))}
                  </select>
                </label>
              </Load>
              <button className="button primary" disabled={busy || !preview.data}>
                Install as draft
              </button>
            </form>
          )}
        </Dialog>
      )}
    </>
  )
}

type Version = {
  version: number
  label: string
  description: string
  author: string
  nodeCount: number
  currentPublication: number
  published: boolean
}

export function VersionHistory() {
  const { workspaceId = '', workflowId = '' } = useParams()
  const root = spacePath(workspaceId) + '/workflows/' + workflowId
  const path = root + '/versions'
  const draft = usePrivate<{ revision: number; editable: boolean }>(
    root + '/definition',
    workspaceId,
  )
  const space = usePrivate<Space>(spacePath(workspaceId), workspaceId)
  const [page, setPage] = useState(0)
  const versions = usePrivate<Version[]>(path + '?page=' + page, workspaceId)
  const [before, setBefore] = useState('')
  const [after, setAfter] = useState('')
  const [comparison, setComparison] = useState<Comparison | null>(null)
  const [action, setAction] = useState<{ version: Version; kind: 'restore' | 'rollback' } | null>(
    null,
  )
  const [busy, setBusy] = useState(false)
  async function submit(target: string, body: unknown) {
    setBusy(true)
    try {
      if (target.endsWith('/compare')) {
        setComparison(null)
        setComparison(await accountApi<Comparison>(target, json('POST', body)))
      } else {
        await accountApi(target, json('POST', body))
        await Promise.all([versions.refetch(), draft.refetch()])
        setAction(null)
        toast.success('Workflow version saved')
      }
    } catch (error) {
      toast.error(error instanceof Error ? error.message : 'Version request failed.')
    } finally {
      setBusy(false)
    }
  }
  return (
    <main id="content" className="narrow account-stack">
      <Link to={route(workspaceId, 'workflows/' + workflowId)}>Back to workflow</Link>
      <h1>Workflow versions</h1>
      {draft.data?.editable && (
        <form
          className="ff-card ff-form"
          onSubmit={(event) => {
            event.preventDefault()
            void submit(path, {
              ...Object.fromEntries(new FormData(event.currentTarget)),
              revision: draft.data?.revision,
            })
          }}
        >
          <label>
            Snapshot label
            <input name="label" required maxLength={120} />
          </label>
          <label>
            Description
            <textarea name="description" maxLength={500} />
          </label>
          <button className="button primary" disabled={busy}>
            Create snapshot
          </button>
        </form>
      )}
      <Load query={versions}>
        {versions.data?.length === 0 && <p>No workflow versions yet.</p>}
        {versions.data?.map((entry) => (
          <section key={entry.version} className="ff-card">
            <h2>
              {entry.version} / {entry.label}
            </h2>
            <p>{entry.description}</p>
            <p>
              {entry.author} / {entry.nodeCount} nodes{' '}
              {entry.currentPublication === 1
                ? '/ Current publication'
                : entry.published
                  ? '/ Published'
                  : '/ Snapshot'}
            </p>
            {draft.data?.editable && (
              <button
                className="button outline"
                onClick={() => setAction({ version: entry, kind: 'restore' })}
              >
                Restore as draft
              </button>
            )}
            {space.data && canAdmin(space.data) && entry.published && (
              <button
                className="button outline"
                onClick={() => setAction({ version: entry, kind: 'rollback' })}
              >
                Roll back publication
              </button>
            )}
          </section>
        ))}
        <button className="button outline" disabled={page === 0} onClick={() => setPage(page - 1)}>
          Previous
        </button>{' '}
        <button
          className="button outline"
          disabled={versions.data?.length !== 25}
          onClick={() => setPage(page + 1)}
        >
          Next
        </button>
      </Load>
      <form
        className="ff-card ff-form"
        onSubmit={(event) => {
          event.preventDefault()
          void submit(path + '/compare', { before: Number(before), after: Number(after) })
        }}
      >
        <label>
          Earlier version
          <input
            type="number"
            value={before}
            min={1}
            required
            onChange={(event) => setBefore(event.target.value)}
          />
        </label>
        <label>
          Later version
          <input
            type="number"
            value={after}
            min={1}
            required
            onChange={(event) => setAfter(event.target.value)}
          />
        </label>
        <button className="button outline" disabled={busy}>
          Compare versions
        </button>
      </form>
      {comparison && <VersionComparison comparison={comparison} />}
      {action && (
        <Dialog
          title={action.kind === 'restore' ? 'Restore draft' : 'Roll back publication'}
          close={() => setAction(null)}
        >
          <p>
            Use version {action.version.version} to{' '}
            {action.kind === 'restore' ? 'replace the current draft' : 'create a new publication'}?
          </p>
          <button
            className="button primary"
            disabled={busy || !draft.data}
            onClick={() =>
              void submit(path + '/' + action.version.version + '/' + action.kind, {
                revision: draft.data?.revision,
              })
            }
          >
            Confirm
          </button>
        </Dialog>
      )}
    </main>
  )
}
