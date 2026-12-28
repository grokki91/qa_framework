import { trainer } from './stand'

/** Тесты начинаются на исправной версии с начальными данными. */
export default () => trainer('POST', '/stand/clean')
