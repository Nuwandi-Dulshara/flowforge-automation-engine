import { expect, test, type Page } from '@playwright/test'
import { createHmac, randomUUID } from 'node:crypto'

const mailbox = process.env.E2E_MAILPIT_URL ?? 'http://localhost:8025'
const password = 'turtle-lantern-bridge-183'
const newPassword = 'maple-harbor-forest-907'

async function mailLink(page: Page, email: string, path: string) {
  let link = ''
  await expect
    .poll(
      async () => {
        const response = await page.request.get(
          mailbox + '/api/v1/search?query=' + encodeURIComponent('to:' + email),
        )
        if (!response.ok()) return false
        const { messages } = (await response.json()) as { messages: { ID: string }[] }
        for (const item of messages ?? []) {
          const detail = await page.request.get(mailbox + '/api/v1/message/' + item.ID)
          if (!detail.ok()) continue
          const { Text } = (await detail.json()) as { Text?: string }
          link = Text?.split(/\s+/).find((line) => line.includes('/' + path + '?token=')) ?? ''
          if (link) return true
        }
        return false
      },
      { timeout: 25000 },
    )
    .toBe(true)
  const target = new URL(link)
  return target.pathname + target.search
}

async function register(page: Page) {
  const email = 'ff-' + randomUUID() + '@example.test'
  await page.goto('/register')
  await page.getByLabel('Display name').fill('FlowForge Tester')
  await page.getByLabel('Email', { exact: true }).fill(email)
  await page.getByLabel('Password', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Create your account' }).click()
  await expect(page.getByRole('status')).toContainText('Check your inbox')
  await page.goto(await mailLink(page, email, 'verify-email'))
  await page.getByRole('button', { name: 'Verify your email' }).click()
  await expect(page.getByRole('status')).toContainText('Your request is complete')
  await expect(page).toHaveURL(/\/verify-email$/)
  return email
}

async function login(page: Page, email: string, value: string) {
  await page.goto('/login')
  await page.getByLabel('Email', { exact: true }).fill(email)
  await page.getByLabel('Password', { exact: true }).fill(value)
  await page.getByRole('button', { name: 'Sign in', exact: true }).click()
}

function totp(secret: string) {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'
  const bits = [...secret]
    .map((char) => alphabet.indexOf(char).toString(2).padStart(5, '0'))
    .join('')
  const key = Buffer.from((bits.match(/.{8}/g) ?? []).map((part) => Number.parseInt(part, 2)))
  const step = Buffer.alloc(8)
  step.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000)))
  const result = createHmac('sha1', key).update(step).digest()
  const offset = result[result.length - 1] & 15
  return String((result.readUInt32BE(offset) & 0x7fffffff) % 1000000).padStart(6, '0')
}

