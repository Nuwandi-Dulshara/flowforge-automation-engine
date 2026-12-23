import type { Edge, Node, Viewport } from '@xyflow/react'
import { createStore } from 'zustand/vanilla'

export type Field = { key: string; kind: string; required: boolean }
export type NodeType = {
  type: string
  name: string
  description: string
  category: string
  color: string
  inputs: string[]
  outputs: string[]
  fields: Field[]
  availability?: string
}
export type Step = {
  id: string
  type: string
  label: string
  position: { x: number; y: number }
  enabled: boolean
  config: Record<string, unknown>
  description?: string
  notes?: string
}
export type Link = {
  id: string
  source: string
  target: string
  sourceHandle: string
  targetHandle: string
  label?: string
}
export type Note = {
  id: string
  position: Step['position']
  content: string
  color: string
  width: number
  height: number
}
export type Group = {
  id: string
  position: Step['position']
  label: string
  color: string
  width: number
  height: number
  members: string[]
}
export type Graph = {
  schemaVersion: 1
  nodes: Step[]
  edges: Link[]
  notes?: Note[]
  groups?: Group[]
  viewport?: Viewport
}
export type Snapshot = {
  definition: Graph
  revision: number
  editable: boolean
  savedAt: string | null
}
export type Issue = {
  code: string
  severity: string
  nodeId: string | null
  field: string | null
  message: string
}
export type Validation = { valid: boolean; errors: Issue[]; validatedAt: string }
export type CanvasNode = Node<{
  step?: Step
  definition?: NodeType
  note?: Note
  group?: Group
  invalid?: boolean
  editable: boolean
}>
export type CanvasEdge = Edge

interface Editor {
  graph: Graph
  past: Graph[]
  future: Graph[]
  commit: (change: (graph: Graph) => Graph) => void
  viewport: (viewport: Viewport) => void
  replace: (graph: Graph) => void
  undo: () => void
  redo: () => void
}

export const editorStore = (graph: Graph) =>
  createStore<Editor>((set) => ({
    graph,
    past: [],
    future: [],
    commit: (change) =>
      set((state) => {
        const graph = change(state.graph)
        if (graph === state.graph) return state
        return { graph, past: [...state.past.slice(-49), state.graph], future: [] }
      }),
    viewport: (viewport) =>
      set((state) => ({
        graph: { ...state.graph, viewport },
      })),
    replace: (graph) => set({ graph, past: [], future: [] }),
    undo: () =>
      set((state) =>
        state.past.length
          ? {
              graph: state.past.at(-1)!,
              past: state.past.slice(0, -1),
              future: [state.graph, ...state.future],
            }
          : state,
      ),
    redo: () =>
      set((state) =>
        state.future.length
          ? {
              graph: state.future[0],
              future: state.future.slice(1),
              past: [...state.past, state.graph],
            }
          : state,
      ),
  }))

export function ports(type: NodeType, config: Step['config']) {
  const cases = type.type === 'SWITCH' && Array.isArray(config.cases) ? config.cases : []
  return [...type.outputs, ...cases.map((_, index) => 'case-' + index)]
}

export function canConnect(graph: Graph, link: Omit<Link, 'id'>, excluded?: string) {
  const edges = graph.edges.filter((edge) => edge.id !== excluded)
  if (
    link.source === link.target ||
    edges.some(
      (edge) =>
        edge.source === link.source &&
        edge.target === link.target &&
        edge.sourceHandle === link.sourceHandle &&
        edge.targetHandle === link.targetHandle,
    )
  )
    return false
  const outgoing = new Map<string, string[]>()
  for (const edge of edges)
    outgoing.set(edge.source, [...(outgoing.get(edge.source) ?? []), edge.target])
  const pending = [link.target]
  const visited = new Set<string>()
  while (pending.length) {
    const id = pending.pop()!
    if (id === link.source) return false
    if (!visited.has(id)) {
      visited.add(id)
      pending.push(...(outgoing.get(id) ?? []))
    }
  }
  return true
}

export function copySelection(graph: Graph, selected: Set<string>) {
  return {
    nodes: graph.nodes.filter((node) => selected.has(node.id)),
    edges: graph.edges.filter((edge) => selected.has(edge.source) && selected.has(edge.target)),
  }
}

export function duplicate(selection: ReturnType<typeof copySelection>) {
  const ids = new Map(selection.nodes.map((node) => [node.id, crypto.randomUUID()]))
  return {
    nodes: selection.nodes.map((node) => ({
      ...node,
      id: ids.get(node.id)!,
      position: { x: node.position.x + 48, y: node.position.y + 48 },
    })),
    edges: selection.edges.map((edge) => ({
      ...edge,
      id: crypto.randomUUID(),
      source: ids.get(edge.source)!,
      target: ids.get(edge.target)!,
    })),
  }
}

export function portable(graph: Graph): Graph {
  return {
    ...graph,
    nodes: graph.nodes.map((node) => ({
      ...node,
      config: Object.fromEntries(
        Object.entries(node.config).filter(
          ([key]) =>
            !['credentialRef', 'connectionRef', 'workflowId', 'headers', 'query', 'body'].includes(
              key,
            ),
        ),
      ),
    })),
  }
}

export function download(graph: Graph, name: string) {
  const url = URL.createObjectURL(
    new Blob([JSON.stringify(graph, null, 2)], { type: 'application/json' }),
  )
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = (name.replace(/[^a-z0-9_-]+/gi, '-') || 'workflow') + '.flowforge.json'
  anchor.click()
  setTimeout(() => URL.revokeObjectURL(url), 0)
}
