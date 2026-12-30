// 홈("/") 서버 렌더. vercel.json rewrite가 "/"를 여기로 보낸다.
//
// 요청 시점의 API 데이터로 첫 화면(배너 + 카드 12장)을 HTML에 넣고, 같은 데이터를
// window.__SSR__로 실어 브라우저가 hydrateRoot로 이어받는다. JS를 기다리지 않고
// 배너 금액이 첫 페인트에 뜬다(LCP).
//
// 실패하면(API 장애, 렌더 오류) 503을 준다. CDN은 오류를 받으면 마지막 정상 화면을 6시간까지 대신 준다.
// 200으로 주면 CDN이 정상으로 보고 사본을 안 쓴다. 사본도 없을 때만 503 본문(사전 렌더링 HTML)이 사용자에게 간다.
import { loadData, render } from '../dist-server/entry-server.js'
import template from '../dist-server/template.js'
import { ssrJson } from '../src/ssrJson.js'
import { uiVariant } from '../src/variant.js'

const ROOT_OPEN = '<div id="root">'

export function inject(html, appHtml, data) {
  const start = html.indexOf(ROOT_OPEN)
  // 못 찾으면 깨진 HTML이 200으로 CDN에 캐시된다. 던져서 사전 렌더링 HTML로 떨어진다.
  if (start === -1) throw new Error('template에 #root가 없다')
  const end = html.lastIndexOf('</div>', html.indexOf('</body>'))
  // null 칸은 싣지 않는다(isNew 제외). 이유와 예외는 src/ssrJson.js.
  const json = ssrJson(data)
  const out = html.slice(0, start)
    + `${ROOT_OPEN}${appHtml}</div>\n    <script>window.__SSR__=${json}</script>`
    + html.slice(end + '</div>'.length)
  return out
    // 배너는 이미 실려 있다. 먼저 보내던 fetch는 필요 없다.
    .replace(/<script>[^<]*__bannersEarly[^<]*<\/script>/, '')
    // main.jsx의 markVariantOnRoot와 같은 값. JS 전 첫 페인트도 같은 바 스타일로 그린다.
    .replace('<html lang="ko">', `<html lang="ko" data-variant="${uiVariant}">`)
}

export default async function handler(_req, res) {
  let body = template
  let status = 200
  try {
    // 프리뷰 시험용. 병합하지 않는다: 이 시각 뒤에는 API가 멈춘 것처럼 실패한다.
    if (process.env.VERCEL_ENV === 'preview' && Date.now() > Date.parse('2026-12-30T16:29:00Z')) throw new Error('프리뷰 시험')
    const data = await loadData()
    // 서버가 HTML을 그린 시각. 브라우저가 하이드레이션 동안 같은 시각으로 "n시 오픈"을 판정한다(src/pageNow.js).
    const renderedAt = Date.now()
    body = inject(template, await render(data), { ...data, renderedAt })
    res.setHeader('x-ssr', '1')
    // CDN이 5분 들고, 그 뒤 5분까지는 낡은 걸 주면서 뒤에서 새로 그린다.
    // 하루 세 번 바뀌는 금액이 최대 약 10분 늦는다(2026-10-14, 요청 수 줄이기). 실패한 응답은 CDN에 안 둔다.
    // stale-if-error: 6시간은 수집 회차 간격(최대 8시간 반)보다 짧다. 평소에 보일 수 있는 금액보다 크게 낡지 않는다.
    res.setHeader('CDN-Cache-Control', 'public, s-maxage=300, stale-while-revalidate=300, stale-if-error=21600')
  } catch (e) {
    console.error('[ssr] 실패, 사전 렌더링으로 대신한다:', e?.message)
    res.setHeader('x-ssr', '0')
    status = 503
  }
  res.setHeader('Content-Type', 'text/html; charset=utf-8')
  // 브라우저는 들고 있지 않는다.
  res.setHeader('Cache-Control', 'public, max-age=0, must-revalidate')
  res.status(status).send(body)
}