test('mobile menu, reduced motion, theme persistence and accessible FAQ', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 740 })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto('/')
  await expect(page.getByRole('main')).toBeVisible()
  await expect(page.getByRole('heading', { level: 1 })).toContainText('Automate.')
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320)
  const menu = page.getByRole('button', { name: 'Open menu' })
  await menu.focus()
  await page.keyboard.press('Enter')
  await expect(page.getByRole('navigation', { name: 'Main navigation' })).toBeVisible()
  await page
    .getByRole('navigation', { name: 'Main navigation' })
    .getByLabel('Colour theme')
    .selectOption('dark')
  await page.reload()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  const question = page.getByText('Can I run FlowForge locally?', { exact: true })
  await question.focus()
  await page.keyboard.press('Enter')
  await expect(page.locator('details[open]')).toContainText('SQL Server Express')
  await page.setViewportSize({ width: 768, height: 1000 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(768)
  await page.setViewportSize({ width: 1440, height: 1000 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(1440)
})

test('unauthenticated access and a real registration, login and logout', async ({ page }) => {
  await page.goto('/app/profile')
  await expect(page).toHaveURL(/\/login\?returnTo=/)
  const email = await register(page)
  await login(page, email, password)
  await expect(page.getByRole('heading', { name: 'Welcome, FlowForge Tester' })).toBeVisible()
  await page.reload()
  await expect(page.getByRole('heading', { name: 'Welcome, FlowForge Tester' })).toBeVisible()
  await page.getByRole('link', { name: 'Profile', exact: true }).click()
  await page.getByLabel('Display name').fill('Updated Tester')
  await page.getByRole('button', { name: 'Save profile' }).click()
  await expect(page.getByText('Profile updated.')).toBeVisible()
  const picture = await page.screenshot({ clip: { x: 0, y: 0, width: 48, height: 48 } })
  await page
    .getByLabel('Image', { exact: true })
    .setInputFiles({ name: 'avatar.png', mimeType: 'image/png', buffer: picture })
  await page.getByRole('button', { name: 'Upload picture' }).click()
  await expect(page.getByRole('img', { name: 'Your profile picture' })).toBeVisible()
  await page.getByRole('button', { name: 'Remove picture' }).click()
  await expect(page.getByRole('img', { name: 'No profile picture' })).toBeVisible()
  await page.goto('/app/admin/users')
  await expect(page).toHaveURL(/\/403$/)
  await page.goto('/app')
  await page.getByRole('button', { name: 'Sign out', exact: true }).click()
  await expect(page).toHaveURL(/\/login$/)
  await page.goto('/app')
  await expect(page).toHaveURL(/\/login\?returnTo=/)
})

test('password reset follows the captured email link', async ({ page }) => {
  const email = await register(page)
  await page.goto('/forgot-password')
  await page.getByLabel('Email', { exact: true }).fill(email)
  await page.getByRole('button', { name: 'Reset your password' }).click()
  await expect(page.getByRole('status')).toContainText('Check your inbox')
  await page.goto(await mailLink(page, email, 'reset-password'))
  await page.getByLabel('Password', { exact: true }).fill(newPassword)
  await page.getByRole('button', { name: 'Choose a new password' }).click()
  await expect(page.getByRole('status')).toContainText('Your request is complete')
  await login(page, email, newPassword)
  await expect(page).toHaveURL(/\/app$/)
})

test('MFA enrollment, challenge and recovery code', async ({ page }) => {
  const email = await register(page)
  await login(page, email, password)
  await expect(page).toHaveURL(/\/app$/)
  await page.getByRole('link', { name: 'Security', exact: true }).click()
  const mfa = page
    .locator('section')
    .filter({ has: page.getByRole('heading', { name: 'Multi-factor authentication' }) })
  await mfa.getByLabel('Current password').fill(password)
  await mfa.getByRole('button', { name: 'Begin setup' }).click()
  const key = await mfa.locator('code').first().innerText()
  await mfa.getByLabel('Authenticator code').fill(totp(key))
  await mfa.getByRole('button', { name: 'Confirm enrollment' }).click()
  const recovery = await mfa.locator('.recovery-codes code').first().innerText()
  const backup = await mfa.locator('.recovery-codes code').nth(1).innerText()
  await mfa.getByRole('button', { name: 'Done' }).click()
  await page.getByRole('button', { name: 'Sign out', exact: true }).click()
  await expect(page).toHaveURL(/\/login$/)
  await login(page, email, password)
  await expect(page).toHaveURL(/\/mfa-challenge$/)
  await page.getByLabel('Authenticator or recovery code').fill('invalid-code')
  await page.getByRole('button', { name: 'Confirm your identity' }).click()
  await expect(page.getByRole('alert')).toBeVisible()
  await page.getByLabel('Authenticator or recovery code').fill(recovery)
  await page.getByRole('button', { name: 'Confirm your identity' }).click()
  await expect(page).toHaveURL(/\/app$/)
  await page.getByRole('link', { name: 'Security', exact: true }).click()
  await mfa.getByLabel('Current password').fill(password)
  await mfa.getByLabel('Authenticator or recovery code').fill(backup)
  await mfa.getByRole('button', { name: 'Regenerate recovery codes' }).click()
  const replacement = await mfa.locator('.recovery-codes code').first().innerText()
  await mfa.getByRole('button', { name: 'Done' }).click()
  await mfa.getByLabel('Current password').fill(password)
  await mfa.getByLabel('Authenticator or recovery code').fill(replacement)
  await mfa.getByRole('button', { name: 'Disable MFA' }).click()
  await expect(mfa.getByText('Disabled', { exact: true })).toBeVisible()
})

test('contact submits a message to the actual API', async ({ page }) => {
  await page.goto('/#contact')
  const section = page.locator('#contact')
  await section.getByLabel('Name', { exact: true }).fill('Browser Test')
  await section.getByLabel('Email', { exact: true }).fill('browser-test@example.test')
  await section.getByLabel('Subject', { exact: true }).fill('Phase 1 verification')
  await section.getByLabel('Message', { exact: true }).fill('This is a local acceptance test.')
  const response = page.waitForResponse((item) => item.url().endsWith('/api/v1/public/contact'))
  await section.getByRole('button', { name: 'Send message' }).click()
  expect((await response).status()).toBe(202)
  await expect(section.getByRole('status')).toHaveText('Your message was sent.')
})
