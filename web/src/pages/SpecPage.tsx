import { useEffect } from 'react'
import { useLocation } from 'react-router'
import { api } from '../api'
import { ErrorNote, InlineText, PageTitle } from '../components'
import { useLoad, useStand } from '../hooks'

export function SpecPage() {
  const { data, error } = useLoad(api.requirements, 'requirements')
  const { hash } = useLocation()
  const shopUrl = useStand().data?.shopUrl

  useEffect(() => {
    if (data && hash) document.getElementById(hash.slice(1))?.scrollIntoView({ block: 'center' })
  }, [data, hash])

  return (
    <>
      <PageTitle title="Спецификация">
        Так магазин обязан себя вести. Всё, что отличается, — дефект. Пути указаны относительно <code>{shopUrl}/api/v1</code>.
      </PageTitle>
      <ErrorNote>{error}</ErrorNote>
      {data?.map(area => (
        <section key={area.area}>
          <h2>{area.area}</h2>
          <dl className="spec">
            {area.items.map(r => (
              <div key={r.id} id={r.id} className={hash === `#${r.id}` ? 'target' : undefined}>
                <dt>{r.id}</dt>
                <dd><InlineText>{r.text}</InlineText></dd>
              </div>
            ))}
          </dl>
        </section>
      ))}
    </>
  )
}
