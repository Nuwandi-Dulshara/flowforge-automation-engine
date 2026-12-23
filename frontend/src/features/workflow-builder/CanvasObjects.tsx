import { memo, useEffect } from 'react'
import {
  Handle,
  NodeResizer,
  Position,
  useUpdateNodeInternals,
  type NodeProps,
} from '@xyflow/react'
import { GitBranch, StickyNote, Zap } from 'lucide-react'
import { ports, type CanvasNode } from './graph'
import type { CSSProperties } from 'react'

const StepNode = memo(function StepNode({ id, data, selected }: NodeProps<CanvasNode>) {
  const { step, definition } = data
  const update = useUpdateNodeInternals()
  const signature = step && definition ? ports(definition, step.config).join(',') : ''
  useEffect(() => {
    update(id)
  }, [id, signature, update])
  if (!step || !definition) return null
  const outputs = ports(definition, step.config)
  const Icon = definition.category === 'Triggers' ? Zap : GitBranch
  return (
    <article
      className={
        'wb-node' +
        (selected ? ' selected' : '') +
        (data.invalid ? ' invalid' : '') +
        (!step.enabled ? ' muted' : '')
      }
      style={{ '--node-color': definition.color } as CSSProperties}
      aria-label={step.label}
    >
      {definition.inputs.map((port) => (
        <Handle key={port} type="target" id={port} position={Position.Left} />
      ))}
      <header>
        <Icon size={16} aria-hidden="true" />
        <span>{definition.category}</span>
      </header>
      <strong>{step.label}</strong>
      <small>
        {!step.enabled ? 'Disabled' : data.invalid ? 'Needs attention' : definition.name}
      </small>
      {!!outputs.length && (
        <footer>
          {outputs.map((port, index) => (
            <span key={port}>
              {port}
              <Handle
                type="source"
                id={port}
                position={Position.Right}
                style={{ top: ((index + 1) * 100) / (outputs.length + 1) + '%' }}
                title={port}
              />
            </span>
          ))}
        </footer>
      )}
    </article>
  )
})

const NoteNode = memo(function NoteNode({ data, selected }: NodeProps<CanvasNode>) {
  return (
    <div className="wb-note" style={{ '--object-color': data.note?.color } as CSSProperties}>
      <NodeResizer isVisible={selected && data.editable} minWidth={120} minHeight={80} />
      <StickyNote size={15} aria-hidden="true" />
      {data.note?.content}
    </div>
  )
})

const GroupNode = memo(function GroupNode({ data, selected }: NodeProps<CanvasNode>) {
  return (
    <div className="wb-group" style={{ '--object-color': data.group?.color } as CSSProperties}>
      <NodeResizer isVisible={selected && data.editable} minWidth={180} minHeight={100} />
      {data.group?.label}
    </div>
  )
})

export const nodeTypes = { step: StepNode, note: NoteNode, group: GroupNode }
