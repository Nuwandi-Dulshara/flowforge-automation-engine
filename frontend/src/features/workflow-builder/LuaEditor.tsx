import { Editor, loader } from '@monaco-editor/react'
import * as monaco from 'monaco-editor'
import EditorWorker from 'monaco-editor/editor/editor.worker.js?worker'
import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { useParams } from 'react-router-dom'
import { accountApi, json } from '../profile/accountApi'
import { spacePath } from '../platform/platform'
import { useBuilderDark } from './builderTheme'
import LuaLibrary from './LuaLibrary'

globalThis.MonacoEnvironment = { getWorker: () => new EditorWorker() }
loader.config({ monaco })

export default function LuaEditor({
  value,
  change,
  editable,
}: {
  value: string
  change: (value: string) => void
  editable: boolean
}) {
  const [fontSize, setFontSize] = useState(14)
  const [expanded, setExpanded] = useState(false)
  const [testing, setTesting] = useState(false)
  const [libraryOpen, setLibraryOpen] = useState(false)
  const [input, setInput] = useState('{}')
  const { workspaceId = '' } = useParams()
  const dark = useBuilderDark()
  const script = useMutation({
    mutationFn: (action: 'test' | 'validate') => {
      let sample: unknown
      if (action === 'test') {
        try {
          sample = JSON.parse(input)
        } catch {
          throw new Error('Enter valid input JSON.')
        }
      }
      return accountApi<{ status: string; output?: unknown }>(
        spacePath(workspaceId) + '/scripts/' + action,
        json('POST', { source: value, input: sample }),
      )
    },
  })
  return (
    <div className={expanded ? 'wb-code expanded' : 'wb-code'}>
      <div className="wb-actions">
        <button onClick={() => setExpanded(!expanded)}>
          {expanded ? 'Exit code view' : 'Expand code'}
        </button>
        <button onClick={() => void navigator.clipboard.writeText(value)}>Copy code</button>
        {editable && (
          <button
            onClick={() => {
              if (window.confirm('Clear the Lua source?')) change('')
            }}
          >
            Reset code
          </button>
        )}
        <label>
          Font size{' '}
          <input
            type="number"
            min={10}
            max={24}
            value={fontSize}
            onChange={(event) =>
              setFontSize(Math.min(24, Math.max(10, Number(event.target.value))))
            }
          />
        </label>
      </div>
      <Editor
        language="lua"
        theme={dark ? 'vs-dark' : 'light'}
        height={expanded ? '80vh' : '230px'}
        value={value}
        onChange={(text) => {
          if (new TextEncoder().encode(text ?? '').length <= 65536) change(text ?? '')
        }}
        options={{
          readOnly: !editable,
          fontSize,
          minimap: { enabled: false },
          automaticLayout: true,
          ariaLabel: 'Lua source code',
        }}
      />
      <small>{new TextEncoder().encode(value).length.toLocaleString()} / 65,536 bytes</small>
      {editable && workspaceId && (
        <div>
          <div className="wb-actions">
            <button
              disabled={script.isPending || !value.trim()}
              onClick={() => script.mutate('validate')}
            >
              Validate Lua syntax
            </button>
            <button aria-expanded={testing} onClick={() => setTesting(!testing)}>
              Test Lua script
            </button>
            <button aria-expanded={libraryOpen} onClick={() => setLibraryOpen(!libraryOpen)}>
              Workspace scripts
            </button>
          </div>
          {testing && (
            <div>
              <label>
                Lua test input JSON
                <textarea
                  value={input}
                  onChange={(event) => setInput(event.target.value)}
                  rows={4}
                />
              </label>
              <button
                disabled={script.isPending || !value.trim()}
                onClick={() => script.mutate('test')}
              >
                Run in isolated worker
              </button>
            </div>
          )}
          {script.error && <p role="alert">{script.error.message}</p>}
          {script.data?.status === 'VALID' && <p role="status">Lua syntax is valid.</p>}
          {script.data?.status === 'SUCCESS' && (
            <pre aria-label="Lua test output">{JSON.stringify(script.data.output, null, 2)}</pre>
          )}
          {libraryOpen && <LuaLibrary workspace={workspaceId} source={value} onLoad={change} />}
        </div>
      )}
    </div>
  )
}
