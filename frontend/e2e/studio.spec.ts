import { test, expect } from '@playwright/test'

test('opens the batch production dashboard', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByText('Pixel Reveal Studio')).toBeVisible()
  await expect(page.getByText(/Batch Video Production Dashboard/i)).toBeVisible()
  await expect(page.getByRole('button', { name: /Run Batch/i })).toBeVisible()
})
