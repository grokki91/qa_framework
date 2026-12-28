import { expect, test } from '@playwright/test'
import { advance, deliverAsCourier, login, Shop, status, trainer, Wire } from './stand'

test('банк отклоняет оплату, вторая попытка проходит', async ({ page }) => {
  const me = await Shop.register()
  const id = await me.order()
  await login(page, me.email, `/orders/${id}`)
  await page.getByTestId('card-bad').click()
  await page.getByTestId('pay').click()
  await expect(page.getByTestId('error-code')).toHaveText('402 PAYMENT_DECLINED')
  await expect(status(page)).toHaveAttribute('data-status', 'NEW')
  await page.getByTestId('card').fill('1234')
  await page.getByTestId('pay').click()
  await expect(page.getByTestId('error-code')).toHaveText('400 VALIDATION_ERROR')
  await page.getByTestId('card-good').click()
  await page.getByTestId('pay').click()
  await expect(status(page)).toHaveAttribute('data-status', 'PAID')
})

test('обрыв SSE ничего не теряет и не повторяет', async ({ browser }) => {
  const wire = await Wire.create()
  const page = await (await browser.newContext({ baseURL: wire.url })).newPage()
  const me = await Shop.register()
  const id = await me.order('PAID')
  await login(page, me.email, `/orders/${id}`)
  await expect(page.getByTestId('history-event')).toHaveCount(2)
  const lastId = await page.getByTestId('history-event').last().getAttribute('data-event-id')

  wire.cut()
  await expect(page.getByTestId('stream-state')).toHaveAttribute('data-state', 'broken')
  await advance(id, 'ASSEMBLING', 'SHIPPED')
  const resumed = page.waitForRequest(r => r.url().endsWith(`/orders/${id}/events`))
  wire.repair()

  await expect(status(page)).toHaveAttribute('data-status', 'SHIPPED', { timeout: 20_000 })
  expect((await resumed).headers()['last-event-id']).toBe(lastId)
  const seen = () => page.getByTestId('history-event').evaluateAll(all => all.map(e => (e as HTMLElement).dataset.status))
  expect(await seen()).toEqual(['NEW', 'PAID', 'ASSEMBLING', 'SHIPPED'])

  // После последнего статуса сервер отвечает 204, и новых подключений нет
  await deliverAsCourier(id)
  await expect(page.getByTestId('stream-state')).toHaveAttribute('data-state', 'finished')
  expect(await seen()).toEqual(['NEW', 'PAID', 'ASSEMBLING', 'SHIPPED', 'DELIVERED'])
  let more = 0
  page.on('request', r => { if (r.url().endsWith('/events')) more++ })
  await page.waitForTimeout(4_000)
  expect(more).toBe(0)
  wire.close()
})

test('ответ на оформление потерялся: повтор возвращает тот же заказ', async ({ browser }) => {
  const wire = await Wire.create()
  const page = await (await browser.newContext({ baseURL: wire.url })).newPage()
  const me = await Shop.register()
  await me.call('POST', '/cart/items', { productId: 14, quantity: 1 })
  await login(page, me.email, '/checkout')
  await page.getByTestId('address').fill('Москва')

  wire.loseAnswers()
  await page.getByTestId('place-order').click()
  await expect(page.getByTestId('error-code')).toHaveText('NETWORK_ERROR')
  wire.repair()
  await page.getByTestId('place-order').click()
  await expect(page.getByTestId('notice')).toContainText('уже был оформлен')
  await expect(status(page)).toHaveAttribute('data-status', 'NEW')
  expect((await me.call<{ totalElements: number }>('GET', '/orders')).totalElements).toBe(1)
  wire.close()
})

test('отмена: до сборки можно, после — отказ магазина виден', async ({ page }) => {
  const me = await Shop.register()
  const [early, late] = [await me.order('PAID'), await me.order('SHIPPED')]
  await login(page, me.email, `/orders/${early}`)
  await page.getByTestId('cancel').click()
  await expect(status(page)).toHaveAttribute('data-status', 'CANCELLED')
  await page.goto(`/orders/${late}`)
  await page.getByTestId('cancel').click()
  await expect(page.getByTestId('error-code')).toHaveText('409 INVALID_STATUS_TRANSITION')
  await expect(status(page)).toHaveAttribute('data-status', 'SHIPPED')
})

test('чужой заказ не открывается, экраны сотрудников отвечают 403', async ({ page }) => {
  const id = await (await Shop.register()).order()
  await login(page, (await Shop.register()).email, `/orders/${id}`)
  await expect(page.getByTestId('error-code')).toHaveText('404 ORDER_NOT_FOUND')
  for (const path of ['/support', '/admin', '/admin/customers']) {
    await page.goto(path)
    await expect(page.getByTestId('error-code')).toHaveText('403 FORBIDDEN')
  }
  // Сотрудник открывает любой заказ, но его поток статусов закрыт и для него
  await page.goto('/profile')
  await page.getByTestId('logout').click()
  await expect(page.getByTestId('nav-login')).toBeVisible()
  await login(page, 'support@qa.local', `/orders/${id}`)
  await expect(page.getByTestId('order-title')).toHaveText(`Заказ № ${id}`)
  await expect(page.getByTestId('stream-state')).toHaveAttribute('data-state', 'refused')
})

test.describe('интерфейс не прячет дефекты', () => {
  test.afterEach(() => trainer('POST', '/stand/clean'))

  test('поток промолчал — статус на экране старый', async ({ page }) => {
    const me = await Shop.register()
    const id = await me.order('SHIPPED')
    await login(page, me.email, `/orders/${id}`)
    await expect(page.getByTestId('history-event')).toHaveCount(4)
    await trainer('PUT', '/faults', { faultIds: ['flow.courier-not-streamed'] })
    await deliverAsCourier(id)
    await expect(async () => expect((await me.call<{ status: string }>('GET', `/orders/${id}`)).status).toBe('DELIVERED')).toPass()
    await page.waitForTimeout(3_000)
    await expect(status(page)).toHaveAttribute('data-status', 'SHIPPED')
    await page.reload()
    await expect(status(page)).toHaveAttribute('data-status', 'DELIVERED')
  })

  test('незнакомый статус и отрицательная сумма видны как есть', async ({ page }) => {
    await trainer('PUT', '/faults', { faultIds: ['contract.status-enum', 'cart.patch-quantity'] })
    const me = await Shop.register()
    const id = await me.order('SHIPPED')
    await login(page, me.email, `/orders/${id}`)
    await expect(page.getByTestId('tracking')).toHaveText(/ON_THE_WAY/)
    await me.call('POST', '/cart/items', { productId: 14, quantity: 1 })
    await page.goto('/cart')
    await page.getByTestId('item-quantity').fill('-5')
    await page.getByTestId('item-quantity').press('Enter')
    await expect(page.getByTestId('line-total')).toHaveText(/[-−]3\s450,00 ₽/)
  })
})
