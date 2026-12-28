import { http } from './http'
import { session, type Tokens } from './session'

export type Role = 'CUSTOMER' | 'SUPPORT' | 'ADMIN'

export interface User {
  id: string
  email: string
  name: string
  phone: string | null
  role: Role
  createdAt: string
}

export interface Page<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export interface Product {
  id: number
  sku: string
  name: string
  description: string
  category: string
  price: number
  stock: number
}

const get = async <T>(path: string) => (await http<T>('GET', path)).data

function query(params: Record<string, string | number | null | undefined>): string {
  const search = new URLSearchParams()
  for (const [name, value] of Object.entries(params)) {
    if (value !== null && value !== undefined && value !== '') search.set(name, String(value))
  }
  return search.size > 0 ? `?${search}` : ''
}

export const api = {
  async register(body: { email: string; password: string; name: string }) {
    await http<User>('POST', '/auth/register', { anonymous: true, body })
  },
  async login(email: string, password: string) {
    session.save((await http<Tokens>('POST', '/auth/login', { anonymous: true, body: { email, password } })).data)
  },
  /** Токены забываются в любом случае: пользователь попросил выйти. */
  async logout() {
    const tokens = session.get()
    try {
      if (tokens) await http('POST', '/auth/logout', { anonymous: true, body: { refreshToken: tokens.refreshToken } })
    } finally {
      session.end('logout')
    }
  },
  me: () => get<User>('/users/me'),

  products: (params: { q?: string; category?: string; minPrice?: string; maxPrice?: string; sort?: string; page?: number; size?: number }) =>
    get<Page<Product>>(`/products${query(params)}`),
  product: (id: string | number) => get<Product>(`/products/${id}`),
  categories: () => get<string[]>('/categories'),
}
