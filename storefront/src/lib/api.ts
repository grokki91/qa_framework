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

export interface Cart {
  items: { productId: number; sku: string; name: string; unitPrice: number; quantity: number; lineTotal: number }[]
  couponCode: string | null
  subtotal: number
  discount: number
  deliveryFee: number
  total: number
}

export type OrderStatus = 'NEW' | 'PAID' | 'ASSEMBLING' | 'SHIPPED' | 'DELIVERED' | 'CANCELLED'

export interface OrderSummary {
  id: number
  status: OrderStatus
  total: number
  createdAt: string
}

export interface Order extends OrderSummary {
  address: string
  comment: string | null
  couponCode: string | null
  items: { productId: number; name: string; unitPrice: number; quantity: number; lineTotal: number }[]
  subtotal: number
  discount: number
  deliveryFee: number
}

export interface Tracking {
  orderId: number
  status: OrderStatus
  delivery: { status: string; updatedAt: string } | null
  deliveryAvailable: boolean
}

export interface Review {
  id: number
  rating: number
  text: string
  author: string
}

/** Письмо или SMS, которое отправила служба доставки. */
export interface Notification {
  notificationId: string
  channel: string
  recipient: string
  orderId: number | null
  text: string
  attempts: number
  sentAt: string
}

/** Доставка глазами курьера. Без courierTaskId отчитаться не о чем: так выглядят готовые заказы стенда. */
export interface Delivery {
  orderId: number
  status: string
  address: string
  courierTaskId: string | null
  updatedAt: string
}

export type ProductDraft = Omit<Product, 'id'>

export interface Summary {
  customers: number
  orders: number
  revenue: number
  soldOutProducts: number
}

export interface Customer {
  id: string
  email: string
  name: string
  phone: string | null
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
  me: async (background = false) => (await http<User>('GET', '/users/me', { background })).data,

  products: (params: { q?: string; category?: string; minPrice?: string; maxPrice?: string; sort?: string; page?: number; size?: number }) =>
    get<Page<Product>>(`/products${query(params)}`),
  product: (id: string | number) => get<Product>(`/products/${id}`),
  categories: () => get<string[]>('/categories'),

  reviews: (productId: number) => get<Review[]>(`/products/${productId}/reviews`),
  addReview: (productId: number, body: { rating: number; text: string }) => http<Review>('POST', `/products/${productId}/reviews`, { body }),

  updateProfile: async (body: { name: string | null; phone: string | null }) => (await http<User>('PATCH', '/users/me', { body })).data,
  changePassword: (body: { currentPassword: string; newPassword: string }) => http('POST', '/users/me/password', { body }),
  avatar: async (userId: string) => (await http<Blob>('GET', `/users/${userId}/avatar`, { expect: 'blob' })).data,
  uploadAvatar(file: File) {
    const form = new FormData()
    form.set('file', file)
    return http('POST', '/users/me/avatar', { form })
  },

  notifications: (recipient: string) => get<Notification[]>(`/notifications${query({ recipient })}`),

  cart: () => get<Cart>('/cart'),
  addToCart: async (productId: number, quantity: number) => (await http<Cart>('POST', '/cart/items', { body: { productId, quantity } })).data,
  changeQuantity: async (productId: number, quantity: number) => (await http<Cart>('PATCH', `/cart/items/${productId}`, { body: { quantity } })).data,
  removeFromCart: async (productId: number) => (await http<Cart>('DELETE', `/cart/items/${productId}`)).data,
  applyCoupon: async (code: string) => (await http<Cart>('PUT', '/cart/coupon', { body: { code } })).data,
  removeCoupon: async () => (await http<Cart>('DELETE', '/cart/coupon')).data,

  async placeOrder(body: { address: string; comment: string | null }, idempotencyKey: string) {
    const reply = await http<Order>('POST', '/orders', { body, headers: { 'Idempotency-Key': idempotencyKey } })
    return { order: reply.data, replayed: reply.headers.get('Idempotent-Replay') === 'true' }
  },
  orders: (params: { status?: string; page?: number; size?: number }) => get<Page<OrderSummary>>(`/orders${query(params)}`),
  order: (id: string | number) => get<Order>(`/orders/${id}`),
  pay: async (id: number, cardNumber: string) => (await http<Order>('POST', `/orders/${id}/payment`, { body: { cardNumber } })).data,
  cancel: async (id: number) => (await http<Order>('POST', `/orders/${id}/cancel`)).data,
  tracking: (id: number) => get<Tracking>(`/orders/${id}/tracking`),

  allOrders: (params: { status?: string; page?: number; size?: number }) => get<Page<OrderSummary>>(`/support/orders${query(params)}`),
  changeStatus: async (id: number, status: string) => (await http<Order>('PATCH', `/orders/${id}/status`, { body: { status } })).data,

  async productForEdit(id: number) {
    const reply = await http<Product>('GET', `/products/${id}`)
    return { product: reply.data, etag: reply.headers.get('ETag') }
  },
  createProduct: (body: ProductDraft) => http<Product>('POST', '/products', { body }),
  updateProduct: (id: number, etag: string | null, body: ProductDraft) =>
    http<Product>('PUT', `/products/${id}`, { body, headers: etag ? { 'If-Match': etag } : {} }),
  deleteProduct: (id: number) => http('DELETE', `/products/${id}`),
  summary: () => get<Summary>('/admin/summary'),
  customers: () => get<Customer[]>('/admin/customers'),

  deliveries: (status: string) => get<Delivery[]>(`/deliveries${query({ status })}`),
  courierResult: (taskId: string) => http('POST', '/courier/results', { body: { taskId, status: 'DELIVERED' } }),
}
