import {
  Background,
  Controls,
  MiniMap,
  ReactFlow,
  ReactFlowProvider,
  useReactFlow,
  type Connection,
  type NodeChange,
} from '@xyflow/react'
import '@xyflow/react/dist/style.css'
import dagre from '@dagrejs/dagre'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link as RouterLink, useBlocker, useNavigate, useParams } from 'react-router-dom'
import { useStore } from 'zustand'
import { toast } from 'sonner'
import { ApiError } from '../../lib/api'
import { accountApi, json } from '../profile/accountApi'
import {
  Dialog,
  Load,
  route,
  spacePath,
  usePrivate,
  type Space,
  type Workflow,
} from '../platform/platform'
import { nodeTypes } from './CanvasObjects'
import { Inspector } from './Inspector'
import {
  canConnect,
  copySelection,
  download,
  duplicate,
  editorStore,
  portable,
  ports,
  type CanvasNode,
  type Graph,
  type Issue,
  type Link,
  type NodeType,
  type Snapshot,
  type Validation,
} from './graph'
import '../platform/platform.css'
import { useBuilderDark } from './builderTheme'
import './builder.css'

export function WorkflowEditor() {
  const { workspaceId = '', workflowId = '' } = useParams()
  const path = spacePath(workspaceId) + '/workflows/' + workflowId
  const definition = usePrivate<Snapshot>(path + '/definition', workspaceId)
  const workflow = usePrivate<Workflow>(path, workspaceId)
  const space = usePrivate<Space>(spacePath(workspaceId), workspaceId)
  const catalogue = usePrivate<NodeType[]>('/node-types')
  return (
    <main id="content" className="wb-page">
      <Load query={definition}>
        <Load query={workflow}>
          <Load query={space}>
            <Load query={catalogue}>
              {definition.data && workflow.data && space.data && catalogue.data && (
                <ReactFlowProvider key={path}>
                  <Editor
                    initial={definition.data}
                    path={path}
                    workflow={workflow.data}
                    workspace={space.data}
                    catalogue={catalogue.data}
                  />
                </ReactFlowProvider>
              )}
            </Load>
          </Load>
        </Load>
      </Load>
      {definition.error && (
        <RouterLink to={route(workspaceId, 'workflows')}>Return to workflows</RouterLink>
      )}
    </main>
  )
}

