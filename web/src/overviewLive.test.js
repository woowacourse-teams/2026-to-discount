import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

// /overview는 정적 HTML이라 빌드가 잡아 주지 않는다. 집계로 채우는 계산(live.js)과 HTML 칸이 어긋나지 않게 지킨다.
const read = (p) => readFileSync(fileURLToPath(new URL(p, import.meta.url)), 'utf8')
const html = read('../public/overview/index.html')
const ctx = vm.createContext({})
vm.runInContext(read('../public/overview/live.js'), ctx)
const view = (o) => JSON.parse(JSON.stringify(ctx.overviewView(JSON.parse(JSON.stringify(o)))))
const fixture = JSON.parse(read('./fixtures/public-metrics-overview.json')).overview
const clone = () => JSON.parse(JSON.stringify(fixture))

test('예시 응답을 넣으면 모든 칸이 기대 값이다', () => {
  const f = view(fixture).fields
  assert.deepEqual(
    { v: f.visitors, asOf: f.asOf, md: f.asOfMd, weeks: f.weeks, au: f.activeUsers },
    { v: 15430, asOf: '2026-12-24', md: '12-24', weeks: 21, au: 12546 },
  )
  assert.deepEqual(
    [f['retention.active'], f['retention.activeUsers'], f['retention.all']],
    [8, '8,149', '6.7'],
  )
  assert.deepEqual(
    [f['dau.users'], f['dau.day'], f['dau.cafe'], f['dau.posthog'], f['wau.users'], f['wau.week'], f['wau.posthog'], f['mau.users'], f['mau.month'], f['mau.posthog'], f['core.users'], f['core.clickShare']],
    [947, '09-11', ' 카페 공유일', '1,090', 1819, '09-27', '2,212', 4437, '10월', '5,651', 672, '52'],
  )
  // 4650/15430=30.1%, 1998/4650=43.0%, 3290/15430=21.3%, 배수 2.0(반올림 전 값으로 나눔)
  assert.deepEqual(
    [f['funnel.visitors'], f['funnel.clicked'], f['funnel.clickedReturned'], f['funnel.clickPct'], f['funnel.retPct'], f['funnel.returned'], f['funnel.allRetPct'], f['funnel.mult']],
    [15430, 4650, 1998, '30.1', '43.0', '3,290', '21.3', '2.0'],
  )
  assert.match(f.flowAria, /^방문 15,430명, .*4,650명\(30\.1%\).*1,998명\(43\.0%\)\.$/)
  assert.match(f.cumLegend, /2026-12-24까지 잠정/)
})

test('카페 공유일은 최대 DAU가 그날일 때만 붙는다', () => {
  const o = clone(); o.dau.day = '2026-09-12'
  assert.equal(view(o).fields['dau.cafe'], '')
})

test('주 수는 2026-07-26부터 asOf까지 지난 온전한 주다', () => {
  for (const [asOf, weeks] of [['2026-12-22', 21], ['2026-12-24', 21], ['2026-12-27', 22], ['2026-12-26', 21]]) {
    const o = clone(); o.asOf = asOf
    // 마지막 주 시작일이 asOf보다 늦지 않게 둔다
    assert.equal(view(o).fields.weeks, weeks, asOf)
  }
})

const dataOv = () => [...html.matchAll(/<(\w+)\s([^>]*?)data-ov="([^"]+)"([^>]*)>/g)].map((m) => ({ name: m[3], attrs: m[2] + m[4], tag: m[1] }))

test('돌려준 칸 이름 집합이 index.html의 data-ov 집합과 같다', () => {
  const html$ = [...new Set(dataOv().map((c) => c.name))].sort()
  assert.deepEqual(Object.keys(view(fixture).fields).sort(), html$)
})

test('숫자 칸은 data-count가 있고 글자 칸은 없다', () => {
  const { fields } = view(fixture)
  for (const c of dataOv()) {
    if (/data-ov-attr=/.test(c.attrs)) continue
    assert.equal(/data-count=/.test(c.attrs), typeof fields[c.name] === 'number', c.name)
  }
})

test('집계를 못 읽으면 남는 값이 지금 적힌 값이다', () => {
  const want = {
    visitors: '15,393', asOf: '2026-12-22', asOfMd: '12-22', weeks: '21', activeUsers: '12,523',
    'retention.active': '8.0', 'retention.activeUsers': '8,149', 'retention.all': '6.7',
    'dau.users': '947', 'dau.day': '09-11', 'dau.cafe': ' 카페 공유일', 'dau.posthog': '1,090',
    'wau.users': '1,819', 'wau.week': '09-27', 'wau.posthog': '2,212',
    'mau.users': '4,437', 'mau.month': '10월', 'mau.posthog': '5,651',
    'core.users': '668', 'core.clickShare': '52',
    'funnel.visitors': '15,393', 'funnel.clicked': '4,645', 'funnel.clickedReturned': '1,994',
    'funnel.clickPct': '30.2', 'funnel.retPct': '42.9', 'funnel.returned': '3,283', 'funnel.allRetPct': '21.3', 'funnel.mult': '2.0',
  }
  for (const [name, text] of Object.entries(want)) {
    const found = [...html.matchAll(new RegExp(`data-ov="${name.replace('.', '\\.')}"[^>]*>([^<]*)<`, 'g'))].map((m) => m[1])
    assert.ok(found.length, name)
    for (const t of found) assert.equal(t, text, name)
  }
  assert.match(html, /data-ov="flowAria"[^>]*aria-label="방문 15,393명, [^"]*4,645명\(30\.2%\)[^"]*1,994명\(42\.9%\)\."/)
  assert.match(html, /data-ov="cumLegend">반달 단위, PostHog, 봇 제외\. 12월 후반은 2026-12-22까지 잠정</)
})

