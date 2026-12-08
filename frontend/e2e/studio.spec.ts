import { test, expect } from '@playwright/test'

test('opens dashboard and studio branding', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByText(/Color-by-number video studio/i)).toBeVisible()
  await expect(page.getByText(/Create project/i)).toBeVisible()
})
