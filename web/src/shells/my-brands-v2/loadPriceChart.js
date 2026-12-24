import { importRetry } from '../../lazyRetry.js'
import { withoutReload } from '../../chunkReload.js'

// 그래프 조각(recharts 포함)을 받는 유일한 자리. 정적 import는 recharts를 첫 화면으로 되돌린다(#543).
// React.lazy는 실패한 promise를 영구히 들고 있어서, 받은 promise를 여기서 들고 있다가 실패하면 비운다.
// 다음 호출이 새로 받는다(historyCache의 null 처리와 같은 방식).
let p = null
// 받기에서 난 오류. 그래프 칸 오류 경계가 받기 실패와 렌더 오류를 가르는 데 쓴다(문구가 아니라 출처로 가른다).
const loadFailures = new WeakSet()
export function loadPriceChart(load = () => withoutReload(() => import('./PriceChart.jsx'))) {
  p ??= importRetry(load).catch((e) => {
    p = null
    if (e !== null && typeof e === 'object') loadFailures.add(e)
    throw e
  })
  return p
}

// client_error의 kind. 받기 실패는 chart_load, 그 밖(그래프 렌더 중 예외)은 chart_render.
export const chartErrorKind = (e) => (e !== null && typeof e === 'object' && loadFailures.has(e) ? 'chart_load' : 'chart_render')

// 테스트용: 들고 있는 promise를 비운다.
export function resetPriceChartLoader() { p = null }
