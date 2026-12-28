/** Рисунки товаров. В API картинок нет, поэтому рисунок подбирается по названию, а фон — по категории. */
const drawings: [RegExp, string][] = [
  [/наушник/i, 'M12 38v-6a20 20 0 0 1 40 0v6M8 40a4 4 0 0 1 4-4h2a4 4 0 0 1 4 4v8a4 4 0 0 1-4 4h-2a4 4 0 0 1-4-4zM46 40a4 4 0 0 1 4-4h2a4 4 0 0 1 4 4v8a4 4 0 0 1-4 4h-2a4 4 0 0 1-4-4z'],
  [/клавиатур/i, 'M10 20h44a4 4 0 0 1 4 4v18a4 4 0 0 1-4 4H10a4 4 0 0 1-4-4V24a4 4 0 0 1 4-4zM14 28h3M23 28h3M32 28h3M41 28h3M50 28h1M14 34h3M23 34h3M32 34h3M41 34h3M50 34h1M20 40h24'],
  [/мышь/i, 'M32 10a13 13 0 0 1 13 13v18a13 13 0 0 1-26 0V23a13 13 0 0 1 13-13zM32 18v8'],
  [/монитор/i, 'M11 12h42a3 3 0 0 1 3 3v26a3 3 0 0 1-3 3H11a3 3 0 0 1-3-3V15a3 3 0 0 1 3-3zM32 44v9M22 54h20M16 34l10-10'],
  [/кабель/i, 'M12 10h12v12H12zM15 10V6M21 10V6M18 22v16a10 10 0 0 0 20 0V26a8 8 0 0 1 16 0v14M49 40h10v14H49z'],
  [/камер/i, 'M32 8a18 18 0 1 1 0 36 18 18 0 0 1 0-36zM32 19a7 7 0 1 1 0 14 7 7 0 0 1 0-14zM32 44v8M20 54h24'],
  [/блокнот/i, 'M18 8h30a4 4 0 0 1 4 4v40a4 4 0 0 1-4 4H18zM12 16h10M12 26h10M12 36h10M12 46h10M30 22h14M30 30h14M30 38h8'],
  [/книг/i, 'M16 8h34v40H18a5 5 0 0 0-5 5V13a5 5 0 0 1 3-5zM13 53a4 4 0 0 0 4 4h33v-9M24 20h16M24 28h10'],
  [/ламп/i, 'M20 56h24M32 56V40M32 40L20 28l16-16 12 12-16 16M44 30l8 8M36 44l4 8M20 28l-4-4 16-16 4 4'],
  [/кружк/i, 'M12 18h32v28a8 8 0 0 1-8 8H20a8 8 0 0 1-8-8zM44 24h4a8 8 0 0 1 0 16h-4M22 6v6M32 6v6'],
  [/плед/i, 'M10 14h44v32H10zM10 24h44M10 36h44M24 14v32M40 14v32M14 46v6M22 46v6M30 46v6M38 46v6M46 46v6'],
  [/термос/i, 'M24 8h16v10H24zM21 18h22v34a4 4 0 0 1-4 4H25a4 4 0 0 1-4-4zM21 28h22M30 36v10'],
  [/стикер/i, 'M10 10h30v22L30 42H10zM30 42V32h10M22 48h22a8 8 0 0 0 8-8V20'],
  [/коврик/i, 'M10 46a8 8 0 1 0 8-8 4 4 0 1 0 4 4M18 38h38v16H18M28 38v16'],
  [/гантел/i, 'M8 26v12M14 20v24M20 24v16M20 32h24M44 24v16M50 20v24M56 26v12'],
  [/скакалк/i, 'M14 8v14M50 8v14M11 8h6v14h-6zM47 8h6v14h-6zM14 22c0 44 36 44 36 0'],
  [/бутылк/i, 'M27 6h10v8H27zM25 14h14l4 10v28a4 4 0 0 1-4 4H25a4 4 0 0 1-4-4V24zM21 34h22'],
  [/рюкзак/i, 'M24 14a8 8 0 0 1 16 0M16 28a14 14 0 0 1 32 0v24a4 4 0 0 1-4 4H20a4 4 0 0 1-4-4zM22 38h20v18M22 56V38M28 28h8M16 36h-4v12h4M48 36h4v12h-4'],
  [/баг/i, 'M32 20a12 14 0 0 1 12 14v6a12 14 0 0 1-24 0v-6a12 14 0 0 1 12-14zM26 21l-5-9M38 21l5-9M20 32H9M55 32H44M20 42l-9 5M44 42l9 5M32 28v26'],
  [/значок/i, 'M32 8a16 16 0 1 1 0 32 16 16 0 0 1 0-32zM23 37l-5 19 14-7 14 7-5-19M25 24l5 5 9-10'],
]

const BOX = 'M10 20l22-10 22 10v26L32 56 10 46zM10 20l22 10 22-10M32 30v26'

export function ProductArt({ name, category }: { name: string; category: string }) {
  const path = drawings.find(([pattern]) => pattern.test(name))?.[1] ?? BOX
  return (
    <span className="art" data-category={category} aria-hidden="true">
      <svg viewBox="0 0 64 64" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round"><path d={path} /></svg>
    </span>
  )
}

const icons = {
  catalog: 'M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z',
  cart: 'M3 4h2.5l2 11h10l2-8H6.5M9 20h.01M16 20h.01',
  orders: 'M4 8l8-4 8 4v8l-8 4-8-4zM4 8l8 4 8-4M12 12v8',
  profile: 'M12 4a4 4 0 1 1 0 8 4 4 0 0 1 0-8zM4 20c1-4 4-6 8-6s7 2 8 6',
  bell: 'M6 10a6 6 0 0 1 12 0c0 6 2 7 2 7H4s2-1 2-7M10 20h4',
  search: 'M10.5 4a6.5 6.5 0 1 1 0 13 6.5 6.5 0 0 1 0-13zM15.5 15.5L20 20',
  hood: 'M8 7l-5 5 5 5M16 7l5 5-5 5M13.5 5l-3 14',
  work: 'M4 8h16v11H4zM9 8V5h6v3M4 13h16',
  login: 'M10 4h8v16h-8M4 12h10M10 8l4 4-4 4',
}

export function Icon({ name }: { name: keyof typeof icons }) {
  return <svg className="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={icons[name]} /></svg>
}
