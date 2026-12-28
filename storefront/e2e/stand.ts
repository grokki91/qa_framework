import { expect, type Browser, type Page } from '@playwright/test'
import { execFile } from 'node:child_process'
import net from 'node:net'
import { promisify } from 'node:util'

export const STOREFRONT = process.env.STOREFRONT_URL ?? 'http://localhost:3001'
const TRAINER = process.env.WEB_URL ?? 'http://localhost:3000'

export async function trainer(method: string, path: string, body?: unknown) {
  const response = await fetch(`${TRAINER}/api${path}`, {
    method, headers: { 'Content-Type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (!response.ok) throw new Error(`Тренажёр: ${method} ${path} — ${response.status} ${await response.text()}`)
}

/** Клиент API для подготовки данных. Ходит через тот же nginx, что и браузер. */
export class Shop {
  private constructor(private readonly token: string, readonly email: string) {}

  static async login(email: string): Promise<Shop> {
    const tokens = await call<{ accessToken: string }>('POST', '/auth/login', { email, password: 'Password1' })
    return new Shop(tokens.accessToken, email)
  }

  static async register(): Promise<Shop> {
    const email = `ui-${crypto.randomUUID()}@qa.local`
    await call('POST', '/auth/register', { email, password: 'Password1', name: 'Ирина Тестова' })
    return Shop.login(email)
  }

  call<T>(method: string, path: string, body?: unknown): Promise<T> {
    return call<T>(method, path, body, this.token)
  }

  /** Заказ, доведённый до нужного статуса. */
  async order(status: 'NEW' | 'PAID' | 'SHIPPED' = 'NEW'): Promise<number> {
    await this.call('POST', '/cart/items', { productId: 14, quantity: 1 })
    const { id } = await this.call<{ id: number }>('POST', '/orders', { address: 'Москва, ул. Проверочная, 7' })
    if (status !== 'NEW') await this.call('POST', `/orders/${id}/payment`, { cardNumber: '4242424242424242' })
    if (status === 'SHIPPED') await advance(id, 'ASSEMBLING', 'SHIPPED')
    return id
  }
}

async function call<T>(method: string, path: string, body?: unknown, token?: string): Promise<T> {
  const response = await fetch(`${STOREFRONT}/api/v1${path}`, {
    method, body: body === undefined ? undefined : JSON.stringify(body),
    headers: { 'Content-Type': 'application/json', ...(token && { Authorization: `Bearer ${token}` }) },
  })
  const text = await response.text()
  if (!response.ok) throw new Error(`${method} ${path} — ${response.status} ${text}`)
  return (text ? JSON.parse(text) : undefined) as T
}

export async function advance(orderId: number, ...statuses: string[]) {
  const support = await Shop.login('support@qa.local')
  for (const status of statuses) await support.call('PATCH', `/orders/${orderId}/status`, { status })
}

/** Курьер отвечает на свою задачу через тот же обменник, что и кнопка «Доставлено». */
export async function deliverAsCourier(orderId: number) {
  await expect(async () => {
    const { courierTaskId } = await call<{ courierTaskId: string | null }>('GET', `/deliveries/${orderId}`)
    expect(courierTaskId).toBeTruthy()
    await call('POST', '/courier/results', { taskId: courierTaskId, status: 'DELIVERED' })
  }).toPass({ timeout: 10_000 })
}

export async function login(page: Page, email: string, at = '/') {
  await page.goto(`/login?next=${encodeURIComponent(at)}`)
  await page.getByTestId('email').fill(email)
  await page.getByTestId('password').fill('Password1')
  await page.getByTestId('submit').click()
  await expect(page.getByTestId('user-name')).toBeVisible()
}

/** Отдельный человек со своим браузером. */
export async function person(browser: Browser, email?: string): Promise<Page> {
  const page = await (await browser.newContext({ baseURL: STOREFRONT, locale: 'ru' })).newPage()
  if (email) await login(page, email)
  return page
}

export const status = (page: Page) => page.getByTestId('order-status')

/** Строки лога двух сервисов, в которых есть этот текст. */
export async function logs(text: string): Promise<string> {
  const { stdout } = await promisify(execFile)('docker', ['compose', 'logs', '--no-color', '--since', '5m', 'shop', 'delivery'], {
    cwd: new URL('../..', import.meta.url).pathname, maxBuffer: 100 * 1024 * 1024,
  })
  return stdout.split('\n').filter(line => line.includes(text)).join('\n')
}

/**
 * Провод между браузером и магазином, который можно выдернуть. Соединения рвутся по-настоящему,
 * и страница ведёт себя так же, как при пропавшем интернете.
 */
export class Wire {
  private readonly sockets = new Set<net.Socket>()
  private state: 'whole' | 'cut' | 'deaf' = 'whole'
  private readonly server = net.createServer(client => this.join(client))

  static async create(): Promise<Wire> {
    const wire = new Wire()
    await new Promise<void>(resolve => wire.server.listen(0, '127.0.0.1', resolve))
    return wire
  }

  get url() {
    return `http://localhost:${(this.server.address() as net.AddressInfo).port}`
  }

  cut() {
    this.state = 'cut'
    this.sockets.forEach(s => s.destroy())
  }

  /** Запросы доходят, ответы теряются: худший вид обрыва для оформления заказа. */
  loseAnswers() {
    this.state = 'deaf'
  }

  repair() {
    if (this.state === 'deaf') this.sockets.forEach(s => s.destroy())
    this.state = 'whole'
  }

  close() {
    this.cut()
    this.server.close()
  }

  private join(client: net.Socket) {
    if (this.state === 'cut') return client.destroy()
    const target = new URL(STOREFRONT)
    const shop = net.connect(Number(target.port || 80), target.hostname)
    for (const [socket, other] of [[client, shop], [shop, client]] as const) {
      this.sockets.add(socket)
      socket.on('error', () => {})
      socket.on('close', () => { this.sockets.delete(socket); other.destroy() })
    }
    client.on('data', data => shop.write(data))
    shop.on('data', data => {
      if (this.state === 'deaf') client.destroy()
      else client.write(data)
    })
  }
}
