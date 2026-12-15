import { defineConfig, devices } from '@playwright/test'

// The Slice 3 browser exit: the real backend and database, with only the external model provider faked.
// Run with `npm run test:e2e:fake-provider` after `npm run build`. Never part of the no-model run.
export default defineConfig({
  testDir: './e2e',
  testMatch: '**/*.fake-provider.spec.ts',
  fullyParallel: false,
  workers: 1,
  reporter: 'list',
  use: {
    baseURL: 'http://127.0.0.1:8090',
    trace: 'retain-on-failure',
  },
  projects: [
    { name: 'desktop', use: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 800 } } },
    { name: 'narrow', use: { ...devices['Desktop Chrome'], viewport: { width: 390, height: 844 } } },
  ],
  webServer: {
    command: 'node scripts/start-fake-provider.mjs',
    url: 'http://127.0.0.1:8090/api/v1/workspace',
    reuseExistingServer: false,
    timeout: 600_000,
  },
})