function Editor({
  initial,
  path,
  workflow,
  workspace,
  catalogue,
}: {
  initial: Snapshot
  path: string
  workflow: Workflow
  workspace: Space
  catalogue: NodeType[]
}) {
  const navigate = useNavigate()
  const dark = useBuilderDark()
  const [store] = useState(() => editorStore(initial.definition))
  const graph = useStore(store, (state) => state.graph)
  const past = useStore(store, (state) => state.past.length)
  const future = useStore(store, (state) => state.future.length)
  const flow = useReactFlow<CanvasNode>()
  const [selected, setSelected] = useState<string[]>([])
  const [edgeIds, setEdgeIds] = useState<string[]>([])
  const [positions, setPositions] = useState<Record<string, { x: number; y: number }>>({})
  const [query, setQuery] = useState('')
  const [library, setLibrary] = useState(true)
  const [settings, setSettings] = useState(true)
  const [grid, setGrid] = useState(20)
  const [snap, setSnap] = useState(true)
  const [full, setFull] = useState(false)
  const [help, setHelp] = useState(false)
  const [connectDialog, setConnectDialog] = useState(false)
  const [context, setContext] = useState<{ x: number; y: number; kind: 'canvas' | 'object' }>()
  const [details, setDetails] = useState(false)
  const [metadata, setMetadata] = useState(workflow)
  const [issues, setIssues] = useState<Validation>()
  const [issue, setIssue] = useState<Issue>()
  const [showIssues, setShowIssues] = useState(false)
  const [pendingImport, setPendingImport] = useState<Graph>()
  const [importing, setImporting] = useState(false)
  const [status, setStatus] = useState('Saved')
  const [savedAt, setSavedAt] = useState(initial.savedAt)
  const [saved, setSaved] = useState(initial.definition)
  const [favourites, setFavourites] = useState<string[]>(
    () => JSON.parse(localStorage.getItem('flowforge.builder.favourites') ?? '[]') as string[],
  )
  const [recent, setRecent] = useState<string[]>([])
  const revision = useRef(initial.revision)
  const inFlight = useRef(false)
  const halt = useRef(false)
  const retryCount = useRef(0)
  const clipboard = useRef<ReturnType<typeof copySelection> | null>(null)
  const editable = initial.editable
  const dirty = graph !== saved
  const blocker = useBlocker(dirty)
  const byType = useMemo(() => new Map(catalogue.map((entry) => [entry.type, entry])), [catalogue])
  const step = graph.nodes.find((entry) => entry.id === selected[0])
  const selectedEdge = graph.edges.find((entry) => entry.id === edgeIds[0])
  const note = graph.notes?.find((entry) => entry.id === selected[0])
  const group = graph.groups?.find((entry) => entry.id === selected[0])
  const stepType = step && byType.get(step.type)
  const root = useRef<HTMLDivElement>(null)
  const file = useRef<HTMLInputElement>(null)
  const commit = useCallback(
    (change: (current: Graph) => Graph) => {
      if (editable) store.getState().commit(change)
    },
    [editable, store],
  )

  const save = useCallback(
    async (explicit = false, imported?: Graph) => {
      if (
        !editable ||
        inFlight.current ||
        (halt.current && !explicit) ||
        (halt.current && status === 'Revision conflict')
      )
        return
      const payload = imported ?? store.getState().graph
      if (!imported && payload === saved) return
      inFlight.current = true
      setStatus('Saving')
      try {
        const response = await accountApi<Snapshot>(
          path + (imported ? '/import' : '/definition'),
          json(imported ? 'POST' : 'PUT', { revision: revision.current, definition: payload }),
        )
        revision.current = response.revision
        if (imported) store.getState().replace(response.definition)
        setSaved(imported ? response.definition : payload)
        setSavedAt(response.savedAt)
        setStatus('Saved')
        halt.current = false
        retryCount.current = 0
        if (explicit) toast.success(imported ? 'Workflow imported' : 'Workflow saved')
      } catch (error) {
        const conflict = error instanceof ApiError && error.status === 409
        const temporary =
          !imported && navigator.onLine && (!(error instanceof ApiError) || error.status >= 500)
        if (temporary) retryCount.current++
        halt.current = !temporary || retryCount.current > 3
        setStatus(conflict ? 'Revision conflict' : navigator.onLine ? 'Save failed' : 'Offline')
        if (explicit || halt.current) toast.error((error as Error).message)
      } finally {
        inFlight.current = false
      }
    },
    [editable, path, saved, status, store],
  )

  useEffect(() => {
    if (!editable || !dirty || halt.current) return
    const timer = window.setTimeout(() => void save(), 2000 * 2 ** retryCount.current)
    return () => window.clearTimeout(timer)
  }, [dirty, editable, graph, save])
  useEffect(() => {
    const resume = () => {
      if (status !== 'Offline') return
      halt.current = false
      retryCount.current = 0
      setStatus('Unsaved changes')
    }
    window.addEventListener('online', resume)
    return () => window.removeEventListener('online', resume)
  }, [status])
  useEffect(() => {
    if (!dirty) return
    const warn = (event: BeforeUnloadEvent) => {
      event.preventDefault()
      event.returnValue = ''
    }
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [dirty])

  const nodes = useMemo<CanvasNode[]>(
    () => [
      ...(graph.groups ?? []).map((group) => ({
        id: group.id,
        type: 'group',
        position: positions[group.id] ?? group.position,
        selected: selected.includes(group.id),
        style: { width: group.width, height: group.height, zIndex: -1 },
        data: { group, editable },
      })),
      ...graph.nodes.map((step) => ({
        id: step.id,
        type: 'step',
        position: positions[step.id] ?? step.position,
        selected: selected.includes(step.id),
        data: {
          step,
          definition: byType.get(step.type),
          invalid: issues?.errors.some((issue) => issue.nodeId === step.id),
          editable,
        },
      })),
      ...(graph.notes ?? []).map((note) => ({
        id: note.id,
        type: 'note',
        position: positions[note.id] ?? note.position,
        selected: selected.includes(note.id),
        style: { width: note.width, height: note.height },
        data: { note, editable },
      })),
    ],
    [byType, editable, graph, issues, positions, selected],
  )
  const edges = graph.edges.map((edge) => ({
    ...edge,
    type: 'smoothstep',
    selected: edgeIds.includes(edge.id),
  }))

  function add(type: NodeType, position?: { x: number; y: number }) {
    if (!editable || graph.nodes.length >= 500) return
    const id = crypto.randomUUID()
    let placement = position
    for (let slot = 0; !placement; slot++) {
      const candidate = { x: 40 + (slot % 2) * 300, y: 55 + Math.floor(slot / 2) * 170 }
      if (
        !graph.nodes.some(
          (node) =>
            Math.abs(node.position.x - candidate.x) < 245 &&
            Math.abs(node.position.y - candidate.y) < 135,
        )
      )
        placement = candidate
    }
    commit((current) => ({
      ...current,
      nodes: [
        ...current.nodes,
        {
          id,
          type: type.type,
          label: type.name,
          position: placement,
          enabled: true,
          config: {},
        },
      ],
    }))
    setSelected([id])
    setSettings(true)
    setRecent((items) => [type.type, ...items.filter((item) => item !== type.type)].slice(0, 6))
  }

  const remove = useCallback(() => {
    const ids = new Set(selected)
    commit((current) => ({
      ...current,
      nodes: current.nodes.filter((node) => !ids.has(node.id)),
      edges: current.edges.filter(
        (edge) => !ids.has(edge.source) && !ids.has(edge.target) && !edgeIds.includes(edge.id),
      ),
      notes: current.notes?.filter((note) => !ids.has(note.id)),
      groups: current.groups
        ?.filter((group) => !ids.has(group.id))
        .map((group) => ({ ...group, members: group.members.filter((id) => !ids.has(id)) })),
    }))
    setSelected([])
    setEdgeIds([])
  }, [commit, edgeIds, selected])

  const paste = useCallback(
    (source: ReturnType<typeof copySelection> | null) => {
      if (!source?.nodes.length || !editable) return
      const made = duplicate(source)
      commit((current) =>
        current.nodes.length + made.nodes.length > 500 ||
        current.edges.length + made.edges.length > 2000
          ? current
          : {
              ...current,
              nodes: [...current.nodes, ...made.nodes],
              edges: [...current.edges, ...made.edges],
            },
      )
      setSelected(made.nodes.map((node) => node.id))
    },
    [commit, editable],
  )

  useEffect(() => {
    function key(event: KeyboardEvent) {
      const target = event.target as HTMLElement | null
      if (target?.closest('input,textarea,select,[contenteditable],.monaco-editor,dialog')) return
      const shortcut = event.ctrlKey || event.metaKey
      const name = event.key.toLowerCase()
      if (shortcut && ['s', 'z', 'y', 'c', 'v', 'd', 'a'].includes(name)) {
        event.preventDefault()
        if (name === 's') void save(true)
        if (editable && name === 'z') {
          if (event.shiftKey) store.getState().redo()
          else store.getState().undo()
        }
        if (editable && name === 'y') store.getState().redo()
        if (name === 'a') setSelected(graph.nodes.map((node) => node.id))
        if (name === 'c') clipboard.current = copySelection(graph, new Set(selected))
        if (name === 'v') paste(clipboard.current)
        if (name === 'd') paste(copySelection(graph, new Set(selected)))
      } else if (!shortcut && name === 'delete' && editable) remove()
      else if (name === 'escape') {
        setSelected([])
        setEdgeIds([])
      } else if (name === 'f') void flow.fitView({ maxZoom: 1.1, padding: 0.18 })
      else if (name === '+') void flow.zoomIn()
      else if (name === '-') void flow.zoomOut()
    }
    window.addEventListener('keydown', key)
    return () => window.removeEventListener('keydown', key)
  }, [editable, flow, graph, paste, remove, save, selected, store])

  function connection(value: Connection, old?: string) {
    if (
      !editable ||
      (!old && graph.edges.length >= 2000) ||
      !value.sourceHandle ||
      !value.targetHandle
    )
      return
    const link = { ...value, sourceHandle: value.sourceHandle, targetHandle: value.targetHandle }
    if (!validConnection(link, old)) {
      toast.error('Choose compatible ports without creating a duplicate or cycle.')
      return
    }
    commit((current) => ({
      ...current,
      edges: [
        ...current.edges.filter((edge) => edge.id !== old),
        { ...link, id: old ?? crypto.randomUUID() },
      ],
    }))
  }
  function validConnection(link: Omit<Link, 'id'>, old?: string) {
    const source = graph.nodes.find((node) => node.id === link.source)
    const target = graph.nodes.find((node) => node.id === link.target)
    const sourceType = source && byType.get(source.type)
    const targetType = target && byType.get(target.type)
    return (
      !!source &&
      !!sourceType &&
      !!targetType &&
      ports(sourceType, source.config).includes(link.sourceHandle) &&
      targetType.inputs.includes(link.targetHandle) &&
      canConnect(graph, link, old)
    )
  }

  function move(changes: NodeChange<CanvasNode>[]) {
    const selection = changes.filter((change) => change.type === 'select')
    if (selection.length)
      setSelected((old) => {
        const next = new Set(old)
        for (const item of selection) {
          if (item.selected) next.add(item.id)
          else next.delete(item.id)
        }
        return [...next]
      })
    if (!editable) return
    const moving = changes.filter(
      (change) => change.type === 'position' && change.position && change.dragging,
    )
    if (moving.length)
      setPositions((previous) => ({
        ...previous,
        ...Object.fromEntries(
          moving.flatMap((item) =>
            item.type === 'position' && item.position ? [[item.id, item.position] as const] : [],
          ),
        ),
      }))
    const settled = changes.filter(
      (change) => change.type === 'position' && change.position && !change.dragging,
    )
    const resized = changes.filter(
      (change) => change.type === 'dimensions' && change.resizing === false && change.dimensions,
    )
    if (!settled.length && !resized.length) return
    const moved = new Map(
      settled.flatMap((item) =>
        item.type === 'position' && item.position ? [[item.id, item.position] as const] : [],
      ),
    )
    const sizes = new Map(
      resized.flatMap((item) =>
        item.type === 'dimensions' && item.dimensions ? [[item.id, item.dimensions] as const] : [],
      ),
    )
    commit((current) => {
      const offsets = new Map<string, { x: number; y: number }>()
      for (const group of current.groups ?? []) {
        const position = moved.get(group.id)
        if (position)
          for (const member of group.members)
            offsets.set(member, {
              x: position.x - group.position.x,
              y: position.y - group.position.y,
            })
      }
      return {
        ...current,
        nodes: current.nodes.map((node) => {
          const offset = offsets.get(node.id)
          return {
            ...node,
            position:
              moved.get(node.id) ??
              (offset
                ? { x: node.position.x + offset.x, y: node.position.y + offset.y }
                : node.position),
          }
        }),
        notes: current.notes?.map((item) => ({
          ...item,
          ...sizes.get(item.id),
          position: moved.get(item.id) ?? item.position,
        })),
        groups: current.groups?.map((item) => ({
          ...item,
          ...sizes.get(item.id),
          position: moved.get(item.id) ?? item.position,
        })),
      }
    })
    setPositions((previous) =>
      Object.fromEntries(Object.entries(previous).filter(([id]) => !moved.has(id))),
    )
  }

  function layout(direction: 'LR' | 'TB') {
    const network = new dagre.graphlib.Graph()
    network
      .setGraph({ rankdir: direction, nodesep: 50, ranksep: 85 })
      .setDefaultEdgeLabel(() => ({}))
    graph.nodes.forEach((node) => network.setNode(node.id, { width: 230, height: 130 }))
    graph.edges.forEach((edge) => network.setEdge(edge.source, edge.target))
    dagre.layout(network)
    commit((current) => ({
      ...current,
      nodes: current.nodes.map((node) => {
        const { x, y } = network.node(node.id)
        return { ...node, position: { x: x - 115, y: y - 65 } }
      }),
    }))
    setTimeout(() => void flow.fitView({ maxZoom: 1.1, padding: 0.18 }), 0)
  }

  function align(axis: 'x' | 'y', spread: boolean) {
    const members = graph.nodes
      .filter((node) => selected.includes(node.id))
      .sort((a, b) => a.position[axis] - b.position[axis])
    if (members.length < 2) return
    const start = members[0].position[axis]
    const interval = (members.at(-1)!.position[axis] - start) / (members.length - 1)
    const positions = new Map(
      members.map((node, index) => [node.id, start + (spread ? index * interval : 0)]),
    )
    commit((current) => ({
      ...current,
      nodes: current.nodes.map((node) =>
        positions.has(node.id)
          ? { ...node, position: { ...node.position, [axis]: positions.get(node.id)! } }
          : node,
      ),
    }))
  }

  async function importNew(definition: Graph) {
    setImporting(true)
    try {
      const imported = await accountApi<{ workflowId: string }>(
        path + '/import-new',
        json('POST', definition),
      )
      setPendingImport(undefined)
      toast.success('New private workflow imported')
      await navigate(route(workspace.id, 'workflows/' + imported.workflowId + '/editor'))
    } catch (error) {
      toast.error((error as Error).message)
    } finally {
      setImporting(false)
    }
  }

  function groupSelection() {
    const members = graph.nodes.filter((node) => selected.includes(node.id))
    if (members.length < 2) return
    const x = Math.min(...members.map((node) => node.position.x)) - 24
    const y = Math.min(...members.map((node) => node.position.y)) - 38
    const ids = members.map((node) => node.id)
    const id = crypto.randomUUID()
    commit((current) => ({
      ...current,
      groups: [
        ...(current.groups ?? []).map((group) => ({
          ...group,
          members: group.members.filter((id) => !ids.includes(id)),
        })),
        {
          id,
          label: 'Workflow group',
          color: '#7c3aed',
          position: { x, y },
          members: ids,
          width: Math.max(...members.map((node) => node.position.x)) - x + 254,
          height: Math.max(...members.map((node) => node.position.y)) - y + 155,
        },
      ],
    }))
    setSelected([id])
  }

  async function validate() {
    setShowIssues(true)
    try {
      setIssues(
        await accountApi<Validation>(
          path + (editable ? '/validate' : '/validation'),
          editable ? json('POST', graph) : {},
        ),
      )
    } catch (error) {
      setIssues({
        valid: false,
        validatedAt: new Date().toISOString(),
        errors: [
          {
            code: 'INVALID_DEFINITION',
            severity: 'ERROR',
            nodeId: null,
            field: null,
            message: (error as Error).message,
          },
        ],
      })
    }
  }

  async function inspectImport(source: File) {
    try {
      if (source.size > 2_097_152) throw new Error('The import exceeds 2 MiB.')
      const value = JSON.parse(await source.text()) as Graph
      await accountApi<Validation>(path + '/validate', json('POST', value))
      setPendingImport(value)
    } catch (error) {
      toast.error((error as Error).message)
    }
  }

  async function reload() {
    if (!window.confirm('Discard local changes and load the saved graph?')) return
    try {
      const current = await accountApi<Snapshot>(path + '/definition')
      revision.current = current.revision
      halt.current = false
      store.getState().replace(current.definition)
      if (current.definition.viewport) void flow.setViewport(current.definition.viewport)
      setSaved(current.definition)
      setSavedAt(current.savedAt)
      setStatus('Saved')
    } catch (error) {
      toast.error((error as Error).message)
    }
  }

  const types = catalogue.filter((type) =>
    (type.name + ' ' + type.description + ' ' + type.category)
      .toLowerCase()
      .includes(query.toLowerCase()),
  )
  const categories = [...new Set(types.map((type) => type.category))]
  function libraryItem(type: NodeType) {
    const starred = favourites.includes(type.type)
    return (
      <div className="wb-library-item" key={type.type}>
        <button
          disabled={!editable}
          draggable={editable}
          title={type.description}
          onDragStart={(event) =>
            event.dataTransfer.setData('application/flowforge-node', type.type)
          }
          onClick={() => add(type)}
        >
          <i style={{ background: type.color }} aria-hidden="true" />
          <span>
            {type.name}
            <small>
              {type.availability === 'MANUAL_RUNTIME'
                ? 'Manual runtime'
                : type.availability === 'ISOLATED_LUA'
                  ? 'Isolated runtime'
                  : 'Design only'}
            </small>
          </span>
        </button>
        <button
          aria-label={(starred ? 'Unfavourite ' : 'Favourite ') + type.name}
          aria-pressed={starred}
          onClick={() => {
            const items = starred
              ? favourites.filter((id) => id !== type.type)
              : [...favourites, type.type]
            setFavourites(items)
            localStorage.setItem('flowforge.builder.favourites', JSON.stringify(items))
          }}
        >
          {starred ? '★' : '☆'}
        </button>
      </div>
    )
  }

  return (
    <div ref={root} className={full ? 'wb-editor wb-full' : 'wb-editor'}>
      <header className="wb-header">
        <div>
          <RouterLink to={route(workspace.id, 'workflows/' + workflow.id)}>
            ← Workflow details
          </RouterLink>
          <small>
            {workspace.name} · {editable ? metadata.status.toLowerCase() : 'Read only'}
          </small>
          <h1>{metadata.name}</h1>
        </div>
        <div className="wb-actions">
          <span role="status">
            {status === 'Saved' && dirty ? 'Unsaved changes' : status}
            {savedAt &&
              ' · ' +
                new Date(savedAt.endsWith('Z') ? savedAt : savedAt + 'Z').toLocaleTimeString()}
          </span>
          {editable && (
            <button
              className="wb-primary"
              disabled={!dirty || status === 'Saving' || status === 'Revision conflict'}
              onClick={() => void save(true)}
            >
              Save
            </button>
          )}
          <button onClick={() => void validate()}>Validate</button>
          <button disabled={!editable || !past} onClick={() => store.getState().undo()}>
            Undo
          </button>
          <button disabled={!editable || !future} onClick={() => store.getState().redo()}>
            Redo
          </button>
          <details>
            <summary>More actions</summary>
            <div className="wb-menu">
              <button onClick={() => setDetails(true)}>Workflow settings</button>
              <button onClick={() => setHelp(true)}>Keyboard shortcuts</button>
              <button onClick={() => setFull(!full)}>
                {full ? 'Exit full screen' : 'Full screen'}
              </button>
              {editable && (
                <>
                  <button onClick={() => file.current?.click()}>Import JSON</button>
                  <button
                    onClick={() =>
                      void accountApi<Graph>(path + '/export')
                        .then((value) => download(value, metadata.name))
                        .catch((error: Error) => toast.error(error.message))
                    }
                  >
                    Export saved JSON
                  </button>
                  <button onClick={() => download(portable(graph), metadata.name + '-draft')}>
                    Export local draft
                  </button>
                </>
              )}
            </div>
          </details>
          {status === 'Revision conflict' && (
            <button onClick={() => void reload()}>Reload saved graph</button>
          )}
        </div>
      </header>
      <input
        ref={file}
        type="file"
        hidden
        accept=".json,application/json"
        onChange={(event) => {
          const source = event.target.files?.[0]
          event.target.value = ''
          if (source) void inspectImport(source)
        }}
      />
      <div className="wb-tool wb-actions">
        <button aria-pressed={library} onClick={() => setLibrary(!library)}>
          Node library
        </button>
        <button aria-pressed={settings} onClick={() => setSettings(!settings)}>
          Inspector
        </button>
        <button onClick={() => void flow.fitView({ maxZoom: 1.1, padding: 0.18 })}>Fit</button>
        <button onClick={() => void flow.setViewport({ x: 0, y: 0, zoom: 1 })}>Reset view</button>
        <label>
          <input
            type="checkbox"
            checked={snap}
            onChange={(event) => setSnap(event.target.checked)}
          />{' '}
          Grid snap
        </label>
        <select
          aria-label="Grid spacing"
          value={grid}
          onChange={(event) => setGrid(Number(event.target.value))}
        >
          {[10, 20, 40].map((v) => (
            <option key={v} value={v}>
              {v} px
            </option>
          ))}
        </select>
        {editable && (
          <>
            <button disabled={graph.nodes.length < 2} onClick={() => setConnectDialog(true)}>
              Connect nodes
            </button>
            <details>
              <summary>Align selection</summary>
              <div className="wb-menu">
                <button disabled={selected.length < 2} onClick={() => align('x', false)}>
                  Align left
                </button>
                <button disabled={selected.length < 2} onClick={() => align('y', false)}>
                  Align top
                </button>
                <button disabled={selected.length < 3} onClick={() => align('x', true)}>
                  Distribute horizontally
                </button>
                <button disabled={selected.length < 3} onClick={() => align('y', true)}>
                  Distribute vertically
                </button>
              </div>
            </details>
            <button onClick={() => layout('LR')}>Horizontal layout</button>
            <button onClick={() => layout('TB')}>Vertical layout</button>
            <button
              onClick={() => {
                const id = crypto.randomUUID()
                commit((current) => ({
                  ...current,
                  notes: [
                    ...(current.notes ?? []),
                    {
                      id,
                      position: { x: 120, y: 120 },
                      content: 'Workflow note',
                      color: '#f59e0b',
                      width: 180,
                      height: 110,
                    },
                  ],
                }))
                setSelected([id])
              }}
            >
              Add note
            </button>
            <button disabled={selected.length < 2} onClick={groupSelection}>
              Group
            </button>
            <button disabled={!step} onClick={() => paste(copySelection(graph, new Set(selected)))}>
              Duplicate
            </button>
            <button disabled={!selected.length && !edgeIds.length} onClick={remove}>
              Delete selection
            </button>
          </>
        )}
      </div>
      <div className="wb-body">
        {library && (
          <aside className="wb-library" aria-label="Node library">
            <h2>Node library</h2>
            <input
              aria-label="Search nodes"
              placeholder="Search nodes"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
            />
            {!query && favourites.length > 0 && (
              <details>
                <summary>Favourites</summary>
                {types.filter((type) => favourites.includes(type.type)).map(libraryItem)}
              </details>
            )}
            {!query && recent.length > 0 && (
              <details>
                <summary>Recently used</summary>
                {types.filter((type) => recent.includes(type.type)).map(libraryItem)}
              </details>
            )}
            {categories.map((category) => (
              <details key={category} open={query.length > 0 || category === 'Triggers'}>
                <summary>
                  {category} · {types.filter((type) => type.category === category).length}
                </summary>
                {types.filter((type) => type.category === category).map(libraryItem)}
              </details>
            ))}
            {!types.length && <p>No node types match your search.</p>}
          </aside>
        )}
        <section
          className="wb-canvas"
          aria-label="Workflow canvas"
          onDragOver={(event) => {
            if (editable) event.preventDefault()
          }}
          onDrop={(event) => {
            event.preventDefault()
            const type = byType.get(event.dataTransfer.getData('application/flowforge-node'))
            if (type) add(type, flow.screenToFlowPosition({ x: event.clientX, y: event.clientY }))
          }}
        >
          <ReactFlow
            nodes={nodes}
            edges={edges}
            nodeTypes={nodeTypes}
            onNodesChange={move}
            nodesDraggable={editable}
            nodesConnectable={editable}
            edgesReconnectable={editable}
            onConnect={connection}
            onReconnect={(edge, value) => connection(value, edge.id)}
            isValidConnection={(value) =>
              !!value.sourceHandle &&
              !!value.targetHandle &&
              validConnection(
                { ...value, sourceHandle: value.sourceHandle, targetHandle: value.targetHandle },
                'id' in value ? value.id : undefined,
              )
            }
            onEdgeClick={(_, edge) => {
              setEdgeIds([edge.id])
              setSelected([])
              setSettings(true)
            }}
            onPaneContextMenu={(event) => {
              event.preventDefault()
              setContext({ x: event.clientX, y: event.clientY, kind: 'canvas' })
            }}
            onNodeContextMenu={(event, node) => {
              event.preventDefault()
              setSelected([node.id])
              setEdgeIds([])
              setContext({ x: event.clientX, y: event.clientY, kind: 'object' })
            }}
            onEdgeContextMenu={(event, edge) => {
              event.preventDefault()
              setSelected([])
              setEdgeIds([edge.id])
              setContext({ x: event.clientX, y: event.clientY, kind: 'object' })
            }}
            onPaneClick={() => {
              setSelected([])
              setEdgeIds([])
            }}
            onNodeClick={(_, node) => {
              setSettings(true)
              if (!selected.includes(node.id)) setSelected([node.id])
              setEdgeIds([])
            }}
            onMoveEnd={(event, view) => {
              if (editable && event) store.getState().viewport(view)
            }}
            selectionOnDrag
            panOnDrag={[1, 2]}
            deleteKeyCode={null}
            snapToGrid={snap}
            snapGrid={[grid, grid]}
            defaultViewport={graph.viewport}
            fitView={!graph.viewport}
            fitViewOptions={{ maxZoom: 1.1, padding: 0.18 }}
            proOptions={{ hideAttribution: true }}
            colorMode={dark ? 'dark' : 'light'}
          >
            <Background gap={grid} />
            <Controls showInteractive={false} />
            <MiniMap
              nodeColor={(node) => (node.data as CanvasNode['data']).definition?.color ?? '#64748b'}
              pannable
              zoomable
            />
          </ReactFlow>
          {!graph.nodes.length && (
            <div className="wb-empty">
              <h2>Start building your workflow</h2>
              <p>Choose a node from the library to begin.</p>
              {editable && (
                <button
                  onClick={() => {
                    const trigger = byType.get('MANUAL_TRIGGER')
                    if (trigger) add(trigger)
                  }}
                >
                  Add first node
                </button>
              )}
            </div>
          )}
        </section>
        {settings && (
          <aside className="wb-settings" aria-label="Node settings">
            {step && stepType ? (
              <Inspector
                key={step.id + (issue?.field ?? '')}
                graph={graph}
                step={step}
                type={stepType}
                editable={editable}
                issue={issue?.nodeId === step.id ? issue : undefined}
                update={(change) =>
                  commit((current) => {
                    const changed = { ...step, ...change }
                    const nextPorts = ports(stepType, changed.config)
                    return {
                      ...current,
                      nodes: current.nodes.map((node) => (node.id === step.id ? changed : node)),
                      edges: current.edges.filter(
                        (edge) => edge.source !== step.id || nextPorts.includes(edge.sourceHandle),
                      ),
                    }
                  })
                }
              />
            ) : selectedEdge ? (
              <label>
                Connection label
                <input
                  value={selectedEdge.label ?? ''}
                  maxLength={150}
                  readOnly={!editable}
                  onChange={(event) => {
                    const label = event.target.value
                    commit((current) => ({
                      ...current,
                      edges: current.edges.map((edge) =>
                        edge.id === selectedEdge.id ? { ...edge, label } : edge,
                      ),
                    }))
                  }}
                />
              </label>
            ) : note ? (
              <>
                <h2>Sticky note</h2>
                <label>
                  Content
                  <textarea
                    value={note.content}
                    maxLength={10000}
                    readOnly={!editable}
                    onChange={(event) => {
                      const content = event.target.value
                      commit((current) => ({
                        ...current,
                        notes: current.notes?.map((item) =>
                          item.id === note.id ? { ...item, content } : item,
                        ),
                      }))
                    }}
                  />
                </label>
                <label>
                  Colour
                  <input
                    type="color"
                    disabled={!editable}
                    value={note.color}
                    onChange={(event) => {
                      const color = event.target.value
                      commit((current) => ({
                        ...current,
                        notes: current.notes?.map((item) =>
                          item.id === note.id ? { ...item, color } : item,
                        ),
                      }))
                    }}
                  />
                </label>
              </>
            ) : group ? (
              <>
                <h2>Workflow group</h2>
                <label>
                  Group name
                  <input
                    value={group.label}
                    maxLength={150}
                    readOnly={!editable}
                    onChange={(event) => {
                      const label = event.target.value
                      commit((current) => ({
                        ...current,
                        groups: current.groups?.map((item) =>
                          item.id === group.id ? { ...item, label } : item,
                        ),
                      }))
                    }}
                  />
                </label>
                <label>
                  Colour
                  <input
                    type="color"
                    disabled={!editable}
                    value={group.color}
                    onChange={(event) => {
                      const color = event.target.value
                      commit((current) => ({
                        ...current,
                        groups: current.groups?.map((item) =>
                          item.id === group.id ? { ...item, color } : item,
                        ),
                      }))
                    }}
                  />
                </label>
                {editable && (
                  <button
                    onClick={() =>
                      commit((current) => ({
                        ...current,
                        groups: current.groups?.filter((item) => item.id !== group.id),
                      }))
                    }
                  >
                    Ungroup
                  </button>
                )}
              </>
            ) : (
              <p>Select a node to configure its settings.</p>
            )}
          </aside>
        )}
      </div>
      {showIssues && (
        <section className="wb-validation" aria-label="Validation results">
          <div className="wb-actions">
            <h2>Validation {issues ? '· ' + issues.errors.length + ' errors' : ''}</h2>
            <button onClick={() => setShowIssues(false)}>Hide results</button>
          </div>
          {issues?.valid && <p>Design validation passed.</p>}
          {issues?.errors.map((item, index) => (
            <button
              key={index}
              onClick={() => {
                setIssue(item)
                if (item.nodeId) {
                  setSelected([item.nodeId])
                  setSettings(true)
                  void flow.fitView({ nodes: [{ id: item.nodeId }], duration: 160, maxZoom: 1.3 })
                }
              }}
            >
              {item.message}
            </button>
          ))}
        </section>
      )}
      <footer className="wb-footer">
        {graph.nodes.length} nodes · {graph.edges.length} connections{' '}
        <span>Run saved drafts from workflow details</span>
      </footer>
      {help && (
        <Dialog title="Keyboard shortcuts" close={() => setHelp(false)}>
          <p>
            Ctrl or Command + S saves. Z undoes. Shift+Z or Y redoes. C copies, V pastes, D
            duplicates and A selects all.
          </p>
          <p>Delete removes the selection, Escape clears it, F fits the graph, and + / − zoom.</p>
        </Dialog>
      )}
      {details && (
        <Dialog title="Workflow settings" close={() => setDetails(false)}>
          <form
            className="ff-form"
            onSubmit={(event) => {
              event.preventDefault()
              if (!editable || dirty || inFlight.current) return
              const fields = new FormData(event.currentTarget)
              void accountApi<Workflow>(
                path,
                json('PATCH', {
                  name: fields.get('name'),
                  description: fields.get('description'),
                  visibility: metadata.visibility,
                  category: metadata.category,
                  folderId: metadata.folderId,
                  version: revision.current,
                }),
              )
                .then((value) => {
                  revision.current = value.version
                  setMetadata(value)
                  setDetails(false)
                })
                .catch((error: Error) => toast.error(error.message))
            }}
          >
            <label>
              Name
              <input
                name="name"
                defaultValue={metadata.name}
                maxLength={120}
                required
                readOnly={!editable}
              />
            </label>
            <label>
              Description
              <textarea
                name="description"
                defaultValue={metadata.description}
                maxLength={2000}
                readOnly={!editable}
              />
            </label>
            {editable && <button disabled={dirty || status === 'Saving'}>Save settings</button>}
          </form>
        </Dialog>
      )}
      {context && (
        <div
          className="wb-context wb-actions"
          role="region"
          aria-label="Canvas actions"
          style={{
            left: Math.min(context.x, window.innerWidth - 235),
            top: Math.min(context.y, window.innerHeight - 110),
          }}
        >
          {context.kind === 'canvas' && (
            <button
              onClick={() => {
                void flow.fitView({ maxZoom: 1.1, padding: 0.18 })
                setContext(undefined)
              }}
            >
              Fit canvas
            </button>
          )}
          {context.kind === 'object' && editable && (
            <button
              onClick={() => {
                remove()
                setContext(undefined)
              }}
            >
              Delete selection
            </button>
          )}
          {context.kind === 'object' && (
            <button
              onClick={() => {
                setSettings(true)
                setContext(undefined)
              }}
            >
              Open inspector
            </button>
          )}
          <button onClick={() => setContext(undefined)}>Close</button>
        </div>
      )}
      {connectDialog && (
        <Dialog title="Connect nodes" close={() => setConnectDialog(false)}>
          <form
            className="ff-form"
            onSubmit={(event) => {
              event.preventDefault()
              const values = new FormData(event.currentTarget)
              const [source, sourceHandle] = String(values.get('source')).split(':')
              const [target, targetHandle] = String(values.get('target')).split(':')
              const link = { source, target, sourceHandle, targetHandle }
              if (!validConnection(link)) {
                toast.error('These ports cannot be connected.')
                return
              }
              connection(link)
              setConnectDialog(false)
            }}
          >
            <label>
              Output port
              <select name="source" required>
                <option value="">Choose an output</option>
                {graph.nodes.flatMap((node) => {
                  const type = byType.get(node.type)
                  return type
                    ? ports(type, node.config).map((port) => (
                        <option value={node.id + ':' + port} key={node.id + ':' + port}>
                          {node.label} · {port}
                        </option>
                      ))
                    : []
                })}
              </select>
            </label>
            <label>
              Input port
              <select name="target" required>
                <option value="">Choose an input</option>
                {graph.nodes.flatMap(
                  (node) =>
                    byType.get(node.type)?.inputs.map((port) => (
                      <option value={node.id + ':' + port} key={node.id + ':' + port}>
                        {node.label} · {port}
                      </option>
                    )) ?? [],
                )}
              </select>
            </label>
            <button>Create connection</button>
          </form>
        </Dialog>
      )}
      {pendingImport && (
        <Dialog title="Import workflow definition" close={() => setPendingImport(undefined)}>
          <p>
            {pendingImport.nodes.length} nodes and {pendingImport.edges.length} connections · Schema{' '}
            {pendingImport.schemaVersion}.
          </p>
          <button
            disabled={status === 'Saving' || status === 'Revision conflict'}
            onClick={() => {
              void save(true, pendingImport)
              setPendingImport(undefined)
            }}
          >
            Replace this draft
          </button>
          <button disabled={importing} onClick={() => void importNew(pendingImport)}>
            Import as new private workflow
          </button>
        </Dialog>
      )}
      {blocker.state === 'blocked' && (
        <Dialog title="Unsaved workflow changes" close={() => blocker.reset()}>
          <p>Save the graph or export the local draft before leaving.</p>
          <button onClick={() => download(portable(graph), metadata.name + '-draft')}>
            Export local draft
          </button>
          <button onClick={() => blocker.proceed()}>Leave anyway</button>
        </Dialog>
      )}
    </div>
  )
}
