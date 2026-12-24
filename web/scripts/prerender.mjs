// 빌드 결과에 크롤러가 읽을 본문을 심는다.
//
// 왜 필요한가 — Vite가 내는 index.html은 1.1KB짜리
// `<div id="root"></div>` 하나다. 크롤러가 받는 HTML에 브랜드 이름이
// 한 글자도 없어서, 검색으로는 서비스 이름("오늘의할인")을 이미 아는
// 사람만 찾아온다. 정작 유입이 될 말("교촌치킨 할인")에는 걸릴 근거가
// 없다.
//
// 홈("/")은 요청 때 api/ssr.js가 서버 렌더하고 브라우저가 hydrateRoot로 잇는다. 여기서 심는 홈 본문은
// 그 서버 렌더가 실패할 때 대신 나가는 사전 렌더링 HTML이다(ssr.js가 이 파일을 template.js로 쓴다).
// 브랜드 페이지(/brand/이름)는 이 파일이 찍은 정적 HTML이 그대로 나가고, 앱 번들이 붙어 화면을 다시 그린다.
// 내용이 같으므로 클로킹이 아니다.
//
// API가 죽어 있으면 심지 않고 그냥 넘어간다. 배포를 막을 일이 아니다.
import { readFile, writeFile, mkdir } from 'node:fs/promises'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { loadEnv } from 'vite'
import { resolveApiBase } from '../src/apiBase.js'
import { displayBestAmount, isBundle } from '../src/filters.js'
import { OWN_LABEL } from '../src/platforms.js'

const DIST = fileURLToPath(new URL('../dist/', import.meta.url))
const SITE = process.env.SITE_ORIGIN ?? 'https://beggars-five.vercel.app'
const env = loadEnv('production', fileURLToPath(new URL('..', import.meta.url)), '')
const API = `${resolveApiBase(env.VITE_API_BASE_URL, env.VITE_APP_ENV)}/api/brands`

const PLATFORM_LABEL = {
  baemin: '배달의민족',
  coupangeats: '쿠팡이츠',
  ddangyo: '땡겨요',
  yogiyo: '요기요',
}

const CATEGORY_LABEL = {
  chicken: '치킨', pizza: '피자', fastfood: '패스트푸드', snack: '분식',
  cafe: '카페/디저트', convenience: '편의점', korean: '한식', chinese: '중식',
  western: '양식', japanese: '일식', asian: '아시안',
}

function esc(s) {
  return String(s).replace(/[&<>"']/g, (c) => (
    { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]
  ))
}

const won = (n) => `${Number(n).toLocaleString('ko-KR')}원`

// 자사 오퍼(own)는 PLATFORM_LABEL에 없다. 키를 그대로 찍지 않고 앱 화면과 같은 이름을 쓴다.
const appLabel = (platform) => PLATFORM_LABEL[platform] ?? (platform === 'own' ? OWN_LABEL : platform)

// 묶음 행사(1+1)의 amount는 정렬용 값이라 금액으로 적지 않는다. 원문을 적고, 원문이 없으면 null.
const amountText = (o) => (isBundle(o) ? (o.rawText || null) : won(o.amount))

// 오퍼 한 줄. 금액을 못 읽은 오퍼(rawText만 있는 것)는 싣지 않는다 —
// 검색 결과에 "확인 필요"만 늘어놔 봐야 누른 사람이 속는다.
function offerLine(o) {
  if (o.amount == null) return null
  const text = amountText(o)
  if (text == null) return null
  const bits = [`${appLabel(o.platform)} ${text}`]
  if (o.qualifier) bits.push(`(${o.qualifier})`)
  if (o.minOrderAmount != null) bits.push(`· ${won(o.minOrderAmount)} 이상`)
  if (o.expiresAt) bits.push(`· ${o.expiresAt}까지`)
  return bits.join(' ')
}

