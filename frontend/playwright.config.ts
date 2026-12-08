import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './e2e',
  timeout: 600_000,
  use: {
    baseURL: 'http://127.0.0.1:5174',
    headless: true,
  },
})
