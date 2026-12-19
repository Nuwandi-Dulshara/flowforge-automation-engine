import { expect, it } from 'vitest'
import { schema } from './forms'

const values = {
  displayName: 'FlowForge Tester',
  email: 'tester@example.test',
  password: 'maple-forest-chess-18',
  rememberMe: false,
  code: '',
}

it('validates registration email, display name and password', () => {
  expect(schema('register').safeParse(values).success).toBe(true)
  expect(schema('register').safeParse({ ...values, email: 'bad-email' }).success).toBe(false)
  expect(schema('register').safeParse({ ...values, displayName: ' ' }).success).toBe(false)
  expect(schema('register').safeParse({ ...values, password: '123456' }).success).toBe(false)
})

it('applies the BCrypt byte limit before submitting a reset', () => {
  const password = 'Passphrase-' + '🚀'.repeat(20)
  expect(schema('reset-password').safeParse({ ...values, password }).success).toBe(false)
})

it('accepts authenticator and alphanumeric recovery codes', () => {
  expect(schema('mfa-challenge').safeParse(values).success).toBe(false)
  expect(schema('mfa-challenge').safeParse({ ...values, code: '123456' }).success).toBe(true)
  expect(schema('mfa-challenge').safeParse({ ...values, code: 'recovery-12345' }).success).toBe(
    true,
  )
})