// 브랜드 이름을 상세 페이지로 잇는다.
//
// 크롤러는 링크를 타고 다니며 페이지를 찾는다. 여기에 링크가 없던 동안
// 브랜드 상세 110여 장은 sitemap.xml로만 발견됐고, 홈이 쌓은 신뢰가
// 그쪽으로 흐르지 않았다(실측 2026-08-28: 홈 프리렌더 본문의 <a> 0개).
//
// 링크가 404가 될 일은 없다. 이 함수는 금액을 읽은 오퍼가 하나도 없으면
// null을 돌려주고, 상세 페이지를 만드는 `listed`도 같은 조건으로 거른다 —
// 블록이 그려졌다는 것 자체가 그 브랜드에 페이지가 있다는 뜻이다.
//
// 상대 경로를 쓴다. 프리뷰 배포는 도메인이 매번 달라서 절대 주소를 박으면
// 프리뷰에서 운영 사이트로 튄다. canonical·sitemap은 절대 주소가 필요하지만
// 내부 링크는 상대여도 검색엔진이 똑같이 따라간다.
//
// 화면은 안 변한다 — 하이드레이션되면 React가 이 자리를 통째로 덮는다.
function brandBlock(b) {
  const lines = (b.offers ?? []).map(offerLine).filter(Boolean)
  if (lines.length === 0) return null
  const cat = CATEGORY_LABEL[b.category]
  const href = `/brand/${encodeURIComponent(slugOf(b.name))}`
  return [
    '      <li>',
    `        <h3><a href="${href}">${esc(b.name)}</a>${cat ? ` <span>${esc(cat)}</span>` : ''}</h3>`,
    '        <ul>',
    ...lines.map((l) => `          <li>${esc(l)}</li>`),
    '        </ul>',
    '      </li>',
  ].join('\n')
}

// 심어둔 본문은 JS가 붙기 전까지 화면에 그대로 보인다. 손대지 않으면
// 스타일 없는 날것 목록이 잠깐 떴다가 사라져 고장 난 것처럼 읽힌다.
//
// 감추지는 않는다. 숨긴 텍스트는 검색엔진이 싫어하고, 무엇보다 이건
// 진짜 내용이다. 실측에서 세션 58%가 3.8초 만에 아무것도 안 누르고
// 나갔는데, 그중 일부는 데이터가 도착하기 전에 나간 것으로 보인다.
// 첫 페인트에 진짜 목록이 떠 있는 편이 스켈레톤보다 낫다.
const BOOT_STYLE = `
    <style id="prerender-style">
      /* 셀렉터를 전부 .seo 아래로 묶는다.
         한때 #root > main 같은 요소 셀렉터로 썼다가, 앱이 렌더한 <main>에
         margin:0이 걸려 가운데 정렬이 죽었다. 심어둔 HTML에만 붙는
         클래스를 쓰면 앱 스타일과 겹칠 길이 없다. */
      .seo {
        max-width: 720px;
        margin: 0 auto;
        padding: 0 1rem;
        font-family: Pretendard, system-ui, sans-serif;
        color: #171717;
      }
      .seo h1 { font-size: 1.35rem; margin: 1.25rem 0 .35rem; }
      .seo h2 { font-size: 1rem; color: #666; margin: 1.25rem 0 .75rem; }
      .seo h3 { font-size: 1rem; margin: 0 0 .4rem; }
      .seo h3 span { font-size: .78rem; color: #888; font-weight: 500; }
      .seo p { margin: 0 0 .6rem; color: #666; font-size: .9rem; line-height: 1.6; }
      .seo ul { list-style: none; margin: 0; padding: 0; }
      .seo > ul > li, .seo section {
        border: 1px solid #eaeaea;
        border-radius: 12px;
        padding: .85rem 1rem;
        margin-bottom: .6rem;
      }
      .seo li { font-size: .88rem; color: #444; line-height: 1.7; }
      .seo dl { margin: 0; font-size: .88rem; line-height: 1.7; }
      .seo dt { color: #888; float: left; clear: left; width: 7.5rem; }
      .seo dd { margin: 0 0 0 7.5rem; color: #333; }
      .seo footer, .seo.footer { font-size: .75rem; color: #999; }
      .seo a { color: #1f6c9f; }
      /* 홈의 브랜드 이름만 링크 색을 뺀다.
         이 자리는 하이드레이션 전 0.5초 동안 사람 눈에 스친다. 브랜드
         108개가 전부 파란 밑줄로 깔리면 링크팜처럼 읽힌다. 크롤러는
         색이 아니라 <a>가 있는지만 보므로 링크로서의 값은 그대로다.
         브랜드 상세 페이지의 링크(형제 브랜드·홈 복귀)는 사람이 실제로
         누르는 것이라 그대로 둔다 — 거기엔 h3 안에 링크가 없다. */
      .seo h3 a { color: inherit; text-decoration: none; }
      /* 홈 맨 아래 브랜드 목록(brandNav). 사람에게도 보이는 작은 바닥글이다. */
      .brand-index { max-width: 720px; margin: 2rem auto 1.5rem; padding: 0 1rem; font-size: .8rem; color: #888; }
      .brand-index summary { font-size: .85rem; font-weight: 600; color: #666; cursor: pointer; padding: .25rem 0; }
      .brand-index details[open] summary { margin-bottom: .5rem; }
      .brand-index ul { list-style: none; margin: 0; padding: 0; display: flex; flex-wrap: wrap; gap: .25rem .75rem; }
      .brand-index a { color: #888; text-decoration: none; }
      .brand-index a:hover { text-decoration: underline; }
    </style>`

