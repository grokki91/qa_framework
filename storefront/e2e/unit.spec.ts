import { expect, test } from '@playwright/test'
import { printable, withoutSecrets } from '../src/lib/journal'
import { SseParser } from '../src/lib/sse'

test('поток SSE разбирается, где бы ни прошла граница куска', () => {
  const text = 'id:7\nevent:status\ndata:{"a":1}\n\n:keep-alive\n\ndata: строка 1\r\ndata: строка 2\r\n\r\nid\ndata:x\n\n'
  const expected = [
    { id: '7', event: 'status', data: '{"a":1}' },
    { id: '7', event: 'message', data: 'строка 1\nстрока 2' },
    { id: '', event: 'message', data: 'x' },
  ]
  for (let size = 1; size <= text.length; size++) {
    const parser = new SseParser()
    const found = []
    for (let i = 0; i < text.length; i += size) found.push(...parser.push(text.slice(i, i + size)))
    expect(found, `кусками по ${size}`).toEqual(expected)
  }
})

test('журнал вычёркивает секреты на любой глубине, а странные ответы не трогает', () => {
  const jwt = 'eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc-_1'
  expect(withoutSecrets({ password: 'a', user: [{ refreshToken: 'b', name: 'c' }], note: `Bearer ${jwt}`, cardNumber: null }))
    .toEqual({ password: '•••', user: [{ refreshToken: '•••', name: 'c' }], note: 'Bearer •••', cardNumber: null })
  expect(printable(`<h1>502</h1> ${jwt}`)).toBe('<h1>502</h1> •••')
  expect(printable('{"context":{"db.user":"shop"}}')).toContain('db.user')
})
