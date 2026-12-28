import { expect, test } from '@playwright/test'
import { login, Shop, status, trainer } from './stand'

const SESSION = 'storefront.session'

test('истёкший токен обновляется один раз, даже если его ждут несколько запросов', async ({ page }) => {
  const me = await Shop.register()
  const id = await me.order()
  await login(page, me.email)
  await page.evaluate(key => {
    const tokens = JSON.parse(localStorage.getItem(key)!)
    localStorage.setItem(key, JSON.stringify({ ...tokens, accessToken: 'истёк'.length + '.expired.token' }))
  }, SESSION)
  let refreshes = 0
  page.on('request', r => { if (r.url().endsWith('/auth/refresh')) refreshes++ })
  await page.goto(`/orders/${id}`)
  await expect(status(page)).toHaveAttribute('data-status', 'NEW')
  await expect(page.getByTestId('chat-state')).toHaveAttribute('data-state', 'live')
  await expect(page.getByTestId('stream-state')).toHaveAttribute('data-state', 'live')
  expect(refreshes).toBe(1)
})

test('выход завершает сессию на сервере', async ({ page }) => {
  await login(page, (await Shop.register()).email, '/profile')
  const refreshToken = await page.evaluate(key => JSON.parse(localStorage.getItem(key)!).refreshToken, SESSION)
  await page.getByTestId('logout').click()
  await expect(page.getByTestId('nav-login')).toBeVisible()
  const reply = await page.request.post('/api/v1/auth/refresh', { data: { refreshToken } })
  expect(reply.status()).toBe(401)
})

test('сброс стенда: готовый покупатель видит сообщение и свежие данные', async ({ page }) => {
  const buyer = await Shop.login('buyer@qa.local')
  await login(page, 'buyer@qa.local', '/orders/3')
  await buyer.call('PATCH', '/users/me', { name: 'Имя до сброса' })
  const support = await Shop.login('support@qa.local')
  if ((await buyer.call<{ status: string }>('GET', '/orders/3')).status === 'SHIPPED') {
    await support.call('PATCH', '/orders/3/status', { status: 'DELIVERED' })
  }
  await expect(status(page)).toHaveAttribute('data-status', 'DELIVERED')

  await trainer('POST', '/stand/reset-data')
  await expect(page.getByTestId('notice')).toContainText('сбросили', { timeout: 30_000 })
  await expect(status(page)).toHaveAttribute('data-status', 'SHIPPED')
  await expect(page.getByTestId('history-event')).toHaveCount(1)
  await expect(page.getByTestId('user-name')).toHaveText('Павел Покупатель')
})

test('сброс стенда: созданный покупатель попадает на вход, а не на вечную загрузку', async ({ page }) => {
  const me = await Shop.register()
  const id = await me.order('PAID')
  await login(page, me.email, `/orders/${id}`)
  await expect(page.getByTestId('stream-state')).toHaveAttribute('data-state', 'live')
  await trainer('POST', '/stand/reset-data')
  await expect(page.getByTestId('notice')).toContainText('сброса стенда', { timeout: 30_000 })
  await expect(page.getByTestId('email')).toBeVisible()
  await page.getByTestId('nav-home').click()
  await expect(page.getByTestId('product-card')).toHaveCount(12)
})