function bodyHtml(brands, today) {
  const blocks = brands.map(brandBlock).filter(Boolean)
  const names = brands.map((b) => b.name)
  return [
    '    <header class="seo">',
    '      <h1>SaveEats - 한 눈에 보는 배달앱 할인</h1>',
    `      <p>배달의민족·쿠팡이츠·요기요·땡겨요 네 앱의 브랜드 할인 쿠폰을 한 화면에서 견줍니다. ${today} 기준 ${blocks.length}개 브랜드.</p>`,
    '    </header>',
    '    <main class="seo">',
    '      <h2>브랜드별 할인</h2>',
    '      <ul>',
    ...blocks,
    '      </ul>',
    '    </main>',
    '    <footer class="seo">',
    `      <p>수록 브랜드: ${esc(names.join(', '))}</p>`,
    '      <p>개인이 만든 비영리 정보 제공 페이지입니다. 각 앱의 공식 서비스가 아니며 제휴 관계가 없습니다. 금액은 확인일 기준이며 주문 전에 각 앱에서 다시 확인하세요.</p>',
    '    </footer>',
  ].join('\n')
}

// 홈 맨 아래 브랜드 페이지 목록. #root 밖에 두어 SSR(api/ssr.js)이 #root를 갈아 끼워도 남는다.
// SSR 도입 뒤 홈에서 브랜드 페이지로 가는 링크가 0개가 됐다(2026-10-02 점검, 사이트맵으로만 발견).
// div를 쓰지 않는다. api/ssr.js의 inject가 </body> 앞 마지막 </div>를 #root의 끝으로 본다.
function brandNav(brands) {
  const items = brands.map((b) =>
    `        <li><a href="/brand/${encodeURIComponent(slugOf(b.name))}">${esc(b.name)} 할인</a></li>`)
  return [
    // 접어 둔다(2026-10-13, 설계 47). 사람에게는 필요할 때 펼치는 목록이고, 링크는 HTML에 그대로 있어 크롤러가 따라간다.
    '    <nav class="brand-index" aria-label="브랜드별 할인 페이지">',
    '      <details>',
    `        <summary>브랜드별 할인 (${brands.length})</summary>`,
    '        <ul>',
    ...items,
    '        </ul>',
    '      </details>',
    '    </nav>',
  ].join('\n')
}

// 검색 결과에 뜨는 한 줄. 브랜드 몇 개를 앞세워 "여기 그 브랜드가 있다"를
// 보이게 한다 — 이름만 적으면 이미 서비스를 아는 사람에게만 걸린다.
function description(brands) {
  // 날짜와 브랜드 나열은 뺐다(2026-09-30). 날짜는 검색 결과에서 금방 낡아 보이고, 원본 브랜드명
  // ("토핑몬스터피자TMPPIZZA")이 그대로 노출됐다. 대신 사람들이 실제로 찾는 말(배민 쿠폰, 치킨 할인)을 넣는다.
  return `배민, 쿠팡이츠, 요기요, 땡겨요의 브랜드 할인 쿠폰을 매일 모아 비교합니다. 치킨, 피자, 카페 등 ${brands.length}개 브랜드의 최고 할인과 최소주문 금액을 앱마다 보여 주고, 당일 한정 특가와 선착순 쿠폰, 배민클럽, 쿠팡와우, 요기패스 멤버십 할인까지 한곳에서 찾을 수 있습니다.`
}

