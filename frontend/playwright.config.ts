import { defineConfig, devices } from '@playwright/test'

export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  timeout: 120000,
  expect: { timeout: 15000 },
  forbidOnly: Boolean(process.env.CI),
  retries: process.env.CI ? 1 : 0,
  failOnFlakyTests: Boolean(process.env.CI),
  reporter: process.env.CI
    ? [['line'], ['html', { open: 'never' }], ['junit', { outputFile: 'test-results/e2e.xml' }]]
    : 'list',
  projects: [
    { name: 'chromium', use: { ...devices['Desktop Chrome'] } },
    ...(process.env.E2E_CROSS_BROWSER === '1'
      ? [
          { name: 'firefox', testMatch: 'public.spec.ts', use: { ...devices['Desktop Firefox'] } },
          { name: 'webkit', testMatch: 'public.spec.ts', use: { ...devices['Desktop Safari'] } },
          { name: 'mobile', testMatch: 'public.spec.ts', use: { ...devices['Pixel 7'] } },
        ]
      : []),
  ],
  use: {
    baseURL: process.env.E2E_WEB_URL ?? 'http://localhost:5173',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: process.env.CI ? 'on-first-retry' : 'off',
  },
})