test('overview가 없거나 칸이 빠지거나 숫자가 아니면 예외다(아무것도 안 바뀐다)', () => {
  assert.throws(() => view(undefined))
  assert.throws(() => view(null))
  assert.throws(() => view({}))
  for (const k of Object.keys(fixture)) {
    const o = clone(); delete o[k]
    assert.throws(() => view(o), k)
  }
  const bad = [
    (o) => { o.visitors = '15430' },
    (o) => { o.retention.all = null },
    (o) => { o.core.clickShare = NaN },
    (o) => { o.funnel.clicked = 0 },
    (o) => { o.funnel.visitors = 0 },
    (o) => { o.funnel.returned = 0 },
    (o) => { o.asOf = '12-24' },
    (o) => { o.asOf = '2026-02-31' },
    (o) => { o.dau.day = '2026-9-11' },
    (o) => { o.mau.month = '2026-13' },
    (o) => { o.cumulative = [o.cumulative[0]] },
    (o) => { o.cumulative[3] = ['2026-08-17', '2802'] },
    (o) => { o.cumulative[3] = ['2026-08-17'] },
    (o) => { o.weekly = o.weekly.slice(0, 1) },
    (o) => { o.weekly[2] = ['2026-08-10', 527] },
    (o) => { o.weekly[2][2] = null },
    (o) => { o.cumulative[5][0] = '2026-07-27' },
  ]
  bad.forEach((mut, i) => { const o = clone(); mut(o); assert.throws(() => view(o), `bad ${i}`) })
})

test('누적 그래프: 점은 주의 마지막 날, 마지막 점은 asOf, x는 날짜 비례, 눈금 최댓값은 자료에서 구한다', () => {
  const { cum } = view(fixture)
  assert.equal(cum.pts.length, 22)
  // 첫 점 07-27 주 → 08-02, 마지막 점 12-21 주 → 12-27이지만 asOf 12-24로 자른다. 그 사이 144일
  assert.equal(cum.pts[0].x, 0)
  assert.equal(cum.pts[21].x, 1)
  assert.equal(cum.pts[1].x, 7 / 144)
  assert.equal(cum.pts[20].x, 140 / 144) // 12-20(12-14 주의 끝)
  assert.equal(cum.max, 17000) // 15430 * 1.05 = 16201.5 → 17000
  assert.deepEqual(cum.ticks, [0, 5000, 10000, 15000])
  // 눈금 글자와 툴팁은 주 시작일 그대로, 마지막은 잠정
  assert.deepEqual([cum.pts[0].name, cum.pts[21].name], ['07-27', '12-21*'])
  assert.equal(cum.pts[21].tip, '12-21 주 (잠정)')
  // 돌파 표시는 날짜 고정, 08-02부터 12-24 사이 날짜 비례
  assert.deepEqual(cum.miles.map((m) => [m.v, m.label]), [[5000, '5천 09-12'], [10000, '1만 10-12'], [15000, '1만 5천 12-06']])
  assert.equal(cum.miles[0].x, 41 / 144) // 08-02 → 09-12
  assert.equal(cum.miles[1].x, 71 / 144) // → 10-12
  assert.equal(cum.miles[2].x, 126 / 144) // → 12-06
})

test('누적 그래프: 돌파 날짜가 자료 범위 밖이면 표시하지 않는다', () => {
  const o = clone(); o.cumulative = o.cumulative.slice(0, 5); o.asOf = '2026-09-01'
  o.weekly = o.weekly.slice(0, 5)
  const { cum } = view(o)
  assert.deepEqual(cum.miles, []) // 마지막 점 08-30(주 시작 08-24 + 6일), 9월 이후 돌파는 밖
})

test('주별 그래프: 전부 막대, 마지막 주는 잠정, 눈금 최댓값은 자료에서 구한다', () => {
  const { weekly } = view(fixture)
  assert.equal(weekly.rows.length, 22)
  assert.equal(weekly.max, 2500) // 2212 * 1.1 = 2433.2 → 2500
  assert.deepEqual(weekly.ticks, [0, 1000, 2000])
  assert.deepEqual([weekly.rows[0].name, weekly.rows[21].name], ['07-27', '12-21*'])
  assert.equal(weekly.rows[21].tip, '12-21 주 (잠정)')
  const aria = view(fixture).fields.weeklyAria
  assert.match(aria, /2026-07-27 주부터 2026-12-21 주까지 22주/)
  assert.match(aria, /방문자 최다 2,212명\(09-28 주\), 활성 사용자 최다 718명\(09-21 주\)/)
})

test('붙이는 코드는 5초 시간 제한과 AbortController를 쓰고, 집계 주소는 live.js 한 곳에 있다', () => {
  assert.match(html, /new AbortController\(\)/)
  assert.match(html, /abort\(\) \}, 5000\)/)
  assert.match(html, /<script src="\/overview\/live\.js"><\/script>/)
  assert.match(read('../public/overview/live.js'), /OVERVIEW_URL = 'https:\/\/bebeggars\.duckdns\.org\/ops\/public-metrics\.json'/)
})

test('숫자 세기는 끝값을 dataset.count에서 다시 읽는다(늦게 온 값을 옛 값이 덮지 않는다)', () => {
  assert.match(html, /\+n\.dataset\.count/)
  assert.doesNotMatch(html, /var to = \+n\.dataset\.count, from/) // 시작 때 한 번만 잡던 옛 코드
})