function metaTags(brands, today) {
  const desc = description(brands)
  const keywords = [
    '배달 할인', '배달앱 쿠폰', '배달 쿠폰 비교', '배달앱 최고 할인', '배민 쿠폰', '쿠팡이츠 쿠폰', '요기요 쿠폰', '땡겨요 쿠폰',
    '배민클럽 할인', '쿠팡와우 할인', '요기패스 할인', '치킨 할인', '피자 할인',
    '오늘의 할인', '당일 할인', '한정 특가', '선착순 쿠폰', '특별 할인', '타겟 쿠폰', '최적 할인',
    ...brands.slice(0, 30).map((b) => `${b.name} 할인`),
  ].join(', ')
  return [
    `    <link rel="canonical" href="${SITE}/" />`,
    `    <meta name="keywords" content="${esc(keywords)}" />`,
    socialMeta('website', 'SaveEats - 한 눈에 보는 배달앱 할인', desc, `${SITE}/`),
    // 사이트 이름을 검색엔진에 알린다(구조화 데이터, JSON-LD). 상품, 가격 마크업은 쓰지 않는다.
    // 거래가 일어나는 페이지가 아니다(SEO-ACTIONS.md, ADR-015 고지).
    `    <script type="application/ld+json">${JSON.stringify({
      '@context': 'https://schema.org', '@type': 'WebSite',
      name: 'SaveEats', alternateName: '배달앱 할인 쿠폰 비교', url: `${SITE}/`, inLanguage: 'ko-KR',
    })}</script>`,
  ].join('\n')
}

// 브랜드 하나짜리 페이지의 주소. 한글을 그대로 둔다 — 주소창에 브랜드
// 이름이 보이는 편이 검색 결과에서도 읽힌다. 파일 이름에 못 쓰는 글자만
// 하이픈으로 바꾼다("아구듬뿍&알곤마니" 같은 이름이 실제로 있다).
export function slugOf(name) {
  return name.replace(/[^가-힣a-zA-Z0-9]+/g, '-').replace(/^-|-$/g, '') || 'brand'
}

// 빌드일은 한국 날짜다. toISOString(UTC)이면 KST 00~09시 빌드가 어제를 찍는다.
export function kstDate(d = new Date()) {
  return d.toLocaleDateString('sv-SE', { timeZone: 'Asia/Seoul' })
}

// 두 이름이 같은 slug가 되면 뒤 브랜드가 앞 페이지를 덮고 sitemap에 같은 주소가 둘 선다. 빌드를 멈춘다.
export function assertUniqueSlugs(names) {
  const seen = new Map()
  for (const n of names) {
    const slug = slugOf(n)
    if (seen.has(slug)) throw new Error(`slug 충돌: "${seen.get(slug)}"와 "${n}"가 /brand/${slug}`)
    seen.set(slug, n)
  }
}

// 치환 대상이 없으면 조용히 넘어가지 않는다(템플릿이 바뀌면 본문 없이 성공 로그만 남았다).
export function replaceOrThrow(html, pattern, value) {
  const out = html.replace(pattern, value)
  if (out === html) throw new Error(`치환 대상 없음: ${pattern}`)
  return out
}

// 구간이 있으면 줄로 편다. 얇은 페이지 100여 개를 만들면 저품질로
// 묶이므로, 원장이 들고 있는 조건을 아끼지 않고 다 적는다.
function tierLines(o) {
  if (!Array.isArray(o.tiers) || o.tiers.length === 0) return []
  return o.tiers.map((t) => {
    const bits = []
    if (t.minOrder != null) bits.push(`${won(t.minOrder)} 이상 주문 시`)
    if (t.amount != null) bits.push(won(t.amount))
    if (t.percent != null) bits.push(`${t.percent}%`)
    if (t.cap != null) bits.push(`최대 ${won(t.cap)}`)
    if (t.channel) bits.push(t.channel)
    if (t.soldOut) bits.push('품절')
    if (t.expiresAt) bits.push(`${t.expiresAt}까지`)
    return bits.join(' · ')
  })
}

