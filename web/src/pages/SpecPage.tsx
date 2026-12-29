import { useEffect } from 'react'
import { useLocation } from 'react-router'
import { api } from '../api'
import { ErrorNote, InlineText, PageTitle, standSections } from '../components'
import { useLoad, useStand } from '../hooks'

export function SpecPage() {
  const { data, error } = useLoad(api.requirements, 'requirements')
  const { hash } = useLocation()
  const links = useStand().data?.links

  useEffect(() => {
    if (data && hash) document.getElementById(hash.slice(1))?.scrollIntoView({ block: 'center' })
  }, [data, hash])

  return (
    <>
      <PageTitle title="Спецификация">
        Так стенд обязан себя вести. Всё, что отличается, — дефект. Пути магазина начинаются с <code>{links?.shop}/api/v1</code>, пути доставки — с <code>{links?.delivery}/api/v1</code>.
      </PageTitle>
      <ErrorNote>{error}</ErrorNote>
      {data && standSections.map(section => (
        <section key={section.id} className="spec-section">
          <h2>{section.title}</h2>
          {data.filter(area => area.section === section.id).map(area => (
            <section key={area.area}>
              <h3>{area.area}</h3>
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
        </section>
      ))}
    </>
  )
}
