import { useEffect, useId, useState } from 'react'
import { Area, CartesianGrid, ComposedChart, Line, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { prefetchHistory } from './historyCache.js'
import HistoryNotice from './HistoryNotice.jsx'
import { seoulDate } from '../../seoulDate.js'
import { won } from '../../OfferChip.jsx'
import HistoryPlatformChips from '../../HistoryPlatformChips.jsx'
import { useScrollMore } from '../../MenuBar.jsx'
import { APP_COLOR, PLATFORMS, SHORT_LABEL } from '../../platforms.js'
import { track } from '../../analytics.js'

// 기간: 2주는 API에 없어 1달을 받아 마지막 14일만 그린다(운영 BestHistoryChart와 같다).
const RANGES = [['2w', '2주'], ['1m', '1달'], ['all', '전체']]
// 기간 보기(2주, 1달)는 오늘(한국 시각)까지의 날짜 전체를 축에 깐다. 기록 있는 날만 깔면 브랜드마다 축이 줄었다(2026-12-03 사용자).
const SPAN_DAYS = { '2w': 14, '1m': 30 }
export function windowDates(range, today = seoulDate()) {
  const n = SPAN_DAYS[range]
  if (!n) return null
  const t = Date.parse(today)
  return Array.from({ length: n }, (_, i) => new Date(t - (n - 1 - i) * 864e5).toISOString().slice(0, 10))
}
const md = (iso) => `${Number(iso.slice(5, 7))}/${Number(iso.slice(8, 10))}`
const colorOf = (k) => APP_COLOR[k] ?? 'var(--sale)'
const LABEL = { ...SHORT_LABEL, best: '최고' }

// 앱 줄, 기간 줄은 홈 분류 바(MenuBar)와 같은 꼴이다: 판 없이 글자, 고른 칸은 밑줄, 넘치면 양끝 화살표(2026-12-05 사용자).
function Bar({ label, className = '', children, ...rest }) {
  const [ref, more] = useScrollMore()
  return (
    <div className={`v2-bar ${className}`} {...rest}>
      <span className={`v2-bar__more v2-bar__more--l${more.left ? ' v2-bar__more--on' : ''}`} aria-hidden="true">‹</span>
      <span className={`v2-bar__more v2-bar__more--r${more.right ? ' v2-bar__more--on' : ''}`} aria-hidden="true">›</span>
      <div ref={ref} className="v2-bar__list" role={label ? 'group' : undefined} aria-label={label}>{children}</div>
    </div>
  )
}

// 날짜별 한 줄로 합친다. 앱마다 본 날(k)과 못 본 날(k~)을 따로 둔다. 둘 다 같은 실선으로 그리고(2026-12-05 사용자: 점선 없앰) 툴팁만 "기록 없음"으로 가른다.
// 점선은 이어지는 본 날 끝점까지 포함해 실선과 끊김 없이 붙는다(떠 있는 점선 조각이 생기지 않게).
export function rowsOf(series) {
  const byDate = new Map()
  const row = (d) => byDate.get(d) ?? byDate.set(d, { date: d }).get(d)
  for (const { key, points } of series) {
    points.forEach((p, i) => {
      if (p.amount == null) return
      const r = row(p.date)
      const carried = p.line === 'carried'
      if (!carried) r[key] = p.amount
      const nb = [points[i - 1], points[i + 1]].some((q) => q?.amount != null && q.line === 'carried')
      if (carried || nb) r[`${key}~`] = p.amount
    })
  }
  return [...byDate.values()].sort((a, b) => a.date.localeCompare(b.date))
}

// 끊긴 실선의 끝에 작은 점. 끊긴 날은 할인이 없던 날이라 이어 그리면 없던 할인을 있었던 것처럼 보인다.
// 점은 선이 거기서 멈췄다는 표시가 되고, 하루짜리 기록(선이 안 그려짐)도 보이게 한다.
// 본 날과 못 본 날을 한 실선으로 그린다(따로 그리면 겹친 바탕이 세로 띠로 진해졌다).
const valOf = (k) => (r) => r[k] ?? r[`${k}~`]
const edgeDot = (rows, k, c) => function EdgeDot({ cx, cy, index }) {
  const r = rows[index]
  const open = (q) => q == null || valOf(k)(q) == null
  if (r == null || valOf(k)(r) == null || cy == null || !(open(rows[index - 1]) || open(rows[index + 1]))) return <g key={index} />
  return <circle key={index} cx={cx} cy={cy} r={2.6} fill={c} stroke="#fff" strokeWidth={1} />
}


function Tip({ active, payload, label, keys }) {
  if (!active || !payload?.length) return null
  const r = payload[0].payload
  return (
    <div className="v2-hist__tip">
      <span className="v2-hist__tip-d">{md(label)}</span>
      {keys.map((k) => {
        const v = r[k] ?? r[`${k}~`]
        return v == null ? null : (
          <div key={k} className="v2-hist__tip-row" style={{ '--c': colorOf(k) }}>
            <span>{LABEL[k]}</span><b>{won(v)}</b><em>{r[k] == null ? '기록 없음' : ''}</em>
          </div>
        )
      })}
    </div>
  )
}

// 전체는 앱마다 곡선을 겹치되 지금 할인이 가장 큰 앱만 색, 나머지는 회색. 가리키거나 누른 앱으로 색이 옮겨 간다(2026-11-28 사용자).
// now: 앱별 지금 할인(시트의 할인 상세와 같은 오퍼). "지금" 줄은 이것만 쓴다. 기록의 마지막 점은 그날 최고값이고
// 지금 오퍼가 없는 앱은 예전 기록까지 거슬러 잡혀 지금 할인이 아니었다(2026-12-06 사용자).
export default function PriceChart({ brand, now = {} }) {
  const [range, setRange] = useState('1m')
  const [platform, setPlatform] = useState(null) // null = 모든 앱
  const [hover, setHover] = useState(null)
  // 받은 결과는 어느 요청의 것인지(key)와 함께 든다. 요청이 바뀌면 key가 달라져 loading으로 읽힌다.
  // 2주와 1달은 같은 요청이라 key가 같고, 기간을 오가도 loading이 끼지 않는다(점멸 방지).
  const [tries, setTries] = useState(0)
  const [res, setRes] = useState({ key: null, status: 'loading', data: null })
  const key = `${brand}|${range === '2w' ? '1m' : range}|${tries}`
  const { status, data } = res.key === key ? res : { status: 'loading', data: null }
  const [drawn, setDrawn] = useState(false) // 첫 그리기만 애니메이션, 이후 전환은 바로(2026-12-03 사용자)
  const gid = useId().replace(/:/g, '')
  useEffect(() => {
    let live = true
    prefetchHistory(brand, range).then(
      (d) => { if (live) setRes({ key, status: 'ready', data: d }) },
      () => { if (live) setRes({ key, status: 'error', data: null }) },
    )
    return () => { live = false }
  }, [brand, range, key])

  const byPlatform = data?.byPlatform
  const best = data?.best ?? []
  const span = windowDates(range)
  const clip = (ps) => (span ? ps.filter((p) => p.date >= span[0] && p.date <= span[span.length - 1]) : ps)
  // 기록 없는 앱은 그리지 않는다. 고르거나 가리키면 같은 높이의 그래프 자리에 문구만(차트가 빠져 높이가 바뀌면 포인터가 칩을 벗어나 점멸했다, 2026-12-03 사용자).
  const all = (byPlatform
    ? PLATFORMS.map(({ key }) => ({ key, points: clip(byPlatform[key] ?? []) }))
    : [{ key: 'best', points: clip(best) }]
  ).filter((s) => s.points.filter((p) => p.amount != null).length >= 2)
  const has = new Set(all.map((s) => s.key))
  // 가리킨 앱이 잠시, 누른 앱이 고정으로 그 앱만 보인다. 둘 다 없으면 모든 앱을 제 색으로.
  const pick = hover ?? platform
  const none = pick != null && !has.has(pick)
  const only = none ? null : pick
  const series = only ? all.filter((s) => s.key === only) : all
  const got = rowsOf(series)
  const rows = span && got.length ? span.map((d) => got.find((r) => r.date === d) ?? { date: d }) : got
  const keys = series.map((s) => s.key)
  const nowOf = (k) => (k === 'best' ? Math.max(...Object.values(now), -1) : now[k] ?? -1)
  const lead = keys.reduce((a, k) => (a == null || nowOf(k) > nowOf(a) ? k : a), null)
  const hl = only ?? lead
  const cur = hl && nowOf(hl) >= 0 ? nowOf(hl) : null
  const anim = { isAnimationActive: !drawn, animationDuration: 800 }
  // 끝 신호(onAnimationEnd)는 크기 맞춤으로 첫 애니메이션이 끊길 때도 와서 시간으로 끈다.
  const ready = rows.length > 0
  useEffect(() => {
    if (!ready || drawn) return
    const t = setTimeout(() => setDrawn(true), 1000)
    return () => clearTimeout(t)
  }, [ready, drawn])

  const ranges = (
    <Bar label="기간">
      {RANGES.map(([k, label]) => (
        <button key={k} type="button" className={`v2-bar__item${range === k ? ' v2-bar__item--on' : ''}`} aria-pressed={range === k}
          onClick={() => { if (k !== range) track('history_range_change', { brand, from: range, to: k }); setRange(k) }}>{label}</button>
      ))}
    </Bar>
  )
  // 앱 줄은 필터 시트 플랫폼 줄과 같은 꼴(app-pick, filter-sheet.css): 칸 패딩이 가리킴 영역이라 로고 사이를 지나도 풀리지 않는다(2026-12-05 사용자).
  const plats = !byPlatform ? null : (
    <Bar
      onMouseOver={(e) => { const k = e.target.closest('[data-k]')?.dataset.k; setHover(k ?? null) }} onMouseLeave={() => setHover(null)}>
      <HistoryPlatformChips value={platform} has={has} showAll={false}
        onChange={(k) => setPlatform((o) => (o === k ? null : k))} className="v2-bar__row page-head__apps app-pick" itemClassName="app-pick__item" />
    </Bar>
  )
  // 받는 중, 실패, 기록 부족은 같은 자리에 따로 보인다(빈 칸 금지). 기간 줄은 남겨 다른 기간을 고를 수 있게 한다.
  const notice = status !== 'ready' ? status : rows.length ? null : 'empty'
  if (notice) return <figure className="v2-hist">{ranges}<HistoryNotice state={notice} onRetry={() => setTries((n) => n + 1)} /></figure>

  return (
    <figure className="v2-hist" aria-label={`할인 기록${cur != null ? `, ${LABEL[hl]} 지금 ${won(cur)} 할인` : ''}`}>
      {plats}
      {ranges}
      <p className="v2-hist__now" style={{ '--c': colorOf(hl), visibility: none || cur == null ? 'hidden' : undefined }}>
        <span>{LABEL[hl]} 지금</span><b>{won(cur ?? 0)} 할인</b>
      </p>
      <div className="v2-hist__chart">
        {none ? <p className="v2-hist__none">할인 기록이 없어요.</p> : (
        <ResponsiveContainer width="100%" height="100%">
          <ComposedChart data={rows} margin={{ top: 8, right: 8, bottom: 0, left: 0 }} accessibilityLayer>
            <defs>
              {keys.map((k) => (
                <linearGradient key={k} id={`${gid}-${k}`} x1="0" y1="0" x2="0" y2="1">
                  <stop offset="0" stopColor={colorOf(k)} stopOpacity={0.28} />
                  <stop offset="1" stopColor={colorOf(k)} stopOpacity={0} />
                </linearGradient>
              ))}
            </defs>
            <CartesianGrid vertical={false} stroke="#eef0f3" />
            {/* 매주 월요일에 세로 구분선. 주 단위로 끊어 읽힌다(2026-12-05 사용자) */}
            {rows.filter((r) => new Date(r.date).getUTCDay() === 1).map((r) => <ReferenceLine key={r.date} x={r.date} stroke="#dfe3e8" ifOverflow="hidden" />)}
            <XAxis dataKey="date" tickFormatter={md} tickLine={false} axisLine={false} minTickGap={24} tick={{ fontSize: 12, fill: '#8b95a1' }} />
            <YAxis width={44} tickLine={false} axisLine={false} tickCount={4} domain={[0, 'auto']}
              tickFormatter={(v) => (v >= 1000 ? `${v / 1000}천` : v)} tick={{ fontSize: 12, fill: '#8b95a1' }} />
            <Tooltip content={<Tip keys={keys} />} cursor={{ stroke: '#c9ced6', strokeDasharray: '3 3' }} />
            {keys.map((k) => {
              const c = colorOf(k)
              return [
                <Area key={`a${k}`} dataKey={valOf(k)} type="monotoneX" stroke="none" fill={`url(#${gid}-${k})`} connectNulls={false} activeDot={false} {...anim} />,
                <Line key={`s${k}`} dataKey={valOf(k)} type="monotoneX" stroke={c} strokeWidth={2.4} dot={edgeDot(rows, k, c)}
                  activeDot={{ r: 4, strokeWidth: 2, stroke: '#fff', fill: c }} connectNulls={false} {...anim} />,
              ]
            })}
          </ComposedChart>
        </ResponsiveContainer>
        )}
      </div>
    </figure>
  )
}