function offerSection(o) {
  const app = appLabel(o.platform)
  const rows = []
  const text = o.amount != null ? amountText(o) : null
  if (text != null) rows.push(['할인 금액', text + (o.qualifier ? ` (${o.qualifier})` : '')])
  if (o.minOrderAmount != null) rows.push(['최소 주문 금액', won(o.minOrderAmount)])
  if (o.expiresAt) rows.push(['사용 기한', o.expiresAt])
  if (o.badge) rows.push(['받는 방법', o.badge])
  if (o.conditions) rows.push(['조건', o.conditions])
  if (o.soldOut) rows.push(['상태', '품절'])
  if (o.capturedAt) rows.push(['확인일', String(o.capturedAt).slice(0, 10)])
  const tiers = tierLines(o)
  return [
    `      <section>`,
    `        <h3>${esc(app)}</h3>`,
    '        <dl>',
    ...rows.flatMap(([k, v]) => [
      `          <dt>${esc(k)}</dt>`,
      `          <dd>${esc(v)}</dd>`,
    ]),
    '        </dl>',
    ...(tiers.length
      ? ['        <p>주문 금액별 할인</p>', '        <ul>',
         ...tiers.map((t) => `          <li>${esc(t)}</li>`), '        </ul>']
      : []),
    '      </section>',
  ].join('\n')
}

// 앱 번들 태그를 홈 index.html에서 그대로 뽑아 온다.
//
// 브랜드 페이지가 앱과 같은 주소를 갖게 되면서, 그 페이지도 JavaScript가
// 붙어 진짜 앱이 되어야 한다. 예전에는 <script>가 하나도 없는 정적
// 쌍둥이라 검색으로 들어온 사람이 막다른 페이지에 떨어졌다.
//
// 파일 이름에 해시가 붙어(index-Dy_BwySg.js) 빌드마다 달라지므로 손으로
// 적을 수 없다. Vite가 만든 index.html에서 읽는 것이 유일하게 안 어긋나는
// 방법이다.
function appAssetTags(indexHtml) {
  const tags = indexHtml.match(
    /<script>[\s\S]*?__bannersEarly[\s\S]*?<\/script>|<script[^>]*type="module"[^>]*><\/script>|<link[^>]*rel="stylesheet"[^>]*>|<link[^>]*rel="preload"[^>]*>|<link[^>]*rel="preconnect"[^>]*>/g,
  ) ?? []
  return tags.map((t) => `    ${t}`).join(String.fromCharCode(10))
}

// 링크 미리보기(og, twitter) 메타. 홈과 브랜드 페이지가 같이 쓴다. 이미지 주소와 크기는 linkPreviewMeta.test.js가 지킨다.
function socialMeta(type, title, desc, url) {
  const image = `${SITE}/og-image.png?v=4`
  return [
    `    <meta property="og:type" content="${type}" />`,
    '    <meta property="og:site_name" content="SaveEats" />',
    `    <meta property="og:title" content="${esc(title)}" />`,
    `    <meta property="og:description" content="${esc(desc)}" />`,
    `    <meta property="og:url" content="${url}" />`,
    '    <meta property="og:locale" content="ko_KR" />',
    `    <meta property="og:image" content="${image}" />`,
    '    <meta property="og:image:width" content="1200" />',
    '    <meta property="og:image:height" content="630" />',
    '    <meta name="twitter:card" content="summary_large_image" />',
    `    <meta name="twitter:image" content="${image}" />`,
    `    <meta name="twitter:title" content="${esc(title)}" />`,
    `    <meta name="twitter:description" content="${esc(desc)}" />`,
  ].join(String.fromCharCode(10))
}

