import { expect, test } from '@playwright/test'
import { login, person, Shop } from './stand'

test('администратор: сводка, клиенты, товар и чужая правка', async ({ page, browser }) => {
  const customer = await Shop.register()
  await login(page, 'admin@qa.local', '/admin')
  await expect(page.getByTestId('summary-orders')).toHaveText(/^\d+$/)
  await page.getByTestId('tab-customers').click()
  await expect(page.getByTestId('customers')).toContainText(customer.email)

  await page.getByTestId('tab-products').click()
  const sku = `UI-${Date.now()}`
  await page.getByTestId('new-product').click()
  await page.getByTestId('save-product').click()
  await expect(page.getByTestId('error-code')).toHaveText('400 VALIDATION_ERROR')
  for (const [field, value] of Object.entries({ sku, name: 'Тестовый товар', category: 'home', price: '1234,50', stock: '7' })) {
    await page.getByTestId(`product-${field}-input`).fill(value)
  }
  await page.getByTestId('save-product').click()
  const row = page.getByTestId(`row-${sku}`)
  await expect(row).toContainText('234,50 ₽')

  // Двое открыли один товар: второй узнаёт, что его версия устарела
  const colleague = await person(browser, 'admin@qa.local')
  await colleague.goto('/admin/products')
  await colleague.getByTestId(`row-${sku}`).getByTestId('edit').click()
  await expect(colleague.getByTestId('etag')).toHaveText('"v1"')
  await row.getByTestId('edit').click()
  await page.getByTestId('product-stock-input').fill('8')
  await page.getByTestId('save-product').click()
  await expect(page.getByTestId('product-form')).toBeHidden()
  await colleague.getByTestId('product-stock-input').fill('100')
  await colleague.getByTestId('save-product').click()
  await expect(colleague.getByTestId('error-code')).toHaveText('412 VERSION_MISMATCH')
  await colleague.getByTestId('reload-product').click()
  await expect(colleague.getByTestId('product-stock-input')).toHaveValue('8')
  await colleague.context().close()

  page.on('dialog', d => void d.accept())
  await row.getByTestId('delete').click()
  await expect(row).toBeHidden()
})

test('поддержка: фильтр и прыжок через шаг', async ({ page }) => {
  const id = await (await Shop.register()).order('PAID')
  await login(page, 'support@qa.local', '/support')
  await page.getByTestId('status-filter').selectOption('PAID')
  await page.getByTestId(`order-${id}`).click()
  await page.getByTestId('next-status').selectOption('DELIVERED')
  await page.getByTestId('change-status').click()
  await expect(page.getByTestId('error-code')).toHaveText('409 INVALID_STATUS_TRANSITION')
})
