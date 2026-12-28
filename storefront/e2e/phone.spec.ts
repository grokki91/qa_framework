import { expect, test } from '@playwright/test'
import { login, Shop, status } from './stand'

test('на телефоне удобно купить, и ничего не вылезает за край', async ({ page }) => {
  const fits = async () => expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0)
  const me = await Shop.register()
  await login(page, me.email)
  await expect(page.getByTestId('product-card').first()).toBeVisible()
  await fits()
  await page.getByTestId('product-3').click()
  await page.getByTestId('add-to-cart').click()
  await expect(page.getByTestId('added')).toBeVisible()
  await fits()
  await page.getByTestId('nav-cart').click()
  await expect(page.getByTestId('cart-items')).toBeVisible()
  await fits()
  await page.getByTestId('to-checkout').click()
  await page.getByTestId('address').fill('Санкт-Петербург, ' + 'очень длинная улица, '.repeat(8) + 'дом 5')
  await page.getByTestId('place-order').click()
  await expect(status(page)).toHaveAttribute('data-status', 'NEW')
  await expect(page.getByTestId('history-event')).toHaveCount(1)
  await fits()
  await page.getByTestId('hood-toggle').click()
  await expect(page.getByTestId('hood')).toBeInViewport()
  await fits()
  await page.getByTestId('hood-close').click()
  for (const path of ['/orders', '/notifications', '/profile', '/courier']) {
    await page.goto(path)
    await expect(page.getByTestId('loading')).toHaveCount(0)
    await fits()
  }
})