export function brandPage(b, siblings, today, appTags) {
  const offers = (b.offers ?? []).filter((o) => o.amount != null)
  const cat = CATEGORY_LABEL[b.category]
  const apps = offers.map((o) => appLabel(o.platform))
  // 앱 카드와 같은 기준(확정만, 랜덤·특정메뉴·품절·묶음 제외). 없으면 금액 구를 뺀다.
  const best = displayBestAmount(offers)
  // 자사 배너(own)는 배달앱이 아니라 앱 이름에서 뺀다. 순서는 PLATFORM_LABEL 순서로 고정한다.
  const order = Object.values(PLATFORM_LABEL)
  const appNames = [...new Set(apps)].filter((a) => order.includes(a)).sort((x, y) => order.indexOf(x) - order.indexOf(y))
  const appList = appNames.join(', ')
  // 제목에는 그 브랜드가 실제로 있는 앱만 적는다. 네 앱을 다 적으면 한 앱뿐인 브랜드에서 거짓이 된다.
  const title = appNames.length > 1 ? `${b.name} 최고 할인 쿠폰 - ${appList} 비교`
    : appNames.length === 1 ? `${b.name} ${appList} 최고 할인 쿠폰` : `${b.name} 최고 할인 쿠폰`
  const desc = `${b.name}${cat ? ` ${cat}` : ''} 배달 할인 쿠폰을 ${appList ? `${appList}에서 ` : ''}모아 비교했습니다. ${best == null ? '' : `최고 할인은 ${won(best)}이고, `}선착순과 멤버십 할인, 최소주문 금액, 사용 기한까지 앱마다 확인할 수 있습니다.`
  const url = `${SITE}/brand/${encodeURIComponent(slugOf(b.name))}`
  return `<!doctype html>
<html lang="ko">
  <head>
    <meta charset="utf-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1" />
    <link rel="icon" type="image/png" sizes="48x48" href="/favicon-48.png" />
    <link rel="icon" type="image/png" sizes="192x192" href="/favicon-192.png" />
    <title>${esc(title)}</title>
    <meta name="description" content="${esc(desc)}" />
    <link rel="canonical" href="${url}" />
${socialMeta('article', title, desc, url)}
    <script type="application/ld+json">${JSON.stringify({
      '@context': 'https://schema.org', '@type': 'BreadcrumbList',
      itemListElement: [
        { '@type': 'ListItem', position: 1, name: '홈', item: `${SITE}/` },
        { '@type': 'ListItem', position: 2, name: b.name, item: url },
      ],
    }).replace(/</g, '\\u003c')}</script>
${appTags}
${BOOT_STYLE}
  </head>
  <body>
    <div id="root">
      <header class="seo">
        <h1>${esc(b.name)} 최고 할인 쿠폰</h1>
        <p>${esc(desc)}</p>
        <!-- 전체 목록으로 나가는 길. 예전에는 /#브랜드명(해시)을 가리켰는데,
             그건 이 페이지가 앱 밖에 있던 시절 "앱에서 이 카드를 보는"
             링크였다. 이제 이 주소가 곧 그 브랜드 페이지라 자기 자신을
             가리키는 셈이 됐다. 하이드레이션 뒤 앱이 같은 자리에 띄우는
             "← 전체 브랜드 보기"와 같은 곳으로 보낸다. -->
        <p><a href="/">← 전체 브랜드 보기</a></p>
      </header>
      <main class="seo">
        <h2>앱별 할인</h2>
${offers.map(offerSection).join('\n')}
        <h2>보는 법</h2>
        <p>같은 브랜드라도 앱마다 할인 금액과 최소 주문 금액이 다릅니다. 표시된 금액은 확인일 기준이며, 선착순 쿠폰은 시간대에 따라 소진될 수 있습니다. 주문 전에 각 앱에서 실제 금액을 다시 확인하세요.</p>
        <h2>같은 분류의 다른 브랜드</h2>
        <ul>
${siblings.map((n) => `          <li><a href="/brand/${encodeURIComponent(slugOf(n))}">${esc(n)} 할인</a></li>`).join('\n')}
        </ul>
      </main>
      <footer class="seo footer">
        <p>${today} 기준. 개인이 만든 비영리 정보 제공 페이지입니다. 배달의민족·쿠팡이츠·요기요·땡겨요의 공식 서비스가 아니며 제휴 관계가 없습니다.</p>
        <p><a href="/">SaveEats 홈</a></p>
      </footer>
    </div>
  </body>
</html>
`
}

