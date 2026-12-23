import { lazy, Suspense, useEffect, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useSearchParams } from 'react-router-dom'
import { useSession } from '../../stores/session'
import { accountApi } from '../profile/accountApi'
import { watchExecution } from './executionStream'
import { formatDate, route, spacePath, type Space } from './platform'

const ExecutionGraph = lazy(() => import('./ExecutionGraph'))

interface Run {
  id: string
  workflowId: string
  status: string
  revision: number
  createdAt: string
  errorMessage: string | null
}

interface Step {
  stepIndex: number
  nodeId: string
  name: string
  status: string
}

export function WorkflowRuns({
  space,
  workflowId,
  deleted,
}: {
  space: Space
  workflowId: string
  deleted: boolean
}) {
  const user = useSession((state) => state.session?.user.id)
  const token = useSession((state) => state.session?.accessToken)
  const [input, setInput] = useState('{}')
  const [inputError, setInputError] = useState('')
  const [params] = useSearchParams()
  const [selected, setSelected] = useState(params.get('run') ?? '')
  const [showGraph, setShowGraph] = useState(false)
  const [logPage, setLogPage] = useState<number | null>(null)
  const [preview, setPreview] = useState<{
    run: string
    field: 'input' | 'output'
    step?: number
  }>()
  const [page, setPage] = useState(0)
  const client = useQueryClient()
  const root = spacePath(space.id)
  const prefix = ['workflow-executions', user, space.id, workflowId]
  const canRun = !!space.role && space.role !== 'VIEWER' && !space.archivedAt && !deleted
  const canInspect = space.role === 'ADMIN' || space.role === 'DEVELOPER'
  const history = useQuery({
    queryKey: [...prefix, 'history', page],
    queryFn: () =>
      accountApi<Run[]>(
        root +
          '/executions?' +
          new URLSearchParams({
            workflowId,
            page: String(page),
          }),
      ),
    refetchInterval: (query) =>
      query.state.data?.some((run) =>
        [
          'QUEUED',
          'RUNNING',
          'PAUSE_REQUESTED',
          'CANCEL_REQUESTED',
          'WAITING_CHILD',
          'WAITING_PARALLEL',
          'RETRY_WAITING',
        ].includes(run.status),
      )
        ? 1500
        : false,
  })
  const row = history.data?.find((item) => item.id === selected)
  const olderRun = useQuery({
    queryKey: [...prefix, 'detail', selected],
    queryFn: () => accountApi<Run>(root + '/executions/' + selected),
    enabled: !!selected && !row,
  })
  const run = row ?? olderRun.data
  const steps = useQuery({
    queryKey: [...prefix, 'nodes', selected, run?.status],
    queryFn: () => accountApi<Step[]>(root + '/executions/' + selected + '/nodes'),
    enabled: !!run,
    refetchInterval: run?.status === 'RUNNING' ? 1500 : false,
  })
  const children = useQuery({
    queryKey: [...prefix, 'children', selected, run?.status],
    queryFn: () => accountApi<Run[]>(root + '/executions/' + selected + '/children'),
    enabled: !!run,
  })
  const attempts = useQuery({
    queryKey: [...prefix, 'attempts', selected, run?.status],
    queryFn: () =>
      accountApi<
        { stepIndex: number; attempt: number; status: string; errorCode: string | null }[]
      >(root + '/executions/' + selected + '/attempts'),
    enabled: !!run,
  })
  const logs = useQuery({
    queryKey: [...prefix, 'logs', selected, logPage, run?.status],
    queryFn: () =>
      accountApi<{ stepIndex: number; nodeName: string; message: string; truncated: boolean }[]>(
        root + '/executions/' + selected + '/logs?page=' + (logPage ?? 0),
      ),
    enabled: canInspect && !!run && logPage !== null,
    gcTime: 0,
  })
  const exportRun = useMutation({
    mutationFn: async (format: 'csv' | 'json') => {
      const blob =
        format === 'csv'
          ? await accountApi<Blob>(
              root +
                '/executions/export?' +
                new URLSearchParams({ workflowId, page: String(page) }),
            )
          : new Blob(
              [
                JSON.stringify(
                  await accountApi(root + '/executions/' + selected + '/export'),
                  null,
                  2,
                ),
              ],
              { type: 'application/json' },
            )
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = 'flowforge-execution.' + format
      link.click()
      setTimeout(() => URL.revokeObjectURL(url), 1000)
    },
  })
  const activePreview = preview?.run === run?.id ? preview : undefined
  const payload = useQuery({
    queryKey: [...prefix, 'preview', activePreview],
    queryFn: ({ signal }) => {
      if (!activePreview) throw new Error('Choose a payload to inspect.')
      const params = new URLSearchParams({ field: activePreview.field })
      if (activePreview.step !== undefined) params.set('step', String(activePreview.step))
      return accountApi<{ value: unknown; truncated: boolean }>(
        root + '/executions/' + activePreview.run + '/preview?' + params,
        { signal },
      )
    },
    enabled: canInspect && !!activePreview,
    gcTime: 0,
  })
  const streamId =
    run && !['SUCCESS', 'FAILED', 'CANCELLED', 'TIMED_OUT'].includes(run.status) ? run.id : ''
  useEffect(() => {
    if (!token || !streamId) return
    const controller = new AbortController()
    void watchExecution(
      root + '/executions/' + streamId + '/events',
      token,
      controller.signal,
      () => {
        void client.invalidateQueries({
          queryKey: ['workflow-executions', user, space.id, workflowId],
        })
      },
    ).catch(() => {
      // The run list polls independently of the event connection.
    })
    return () => controller.abort()
  }, [client, root, space.id, streamId, token, user, workflowId])
  const execute = useMutation({
    mutationFn: (request: { input: unknown; key: string }) =>
      accountApi<Run>(root + '/workflows/' + workflowId + '/execute', {
        method: 'POST',
        headers: { 'Idempotency-Key': request.key },
        body: JSON.stringify({ input: request.input }),
      }),
    onSuccess: (result) => {
      setSelected(result.id)
      setPage(0)
      return client.invalidateQueries({ queryKey: [...prefix, 'history'] })
    },
  })
  const control = useMutation({
    mutationFn: ({ id, action }: { id: string; action: 'pause' | 'resume' | 'cancel' | 'retry' }) =>
      accountApi<Run>(root + '/executions/' + id + '/' + action, { method: 'POST' }),
    onSuccess: (result, { action }) => {
      if (action === 'retry') {
        setSelected(result.id)
        setPage(0)
      }
    },
    onSettled: () => client.invalidateQueries({ queryKey: [...prefix, 'history'] }),
  })

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setInputError('')
    let value: unknown
    try {
      value = JSON.parse(input)
    } catch {
      setInputError('Enter valid JSON.')
      return
    }
    const previous = execute.variables
    const key =
      execute.isError && previous && JSON.stringify(previous.input) === JSON.stringify(value)
        ? previous.key
        : crypto.randomUUID()
    execute.mutate({ input: value, key })
  }

  return (
    <section className="ff-card">
      <h2>Workflow runs</h2>
      {canRun && (
        <form onSubmit={submit}>
          <p>Run the latest saved definition.</p>
          <label className="ff-field">
            Input JSON
            <textarea value={input} onChange={(event) => setInput(event.target.value)} rows={3} />
          </label>
          <button className="button primary" disabled={execute.isPending}>
            Run workflow
          </button>
          {(inputError || execute.error) && (
            <p role="alert">{inputError || execute.error?.message}</p>
          )}
        </form>
      )}
      {history.isPending && <p>Loading runs…</p>}
      {history.error && <p role="alert">{history.error.message}</p>}
      {olderRun.error && <p role="alert">{olderRun.error.message}</p>}
      {canInspect && !!history.data?.length && (
        <button
          className="button outline"
          disabled={exportRun.isPending}
          onClick={() => exportRun.mutate('csv')}
        >
          Export this page as CSV
        </button>
      )}
      {exportRun.error && <p role="alert">{exportRun.error.message}</p>}
      {history.data?.length === 0 && <p>No runs on this page.</p>}
      {!!history.data?.length && (
        <ul>
          {history.data.map((item) => (
            <li key={item.id}>
              <button
                className="button outline"
                aria-pressed={selected === item.id}
                onClick={() => setSelected(item.id)}
              >
                {item.status} · {formatDate(item.createdAt)} · Revision {item.revision}
              </button>
            </li>
          ))}
        </ul>
      )}
      {(page > 0 || history.data?.length === 25) && (
        <div className="ff-actions">
          <button
            className="button outline"
            disabled={page === 0}
            onClick={() => setPage(page - 1)}
          >
            Previous
          </button>
          <button
            className="button outline"
            disabled={history.data?.length !== 25}
            onClick={() => setPage(page + 1)}
          >
            Next
          </button>
        </div>
      )}
      {run && (
        <div>
          <h3>Node results</h3>
          {canInspect && (
            <div className="ff-actions">
              <button
                className="button outline"
                aria-expanded={logPage !== null}
                onClick={() => setLogPage(logPage === null ? 0 : null)}
              >
                {logPage === null ? 'Show execution logs' : 'Hide execution logs'}
              </button>
              <button
                className="button outline"
                disabled={exportRun.isPending}
                onClick={() => exportRun.mutate('json')}
              >
                Export run summary
              </button>
              <button
                className="button outline"
                onClick={() => setPreview({ run: run.id, field: 'input' })}
              >
                Preview run input
              </button>
              <button
                className="button outline"
                onClick={() => setPreview({ run: run.id, field: 'output' })}
              >
                Preview run output
              </button>
            </div>
          )}
          {canInspect && logPage !== null && (
            <section>
              <h4>Execution logs</h4>
              {logs.error && <p role="alert">{logs.error.message}</p>}
              {logs.data?.length === 0 && <p>No log messages on this page.</p>}
              {!!logs.data?.length && (
                <ul>
                  {logs.data.map((entry) => (
                    <li key={entry.stepIndex}>
                      <strong>{entry.nodeName}</strong> · {entry.message}
                      {entry.truncated && ' (preview truncated)'}
                    </li>
                  ))}
                </ul>
              )}
              {(logPage > 0 || logs.data?.length === 10) && (
                <div className="ff-actions">
                  <button
                    className="button outline"
                    disabled={logPage === 0}
                    onClick={() => setLogPage(logPage - 1)}
                  >
                    Previous log page
                  </button>
                  <button
                    className="button outline"
                    disabled={logs.data?.length !== 10}
                    onClick={() => setLogPage(logPage + 1)}
                  >
                    Next log page
                  </button>
                </div>
              )}
            </section>
          )}
          {!!children.data?.length && (
            <>
              <h4>Child executions</h4>
              <ul>
                {children.data.map((child) => (
                  <li key={child.id}>
                    <Link
                      to={route(space.id, 'workflows/' + child.workflowId) + '?run=' + child.id}
                    >
                      {child.status} · {formatDate(child.createdAt)}
                    </Link>
                  </li>
                ))}
              </ul>
            </>
          )}
          {!!attempts.data?.length && (
            <>
              <h4>Worker attempts</h4>
              <ul>
                {attempts.data.map((attempt) => (
                  <li key={attempt.stepIndex + ':' + attempt.attempt}>
                    Step {attempt.stepIndex + 1} · Attempt {attempt.attempt} · {attempt.status}
                    {attempt.errorCode && <> · {attempt.errorCode}</>}
                  </li>
                ))}
              </ul>
            </>
          )}
          <button
            className="button outline"
            aria-expanded={showGraph}
            onClick={() => setShowGraph((visible) => !visible)}
          >
            {showGraph ? 'Hide execution graph' : 'Show execution graph'}
          </button>
          {showGraph && (
            <Suspense fallback={<p>Loading execution graph…</p>}>
              <ExecutionGraph
                key={run.id}
                path={root + '/executions/' + run.id + '/snapshot'}
                user={user}
                steps={steps.data ?? []}
              />
            </Suspense>
          )}
          {run.errorMessage && <p role="alert">{run.errorMessage}</p>}
          {canRun && (
            <div className="ff-actions">
              {['QUEUED', 'RUNNING', 'WAITING_CHILD', 'WAITING_PARALLEL', 'RETRY_WAITING'].includes(
                run.status,
              ) && (
                <button
                  className="button outline"
                  disabled={control.isPending}
                  onClick={() => control.mutate({ id: run.id, action: 'pause' })}
                >
                  Pause run
                </button>
              )}
              {['PAUSED', 'PAUSE_REQUESTED'].includes(run.status) && (
                <button
                  className="button outline"
                  disabled={control.isPending}
                  onClick={() => control.mutate({ id: run.id, action: 'resume' })}
                >
                  Resume run
                </button>
              )}
              {[
                'QUEUED',
                'RUNNING',
                'PAUSED',
                'PAUSE_REQUESTED',
                'WAITING_CHILD',
                'WAITING_PARALLEL',
                'RETRY_WAITING',
              ].includes(run.status) && (
                <button
                  className="button outline"
                  disabled={control.isPending}
                  onClick={() => control.mutate({ id: run.id, action: 'cancel' })}
                >
                  Cancel run
                </button>
              )}
              {['FAILED', 'TIMED_OUT'].includes(run.status) && (
                <button
                  className="button outline"
                  disabled={control.isPending}
                  onClick={() => control.mutate({ id: run.id, action: 'retry' })}
                >
                  Retry saved run
                </button>
              )}
            </div>
          )}
          {control.error && <p role="alert">{control.error.message}</p>}
          {steps.error && <p role="alert">{steps.error.message}</p>}
          {steps.data?.length === 0 && <p>No node results yet.</p>}
          {!!steps.data?.length && (
            <ol>
              {steps.data.map((step) => (
                <li key={step.stepIndex}>
                  {step.name} · {step.status}
                  {canInspect && step.status === 'SUCCESS' && (
                    <button
                      className="button outline"
                      onClick={() =>
                        setPreview({ run: run.id, field: 'output', step: step.stepIndex })
                      }
                    >
                      Preview output
                    </button>
                  )}
                </li>
              ))}
            </ol>
          )}
          {activePreview && canInspect && (
            <section>
              <div className="ff-actions">
                <h4>
                  {activePreview.step !== undefined ? 'Node output' : `Run ${activePreview.field}`}
                </h4>
                <button className="button outline" onClick={() => setPreview(undefined)}>
                  Close preview
                </button>
              </div>
              {payload.isPending && <p>Loading preview…</p>}
              {payload.error && <p role="alert">{payload.error.message}</p>}
              {payload.data?.truncated && <p>Preview truncated.</p>}
              {payload.data && (
                <pre style={{ overflow: 'auto' }}>
                  {JSON.stringify(payload.data.value, null, 2)}
                </pre>
              )}
            </section>
          )}
        </div>
      )}
    </section>
  )
}
