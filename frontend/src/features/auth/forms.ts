import { z } from 'zod'

export type Mode =
  | 'login'
  | 'register'
  | 'verify-email'
  | 'forgot-password'
  | 'reset-password'
  | 'mfa-challenge'

const fields = z.object({
  displayName: z.string(),
  email: z.string(),
  password: z.string(),
  rememberMe: z.boolean(),
  code: z.string(),
})

export type Values = z.infer<typeof fields>

export function validEmail(email: string) {
  return email.length <= 254 && z.email().safeParse(email).success
}

export function schema(mode: Mode) {
  return fields.superRefine((values, ctx) => {
    if (
      ['register', 'login', 'forgot-password'].includes(mode) &&
      !validEmail(values.email.trim())
    ) {
      ctx.addIssue({ code: 'custom', path: ['email'], message: 'Enter a valid email address.' })
    }
    const displayName = values.displayName.trim()
    if (mode === 'register' && (displayName.length < 2 || displayName.length > 100)) {
      ctx.addIssue({
        code: 'custom',
        path: ['displayName'],
        message: 'Use between 2 and 100 characters.',
      })
    }
    if (mode === 'register' || mode === 'reset-password') {
      if (values.password.length < 12 || new Set(values.password).size < 6) {
        ctx.addIssue({
          code: 'custom',
          path: ['password'],
          message: 'Use at least 12 characters with six distinct characters.',
        })
      } else if (new TextEncoder().encode(values.password).length > 72) {
        ctx.addIssue({
          code: 'custom',
          path: ['password'],
          message: 'Use no more than 72 UTF-8 bytes.',
        })
      }
    }
    if (mode === 'login' && !values.password) {
      ctx.addIssue({ code: 'custom', path: ['password'], message: 'Enter your password.' })
    }
    if (mode === 'mfa-challenge' && !values.code.trim()) {
      ctx.addIssue({ code: 'custom', path: ['code'], message: 'Enter a code.' })
    }
  })
}