async function fetchBrands() {
  const timeout = AbortSignal.timeout(15000)
  const res = await fetch(API, { signal: timeout })
  if (!res.ok) throw new Error(`API ${res.status}`)
  const data = await res.json()
  const list = Array.isArray(data) ? data : data.brands
  if (!Array.isArray(list)) throw new Error('모양이 예상과 다르다')
  return list
}

async function main() {
  let brands
  try {
    brands = await fetchBrands()
  } catch (e) {
    // 배포를 막지 않는다. 본문이 없는 예전 상태로 나갈 뿐이다.
    console.warn(`[prerender] 건너뜀 — 브랜드를 못 받았다: ${e.message}`)
    return
  }
  // 할인이 큰 브랜드를 앞에 둔다. 검색 결과 미리보기와 목록 첫머리에
  // 무엇이 오는지가 클릭을 가른다.
  brands.sort((a, b) => (b.maxConfirmedAmount ?? 0) - (a.maxConfirmedAmount ?? 0))

  const today = kstDate()
  const indexPath = new URL('index.html', pathToFileURL(DIST))
  let html = await readFile(indexPath, 'utf8')

  const body = bodyHtml(brands, today)
  html = replaceOrThrow(html, '<div id="root"></div>', `<div id="root">\n${body}\n    </div>\n${brandNav(brands)}`)
  html = replaceOrThrow(html, '  </head>', `${metaTags(brands, today)}${BOOT_STYLE}\n  </head>`)
  // 예전 정적 설명은 브랜드가 안 들어간 문장이라 갈아 끼운다.
  html = replaceOrThrow(
    html,
    /<meta name="description" content="[^"]*" \/>/,
    `<meta name="description" content="${esc(description(brands))}" />`,
  )
  await writeFile(indexPath, html)

  // 크롤러에게 오라고만 하고 속도는 안 정하고 있었다. sitemap으로 브랜드
  // 페이지 89장을 알려주는데 페이지마다 로고와 번들이 딸려 나가므로,
  // 크롤러 한 바퀴가 곧 수천 요청이다. 2026-09-07에 Vercel Edge Requests가
  // 한도의 75%에 닿았는데 분석이 세는 방문자는 주 617명뿐이었다 — 그
  // 격차가 여기다(분석은 JS를 실행하는 방문자만 센다).
  //
  // 색인은 막지 않는다. 자산 경로만 빼고, 검색 유입과 무관한 수집기를
  // 거른다. public/robots.txt에도 같은 내용을 두지만 이 파일이 빌드 때
  // 덮어쓰므로 **여기가 실제로 나가는 값이다**.
  const CRAWL_DELAY_BOTS = ['bingbot', 'Yeti', 'Daumoa']
  const BLOCKED_BOTS = ['GPTBot', 'ClaudeBot', 'CCBot', 'Bytespider',
    'AhrefsBot', 'SemrushBot', 'MJ12bot', 'DotBot']
  await writeFile(new URL('robots.txt', pathToFileURL(DIST)), [
    'User-agent: *',
    'Allow: /',
    '# 자산은 색인 대상이 아닌데 요청 수의 대부분이다.',
    'Disallow: /logos/',
    'Disallow: /platform-icons/',
    // /assets/(JS, CSS)는 막지 않는다. 구글이 화면을 그려 보려면 받아야 하고, 1년 캐시라 요청도 적다(2026-10-14).
    'Disallow: /links/',
    '',
    ...CRAWL_DELAY_BOTS.flatMap((bot) => [`User-agent: ${bot}`, 'Crawl-delay: 10', '']),
    ...BLOCKED_BOTS.flatMap((bot) => [`User-agent: ${bot}`, 'Disallow: /', '']),
    `Sitemap: ${SITE}/sitemap.xml`,
    '',
  ].join('\n'))

  // 할인이 매일 바뀌는 것이 이 페이지의 값이다. lastmod를 실제 빌드일로
  // 채워 재크롤 빈도를 올린다.
  // 브랜드 하나짜리 페이지. "교촌치킨 할인"처럼 브랜드 이름이 들어간
  // 검색어를 잡는 자리다 — 첫 화면 하나로는 그 말에 걸릴 근거가 없다.
  // 홈을 다 고친 뒤에 읽는다 — 자산 태그는 Vite가 넣은 그대로다.
  const appTags = appAssetTags(html)
  const listed = brands.filter((b) => (b.offers ?? []).some((o) => o.amount != null))
  assertUniqueSlugs(listed.map((b) => b.name))
  const byCategory = new Map()
  for (const b of listed) {
    const k = b.category ?? '기타'
    if (!byCategory.has(k)) byCategory.set(k, [])
    byCategory.get(k).push(b.name)
  }
  // 브랜드마다 폴더를 파고 index.html을 넣는다 — /brand/열정국밥 으로
  // 열리게 하려는 것이다. 예전에는 /brand/열정국밥.html 이었는데, 그
  // 주소는 앱에 없는 크롤러 전용 쌍둥이라 검색으로 들어온 사람이 JavaScript
  // 없는 막다른 페이지에 떨어졌다(브랜드마다 URL이 둘이었다). 앱이 같은
  // 주소를 받게 하려면 확장자가 없어야 한다.
  await mkdir(new URL('brand/', pathToFileURL(DIST)), { recursive: true })
  for (const b of listed) {
    const siblings = (byCategory.get(b.category ?? '기타') ?? [])
      .filter((n) => n !== b.name).slice(0, 12)
    const dir = new URL(`brand/${slugOf(b.name)}/`, pathToFileURL(DIST))
    await mkdir(dir, { recursive: true })
    await writeFile(new URL('index.html', dir), brandPage(b, siblings, today, appTags))
  }

  // lastmod는 **그 페이지가 실제로 바뀐 날**이어야 한다.
  //
  // 예전에는 전부 빌드일(today)로 채웠다. "할인이 매일 바뀌니 재크롤
  // 빈도를 올린다"는 뜻이었는데, 실제로는 데이터가 그대로인 브랜드까지
  // 매일 "변경됨"으로 알리는 셈이었다. 사이트는 수집 때문에 매일
  // 재빌드되므로 89장 전부가 매일 재크롤 대상이 됐다 — 2026-09-07에
  // Vercel Edge Requests가 한도 75%에 닿은 원인 중 하나다(분석이 세는
  // 방문자는 주 617명뿐이었다).
  //
  // 브랜드 페이지의 내용은 그 브랜드의 오퍼다. 오퍼가 마지막으로 관측된
  // 날(capturedAt)이 곧 그 페이지가 바뀐 날이다. 실제로 바뀐 브랜드만
  // 새 날짜를 받으므로 재크롤도 그만큼만 일어난다.
  const brandLastmod = (b) => {
    const days = (b.offers ?? [])
      .map((o) => (o.capturedAt ?? '').slice(0, 10))
      .filter((d) => /^\d{4}-\d{2}-\d{2}$/.test(d))
    return days.length ? days.sort().at(-1) : today
  }
  const urls = [
    // 홈은 목록 전체라 어느 브랜드가 바뀌어도 바뀐다.
    ['/', '1.0', 'daily', today],
    // 소개, 처리방침(public/ 정적 페이지). 날짜는 본문을 고친 날로 손으로 올린다.
    ['/about', '0.3', 'yearly', '2026-10-13'],
    ['/privacy', '0.3', 'yearly', '2026-10-13'],
    ...listed.map((b) => [
      `/brand/${encodeURIComponent(slugOf(b.name))}`, '0.7', 'weekly', brandLastmod(b),
    ]),
  ]
  await writeFile(new URL('sitemap.xml', pathToFileURL(DIST)), [
    '<?xml version="1.0" encoding="UTF-8"?>',
    '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">',
    ...urls.flatMap(([loc, pri, freq, mod]) => [
      '  <url>',
      `    <loc>${SITE}${loc}</loc>`,
      `    <lastmod>${mod}</lastmod>`,
      `    <changefreq>${freq}</changefreq>`,
      `    <priority>${pri}</priority>`,
      '  </url>',
    ]),
    '</urlset>',
    '',
  ].join('\n'))

  console.log(`[prerender] 본문 ${listed.length}개 + 브랜드 페이지 ${listed.length}장 (${today})`)
}

// 테스트가 brandPage만 가져갈 때는 빌드를 돌리지 않는다.
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  await mkdir(DIST, { recursive: true })
  await main()
}
