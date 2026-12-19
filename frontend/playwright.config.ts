import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  timeout: 90000,
  use: {
    baseURL: process.env.E2E_WEB_URL ?? 'http://localhost:5173',
    browserName: 'chromium',
    trace: 'off',
  },
})
