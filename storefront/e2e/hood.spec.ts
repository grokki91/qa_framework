import { expect, test } from '@playwright/test'
import { login, Shop, status } from './stand'

test('панель «Под капотом» показывает обмен, но не секреты', async ({ page }) => {
  const me = await Shop.register()
  const id = await me.order()
  await login(page, me.email, `/orders/${id}`)
  await expect(page.getByTestId('hood')).toBeHidden()
  await page.getByTestId('card-good').click()
  await page.getByTestId('pay').click()
  await expect(status(page)).toHaveAttribute('data-status', 'PAID')

  await page.getByTestId('hood-toggle').click()
  const payment = page.getByTestId('hood-request').filter({ hasText: `/orders/${id}/payment` })
  await payment.locator('summary').click()
  await expect(payment).toContainText('POST')
  await expect(payment.getByTestId('hood-response')).toContainText('"PAID"')
  await expect(payment).toHaveAttribute('data-correlation-id', /^[0-9a-f-]{36}$/)

  const hidden: string[] = [await page.getByTestId('hood').innerText()]
  hidden.push((await page.getByTestId('hood').locator('pre').allTextContents()).join('\n'))
  await page.getByTestId('hood-tab-events').click()
  await expect(page.locator('[data-testid=hood-event][data-channel=SSE]')).toHaveCount(2)
  await expect(page.locator('[data-testid=hood-event][data-channel=WebSocket]').filter({ hasText: 'auth' })).toHaveCount(1)
  hidden.push(await page.getByTestId('hood').innerText())
  const tokens = await page.evaluate(() => JSON.parse(localStorage.getItem('storefront.session')!))
  for (const secret of ['Password1', '4242424242424242', tokens.accessToken, tokens.refreshToken]) expect(hidden.join('\n')).not.toContain(secret)
  expect(hidden.join('\n')).toContain('•••')

  await page.getByTestId('hood-tab-order').click()
  await expect(page.getByTestId('hood-sql').first()).toHaveText(`SELECT * FROM orders WHERE id = ${id};`)
  await expect(page.getByTestId('hood-logs')).toContainText(`order=${id}`)
  await expect(page.getByRole('link', { name: 'shop.orders' })).toHaveAttribute('href', /\/topics\/shop\.orders$/)
  await page.reload()
  await expect(page.getByTestId('hood')).toBeVisible()
  await page.getByTestId('hood-close').click()
  await expect(page.getByTestId('hood')).toBeHidden()
})
