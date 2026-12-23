import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useSession } from '../../stores/session'
import { accountApi, json } from '../profile/accountApi'
import { spacePath } from '../platform/platform'

interface Script {
  id: string
  name: string
  description: string
  version: number
}

export default function LuaLibrary({
  workspace,
  source,
  onLoad,
}: {
  workspace: string
  source: string
  onLoad: (source: string) => void
}) {
  const user = useSession((state) => state.session?.user.id)
  const root = spacePath(workspace) + '/scripts'
  const [selected, setSelected] = useState<Script>()
  const [search, setSearch] = useState('')
  const [page, setPage] = useState(0)
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [version, setVersion] = useState(0)
  const client = useQueryClient()
  const key = ['lua-library', user, workspace]
  const scripts = useQuery({
    queryKey: [...key, 'list', search, page],
    queryFn: () =>
      accountApi<Script[]>(root + '?' + new URLSearchParams({ search, page: String(page) })),
  })
  const versions = useQuery({
    queryKey: [...key, 'versions', selected?.id],
    queryFn: () => accountApi<{ version: number }[]>(root + '/' + selected?.id + '/versions'),
    enabled: !!selected,
  })
  const load = useMutation({
    mutationFn: ({ id, revision }: { id: string; revision?: number }) =>
      accountApi<Script & { source: string }>(
        root + '/' + id + (revision ? '?version=' + revision : ''),
      ),
    onSuccess: (script, request) => {
      if (!request.revision) {
        setSelected(script)
        setName(script.name)
        setDescription(script.description)
        setVersion(script.version)
      }
      onLoad(script.source)
    },
  })
  const save = useMutation({
    mutationFn: () =>
      accountApi<Script>(
        root + (selected ? '/' + selected.id : ''),
        json(selected ? 'PUT' : 'POST', {
          name,
          description,
          source,
          version: selected?.version,
        }),
      ),
    onSuccess: (script) => {
      setSelected(script)
      setVersion(script.version)
      return client.invalidateQueries({ queryKey: key })
    },
  })
  const remove = useMutation({
    mutationFn: (script: Script) =>
      accountApi<void>(root + '/' + script.id + '?version=' + script.version, { method: 'DELETE' }),
    onSuccess: () => {
      reset()
      return client.invalidateQueries({ queryKey: key })
    },
  })
  function reset() {
    setSelected(undefined)
    setVersion(0)
    setName('')
    setDescription('')
  }
  const pending = load.isPending || save.isPending || remove.isPending
  const error = load.error || save.error || remove.error || scripts.error || versions.error
  return (
    <div>
      <label>
        Search workspace scripts
        <input
          value={search}
          onChange={(event) => {
            setSearch(event.target.value)
            setPage(0)
          }}
          maxLength={120}
        />
      </label>
      <div className="wb-actions">
        {scripts.data?.map((script) => (
          <button key={script.id} disabled={pending} onClick={() => load.mutate({ id: script.id })}>
            Load {script.name}
          </button>
        ))}
      </div>
      {(page > 0 || scripts.data?.length === 25) && (
        <div className="wb-actions">
          <button disabled={page === 0} onClick={() => setPage(page - 1)}>
            Previous scripts
          </button>
          <button disabled={scripts.data?.length !== 25} onClick={() => setPage(page + 1)}>
            Next scripts
          </button>
        </div>
      )}
      {selected && (
        <div className="wb-actions">
          <label>
            Script version
            <select value={version} onChange={(event) => setVersion(Number(event.target.value))}>
              {versions.data?.map((entry) => (
                <option key={entry.version} value={entry.version}>
                  Version {entry.version}
                </option>
              ))}
            </select>
          </label>
          <button
            disabled={pending || !version}
            onClick={() => load.mutate({ id: selected.id, revision: version })}
          >
            Use version
          </button>
          <button disabled={pending} onClick={reset}>
            Save as new script
          </button>
          <button
            disabled={pending}
            onClick={() => {
              if (window.confirm('Delete this script from the library?')) remove.mutate(selected)
            }}
          >
            Delete script
          </button>
        </div>
      )}
      <label>
        Script name
        <input value={name} onChange={(event) => setName(event.target.value)} maxLength={120} />
      </label>
      <label>
        Script description
        <input
          value={description}
          onChange={(event) => setDescription(event.target.value)}
          maxLength={500}
        />
      </label>
      <button disabled={pending || !name.trim() || !source.trim()} onClick={() => save.mutate()}>
        {selected ? 'Save new version' : 'Save to workspace library'}
      </button>
      {error && <p role="alert">{error.message}</p>}
      {save.data && <p role="status">Saved version {save.data.version}.</p>}
    </div>
  )
}
