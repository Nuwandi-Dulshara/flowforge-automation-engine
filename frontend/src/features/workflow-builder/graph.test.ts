import { describe, expect, it } from 'vitest'
import { canConnect, copySelection, duplicate, editorStore, portable, type Graph } from './graph'

const graph: Graph = {
  schemaVersion: 1,
  nodes: [
    {
      id: 'a',
      type: 'MANUAL_TRIGGER',
      label: 'Start',
      position: { x: 0, y: 0 },
      enabled: true,
      config: {},
    },
    {
      id: 'b',
      type: 'HTTP_REQUEST',
      label: 'Request',
      position: { x: 20, y: 0 },
      enabled: true,
      config: { credentialRef: 'private' },
    },
  ],
  edges: [{ id: 'edge', source: 'a', target: 'b', sourceHandle: 'output', targetHandle: 'input' }],
}

describe('workflow builder graph operations', () => {
  it('rejects duplicate connections and cycles', () => {
    expect(canConnect(graph, graph.edges[0])).toBe(false)
    expect(
      canConnect(graph, {
        source: 'b',
        target: 'a',
        sourceHandle: 'output',
        targetHandle: 'input',
      }),
    ).toBe(false)
  })
  it('remaps both ends when duplicating a selection', () => {
    const copy = duplicate(copySelection(graph, new Set(['a', 'b'])))
    expect(copy.nodes.map((node) => node.id)).not.toContain('a')
    expect(copy.edges[0].source).toBe(copy.nodes[0].id)
    expect(copy.edges[0].target).toBe(copy.nodes[1].id)
  })
  it('undoes and redoes a graph change and strips credential references', () => {
    const store = editorStore(graph)
    store.getState().commit((value) => ({ ...value, edges: [] }))
    store.getState().undo()
    expect(store.getState().graph.edges).toHaveLength(1)
    store.getState().redo()
    expect(store.getState().graph.edges).toHaveLength(0)
    expect(portable(graph).nodes[1].config).not.toHaveProperty('credentialRef')
  })
})
