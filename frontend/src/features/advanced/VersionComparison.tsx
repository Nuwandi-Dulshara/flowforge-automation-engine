import { useState } from 'react'
import { Background, Controls, ReactFlow } from '@xyflow/react'
import '@xyflow/react/dist/style.css'

type Changes = Record<'added' | 'removed' | 'modified', string[]>
export type Graph = {
  nodes: { id: string; label: string; position: { x: number; y: number } }[]
  edges: { id: string; source: string; target: string }[]
}

export type Comparison = {
  nodes: Changes
  edges: Changes
  beforeGraph: Graph
  afterGraph: Graph
}

const formats = {
  added: { label: 'Added', color: '#10B981' },
  removed: { label: 'Removed', color: '#EF4444' },
  modified: { label: 'Modified', color: '#F59E0B' },
  unchanged: { label: 'Unchanged', color: '#64748B' },
} as const

function statuses(changes: Changes) {
  return new Map<string, keyof typeof formats>([
    ...changes.added.map((id) => [id, 'added'] as const),
    ...changes.removed.map((id) => [id, 'removed'] as const),
    ...changes.modified.map((id) => [id, 'modified'] as const),
  ])
}

export function WorkflowDiagram({
  graph,
  label,
  comparison,
}: {
  graph: Graph
  label: string
  comparison?: Comparison
}) {
  const nodeStatuses = comparison && statuses(comparison.nodes)
  const edgeStatuses = comparison && statuses(comparison.edges)
  const nodes = graph.nodes.map((node) => {
    const format = formats[nodeStatuses?.get(node.id) ?? 'unchanged']
    return {
      id: node.id,
      position: node.position,
      data: { label: comparison ? node.label + ' · ' + format.label : node.label },
      style: {
        border: '2px solid ' + format.color,
        background: 'var(--card)',
        color: 'var(--foreground)',
      },
    }
  })
  const edges = graph.edges.map((edge) => {
    const status = edgeStatuses?.get(edge.id) ?? 'unchanged'
    const format = formats[status]
    return {
      ...edge,
      label: status === 'unchanged' ? undefined : format.label,
      style: { stroke: format.color, strokeWidth: 2 },
    }
  })

  return (
    <div style={{ height: 360, width: '100%' }} aria-label={label}>
      <ReactFlow
        nodes={nodes}
        edges={edges}
        nodesDraggable={false}
        nodesConnectable={false}
        elementsSelectable={false}
        fitView
      >
        <Background />
        <Controls showInteractive={false} />
      </ReactFlow>
    </div>
  )
}

export function VersionComparison({ comparison }: { comparison: Comparison }) {
  const [view, setView] = useState<'before' | 'after' | 'summary'>('after')
  return (
    <section className="ff-card">
      <h2>Version comparison</h2>
      <div role="group" aria-label="Comparison view">
        <button
          type="button"
          className="button outline"
          aria-pressed={view === 'before'}
          onClick={() => setView('before')}
        >
          Earlier graph
        </button>{' '}
        <button
          type="button"
          className="button outline"
          aria-pressed={view === 'after'}
          onClick={() => setView('after')}
        >
          Later graph
        </button>{' '}
        <button
          type="button"
          className="button outline"
          aria-pressed={view === 'summary'}
          onClick={() => setView('summary')}
        >
          Change summary
        </button>
      </div>
      {view === 'summary' ? (
        (['nodes', 'edges'] as const).map((kind) => (
          <section key={kind}>
            <h3>{kind === 'nodes' ? 'Nodes' : 'Connections'}</h3>
            {Object.entries(comparison[kind]).map(([status, ids]) => (
              <p key={status}>
                {status} ({ids.length}) {ids.join(', ')}
              </p>
            ))}
          </section>
        ))
      ) : (
        <WorkflowDiagram
          key={view}
          graph={view === 'before' ? comparison.beforeGraph : comparison.afterGraph}
          label={view === 'before' ? 'Earlier workflow graph' : 'Later workflow graph'}
          comparison={comparison}
        />
      )}
    </section>
  )
}
