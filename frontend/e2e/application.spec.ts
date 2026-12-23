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
  const welcome = page.getByRole('heading', { name: 'Welcome, FlowForge Tester' })
  await expect(welcome).toBeVisible()
  const originalViewport = page.viewportSize()
  for (const width of [360, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 900 })
    await expect(welcome).toBeVisible()
    await expect(page.getByRole('button', { name: 'Create workspace' })).toBeVisible()
    await expect
      .poll(() => page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth), {
        message: `Dashboard should fit at ${width}px`,
      })
      .toBeLessThanOrEqual(0)
  }
  if (originalViewport) await page.setViewportSize(originalViewport)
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

test('Phase 2 workspace workflow lifecycle, organisation and isolation', async ({ page }) => {
  test.setTimeout(150000)
  page.setDefaultTimeout(12000)
  const email = await register(page)
  await login(page, email, password)
  await page.getByLabel('Workspace name').fill('Design operations')
  await page.getByRole('button', { name: 'Create workspace' }).click()
  await expect(page).toHaveURL(/\/workspaces\/[^/]+\/overview/)
  await page.getByRole('link', { name: 'Workflow folders' }).click()
  await page.getByRole('button', { name: 'New folder' }).click()
  await page.getByRole('dialog').getByLabel('Name').fill('Intake')
  await page.getByRole('button', { name: 'Save folder' }).click()
  await expect(page.getByRole('button', { name: 'Intake' })).toBeVisible()
  await page.getByRole('button', { name: 'New tag' }).click()
  await page.getByRole('dialog').getByLabel('Name').fill('Design')
  await page.getByRole('button', { name: 'Save tag' }).click()
  await expect(page.getByRole('link', { name: 'Design' })).toBeVisible()
  await page.getByRole('link', { name: 'Create workflow' }).click()
  const create = page.getByRole('dialog', { name: 'Create workflow' })
  await create.getByLabel('Name').fill('Intake review')
  await create.getByLabel('Folder').selectOption({ label: 'Intake' })
  await create.getByLabel('Design').check()
  await create.getByRole('button', { name: 'Create workflow' }).click()
  await expect(page.getByRole('heading', { name: 'Intake review' })).toBeVisible()
  await page.getByRole('button', { name: 'Add to favourites' }).click()
  await page.getByRole('link', { name: 'Favourites' }).click()
  await page.getByRole('link', { name: 'Intake review' }).click()
  await page.getByRole('button', { name: 'Edit workflow' }).click()
  await page.getByRole('dialog').getByLabel('Name').fill('Review requests')
  await page.getByRole('button', { name: 'Save workflow' }).click()
  await expect(page.getByRole('heading', { name: 'Review requests' })).toBeVisible()
  await page.getByRole('button', { name: 'Duplicate' }).click()
  await expect(page.getByRole('heading', { name: 'Review requests (copy)' })).toBeVisible()
  await page.getByRole('button', { name: 'Move to trash' }).click()
  await page.getByRole('button', { name: 'Confirm' }).click()
  await page.getByRole('link', { name: 'All workflows', exact: true }).last().click()
  await page.getByRole('button', { name: 'Trash', exact: true }).click()
  await page.getByRole('button', { name: 'Restore', exact: true }).click()
  await expect(page.getByText('Workflow restored', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'New workspace' }).click()
  await page.getByLabel('Workspace name').fill('Independent space')
  await page.getByRole('button', { name: 'Create workspace' }).click()
  await expect(page.getByRole('navigation', { name: 'Breadcrumb' })).toContainText(
    'Independent space',
  )
  await expect(page.getByRole('heading', { name: 'Execution analytics' })).toBeVisible()
  await expect(page.getByText('Total runs', { exact: true })).toBeVisible()
  await page.getByRole('link', { name: 'All workflows', exact: true }).click()
  await expect(page.getByText('No workflows match these filters.')).toBeVisible()
  await page
    .getByRole('combobox', { name: 'Workspace', exact: true })
    .selectOption({ label: 'Design operations' })
  await expect(page.getByRole('link', { name: /2 Total workflows/ })).toBeVisible()
  await page.getByRole('button', { name: 'Customize dashboard' }).click()
  const preferences = page.getByRole('dialog', { name: 'Customize dashboard' })
  await preferences.getByRole('combobox', { name: 'Activity time zone' }).selectOption('UTC')
  await preferences.getByRole('button', { name: 'Move Recent activity up' }).click()
  await preferences.getByRole('button', { name: 'Save dashboard' }).click()
  await expect(page.getByText('Dashboard updated', { exact: true })).toBeVisible()
  await page.reload()
  await expect(page.getByRole('link', { name: /2 Total workflows/ })).toBeVisible()
  await page.getByRole('button', { name: 'Customize dashboard' }).click()
  await expect(preferences.getByRole('combobox', { name: 'Activity time zone' })).toHaveValue('UTC')
  await expect(preferences.getByRole('listitem').first()).toContainText('Recent activity')
  await preferences.getByRole('button', { name: 'Move Workflow inventory up' }).click()
  await preferences.getByRole('button', { name: 'Save dashboard' }).click()
  await expect(preferences).toBeHidden()
  await page.emulateMedia({ reducedMotion: 'reduce' })
  for (const width of [1440, 1024, 768, 360]) {
    await page.setViewportSize({ width, height: 900 })
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(width)
  }
  const drawer = page.getByRole('button', { name: 'Open workspace navigation' })
  await drawer.focus()
  await page.keyboard.press('Enter')
  await expect(page.getByRole('dialog', { name: 'Workspace navigation' })).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(drawer).toBeFocused()
  await page.getByLabel('Colour theme').selectOption('dark')
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  await page.screenshot({ path: 'test-results/phase2-dashboard-mobile-dark.png', fullPage: true })
  await page.setViewportSize({ width: 1440, height: 960 })
  await page.getByLabel('Colour theme').selectOption('light')
  await expect(page.locator('.ff-sidebar > .ff-row strong')).toHaveCSS('color', 'rgb(15, 23, 42)')
  await page.screenshot({ path: 'test-results/phase2-dashboard-desktop-light.png', fullPage: true })
})

