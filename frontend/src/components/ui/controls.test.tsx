// @vitest-environment happy-dom
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { Button, ErrorState, FormField, PasswordInput } from './index'

afterEach(cleanup)

describe('shared form controls', () => {
  it('prevents repeated submission while an action is pending', async () => {
    const onClick = vi.fn()
    const user = userEvent.setup()
    const { rerender } = render(
      <Button busy onClick={onClick}>
        Save
      </Button>,
    )
    await user.click(screen.getByRole('button'))
    expect(onClick).not.toHaveBeenCalled()
    expect(screen.getByRole('status')).toBeTruthy()
    rerender(<Button onClick={onClick}>Save</Button>)
    await user.click(screen.getByRole('button', { name: 'Save' }))
    expect(onClick).toHaveBeenCalledOnce()
  })

  it('toggles password visibility without clearing the input or submitting the form', async () => {
    const user = userEvent.setup()
    const submit = vi.fn((event: React.FormEvent) => event.preventDefault())
    render(
      <form onSubmit={submit}>
        <FormField id="password" label="Password">
          <PasswordInput id="password" />
        </FormField>
      </form>,
    )
    const input = screen.getByLabelText<HTMLInputElement>('Password')
    await user.type(input, 'local test value')
    await user.click(screen.getByRole('button', { name: 'Show password' }))
    expect(input.type).toBe('text')
    expect(input.value).toBe('local test value')
    await user.click(screen.getByRole('button', { name: 'Hide password' }))
    expect(input.type).toBe('password')
    expect(submit).not.toHaveBeenCalled()
  })

  it('announces a load failure and exposes its retry action', async () => {
    const retry = vi.fn()
    render(
      <ErrorState
        message="Could not load workflows."
        action={<Button onClick={retry}>Retry</Button>}
      />,
    )
    expect(screen.getByRole('alert').textContent).toContain('Could not load workflows.')
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    expect(retry).toHaveBeenCalledOnce()
  })
})
