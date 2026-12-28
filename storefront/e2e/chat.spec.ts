import { expect, test } from '@playwright/test'
import { login, person, Shop, Wire } from './stand'

const texts = (page: import('@playwright/test').Page) => page.getByTestId('message-text').allTextContents()

test('покупатель и поддержка переписываются, разметка остаётся текстом', async ({ page, browser }) => {
  const me = await Shop.register()
  const id = await me.order()
  await login(page, me.email, `/orders/${id}`)
  const support = await person(browser, 'support@qa.local')
  await support.goto(`/support/orders/${id}`)

  await page.getByTestId('chat-input').fill('<img src=x onerror="document.title=\'взлом\'"> где заказ?')
  await page.getByTestId('chat-send').click()
  await expect(support.getByTestId('message-text')).toHaveText('<img src=x onerror="document.title=\'взлом\'"> где заказ?')
  await support.getByTestId('chat-input').fill('Уже собираем')
  await support.getByTestId('chat-input').press('Enter')
  await expect(page.locator('[data-role=SUPPORT]')).toContainText('Уже собираем')
  await expect(page.locator('[data-testid=messages] img')).toHaveCount(0)
  await expect(page).not.toHaveTitle('взлом')

  // Отказ сервера виден, а соединение живёт дальше
  await page.getByTestId('chat-input').fill('я'.repeat(501))
  await page.getByTestId('chat-send').click()
  await expect(page.getByTestId('chat').getByTestId('error-code')).toHaveText('VALIDATION_ERROR')
  await expect(page.getByTestId('chat-state')).toHaveAttribute('data-state', 'live')
  await support.context().close()
})

test('после обрыва чат догоняет пропущенное и отправляет своё один раз', async ({ browser }) => {
  const wire = await Wire.create()
  const page = await (await browser.newContext({ baseURL: wire.url })).newPage()
  const me = await Shop.register()
  const id = await me.order()
  await login(page, me.email, `/orders/${id}`)
  await page.getByTestId('chat-input').fill('первое')
  await page.getByTestId('chat-send').click()
  await expect(page.getByTestId('message')).toHaveCount(1)

  wire.cut()
  await expect(page.getByTestId('chat-state')).toHaveAttribute('data-state', 'broken')
  const support = await person(browser, 'support@qa.local')
  await support.goto(`/support/orders/${id}`)
  await expect(support.getByTestId('message')).toHaveCount(1)
  await support.getByTestId('chat-input').fill('пока вас не было')
  await support.getByTestId('chat-send').click()
  await expect(support.getByTestId('message')).toHaveCount(2)
  await page.getByTestId('chat-input').fill('написано без связи')
  await page.getByTestId('chat-send').click()
  await expect(page.getByTestId('pending-message')).toHaveCount(1)

  wire.repair()
  await expect(page.getByTestId('message')).toHaveCount(3, { timeout: 20_000 })
  await expect(page.getByTestId('pending-message')).toHaveCount(0)
  expect(await texts(page)).toEqual(['первое', 'пока вас не было', 'написано без связи'])
  await expect(support.getByTestId('message')).toHaveCount(3)

  // Сообщение дошло, а подтверждение потерялось: повтор с тем же clientId не создаёт второе
  wire.loseAnswers()
  await page.getByTestId('chat-input').fill('ответ потерялся')
  await page.getByTestId('chat-send').click()
  await expect(support.getByTestId('message')).toHaveCount(4)
  wire.repair()
  await expect(page.getByTestId('message')).toHaveCount(4, { timeout: 20_000 })
  await expect(page.getByTestId('pending-message')).toHaveCount(0)
  await support.reload()
  await expect(support.getByTestId('message')).toHaveCount(4)
  await support.context().close()
  wire.close()
})