test('Phase 2 Mailpit invitation acceptance and viewer authorization', async ({
  page,
  browser,
}) => {
  test.setTimeout(150000)
  const guest = await browser.newPage({
    baseURL: process.env.E2E_WEB_URL ?? 'http://localhost:5173',
  })
  try {
    const invitedEmail = await register(guest)
    const ownerEmail = await register(page)
    await login(page, ownerEmail, password)
    await page.getByLabel('Workspace name').fill('Invite acceptance')
    await page.getByRole('button', { name: 'Create workspace' }).click()
    await page.getByRole('link', { name: 'Team members' }).click()
    await page.getByRole('button', { name: 'Invite member' }).click()
    await page.getByRole('dialog').getByLabel('Email').fill(invitedEmail)
    await page.getByRole('button', { name: 'Send invitation' }).click()
    await expect(page.getByText('Invitation sent', { exact: true })).toBeVisible()
    let url = ''
    await expect
      .poll(
        async () => {
          const inbox = await page.request.get(
            mailbox + '/api/v1/search?query=' + encodeURIComponent('to:' + invitedEmail),
          )
          if (!inbox.ok()) return false
          const { messages } = (await inbox.json()) as { messages: { ID: string }[] }
          for (const { ID } of messages ?? []) {
            const result = await page.request.get(mailbox + '/api/v1/message/' + ID)
            if (!result.ok()) continue
            const { Text } = (await result.json()) as { Text?: string }
            url = Text?.match(/https?:\/\/\S+\/app\/invitations\/accept#token=\S+/)?.[0] ?? ''
            if (url) return true
          }
          return false
        },
        { timeout: 25000 },
      )
      .toBe(true)
    const target = new URL(url)
    await guest.goto(target.pathname + target.hash)
    await expect(guest).toHaveURL(/\/login\?returnTo=/)
    await guest.getByLabel('Email', { exact: true }).fill(invitedEmail)
    await guest.getByLabel('Password', { exact: true }).fill(password)
    const loginResponse = guest.waitForResponse(
      (response) =>
        response.url().endsWith('/api/v1/auth/login') && response.request().method() === 'POST',
    )
    await guest.getByRole('button', { name: 'Sign in', exact: true }).click()
    const { accessToken } = await (await loginResponse).json()
    await guest.getByRole('button', { name: 'Accept invitation' }).click()
    await expect(guest).toHaveURL(/\/workspaces\/[^/]+\/overview/)
    await expect(guest.getByRole('link', { name: 'Create workflow' })).toHaveCount(0)
    const workspace = new URL(guest.url()).pathname.split('/')[3]
    const denied = await guest.request.post('/api/v1/workspaces/' + workspace + '/workflows', {
      headers: { Authorization: 'Bearer ' + accessToken },
      data: { name: 'Forbidden draft', visibility: 'SHARED' },
    })
    expect(denied.status()).toBe(403)
  } finally {
    await guest.close()
  }
})

test('Phase 3 opens the visual editor, validates and restores a saved graph', async ({ page }) => {
  test.setTimeout(120000)
  page.setDefaultTimeout(12000)
  const email = await register(page)
  await login(page, email, password)
  await page.getByLabel('Workspace name').fill('Builder testing')
  await page.getByRole('button', { name: 'Create workspace' }).click()
  await page.getByRole('link', { name: 'Create workflow' }).click()
  await page.getByRole('dialog').getByLabel('Name').fill('Visual graph')
  await page.getByRole('dialog').getByRole('button', { name: 'Create workflow' }).click()
  await page.getByRole('link', { name: 'Open visual editor' }).click()
  await page.getByRole('button', { name: 'Add first node' }).click()
  await page.getByLabel('Search nodes').fill('Log Message')
  await page.getByRole('button', { name: /^Log Message Manual runtime$/ }).click()
  await page.locator('.wb-node').filter({ hasText: 'Manual Trigger' }).locator('.source').click()
  await page.locator('.wb-node').filter({ hasText: 'Log Message' }).locator('.target').click()
  await expect(page.locator('.wb-footer')).toContainText('2 nodes · 1 connections')
  await page.getByRole('button', { name: 'Validate', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Enter a value for message.' })).toBeVisible()
  await page.getByRole('button', { name: 'Enter a value for message.' }).click()
  await page.getByLabel('Message *').fill('Saved example')
  await page.getByRole('button', { name: 'Validate', exact: true }).click()
  await expect(page.getByText('Design validation passed.')).toBeVisible()
  await expect(page.getByRole('status').filter({ hasText: /^Saved(?: ·|$)/ })).toBeVisible({
    timeout: 12000,
  })
  await page.reload()
  await expect(page.locator('.wb-footer')).toContainText('2 nodes · 1 connections')
  await page
    .locator('.wb-node')
    .filter({ hasText: 'Log Message' })
    .getByText('Log Message', { exact: true })
    .first()
    .click()
  await page.getByRole('button', { name: 'Parameters', exact: true }).click()
  await expect(page.getByLabel('Message *')).toHaveValue('Saved example')
  await page.getByRole('button', { name: 'Fit', exact: true }).click()
  await page.screenshot({ path: 'test-results/phase3-workflow-builder.png', fullPage: true })
  const graph = {
    schemaVersion: 1,
    nodes: [
      {
        id: 'import-start',
        type: 'MANUAL_TRIGGER',
        label: 'Imported trigger',
        enabled: true,
        position: { x: 0, y: 0 },
        config: {},
      },
    ],
    edges: [],
  }
  if (process.env.E2E_LUA === '1') {
    graph.nodes.push({
      id: 'import-lua',
      type: 'LUA_SCRIPT',
      label: 'Imported Lua',
      enabled: true,
      position: { x: 250, y: 0 },
      config: { source: 'function execute(input) return { total = input.amount * 2 } end' },
    })
  }
  await page.locator('input[type=file]').setInputFiles({
    name: 'sample.flowforge.json',
    mimeType: 'application/json',
    buffer: Buffer.from(JSON.stringify(graph)),
  })
  await page.getByRole('button', { name: 'Import as new private workflow' }).click()
  await expect(page.getByRole('heading', { name: 'Visual graph (import)' })).toBeVisible()
  await expect(
    page.locator('.wb-node').getByText('Imported trigger', { exact: true }),
  ).toBeVisible()
  if (process.env.E2E_LUA === '1') {
    await page.locator('.wb-node').getByText('Imported Lua', { exact: true }).click()
  } else {
    await page.getByLabel('Search nodes').fill('Lua Script')
    await page.getByRole('button', { name: /^Lua Script Isolated runtime$/ }).click()
  }
  await page.getByRole('button', { name: 'Parameters', exact: true }).click()
  await expect(page.locator('.monaco-editor')).toBeVisible({ timeout: 20000 })
  if (process.env.E2E_LUA === '1') {
    await page.getByRole('button', { name: 'Validate Lua syntax' }).click()
    await expect(page.getByText('Lua syntax is valid.')).toBeVisible({ timeout: 30000 })
    await page.getByRole('button', { name: 'Test Lua script', exact: true }).click()
    await page.getByLabel('Lua test input JSON').fill('{"amount":8}')
    await page.getByRole('button', { name: 'Run in isolated worker' }).click()
    await expect(page.getByLabel('Lua test output')).toContainText('"total": 16', {
      timeout: 30000,
    })
  }
})

test('Phase 4B runs a saved workflow and restores its execution history', async ({ page }) => {
  const email = await register(page)
  await login(page, email, password)
  await page.getByLabel('Workspace name').fill('Execution testing')
  await page.getByRole('button', { name: 'Create workspace' }).click()
  await page.getByRole('link', { name: 'Create workflow' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Name').fill('Manual run')
  await dialog.getByRole('button', { name: 'Create workflow' }).click()
  const editor = page.getByRole('link', { name: 'Open visual editor' })
  await expect(editor).toBeVisible()
  const workflowPage = page.url()
  await editor.click()
  await page.getByRole('button', { name: 'Add first node' }).click()
  await expect(page.getByRole('status').filter({ hasText: /^Saved(?: ·|$)/ })).toBeVisible()
  await page.goto(workflowPage)
  await page.getByRole('link', { name: 'Version history' }).click()
  await page.getByLabel('Snapshot label').fill('Before the first run')
  await page.getByRole('button', { name: 'Create snapshot' }).click()
  await expect(page.getByRole('heading', { name: /Before the first run/ })).toBeVisible()
  await page.getByRole('link', { name: 'Back to workflow' }).click()
  await page.getByLabel('Input JSON').fill('{"amount":19}')
  await page.getByRole('button', { name: 'Run workflow' }).click()
  await page.getByRole('button', { name: /^SUCCESS ·/ }).click({ timeout: 15000 })
  await expect(page.getByText('Manual Trigger · SUCCESS')).toBeVisible()
  await page.getByRole('button', { name: 'Show execution graph' }).click()
  await expect(page.locator('.react-flow__node')).toContainText('Manual Trigger · SUCCESS')
  await page.reload()
  await page.getByRole('button', { name: /^SUCCESS ·/ }).click()
  await expect(page.getByText('Manual Trigger · SUCCESS')).toBeVisible()
  await page.getByRole('link', { name: 'Executions', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Executions', exact: true })).toBeVisible()
  await page.getByRole('link', { name: /^SUCCESS ·/ }).click()
  await expect(page.getByText('Manual Trigger · SUCCESS')).toBeVisible()
  await page.screenshot({ path: 'test-results/phase4b-execution.png', fullPage: true })
})

test('phase 5 credentials, data previews and notification preferences use the workspace API', async ({
  page,
}) => {
  const email = await register(page)
  await login(page, email, password)
  await page.getByLabel('Workspace name').fill('Integration testing')
  await page.getByRole('button', { name: 'Create workspace' }).click()
  await expect(page).toHaveURL(/\/workspaces\/[^/]+\/overview$/)
  await page.getByRole('link', { name: 'Credentials', exact: true }).click()
  await page.getByRole('button', { name: 'New credential' }).click()
  await page.getByLabel('Name', { exact: true }).fill('Webhook test key')
  await page.getByRole('combobox', { name: 'Type', exact: true }).selectOption('WEBHOOK_SECRET')
  const secret = randomUUID()
  await page.getByLabel('Secret', { exact: true }).fill(secret)
  await page.getByRole('button', { name: 'Save credential' }).click()
  await expect(page.getByText('Webhook test key', { exact: true })).toBeVisible()
  await expect(page.getByText(secret, { exact: true })).toHaveCount(0)
  await page.getByRole('button', { name: 'Manage access', exact: true }).click()
  const grants = page.getByRole('dialog', { name: 'Webhook test key access' })
  await expect(grants.getByText('No individual grants.')).toBeVisible()
  await expect(grants.getByRole('button', { name: 'Grant use' })).toBeDisabled()
  await grants.getByRole('button', { name: 'Close', exact: true }).click()
  await page.getByRole('link', { name: 'Data Transformations', exact: true }).click()
  await page.getByRole('combobox', { name: 'Operation', exact: true }).selectOption('CSV_PARSER')
  await page.getByRole('combobox', { name: 'Input format', exact: true }).selectOption('Text')
  await page.getByLabel('Input', { exact: true }).fill('name,amount\nSample,42')
  await page.getByRole('button', { name: 'Run preview' }).click()
  await expect(page.getByRole('table')).toContainText('Sample')
  await page.getByRole('link', { name: 'Notifications', exact: true }).click()
  await page.getByLabel('Successful runs').check()
  await page.getByRole('button', { name: 'Save preferences' }).click()
  await expect(page.getByText('Preferences saved')).toBeVisible()
  await page.reload()
  await expect(page.getByLabel('Successful runs')).toBeChecked()
})

test('Phase 6 previews and installs a system template and exports workspace audit records', async ({
  page,
}) => {
  const email = await register(page)
  await login(page, email, password)
  await page.getByLabel('Workspace name').fill('Phase 6 acceptance')
  await page.getByRole('button', { name: 'Create workspace' }).click()
  await page.getByRole('link', { name: 'Templates', exact: true }).click()
  const marketplace = page.url()
  await page.getByLabel('Search templates').fill('API Health Monitor')
  const template = page.getByRole('article').filter({ hasText: 'API Health Monitor' })
  await template.getByRole('button', { name: 'Preview' }).click()
  const dialog = page.getByRole('dialog', { name: 'API Health Monitor' })
  await expect(
    dialog.locator('.react-flow__node').filter({ hasText: 'Schedule Trigger' }),
  ).toBeVisible()
  await dialog.getByLabel('New workflow name').fill('Acceptance health monitor')
  await expect(dialog.getByLabel('Destination folder')).toHaveValue('')
  await dialog.getByRole('button', { name: 'Install as draft' }).click()
  await expect(page.getByRole('heading', { name: 'Acceptance health monitor' })).toBeVisible()
  await page.goto(marketplace)
  await page.getByRole('link', { name: 'Audit logs', exact: true }).click()
  await page.getByLabel('Search action or actor').fill('TEMPLATE_INSTALLED')
  await expect(page.getByText('TEMPLATE_INSTALLED', { exact: false })).toBeVisible()
  const [download] = await Promise.all([
    page.waitForEvent('download'),
    page.getByRole('button', { name: 'Export CSV' }).click(),
  ])
  expect(download.suggestedFilename()).toBe('flowforge-workspace-audit.csv')
  await page.goto('/app/admin/security-events')
  await expect(page).toHaveURL(/\/403$/)
})
