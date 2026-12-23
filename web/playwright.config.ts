import { defineConfig, devices } from '@playwright/test';

// e2e against the production build (vite preview) and throwaway local relays: one in live mode (8788, most tests) and
// one in poll mode (8790, e2e/poll.spec.ts), the way the relay runs on a host that cannot hold connections.
export default defineConfig({
  testDir: 'e2e',
  timeout: 60_000,
  expect: { timeout: 15_000 },
  fullyParallel: false,
  workers: 1,
  reporter: [['list']],
  use: { baseURL: 'http://localhost:4173', trace: 'retain-on-failure' },
  webServer: [
    { command: 'node scripts/e2e-relay.mjs', env: { E2E_PORT: '8790', E2E_ADMIN_PORT: '8791', PUSH_MODE: 'poll' }, url: 'http://127.0.0.1:8790/healthz', reuseExistingServer: true, timeout: 30_000 },
    { command: 'node scripts/e2e-relay.mjs', url: 'http://127.0.0.1:8788/healthz', reuseExistingServer: true, timeout: 30_000 },
    { command: 'npx vite preview --port 4173 --strictPort', url: 'http://localhost:4173', reuseExistingServer: true, timeout: 60_000 },
  ],
  projects: [
    { name: 'chromium', use: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 800 } } },
    { name: 'webkit-iphone', use: { ...devices['iPhone 15'] }, grep: /@iphone/ },
  ],
});
