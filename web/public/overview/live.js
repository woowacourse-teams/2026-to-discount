// 공개 개요 페이지(/overview)가 집계(public-metrics.json의 overview)로 채울 값과 그래프 자료를 계산한다.
// DOM은 만지지 않는다. 하나라도 빠지거나 숫자가 아니면 예외를 던져, 부르는 쪽이 아무것도 안 바꾸게 한다(전부 아니면 없음).
// 설계: docs/design/557-overview-live-metrics.md
(function (g) {
  'use strict'

  var DAY = 86400000
  var SINCE = Date.UTC(2026, 6, 26) // 개발과 운영 주 수를 세는 시작일(2026-07-26)
  var MILES = [[5000, '2026-09-12', '5천 09-12'], [10000, '2026-10-12', '1만 10-12'], [15000, '2026-12-06', '1만 5천 12-06']]

  function fail(k) { throw new Error('overview 칸 이상: ' + k) }
  function num(v, k) { if (typeof v !== 'number' || !isFinite(v)) fail(k); return v }
  function obj(v, k) { if (!v || typeof v !== 'object') fail(k); return v }
  function day(v, k) {
    var t = typeof v === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(v) ? Date.parse(v + 'T00:00:00Z') : NaN
    if (isNaN(t) || new Date(t).toISOString().slice(0, 10) !== v) fail(k)
    return t
  }
  function ko(n) { return String(Math.round(n)).replace(/\B(?=(\d{3})+(?!\d))/g, ',') }
  function md(s) { return s.slice(5) }
  function pct(a, b) { return Math.round(a / b * 1000) / 10 } // 소수 1자리
  function rows(v, len, k) {
    if (!Array.isArray(v) || v.length < 2) fail(k)
    v.forEach(function (r) { if (!Array.isArray(r) || r.length !== len) fail(k) })
    return v
  }
  function ticks(max, step) { var t = []; for (var v = 0; v <= max; v += step) t.push(v); return t }

  function overviewView(o) {
    obj(o, 'overview')
    var asOf = o.asOf, asOfT = day(asOf, 'asOf')
    var visitors = num(o.visitors, 'visitors'), activeUsers = num(o.activeUsers, 'activeUsers')
    var ret = obj(o.retention, 'retention'), dau = obj(o.dau, 'dau'), wau = obj(o.wau, 'wau'), mau = obj(o.mau, 'mau')
    var core = obj(o.core, 'core'), fn = obj(o.funnel, 'funnel')
    num(ret.all, 'retention.all'); num(ret.active, 'retention.active'); num(ret.activeUsers, 'retention.activeUsers')
    day(dau.day, 'dau.day'); num(dau.users, 'dau.users'); num(dau.posthog, 'dau.posthog')
    day(wau.week, 'wau.week'); num(wau.users, 'wau.users'); num(wau.posthog, 'wau.posthog')
    if (typeof mau.month !== 'string' || !/^\d{4}-(0[1-9]|1[0-2])$/.test(mau.month)) fail('mau.month')
    num(mau.users, 'mau.users'); num(mau.posthog, 'mau.posthog')
    num(core.users, 'core.users'); num(core.clickShare, 'core.clickShare')
    ;['visitors', 'clicked', 'clickedReturned', 'returned'].forEach(function (k) { num(fn[k], 'funnel.' + k) })
    if (visitors <= 0 || fn.visitors <= 0 || fn.clicked <= 0) fail('0으로 나눔')

    var cumRows = rows(o.cumulative, 2, 'cumulative'), weekRows = rows(o.weekly, 3, 'weekly')

    // 누적: 값은 그 주가 끝날 때까지 센 누적이라 점은 주의 마지막 날(시작일 + 6일), 마지막 점은 asOf를 넘지 않는다. x는 날짜 비례
    var ends = cumRows.map(function (r) { return Math.min(day(r[0], 'cumulative') + 6 * DAY, asOfT) })
    ends.forEach(function (t, i) { if (i && t <= ends[i - 1]) fail('cumulative 날짜 순서') })
    var t0 = ends[0], span = ends[ends.length - 1] - t0
    var cumMax = 0
    var pts = cumRows.map(function (r, i) {
      var last = i === cumRows.length - 1
      cumMax = Math.max(cumMax, num(r[1], 'cumulative'))
      return { x: (ends[i] - t0) / span, v: r[1], name: md(r[0]) + (last ? '*' : ''), tip: md(r[0]) + ' 주' + (last ? ' (잠정)' : '') }
    })
    var cumTop = Math.ceil(cumMax * 1.05 / 1000) * 1000
    var miles = []
    MILES.forEach(function (m) {
      var x = (Date.parse(m[1] + 'T00:00:00Z') - t0) / span
      if (x >= 0 && x <= 1 && m[0] <= cumTop) miles.push({ v: m[0], x: x, label: m[2] })
    })

    var wk = weekRows.map(function (r, i) {
      day(r[0], 'weekly'); num(r[1], 'weekly'); num(r[2], 'weekly')
      var last = i === weekRows.length - 1
      return { name: md(r[0]) + (last ? '*' : ''), tip: md(r[0]) + ' 주' + (last ? ' (잠정)' : ''), all: r[1], act: r[2], start: r[0] }
    })
    var hiAll = 0, hiAct = 0
    wk.forEach(function (w, i) { if (w.all > wk[hiAll].all) hiAll = i; if (w.act > wk[hiAct].act) hiAct = i })
    var wkTop = Math.ceil(wk[hiAll].all * 1.1 / 500) * 500

    var clickPct = pct(fn.clicked, fn.visitors), retPct = pct(fn.clickedReturned, fn.clicked), allRet = pct(fn.returned, fn.visitors)
    if (!(allRet > 0)) fail('funnel.returned')
    var mult = Math.round((fn.clickedReturned / fn.clicked) / (fn.returned / fn.visitors) * 10) / 10
    var weeks = Math.floor((asOfT - SINCE) / (7 * DAY))

    // 숫자(number)는 data-count 칸, 글자(string)는 일반 칸
    var fields = {
      'visitors': visitors,
      'asOf': asOf,
      'asOfMd': md(asOf),
      'weeks': weeks,
      'activeUsers': activeUsers,
      'retention.active': ret.active,
      'retention.activeUsers': ko(ret.activeUsers),
      'retention.all': ret.all.toFixed(1),
      'dau.users': dau.users,
      'dau.day': md(dau.day),
      'dau.cafe': dau.day === '2026-09-11' ? ' 카페 공유일' : '',
      'dau.posthog': ko(dau.posthog),
      'wau.users': wau.users,
      'wau.week': md(wau.week),
      'wau.posthog': ko(wau.posthog),
      'mau.users': mau.users,
      'mau.month': +mau.month.slice(5) + '월',
      'mau.posthog': ko(mau.posthog),
      'core.users': core.users,
      'core.clickShare': String(core.clickShare),
      'funnel.visitors': fn.visitors,
      'funnel.clicked': fn.clicked,
      'funnel.clickedReturned': fn.clickedReturned,
      'funnel.clickPct': clickPct.toFixed(1),
      'funnel.retPct': retPct.toFixed(1),
      'funnel.returned': ko(fn.returned),
      'funnel.allRetPct': allRet.toFixed(1),
      'funnel.mult': mult.toFixed(1),
      'flowAria': '방문 ' + ko(fn.visitors) + '명, 할인을 눌러 배달앱으로 이동 ' + ko(fn.clicked) + '명(' + clickPct.toFixed(1) + '%), 그중 이틀 이상 다시 방문 ' + ko(fn.clickedReturned) + '명(' + retPct.toFixed(1) + '%).',
      'cumLegend': '주 단위, PostHog, 봇 제외. 마지막 주는 ' + asOf + '까지 잠정',
      'cumAria': '누적 고유 방문자. ' + cumRows[0][0] + ' 주 ' + ko(cumRows[0][1]) + '명에서 ' + cumRows[cumRows.length - 1][0] + ' 주 ' + ko(cumRows[cumRows.length - 1][1]) + '명까지, 주 단위, 마지막 주는 ' + asOf + '까지 잠정. PostHog, 봇 제외.',
      'weeklyAria': '주별 방문자와 활성 사용자. ' + wk[0].start + ' 주부터 ' + wk[wk.length - 1].start + ' 주까지 ' + wk.length + '주, 마지막 주는 잠정, PostHog. 방문자 최다 ' + ko(wk[hiAll].all) + '명(' + md(wk[hiAll].start) + ' 주), 활성 사용자 최다 ' + ko(wk[hiAct].act) + '명(' + md(wk[hiAct].start) + ' 주).'
    }
    return {
      fields: fields,
      cum: { max: cumTop, ticks: ticks(cumTop, 5000), pts: pts, miles: miles },
      weekly: { max: wkTop, ticks: ticks(wkTop, 1000), rows: wk }
    }
  }

  g.overviewView = overviewView
  g.OVERVIEW_URL = 'https://bebeggars.duckdns.org/ops/public-metrics.json'
})(globalThis)
