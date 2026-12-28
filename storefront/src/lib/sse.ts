/** Одно событие потока. id остаётся от прошлого события, если сервер его не прислал: так велит стандарт. */
export interface SseEvent {
  id: string | null
  event: string
  data: string
}

/** Разбирает поток SSE по частям: граница куска может прийтись на середину строки. */
export class SseParser {
  private buffer = ''
  private id: string | null = null
  private event = ''
  private data: string[] = []

  push(chunk: string): SseEvent[] {
    const found: SseEvent[] = []
    this.buffer += chunk
    for (;;) {
      const end = this.buffer.search(/\r\n|\n|\r/)
      // Одиночный \r в конце куска может оказаться началом \r\n
      if (end < 0 || (this.buffer[end] === '\r' && end === this.buffer.length - 1)) return found
      const line = this.buffer.slice(0, end)
      this.buffer = this.buffer.slice(end + (this.buffer.startsWith('\r\n', end) ? 2 : 1))
      const event = this.accept(line)
      if (event) found.push(event)
    }
  }

  private accept(line: string): SseEvent | null {
    if (line === '') {
      const event = this.data.length > 0 ? { id: this.id, event: this.event || 'message', data: this.data.join('\n') } : null
      this.data = []
      this.event = ''
      return event
    }
    const colon = line.indexOf(':')
    if (colon === 0) return null // комментарий, например keep-alive
    const name = colon < 0 ? line : line.slice(0, colon)
    const value = colon < 0 ? '' : line.slice(colon + 1).replace(/^ /, '')
    if (name === 'id') this.id = value
    else if (name === 'event') this.event = value
    else if (name === 'data') this.data.push(value)
    return null
  }
}
