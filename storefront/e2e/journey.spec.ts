import { expect, test } from '@playwright/test'
import { logs, person, status } from './stand'

test('покупка целиком: от регистрации до двери', async ({ page, browser }) => {
  await test.step('регистрация и телефон для SMS', async () => {
    await page.goto('/login')
    await page.getByTestId('tab-register').click()
    await page.getByTestId('name').fill('Ирина Тестова')
    await page.getByTestId('email').fill(`ui-${crypto.randomUUID()}@qa.local`)
    await page.getByTestId('password').fill('Password1')
    await page.getByTestId('submit').click()
    await expect(page.getByTestId('user-name')).toHaveText('Ирина Тестова')
    await page.getByTestId('nav-profile').click()
    await page.getByTestId('profile-phone').fill(`+79${Date.now().toString().slice(-9)}`)
    await page.getByTestId('profile-save').click()
    await expect(page.getByTestId('profile-saved')).toBeVisible()
  })

  await test.step('корзина и купон', async () => {
    await page.getByTestId('search').fill('iskra')
    await page.getByTestId('search-submit').click()
    await page.getByTestId('product-3').click()
    await page.getByTestId('quantity').fill('2')
    await page.getByTestId('add-to-cart').click()
    await expect(page.getByTestId('cart-count')).toHaveText('1')
    await page.getByTestId('nav-cart').click()
    await page.getByTestId('coupon').fill('SUMMER24')
    await page.getByTestId('coupon-apply').click()
    await expect(page.getByTestId('error-code')).toHaveText('422 COUPON_EXPIRED')
    await page.getByTestId('coupon').fill('WELCOME10')
    await page.getByTestId('coupon-apply').click()
    await expect(page.getByTestId('discount')).toHaveText('398,00 ₽')
    await expect(page.getByTestId('total')).toHaveText(/3\s582,00 ₽/)
  })

  const orderId = await test.step('заказ', async () => {
    await page.getByTestId('to-checkout').click()
    await page.getByTestId('address').fill('Казань, ул. Проверочная, 7')
    const [request] = await Promise.all([
      page.waitForRequest(r => r.method() === 'POST' && r.url().endsWith('/api/v1/orders')),
      page.getByTestId('place-order').click(),
    ])
    expect(request.headers()['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/)
    await expect(status(page)).toHaveAttribute('data-status', 'NEW')
    await expect(page.getByTestId('cart-count')).toBeHidden()

    // Один поиск по номеру действия показывает весь путь
    const correlationId = request.headers()['x-correlation-id']!
    await expect(async () => {
      const found = await logs(correlationId)
      for (const step of [
        'HTTP POST /api/v1/orders -> 201', 'Заказ создан', 'Kafka: отправлено order.created', 'Kafka: получено order.created',
        'RabbitMQ: отправлено в обменник notifications', 'Уведомление отправлено channel=email',
      ]) expect(found).toContain(step)
      expect(found).toMatch(/^shop-/m)
      expect(found).toMatch(/^delivery-/m)
    }).toPass({ timeout: 15_000 })
    return page.url().split('/').pop()!
  })

  await test.step('оплата', async () => {
    await page.getByTestId('card-good').click()
    await page.getByTestId('pay').click()
    await expect(status(page)).toHaveAttribute('data-status', 'PAID')
  })

  // Метка исчезнет, если страница перезагрузится
  await page.evaluate(() => { document.body.dataset.mark = 'та же страница' })

  await test.step('поддержка собирает и отправляет', async () => {
    const support = await person(browser, 'support@qa.local')
    await support.getByTestId('nav-work').click()
    await support.getByTestId(`order-${orderId}`).click()
    for (const step of ['ASSEMBLING', 'SHIPPED']) {
      await expect(support.getByTestId('next-status')).toHaveValue(step)
      await support.getByTestId('change-status').click()
      await expect(status(page)).toHaveAttribute('data-status', step)
    }
    await expect(page.getByTestId('tracking')).toHaveAttribute('data-status', 'IN_TRANSIT')
    await support.context().close()
  })

  await test.step('курьер отдаёт', async () => {
    const courier = await person(browser)
    await courier.goto('/courier')
    const row = courier.getByTestId(`delivery-${orderId}`)
    await expect(row.getByTestId('delivery-address')).toHaveText('Казань, ул. Проверочная, 7')
    await row.getByTestId('deliver').click()
    await expect(status(page)).toHaveAttribute('data-status', 'DELIVERED')
    await expect(row).toBeHidden()
    await courier.context().close()
  })

  await expect(page.locator('body')).toHaveAttribute('data-mark', 'та же страница')
  await expect(page.getByTestId('stream-state')).toHaveAttribute('data-state', 'finished')
  await expect(page.getByTestId('history-event')).toHaveCount(5)

  await test.step('письма и SMS', async () => {
    await page.getByTestId('nav-notifications').click()
    await expect(page.getByTestId('notification')).toHaveCount(5)
    await expect(page.locator('[data-channel=sms]')).toContainText(`Заказ ${orderId} передан курьеру`)
    await expect(page.getByTestId('notifications')).toContainText(`Заказ ${orderId} доставлен`)
  })
})
