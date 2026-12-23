import { Background, Controls, ReactFlow } from '@xyflow/react'
import '@xyflow/react/dist/style.css'
import { useQuery } from '@tanstack/react-query'
import { accountApi } from '../profile/accountApi'

interface Snapshot {
  nodes: {
    id: string
    label: string
    position: { x: number; y: number }
  }[]
  edges: { id: string; source: string; target: string }[]
}

export default function ExecutionGraph({
  path,
  user,
  steps,
}: {
  path: string
  user: string | undefined
  steps: { nodeId: string; status: string }[]
}) {
  const snapshot = useQuery({
    queryKey: ['execution-snapshot', user, path],
    queryFn: () => accountApi<Snapshot>(path),
  })
  if (snapshot.isPending) return <p>Loading execution graph…</p>
  if (snapshot.error) return <p role="alert">{snapshot.error.message}</p>
  const statuses = new Map(steps.map((step) => [step.nodeId, step.status]))
  const nodes = snapshot.data.nodes.map((node) => ({
    id: node.id,
    position: node.position,
    data: { label: node.label + ' · ' + (statuses.get(node.id) ?? 'Pending') },
    style: { background: 'var(--card)', color: 'var(--foreground)', borderColor: 'var(--border)' },
  }))
  return (
    <div style={{ height: 340, width: '100%' }} aria-label="Read-only execution graph">
      <ReactFlow
        nodes={nodes}
        edges={snapshot.data.edges}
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
