import { expect, it } from 'vitest'
import { readTheme } from './theme'

it.each(['light', 'dark', 'system'])('loads the %s theme', (theme) => {
  expect(readTheme(theme)).toBe(theme)
})

it('defaults to the system theme when storage is empty or invalid', () => {
  expect(readTheme(null)).toBe('system')
  expect(readTheme('custom')).toBe('system')
})
